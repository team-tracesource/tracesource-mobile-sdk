package co.tracesource.sdk.help

import io.ktor.http.URLProtocol
import io.ktor.http.Url

/**
 * Configuration for the TraceSource Help Intelligence SDK.
 *
 * [siteKey] is an embed site key (`ts_pk_…` or workspace embed key). Never pass a secret server key.
 * [toString] omits [siteKey] so keys are never logged.
 */
public data class HelpConfig(
    public val siteKey: String,
    public val baseUrl: String = DEFAULT_BASE_URL,
    public val autoDiscover: Boolean = true,
    public val locale: String? = null,
) {
    public val normalizedBaseUrl: String = baseUrl.trimEnd('/')

    init {
        require(siteKey.isNotBlank()) { "siteKey must not be blank." }
        val parsed = runCatching { Url(normalizedBaseUrl) }.getOrNull()
        require(parsed != null && normalizedBaseUrl.contains("://") && parsed.host.isNotEmpty()) {
            "baseUrl must be a full address."
        }
        require(
            parsed.protocol == URLProtocol.HTTPS ||
                (parsed.protocol == URLProtocol.HTTP && parsed.host in LOCAL_HOSTS),
        ) { "baseUrl must use https." }
        require(parsed.user == null && parsed.encodedQuery.isEmpty() && parsed.fragment.isEmpty()) {
            "baseUrl must not hold a user, a query or a fragment."
        }
    }

    /** Never prints [siteKey]. */
    override fun toString(): String =
        "HelpConfig(baseUrl=$normalizedBaseUrl, autoDiscover=$autoDiscover, locale=$locale)"

    public companion object {
        public const val DEFAULT_BASE_URL: String = "https://app.tracesource.co"
        private val LOCAL_HOSTS: Set<String> = setOf("localhost", "127.0.0.1", "10.0.2.2")
    }
}

/** Platform identifier sent in `screenContext.platform`. */
public enum class HelpPlatform(public val wireValue: String) {
    ANDROID_COMPOSE("android-compose"),
    ANDROID_XML("android-xml"),
    IOS_SWIFTUI("ios-swiftui"),
}

/** A structural UI element on the active screen that a spotlight can point at. Contains zero PII. */
public data class HelpScreenTarget(
    public val id: String,
    public val label: String,
    public val role: String = "button",
    public val section: String? = null,
)

/** Pixel bounds of a target in root/window coordinates. */
public data class HelpTargetBounds(
    public val left: Float,
    public val top: Float,
    public val right: Float,
    public val bottom: Float,
) {
    public val width: Float get() = (right - left).coerceAtLeast(0f)
    public val height: Float get() = (bottom - top).coerceAtLeast(0f)
    public val centerX: Float get() = (left + right) / 2f
    public val centerY: Float get() = (top + bottom) / 2f
    public val isValid: Boolean
        get() = left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite() &&
            right > left && bottom > top
}

/** A live target paired with its current measured coordinates. */
public data class HelpRegisteredTarget(
    public val target: HelpScreenTarget,
    public val bounds: HelpTargetBounds,
)

/** One step inside an interactive spotlight walkthrough. */
public data class HelpWalkthroughStep(
    public val targetId: String,
    public val title: String,
    public val body: String,
    public val routeHint: String? = null,
)

/** A guided multi-step walkthrough highlighting targets on screen. */
public data class HelpWalkthrough(
    public val id: String,
    public val title: String,
    public val description: String = "",
    public val steps: List<HelpWalkthroughStep>,
)

/** Summary of an available walkthrough included in sanitized screen context. */
public data class HelpWalkthroughSummary(
    public val id: String,
    public val title: String,
    public val stepCount: Int,
)

/** Sanitized, PII-free screen snapshot sent when asking remote help. */
public data class HelpScreenContext(
    public val screenTitle: String,
    public val route: String,
    public val platform: HelpPlatform,
    public val targets: List<HelpScreenTarget>,
    public val availableWalkthroughs: List<HelpWalkthroughSummary>,
)

/** Tabs in the floating Help Hub sheet. */
public enum class HelpTab {
    GUIDE,
    WALKTHROUGHS,
    REPORT,
}

/** Whether a turn was answered instantaneously on-device (0 AI credits) or via remote AI. */
public enum class HelpAnswerSource {
    LOCAL_MATCH,
    REMOTE_AI,
}

/** Feedback and walkthrough telemetry events matching the Embed Support wire contract. */
public enum class HelpFeedbackEvent(public val wireValue: String) {
    HELPFUL("helpful"),
    NOT_HELPFUL("not_helpful"),
    WALKTHROUGH_STARTED("walkthrough_started"),
    WALKTHROUGH_COMPLETED("walkthrough_completed"),
    WALKTHROUGH_SKIPPED("walkthrough_skipped"),
}

/** Safe, non-sensitive problem kinds surfaced to the UI layer. */
public enum class HelpProblem {
    OFFLINE,
    SERVER_ERROR,
    SIGNED_OUT,
    OTHER,
}

/** State of the Report tab submission form. */
public enum class HelpReportStatus {
    IDLE,
    SUBMITTING,
    SUBMITTED,
    FAILED,
}

/** One Q&A turn in the Help Hub Guide tab. [toString] omits text bodies so answers are never logged. */
public data class HelpTurn(
    public val id: String,
    public val question: String,
    public val answer: String,
    public val source: HelpAnswerSource,
    public val suggestedWalkthrough: HelpWalkthrough? = null,
    public val feedbackGiven: HelpFeedbackEvent? = null,
) {
    override fun toString(): String = "HelpTurn(id=$id, source=$source, hasWalkthrough=${suggestedWalkthrough != null})"
}

/** Immutable snapshot of the Help Hub & spotlight walkthrough UI state. */
public data class HelpHubState(
    public val isOpen: Boolean = false,
    public val activeTab: HelpTab = HelpTab.GUIDE,
    public val turns: List<HelpTurn> = emptyList(),
    public val isAsking: Boolean = false,
    public val problem: HelpProblem? = null,
    public val walkthroughs: List<HelpWalkthrough> = emptyList(),
    public val completedIds: Set<String> = emptySet(),
    public val activeWalkthrough: HelpWalkthrough? = null,
    public val currentStepIndex: Int = 0,
    public val registeredTargets: Map<String, HelpRegisteredTarget> = emptyMap(),
    public val screenTitle: String = "",
    public val route: String = "/",
    public val reportStatus: HelpReportStatus = HelpReportStatus.IDLE,
    public val conversationId: String? = null,
    public val isSignedOut: Boolean = false,
) {
    /** The active spotlight step, or null when no walkthrough is running. */
    public val currentStep: HelpWalkthroughStep?
        get() = activeWalkthrough?.steps?.getOrNull(currentStepIndex)

    /** Bounds of the current spotlight step's target on screen, if currently mounted. */
    public val activeTargetBounds: HelpTargetBounds?
        get() = currentStep?.let { registeredTargets[it.targetId]?.bounds }?.takeIf { it.isValid }

    override fun toString(): String =
        "HelpHubState(isOpen=$isOpen, activeTab=$activeTab, turns=${turns.size}, activeWalkthrough=${activeWalkthrough?.id}, step=$currentStepIndex)"
}

/** Safe exceptions from the help transport. Messages never hold keys, user text, or answer bodies. */
public sealed class HelpException(message: String) : Exception(message) {
    public class ConnectionFailed : HelpException("The help service could not be reached.")
    public class ServerError(public val status: Int) : HelpException("The help service returned status $status.")
    public class UnexpectedAnswer(public val status: Int) :
        HelpException("The help service returned an unreadable answer (status $status).")
}
