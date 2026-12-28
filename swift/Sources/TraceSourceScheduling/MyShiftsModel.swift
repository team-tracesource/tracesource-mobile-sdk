import Combine
import Foundation
internal import TraceSourceKit

/// Everything a My shifts screen shows.
public struct MyShiftsState: Sendable {
    public struct Day: Identifiable, Sendable {
        public let date: CalendarDay
        public let shifts: [Shift]
        public var id: CalendarDay { date }
    }

    public enum ClockAction: Sendable {
        case clockIn(Shift)
        case clockOut(since: Date)
    }

    public enum Problem: Sendable {
        /// No connection, and nothing saved to show instead.
        case offline
        /// The person must sign in to your app again.
        case signInNeeded
        /// This person may not see shifts.
        case notAllowed
        /// The server refused a clock-in or clock-out.
        case clockRefused
        case other
    }

    /// Running and coming shifts by the day they start, earliest first.
    public internal(set) var days: [Day] = []
    /// True until the first answer.
    public internal(set) var isLoading = true
    public internal(set) var isLoadingMore = false
    /// Set while the list is the copy on the phone, because the server did not answer: its age.
    public internal(set) var savedAt: Date?
    public internal(set) var problem: Problem?
    /// Why, when ``problem`` is `clockRefused`.
    public internal(set) var clockRefusal: ClockRefusal?
    public internal(set) var clock: ClockStatus?
    /// What the clock button does now. `nil` means no button.
    public internal(set) var clockAction: ClockAction?
    public internal(set) var isClocking = false
}

/// The logic of a My shifts screen, the same as on Android. Draw your own with it, or use
/// `MyShiftsView`.
@MainActor
public final class MyShiftsModel: ObservableObject {
    @Published public private(set) var state = MyShiftsState()
    private let bridge: Unchecked<MyShiftsBridge>

    /// - Parameter clockInOpens: how long before a shift the clock-in button appears.
    public init(_ scheduling: SchedulingClient, clockInOpens: TimeInterval = 3600, showClock: Bool = true) {
        let bridge = scheduling.bridge.myShifts(clockInOpensSeconds: clockInOpens, showClock: showClock)
        self.bridge = Unchecked(bridge)
        // @Sendable, because Kotlin calls this away from the main thread.
        _ = bridge.watch { @Sendable [weak self] state in
            let state = MyShiftsState(state)
            // A queue keeps the order. Separate tasks would not.
            DispatchQueue.main.async {
                MainActor.assumeIsolated { self?.state = state }
            }
        }
    }

    deinit { bridge.value.close() }

    /// Call it when the screen opens and each time it comes back to the front.
    public func refresh() { bridge.value.refresh() }
    /// Reads the next four weeks.
    public func loadMore() { bridge.value.loadMore() }
    /// Does what ``MyShiftsState/clockAction`` says. The time is that of the tap.
    public func tapClock() { bridge.value.tapClock() }
    /// The person has seen the problem.
    public func dismissProblem() { bridge.value.dismissProblem() }
}

private extension MyShiftsState {
    init(_ state: TraceSourceKit.MyShiftsState) {
        days = state.days.map { Day(date: CalendarDay($0.date), shifts: $0.shifts.map(Shift.init)) }
        isLoading = state.isLoading
        isLoadingMore = state.isLoadingMore
        savedAt = state.savedAt.map { Date($0) }
        clockRefusal = state.clockRefusal.map(ClockRefusal.init)
        clock = state.clock.map(ClockStatus.init)
        isClocking = state.isClocking
        problem = state.problem.map {
            switch $0 {
            case .offline: .offline
            case .signinneeded: .signInNeeded
            case .notallowed: .notAllowed
            case .clockrefused: .clockRefused
            default: .other
            }
        }
        clockAction = switch state.clockAction {
        case let action as ClockActionClockIn: .clockIn(Shift(action.shift))
        case let action as ClockActionClockOut: .clockOut(since: Date(action.since))
        default: nil
        }
    }
}
