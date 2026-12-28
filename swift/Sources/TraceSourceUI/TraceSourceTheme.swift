import SwiftUI

/// The look of every TraceSource screen. The defaults follow the system, light and dark. A colour you set is used in both,
/// and a text colour you leave out stays readable on it.
public struct TraceSourceTheme: Sendable {
    public var background: Color
    public var card: Color
    public var text: Color { get { ownText ?? .primary.readable(on: card, background) } set { ownText = newValue } }
    public var quietText: Color { get { ownQuietText ?? .secondary.readable(on: card, background) } set { ownQuietText = newValue } }
    /// Thin lines between things.
    public var line: Color { get { ownLine ?? text.opacity(0.15) } set { ownLine = newValue } }
    public var accent: Color
    public var onAccent: Color { get { ownOnAccent ?? .white.readable(on: accent) } set { ownOnAccent = newValue } }
    public var notice: Color
    public var onNotice: Color { get { ownOnNotice ?? .primary.readable(on: notice) } set { ownOnNotice = newValue } }
    public var states: StateColors
    /// Around the camera picture.
    public var cameraBackground: Color
    public var onCamera: Color
    public var cardRadius: CGFloat
    public var buttonRadius: CGFloat
    /// Your own font for each text style, for example `{ .custom("Outfit", size: 17, relativeTo: $0) }`.
    public var font: @Sendable (Font.TextStyle) -> Font

    private var ownText, ownQuietText, ownLine, ownOnAccent, ownOnNotice: Color?

    public init(
        background: Color? = nil,
        card: Color? = nil,
        text: Color? = nil,
        quietText: Color? = nil,
        line: Color? = nil,
        accent: Color = .accentColor,
        onAccent: Color? = nil,
        notice: Color? = nil,
        onNotice: Color? = nil,
        states: StateColors = StateColors(),
        cameraBackground: Color? = nil,
        onCamera: Color = .white,
        cardRadius: CGFloat = 16,
        buttonRadius: CGFloat = 14,
        font: @escaping @Sendable (Font.TextStyle) -> Font = { .system($0) }
    ) {
        self.background = background ?? .screen
        self.card = card ?? .screenCard
        ownText = text
        ownQuietText = quietText
        ownLine = line
        self.accent = accent
        ownOnAccent = onAccent
        self.notice = notice ?? Color(light: 0xFDE9D0, dark: 0x4A2F10)
        ownOnNotice = onNotice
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

fileprivate extension Color {
    /// This colour, or black or white where it is hard to read on one of `surfaces`. Worked out again for light and dark.
    func readable(on surfaces: Color...) -> Color {
        let own = Native(self), papers = surfaces.map { Native($0) }
        return Color(dynamic: { resolve in
            let ink = Shade(resolve(own)), papers = papers.map { Shade(resolve($0)) }
            func worst(_ ink: Shade) -> Double { papers.map { ink.contrast(on: $0) }.min() ?? 21 }
            if worst(ink) >= 3 { return own }
            // A quiet colour stays quieter than the main one.
            let strength = ink.alpha < 0.8 ? 0.7 : 1
            return worst(Shade(luminance: 0)) >= worst(Shade(luminance: 1)) ? Native(white: 0, alpha: strength) : Native(white: 1, alpha: strength)
        })
    }

    #if os(iOS)
    typealias Native = UIColor
    init(dynamic: @escaping (@escaping (UIColor) -> UIColor) -> UIColor) {
        self.init(uiColor: UIColor { traits in dynamic { $0.resolvedColor(with: traits) } })
    }
    init(light: UInt32, dark: UInt32) {
        self.init(uiColor: UIColor { UIColor(Color(rgb: $0.userInterfaceStyle == .dark ? dark : light)) })
    }
    static var screen: Color { Color(uiColor: .systemGroupedBackground) }
    static var screenCard: Color { Color(uiColor: .secondarySystemGroupedBackground) }
    #else
    typealias Native = NSColor
    init(dynamic: @escaping (@escaping (NSColor) -> NSColor) -> NSColor) {
        self.init(nsColor: NSColor(name: nil) { look in
            dynamic { color in
                var flat = color
                look.performAsCurrentDrawingAppearance { flat = color.usingColorSpace(.sRGB) ?? color }
                return flat
            }
        })
    }
    init(light: UInt32, dark: UInt32) {
        self.init(nsColor: NSColor(name: nil) { NSColor(Color(rgb: $0.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua ? dark : light)) })
    }
    static var screen: Color { Color(light: 0xF2F2F7, dark: 0x000000) }
    static var screenCard: Color { Color(light: 0xFFFFFF, dark: 0x1C1C1E) }
    #endif
}

/// How light a colour is, by the web's contrast rule.
private struct Shade {
    var luminance: Double
    var alpha = 1.0

    func contrast(on paper: Shade) -> Double {
        let seen = luminance * alpha + paper.luminance * (1 - alpha)
        return (max(seen, paper.luminance) + 0.05) / (min(seen, paper.luminance) + 0.05)
    }
}

private extension Shade {
    init(_ color: Color.Native) {
        var (red, green, blue, alpha) = (CGFloat(0), CGFloat(0), CGFloat(0), CGFloat(1))
        color.getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        func linear(_ part: CGFloat) -> Double { part <= 0.04045 ? part / 12.92 : pow((part + 0.055) / 1.055, 2.4) }
        self.init(luminance: 0.2126 * linear(red) + 0.7152 * linear(green) + 0.0722 * linear(blue), alpha: alpha)
    }
}
