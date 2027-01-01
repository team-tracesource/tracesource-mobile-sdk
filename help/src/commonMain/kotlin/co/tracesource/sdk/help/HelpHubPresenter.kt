package co.tracesource.sdk.help

import co.tracesource.sdk.Session
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Shared state machine and presenter for the Help Intelligence Hub and Spotlight Walkthroughs.
 *
 * UI layers (`:help-compose`, `:help-xml`) render [state] and forward user interactions here without
 * holding business logic. On shared phones, pass [session] or call [clearSession] at sign-out so the
 * next person never sees prior questions or answers.
 */
public class HelpHubPresenter(
    public val config: HelpConfig,
    private val scope: CoroutineScope,
    public val platform: HelpPlatform = HelpPlatform.ANDROID_COMPOSE,
    initialWalkthroughs: List<HelpWalkthrough> = emptyList(),
    private val transport: HelpTransport = HttpHelpTransport(config),
    private val matcher: HelpWalkthroughMatcher = HelpWalkthroughMatcher(),
    session: Session? = null,
) {
    private val _state = MutableStateFlow(HelpHubState(walkthroughs = initialWalkthroughs))
    public val state: StateFlow<HelpHubState> = _state.asStateFlow()

    private var turnCounter: Int = 0
    private var askJob: Job? = null
    private var reportJob: Job? = null
    private var signOutJob: Job? = null

    init {
        if (session != null) bindToSession(session)
    }

    /** Clears all help state automatically when [session] signs out on a shared phone. */
    public fun bindToSession(session: Session) {
        signOutJob?.cancel()
        _state.update { it.copy(isSignedOut = false) }
        signOutJob = scope.launch {
            session.awaitSignOut()
            clearSession(markSignedOut = true)
        }
    }

    public fun open(tab: HelpTab? = null) {
        if (_state.value.isSignedOut) return
        _state.update { current ->
            current.copy(
                isOpen = true,
                activeTab = tab ?: current.activeTab,
                problem = null,
            )
        }
    }

    public fun close() {
        _state.update { it.copy(isOpen = false) }
    }

    public fun toggle() {
        if (_state.value.isOpen) close() else open()
    }

    public fun selectTab(tab: HelpTab) {
        _state.update { it.copy(activeTab = tab, problem = null) }
    }

    public fun updateScreen(route: String, screenTitle: String = "") {
        val cleanRoute = HelpPrivacySanitizer.sanitizeRoute(route)
        val cleanTitle = HelpPrivacySanitizer.sanitizeText(screenTitle, HelpPrivacySanitizer.MAX_SCREEN_TITLE_LENGTH)
        _state.update { it.copy(route = cleanRoute, screenTitle = cleanTitle) }
    }

    public fun setWalkthroughs(walkthroughs: List<HelpWalkthrough>) {
        _state.update { it.copy(walkthroughs = walkthroughs) }
    }

    public fun registerTarget(target: HelpScreenTarget, bounds: HelpTargetBounds) {
        if (!bounds.isValid) return
        val clean = HelpPrivacySanitizer.sanitizeTarget(target) ?: return
        _state.update { current ->
            if (clean.id !in current.registeredTargets && current.registeredTargets.size >= HelpPrivacySanitizer.MAX_TARGETS) {
                current
            } else {
                val entry = HelpRegisteredTarget(clean, bounds)
                if (current.registeredTargets[clean.id] == entry) current
                else current.copy(registeredTargets = current.registeredTargets + (clean.id to entry))
            }
        }
    }

    public fun unregisterTarget(id: String) {
        val cleanId = HelpPrivacySanitizer.sanitizeTargetId(id) ?: return
        _state.update { current ->
            if (cleanId !in current.registeredTargets) current
            else current.copy(registeredTargets = current.registeredTargets - cleanId)
        }
    }

    /** Atomically replaces all discovered targets (used by XML view-tree scans). */
    public fun replaceTargets(targets: List<HelpRegisteredTarget>) {
        val next = LinkedHashMap<String, HelpRegisteredTarget>()
        for (entry in targets) {
            if (next.size >= HelpPrivacySanitizer.MAX_TARGETS) break
            if (!entry.bounds.isValid) continue
            val clean = HelpPrivacySanitizer.sanitizeTarget(entry.target) ?: continue
            if (clean.id !in next) {
                next[clean.id] = HelpRegisteredTarget(clean, entry.bounds)
            }
        }
        _state.update { current ->
            if (current.registeredTargets == next) current
            else current.copy(registeredTargets = next)
        }
    }

    public fun startWalkthrough(walkthrough: HelpWalkthrough) {
        if (walkthrough.steps.isEmpty() || _state.value.isSignedOut) return
        _state.update {
            it.copy(
                isOpen = false,
                activeWalkthrough = walkthrough,
                currentStepIndex = 0,
                problem = null,
            )
        }
        recordFeedback(HelpFeedbackEvent.WALKTHROUGH_STARTED, walkthroughId = walkthrough.id)
    }

    public fun startWalkthrough(walkthroughId: String): Boolean {
        val current = _state.value
        val found = current.walkthroughs.firstOrNull { it.id == walkthroughId }
            ?: current.turns.asReversed().firstNotNullOfOrNull {
                it.suggestedWalkthrough?.takeIf { wt -> wt.id == walkthroughId }
            }
            ?: return false
        startWalkthrough(found)
        return true
    }

    public fun nextStep() {
        val current = _state.value
        val active = current.activeWalkthrough ?: return
        val nextIndex = current.currentStepIndex + 1
        if (nextIndex >= active.steps.size) {
            _state.update {
                it.copy(
                    activeWalkthrough = null,
                    currentStepIndex = 0,
                    completedIds = it.completedIds + active.id,
                )
            }
            recordFeedback(HelpFeedbackEvent.WALKTHROUGH_COMPLETED, walkthroughId = active.id)
        } else {
            _state.update { it.copy(currentStepIndex = nextIndex) }
        }
    }

    public fun previousStep() {
        _state.update { current ->
            if (current.activeWalkthrough == null) current
            else current.copy(currentStepIndex = (current.currentStepIndex - 1).coerceAtLeast(0))
        }
    }

    public fun skipWalkthrough() {
        val active = _state.value.activeWalkthrough ?: return
        _state.update {
            it.copy(
                activeWalkthrough = null,
                currentStepIndex = 0,
            )
        }
        recordFeedback(HelpFeedbackEvent.WALKTHROUGH_SKIPPED, walkthroughId = active.id)
    }

    /**
     * Answers a user question.
     *
     * Runs deterministic 0-credit local matching against registered walkthroughs and live targets first;
     * calls the remote Embed Support endpoint only when no local guide matches strongly enough.
     */
    public fun ask(question: String) {
        val trimmed = question.trim()
        val snapshot = _state.value
        if (trimmed.isEmpty() || snapshot.isAsking || snapshot.isSignedOut) return

        val liveTargets = snapshot.registeredTargets.values.map { it.target }
        when (val local = matcher.match(trimmed, snapshot.walkthroughs, liveTargets)) {
            is HelpMatchResult.WalkthroughMatch -> {
                val wt = local.walkthrough
                val stepLabel = if (wt.steps.size == 1) "1 step" else "${wt.steps.size} steps"
                val answer = buildString {
                    append("I found a guided walkthrough: \"${wt.title}\" ($stepLabel).")
                    if (wt.description.isNotBlank()) {
                        append(" ")
                        append(wt.description.trim())
                    }
                }
                appendTurn(
                    question = trimmed,
                    answer = answer,
                    source = HelpAnswerSource.LOCAL_MATCH,
                    suggestedWalkthrough = wt,
                )
                return
            }
            is HelpMatchResult.SynthesizedTargetMatch -> {
                val primary = local.targets.first()
                val sectionPart = primary.section?.let { " in $it" }.orEmpty()
                val answer = "You can find \"${primary.label}\"$sectionPart on this screen. Start the spotlight guide to highlight it."
                appendTurn(
                    question = trimmed,
                    answer = answer,
                    source = HelpAnswerSource.LOCAL_MATCH,
                    suggestedWalkthrough = local.walkthrough,
                )
                return
            }
            HelpMatchResult.NoMatch -> Unit
        }

        askRemote(trimmed)
    }

    /** Sends [question] directly to the remote Embed Support API with sanitized screen context. */
    public fun askRemote(question: String) {
        val trimmed = question.trim()
        val snapshot = _state.value
        if (trimmed.isEmpty() || snapshot.isAsking || snapshot.isSignedOut) return

        _state.update { it.copy(isAsking = true, problem = null) }
        askJob?.cancel()
        askJob = scope.launch {
            try {
                val current = _state.value
                val context = HelpPrivacySanitizer.sanitizeScreenContext(
                    screenTitle = current.screenTitle,
                    route = current.route,
                    platform = platform,
                    targets = current.registeredTargets.values.map { it.target },
                    availableWalkthroughs = current.walkthroughs,
                )
                val response = transport.answer(
                    HelpAnswerRequest(
                        key = config.siteKey,
                        question = trimmed,
                        route = context.route,
                        conversationId = current.conversationId,
                        locale = config.locale,
                        screenContext = context,
                    ),
                )
                if (_state.value.isSignedOut) return@launch
                val suggested = resolveSuggestedWalkthrough(response, _state.value)
                appendTurn(
                    question = trimmed,
                    answer = response.answer,
                    source = HelpAnswerSource.REMOTE_AI,
                    suggestedWalkthrough = suggested,
                    conversationId = response.conversationId,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: HelpException) {
                val problem = when (failure) {
                    is HelpException.ConnectionFailed -> HelpProblem.OFFLINE
                    is HelpException.ServerError -> HelpProblem.SERVER_ERROR
                    is HelpException.UnexpectedAnswer -> HelpProblem.OTHER
                }
                _state.update { it.copy(isAsking = false, problem = problem) }
            } catch (_: RuntimeException) {
                _state.update { it.copy(isAsking = false, problem = HelpProblem.OTHER) }
            }
        }
    }

    public fun submitReport(summary: String, details: String) {
        val cleanSummary = summary.trim()
        val cleanDetails = details.trim()
        val snapshot = _state.value
        if (cleanSummary.isEmpty() || snapshot.reportStatus == HelpReportStatus.SUBMITTING || snapshot.isSignedOut) return

        _state.update { it.copy(reportStatus = HelpReportStatus.SUBMITTING, problem = null) }
        reportJob?.cancel()
        reportJob = scope.launch {
            try {
                val route = HelpPrivacySanitizer.sanitizeRoute(_state.value.route)
                transport.report(
                    HelpReportRequest(
                        key = config.siteKey,
                        summary = cleanSummary,
                        details = cleanDetails,
                        route = route,
                    ),
                )
                if (_state.value.isSignedOut) return@launch
                _state.update { it.copy(reportStatus = HelpReportStatus.SUBMITTED) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: HelpException) {
                _state.update { it.copy(reportStatus = HelpReportStatus.FAILED) }
            } catch (_: RuntimeException) {
                _state.update { it.copy(reportStatus = HelpReportStatus.FAILED) }
            }
        }
    }

    public fun resetReportStatus() {
        _state.update { it.copy(reportStatus = HelpReportStatus.IDLE) }
    }

    public fun recordFeedback(
        event: HelpFeedbackEvent,
        walkthroughId: String? = null,
        turnId: String? = null,
    ) {
        val snapshot = _state.value
        if (snapshot.isSignedOut) return
        if (turnId != null) {
            _state.update { current ->
                current.copy(
                    turns = current.turns.map { turn ->
                        if (turn.id == turnId) turn.copy(feedbackGiven = event) else turn
                    },
                )
            }
        }
        val route = HelpPrivacySanitizer.sanitizeRoute(snapshot.route)
        scope.launch {
            try {
                transport.feedback(
                    HelpFeedbackRequest(
                        key = config.siteKey,
                        event = event,
                        walkthroughId = walkthroughId,
                        route = route,
                    ),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: HelpException) {
                // Telemetry failure must never disrupt user interaction.
            } catch (_: RuntimeException) {
                // Telemetry failure must never disrupt user interaction.
            }
        }
    }

    public fun dismissProblem() {
        _state.update { it.copy(problem = null) }
    }

    /** Empties conversation history, active walkthrough, and cached session state (for shared phones). */
    public fun clearSession() {
        clearSession(markSignedOut = false)
    }

    private fun clearSession(markSignedOut: Boolean) {
        askJob?.cancel()
        reportJob?.cancel()
        _state.update { current ->
            HelpHubState(
                walkthroughs = current.walkthroughs,
                screenTitle = current.screenTitle,
                route = current.route,
                isSignedOut = markSignedOut,
                problem = if (markSignedOut) HelpProblem.SIGNED_OUT else null,
            )
        }
    }

    private fun appendTurn(
        question: String,
        answer: String,
        source: HelpAnswerSource,
        suggestedWalkthrough: HelpWalkthrough?,
        conversationId: String? = null,
    ) {
        turnCounter++
        val turn = HelpTurn(
            id = "turn-$turnCounter",
            question = question,
            answer = answer,
            source = source,
            suggestedWalkthrough = suggestedWalkthrough,
        )
        _state.update { current ->
            current.copy(
                turns = current.turns + turn,
                isAsking = false,
                problem = null,
                conversationId = conversationId ?: current.conversationId,
            )
        }
    }

    private fun resolveSuggestedWalkthrough(
        response: HelpAnswerResponse,
        current: HelpHubState,
    ): HelpWalkthrough? {
        if (response.steps.isNotEmpty()) {
            return HelpWalkthrough(
                id = response.suggestedWalkthroughId ?: "remote-guide-${turnCounter + 1}",
                title = response.suggestedWalkthroughTitle ?: "Guided steps",
                steps = response.steps,
            )
        }
        response.suggestedWalkthroughId?.let { id ->
            current.walkthroughs.firstOrNull { it.id == id }?.let { return it }
        }
        if (response.suggestedTargetIds.isNotEmpty()) {
            val steps = response.suggestedTargetIds.mapNotNull { rawId ->
                val id = HelpPrivacySanitizer.sanitizeTargetId(rawId) ?: return@mapNotNull null
                val target = current.registeredTargets[id]?.target
                val title = target?.label ?: id.replace('-', ' ').replace('_', ' ')
                HelpWalkthroughStep(
                    targetId = id,
                    title = title,
                    body = "Look at \"$title\" highlighted on this screen.",
                )
            }
            if (steps.isNotEmpty()) {
                return HelpWalkthrough(
                    id = response.suggestedWalkthroughId ?: "remote-targets-${turnCounter + 1}",
                    title = response.suggestedWalkthroughTitle ?: "Show me on screen",
                    steps = steps,
                )
            }
        }
        return null
    }
}
