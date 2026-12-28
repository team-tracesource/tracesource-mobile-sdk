import Foundation
import TraceSourceScheduling
@_exported import TraceSourceUI

/// Turns your ids into names. The API holds ids only.
public struct ShiftNames: Sendable {
    public var role: @Sendable (_ roleID: String) -> String
    public var site: @Sendable (_ siteID: String) -> String

    public init(
        role: @escaping @Sendable (_ roleID: String) -> String = { $0 },
        site: @escaping @Sendable (_ siteID: String) -> String = { $0 }
    ) {
        self.role = role
        self.site = site
    }
}

/// Every text on the screen, in English. Change or translate any of them.
public struct MyShiftsTexts: Sendable {
    public var today = "Today"
    public var tomorrow = "Tomorrow"
    public var loading = "Loading shifts"
    public var empty = "No shifts coming up"
    public var showMore = "Show later weeks"
    public var tryAgain = "Try again"
    public var ok = "OK"
    public var offline = "No connection"
    public var notUpdated: @Sendable (_ time: String) -> String = { "Could not update. Saved \($0)" }
    public var signIn = "Sign in again to see your shifts"
    public var notAllowed = "You cannot see this schedule"
    public var refusal: @Sendable (ClockRefusal) -> String = {
        switch $0 {
        case .alreadyClockedIn: "You are already clocked in"
        case .notClockedIn: "You are not clocked in"
        case .inFuture: "Check the clock on this phone"
        case .tooOld: "Too long ago. Ask your manager."
        case .outBeforeIn: "This is before you clocked in"
        case .overlaps: "This overlaps another time. Ask your manager."
        case .other: "Your clock time was not accepted. Ask your manager."
        }
    }
    public var otherProblem = "Something went wrong"
    public var clockIn = "Clock in"
    public var clockOut = "Clock out"
    public var atWorkSince: @Sendable (_ time: String) -> String = { "At work since \($0)" }
    public var willBeSent = "Saved. We send it when you are online."
    public var nextDay = "next day"
    public var hours: @Sendable (_ hours: String) -> String = { "\($0) h" }
    public var localTime: @Sendable (_ city: String) -> String = { "\($0) time" }

    public init() {}
}
