import Foundation

/// Strips PII and enforces structural limits before screen context leaves the phone.
public enum HelpPrivacySanitizer {
    public static let maxLabelLength = 64
    public static let maxSectionLength = 64
    public static let maxScreenTitleLength = 64
    public static let maxRouteLength = 128
    public static let maxRoleLength = 32
    public static let maxTargets = 40

    private static let safeTargetIDRegex = try! NSRegularExpression(pattern: "^[A-Za-z0-9._:-]{1,64}$")
    private static let safeRoleRegex = try! NSRegularExpression(pattern: "^[a-z0-9_-]{1,32}$")
    private static let emailRegex = try! NSRegularExpression(pattern: "[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}")
    private static let phoneRegex = try! NSRegularExpression(
        pattern: "(?<![A-Za-z0-9])(?:\\+\\d{1,3}[\\s.\\-]?)?(?:\\(\\d{2,4}\\)[\\s.\\-]?|\\d{2,4}[\\s.\\-])\\d{3,4}[\\s.\\-]?\\d{3,4}(?![A-Za-z0-9])|(?<!\\d)\\+?\\d{9,15}(?!\\d)"
    )
    private static let tokenRegex = try! NSRegularExpression(
        pattern: "\\b(?:ts_(?:sk|pk)_[A-Za-z0-9_\\-]+|Bearer\\s+[A-Za-z0-9._\\-]+)\\b",
        options: [.caseInsensitive]
    )
    private static let whitespaceRegex = try! NSRegularExpression(pattern: "\\s+")

    public static func isValidTargetID(_ id: String) -> Bool {
        let trimmed = id.trimmingCharacters(in: .whitespacesAndNewlines)
        guard matchesEntire(safeTargetIDRegex, in: trimmed) else { return false }
        if hasMatch(emailRegex, in: trimmed) || hasMatch(phoneRegex, in: trimmed) || hasMatch(tokenRegex, in: trimmed) {
            return false
        }
        return true
    }

    public static func sanitizeTargetID(_ raw: String) -> String? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        return isValidTargetID(trimmed) ? trimmed : nil
    }

    public static func sanitizeText(_ raw: String, maxLength: Int = maxLabelLength) -> String {
        var text = raw
        text = replace(emailRegex, in: text, with: " ")
        text = replace(tokenRegex, in: text, with: " ")
        text = replace(phoneRegex, in: text, with: " ")
        text = replace(whitespaceRegex, in: text, with: " ")
        text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.count <= maxLength { return text }
        return String(text.prefix(maxLength)).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    public static func sanitizeRoute(_ raw: String) -> String {
        let base = raw.split(separator: "?", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? raw
        let noFragment = base.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? base
        let clean = sanitizeText(noFragment, maxLength: maxRouteLength)
        return clean.isEmpty ? "/" : clean
    }

    public static func sanitizeTarget(_ target: HelpScreenTarget) -> HelpScreenTarget? {
        guard let id = sanitizeTargetID(target.id) else { return nil }
        let label = sanitizeText(target.label, maxLength: maxLabelLength)
        guard !label.isEmpty else { return nil }
        let normalizedRole = String(target.role.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().prefix(maxRoleLength))
        let role = matchesEntire(safeRoleRegex, in: normalizedRole) ? normalizedRole : "button"
        let section: String? = target.section.flatMap {
            let clean = sanitizeText($0, maxLength: maxSectionLength)
            return clean.isEmpty ? nil : clean
        }
        return HelpScreenTarget(id: id, label: label, role: role, section: section)
    }

    public static func sanitizeTargets(_ targets: [HelpScreenTarget]) -> [HelpScreenTarget] {
        var seen = Set<String>()
        var result: [HelpScreenTarget] = []
        result.reserveCapacity(min(targets.count, maxTargets))
        for target in targets {
            if result.count >= maxTargets { break }
            guard let clean = sanitizeTarget(target) else { continue }
            if seen.insert(clean.id).inserted {
                result.append(clean)
            }
        }
        return result
    }

    public static func sanitizeScreenContext(
        screenTitle: String,
        route: String,
        platform: String = "ios-swiftui",
        targets: [HelpScreenTarget],
        availableWalkthroughs: [HelpWalkthrough]
    ) -> HelpScreenContext {
        let summaries: [HelpWalkthroughSummary] = availableWalkthroughs.prefix(maxTargets).compactMap { wt in
            guard let id = sanitizeTargetID(wt.id) else { return nil }
            let title = sanitizeText(wt.title, maxLength: maxLabelLength)
            guard !title.isEmpty else { return nil }
            return HelpWalkthroughSummary(id: id, title: title, stepCount: wt.steps.count)
        }
        return HelpScreenContext(
            screenTitle: sanitizeText(screenTitle, maxLength: maxScreenTitleLength),
            route: sanitizeRoute(route),
            platform: platform,
            targets: sanitizeTargets(targets),
            availableWalkthroughs: summaries
        )
    }

    private static func matchesEntire(_ regex: NSRegularExpression, in text: String) -> Bool {
        let range = NSRange(text.startIndex..<text.endIndex, in: text)
        return regex.firstMatch(in: text, range: range) != nil
    }

    private static func hasMatch(_ regex: NSRegularExpression, in text: String) -> Bool {
        let range = NSRange(text.startIndex..<text.endIndex, in: text)
        return regex.firstMatch(in: text, range: range) != nil
    }

    private static func replace(_ regex: NSRegularExpression, in text: String, with template: String) -> String {
        let range = NSRange(text.startIndex..<text.endIndex, in: text)
        return regex.stringByReplacingMatches(in: text, range: range, withTemplate: template)
    }
}
