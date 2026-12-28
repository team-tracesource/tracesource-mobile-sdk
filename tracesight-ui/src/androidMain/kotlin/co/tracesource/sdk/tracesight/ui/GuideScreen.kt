package co.tracesource.sdk.tracesight.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import co.tracesource.sdk.tracesight.SightCamera
import co.tracesource.sdk.tracesight.TraceSightClient
import co.tracesource.sdk.tracesight.flow.CheckState
import co.tracesource.sdk.tracesight.picture.Outline
import co.tracesource.sdk.ui.internal.Notice
import co.tracesource.sdk.ui.internal.TextOnlyButton

/** Photos that were deleted unsent, and how the person says they know. */
internal class ExpiredNotice(val count: Int, val onDismiss: () -> Unit)

/** The camera with the good photo as faint lines, where the item goes, one thing to change, and the button. */
@Composable
internal fun GuideScreen(
    title: String, state: CheckState.Aiming, expired: ExpiredNotice?, onTake: () -> Unit, onFocusAgain: (() -> Unit)?, onClose: (() -> Unit)?,
    camera: @Composable (Modifier) -> Unit,
) {
    val hint = state.hint
    val states = theme.states
    CameraFrame(title, state.camera, state.outline, state.isReady, onClose, camera, expired) {
        Box(Modifier.heightIn(min = 40.dp).semantics { liveRegion = LiveRegionMode.Polite }, Alignment.Center) {
            when {
                hint != null -> Tag(hint.text(), states.unsure, states.unsureTint)
                state.isReady -> Tag(stringResource(R.string.tracesource_sight_take_photo), states.good, states.goodTint)
            }
        }
        Shutter(onTake)
        Box(Modifier.heightIn(min = TOUCH), Alignment.Center) {
            if (state.isLocked && onFocusAgain != null) TextOnlyButton(stringResource(R.string.tracesource_sight_focus_again), onFocusAgain, theme.onCamera)
            else if (state.isLocked) Text(stringResource(R.string.tracesource_sight_focus_held), color = theme.onCamera, style = type.bodyMedium)
        }
    }
}

/** The same place while the photo is taken, so nothing jumps. */
@Composable
internal fun TakingScreen(title: String, state: CheckState.Taking, camera: @Composable (Modifier) -> Unit) =
    CameraFrame(title, state.camera, state.outline, isReady = false, onClose = null, camera) {
        Box(Modifier.heightIn(min = 40.dp))
        Shutter(onTake = null)
        Box(Modifier.heightIn(min = TOUCH))
    }

@Composable
private fun CameraFrame(
    title: String, camera: SightCamera, outline: Outline?, isReady: Boolean, onClose: (() -> Unit)?,
    picture: @Composable (Modifier) -> Unit, expired: ExpiredNotice? = null, controls: @Composable () -> Unit,
) {
    val size = camera.photoSize
    val seen = stringResource(R.string.tracesource_sight_camera_view)
    val picturePart: @Composable (Modifier) -> Unit = { place ->
        Box(place, Alignment.Center) {
            // The shape of the photo, so what you see is what is sent.
            Box(Modifier.aspectRatio(size.width.toFloat() / size.height).clipToBounds().semantics { contentDescription = seen }) {
                picture(Modifier.matchParentSize())
                Guide(outline, camera, isReady, Modifier.matchParentSize())
            }
        }
    }
    val top: @Composable () -> Unit = {
        Column {
            TopBar(title, isTest = false, theme.onCamera, onClose)
            expired?.let {
                val said = pluralStringResource(R.plurals.tracesource_sight_expired, it.count, it.count, TraceSightClient.DAYS_KEPT)
                Notice(said, stringResource(R.string.tracesource_sight_ok), it.onDismiss, theme, Modifier.padding(horizontal = 16.dp))
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(theme.cameraBackground).windowInsetsPadding(WindowInsets.safeDrawing)) {
        val whole = maxHeight
        if (maxWidth > maxHeight) Row(verticalAlignment = Alignment.CenterVertically) {
            picturePart(Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.width(260.dp).verticalScroll(rememberScrollState()).heightIn(min = whole), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
                top()
                controls()
            }
        }
        else Column(horizontalAlignment = Alignment.CenterHorizontally) {
            top()
            picturePart(Modifier.weight(1f).fillMaxWidth())
            Column(Modifier.padding(vertical = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) { controls() }
        }
    }
}

@Composable
private fun Guide(outline: Outline?, camera: SightCamera, isReady: Boolean, modifier: Modifier) {
    val corner = if (isReady) GUIDE_READY else Color.White
    Canvas(modifier) {
        // Dark under light, so it shows on a white and on a black item.
        outline?.lines?.forEach { val place = it.on(size); drawRect(Color.Black.copy(alpha = 0.25f), place.topLeft + Offset(0f, 1.dp.toPx()), place.size) }
        outline?.lines?.forEach { val place = it.on(size); drawRect(Color.White.copy(alpha = 0.6f), place.topLeft, place.size) }
        val guide = camera.limits.guide?.on(size) ?: return@Canvas
        corners(guide, Color.Black.copy(alpha = 0.4f), 7.dp.toPx())
        corners(guide, corner, 4.dp.toPx())
    }
}

/** Light green in any theme: it lies on the camera picture, not on the app. */
private val GUIDE_READY = Color(0xFF86EFAC)

private fun DrawScope.corners(place: Rect, color: Color, width: Float) {
    val arm = minOf(place.width, place.height) * 0.16f
    val pen = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
    listOf(place.topLeft to Size(arm, arm), place.topRight to Size(-arm, arm), place.bottomRight to Size(-arm, -arm), place.bottomLeft to Size(arm, -arm)).forEach { (corner, to) ->
        val path = Path().apply { moveTo(corner.x + to.width, corner.y); lineTo(corner.x, corner.y); lineTo(corner.x, corner.y + to.height) }
        drawPath(path, color, style = pen)
    }
}

@Composable
private fun Shutter(onTake: (() -> Unit)?) {
    val ink = theme.onCamera
    val label = stringResource(R.string.tracesource_sight_take_photo)
    Box(
        Modifier.size(80.dp).alpha(if (onTake == null) 0.4f else 1f).border(3.dp, ink, CircleShape).clip(CircleShape)
            .clickable(enabled = onTake != null, role = Role.Button) { onTake?.invoke() }.semantics { contentDescription = label },
        Alignment.Center,
    ) { Box(Modifier.size(62.dp).background(ink, CircleShape)) }
}
