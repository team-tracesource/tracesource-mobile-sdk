package co.tracesource.sdk.help.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import co.tracesource.sdk.Session
import co.tracesource.sdk.help.HelpConfig
import co.tracesource.sdk.help.HelpHubPresenter
import co.tracesource.sdk.help.HelpPlatform
import co.tracesource.sdk.help.HelpScreenTarget
import co.tracesource.sdk.help.HelpTargetBounds
import co.tracesource.sdk.help.HelpTransport
import co.tracesource.sdk.help.HelpWalkthrough
import co.tracesource.sdk.help.HttpHelpTransport
import co.tracesource.sdk.ui.TraceSourceTheme

/**
 * 1-line Jetpack Compose host for the TraceSource Help Intelligence SDK.
 *
 * Wraps your app or screen [content], collects spotlight targets annotated with
 * [Modifier.traceSourceHelpTarget], and renders the floating Help pill, Help Hub sheet, and
 * interactive spotlight walkthroughs styled via [TraceSourceTheme].
 */
@Composable
public fun TraceSourceHelpHost(
    siteKey: String,
    baseUrl: String = HelpConfig.DEFAULT_BASE_URL,
    walkthroughs: List<HelpWalkthrough> = emptyList(),
    route: String = "/",
    screenTitle: String = "",
    theme: TraceSourceTheme = TraceSourceTheme.fromMaterial(),
    session: Session? = null,
    transport: HelpTransport? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val presenter = remember(siteKey, baseUrl, session, transport) {
        val config = HelpConfig(siteKey = siteKey, baseUrl = baseUrl)
        HelpHubPresenter(
            config = config,
            scope = scope,
            platform = HelpPlatform.ANDROID_COMPOSE,
            initialWalkthroughs = walkthroughs,
            transport = transport ?: HttpHelpTransport(config),
            session = session,
        )
    }
    LaunchedEffect(presenter, walkthroughs) {
        presenter.setWalkthroughs(walkthroughs)
    }
    LaunchedEffect(presenter, route, screenTitle) {
        presenter.updateScreen(route = route, screenTitle = screenTitle)
    }
    TraceSourceHelpHost(
        presenter = presenter,
        theme = theme,
        modifier = modifier,
        content = content,
    )
}

/**
 * Compose host backed by an existing [HelpHubPresenter], for apps that manage presenter lifecycle
 * themselves.
 */
@Composable
public fun TraceSourceHelpHost(
    presenter: HelpHubPresenter,
    theme: TraceSourceTheme = TraceSourceTheme.fromMaterial(),
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val state by key(presenter) { presenter.state.collectAsStateWithLifecycle() }
    var hostRootOffset by remember { mutableStateOf(Offset.Zero) }
    val registry = remember(presenter) {
        object : HelpTargetRegistry {
            override fun register(target: HelpScreenTarget, bounds: HelpTargetBounds) {
                presenter.registerTarget(target, bounds)
            }

            override fun unregister(id: String) {
                presenter.unregisterTarget(id)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                if (coords.isAttached) hostRootOffset = coords.positionInRoot()
            },
    ) {
        CompositionLocalProvider(LocalHelpTargetRegistry provides registry) {
            content()
        }

        val activeWalkthrough = state.activeWalkthrough
        val currentStep = state.currentStep
        if (activeWalkthrough != null && currentStep != null && !state.isOpen) {
            HelpSpotlightOverlay(
                walkthrough = activeWalkthrough,
                stepIndex = state.currentStepIndex,
                step = currentStep,
                targetBounds = state.activeTargetBounds,
                onBack = presenter::previousStep,
                onSkip = presenter::skipWalkthrough,
                onNext = presenter::nextStep,
                theme = theme,
                hostRootOffset = hostRootOffset,
            )
        }

        if (!state.isOpen) {
            val pillLabel = if (activeWalkthrough != null) {
                stringResource(
                    R.string.tracesource_help_pill_walkthrough,
                    state.currentStepIndex + 1,
                    activeWalkthrough.steps.size,
                )
            } else {
                stringResource(R.string.tracesource_help_pill)
            }
            Surface(
                onClick = presenter::open,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(16.dp)
                    .heightIn(min = 48.dp),
                shape = theme.buttonShape,
                color = if (activeWalkthrough != null) theme.card else theme.accent,
                contentColor = if (activeWalkthrough != null) theme.text else theme.onAccent,
                border = if (activeWalkthrough != null) BorderStroke(1.dp, theme.line) else null,
                shadowElevation = 6.dp,
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = pillLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        } else {
            HelpHubSheet(
                state = state,
                onClose = presenter::close,
                onSelectTab = presenter::selectTab,
                onAsk = presenter::ask,
                onStartWalkthrough = presenter::startWalkthrough,
                onFeedback = presenter::recordFeedback,
                onSubmitReport = presenter::submitReport,
                onResetReport = presenter::resetReportStatus,
                onDismissProblem = presenter::dismissProblem,
                theme = theme,
            )
        }
    }
}
