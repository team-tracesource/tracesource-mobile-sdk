package co.tracesource.sdk.help.compose

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import co.tracesource.sdk.help.HelpScreenTarget
import co.tracesource.sdk.help.HelpTargetBounds

internal interface HelpTargetRegistry {
    fun register(target: HelpScreenTarget, bounds: HelpTargetBounds)
    fun unregister(id: String)
}

internal val LocalHelpTargetRegistry: ProvidableCompositionLocal<HelpTargetRegistry?> =
    compositionLocalOf { null }

/**
 * Registers a Composable as a spotlight target inside the nearest [TraceSourceHelpHost].
 *
 * Tracks live root pixel bounds via `boundsInRoot()` and automatically unregisters when the
 * Composable leaves composition. Contains only structural metadata (never PII).
 */
public fun Modifier.traceSourceHelpTarget(
    id: String,
    label: String,
    section: String? = null,
    role: String = "button",
): Modifier = composed {
    val registry = LocalHelpTargetRegistry.current
    DisposableEffect(registry, id) {
        onDispose { registry?.unregister(id) }
    }
    this.onGloballyPositioned { coordinates ->
        if (registry == null || !coordinates.isAttached) return@onGloballyPositioned
        val rect = coordinates.boundsInRoot()
        if (rect.width > 0f && rect.height > 0f) {
            registry.register(
                target = HelpScreenTarget(id = id, label = label, role = role, section = section),
                bounds = HelpTargetBounds(
                    left = rect.left,
                    top = rect.top,
                    right = rect.right,
                    bottom = rect.bottom,
                ),
            )
        }
    }
}
