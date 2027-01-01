import Foundation
import SwiftUI
import XCTest
import TraceSourceHelp
import TraceSourceHelpUI

final class HelpSDKTests: XCTestCase {
    private actor FakeHelpTransport: HelpTransport {
        var answerRequests: [HelpAnswerRequest] = []
        var reportRequests: [HelpReportRequest] = []
        var feedbackRequests: [HelpFeedbackRequest] = []

        func answer(_ request: HelpAnswerRequest) async throws -> HelpAnswerResponse {
            answerRequests.append(request)
            return HelpAnswerResponse(
                answer: "Remote AI guidance",
                conversationID: "conv-ios-1",
                suggestedTargetIDs: ["btn_export"]
            )
        }

        func report(_ request: HelpReportRequest) async throws {
            reportRequests.append(request)
        }

        func feedback(_ request: HelpFeedbackRequest) async throws {
            feedbackRequests.append(request)
        }
    }

    func testPrivacySanitizerStripsPIIEnforcesIDsAndCapsAt40() {
        let label = HelpPrivacySanitizer.sanitizeText("Email jane@acme.io or call +1 (415) 555-0199 with ts_sk_secret")
        XCTAssertFalse(label.contains("jane@acme.io"))
        XCTAssertFalse(label.contains("555-0199"))
        XCTAssertFalse(label.contains("ts_sk_secret"))

        let capped = HelpPrivacySanitizer.sanitizeText(String(repeating: "A", count: 100))
        XCTAssertEqual(capped.count, 64)

        XCTAssertEqual(HelpPrivacySanitizer.sanitizeTargetID(" nav.clock_in:1 "), "nav.clock_in:1")
        XCTAssertNil(HelpPrivacySanitizer.sanitizeTargetID("jane@acme.io"))
        XCTAssertNil(HelpPrivacySanitizer.sanitizeTargetID("bad id with spaces"))

        let targets = (1...55).map { HelpScreenTarget(id: "t-\($0)", label: "Button \($0)") }
        XCTAssertEqual(HelpPrivacySanitizer.sanitizeTargets(targets).count, 40)

        XCTAssertEqual(HelpPrivacySanitizer.sanitizeRoute("/shifts?email=a@b.com#top"), "/shifts")

        let cfg = HelpConfig(siteKey: "ts_pk_hidden_secret_key")
        XCTAssertFalse(cfg.description.contains("ts_pk_hidden_secret_key"))
    }

    func testZeroCreditBM25MatcherFindsWalkthroughAndSynthesizesTargetSteps() {
        let matcher = HelpWalkthroughMatcher()
        let walkthroughs = [
            HelpWalkthrough(
                id: "wt-leave",
                title: "Request time off",
                description: "Submit vacation dates.",
                steps: [HelpWalkthroughStep(targetID: "btn_leave", title: "Tap Leave", body: "Pick dates.")]
            ),
        ]
        let targets = [
            HelpScreenTarget(id: "btn_export_csv", label: "Export CSV", role: "button", section: "Reports"),
            HelpScreenTarget(id: "switch_alerts", label: "Shift reminders", role: "switch", section: "Settings"),
        ]

        if case .walkthrough(let wt, _) = matcher.match(question: "How do I request time off?", walkthroughs: walkthroughs, targets: targets) {
            XCTAssertEqual(wt.id, "wt-leave")
        } else {
            XCTFail("Expected walkthrough match")
        }

        if case .synthesizedTarget(let wt, _, _) = matcher.match(question: "Where can I export CSV?", walkthroughs: walkthroughs, targets: targets) {
            XCTAssertEqual(wt.id, "local-target:btn_export_csv")
            XCTAssertEqual(wt.steps.first?.targetID, "btn_export_csv")
        } else {
            XCTFail("Expected synthesized target match")
        }

        XCTAssertEqual(
            matcher.match(question: "Explain quarterly payroll tax withholding", walkthroughs: walkthroughs, targets: targets),
            .noMatch
        )
    }

    @MainActor
    func testViewModelZeroCreditMatchRemoteFallbackWalkthroughAndClearSession() async {
        let transport = FakeHelpTransport()
        let wt = HelpWalkthrough(
            id: "wt-clock",
            title: "Clock in for shift",
            description: "Start your shift.",
            steps: [
                HelpWalkthroughStep(targetID: "btn_clock", title: "Tap Clock in", body: "Start tracking."),
                HelpWalkthroughStep(targetID: "btn_done", title: "Confirm", body: "You are clocked in."),
            ]
        )
        let model = HelpHubViewModel(
            config: HelpConfig(siteKey: "ts_pk_ios_test", locale: "en-US"),
            walkthroughs: [wt],
            transport: transport
        )
        model.updateScreen(route: "/shifts?token=secret", screenTitle: "Shifts for jane@acme.io")
        model.updateTargets([HelpScreenTarget(id: "btn_export", label: "Export CSV", section: "Reports")])

        // 0-credit local walkthrough match
        await model.ask("How do I clock in for my shift?")
        let localCalls = await transport.answerRequests.count
        XCTAssertEqual(localCalls, 0)
        XCTAssertEqual(model.turns.first?.source, .localMatch)

        // Remote fallback sends sanitized context
        await model.ask("Explain quarterly overtime rules")
        let reqs = await transport.answerRequests
        XCTAssertEqual(reqs.count, 1)
        XCTAssertEqual(reqs[0].route, "/shifts")
        XCTAssertEqual(reqs[0].screenContext.platform, "ios-swiftui")
        XCTAssertEqual(reqs[0].screenContext.screenTitle, "Shifts for")
        XCTAssertEqual(model.conversationID, "conv-ios-1")

        // Walkthrough step navigation + completion
        model.startWalkthrough(wt)
        XCTAssertEqual(model.currentStepIndex, 0)
        model.nextStep()
        XCTAssertEqual(model.currentStepIndex, 1)
        model.previousStep()
        XCTAssertEqual(model.currentStepIndex, 0)
        model.nextStep()
        model.nextStep()
        XCTAssertNil(model.activeWalkthrough)
        XCTAssertTrue(model.completedIDs.contains("wt-clock"))

        // Report submission
        await model.submitReport(summary: "Issue", details: "Details")
        XCTAssertEqual(model.reportStatus, .submitted)

        // Shared phone sign-out resets state and rotates sessionID
        let previousSessionID = model.sessionID
        model.clearSession()
        XCTAssertNotEqual(model.sessionID, previousSessionID)
        XCTAssertTrue(model.turns.isEmpty)
        XCTAssertNil(model.conversationID)
        XCTAssertNil(model.activeWalkthrough)
    }

    func testURLSessionTransportWireContractAndSafeErrors() async throws {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.protocolClasses = [StubHelpURLProtocol.self]
        let session = URLSession(configuration: cfg)
        let config = HelpConfig(siteKey: "ts_pk_wire_ios", baseURL: URL(string: "https://app.tracesource.co")!, locale: "en-US")
        let transport = URLSessionHelpTransport(config: config, session: session)

        StubHelpURLProtocol.setHandler { request in
            let path = request.url?.path ?? ""
            let bodyData = request.httpBody ?? request.readBodyStream()
            let json = (try? JSONSerialization.jsonObject(with: bodyData) as? [String: Any]) ?? [:]

            if path == "/api/v1/embed/support/answer" {
                XCTAssertEqual(json["key"] as? String, "ts_pk_wire_ios")
                let ctx = json["screenContext"] as? [String: Any]
                XCTAssertEqual(ctx?["platform"] as? String, "ios-swiftui")
                let reply = #"{"answer":"Tap Clock in","conversationId":"c-1","suggestedWalkthroughId":"wt-1","steps":[{"targetId":"btn_1","title":"Step 1","body":"Tap it"}]}"#
                return (200, Data(reply.utf8))
            }
            if path == "/api/v1/embed/support/report" {
                XCTAssertEqual(json["summary"] as? String, "Bug")
                return (200, Data(#"{"ok":true}"#.utf8))
            }
            if path == "/api/v1/embed/support/feedback" {
                XCTAssertEqual(json["event"] as? String, "walkthrough_completed")
                return (200, Data(#"{"ok":true}"#.utf8))
            }
            return (404, Data())
        }

        let answer = try await transport.answer(
            HelpAnswerRequest(
                key: config.siteKey,
                question: "Where is it?",
                route: "/shifts",
                locale: "en-US",
                screenContext: HelpScreenContext(
                    screenTitle: "Shifts",
                    route: "/shifts",
                    targets: [HelpScreenTarget(id: "btn_1", label: "Clock in")],
                    availableWalkthroughs: [HelpWalkthroughSummary(id: "wt-1", title: "Clock", stepCount: 1)]
                )
            )
        )
        XCTAssertEqual(answer.answer, "Tap Clock in")
        XCTAssertEqual(answer.conversationID, "c-1")
        XCTAssertEqual(answer.steps.first?.targetID, "btn_1")

        try await transport.report(HelpReportRequest(key: config.siteKey, summary: "Bug", details: "Broken", route: "/shifts"))
        try await transport.feedback(HelpFeedbackRequest(key: config.siteKey, event: .walkthroughCompleted, walkthroughID: "wt-1", route: "/shifts"))

        // Malformed body must never leak response contents or keys
        StubHelpURLProtocol.setHandler { _ in (200, Data("SECRET_UNEXPECTED_BODY_999".utf8)) }
        do {
            _ = try await transport.answer(
                HelpAnswerRequest(
                    key: config.siteKey,
                    question: "Test",
                    route: "/",
                    screenContext: HelpScreenContext(screenTitle: "", route: "/", targets: [], availableWalkthroughs: [])
                )
            )
            XCTFail("Expected unexpectedAnswer")
        } catch let error as HelpError {
            XCTAssertEqual(error, .unexpectedAnswer(status: 200))
            XCTAssertFalse(error.description.contains("SECRET_UNEXPECTED_BODY_999"))
            XCTAssertFalse(error.description.contains("ts_pk_wire_ios"))
        }
    }

    @MainActor
    func testSwiftUIViewModifiersCompileAndAttach() {
        let view = VStack {
            Button("Clock in") {}
                .traceSourceHelpTarget("btn_clock_in", label: "Clock in", section: "Today")
        }
        .traceSourceHelp(siteKey: "ts_pk_preview", route: "/shifts", screenTitle: "My shifts")
        XCTAssertNotNil(view)
    }
}

private final class StubHelpURLProtocol: URLProtocol, @unchecked Sendable {
    private static let lock = NSLock()
    private nonisolated(unsafe) static var handler: (@Sendable (URLRequest) -> (Int, Data))?

    static func setHandler(_ newHandler: @escaping @Sendable (URLRequest) -> (Int, Data)) {
        lock.lock()
        handler = newHandler
        lock.unlock()
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.lock.lock()
        let current = Self.handler
        Self.lock.unlock()

        let (status, data) = current?(request) ?? (500, Data())
        let response = HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: nil, headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: data)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

private extension URLRequest {
    func readBodyStream() -> Data {
        guard let stream = httpBodyStream else { return Data() }
        stream.open()
        defer { stream.close() }
        var data = Data()
        var buffer = [UInt8](repeating: 0, count: 4096)
        while stream.hasBytesAvailable {
            let count = stream.read(&buffer, maxLength: buffer.count)
            if count > 0 { data.append(buffer, count: count) } else { break }
        }
        return data
    }
}
