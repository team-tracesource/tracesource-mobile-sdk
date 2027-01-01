import Combine
import Foundation

/// Shared SwiftUI state machine for the Help Intelligence Hub and Spotlight Walkthroughs.
///
/// Mirrors the Kotlin `HelpHubPresenter` state machine. On shared phones, call ``clearSession()``
/// when a user signs out — ``sessionID`` rotates so SwiftUI views keyed with `.id(model.sessionID)`
/// reset immediately without leaking prior answers.
@MainActor
public final class HelpHubViewModel: ObservableObject {
    public let config: HelpConfig

    @Published public private(set) var sessionID: String = UUID().uuidString
    @Published public private(set) var isOpen: Bool = false
    @Published public private(set) var activeTab: HelpTab = .guide
    @Published public private(set) var turns: [HelpTurn] = []
    @Published public private(set) var isAsking: Bool = false
    @Published public private(set) var problem: HelpProblem? = nil
    @Published public private(set) var walkthroughs: [HelpWalkthrough]
    @Published public private(set) var completedIDs: Set<String> = []
    @Published public private(set) var activeWalkthrough: HelpWalkthrough? = nil
    @Published public private(set) var currentStepIndex: Int = 0
    @Published public private(set) var registeredTargets: [HelpScreenTarget] = []
    @Published public private(set) var screenTitle: String = ""
    @Published public private(set) var route: String = "/"
    @Published public private(set) var reportStatus: HelpReportStatus = .idle
    @Published public private(set) var conversationID: String? = nil

    public var currentStep: HelpWalkthroughStep? {
        guard let activeWalkthrough, activeWalkthrough.steps.indices.contains(currentStepIndex) else {
            return nil
        }
        return activeWalkthrough.steps[currentStepIndex]
    }

    private let transport: any HelpTransport
    private let matcher: HelpWalkthroughMatcher
    private var turnCounter = 0

    public init(
        config: HelpConfig,
        walkthroughs: [HelpWalkthrough] = [],
        transport: (any HelpTransport)? = nil,
        matcher: HelpWalkthroughMatcher = HelpWalkthroughMatcher()
    ) {
        self.config = config
        self.walkthroughs = walkthroughs
        self.transport = transport ?? URLSessionHelpTransport(config: config)
        self.matcher = matcher
    }

    public func open(tab: HelpTab? = nil) {
        if let tab { activeTab = tab }
        problem = nil
        isOpen = true
    }

    public func close() {
        isOpen = false
    }

    public func toggle() {
        isOpen ? close() : open()
    }

    public func selectTab(_ tab: HelpTab) {
        activeTab = tab
        problem = nil
    }

    public func updateScreen(route: String, screenTitle: String = "") {
        self.route = HelpPrivacySanitizer.sanitizeRoute(route)
        self.screenTitle = HelpPrivacySanitizer.sanitizeText(
            screenTitle,
            maxLength: HelpPrivacySanitizer.maxScreenTitleLength
        )
    }

    public func setWalkthroughs(_ walkthroughs: [HelpWalkthrough]) {
        self.walkthroughs = walkthroughs
    }

    public func updateTargets(_ targets: [HelpScreenTarget]) {
        let clean = HelpPrivacySanitizer.sanitizeTargets(targets)
        if clean != registeredTargets {
            registeredTargets = clean
        }
    }

    public func startWalkthrough(_ walkthrough: HelpWalkthrough) {
        guard !walkthrough.steps.isEmpty else { return }
        isOpen = false
        activeWalkthrough = walkthrough
        currentStepIndex = 0
        problem = nil
        recordFeedback(.walkthroughStarted, walkthroughID: walkthrough.id)
    }

    @discardableResult
    public func startWalkthrough(id: String) -> Bool {
        if let wt = walkthroughs.first(where: { $0.id == id }) {
            startWalkthrough(wt)
            return true
        }
        if let wt = turns.reversed().compactMap(\.suggestedWalkthrough).first(where: { $0.id == id }) {
            startWalkthrough(wt)
            return true
        }
        return false
    }

    public func nextStep() {
        guard let active = activeWalkthrough else { return }
        let next = currentStepIndex + 1
        if next >= active.steps.count {
            activeWalkthrough = nil
            currentStepIndex = 0
            completedIDs.insert(active.id)
            recordFeedback(.walkthroughCompleted, walkthroughID: active.id)
        } else {
            currentStepIndex = next
        }
    }

    public func previousStep() {
        guard activeWalkthrough != nil else { return }
        currentStepIndex = max(0, currentStepIndex - 1)
    }

    public func skipWalkthrough() {
        guard let active = activeWalkthrough else { return }
        activeWalkthrough = nil
        currentStepIndex = 0
        recordFeedback(.walkthroughSkipped, walkthroughID: active.id)
    }

    /// Runs 0-credit deterministic local matching first; falls back to remote AI only when needed.
    public func ask(_ question: String) async {
        let trimmed = question.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !isAsking else { return }

        switch matcher.match(question: trimmed, walkthroughs: walkthroughs, targets: registeredTargets) {
        case .walkthrough(let wt, _):
            let stepWord = wt.steps.count == 1 ? "1 step" : "\(wt.steps.count) steps"
            let extra = wt.description.trimmingCharacters(in: .whitespacesAndNewlines)
            let answer = extra.isEmpty
                ? "I found a guided walkthrough: \"\(wt.title)\" (\(stepWord))."
                : "I found a guided walkthrough: \"\(wt.title)\" (\(stepWord)). \(extra)"
            appendTurn(question: trimmed, answer: answer, source: .localMatch, suggestedWalkthrough: wt)
            return
        case .synthesizedTarget(let wt, let targets, _):
            let primary = targets[0]
            let sectionPart = primary.section.map { " in \($0)" } ?? ""
            let answer = "You can find \"\(primary.label)\"\(sectionPart) on this screen. Start the spotlight guide to highlight it."
            appendTurn(question: trimmed, answer: answer, source: .localMatch, suggestedWalkthrough: wt)
            return
        case .noMatch:
            break
        }

        await askRemote(trimmed)
    }

    public func askRemote(_ question: String) async {
        let trimmed = question.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !isAsking else { return }

        let requestSessionID = sessionID
        isAsking = true
        problem = nil

        let context = HelpPrivacySanitizer.sanitizeScreenContext(
            screenTitle: screenTitle,
            route: route,
            platform: "ios-swiftui",
            targets: registeredTargets,
            availableWalkthroughs: walkthroughs
        )
        let request = HelpAnswerRequest(
            key: config.siteKey,
            question: trimmed,
            route: context.route,
            conversationID: conversationID,
            locale: config.locale,
            screenContext: context
        )

        do {
            let response = try await transport.answer(request)
            guard sessionID == requestSessionID else { return }
            let suggested = resolveSuggestedWalkthrough(from: response)
            if let conv = response.conversationID { conversationID = conv }
            appendTurn(
                question: trimmed,
                answer: response.answer,
                source: .remoteAI,
                suggestedWalkthrough: suggested
            )
            isAsking = false
        } catch is CancellationError {
            if sessionID == requestSessionID { isAsking = false }
        } catch let error as HelpError {
            guard sessionID == requestSessionID else { return }
            isAsking = false
            switch error {
            case .connectionFailed: problem = .offline
            case .serverError: problem = .serverError
            case .unexpectedAnswer, .invalidConfiguration: problem = .other
            }
        } catch {
            guard sessionID == requestSessionID else { return }
            isAsking = false
            problem = .other
        }
    }

    public func submitReport(summary: String, details: String) async {
        let cleanSummary = summary.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanDetails = details.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanSummary.isEmpty, reportStatus != .submitting else { return }

        let requestSessionID = sessionID
        reportStatus = .submitting
        problem = nil
        let cleanRoute = HelpPrivacySanitizer.sanitizeRoute(route)

        do {
            try await transport.report(
                HelpReportRequest(key: config.siteKey, summary: cleanSummary, details: cleanDetails, route: cleanRoute)
            )
            guard sessionID == requestSessionID else { return }
            reportStatus = .submitted
        } catch is CancellationError {
            if sessionID == requestSessionID { reportStatus = .idle }
        } catch {
            guard sessionID == requestSessionID else { return }
            reportStatus = .failed
        }
    }

    public func resetReportStatus() {
        reportStatus = .idle
    }

    public func recordFeedback(
        _ event: HelpFeedbackEvent,
        walkthroughID: String? = nil,
        turnID: String? = nil
    ) {
        if let turnID, let idx = turns.firstIndex(where: { $0.id == turnID }) {
            turns[idx].feedbackGiven = event
        }
        let req = HelpFeedbackRequest(
            key: config.siteKey,
            event: event,
            walkthroughID: walkthroughID,
            route: HelpPrivacySanitizer.sanitizeRoute(route)
        )
        let transport = self.transport
        Task {
            try? await transport.feedback(req)
        }
    }

    public func dismissProblem() {
        problem = nil
    }

    /// Clears all conversation turns, active walkthroughs, and rotates ``sessionID`` for shared phones.
    public func clearSession() {
        sessionID = UUID().uuidString
        isOpen = false
        activeTab = .guide
        turns = []
        isAsking = false
        problem = nil
        completedIDs = []
        activeWalkthrough = nil
        currentStepIndex = 0
        reportStatus = .idle
        conversationID = nil
    }

    private func appendTurn(
        question: String,
        answer: String,
        source: HelpAnswerSource,
        suggestedWalkthrough: HelpWalkthrough?
    ) {
        turnCounter += 1
        turns.append(
            HelpTurn(
                id: "turn-\(turnCounter)",
                question: question,
                answer: answer,
                source: source,
                suggestedWalkthrough: suggestedWalkthrough
            )
        )
    }

    private func resolveSuggestedWalkthrough(from response: HelpAnswerResponse) -> HelpWalkthrough? {
        if !response.steps.isEmpty {
            return HelpWalkthrough(
                id: response.suggestedWalkthroughID ?? "remote-guide-\(turnCounter + 1)",
                title: response.suggestedWalkthroughTitle ?? "Guided steps",
                steps: response.steps
            )
        }
        if let id = response.suggestedWalkthroughID,
           let matched = walkthroughs.first(where: { $0.id == id })
        {
            return matched
        }
        if !response.suggestedTargetIDs.isEmpty {
            let steps: [HelpWalkthroughStep] = response.suggestedTargetIDs.compactMap { rawID in
                guard let id = HelpPrivacySanitizer.sanitizeTargetID(rawID) else { return nil }
                let label = registeredTargets.first(where: { $0.id == id })?.label
                    ?? id.replacingOccurrences(of: "_", with: " ").replacingOccurrences(of: "-", with: " ")
                return HelpWalkthroughStep(
                    targetID: id,
                    title: label,
                    body: "Look at \"\(label)\" highlighted on this screen."
                )
            }
            if !steps.isEmpty {
                return HelpWalkthrough(
                    id: response.suggestedWalkthroughID ?? "remote-targets-\(turnCounter + 1)",
                    title: response.suggestedWalkthroughTitle ?? "Show me on screen",
                    steps: steps
                )
            }
        }
        return nil
    }
}
