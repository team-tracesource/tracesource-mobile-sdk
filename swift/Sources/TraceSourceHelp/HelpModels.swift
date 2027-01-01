import Foundation

/// Configuration for the TraceSource Help Intelligence SDK.
/// Never prints ``siteKey`` in ``description``.
public struct HelpConfig: Sendable, Hashable, CustomStringConvertible {
    public static let defaultBaseURL: URL = URL(string: "https://app.tracesource.co")!

    public let siteKey: String
    public let baseURL: URL
    public let autoDiscover: Bool
    public let locale: String?

    public init(
        siteKey: String,
        baseURL: URL = HelpConfig.defaultBaseURL,
        autoDiscover: Bool = true,
        locale: String? = nil
    ) {
        self.siteKey = siteKey
        self.baseURL = baseURL
        self.autoDiscover = autoDiscover
        self.locale = locale
    }

    public var description: String {
        "HelpConfig(baseURL: \(baseURL.absoluteString), autoDiscover: \(autoDiscover))"
    }
}

/// Structural UI element on screen that a spotlight walkthrough can highlight. Contains zero PII.
public struct HelpScreenTarget: Sendable, Hashable, Identifiable {
    public let id: String
    public let label: String
    public let role: String
    public let section: String?

    public init(id: String, label: String, role: String = "button", section: String? = nil) {
        self.id = id
        self.label = label
        self.role = role
        self.section = section
    }
}

/// One step in a spotlight walkthrough.
public struct HelpWalkthroughStep: Sendable, Hashable {
    public let targetID: String
    public let title: String
    public let body: String
    public let routeHint: String?

    public init(targetID: String, title: String, body: String, routeHint: String? = nil) {
        self.targetID = targetID
        self.title = title
        self.body = body
        self.routeHint = routeHint
    }
}

/// A guided multi-step walkthrough highlighting targets on screen.
public struct HelpWalkthrough: Sendable, Hashable, Identifiable {
    public let id: String
    public let title: String
    public let description: String
    public let steps: [HelpWalkthroughStep]

    public init(
        id: String,
        title: String,
        description: String = "",
        steps: [HelpWalkthroughStep]
    ) {
        self.id = id
        self.title = title
        self.description = description
        self.steps = steps
    }
}

/// Summary of an available walkthrough included in sanitized screen context.
public struct HelpWalkthroughSummary: Sendable, Hashable {
    public let id: String
    public let title: String
    public let stepCount: Int

    public init(id: String, title: String, stepCount: Int) {
        self.id = id
        self.title = title
        self.stepCount = stepCount
    }
}

/// Sanitized, PII-free screen snapshot sent when asking remote help.
public struct HelpScreenContext: Sendable, Hashable {
    public let screenTitle: String
    public let route: String
    public let platform: String
    public let targets: [HelpScreenTarget]
    public let availableWalkthroughs: [HelpWalkthroughSummary]

    public init(
        screenTitle: String,
        route: String,
        platform: String = "ios-swiftui",
        targets: [HelpScreenTarget],
        availableWalkthroughs: [HelpWalkthroughSummary]
    ) {
        self.screenTitle = screenTitle
        self.route = route
        self.platform = platform
        self.targets = targets
        self.availableWalkthroughs = availableWalkthroughs
    }
}

/// Tabs in the floating Help Hub sheet.
public enum HelpTab: String, Sendable, Hashable, CaseIterable {
    case guide
    case walkthroughs
    case report
}

/// Whether a turn was answered locally at 0 AI credits or by the remote AI endpoint.
public enum HelpAnswerSource: String, Sendable, Hashable {
    case localMatch
    case remoteAI
}

/// Feedback and walkthrough telemetry events matching the Embed Support wire contract.
public enum HelpFeedbackEvent: String, Sendable, Hashable {
    case helpful = "helpful"
    case notHelpful = "not_helpful"
    case walkthroughStarted = "walkthrough_started"
    case walkthroughCompleted = "walkthrough_completed"
    case walkthroughSkipped = "walkthrough_skipped"
}

/// Safe, non-sensitive problem kinds surfaced to the UI layer.
public enum HelpProblem: Sendable, Hashable {
    case offline
    case serverError
    case other
}

/// State of the Report tab form.
public enum HelpReportStatus: Sendable, Hashable {
    case idle
    case submitting
    case submitted
    case failed
}

/// One Q&A turn in the Guide tab. Omits question and answer bodies from ``description``.
public struct HelpTurn: Sendable, Hashable, Identifiable, CustomStringConvertible {
    public let id: String
    public let question: String
    public let answer: String
    public let source: HelpAnswerSource
    public let suggestedWalkthrough: HelpWalkthrough?
    public var feedbackGiven: HelpFeedbackEvent?

    public init(
        id: String,
        question: String,
        answer: String,
        source: HelpAnswerSource,
        suggestedWalkthrough: HelpWalkthrough? = nil,
        feedbackGiven: HelpFeedbackEvent? = nil
    ) {
        self.id = id
        self.question = question
        self.answer = answer
        self.source = source
        self.suggestedWalkthrough = suggestedWalkthrough
        self.feedbackGiven = feedbackGiven
    }

    public var description: String {
        "HelpTurn(id: \(id), source: \(source.rawValue), hasWalkthrough: \(suggestedWalkthrough != nil))"
    }
}

/// Request payload for `POST {baseUrl}/api/v1/embed/support/answer`.
public struct HelpAnswerRequest: Sendable, CustomStringConvertible {
    public let key: String
    public let question: String
    public let route: String
    public let conversationID: String?
    public let locale: String?
    public let screenContext: HelpScreenContext

    public init(
        key: String,
        question: String,
        route: String,
        conversationID: String? = nil,
        locale: String? = nil,
        screenContext: HelpScreenContext
    ) {
        self.key = key
        self.question = question
        self.route = route
        self.conversationID = conversationID
        self.locale = locale
        self.screenContext = screenContext
    }

    public var description: String {
        "HelpAnswerRequest(route: \(route), targets: \(screenContext.targets.count))"
    }
}

/// Response payload from `POST {baseUrl}/api/v1/embed/support/answer`.
public struct HelpAnswerResponse: Sendable, CustomStringConvertible {
    public let answer: String
    public let conversationID: String?
    public let suggestedWalkthroughID: String?
    public let suggestedWalkthroughTitle: String?
    public let suggestedTargetIDs: [String]
    public let steps: [HelpWalkthroughStep]

    public init(
        answer: String,
        conversationID: String? = nil,
        suggestedWalkthroughID: String? = nil,
        suggestedWalkthroughTitle: String? = nil,
        suggestedTargetIDs: [String] = [],
        steps: [HelpWalkthroughStep] = []
    ) {
        self.answer = answer
        self.conversationID = conversationID
        self.suggestedWalkthroughID = suggestedWalkthroughID
        self.suggestedWalkthroughTitle = suggestedWalkthroughTitle
        self.suggestedTargetIDs = suggestedTargetIDs
        self.steps = steps
    }

    public var description: String {
        "HelpAnswerResponse(hasWalkthrough: \(suggestedWalkthroughID != nil), steps: \(steps.count))"
    }
}

/// Request payload for `POST {baseUrl}/api/v1/embed/support/report`.
public struct HelpReportRequest: Sendable, CustomStringConvertible {
    public let key: String
    public let summary: String
    public let details: String
    public let route: String

    public init(key: String, summary: String, details: String, route: String) {
        self.key = key
        self.summary = summary
        self.details = details
        self.route = route
    }

    public var description: String { "HelpReportRequest(route: \(route))" }
}

/// Request payload for `POST {baseUrl}/api/v1/embed/support/feedback`.
public struct HelpFeedbackRequest: Sendable, CustomStringConvertible {
    public let key: String
    public let event: HelpFeedbackEvent
    public let walkthroughID: String?
    public let route: String

    public init(key: String, event: HelpFeedbackEvent, walkthroughID: String? = nil, route: String) {
        self.key = key
        self.event = event
        self.walkthroughID = walkthroughID
        self.route = route
    }

    public var description: String { "HelpFeedbackRequest(event: \(event.rawValue), route: \(route))" }
}

/// Safe errors from the Help transport. Messages never hold keys, user text, or answer bodies.
public enum HelpError: Error, Sendable, Equatable, CustomStringConvertible {
    case connectionFailed
    case serverError(status: Int)
    case unexpectedAnswer(status: Int)
    case invalidConfiguration

    public var description: String {
        switch self {
        case .connectionFailed:
            return "The help service could not be reached."
        case .serverError(let status):
            return "The help service returned status \(status)."
        case .unexpectedAnswer(let status):
            return "The help service returned an unreadable answer (status \(status))."
        case .invalidConfiguration:
            return "Help configuration is invalid."
        }
    }
}
