import SwiftUI
import TraceSourceHelp
import TraceSourceUI

public extension View {
    /// 1-line SwiftUI modifier that attaches the TraceSource Help Intelligence Hub and Spotlight
    /// Walkthrough overlay styled via ``TraceSourceTheme``.
    func traceSourceHelp(
        siteKey: String,
        baseUrl: URL = HelpConfig.defaultBaseURL,
        walkthroughs: [HelpWalkthrough] = [],
        route: String = "/",
        screenTitle: String = "",
        theme: TraceSourceTheme = TraceSourceTheme(),
        sessionID: String? = nil
    ) -> some View {
        modifier(
            TraceSourceHelpModifier(
                siteKey: siteKey,
                baseURL: baseUrl,
                walkthroughs: walkthroughs,
                route: route,
                screenTitle: screenTitle,
                theme: theme,
                sessionID: sessionID
            )
        )
    }

    /// Attaches the Help Intelligence overlay backed by an externally managed ``HelpHubViewModel``.
    func traceSourceHelp(
        viewModel: HelpHubViewModel,
        theme: TraceSourceTheme = TraceSourceTheme()
    ) -> some View {
        modifier(TraceSourceHelpExternalModifier(viewModel: viewModel, theme: theme))
    }
}

private struct TraceSourceHelpModifier: ViewModifier {
    let siteKey: String
    let baseURL: URL
    let walkthroughs: [HelpWalkthrough]
    let route: String
    let screenTitle: String
    let theme: TraceSourceTheme
    let sessionID: String?

    func body(content: Content) -> some View {
        content.overlayPreferenceValue(HelpTargetPreferenceKey.self) { anchors in
            OwnedHelpOverlayContainer(
                siteKey: siteKey,
                baseURL: baseURL,
                walkthroughs: walkthroughs,
                route: route,
                screenTitle: screenTitle,
                theme: theme,
                anchors: anchors
            )
            // Resets HelpHubViewModel immediately when a new person signs in on a shared device.
            .id("\(sessionID ?? "default")|\(siteKey)|\(baseURL.absoluteString)")
        }
    }
}

private struct TraceSourceHelpExternalModifier: ViewModifier {
    @ObservedObject var viewModel: HelpHubViewModel
    let theme: TraceSourceTheme

    func body(content: Content) -> some View {
        content.overlayPreferenceValue(HelpTargetPreferenceKey.self) { anchors in
            HelpOverlayContent(viewModel: viewModel, theme: theme, anchors: anchors)
                .id(viewModel.sessionID)
        }
    }
}

private struct OwnedHelpOverlayContainer: View {
    @StateObject private var viewModel: HelpHubViewModel
    let walkthroughs: [HelpWalkthrough]
    let route: String
    let screenTitle: String
    let theme: TraceSourceTheme
    let anchors: [HelpTargetAnchor]

    init(
        siteKey: String,
        baseURL: URL,
        walkthroughs: [HelpWalkthrough],
        route: String,
        screenTitle: String,
        theme: TraceSourceTheme,
        anchors: [HelpTargetAnchor]
    ) {
        let config = HelpConfig(siteKey: siteKey, baseURL: baseURL)
        _viewModel = StateObject(wrappedValue: HelpHubViewModel(config: config, walkthroughs: walkthroughs))
        self.walkthroughs = walkthroughs
        self.route = route
        self.screenTitle = screenTitle
        self.theme = theme
        self.anchors = anchors
    }

    var body: some View {
        HelpOverlayContent(viewModel: viewModel, theme: theme, anchors: anchors)
            .onAppear {
                viewModel.setWalkthroughs(walkthroughs)
                viewModel.updateScreen(route: route, screenTitle: screenTitle)
            }
            .onChange(of: walkthroughs) { newValue in
                viewModel.setWalkthroughs(newValue)
            }
            .onChange(of: route) { newRoute in
                viewModel.updateScreen(route: newRoute, screenTitle: screenTitle)
            }
            .onChange(of: screenTitle) { newTitle in
                viewModel.updateScreen(route: route, screenTitle: newTitle)
            }
    }
}

private struct HelpOverlayContent: View {
    @ObservedObject var viewModel: HelpHubViewModel
    let theme: TraceSourceTheme
    let anchors: [HelpTargetAnchor]

    private static let scrimColor = Color(rgb: 0x111111).opacity(0.28)
    private static let peachGlow = Color(rgb: 0xFDBA74).opacity(0.42)
    private static let peachRing = Color(rgb: 0xFB923C)

    var body: some View {
        GeometryReader { proxy in
            let targetRect: CGRect? = viewModel.currentStep.flatMap { step in
                anchors.first(where: { $0.target.id == step.targetID }).map { proxy[$0.bounds] }
            }

            ZStack(alignment: .bottomTrailing) {
                if let active = viewModel.activeWalkthrough,
                   let step = viewModel.currentStep,
                   !viewModel.isOpen
                {
                    spotlightLayer(
                        containerSize: proxy.size,
                        walkthrough: active,
                        stepIndex: viewModel.currentStepIndex,
                        step: step,
                        targetRect: targetRect
                    )
                }

                if !viewModel.isOpen {
                    helpPillButton
                        .padding(.trailing, 16)
                        .padding(.bottom, 16)
                } else {
                    HelpHubSheetView(viewModel: viewModel, theme: theme)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .onAppear {
            viewModel.updateTargets(anchors.map(\.target))
        }
        .onChange(of: anchors.map(\.target)) { targets in
            viewModel.updateTargets(targets)
        }
    }

    @ViewBuilder
    private func spotlightLayer(
        containerSize: CGSize,
        walkthrough: HelpWalkthrough,
        stepIndex: Int,
        step: HelpWalkthroughStep,
        targetRect: CGRect?
    ) -> some View {
        let pad: CGFloat = 6
        let corner: CGFloat = 14
        let paddedRect = targetRect.map { $0.insetBy(dx: -pad, dy: -pad) }

        ZStack(alignment: .top) {
            // Even-odd cutout scrim
            Path { path in
                path.addRect(CGRect(origin: .zero, size: containerSize))
                if let hole = paddedRect {
                    path.addRoundedRect(in: hole, cornerSize: CGSize(width: corner, height: corner))
                }
            }
            .fill(Self.scrimColor, style: FillStyle(eoFill: true))
            .ignoresSafeArea()

            // Glowing warm peach ring around the spotlight target
            if let hole = paddedRect {
                RoundedRectangle(cornerRadius: corner)
                    .stroke(Self.peachGlow, lineWidth: 8)
                    .frame(width: hole.width, height: hole.height)
                    .position(x: hole.midX, y: hole.midY)
                    .allowsHitTesting(false)

                RoundedRectangle(cornerRadius: corner)
                    .stroke(Self.peachRing, lineWidth: 2.5)
                    .frame(width: hole.width, height: hole.height)
                    .position(x: hole.midX, y: hole.midY)
                    .allowsHitTesting(false)
            }

            // Smart-positioned floating HI3 Coach Card
            let placeBelow = paddedRect.map { ($0.maxY + 220) <= containerSize.height - 80 } ?? false
            let cardTop: CGFloat = {
                guard let hole = paddedRect else {
                    return max(24, containerSize.height - 290)
                }
                if placeBelow {
                    return min(hole.maxY + 16, max(24, containerSize.height - 270))
                }
                return max(24, hole.minY - 216)
            }()

            coachCard(walkthrough: walkthrough, stepIndex: stepIndex, step: step, targetMissing: paddedRect == nil)
                .frame(maxWidth: 420)
                .padding(.horizontal, 16)
                .offset(y: cardTop)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func coachCard(
        walkthrough: HelpWalkthrough,
        stepIndex: Int,
        step: HelpWalkthroughStep,
        targetMissing: Bool
    ) -> some View {
        let total = walkthrough.steps.count
        let isLast = stepIndex >= total - 1

        return VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("Step \(stepIndex + 1) of \(total)")
                    .font(theme.font(.caption).weight(.semibold))
                    .foregroundColor(theme.quietText)
                Spacer()
                HStack(spacing: 5) {
                    ForEach(0..<total, id: \.self) { index in
                        Circle()
                            .fill(index == stepIndex ? theme.accent : theme.line)
                            .frame(width: index == stepIndex ? 8 : 6, height: index == stepIndex ? 8 : 6)
                    }
                }
            }

            Text(step.title)
                .font(theme.font(.headline))
                .foregroundColor(theme.text)

            Text(step.body)
                .font(theme.font(.subheadline))
                .foregroundColor(theme.quietText)

            if targetMissing, let hint = step.routeHint, !hint.isEmpty {
                Text("Open \(hint) to see this control.")
                    .font(theme.font(.caption))
                    .foregroundColor(theme.onNotice)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(theme.notice, in: RoundedRectangle(cornerRadius: 10))
            }

            HStack(spacing: 8) {
                if stepIndex > 0 {
                    TextOnlyButton(text: "Back", color: theme.text, theme: theme, action: viewModel.previousStep)
                }
                TextOnlyButton(text: "Skip guide", color: theme.quietText, theme: theme, action: viewModel.skipWalkthrough)
                Spacer()
                Button(action: viewModel.nextStep) {
                    Text(isLast ? "Done" : "Next step")
                        .font(theme.font(.subheadline).weight(.semibold))
                        .foregroundColor(theme.onAccent)
                        .padding(.horizontal, 16)
                        .frame(minHeight: 44)
                        .background(theme.accent, in: RoundedRectangle(cornerRadius: theme.buttonRadius))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(16)
        .background(theme.card, in: RoundedRectangle(cornerRadius: theme.cardRadius))
        .overlay(RoundedRectangle(cornerRadius: theme.cardRadius).stroke(theme.line, lineWidth: 1))
        .shadow(color: .black.opacity(0.16), radius: 14, y: 6)
    }

    private var helpPillButton: some View {
        let isWalking = viewModel.activeWalkthrough != nil
        let label: String = {
            if let wt = viewModel.activeWalkthrough {
                return "Help · Walkthrough \(viewModel.currentStepIndex + 1)/\(wt.steps.count)"
            }
            return "Help"
        }()

        return Button(action: { viewModel.open() }) {
            Text(label)
                .font(theme.font(.subheadline).weight(.semibold))
                .foregroundColor(isWalking ? theme.text : theme.onAccent)
                .padding(.horizontal, 18)
                .frame(minHeight: 48)
                .background(
                    isWalking ? theme.card : theme.accent,
                    in: RoundedRectangle(cornerRadius: 24)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 24)
                        .stroke(isWalking ? theme.line : .clear, lineWidth: 1)
                )
                .shadow(color: .black.opacity(0.14), radius: 8, y: 4)
        }
        .buttonStyle(.plain)
    }
}

private struct HelpHubSheetView: View {
    @ObservedObject var viewModel: HelpHubViewModel
    let theme: TraceSourceTheme

    @State private var questionDraft = ""
    @State private var reportSummary = ""
    @State private var reportDetails = ""

    var body: some View {
        ZStack(alignment: .bottom) {
            Color(rgb: 0x111111).opacity(0.35)
                .ignoresSafeArea()
                .onTapGesture { viewModel.close() }

            VStack(spacing: 0) {
                HStack {
                    Text("Help")
                        .font(theme.font(.title3).weight(.semibold))
                        .foregroundColor(theme.text)
                    Spacer()
                    TextOnlyButton(text: "Close", color: theme.quietText, theme: theme, action: viewModel.close)
                }
                .padding(.horizontal, 18)
                .padding(.top, 12)

                HStack(spacing: 8) {
                    tabButton("Guide", tab: .guide)
                    tabButton("Walkthroughs", tab: .walkthroughs)
                    tabButton("Report", tab: .report)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 8)

                Divider().background(theme.line)

                if let problem = viewModel.problem {
                    Notice(
                        text: problemText(problem),
                        action: "OK",
                        onAction: viewModel.dismissProblem,
                        theme: theme
                    )
                    .padding(.horizontal, 16)
                    .padding(.top, 8)
                }

                switch viewModel.activeTab {
                case .guide: guideTab
                case .walkthroughs: walkthroughsTab
                case .report: reportTab
                }
            }
            .frame(maxWidth: 520, maxHeight: 580)
            .background(theme.background, in: RoundedRectangle(cornerRadius: 24))
            .shadow(color: .black.opacity(0.22), radius: 18, y: -4)
            .padding(.horizontal, 6)
        }
    }

    private func tabButton(_ title: String, tab: HelpTab) -> some View {
        let selected = viewModel.activeTab == tab
        return Button(action: { viewModel.selectTab(tab) }) {
            Text(title)
                .font(theme.font(.subheadline).weight(selected ? .semibold : .regular))
                .foregroundColor(selected ? theme.onAccent : theme.text)
                .frame(maxWidth: .infinity, minHeight: 40)
                .background(selected ? theme.accent : theme.card, in: RoundedRectangle(cornerRadius: theme.buttonRadius))
                .overlay(
                    RoundedRectangle(cornerRadius: theme.buttonRadius)
                        .stroke(selected ? .clear : theme.line, lineWidth: 1)
                )
        }
        .buttonStyle(.plain)
    }

    private var guideTab: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    if viewModel.turns.isEmpty {
                        Text("Ask a question or pick a guide below to highlight controls on this screen.")
                            .font(theme.font(.subheadline))
                            .foregroundColor(theme.quietText)
                        ForEach(viewModel.walkthroughs.prefix(3)) { wt in
                            Button(action: { viewModel.startWalkthrough(wt) }) {
                                HStack {
                                    Text(wt.title)
                                        .font(theme.font(.subheadline).weight(.medium))
                                        .foregroundColor(theme.text)
                                    Spacer()
                                    Text("Start")
                                        .font(theme.font(.subheadline).weight(.semibold))
                                        .foregroundColor(theme.accent)
                                }
                                .padding(14)
                                .background(theme.card, in: RoundedRectangle(cornerRadius: theme.cardRadius))
                                .overlay(RoundedRectangle(cornerRadius: theme.cardRadius).stroke(theme.line, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                        }
                    } else {
                        ForEach(viewModel.turns) { turn in
                            turnView(turn)
                        }
                    }
                    if viewModel.isAsking {
                        ProgressView().tint(theme.accent).frame(maxWidth: .infinity)
                    }
                }
                .padding(16)
            }

            Divider().background(theme.line)

            HStack(spacing: 8) {
                TextField("Ask how to do something…", text: $questionDraft)
                    .font(theme.font(.subheadline))
                    .foregroundColor(theme.text)
                    .padding(.horizontal, 12)
                    .frame(minHeight: 44)
                    .background(theme.card, in: RoundedRectangle(cornerRadius: 12))
                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(theme.line, lineWidth: 1))

                Button(action: submitQuestion) {
                    Text("Ask")
                        .font(theme.font(.subheadline).weight(.semibold))
                        .foregroundColor(theme.onAccent)
                        .padding(.horizontal, 16)
                        .frame(minHeight: 44)
                        .background(theme.accent, in: RoundedRectangle(cornerRadius: theme.buttonRadius))
                }
                .buttonStyle(.plain)
                .disabled(questionDraft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || viewModel.isAsking)
            }
            .padding(12)
        }
    }

    private func turnView(_ turn: HelpTurn) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Spacer()
                Text(turn.question)
                    .font(theme.font(.subheadline))
                    .foregroundColor(theme.onAccent)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(theme.accent, in: RoundedRectangle(cornerRadius: theme.cardRadius))
            }

            VStack(alignment: .leading, spacing: 8) {
                Text(turn.source == .localMatch ? "Instant guide" : "AI guide")
                    .font(theme.font(.caption).weight(.semibold))
                    .foregroundColor(theme.onNotice)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 4)
                    .background(theme.notice, in: RoundedRectangle(cornerRadius: 10))

                Text(turn.answer)
                    .font(theme.font(.subheadline))
                    .foregroundColor(theme.text)

                if let wt = turn.suggestedWalkthrough {
                    Button(action: { viewModel.startWalkthrough(wt) }) {
                        Text("Start walkthrough")
                            .font(theme.font(.subheadline).weight(.semibold))
                            .foregroundColor(theme.onAccent)
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .background(theme.accent, in: RoundedRectangle(cornerRadius: theme.buttonRadius))
                    }
                    .buttonStyle(.plain)
                }

                if turn.feedbackGiven == nil {
                    HStack(spacing: 12) {
                        TextOnlyButton(text: "Helpful", color: theme.quietText, theme: theme) {
                            viewModel.recordFeedback(.helpful, walkthroughID: turn.suggestedWalkthrough?.id, turnID: turn.id)
                        }
                        TextOnlyButton(text: "Not helpful", color: theme.quietText, theme: theme) {
                            viewModel.recordFeedback(.notHelpful, walkthroughID: turn.suggestedWalkthrough?.id, turnID: turn.id)
                        }
                    }
                } else {
                    Text("Thanks for the feedback")
                        .font(theme.font(.caption))
                        .foregroundColor(theme.quietText)
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.card, in: RoundedRectangle(cornerRadius: theme.cardRadius))
            .overlay(RoundedRectangle(cornerRadius: theme.cardRadius).stroke(theme.line, lineWidth: 1))
        }
    }

    private var walkthroughsTab: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                if viewModel.walkthroughs.isEmpty {
                    Text("No saved walkthroughs on this screen yet. Ask in Guide to spotlight any control.")
                        .font(theme.font(.subheadline))
                        .foregroundColor(theme.quietText)
                        .padding(.vertical, 20)
                } else {
                    ForEach(viewModel.walkthroughs) { wt in
                        let done = viewModel.completedIDs.contains(wt.id)
                        VStack(alignment: .leading, spacing: 8) {
                            HStack {
                                Text(wt.title)
                                    .font(theme.font(.headline))
                                    .foregroundColor(theme.text)
                                Spacer()
                                if done {
                                    Text("Completed")
                                        .font(theme.font(.caption).weight(.semibold))
                                        .foregroundColor(theme.states.good)
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 4)
                                        .background(theme.states.goodTint, in: RoundedRectangle(cornerRadius: 10))
                                }
                            }
                            if !wt.description.isEmpty {
                                Text(wt.description)
                                    .font(theme.font(.subheadline))
                                    .foregroundColor(theme.quietText)
                            }
                            HStack {
                                Text(wt.steps.count == 1 ? "1 step" : "\(wt.steps.count) steps")
                                    .font(theme.font(.caption))
                                    .foregroundColor(theme.quietText)
                                Spacer()
                                Button(action: { viewModel.startWalkthrough(wt) }) {
                                    Text(done ? "Replay" : "Start")
                                        .font(theme.font(.subheadline).weight(.semibold))
                                        .foregroundColor(theme.onAccent)
                                        .padding(.horizontal, 16)
                                        .frame(minHeight: 44)
                                        .background(theme.accent, in: RoundedRectangle(cornerRadius: theme.buttonRadius))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(14)
                        .background(theme.card, in: RoundedRectangle(cornerRadius: theme.cardRadius))
                        .overlay(RoundedRectangle(cornerRadius: theme.cardRadius).stroke(theme.line, lineWidth: 1))
                    }
                }
            }
            .padding(16)
        }
    }

    private var reportTab: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                if viewModel.reportStatus == .submitted {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Report sent. Thank you.")
                            .font(theme.font(.headline))
                            .foregroundColor(theme.states.good)
                        TextOnlyButton(text: "Send another", color: theme.states.good, theme: theme) {
                            reportSummary = ""
                            reportDetails = ""
                            viewModel.resetReportStatus()
                        }
                    }
                    .padding(16)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(theme.states.goodTint, in: RoundedRectangle(cornerRadius: theme.cardRadius))
                } else {
                    if viewModel.reportStatus == .failed {
                        Text("Could not send report. Try again.")
                            .font(theme.font(.subheadline))
                            .foregroundColor(theme.states.wrong)
                            .padding(12)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(theme.states.wrongTint, in: RoundedRectangle(cornerRadius: theme.cardRadius))
                    }

                    Text("Summary").font(theme.font(.subheadline).weight(.semibold)).foregroundColor(theme.text)
                    TextField("Short description of the issue", text: $reportSummary)
                        .font(theme.font(.subheadline))
                        .foregroundColor(theme.text)
                        .padding(12)
                        .background(theme.card, in: RoundedRectangle(cornerRadius: 12))
                        .overlay(RoundedRectangle(cornerRadius: 12).stroke(theme.line, lineWidth: 1))

                    Text("Details").font(theme.font(.subheadline).weight(.semibold)).foregroundColor(theme.text)
                    TextField("What happened and what you expected", text: $reportDetails)
                        .font(theme.font(.subheadline))
                        .foregroundColor(theme.text)
                        .padding(12)
                        .background(theme.card, in: RoundedRectangle(cornerRadius: 12))
                        .overlay(RoundedRectangle(cornerRadius: 12).stroke(theme.line, lineWidth: 1))

                    Button(action: submitReport) {
                        Text(viewModel.reportStatus == .submitting ? "Sending…" : "Send report")
                            .font(theme.font(.subheadline).weight(.semibold))
                            .foregroundColor(theme.onAccent)
                            .frame(maxWidth: .infinity, minHeight: 48)
                            .background(theme.accent, in: RoundedRectangle(cornerRadius: theme.buttonRadius))
                    }
                    .buttonStyle(.plain)
                    .disabled(
                        reportSummary.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                            || viewModel.reportStatus == .submitting
                    )
                }
            }
            .padding(16)
        }
    }

    private func submitQuestion() {
        let query = questionDraft.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return }
        questionDraft = ""
        Task { await viewModel.ask(query) }
    }

    private func submitReport() {
        let summary = reportSummary
        let details = reportDetails
        Task { await viewModel.submitReport(summary: summary, details: details) }
    }

    private func problemText(_ problem: HelpProblem) -> String {
        switch problem {
        case .offline: "No connection. Local guides still work."
        case .serverError: "Help service is unavailable right now."
        case .other: "Something went wrong."
        }
    }
}
