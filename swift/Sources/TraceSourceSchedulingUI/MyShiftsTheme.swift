import SwiftUI

/// The look of the screen. The defaults follow the system, light and dark.
public struct MyShiftsTheme: Sendable {
    public var background: Color
    public var card: Color
    public var text: Color
    public var quietText: Color
    public var accent: Color
    public var onAccent: Color
    public var notice: Color
    public var onNotice: Color
    public var cardRadius: CGFloat
    public var buttonRadius: CGFloat
    /// Your own font for each text style, for example `{ .custom("Outfit", size: 17, relativeTo: $0) }`.
    public var font: @Sendable (Font.TextStyle) -> Font

    public init(
        background: Color? = nil,
        card: Color? = nil,
        text: Color = .primary,
        quietText: Color = .secondary,
        accent: Color = .accentColor,
        onAccent: Color = .white,
        notice: Color = .orange.opacity(0.18),
        onNotice: Color = .primary,
        cardRadius: CGFloat = 16,
        buttonRadius: CGFloat = 14,
        font: @escaping @Sendable (Font.TextStyle) -> Font = { .system($0) }
    ) {
        self.background = background ?? .screen
        self.card = card ?? .shiftCard
        self.text = text
        self.quietText = quietText
        self.accent = accent
        self.onAccent = onAccent
        self.notice = notice
        self.onNotice = onNotice
        self.cardRadius = cardRadius
        self.buttonRadius = buttonRadius
        self.font = font
    }
}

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
    public var clockRefused = "Your clock time was not accepted. Ask your manager."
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

private extension Color {
    #if os(iOS)
    static var screen: Color { Color(uiColor: .systemGroupedBackground) }
    static var shiftCard: Color { Color(uiColor: .secondarySystemGroupedBackground) }
    #else
    static var screen: Color { Color(red: 0.95, green: 0.95, blue: 0.97) }
    static var shiftCard: Color { .white }
    #endif
}
