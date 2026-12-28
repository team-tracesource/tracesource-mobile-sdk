import Foundation
package import TraceSourceKit

/// Everything a call can fail with, apart from `CancellationError`.
///
/// Its description is safe to log: it never holds a key, a token, an id of a person or the server's text.
public struct TraceSourceError: Error, LocalizedError, Sendable, CustomStringConvertible {
    /// We may add kinds, so keep a `default`.
    public enum Kind: String, Sendable {
        /// The server could not be reached, or did not answer in time.
        case connectionFailed
        /// Your token function threw, or took longer than 30 seconds.
        case tokenUnavailable
        /// Your server gave a token for a different person or customer. It was not used.
        case wrongPerson
        /// Your server gave a test token to a live app, or the other way round. It was not used.
        case wrongMode
        case signedOut
        /// The phone could not save or remove its offline copy.
        case storageFailed
        case unexpectedAnswer
        /// 401, also after a new token.
        case notSignedIn
        /// 403.
        case notAllowed
        /// 404: it does not exist, or it belongs to someone else.
        case notFound
        /// 409: it clashes with something that already happened.
        case conflict
        /// 400, 413 or 422: see ``TraceSourceError/fields``.
        case invalid
        /// 429, 5xx, or a 409 while the first try still runs, after the SDK's own retries.
        case busy
        /// A setting or a value you passed cannot be used. `code` says why.
        case badSetup
        /// A mistake of ours.
        case `internal`
    }

    public struct Field: Sendable {
        public let path: String
        public let code: String
        public let message: String
    }

    public let kind: Kind
    public let status: Int?
    /// Stable. Use this in your code.
    public let code: String?
    /// Give us this when you ask for help.
    public let requestID: String?
    /// Plain English from the server. Show it if you like, but do not log it.
    public let serverMessage: String?
    public let retryAfter: TimeInterval?
    public let fields: [Field]

    public var description: String {
        let facts = [status.map { "status \($0)" }, code, requestID.map { "request \($0)" }]
        return ([kind.rawValue] + facts.compactMap { $0 }).joined(separator: ", ")
    }

    public var errorDescription: String? { description }

    static let noAnswer = TraceSourceError(kind: .internal)

    private init(kind: Kind) {
        self.kind = kind
        (status, code, requestID, serverMessage, retryAfter) = (nil, nil, nil, nil, nil)
        fields = []
    }

    package init(_ error: BridgeError) {
        kind = Kind(error.kind)
        status = error.status == 0 ? nil : Int(error.status)
        code = error.code
        requestID = error.requestId
        serverMessage = error.serverMessage
        retryAfter = error.retryAfterSeconds < 0 ? nil : error.retryAfterSeconds
        fields = error.fields.map { Field(path: $0.path, code: $0.code, message: $0.message) }
    }
}

private extension TraceSourceError.Kind {
    init(_ kind: BridgeError.Kind) {
        // Kotlin gives its enum values lowercase names.
        self = switch kind {
        case .connectionfailed: .connectionFailed
        case .tokenunavailable: .tokenUnavailable
        case .wrongperson: .wrongPerson
        case .wrongmode: .wrongMode
        case .signedout: .signedOut
        case .storagefailed: .storageFailed
        case .unexpectedanswer: .unexpectedAnswer
        case .notsignedin: .notSignedIn
        case .notallowed: .notAllowed
        case .notfound: .notFound
        case .conflict: .conflict
        case .invalid: .invalid
        case .busy: .busy
        case .badsetup: .badSetup
        default: .internal
        }
    }
}
