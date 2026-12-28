import SwiftUI

/// Large enough for a gloved thumb.
let touch: CGFloat = 56

enum TextKind { case title, name, body, small }

struct Words: View {
    @Environment(\.look) private var look
    let text: String
    var kind = TextKind.body
    var ink: Color?

    var body: some View {
        Text(text).font(font).foregroundColor(ink ?? look.theme.text)
    }

    private var font: Font {
        switch kind {
        case .title: look.theme.font(.title2).weight(.medium)
        case .name: look.theme.font(.body).weight(.medium)
        case .body: look.theme.font(.body)
        case .small: look.theme.font(.subheadline).weight(.medium)
        }
    }
}

struct LineDrawing: View {
    let drawing: Drawing
    let ink: Color
    var size: CGFloat = 112

    var body: some View {
        Path { path in
            for line in drawing.lines {
                path.addLines(line.map { CGPoint(x: CGFloat($0.x) * size, y: CGFloat($0.y) * size) })
            }
        }
        .stroke(ink, style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

struct SightButton: View {
    @Environment(\.look) private var look
    @Environment(\.isEnabled) private var isOn
    let text: String
    var isMain = false
    let action: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: look.theme.buttonRadius, style: .circular)
        Button(action: action) {
            Words(text: text, kind: .name, ink: isMain ? look.theme.onAccent : look.theme.text)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 20).padding(.vertical, 14)
                .frame(maxWidth: .infinity, minHeight: touch)
                .background(shape.fill(isMain ? look.theme.accent : .clear))
                .overlay(shape.strokeBorder(isMain ? .clear : look.theme.quietText, lineWidth: 1))
                .contentShape(shape)
        }
        .buttonStyle(.plain)
        .opacity(isOn ? 1 : 0.4)
    }
}

struct Tag: View {
    let text: String
    let ink: Color
    let tint: Color

    var body: some View {
        Words(text: text, kind: .small, ink: ink).multilineTextAlignment(.center).padding(.horizontal, 10).padding(.vertical, 5).background(Capsule().fill(tint))
    }
}

/// The bar on top: close, the name, and "Test" for test data.
struct TopBar: View {
    @Environment(\.look) private var look
    let title: String
    var isTest = false
    let ink: Color
    let onClose: (() -> Void)?

    var body: some View {
        HStack(spacing: 4) {
            if let onClose {
                Button(action: onClose) {
                    Image(systemName: "xmark").font(.system(size: 19)).foregroundColor(ink).frame(width: touch, height: touch).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(look.texts.close)
            }
            Words(text: title, kind: .name, ink: ink).lineLimit(2).padding(.leading, onClose == nil ? 20 : 0)
            Spacer()
            if isTest { Tag(text: look.texts.test, ink: look.theme.states.unsure, tint: look.theme.states.unsureTint) }
        }
        .padding(.trailing, 20)
        .frame(minHeight: touch)
    }
}

/// A light screen: the bar, what to see, and the buttons where a thumb reaches. All of it scrolls when the text is large.
struct Sheet<Content: View, Actions: View>: View {
    @Environment(\.look) private var look
    let title: String
    var isTest = false
    let paper: Color
    let onClose: (() -> Void)?
    @ViewBuilder let content: Content
    @ViewBuilder let actions: Actions

    var body: some View {
        GeometryReader { whole in
            ScrollView {
                VStack(spacing: 0) {
                    TopBar(title: title, isTest: isTest, ink: look.theme.text, onClose: onClose)
                    content.padding(.horizontal, 20)
                    Spacer(minLength: 0)
                    VStack(spacing: 12) { actions }.padding(20)
                }
                .frame(maxWidth: 520, minHeight: whole.size.height)
                .frame(maxWidth: .infinity)
            }
        }
        .background(paper.ignoresSafeArea())
    }
}

/// One drawing, one line, and at most one more.
struct Message: View {
    @Environment(\.look) private var look
    let drawing: Drawing
    let title: String
    var note: String?
    var ink: Color?

    var body: some View {
        VStack(spacing: 0) {
            LineDrawing(drawing: drawing, ink: ink ?? look.theme.text)
            Words(text: title, kind: .title).padding(.top, 24)
            if let note { Words(text: note, ink: look.theme.quietText).padding(.top, 8) }
        }
        .multilineTextAlignment(.center)
        .padding(.top, 96)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
        .saysOnAppear([title, note].compactMap { $0 }.joined(separator: ". "))
    }
}

@MainActor
extension View {
    /// Read out when it comes or changes, as nothing on the screen has focus.
    func saysOnAppear(_ text: String) -> some View {
        onAppear { say(text) }.onChange(of: text) { say($0) }
    }
}

@MainActor
private func say(_ text: String) {
    #if os(iOS)
    UIAccessibility.post(notification: .announcement, argument: text)
    #endif
}
