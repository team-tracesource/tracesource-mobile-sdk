package co.tracesource.sdk.help.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import co.tracesource.sdk.help.HelpTargetBounds
import co.tracesource.sdk.help.HelpWalkthrough
import co.tracesource.sdk.help.HelpWalkthroughStep
import co.tracesource.sdk.ui.TraceSourceTheme
import co.tracesource.sdk.ui.internal.TextOnlyButton

private val ScrimColor = Color(0x47111111) // #111111 @ 28%
private val PeachGlowColor = Color(0x6BFDBA74)
private val PeachRingColor = Color(0xFFFB923C)

/**
 * Full-screen spotlight overlay with a punched-out rounded cutout around the active walkthrough target,
 * a warm peach glowing highlight ring, and a smart-positioned HI3 Coach Card styled with [theme].
 */
@Composable
public fun HelpSpotlightOverlay(
    walkthrough: HelpWalkthrough,
    stepIndex: Int,
    step: HelpWalkthroughStep,
    targetBounds: HelpTargetBounds?,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onNext: () -> Unit,
    theme: TraceSourceTheme,
    modifier: Modifier = Modifier,
    hostRootOffset: Offset = Offset.Zero,
) {
    val density = LocalDensity.current
    val spotlightPadPx = with(density) { 6.dp.toPx() }
    val cutoutRadiusPx = with(density) { 14.dp.toPx() }
    val glowStrokePx = with(density) { 8.dp.toPx() }
    val ringStrokePx = with(density) { 2.5.dp.toPx() }
    val cardMarginPx = with(density) { 16.dp.toPx() }
    val pillClearancePx = with(density) { 80.dp.toPx() }

    val localBounds = remember(targetBounds, hostRootOffset) {
        targetBounds?.takeIf { it.isValid }?.let {
            HelpTargetBounds(
                left = it.left - hostRootOffset.x,
                top = it.top - hostRootOffset.y,
                right = it.right - hostRootOffset.x,
                bottom = it.bottom - hostRootOffset.y,
            )
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val hostWidthPx = with(density) { maxWidth.toPx() }
        val hostHeightPx = with(density) { maxHeight.toPx() }
        var cardHeightPx by remember { mutableIntStateOf(with(density) { 210.dp.roundToPx() }) }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
        ) {
            drawRect(color = ScrimColor)

            if (localBounds != null) {
                val left = (localBounds.left - spotlightPadPx).coerceAtLeast(0f)
                val top = (localBounds.top - spotlightPadPx).coerceAtLeast(0f)
                val right = (localBounds.right + spotlightPadPx).coerceAtMost(size.width)
                val bottom = (localBounds.bottom + spotlightPadPx).coerceAtMost(size.height)
                val holeSize = Size((right - left).coerceAtLeast(0f), (bottom - top).coerceAtLeast(0f))
                val corner = CornerRadius(cutoutRadiusPx, cutoutRadiusPx)

                drawRoundRect(
                    color = Color.Transparent,
                    topLeft = Offset(left, top),
                    size = holeSize,
                    cornerRadius = corner,
                    blendMode = BlendMode.Clear,
                )

                // Soft warm peach outer glow
                drawRoundRect(
                    color = PeachGlowColor,
                    topLeft = Offset(left, top),
                    size = holeSize,
                    cornerRadius = corner,
                    style = Stroke(width = glowStrokePx),
                )

                // Crisp warm peach highlight ring
                drawRoundRect(
                    color = PeachRingColor,
                    topLeft = Offset(left, top),
                    size = holeSize,
                    cornerRadius = corner,
                    style = Stroke(width = ringStrokePx),
                )
            }
        }

        val maxCardTop = (hostHeightPx - cardHeightPx - pillClearancePx).coerceAtLeast(cardMarginPx)
        val cardTopPx = if (localBounds != null) {
            val below = localBounds.bottom + spotlightPadPx + cardMarginPx
            val above = localBounds.top - spotlightPadPx - cardMarginPx - cardHeightPx
            when {
                below + cardHeightPx <= hostHeightPx - pillClearancePx -> below
                above >= cardMarginPx -> above
                else -> below.coerceIn(cardMarginPx, maxCardTop)
            }
        } else {
            maxCardTop
        }

        val cardTopDp = with(density) { cardTopPx.toDp() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = cardTopDp, start = 16.dp, end = 16.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            CoachCard(
                walkthrough = walkthrough,
                stepIndex = stepIndex,
                step = step,
                targetMissing = localBounds == null,
                onBack = onBack,
                onSkip = onSkip,
                onNext = onNext,
                theme = theme,
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .onSizeChanged { cardHeightPx = it.height },
            )
        }
    }
}

@Composable
private fun CoachCard(
    walkthrough: HelpWalkthrough,
    stepIndex: Int,
    step: HelpWalkthroughStep,
    targetMissing: Boolean,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onNext: () -> Unit,
    theme: TraceSourceTheme,
    modifier: Modifier = Modifier,
) {
    val totalSteps = walkthrough.steps.size
    val isLast = stepIndex >= totalSteps - 1

    Surface(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        shape = theme.cardShape,
        color = theme.card,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, theme.line),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.tracesource_help_step_of, stepIndex + 1, totalSteps),
                    color = theme.quietText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    repeat(totalSteps) { index ->
                        val active = index == stepIndex
                        Box(
                            modifier = Modifier
                                .size(if (active) 8.dp else 6.dp)
                                .background(
                                    color = if (active) theme.accent else theme.line,
                                    shape = CircleShape,
                                ),
                        )
                    }
                }
            }

            Text(
                text = step.title,
                color = theme.text,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )

            Text(
                text = step.body,
                color = theme.quietText,
                style = MaterialTheme.typography.bodyMedium,
            )

            if (targetMissing && !step.routeHint.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.tracesource_help_route_hint, step.routeHint!!),
                    color = theme.onNotice,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(theme.notice, theme.cardShape)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (stepIndex > 0) {
                    TextOnlyButton(
                        text = stringResource(R.string.tracesource_help_back),
                        onClick = onBack,
                        color = theme.text,
                    )
                }
                TextOnlyButton(
                    text = stringResource(R.string.tracesource_help_skip_guide),
                    onClick = onSkip,
                    color = theme.quietText,
                )
                Spacer(modifier = Modifier.weight(1f))
                Button(
                    onClick = onNext,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = theme.buttonShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = theme.accent,
                        contentColor = theme.onAccent,
                    ),
                ) {
                    Text(
                        text = stringResource(
                            if (isLast) R.string.tracesource_help_done else R.string.tracesource_help_next_step,
                        ),
                    )
                }
            }
        }
    }
}
