package co.tracesource.sdk.internal

import co.tracesource.sdk.InternalTraceSourceApi
import kotlinx.serialization.Serializable

/** The files with work that signing out must not lose. Each product keeps an [Unsent] in its own. */
@InternalTraceSourceApi
public enum class UnsentFile(public val title: String) { Clock("clock"), Photos("photos") }

/** Saved together with the work itself, so it is right also when that product was not opened. */
@InternalTraceSourceApi
@Serializable
public data class Unsent(val waiting: Int = 0, val refused: Int = 0)

/** The part of an [UnsentFile] that signing out reads. */
@Serializable
internal class HasUnsent(val unsent: Unsent = Unsent())
