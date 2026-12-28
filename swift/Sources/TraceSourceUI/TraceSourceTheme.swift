import SwiftUI

/// The look of every TraceSource screen. The defaults follow the system, light and dark. A colour you set is used in both.
public struct TraceSourceTheme: Sendable {
    public var background: Color
    public var card: Color
    public var text: Color
    public var quietText: Color
    /// Thin lines between things.
    public var line: Color
    public var accent: Color
    public var onAccent: Color
    public var notice: Color
    public var onNotice: Color
    public var states: StateColors
    /// Around the camera picture.
    public var cameraBackground: Color
    public var onCamera: Color
    public var cardRadius: CGFloat
    public var buttonRadius: CGFloat
    /// Your own font for each text style, for example `{ .custom("Outfit", size: 17, relativeTo: $0) }`.
    public var font: @Sendable (Font.TextStyle) -> Font

    public init(
        background: Color? = nil,
        card: Color? = nil,
        text: Color = .primary,
        quietText: Color = .secondary,
        line: Color = .primary.opacity(0.15),
        accent: Color = .accentColor,
        onAccent: Color = .white,
        notice: Color? = nil,
        onNotice: Color = .primary,
        states: StateColors = StateColors(),
        cameraBackground: Color? = nil,
        onCamera: Color = .white,
        cardRadius: CGFloat = 16,
        buttonRadius: CGFloat = 14,
        font: @escaping @Sendable (Font.TextStyle) -> Font = { .system($0) }
    ) {
        self.background = background ?? .screen
        self.card = card ?? .screenCard
        self.text = text
        self.quietText = quietText
        self.line = line
        self.accent = accent
        self.onAccent = onAccent
        self.notice = notice ?? Color(light: 0xFDE9D0, dark: 0x4A2F10)
        self.onNotice = onNotice
        self.states = states
        self.cameraBackground = cameraBackground ?? Color(rgb: 0x1C1917)
        self.onCamera = onCamera
        self.cardRadius = cardRadius
        self.buttonRadius = buttonRadius
        self.font = font
    }
}

/// Right, wrong and not sure. Each has a strong colour, and a soft one that the strong one is readable on.
public struct StateColors: Sendable {
    public var good, goodTint, wrong, wrongTint, unsure, unsureTint: Color

    public init(
        good: Color? = nil, goodTint: Color? = nil,
        wrong: Color? = nil, wrongTint: Color? = nil,
        unsure: Color? = nil, unsureTint: Color? = nil
    ) {
        self.good = good ?? Color(light: 0x15803D, dark: 0x86EFAC)
        self.goodTint = goodTint ?? Color(light: 0xDCFCE7, dark: 0x14351F)
        self.wrong = wrong ?? Color(light: 0xBE123C, dark: 0xFDA4AF)
        self.wrongTint = wrongTint ?? Color(light: 0xFFE4E6, dark: 0x4C1420)
        self.unsure = unsure ?? Color(light: 0x92400E, dark: 0xFCD34D)
        self.unsureTint = unsureTint ?? Color(light: 0xFEF3C7, dark: 0x45290A)
    }
}

package extension Color {
    init(rgb: UInt32) {
        func part(_ shift: UInt32) -> Double { Double((rgb >> shift) & 0xFF) / 255 }
        self.init(.sRGB, red: part(16), green: part(8), blue: part(0))
    }
}

private extension Color {
    #if os(iOS)
    init(light: UInt32, dark: UInt32) {
        self.init(uiColor: UIColor { UIColor(Color(rgb: $0.userInterfaceStyle == .dark ? dark : light)) })
    }
    static var screen: Color { Color(uiColor: .systemGroupedBackground) }
    static var screenCard: Color { Color(uiColor: .secondarySystemGroupedBackground) }
    #else
    init(light: UInt32, dark: UInt32) {
        self.init(nsColor: NSColor(name: nil) { NSColor(Color(rgb: $0.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua ? dark : light)) })
    }
    static var screen: Color { Color(light: 0xF2F2F7, dark: 0x000000) }
    static var screenCard: Color { Color(light: 0xFFFFFF, dark: 0x1C1C1E) }
    #endif
}
