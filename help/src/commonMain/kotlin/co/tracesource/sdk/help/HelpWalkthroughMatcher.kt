package co.tracesource.sdk.help

import kotlin.math.ln

/** Result of deterministic on-device matching (0 AI credits). */
public sealed interface HelpMatchResult {
    /** Matched a developer-registered walkthrough. */
    public data class WalkthroughMatch(
        public val walkthrough: HelpWalkthrough,
        public val score: Double,
    ) : HelpMatchResult

    /** Synthesized an instant spotlight walkthrough from live screen targets. */
    public data class SynthesizedTargetMatch(
        public val walkthrough: HelpWalkthrough,
        public val targets: List<HelpScreenTarget>,
        public val score: Double,
    ) : HelpMatchResult

    /** No local walkthrough or on-screen target matched strongly enough. */
    public data object NoMatch : HelpMatchResult
}

/**
 * Deterministic 0-credit BM25 matcher over registered [HelpWalkthrough]s and live [HelpScreenTarget]s.
 *
 * When a user's question matches an on-screen control directly, synthesizes a spotlight guide locally
 * without spending AI credits or requiring network access.
 */
public class HelpWalkthroughMatcher(
    private val minScore: Double = DEFAULT_MIN_SCORE,
    private val k1: Double = 1.5,
    private val b: Double = 0.75,
) {
    public fun match(
        question: String,
        walkthroughs: List<HelpWalkthrough>,
        targets: List<HelpScreenTarget>,
    ): HelpMatchResult {
        val queryTokens = tokenize(question)
        if (queryTokens.isEmpty()) return HelpMatchResult.NoMatch
        val normalizedQuery = queryTokens.joinToString(" ")

        val docs = ArrayList<IndexedDoc>(walkthroughs.size + targets.size)
        for (wt in walkthroughs) {
            if (wt.steps.isEmpty()) continue
            val titleTokens = tokenize(wt.title)
            val bag = ArrayList<String>()
            repeat(3) { bag += titleTokens }
            repeat(2) { bag += tokenize(wt.id) }
            repeat(2) { bag += tokenize(wt.description) }
            for (step in wt.steps) {
                bag += tokenize(step.title)
                bag += tokenize(step.body)
                bag += tokenize(step.targetId)
            }
            if (bag.isNotEmpty()) {
                docs += IndexedDoc.Walkthrough(wt, bag, titleTokens.toSet(), titleTokens.joinToString(" "))
            }
        }
        val cleanTargets = HelpPrivacySanitizer.sanitizeTargets(targets)
        for (target in cleanTargets) {
            val labelTokens = tokenize(target.label)
            val bag = ArrayList<String>()
            repeat(3) { bag += labelTokens }
            repeat(2) { bag += tokenize(target.id) }
            target.section?.let { sec ->
                bag += tokenize(sec)
                bag += tokenize(sec)
            }
            bag += tokenize(target.role)
            if (bag.isNotEmpty()) {
                docs += IndexedDoc.Target(target, bag, labelTokens.toSet(), labelTokens.joinToString(" "))
            }
        }

        if (docs.isEmpty()) return HelpMatchResult.NoMatch

        val docCount = docs.size.toDouble()
        val wtDocs = docs.filterIsInstance<IndexedDoc.Walkthrough>()
        val targetDocs = docs.filterIsInstance<IndexedDoc.Target>()
        val avgWtLen = wtDocs.takeIf { it.isNotEmpty() }?.let { list -> list.sumOf { it.tokens.size }.toDouble() / list.size } ?: 1.0
        val avgTargetLen = targetDocs.takeIf { it.isNotEmpty() }?.let { list -> list.sumOf { it.tokens.size }.toDouble() / list.size } ?: 1.0
        val docFreq = HashMap<String, Int>()
        val uniqueQuery = queryTokens.distinct()
        for (term in uniqueQuery) {
            var count = 0
            for (doc in docs) {
                if (term in doc.termFreq) count++
            }
            docFreq[term] = count
        }

        var bestWalkthrough: Pair<HelpWalkthrough, Double>? = null
        val scoredTargets = ArrayList<Pair<HelpScreenTarget, Double>>()

        for (doc in docs) {
            val docLen = doc.tokens.size.toDouble()
            val avgDocLen = when (doc) {
                is IndexedDoc.Walkthrough -> avgWtLen
                is IndexedDoc.Target -> avgTargetLen
            }
            var score = 0.0
            var matchedTerms = 0
            var matchedPrimaryTerms = 0
            for (term in uniqueQuery) {
                val tf = doc.termFreq[term] ?: continue
                matchedTerms++
                if (term in doc.primaryTokens) matchedPrimaryTerms++
                val df = docFreq[term] ?: 0
                // Lucene smooth BM25 IDF stays positive even on small single-item screens.
                val idf = ln(1.0 + (docCount - df + 0.5) / (df + 0.5))
                val num = tf * (k1 + 1.0)
                val den = tf + k1 * (1.0 - b + b * (docLen / avgDocLen))
                score += idf * (num / den)
            }
            if (matchedTerms == 0) continue
            // Reject coincidental single-word body hits on multi-word questions.
            if (uniqueQuery.size >= 3 && matchedTerms < 2 && matchedPrimaryTerms == 0) continue

            // Phrase coverage bonus when the normalized title/label matches the query terms directly.
            val coverage = matchedTerms.toDouble() / uniqueQuery.size.toDouble()
            if (doc.primaryPhrase.isNotEmpty() &&
                (normalizedQuery.contains(doc.primaryPhrase) || doc.primaryPhrase.contains(normalizedQuery))
            ) {
                score += 1.25
            }
            score *= (0.35 + 0.65 * coverage)

            when (doc) {
                is IndexedDoc.Walkthrough -> {
                    val boosted = score * 1.2 // Prefer authored walkthroughs when both match well.
                    if (bestWalkthrough == null || boosted > bestWalkthrough.second) {
                        bestWalkthrough = doc.walkthrough to boosted
                    }
                }
                is IndexedDoc.Target -> {
                    scoredTargets += doc.target to score
                }
            }
        }

        scoredTargets.sortByDescending { it.second }
        val topTarget = scoredTargets.firstOrNull()

        val wtScore = bestWalkthrough?.second ?: 0.0
        val targetScore = topTarget?.second ?: 0.0

        if (bestWalkthrough != null && wtScore >= minScore && wtScore >= targetScore) {
            return HelpMatchResult.WalkthroughMatch(bestWalkthrough.first, wtScore)
        }

        if (topTarget != null && targetScore >= minScore) {
            val selected = scoredTargets
                .filter { it.second >= maxOf(minScore, targetScore * 0.65) }
                .take(MAX_SYNTHESIZED_STEPS)
                .map { it.first }
            val synthesized = synthesizeWalkthrough(selected)
            return HelpMatchResult.SynthesizedTargetMatch(synthesized, selected, targetScore)
        }

        return HelpMatchResult.NoMatch
    }

    internal fun tokenize(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        // Split camelCase boundaries before splitting non-alphanumeric separators.
        val separated = text.replace(CAMEL_SPLIT, "$1 $2")
        return TOKEN_SPLIT.split(separated)
            .asSequence()
            .map { it.lowercase().trim() }
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .map(::stem)
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .toList()
    }

    private fun stem(word: String): String = when {
        word.length > 5 && word.endsWith("ing") -> word.dropLast(3)
        word.length > 4 && word.endsWith("ies") -> word.dropLast(3) + "y"
        word.length > 4 && word.endsWith("es") && (word.endsWith("ses") || word.endsWith("ches") || word.endsWith("shes")) ->
            word.dropLast(2)
        word.length > 4 && word.endsWith("ed") -> word.dropLast(2)
        word.length > 3 && word.endsWith("s") && !word.endsWith("ss") -> word.dropLast(1)
        else -> word
    }

    private fun synthesizeWalkthrough(targets: List<HelpScreenTarget>): HelpWalkthrough {
        val primary = targets.first()
        val steps = targets.map { target ->
            val sectionText = target.section?.let { " in $it" }.orEmpty()
            val actionVerb = when (target.role) {
                "input", "textfield", "search" -> "Use"
                "tab" -> "Open"
                "switch", "toggle", "checkbox" -> "Toggle"
                else -> "Tap"
            }
            HelpWalkthroughStep(
                targetId = target.id,
                title = target.label,
                body = "$actionVerb \"${target.label}\"$sectionText highlighted on this screen.",
            )
        }
        return HelpWalkthrough(
            id = "local-target:${primary.id}",
            title = "Find ${primary.label}",
            description = "Spotlight guide for on-screen controls.",
            steps = steps,
        )
    }

    private sealed class IndexedDoc(
        val tokens: List<String>,
        val primaryTokens: Set<String>,
        val primaryPhrase: String,
    ) {
        val termFreq: Map<String, Int> = tokens.groupingBy { it }.eachCount()

        class Walkthrough(
            val walkthrough: HelpWalkthrough,
            tokens: List<String>,
            primaryTokens: Set<String>,
            primaryPhrase: String,
        ) : IndexedDoc(tokens, primaryTokens, primaryPhrase)

        class Target(
            val target: HelpScreenTarget,
            tokens: List<String>,
            primaryTokens: Set<String>,
            primaryPhrase: String,
        ) : IndexedDoc(tokens, primaryTokens, primaryPhrase)
    }

    public companion object {
        public const val DEFAULT_MIN_SCORE: Double = 0.65
        private const val MAX_SYNTHESIZED_STEPS: Int = 3
        private val CAMEL_SPLIT = Regex("([a-z0-9])([A-Z])")
        private val TOKEN_SPLIT = Regex("[^A-Za-z0-9]+")
        private val STOP_WORDS: Set<String> = setOf(
            "do", "to", "is", "it", "my", "me", "of", "at", "by", "an", "as", "be", "or", "if", "so", "we", "us", "am",
            "the", "and", "for", "with", "how", "can", "where", "what", "when", "why", "who",
            "does", "did", "are", "was", "were", "this", "that", "these", "those", "from",
            "into", "onto", "about", "please", "help", "show", "find", "need", "want", "would",
            "could", "should", "have", "has", "had", "not", "you", "your", "our", "their", "its",
            "button", "click", "tap", "press", "screen", "page",
            "last", "first", "next", "new", "get", "use", "make", "see", "just", "very", "more", "some", "any",
        )
    }
}
