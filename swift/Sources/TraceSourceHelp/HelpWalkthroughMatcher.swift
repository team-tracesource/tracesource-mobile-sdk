import Foundation

/// Result of deterministic on-device matching (0 AI credits).
public enum HelpMatchResult: Sendable, Equatable {
    case walkthrough(HelpWalkthrough, score: Double)
    case synthesizedTarget(HelpWalkthrough, targets: [HelpScreenTarget], score: Double)
    case noMatch
}

/// Deterministic 0-credit BM25 matcher over registered walkthroughs and live screen targets.
public struct HelpWalkthroughMatcher: Sendable {
    public static let defaultMinScore: Double = 0.65

    private let minScore: Double
    private let k1: Double
    private let b: Double

    public init(minScore: Double = HelpWalkthroughMatcher.defaultMinScore, k1: Double = 1.5, b: Double = 0.75) {
        self.minScore = minScore
        self.k1 = k1
        self.b = b
    }

    public func match(
        question: String,
        walkthroughs: [HelpWalkthrough],
        targets: [HelpScreenTarget]
    ) -> HelpMatchResult {
        let queryTokens = tokenize(question)
        guard !queryTokens.isEmpty else { return .noMatch }
        let normalizedQuery = queryTokens.joined(separator: " ")

        var docs: [IndexedDoc] = []
        for wt in walkthroughs where !wt.steps.isEmpty {
            var bag: [String] = []
            let titleTokens = tokenize(wt.title)
            let idTokens = tokenize(wt.id)
            let descTokens = tokenize(wt.description)
            for _ in 0..<3 { bag.append(contentsOf: titleTokens) }
            for _ in 0..<2 { bag.append(contentsOf: idTokens) }
            for _ in 0..<2 { bag.append(contentsOf: descTokens) }
            for step in wt.steps {
                bag.append(contentsOf: tokenize(step.title))
                bag.append(contentsOf: tokenize(step.body))
                bag.append(contentsOf: tokenize(step.targetID))
            }
            if !bag.isEmpty {
                docs.append(
                    IndexedDoc(
                        kind: .walkthrough(wt),
                        tokens: bag,
                        primaryTokens: Set(titleTokens),
                        primaryPhrase: titleTokens.joined(separator: " ")
                    )
                )
            }
        }

        let cleanTargets = HelpPrivacySanitizer.sanitizeTargets(targets)
        for target in cleanTargets {
            var bag: [String] = []
            let labelTokens = tokenize(target.label)
            let idTokens = tokenize(target.id)
            for _ in 0..<3 { bag.append(contentsOf: labelTokens) }
            for _ in 0..<2 { bag.append(contentsOf: idTokens) }
            if let section = target.section {
                let secTokens = tokenize(section)
                bag.append(contentsOf: secTokens)
                bag.append(contentsOf: secTokens)
            }
            bag.append(contentsOf: tokenize(target.role))
            if !bag.isEmpty {
                docs.append(
                    IndexedDoc(
                        kind: .target(target),
                        tokens: bag,
                        primaryTokens: Set(labelTokens),
                        primaryPhrase: labelTokens.joined(separator: " ")
                    )
                )
            }
        }

        guard !docs.isEmpty else { return .noMatch }

        let docCount = Double(docs.count)
        let wtLens = docs.compactMap { doc -> Int? in
            if case .walkthrough = doc.kind { return doc.tokens.count } else { return nil }
        }
        let targetLens = docs.compactMap { doc -> Int? in
            if case .target = doc.kind { return doc.tokens.count } else { return nil }
        }
        let avgWtLen = wtLens.isEmpty ? 1.0 : Double(wtLens.reduce(0, +)) / Double(wtLens.count)
        let avgTargetLen = targetLens.isEmpty ? 1.0 : Double(targetLens.reduce(0, +)) / Double(targetLens.count)

        var uniqueQuery: [String] = []
        var seenQ = Set<String>()
        for token in queryTokens where seenQ.insert(token).inserted {
            uniqueQuery.append(token)
        }

        var docFreq: [String: Int] = [:]
        for term in uniqueQuery {
            docFreq[term] = docs.reduce(0) { $0 + ($1.termFreq[term] != nil ? 1 : 0) }
        }

        var bestWalkthrough: (HelpWalkthrough, Double)?
        var scoredTargets: [(HelpScreenTarget, Double)] = []

        for doc in docs {
            let docLen = Double(doc.tokens.count)
            let avgDocLen: Double
            switch doc.kind {
            case .walkthrough: avgDocLen = avgWtLen
            case .target: avgDocLen = avgTargetLen
            }
            var score = 0.0
            var matchedTerms = 0
            var matchedPrimaryTerms = 0
            for term in uniqueQuery {
                guard let tfInt = doc.termFreq[term] else { continue }
                matchedTerms += 1
                if doc.primaryTokens.contains(term) { matchedPrimaryTerms += 1 }
                let tf = Double(tfInt)
                let df = Double(docFreq[term] ?? 0)
                let idf = log(1.0 + (docCount - df + 0.5) / (df + 0.5))
                let num = tf * (k1 + 1.0)
                let den = tf + k1 * (1.0 - b + b * (docLen / avgDocLen))
                score += idf * (num / den)
            }
            guard matchedTerms > 0 else { continue }
            if uniqueQuery.count >= 3 && matchedTerms < 2 && matchedPrimaryTerms == 0 { continue }

            let coverage = Double(matchedTerms) / Double(uniqueQuery.count)
            if !doc.primaryPhrase.isEmpty &&
                (normalizedQuery.contains(doc.primaryPhrase) || doc.primaryPhrase.contains(normalizedQuery))
            {
                score += 1.25
            }
            score *= (0.35 + 0.65 * coverage)

            switch doc.kind {
            case .walkthrough(let wt):
                let boosted = score * 1.2
                if bestWalkthrough == nil || boosted > bestWalkthrough!.1 {
                    bestWalkthrough = (wt, boosted)
                }
            case .target(let target):
                scoredTargets.append((target, score))
            }
        }

        scoredTargets.sort { $0.1 > $1.1 }
        let topTarget = scoredTargets.first
        let wtScore = bestWalkthrough?.1 ?? 0.0
        let targetScore = topTarget?.1 ?? 0.0

        if let best = bestWalkthrough, wtScore >= minScore, wtScore >= targetScore {
            return .walkthrough(best.0, score: wtScore)
        }

        if let top = topTarget, targetScore >= minScore {
            let threshold = max(minScore, targetScore * 0.65)
            let selected = scoredTargets.filter { $0.1 >= threshold }.prefix(3).map(\.0)
            let synthesized = synthesizeWalkthrough(targets: selected)
            return .synthesizedTarget(synthesized, targets: selected, score: top.1)
        }

        return .noMatch
    }

    func tokenize(_ text: String) -> [String] {
        guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return [] }
        let range = NSRange(text.startIndex..<text.endIndex, in: text)
        let separated = Self.camelSplitRegex.stringByReplacingMatches(in: text, range: range, withTemplate: "$1 $2")
        let sepRange = NSRange(separated.startIndex..<separated.endIndex, in: separated)
        let cleaned = Self.nonAlnumRegex.stringByReplacingMatches(in: separated, range: sepRange, withTemplate: " ")
        return cleaned
            .lowercased()
            .split(separator: " ")
            .map(String.init)
            .filter { $0.count >= 2 && !Self.stopWords.contains($0) }
            .map(stem)
            .filter { $0.count >= 2 && !Self.stopWords.contains($0) }
    }

    private func stem(_ word: String) -> String {
        if word.count > 5 && word.hasSuffix("ing") { return String(word.dropLast(3)) }
        if word.count > 4 && word.hasSuffix("ies") { return String(word.dropLast(3)) + "y" }
        if word.count > 4 && (word.hasSuffix("ses") || word.hasSuffix("ches") || word.hasSuffix("shes")) {
            return String(word.dropLast(2))
        }
        if word.count > 4 && word.hasSuffix("ed") { return String(word.dropLast(2)) }
        if word.count > 3 && word.hasSuffix("s") && !word.hasSuffix("ss") { return String(word.dropLast(1)) }
        return word
    }

    private func synthesizeWalkthrough(targets: [HelpScreenTarget]) -> HelpWalkthrough {
        let primary = targets[0]
        let steps = targets.map { target -> HelpWalkthroughStep in
            let sectionText = target.section.map { " in \($0)" } ?? ""
            let verb: String
            switch target.role {
            case "input", "textfield", "search": verb = "Use"
            case "tab": verb = "Open"
            case "switch", "toggle", "checkbox": verb = "Toggle"
            default: verb = "Tap"
            }
            return HelpWalkthroughStep(
                targetID: target.id,
                title: target.label,
                body: "\(verb) \"\(target.label)\"\(sectionText) highlighted on this screen."
            )
        }
        return HelpWalkthrough(
            id: "local-target:\(primary.id)",
            title: "Find \(primary.label)",
            description: "Spotlight guide for on-screen controls.",
            steps: steps
        )
    }

    private struct IndexedDoc {
        enum Kind {
            case walkthrough(HelpWalkthrough)
            case target(HelpScreenTarget)
        }
        let kind: Kind
        let tokens: [String]
        let primaryTokens: Set<String>
        let primaryPhrase: String
        let termFreq: [String: Int]

        init(kind: Kind, tokens: [String], primaryTokens: Set<String>, primaryPhrase: String) {
            self.kind = kind
            self.tokens = tokens
            self.primaryTokens = primaryTokens
            self.primaryPhrase = primaryPhrase
            var counts: [String: Int] = [:]
            for t in tokens { counts[t, default: 0] += 1 }
            self.termFreq = counts
        }
    }

    private static let camelSplitRegex = try! NSRegularExpression(pattern: "([a-z0-9])([A-Z])")
    private static let nonAlnumRegex = try! NSRegularExpression(pattern: "[^A-Za-z0-9]+")
    private static let stopWords: Set<String> = [
        "do", "to", "is", "it", "my", "me", "of", "at", "by", "an", "as", "be", "or", "if", "so", "we", "us", "am",
        "the", "and", "for", "with", "how", "can", "where", "what", "when", "why", "who",
        "does", "did", "are", "was", "were", "this", "that", "these", "those", "from",
        "into", "onto", "about", "please", "help", "show", "find", "need", "want", "would",
        "could", "should", "have", "has", "had", "not", "you", "your", "our", "their", "its",
        "button", "click", "tap", "press", "screen", "page",
        "last", "first", "next", "new", "get", "use", "make", "see", "just", "very", "more", "some", "any",
    ]
}
