import Foundation
internal import TraceSourceKit

extension TraceSourceCore.Session {
    /// Scheduling for the person in this session.
    public var scheduling: SchedulingClient { SchedulingClient(self) }
}

/// What one person can do with their own schedule. Who it is always comes from the token.
///
/// Every call throws ``TraceSourceError``, or `CancellationError` when its task is cancelled.
public final class SchedulingClient: @unchecked Sendable {
    let bridge: SchedulingBridge
    /// Different for each sign-in.
    package let sessionID: String

    init(_ session: TraceSourceCore.Session) {
        bridge = SchedulingBridge(session: session.bridge)
        sessionID = session.bridge.id
    }

    // MARK: Shifts

    /// Published shifts between two moments, at most 62 days apart. They are saved on the phone, and
    /// the saved copy answers when the server cannot: see ``ShiftList/isOfflineCopy``.
    public func shifts(from: Date, to: Date) async throws -> ShiftList {
        ShiftList(try await answer { self.bridge.shifts(from: from.seconds, to: to.seconds, done: $0) })
    }

    /// Only the copy on the phone: quick, and never a call. `nil` if nothing is saved for `from`.
    public func savedShifts(from: Date, to: Date) async throws -> ShiftList? {
        try await answerIfAny { self.bridge.savedShifts(from: from.seconds, to: to.seconds, done: $0) }.map(ShiftList.init)
    }

    // MARK: Days I cannot work

    public func availability() async throws -> Availability {
        Availability(try await answer { self.bridge.availability(done: $0) })
    }

    /// Marks `date`, or part of it. Marking the same day again replaces it.
    @discardableResult
    public func markUnavailable(_ date: CalendarDay, hours: UnavailableHours? = nil) async throws -> Availability {
        Availability(try await answer {
            self.bridge.markUnavailable(
                day: date.description, start: hours?.start.description, end: hours?.end.description, done: $0
            )
        })
    }

    public func clearUnavailable(_ date: CalendarDay) async throws {
        try await finish { self.bridge.clearUnavailable(day: date.description, done: $0) }
    }

    // MARK: Leave and swaps

    /// Leave and swaps this person asked for, newest first.
    public func requests(cursor: String? = nil) async throws -> TraceSourceCore.Page<StaffRequest> {
        let page = try await answer { self.bridge.requests(cursor: cursor, done: $0) }
        return TraceSourceCore.Page(items: page.items.map { StaffRequest($0) }, nextCursor: page.nextCursor)
    }

    /// Asks a manager for leave. There is no field for a reason, on purpose.
    @discardableResult
    public func requestLeave(
        firstDay: CalendarDay,
        lastDay: CalendarDay,
        key: TraceSourceCore.IdempotencyKey = .init()
    ) async throws -> StaffRequest {
        StaffRequest(try await answer {
            self.bridge.requestLeave(
                firstDay: firstDay.description, lastDay: lastDay.description, key: key.value, done: $0
            )
        })
    }

    /// Takes back leave or a swap offer that is not decided yet.
    public func withdrawRequest(id: String) async throws {
        try await finish { self.bridge.withdrawRequest(id: id, done: $0) }
    }

    /// Colleagues' shifts this person may take, earliest first.
    public func swapOffers(cursor: String? = nil) async throws -> TraceSourceCore.Page<SwapOffer> {
        let page = try await answer { self.bridge.swapOffers(cursor: cursor, done: $0) }
        return TraceSourceCore.Page(items: page.items.map { SwapOffer($0) }, nextCursor: page.nextCursor)
    }

    /// Offers one of the person's own shifts. It stays theirs until the swap is approved.
    @discardableResult
    public func offerShift(id: String, key: TraceSourceCore.IdempotencyKey = .init()) async throws -> StaffRequest {
        StaffRequest(try await answer { self.bridge.offerShift(shiftId: id, key: key.value, done: $0) })
    }

    /// Takes a colleague's shift. First come, first served: an error of kind `conflict` with
    /// `OFFER_GONE` means someone was faster, `SWAP_BREAKS_RULES` that it no longer fits.
    @discardableResult
    public func takeSwapOffer(id: String, key: TraceSourceCore.IdempotencyKey = .init()) async throws -> StaffRequest {
        StaffRequest(try await answer { self.bridge.takeSwapOffer(id: id, key: key.value, done: $0) })
    }

    // MARK: Clocking in and out

    /// Saves the tap on the phone, then tries to send it. Offline it answers `.waiting`, and
    /// ``sendWaitingClocks()`` sends it later with this same time.
    @discardableResult
    public func clockIn(shiftID: String? = nil, at: Date = Date()) async throws -> ClockDelivery {
        ClockDelivery(try await answer { self.bridge.clockIn(shiftId: shiftID, at: at.seconds, done: $0) })
    }

    /// See ``clockIn(shiftID:at:)``.
    @discardableResult
    public func clockOut(at: Date = Date()) async throws -> ClockDelivery {
        ClockDelivery(try await answer { self.bridge.clockOut(at: at.seconds, done: $0) })
    }

    /// Sends taps that wait, oldest first. Call it when your app opens or the connection returns.
    /// The server refuses times older than the customer allows, 72 hours unless they chose something else. If taps still wait afterwards, it throws why.
    public func sendWaitingClocks() async throws {
        try await finish { self.bridge.sendWaitingClocks(done: $0) }
    }

    /// Sends waiting taps, then asks the server whether the person is at work.
    @discardableResult
    public func refreshClockStatus() async throws -> ClockStatus {
        ClockStatus(try await answer { self.bridge.refreshClockStatus(done: $0) })
    }

    /// At work or not, now and after every change. It never makes a call.
    public var clockStatus: AsyncStream<ClockStatus> {
        AsyncStream { continuation in
            let task = Unchecked(bridge.watchClockStatus { continuation.yield(ClockStatus($0)) })
            continuation.onTermination = { _ in task.value.cancel() }
        }
    }

    /// Removes a refused tap once the person has seen it. A tap that still waits is kept.
    public func dismissRefusedClock(id: String) async throws {
        try await finish { self.bridge.dismissRefusedClock(id: id, done: $0) }
    }

    /// Clocked time, newest first. Taps that still wait are not in it.
    public func timeEntries(cursor: String? = nil) async throws -> TraceSourceCore.Page<TimeEntry> {
        let page = try await answer { self.bridge.timeEntries(cursor: cursor, done: $0) }
        return TraceSourceCore.Page(items: page.items.map { TimeEntry($0) }, nextCursor: page.nextCursor)
    }
}

private extension Date {
    var seconds: Double { timeIntervalSince1970 }
}

private extension ClockDelivery {
    init(_ delivery: TraceSourceKit.ClockDelivery) { self = delivery == .sent ? .sent : .waiting }
}
