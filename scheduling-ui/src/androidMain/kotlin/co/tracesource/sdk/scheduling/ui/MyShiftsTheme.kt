package co.tracesource.sdk.scheduling.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/** The look of the screen. Without one it follows your app's own [MaterialTheme]. */
@Immutable
public class MyShiftsTheme(
    public val background: Color,
    public val card: Color,
    public val text: Color,
    public val quietText: Color,
    public val accent: Color,
    public val onAccent: Color,
    public val notice: Color,
    public val onNotice: Color,
    public val cardShape: Shape,
    public val buttonShape: Shape,
) {
    public companion object {
        /** Your [MaterialTheme], with anything you want different. Fonts always come from it. */
        @Composable
        public fun fromMaterial(
            background: Color = MaterialTheme.colorScheme.background,
            card: Color = MaterialTheme.colorScheme.surfaceContainer,
            text: Color = MaterialTheme.colorScheme.onSurface,
            quietText: Color = MaterialTheme.colorScheme.onSurfaceVariant,
            accent: Color = MaterialTheme.colorScheme.primary,
            onAccent: Color = MaterialTheme.colorScheme.onPrimary,
            notice: Color = MaterialTheme.colorScheme.secondaryContainer,
            onNotice: Color = MaterialTheme.colorScheme.onSecondaryContainer,
            cardShape: Shape = RoundedCornerShape(16.dp),
            buttonShape: Shape = RoundedCornerShape(50),
        ): MyShiftsTheme = MyShiftsTheme(
            background, card, text, quietText, accent, onAccent, notice, onNotice, cardShape, buttonShape,
        )
    }
}

/** Turns your ids into names. The API holds ids only. */
@Immutable
public class ShiftNames(
    public val role: (roleId: String) -> String = { it },
    public val site: (siteId: String) -> String = { it },
)
