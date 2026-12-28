package co.tracesource.sdk.ui.internal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import co.tracesource.sdk.InternalTraceSourceApi
import co.tracesource.sdk.ui.TraceSourceTheme

/** True when large text or a small phone leaves no room for two things on one line. */
@InternalTraceSourceApi
public val isTight: Boolean
    @Composable get() = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 300

/** One line about something that happened, and one thing to do about it. It is read out when it appears. */
@InternalTraceSourceApi
@Composable
public fun Notice(text: String, action: String, onAction: () -> Unit, theme: TraceSourceTheme, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(theme.cardShape).background(theme.notice)
            .padding(start = 16.dp, end = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f).padding(vertical = 12.dp), color = theme.onNotice, style = MaterialTheme.typography.bodyMedium)
        TextOnlyButton(action, onAction, theme.onNotice)
    }
}

@InternalTraceSourceApi
@Composable
public fun TextOnlyButton(text: String, onClick: () -> Unit, color: Color, modifier: Modifier = Modifier) {
    TextButton(onClick, modifier.heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = color)) { Text(text) }
}
