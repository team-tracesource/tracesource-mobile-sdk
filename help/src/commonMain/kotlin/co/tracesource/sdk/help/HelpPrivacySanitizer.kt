package co.tracesource.sdk.help

/**
 * Strips PII and enforces structural limits before screen context leaves the phone.
 *
 * Guarantees:
 * - Strips email addresses, phone numbers, and obvious credential/token shapes.
 * - Caps UI labels, section names, and screen titles at [MAX_LABEL_LENGTH] (64) characters.
 * - Enforces safe structural target IDs matching `[A-Za-z0-9._:-]{1,64}`.
 * - Caps screen targets at [MAX_TARGETS] (40) unique entries.
 */
public object HelpPrivacySanitizer {
    public const val MAX_LABEL_LENGTH: Int = 64
    public const val MAX_SECTION_LENGTH: Int = 64
    public const val MAX_SCREEN_TITLE_LENGTH: Int = 64
    public const val MAX_ROUTE_LENGTH: Int = 128
    public const val MAX_ROLE_LENGTH: Int = 32
    public const val MAX_TARGETS: Int = 40

    private val SAFE_TARGET_ID = Regex("^[A-Za-z0-9._:-]{1,64}$")
    private val SAFE_ROLE = Regex("^[a-z0-9_-]{1,32}$")
    private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
    private val PHONE_REGEX = Regex(
        """(?<![A-Za-z0-9])(?:\+\d{1,3}[\s.\-]?)?(?:\(\d{2,4}\)[\s.\-]?|\d{2,4}[\s.\-])\d{3,4}[\s.\-]?\d{3,4}(?![A-Za-z0-9])|(?<!\d)\+?\d{9,15}(?!\d)""",
    )
    private val TOKEN_REGEX = Regex("""\b(?:ts_(?:sk|pk)_[A-Za-z0-9_\-]+|Bearer\s+[A-Za-z0-9._\-]+)\b""", RegexOption.IGNORE_CASE)
    private val WHITESPACE_REGEX = Regex("""\s+""")

    /** Returns true when [id] is a safe structural identifier containing no spaces or PII characters. */
    public fun isValidTargetId(id: String): Boolean {
        val trimmed = id.trim()
        if (!SAFE_TARGET_ID.matches(trimmed)) return false
        if (EMAIL_REGEX.containsMatchIn(trimmed) || PHONE_REGEX.containsMatchIn(trimmed)) return false
        if (TOKEN_REGEX.containsMatchIn(trimmed)) return false
        return true
    }

    /** Returns the trimmed safe target ID, or null if unsafe or blank. */
    public fun sanitizeTargetId(raw: String): String? {
        val trimmed = raw.trim()
        return trimmed.takeIf { isValidTargetId(it) }
    }

    /** Removes emails, phone numbers, and tokens, collapses whitespace, and caps length. */
    public fun sanitizeText(raw: String, maxLength: Int = MAX_LABEL_LENGTH): String {
        val stripped = raw
            .replace(EMAIL_REGEX, " ")
            .replace(TOKEN_REGEX, " ")
            .replace(PHONE_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
        if (stripped.length <= maxLength) return stripped
        return stripped.take(maxLength).trimEnd()
    }

    /** Strips query strings, fragments, and PII from a route path. */
    public fun sanitizeRoute(raw: String): String {
        val withoutQuery = raw.substringBefore('?').substringBefore('#')
        val clean = sanitizeText(withoutQuery, MAX_ROUTE_LENGTH)
        return clean.ifBlank { "/" }
    }

    /** Sanitizes a single [HelpScreenTarget], returning null if its ID is invalid or label becomes blank. */
    public fun sanitizeTarget(target: HelpScreenTarget): HelpScreenTarget? {
        val id = sanitizeTargetId(target.id) ?: return null
        val label = sanitizeText(target.label, MAX_LABEL_LENGTH)
        if (label.isBlank()) return null
        val normalizedRole = target.role.trim().lowercase().take(MAX_ROLE_LENGTH)
        val role = if (SAFE_ROLE.matches(normalizedRole)) normalizedRole else "button"
        val section = target.section?.let { sanitizeText(it, MAX_SECTION_LENGTH) }?.takeIf { it.isNotBlank() }
        return HelpScreenTarget(id = id, label = label, role = role, section = section)
    }

    /** Sanitizes, deduplicates by ID, and caps targets at [MAX_TARGETS]. */
    public fun sanitizeTargets(targets: Collection<HelpScreenTarget>): List<HelpScreenTarget> {
        val seen = LinkedHashSet<String>()
        val result = ArrayList<HelpScreenTarget>(minOf(targets.size, MAX_TARGETS))
        for (target in targets) {
            if (result.size >= MAX_TARGETS) break
            val clean = sanitizeTarget(target) ?: continue
            if (seen.add(clean.id)) result.add(clean)
        }
        return result
    }

    /** Builds a PII-free [HelpScreenContext] ready for the Embed Support wire contract. */
    public fun sanitizeScreenContext(
        screenTitle: String,
        route: String,
        platform: HelpPlatform,
        targets: Collection<HelpScreenTarget>,
        availableWalkthroughs: Collection<HelpWalkthrough>,
    ): HelpScreenContext = HelpScreenContext(
        screenTitle = sanitizeText(screenTitle, MAX_SCREEN_TITLE_LENGTH),
        route = sanitizeRoute(route),
        platform = platform,
        targets = sanitizeTargets(targets),
        availableWalkthroughs = availableWalkthroughs.take(MAX_TARGETS).mapNotNull { wt ->
            val id = sanitizeTargetId(wt.id) ?: return@mapNotNull null
            val title = sanitizeText(wt.title, MAX_LABEL_LENGTH)
            if (title.isBlank()) return@mapNotNull null
            HelpWalkthroughSummary(id = id, title = title, stepCount = wt.steps.size)
        },
    )
}
