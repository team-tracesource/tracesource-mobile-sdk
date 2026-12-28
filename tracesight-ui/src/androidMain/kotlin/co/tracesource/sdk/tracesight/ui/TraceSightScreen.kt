package co.tracesource.sdk.tracesight.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import co.tracesource.sdk.tracesight.Decision
import co.tracesource.sdk.tracesight.TraceSightClient
import co.tracesource.sdk.tracesight.camera.CameraXSource
import co.tracesource.sdk.tracesight.flow.CheckFlow
import co.tracesource.sdk.tracesight.flow.CheckState
import co.tracesource.sdk.tracesight.flow.Holding
import co.tracesource.sdk.ui.TraceSourceTheme

/**
 * The whole check with the phone's camera: point, take, wait, see the result. It asks for the camera permission itself.
 *
 * @param title the product's name, as this person knows it.
 * @param canDecide true when this person's token has `tracesight:review`. The server checks it again.
 * @param holding a fixed camera unless you say otherwise. [Holding.HandHeld] is experimental.
 * @param nextItemId your id for the item now in front of the camera, such as a serial number. Never a person.
 */
@Composable
public fun TraceSightScreen(
    sight: TraceSightClient,
    productId: String,
    title: String,
    modifier: Modifier = Modifier,
    theme: TraceSourceTheme = TraceSourceTheme.fromMaterial(),
    canDecide: Boolean = false,
    holding: Holding = Holding.Fixed,
    nextItemId: () -> String? = { null },
    onClose: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    // Its own camera each time: closing the flow closes the camera for good.
    val source = remember(sight, owner, productId, holding) { CameraXSource(owner, PreviewView(context)) }
    val flow = remember(source) {
        CheckFlow(sight, source, productId, scope, holding).also { it.itemId = nextItemId() }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { flow.start() }

    DisposableEffect(flow) {
        ask.launch(Manifest.permission.CAMERA)
        // Coming back from the settings, or to a camera another app has used.
        val back = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) if (flow.state.value is CheckState.NoCamera) flow.start() else flow.focusAgain()
        }
        owner.lifecycle.addObserver(back)
        onDispose { owner.lifecycle.removeObserver(back); flow.close() }
    }

    val options = TraceSightOptions(
        title, canDecide, onNext = { flow.next(nextItemId()) },
        onOpenSettings = {
            val settings = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            context.startActivity(settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        },
        onClose,
    )
    TraceSightContent(flow, options, modifier, theme) { place -> key(source) { AndroidView({ source.view }, place) } }
}

/** What the screens cannot know by themselves. */
public class TraceSightOptions(
    public val title: String,
    public val canDecide: Boolean,
    /** Call [CheckFlow.next] here, or leave the screen. */
    public val onNext: () -> Unit,
    public val onOpenSettings: () -> Unit = {},
    public val onClose: (() -> Unit)? = null,
)

/** Only the drawing, for apps with their own [CheckFlow] or camera. [camera] draws what the camera sees. */
@Composable
public fun TraceSightContent(
    flow: CheckFlow,
    options: TraceSightOptions,
    modifier: Modifier = Modifier,
    theme: TraceSourceTheme = TraceSourceTheme.fromMaterial(),
    camera: @Composable (Modifier) -> Unit,
) {
    // Without the key, the next person's first frame still shows the last one's photo.
    val state by key(flow) { flow.state.collectAsStateWithLifecycle() }
    val photos by key(flow) { flow.photoStatus.collectAsStateWithLifecycle(initialValue = null) }
    val expired = photos?.expired?.takeIf { it > 0 }?.let { ExpiredNotice(it, flow::dismissExpired) }
    CompositionLocalProvider(LocalTheme provides theme) {
        Box(modifier.fillMaxSize()) { Current(state, flow, options, expired, camera) }
    }
}

@Composable
private fun Current(state: CheckState, flow: CheckFlow, options: TraceSightOptions, expired: ExpiredNotice?, camera: @Composable (Modifier) -> Unit) = with(options) {
    when (state) {
        CheckState.Opening -> OpeningScreen()
        is CheckState.NoCamera -> NoCameraScreen(title, state.needsPermission, onOpenSettings, flow::start, onClose)
        is CheckState.CannotStart -> CannotStartScreen(title, state.problem, flow::start, onClose)
        is CheckState.Aiming ->
            GuideScreen(title, state, expired, flow::take, (flow::focusAgain).takeIf { flow.holding == Holding.Fixed }, onClose, camera)
        is CheckState.Taking -> TakingScreen(title, state, camera)
        is CheckState.Retake -> RetakeScreen(title, state, flow::checkAgain, onClose)
        is CheckState.Sending -> SendingScreen(title, state)
        is CheckState.NotThrough -> NotThroughScreen(title, state, flow::sendAgain, onNext, onClose)
        is CheckState.Finished -> {
            val decide: (Decision) -> Unit = { flow.decide(it) }
            ResultScreen(title, state, ResultActions(onNext, flow::checkAgain, decide.takeIf { canDecide }, onClose))
        }
    }
}

@Composable
private fun OpeningScreen() {
    Box(Modifier.fillMaxSize().background(theme.cameraBackground), Alignment.Center) {
        Text(stringResource(R.string.tracesource_sight_opening), color = theme.onCamera, style = type.bodyLarge)
    }
}
