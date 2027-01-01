import Foundation

/// Pluggable network transport for tests, previews, and custom networking stacks.
public protocol HelpTransport: Sendable {
    func answer(_ request: HelpAnswerRequest) async throws -> HelpAnswerResponse
    func report(_ request: HelpReportRequest) async throws
    func feedback(_ request: HelpFeedbackRequest) async throws
}

/// Default `URLSession`-backed HTTP transport implementing the TraceSource Embed Support wire contract.
public final class URLSessionHelpTransport: HelpTransport, @unchecked Sendable {
    public static let answerPath = "/api/v1/embed/support/answer"
    public static let reportPath = "/api/v1/embed/support/report"
    public static let feedbackPath = "/api/v1/embed/support/feedback"

    private let baseURL: URL
    private let session: URLSession

    public init(config: HelpConfig, session: URLSession? = nil) {
        self.baseURL = config.baseURL
        if let session {
            self.session = session
        } else {
            let cfg = URLSessionConfiguration.ephemeral
            cfg.requestCachePolicy = .reloadIgnoringLocalCacheData
            cfg.urlCache = nil
            cfg.httpShouldSetCookies = false
            cfg.timeoutIntervalForRequest = 20
            cfg.timeoutIntervalForResource = 25
            self.session = URLSession(configuration: cfg)
        }
    }

    public func answer(_ request: HelpAnswerRequest) async throws -> HelpAnswerResponse {
        let payload = AnswerRequestWire(
            key: request.key,
            question: request.question,
            route: request.route,
            conversationId: request.conversationID,
            locale: request.locale,
            screenContext: ScreenContextWire(
                screenTitle: request.screenContext.screenTitle,
                route: request.screenContext.route,
                platform: request.screenContext.platform,
                targets: request.screenContext.targets.map {
                    TargetWire(id: $0.id, label: $0.label, role: $0.role, section: $0.section)
                },
                availableWalkthroughs: request.screenContext.availableWalkthroughs.map {
                    WalkthroughSummaryWire(id: $0.id, title: $0.title, stepCount: $0.stepCount)
                }
            )
        )
        let (data, status) = try await post(path: Self.answerPath, body: payload)
        guard (200..<300).contains(status) else {
            throw HelpError.serverError(status: status)
        }
        // Drop JSONDecoder error details so answer bodies never leak into logs.
        guard let decoded = try? JSONDecoder().decode(AnswerResponseWire.self, from: data),
              let answer = decoded.answer
        else {
            throw HelpError.unexpectedAnswer(status: status)
        }
        return HelpAnswerResponse(
            answer: answer,
            conversationID: decoded.conversationId,
            suggestedWalkthroughID: decoded.suggestedWalkthroughId,
            suggestedWalkthroughTitle: decoded.suggestedWalkthroughTitle,
            suggestedTargetIDs: decoded.suggestedTargetIds ?? [],
            steps: (decoded.steps ?? []).map {
                HelpWalkthroughStep(targetID: $0.targetId, title: $0.title, body: $0.body)
            }
        )
    }

    public func report(_ request: HelpReportRequest) async throws {
        let payload = ReportRequestWire(
            key: request.key,
            summary: request.summary,
            details: request.details,
            route: request.route
        )
        let (_, status) = try await post(path: Self.reportPath, body: payload)
        guard (200..<300).contains(status) else {
            throw HelpError.serverError(status: status)
        }
    }

    public func feedback(_ request: HelpFeedbackRequest) async throws {
        let payload = FeedbackRequestWire(
            key: request.key,
            event: request.event.rawValue,
            walkthroughId: request.walkthroughID,
            route: request.route
        )
        let (_, status) = try await post(path: Self.feedbackPath, body: payload)
        guard (200..<300).contains(status) else {
            throw HelpError.serverError(status: status)
        }
    }

    private func post<T: Encodable>(path: String, body: T) async throws -> (Data, Int) {
        let trimmedBase = baseURL.absoluteString.hasSuffix("/")
            ? String(baseURL.absoluteString.dropLast())
            : baseURL.absoluteString
        guard let url = URL(string: trimmedBase + path) else {
            throw HelpError.invalidConfiguration
        }
        guard let encoded = try? JSONEncoder().encode(body) else {
            throw HelpError.invalidConfiguration
        }
        var urlRequest = URLRequest(url: url)
        urlRequest.httpMethod = "POST"
        urlRequest.httpBody = encoded
        urlRequest.setValue("application/json", forHTTPHeaderField: "Content-Type")
        urlRequest.setValue("application/json", forHTTPHeaderField: "Accept")
        urlRequest.setValue("TraceSourceHelpSDK/0.1.0", forHTTPHeaderField: "User-Agent")

        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: urlRequest)
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            throw HelpError.connectionFailed
        }
        guard let http = response as? HTTPURLResponse else {
            throw HelpError.connectionFailed
        }
        return (data, http.statusCode)
    }
}

private struct AnswerRequestWire: Encodable {
    let key: String
    let question: String
    let route: String
    let conversationId: String?
    let locale: String?
    let screenContext: ScreenContextWire
}

private struct ScreenContextWire: Encodable {
    let screenTitle: String
    let route: String
    let platform: String
    let targets: [TargetWire]
    let availableWalkthroughs: [WalkthroughSummaryWire]
}

private struct TargetWire: Encodable {
    let id: String
    let label: String
    let role: String
    let section: String?
}

private struct WalkthroughSummaryWire: Encodable {
    let id: String
    let title: String
    let stepCount: Int
}

private struct AnswerResponseWire: Decodable {
    let answer: String?
    let conversationId: String?
    let suggestedWalkthroughId: String?
    let suggestedWalkthroughTitle: String?
    let suggestedTargetIds: [String]?
    let steps: [StepWire]?
}

private struct StepWire: Decodable {
    let targetId: String
    let title: String
    let body: String
}

private struct ReportRequestWire: Encodable {
    let key: String
    let summary: String
    let details: String
    let route: String
}

private struct FeedbackRequestWire: Encodable {
    let key: String
    let event: String
    let walkthroughId: String?
    let route: String
}
