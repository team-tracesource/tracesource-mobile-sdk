import SwiftUI
import TraceSourceScheduling

/// The person's shifts, with clocking in and out. It refreshes each time it comes to the front, and
/// then also sends clock times that were waiting for a connection. Put your own title above it.
public struct MyShiftsView: View {
    private let scheduling: SchedulingClient
    private let clockInOpens: TimeInterval
    private let showClock: Bool
    private let look: Look

    /// - Parameter clockInOpens: how long before a shift the clock-in button appears.
    public init(
        scheduling: SchedulingClient,
        theme: TraceSourceTheme = TraceSourceTheme(),
        names: ShiftNames = ShiftNames(),
        texts: MyShiftsTexts = MyShiftsTexts(),
        clockInOpens: TimeInterval = 3600,
        showClock: Bool = true
    ) {
        self.scheduling = scheduling
        self.clockInOpens = clockInOpens
        self.showClock = showClock
        look = Look(theme: theme, names: names, texts: texts)
    }

    public var body: some View {
        MyShiftsScreen(model: MyShiftsModel(scheduling, clockInOpens: clockInOpens, showClock: showClock), look: look)
            // SwiftUI would keep the last person's shifts when someone else signs in.
            .id("\(scheduling.sessionID) \(clockInOpens) \(showClock)")
    }
}

private struct MyShiftsScreen: View {
    @StateObject private var model: MyShiftsModel
    @Environment(\.scenePhase) private var scenePhase
    private let look: Look

    init(model: @autoclosure @escaping () -> MyShiftsModel, look: Look) {
        _model = StateObject(wrappedValue: model())
        self.look = look
    }

    public var body: some View {
        GeometryReader { space in
            ScrollView {
                MyShiftsContent(
                    state: model.state,
                    look: look,
                    height: space.size.height,
                    refresh: model.refresh,
                    loadMore: model.loadMore,
                    tapClock: model.tapClock,
                    dismissProblem: model.dismissProblem
                )
                .padding(16)
            }
            .refreshable { model.refresh() }
        }
        .background(look.theme.background.ignoresSafeArea())
        .onAppear { model.refresh() }
        .onChange(of: scenePhase) { phase in
            if phase == .active { model.refresh() }
        }
    }
}

struct Look {
    let theme: TraceSourceTheme
    let names: ShiftNames
    let texts: MyShiftsTexts
    var format = ShiftFormat()

    func place(_ shift: Shift) -> String { "\(names.role(shift.roleID)) · \(names.site(shift.siteID))" }

    func text(_ problem: MyShiftsState.Problem) -> String {
        switch problem {
        case .offline: texts.offline
        case .signInNeeded: texts.signIn
        case .notAllowed: texts.notAllowed
        case .clockRefused: texts.refusal(.other)
        case .other: texts.otherProblem
        }
    }
}

/// Only the drawing.
struct MyShiftsContent: View {
    @Environment(\.isTight) private var isTight
    let state: MyShiftsState
    let look: Look
    let height: CGFloat
    let refresh: () -> Void
    let loadMore: () -> Void
    let tapClock: () -> Void
    let dismissProblem: () -> Void

    private var theme: TraceSourceTheme { look.theme }
    private var texts: MyShiftsTexts { look.texts }

    var body: some View {
        LazyVStack(alignment: .leading, spacing: 8) {
            if let action = state.clockAction { clockCard(action) }
            notice
            if state.days.isEmpty {
                nothing.frame(maxWidth: .infinity, minHeight: height * 0.7)
            } else {
                ForEach(state.days) { day in
                    Text(look.format.day(of: day.shifts[0], texts))
                        .font(theme.font(.subheadline).weight(.medium))
                        .foregroundColor(theme.quietText)
                        .padding(.top, 12)
                        .accessibilityAddTraits(.isHeader)
                    ForEach(day.shifts, content: card)
                }
                Group {
                    if state.isLoadingMore { ProgressView() } else { TextOnlyButton(text: texts.showMore, color: theme.accent, theme: theme, action: loadMore) }
                }
                .frame(maxWidth: .infinity)
            }
        }
    }

    @ViewBuilder private var notice: some View {
        if let saved = state.savedAt, state.problem == nil {
            Notice(text: texts.notUpdated(look.format.phoneTime(saved)), action: texts.tryAgain, onAction: refresh, theme: theme)
        } else if state.problem == .clockRefused {
            Notice(text: texts.refusal(state.clockRefusal ?? .other), action: texts.ok, onAction: dismissProblem, theme: theme)
        } else if let problem = state.problem, !state.days.isEmpty {
            Notice(text: look.text(problem), action: texts.tryAgain, onAction: refresh, theme: theme)
        }
    }

    @ViewBuilder private var nothing: some View {
        if state.isLoading {
            ProgressView().tint(theme.accent).accessibilityLabel(texts.loading)
        } else if let problem = state.problem, problem != .clockRefused, state.savedAt == nil {
            message(look.text(problem), texts.tryAgain, refresh)
        } else {
            message(texts.empty, state.isLoadingMore ? nil : texts.showMore, loadMore)
        }
    }

    private func card(_ shift: Shift) -> some View {
        let notes = [shift.endsOnLaterDay ? texts.nextDay : nil, look.format.otherZone(shift).map(texts.localTime)].compactMap { $0 }
        let hours = texts.hours(look.format.hours(shift.duration))
        return VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(look.format.range(shift))
                    .font(theme.font(.headline))
                    .foregroundColor(theme.text)
                if !isTight { Text(notes.joined(separator: " · ")).font(theme.font(.caption)) }
                Spacer(minLength: 0)
                if !isTight { Text(hours).font(theme.font(.subheadline)) }
            }
            if isTight { Text(([hours] + notes).joined(separator: " · ")).font(theme.font(.subheadline)) }
            Text(look.place(shift)).font(theme.font(.subheadline))
        }
        .foregroundColor(theme.quietText)
        .padding(16)
        .background(theme.card, in: RoundedRectangle(cornerRadius: theme.cardRadius))
        .accessibilityElement(children: .combine)
    }

    private func clockCard(_ action: MyShiftsState.ClockAction) -> some View {
        let (title, button) = switch action {
        case .clockIn(let shift): (look.place(shift), texts.clockIn)
        case .clockOut(let since): (texts.atWorkSince(look.format.phoneTime(since)), texts.clockOut)
        }
        let waits = state.clock?.unsent.contains { $0.refusedCode == nil } ?? false
        return VStack(alignment: .leading, spacing: 12) {
            Text(title).font(theme.font(.headline)).foregroundColor(theme.text)
            Button(action: tapClock) {
                Text(button)
                    .font(theme.font(.headline))
                    .foregroundColor(theme.onAccent)
                    .frame(maxWidth: .infinity, minHeight: 50)
                    .background(theme.accent, in: RoundedRectangle(cornerRadius: theme.buttonRadius))
            }
            .buttonStyle(.plain)
            .disabled(state.isClocking)
            .opacity(state.isClocking ? 0.5 : 1)
            if waits && !state.isClocking {
                Text(texts.willBeSent).font(theme.font(.caption)).foregroundColor(theme.quietText)
            }
        }
        .padding(16)
        .background(theme.card, in: RoundedRectangle(cornerRadius: theme.cardRadius))
    }

    private func message(_ text: String, _ button: String?, _ action: @escaping () -> Void) -> some View {
        VStack(spacing: 4) {
            Text(text).font(theme.font(.headline)).foregroundColor(theme.text).multilineTextAlignment(.center)
            if let button { TextOnlyButton(text: button, color: theme.accent, theme: theme, action: action) }
        }
    }
}
