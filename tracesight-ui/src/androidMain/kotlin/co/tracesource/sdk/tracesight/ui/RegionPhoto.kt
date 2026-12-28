package co.tracesource.sdk.tracesight.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import co.tracesource.sdk.tracesight.CheckedRegion
import co.tracesource.sdk.tracesight.RegionResult
import co.tracesource.sdk.ui.StateColors
import co.tracesource.sdk.ui.TraceSourceTheme
import co.tracesource.sdk.tracesight.picture.Box as Share
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The photo with a frame around each of [regions]. Not right is a whole line, not sure is dashed, so colour is not alone. */
@Composable
public fun RegionPhoto(
    jpeg: ByteArray, regions: List<CheckedRegion>, modifier: Modifier = Modifier, theme: TraceSourceTheme = TraceSourceTheme.fromMaterial(),
) {
    val shape = remember(jpeg) { shapeOf(jpeg) } ?: return
    // Reading a whole photo takes too long for the main thread. Its place is there from the start.
    var photo by remember(jpeg) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(jpeg) { photo = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.asImageBitmap() } }
    val spoken = (listOf(stringResource(R.string.tracesource_sight_photo)) + regions.map { "${it.name}: ${it.said()}" }).joinToString(". ")
    // The frames lie on white, so the dark set would not show.
    val onWhite = if (theme.states === StateColors.Dark) StateColors.Light else theme.states
    Box(modifier.fillMaxWidth().aspectRatio(shape).clip(theme.cardShape).semantics { contentDescription = spoken }) {
        photo?.let { Image(it, contentDescription = null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds) }
        Canvas(Modifier.matchParentSize()) {
            regions.forEach { region ->
                val dashes = if (region.result == RegionResult.Unsure) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())) else null
                val place = region.box.on(size)
                // White under the colour, so it shows on any photo.
                frame(place, Color.White, 6.dp.toPx(), null)
                frame(place, onWhite.strong(region.result), 3.dp.toPx(), dashes)
            }
        }
    }
}

/** Width by height, from the photo's first bytes only. Null when it is not a photo. */
private fun shapeOf(jpeg: ByteArray): Float? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    return if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth.toFloat() / bounds.outHeight else null
}

internal fun Share.on(size: Size) = Rect(
    Offset((x * size.width).toFloat(), (y * size.height).toFloat()), Size((width * size.width).toFloat(), (height * size.height).toFloat()),
)

private fun DrawScope.frame(place: Rect, color: Color, width: Float, dashes: PathEffect?) = drawRoundRect(
    color, place.topLeft, place.size, CornerRadius(6.dp.toPx()), Stroke(width, cap = StrokeCap.Butt, pathEffect = dashes),
)
