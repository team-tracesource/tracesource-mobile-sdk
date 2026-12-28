package co.tracesource.sdk.scheduling

import kotlin.time.Instant

@ConsistentCopyVisibility
public data class TimeEntry internal constructor(
    val id: String,
    val shiftId: String?,
    val clockedInAt: Instant,
    /** `null` while [status] is `Open` or `NeedsCorrection`. */
    val clockedOutAt: Instant?,
    val status: TimeEntryStatus,
    /** Sent more than five minutes after it happened, for example after being offline. */
    val sentLate: Boolean,
)

/**
 * [Open]: at work now. [NeedsCorrection]: never clocked out, so a manager must set the right times.
 * [Unknown]: newer than this SDK.
 */
public enum class TimeEntryStatus { Open, Closed, NeedsCorrection, Unknown }

public enum class ClockDirection { In, Out }

/** What happened to a tap: [Sent] to the server, or [Waiting] on the phone for a connection. */
public enum class ClockDelivery { Sent, Waiting }

/** A tap that has not reached the server. */
@ConsistentCopyVisibility
public data class UnsentClock internal constructor(
    val id: String,
    val direction: ClockDirection,
    /** When the person tapped. */
    val at: Instant,
    val shiftId: String?,
    /**
     * Set when the server refused it, for example `TIME_TOO_OLD`. It is not sent again. Tell
     * the person, then call [SchedulingClient.dismissRefusedClock].
     */
    val refusedCode: String?,
) {
    val isRefused: Boolean get() = refusedCode != null

    /** [refusedCode] as something to switch on. */
    val refusal: ClockRefusal? get() = refusedCode?.let(ClockRefusal::of)
}

/** Why the server refused a clock time. */
public enum class ClockRefusal(internal val code: String) {
    AlreadyClockedIn("ALREADY_CLOCKED_IN"),
    NotClockedIn("NOT_CLOCKED_IN"),
    /** More than five minutes ahead: the phone's clock is wrong. */
    InFuture("TIME_IN_FUTURE"),
    /** Older than the customer allows, 72 hours unless they chose something else. */
    TooOld("TIME_TOO_OLD"),
    OutBeforeIn("OUT_BEFORE_IN"),
    /** Inside another entry. */
    Overlaps("TIME_OVERLAPS"),
    /** Something else, or newer than this SDK. */
    Other("");

    internal companion object {
        fun of(code: String): ClockRefusal = entries.firstOrNull { it.code == code } ?: Other
    }
}

/** Whether the person is at work, counting taps that still wait on the phone. */
@ConsistentCopyVisibility
public data class ClockStatus internal constructor(
    val clockedInAt: Instant?,
    val shiftId: String?,
    val unsent: List<UnsentClock>,
) {
    val isAtWork: Boolean get() = clockedInAt != null
}
