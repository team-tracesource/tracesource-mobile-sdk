package co.tracesource.sdk.tracesight.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import co.tracesource.sdk.tracesight.RegionResult
import co.tracesource.sdk.tracesight.internal.Drawing
import co.tracesource.sdk.ui.StateColors
import co.tracesource.sdk.ui.TraceSourceTheme

internal val LocalTheme = staticCompositionLocalOf<TraceSourceTheme> { error("No theme") }
internal val theme: TraceSourceTheme @Composable get() = LocalTheme.current
internal val type @Composable get() = MaterialTheme.typography

internal fun StateColors.strong(result: RegionResult): Color = when (result) {
    RegionResult.Pass -> good
    RegionResult.Fail -> wrong
    RegionResult.Unsure -> unsure
}

internal fun StateColors.tint(result: RegionResult): Color = when (result) {
    RegionResult.Pass -> goodTint
    RegionResult.Fail -> wrongTint
    RegionResult.Unsure -> unsureTint
}

/** Large enough for a gloved thumb. */
internal val TOUCH = 56.dp

@Composable
internal fun LineDrawing(drawing: Drawing, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(112.dp)) {
        val pen = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawing.lines.forEach { spots ->
            val path = Path()
            spots.forEachIndexed { at, spot ->
                if (at == 0) path.moveTo(spot.x * size.width, spot.y * size.height) else path.lineTo(spot.x * size.width, spot.y * size.height)
            }
            drawPath(path, color, style = pen)
        }
    }
}

@Composable
internal fun MainButton(text: String, isOn: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick, Modifier.fillMaxWidth().heightIn(min = TOUCH), enabled = isOn, shape = theme.buttonShape,
        colors = ButtonDefaults.buttonColors(theme.accent, theme.onAccent),
    ) { Text(text, style = type.titleMedium, textAlign = TextAlign.Center) }
}

@Composable
internal fun QuietButton(text: String, isOn: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick, Modifier.fillMaxWidth().heightIn(min = TOUCH), enabled = isOn, shape = theme.buttonShape,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = theme.text), border = BorderStroke(1.dp, theme.quietText),
    ) { Text(text, style = type.titleMedium, textAlign = TextAlign.Center) }
}

@Composable
internal fun Tag(text: String, ink: Color, tint: Color, modifier: Modifier = Modifier) {
    Text(text, modifier.background(tint, CircleShape).padding(horizontal = 12.dp, vertical = 6.dp), ink, textAlign = TextAlign.Center, style = type.labelLarge)
}

/** The bar on top: close, the name, and "Test" for test data. */
@Composable
internal fun TopBar(title: String, isTest: Boolean, ink: Color, onClose: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().heightIn(min = TOUCH).padding(end = 16.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        if (onClose != null) {
            val close = stringResource(R.string.tracesource_sight_close)
            IconButton(onClose, Modifier.size(TOUCH).semantics { contentDescription = close }) { CloseMark(ink) }
        }
        Text(
            title, Modifier.weight(1f).padding(start = if (onClose == null) 20.dp else 0.dp), ink,
            maxLines = 2, overflow = TextOverflow.Ellipsis, style = type.titleMedium,
        )
        if (isTest) Tag(stringResource(R.string.tracesource_sight_test), theme.states.unsure, theme.states.unsureTint)
    }
}

@Composable
private fun CloseMark(ink: Color) = Canvas(Modifier.size(18.dp)) {
    val pen = 2.dp.toPx()
    drawLine(ink, Offset.Zero, Offset(size.width, size.height), pen, StrokeCap.Round)
    drawLine(ink, Offset(size.width, 0f), Offset(0f, size.height), pen, StrokeCap.Round)
}

/** The bar, what to see, and the buttons where a thumb reaches. All of it scrolls when the text is large. */
@Composable
internal fun Sheet(
    title: String, isTest: Boolean = false, paper: Color = theme.background, onClose: (() -> Unit)?,
    actions: @Composable ColumnScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(paper).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        val whole = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 520.dp).heightIn(min = whole), Arrangement.SpaceBetween) {
                Column {
                    TopBar(title, isTest, theme.text, onClose)
                    Column(Modifier.padding(horizontal = 20.dp), content = content)
                }
                Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp), content = actions)
            }
        }
    }
}

/** One drawing, one line, and at most one more. Read out when it appears. */
@Composable
internal fun Message(drawing: Drawing, title: String, note: String? = null, ink: Color = theme.text) {
    Column(
        Modifier.fillMaxWidth().padding(top = 96.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite; heading() },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LineDrawing(drawing, ink)
        Title(title, Modifier.padding(top = 24.dp))
        if (note != null) Text(note, Modifier.padding(top = 8.dp), theme.quietText, textAlign = TextAlign.Center, style = type.bodyLarge)
    }
}

@Composable
internal fun Title(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Center) {
    Text(text, modifier, theme.text, fontWeight = FontWeight.Medium, textAlign = align, style = type.headlineSmall)
}
