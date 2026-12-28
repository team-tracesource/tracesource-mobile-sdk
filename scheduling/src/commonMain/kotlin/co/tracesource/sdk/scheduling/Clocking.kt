package co.tracesource.sdk.scheduling

import kotlin.time.Instant

@ConsistentCopyVisibility
public data class TimeEntry internal constructor(
    val id: String,
    val shiftId: String?,
    val clockedInAt: Instant,
    /** `null` while still at work. */
    val clockedOutAt: Instant?,
    /** Sent more than five minutes after it happened, for example after being offline. */
    val sentLate: Boolean,
)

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
     * Set when the server refused it, for example `ALREADY_CLOCKED_IN`. It is not sent again. Tell
     * the person, then call [SchedulingClient.dismissRefusedClock].
     */
    val refusedCode: String?,
) {
    val isRefused: Boolean get() = refusedCode != null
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
