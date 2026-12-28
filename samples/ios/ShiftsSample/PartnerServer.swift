import Foundation
import TraceSourceCore

/// The mock server on this Mac: `./gradlew :mock-server:run`. It also plays your own server.
let mock = "http://127.0.0.1:8787"

/// Your own server. It knows who is signed in, and it holds the key.
actor PartnerServer {
    /// What it gave each person at sign-in. A real app keeps this in the keychain.
    private var logins: [Person: String] = [:]

    private struct Answer<Content: Decodable>: Decodable { let data: Content }
    private struct SignedIn: Decodable { let session, customerId, userId: String }
    private struct Token: Decodable { let token, expiresAt, mode, customerId, userId: String }

    /// Your own sign-in. Your server says who this is.
    func signIn(name: String) async throws -> Person {
        let answer: SignedIn = try await ask("sign-in", body: JSONEncoder().encode(["name": name]))
        let person = Person(customerID: answer.customerId, userID: answer.userId)
        logins[person] = answer.session
        return person
    }

    /// Sends only the sign-in, never an id.
    func token(for person: Person) async throws -> EndUserToken {
        let answer: Token = try await ask("token", login: logins[person])
        guard let expiresAt = ISO8601DateFormatter().date(from: answer.expiresAt), let mode = DataMode(rawValue: answer.mode)
        else { throw URLError(.cannotParseResponse) }
        return EndUserToken(
            token: answer.token, expiresAt: expiresAt, mode: mode, customerID: answer.customerId, userID: answer.userId
        )
    }

    private func ask<Content: Decodable>(_ path: String, login: String? = nil, body: Data = Data()) async throws -> Content {
        var request = URLRequest(url: URL(string: "\(mock)/partner/\(path)")!)
        request.httpMethod = "POST"
        request.httpBody = body
        request.setValue(login, forHTTPHeaderField: "Session")
        return try JSONDecoder().decode(Answer<Content>.self, from: try await URLSession.shared.data(for: request).0).data
    }
}
