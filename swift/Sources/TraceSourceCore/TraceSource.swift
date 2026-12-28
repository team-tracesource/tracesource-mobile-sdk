import Foundation
package import TraceSourceKit

/// Test and live data never mix, so each has its own offline copy too.
public enum DataMode: Sendable {
    case test, live
}

/// One person at one of your customers, with your own ids.
public struct Person: Hashable, Sendable, CustomStringConvertible {
    public let customerID: String
    public let userID: String

    public init(customerID: String, userID: String) {
        self.customerID = customerID
        self.userID = userID
    }

    /// Never prints the ids: they are personal data.
    public var description: String { "Person(hidden)" }
}

/// What `POST /developer/end-user-tokens` answered to your server. Pass all four values on, so the
/// SDK can refuse a token that belongs to someone else.
public struct EndUserToken: Sendable, CustomStringConvertible {
    public let token: String
    public let expiresAt: Date
    public let customerID: String
    public let userID: String

    public init(token: String, expiresAt: Date, customerID: String, userID: String) {
        self.token = token
        self.expiresAt = expiresAt
        self.customerID = customerID
        self.userID = userID
    }

    /// Never prints the token.
    public var description: String { "EndUserToken(hidden)" }
}

/// The start of the SDK. Make one per app and keep it.
public final class TraceSource: @unchecked Sendable {
    /// Asks **your** server for a new token. Never called twice at once. Throw if you cannot get one.
    public typealias TokenProvider = @Sendable (Person) async throws -> EndUserToken

    private let bridge: TraceSourceBridge

    /// - Parameters:
    ///   - baseURL: for example `https://api.example.com/api/v1`. Plain `http` is refused, except for
    ///     a mock server on this computer.
    ///   - mode: must match the server key that issues the tokens.
    ///   - storage: a private folder for offline copies. Leave it out to use the app's own.
    /// - Throws: ``TraceSourceError`` of kind `badSetup`.
    public init(baseURL: String, mode: DataMode, storage: URL? = nil, tokenProvider: @escaping TokenProvider) throws {
        bridge = try unwrap(TraceSourceBridge.companion.start(
            baseUrl: baseURL,
            isLive: mode == .live,
            folder: storage?.path
        ) { customerID, userID, reply in
            let reply = Unchecked(reply)
            Task {
                do {
                    let token = try await tokenProvider(Person(customerID: customerID, userID: userID))
                    reply.value.token(
                        token: token.token,
                        expiresAt: token.expiresAt.timeIntervalSince1970,
                        customerId: token.customerID,
                        userId: token.userID
                    )
                } catch {
                    reply.value.failed()
                }
            }
        })
    }

    /// Opens the session for someone your app has already signed in. It makes no call, so it works
    /// offline. Asking again for the same person gives the same session.
    public func session(for person: Person) throws -> Session {
        let session = try unwrap(bridge.session(customerId: person.customerID, userId: person.userID))
        return Session(person: person, bridge: session)
    }
}

/// Everything for one person at one customer.
public final class Session: @unchecked Sendable {
    public let person: Person
    package let bridge: SessionBridge

    init(person: Person, bridge: SessionBridge) {
        self.person = person
        self.bridge = bridge
    }

    /// Forgets the token and deletes this person's offline copy, including clock-ins and photos
    /// that were not sent yet. Calls still running end with an error of kind `signedOut`.
    public func signOut() async throws {
        try await finish { self.bridge.signOut(done: $0) }
    }
}
