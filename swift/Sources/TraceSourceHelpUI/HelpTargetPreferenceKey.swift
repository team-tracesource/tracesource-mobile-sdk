import SwiftUI
import TraceSourceHelp

/// Anchor preference entry pairing a structural screen target with its resolved SwiftUI bounds.
package struct HelpTargetAnchor: Equatable {
    package let target: HelpScreenTarget
    package let bounds: Anchor<CGRect>

    package static func == (lhs: HelpTargetAnchor, rhs: HelpTargetAnchor) -> Bool {
        lhs.target == rhs.target
    }
}

package struct HelpTargetPreferenceKey: PreferenceKey {
    package static let defaultValue: [HelpTargetAnchor] = []

    package static func reduce(value: inout [HelpTargetAnchor], nextValue: () -> [HelpTargetAnchor]) {
        value.append(contentsOf: nextValue())
    }
}

public extension View {
    /// Registers a SwiftUI view as a spotlight walkthrough target for the enclosing ``traceSourceHelp(siteKey:baseUrl:walkthroughs:route:screenTitle:theme:sessionID:)``.
    func traceSourceHelpTarget(
        _ id: String,
        label: String,
        section: String? = nil,
        role: String = "button"
    ) -> some View {
        anchorPreference(key: HelpTargetPreferenceKey.self, value: .bounds) { anchor in
            [HelpTargetAnchor(target: HelpScreenTarget(id: id, label: label, role: role, section: section), bounds: anchor)]
        }
    }
}
