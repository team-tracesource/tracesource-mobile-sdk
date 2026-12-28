import Foundation
@_exported import TraceSourceCore
internal import TraceSourceKit

/// A day on the calendar, without a time or a zone.
public struct CalendarDay: Hashable, Comparable, Sendable, CustomStringConvertible {
    public let year: Int
    public let month: Int
    public let day: Int

    public init(year: Int, month: Int, day: Int) {
        self.year = year
        self.month = month
        self.day = day
    }

    /// The day `date` falls on in `timeZone`.
    public init(_ date: Date, in timeZone: TimeZone) {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        let parts = calendar.dateComponents([.year, .month, .day], from: date)
        self.init(year: parts.year!, month: parts.month!, day: parts.day!)
    }

    /// `yyyy-MM-dd`.
    public var description: String { String(format: "%04d-%02d-%02d", year, month, day) }

    public static func < (a: Self, b: Self) -> Bool { (a.year, a.month, a.day) < (b.year, b.month, b.day) }
}

/// A time on the wall, such as 08:30.
public struct WallTime: Hashable, Sendable, CustomStringConvertible {
    public let hour: Int
    public let minute: Int

    public init(hour: Int, minute: Int) {
        self.hour = hour
        self.minute = minute
    }

    public var description: String { String(format: "%02d:%02d", hour, minute) }
}

/// One of the person's shifts. Show ``startsAt`` and ``endsAt`` in ``timeZone``: that is what the
/// clock on the wall at the site shows.
public struct Shift: Hashable, Identifiable, Sendable {
    public let id: String
    /// Your own id. The API does not hold names, so your app gives the text to show.
    public let roleID: String
    public let siteID: String
    /// The site's zone, not the phone's.
    public let timeZone: TimeZone
    public let startsAt: Date
    public let endsAt: Date
    public let updatedAt: Date

    /// The day it starts, at the site. A night shift belongs to the evening it starts.
    public var day: CalendarDay { CalendarDay(startsAt, in: timeZone) }

    /// True for a night shift.
    public var endsOnLaterDay: Bool { CalendarDay(endsAt, in: timeZone) > day }

    /// Real time worked, so 22:00 to 06:00 is 7 or 9 hours when the clocks change.
    public var duration: TimeInterval { endsAt.timeIntervalSince(startsAt) }
}

/// Shifts, and how much the answer can be trusted.
public struct ShiftList: Sendable {
    /// Earliest first.
    public let shifts: [Shift]
    /// When this came from the server.
    public let savedAt: Date
    /// True when the server could not be reached and this is the copy on the phone.
    public let isOfflineCopy: Bool
    /// The copy may end before the time you asked for. After this moment we do not know.
    public let knownUntil: Date
}

/// Days the person marked as not possible. Marking a day never cancels a shift.
public struct Availability: Sendable {
    /// The zone the days are read in.
    public let timeZone: TimeZone
    public let days: [UnavailableDay]
}

public struct UnavailableDay: Hashable, Sendable {
    public let date: CalendarDay
    /// `nil` means the whole day.
    public let hours: UnavailableHours?
    /// Published shifts the person still has then.
    public let clashingShiftIDs: [String]
}

/// Part of a day. An ``end`` at or before ``start`` means the next day.
public struct UnavailableHours: Hashable, Sendable {
    public let start: WallTime
    public let end: WallTime

    public init(start: WallTime, end: WallTime) {
        self.start = start
        self.end = end
    }
}

/// Leave or a swap.
public struct StaffRequest: Hashable, Identifiable, Sendable {
    public enum Kind: Hashable, Sendable {
        case leave(firstDay: CalendarDay, lastDay: CalendarDay, clashingShiftIDs: [String])
        case swap(shift: Shift, isTaken: Bool)
        /// Something this version does not know yet.
        case unknown
    }

    /// `open`: a swap nobody has taken. `waiting`: a manager must decide.
    public enum Status: Sendable {
        case open, waiting, approved, declined, withdrawn, expired, unknown
    }

    public let id: String
    public let kind: Kind
    public let status: Status
    public let createdAt: Date
    public let decidedAt: Date?
}

/// A colleague's shift this person may take.
public struct SwapOffer: Hashable, Identifiable, Sendable {
    /// The request's id.
    public let id: String
    public let shift: Shift
    public let offeredByName: String?
}

public struct TimeEntry: Hashable, Identifiable, Sendable {
    /// `open`: at work now. `needsCorrection`: never clocked out, so a manager must set the right times.
    public enum Status: Sendable {
        case open, closed, needsCorrection, unknown
    }

    public let id: String
    public let shiftID: String?
    public let clockedInAt: Date
    /// `nil` while ``status`` is `open` or `needsCorrection`.
    public let clockedOutAt: Date?
    public let status: Status
    /// Sent more than five minutes after it happened, for example after being offline.
    public let sentLate: Bool
}

/// What happened to a tap: sent to the server, or waiting on the phone for a connection.
public enum ClockDelivery: Sendable {
    case sent, waiting
}

/// Why the server refused a clock time.
public enum ClockRefusal: Sendable {
    case alreadyClockedIn, notClockedIn
    /// More than five minutes ahead: the phone's clock is wrong.
    case inFuture
    /// Older than the customer allows, 72 hours unless they chose something else.
    case tooOld
    case outBeforeIn
    /// Inside another entry.
    case overlaps
    /// Something else, or newer than this SDK.
    case other
}

/// A tap that has not reached the server.
public struct UnsentClock: Hashable, Identifiable, Sendable {
    public enum Direction: Sendable {
        case `in`, out
    }

    public let id: String
    public let direction: Direction
    /// When the person tapped.
    public let at: Date
    public let shiftID: String?
    /// Set when the server refused it. It is not sent again: tell the person, then call
    /// ``SchedulingClient/dismissRefusedClock(id:)``.
    public let refusedCode: String?
    /// ``refusedCode`` as something to switch on.
    public let refusal: ClockRefusal?
}

/// Whether the person is at work, counting taps that still wait on the phone.
public struct ClockStatus: Hashable, Sendable {
    public let clockedInAt: Date?
    public let shiftID: String?
    public let unsent: [UnsentClock]
    public var isAtWork: Bool { clockedInAt != nil }
}

// MARK: - From Kotlin

extension CalendarDay {
    init(_ date: Kotlinx_datetimeLocalDate) {
        self.init(year: Int(date.year), month: Int(date.month.ordinal) + 1, day: Int(date.day))
    }
}

extension WallTime {
    init(_ time: Kotlinx_datetimeLocalTime) {
        self.init(hour: Int(time.hour), minute: Int(time.minute))
    }
}

extension Shift {
    init(_ shift: TraceSourceKit.Shift) {
        id = shift.id
        roleID = shift.roleId
        siteID = shift.siteId
        timeZone = TimeZone(identifier: shift.timeZone.id)
            ?? TimeZone(secondsFromGMT: Int(SchedulingBridgeKt.utcOffsetSeconds(shift: shift)))!
        startsAt = Date(shift.startsAt)
        endsAt = Date(shift.endsAt)
        updatedAt = Date(shift.updatedAt)
    }
}

extension ShiftList {
    init(_ list: TraceSourceKit.ShiftList) {
        shifts = list.shifts.map(Shift.init)
        savedAt = Date(list.savedAt)
        isOfflineCopy = list.isOfflineCopy
        knownUntil = Date(list.knownUntil)
    }
}

extension Availability {
    init(_ availability: TraceSourceKit.Availability) {
        timeZone = TimeZone(identifier: availability.timeZone.id) ?? .current
        days = availability.days.map { day in
            UnavailableDay(
                date: CalendarDay(day.date),
                hours: day.hours.map { UnavailableHours(start: WallTime($0.start), end: WallTime($0.end)) },
                clashingShiftIDs: day.clashingShiftIds
            )
        }
    }
}

extension StaffRequest {
    init(_ request: TraceSourceKit.StaffRequest) {
        id = request.id
        createdAt = Date(request.createdAt)
        decidedAt = request.decidedAt.map { Date($0) }
        if let leave = request.leave {
            kind = .leave(
                firstDay: CalendarDay(leave.firstDay),
                lastDay: CalendarDay(leave.lastDay),
                clashingShiftIDs: leave.clashingShiftIds
            )
        } else if let swap = request.swap {
            kind = .swap(shift: Shift(swap.shift), isTaken: swap.isTaken)
        } else {
            kind = .unknown
        }
        status = switch request.status {
        case .open: .open
        case .waiting: .waiting
        case .approved: .approved
        case .declined: .declined
        case .withdrawn: .withdrawn
        case .expired: .expired
        default: .unknown
        }
    }
}

extension SwapOffer {
    init(_ offer: TraceSourceKit.SwapOffer) {
        id = offer.requestId
        shift = Shift(offer.shift)
        offeredByName = offer.offeredByName
    }
}

extension TimeEntry {
    init(_ entry: TraceSourceKit.TimeEntry) {
        id = entry.id
        shiftID = entry.shiftId
        clockedInAt = Date(entry.clockedInAt)
        clockedOutAt = entry.clockedOutAt.map { Date($0) }
        status = switch entry.status {
        case .open: .open
        case .closed: .closed
        case .needscorrection: .needsCorrection
        default: .unknown
        }
        sentLate = entry.sentLate
    }
}

extension ClockRefusal {
    init(_ refusal: TraceSourceKit.ClockRefusal) {
        self = switch refusal {
        case .alreadyclockedin: .alreadyClockedIn
        case .notclockedin: .notClockedIn
        case .infuture: .inFuture
        case .tooold: .tooOld
        case .outbeforein: .outBeforeIn
        case .overlaps: .overlaps
        default: .other
        }
    }
}

extension ClockStatus {
    init(_ status: TraceSourceKit.ClockStatus) {
        clockedInAt = status.clockedInAt.map { Date($0) }
        shiftID = status.shiftId
        unsent = status.unsent.map { tap in
            UnsentClock(
                id: tap.id,
                direction: tap.direction == .in ? .in : .out,
                at: Date(tap.at),
                shiftID: tap.shiftId,
                refusedCode: tap.refusedCode,
                refusal: tap.refusal.map(ClockRefusal.init)
            )
        }
    }
}
