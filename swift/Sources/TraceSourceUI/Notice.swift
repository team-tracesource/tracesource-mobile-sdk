import SwiftUI

package extension EnvironmentValues {
    /// True when large text leaves no room for two things on one line.
    var isTight: Bool { dynamicTypeSize >= .xxLarge }
}

/// One line about something that happened, and one thing to do about it.
package struct Notice: View {
    private let text: String
    private let action: String
    private let onAction: () -> Void
    private let theme: TraceSourceTheme

    package init(text: String, action: String, onAction: @escaping () -> Void, theme: TraceSourceTheme) {
        self.text = text
        self.action = action
        self.onAction = onAction
        self.theme = theme
    }

    package var body: some View {
        HStack {
            Text(text).font(theme.font(.subheadline)).foregroundColor(theme.onNotice).padding(.vertical, 8)
            Spacer(minLength: 8)
            TextOnlyButton(text: action, color: theme.onNotice, theme: theme, action: onAction)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 2)
        .background(theme.notice, in: RoundedRectangle(cornerRadius: theme.cardRadius))
    }
}

package struct TextOnlyButton: View {
    private let text: String
    private let color: Color
    private let theme: TraceSourceTheme
    private let action: () -> Void

    package init(text: String, color: Color, theme: TraceSourceTheme, action: @escaping () -> Void) {
        self.text = text
        self.color = color
        self.theme = theme
        self.action = action
    }

    package var body: some View {
        Button(action: action) {
            Text(text).font(theme.font(.subheadline).weight(.semibold)).foregroundColor(color).frame(minHeight: 44)
        }
        .buttonStyle(.plain)
    }
}
