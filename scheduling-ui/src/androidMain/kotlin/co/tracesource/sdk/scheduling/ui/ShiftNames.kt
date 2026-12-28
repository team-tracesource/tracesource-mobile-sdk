package co.tracesource.sdk.scheduling.ui

import androidx.compose.runtime.Immutable

/** Turns your ids into names. The API holds ids only. */
@Immutable
public class ShiftNames(
    public val role: (roleId: String) -> String = { it },
    public val site: (siteId: String) -> String = { it },
)
