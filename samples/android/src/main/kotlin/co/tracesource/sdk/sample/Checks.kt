package co.tracesource.sdk.sample

import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.tracesight.TraceSightClient
import co.tracesource.sdk.tracesight.flow.CheckFlow
import co.tracesource.sdk.tracesight.testing.FakeCamera
import co.tracesource.sdk.tracesight.ui.TraceSightContent
import co.tracesource.sdk.tracesight.ui.TraceSightOptions
import co.tracesource.sdk.tracesight.ui.TraceSightScreen

private const val PRODUCT = "test-product"
private const val TITLE = "Test product"
private val isEmulator = Build.HARDWARE in setOf("ranchu", "goldfish")

/** The ready TraceSight screen. The mock server looks at no photo: it answers by the item's id. */
@Composable
fun Checks(sight: TraceSightClient) {
    // A real app reads the item's own code here.
    val items = remember { generateSequence { listOf("test-pass", "test-fail", "test-review", "test-retake") }.flatten().iterator() }
    LaunchedEffect(sight) {
        // Photos taken without a connection. Nothing is sent while the app is closed.
        try {
            sight.sendWaiting()
        } catch (_: TraceSourceException) {
            // They stay on the phone for the next try.
        }
    }
    if (isEmulator) {
        DrawnCheck(sight, items::next)
    } else {
        TraceSightScreen(sight, PRODUCT, TITLE, canDecide = true, nextItemId = items::next)
    }
}

/** An emulator has nothing real to look at, so this camera sees a drawn box. */
@Composable
private fun DrawnCheck(sight: TraceSightClient, nextItem: () -> String) {
    val scope = rememberCoroutineScope()
    val camera = remember { FakeCamera() }
    val drawing = remember { camera.preview().let { BitmapFactory.decodeByteArray(it, 0, it.size) }.asImageBitmap() }
    val flow = remember(sight) { CheckFlow(sight, camera, PRODUCT, scope) }
    LaunchedEffect(flow) {
        flow.itemId = nextItem()
        flow.start()
    }
    TraceSightContent(flow, TraceSightOptions(TITLE, canDecide = true, onNext = { flow.next(nextItem()) })) { place ->
        Image(drawing, null, place, contentScale = ContentScale.FillBounds)
    }
}
