package co.tracesource.sdk.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

/** The look of every TraceSource screen. Without one, a screen follows your app's own [MaterialTheme]. */
@Immutable
public class TraceSourceTheme(
    public val background: Color,
    public val card: Color,
    public val text: Color,
    public val quietText: Color,
    /** Thin lines between things. */
    public val line: Color,
    public val accent: Color,
    public val onAccent: Color,
    public val notice: Color,
    public val onNotice: Color,
    public val states: StateColors,
    /** Around the camera picture. */
    public val cameraBackground: Color,
    public val onCamera: Color,
    public val cardShape: Shape,
    public val buttonShape: Shape,
) {
    public companion object {
        /**
         * Your [MaterialTheme], with anything you want different, also in dark mode. Fonts always come from it.
         * A text colour you leave out stays readable on the colours you set.
         */
        @Composable
        public fun fromMaterial(
            background: Color = MaterialTheme.colorScheme.background,
            card: Color = MaterialTheme.colorScheme.surfaceContainer,
            text: Color = MaterialTheme.colorScheme.onSurface.readableOn(card, background),
            quietText: Color = MaterialTheme.colorScheme.onSurfaceVariant.readableOn(card, background),
            line: Color = MaterialTheme.colorScheme.outlineVariant,
            accent: Color = MaterialTheme.colorScheme.primary,
            onAccent: Color = MaterialTheme.colorScheme.onPrimary.readableOn(accent),
            notice: Color = MaterialTheme.colorScheme.secondaryContainer,
            onNotice: Color = MaterialTheme.colorScheme.onSecondaryContainer.readableOn(notice),
            states: StateColors = if (background.luminance() > 0.5f) StateColors.Light else StateColors.Dark,
            cameraBackground: Color = Color(0xFF1C1917),
            onCamera: Color = Color.White,
            cardShape: Shape = RoundedCornerShape(16.dp),
            buttonShape: Shape = RoundedCornerShape(50),
        ): TraceSourceTheme = TraceSourceTheme(
            background, card, text, quietText, line, accent, onAccent, notice, onNotice, states, cameraBackground, onCamera, cardShape, buttonShape,
        )
    }
}

/** Right, wrong and not sure. Each has a strong colour, and a soft one that the strong one is readable on. */
@Immutable
public class StateColors(
    public val good: Color,
    public val goodTint: Color,
    public val wrong: Color,
    public val wrongTint: Color,
    public val unsure: Color,
    public val unsureTint: Color,
) {
    public companion object {
        public val Light: StateColors = StateColors(
            good = Color(0xFF15803D), goodTint = Color(0xFFDCFCE7), wrong = Color(0xFFBE123C), wrongTint = Color(0xFFFFE4E6),
            unsure = Color(0xFF92400E), unsureTint = Color(0xFFFEF3C7),
        )
        public val Dark: StateColors = StateColors(
            good = Color(0xFF86EFAC), goodTint = Color(0xFF14351F), wrong = Color(0xFFFDA4AF), wrongTint = Color(0xFF4C1420),
            unsure = Color(0xFFFCD34D), unsureTint = Color(0xFF45290A),
        )
    }
}

/** This colour, or black or white where it is hard to read on [paper] or [other]. */
internal fun Color.readableOn(paper: Color, other: Color = paper): Color {
    fun worst(ink: Color) = listOf(paper, other).minOf { under ->
        val (text, back) = ink.compositeOver(under).luminance() to under.luminance()
        (maxOf(text, back) + 0.05f) / (minOf(text, back) + 0.05f)
    }
    return if (worst(this) >= 3f) this else listOf(Color.Black, Color.White).maxBy(::worst)
}
