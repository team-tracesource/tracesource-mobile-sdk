package co.tracesource.sdk.scheduling

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

/** Days the person marked as not possible. Marking a day never cancels a shift. */
@ConsistentCopyVisibility
public data class Availability internal constructor(
    /** The zone the days are read in. */
    val timeZone: TimeZone,
    val days: List<UnavailableDay>,
)

@ConsistentCopyVisibility
public data class UnavailableDay internal constructor(
    val date: LocalDate,
    /** `null` means the whole day. */
    val hours: UnavailableHours?,
    /** Published shifts the person still has then. */
    val clashingShiftIds: List<String>,
)

/** Part of a day. An [end] at or before [start] means the next day. */
public data class UnavailableHours(val start: LocalTime, val end: LocalTime)

public enum class RequestType { Leave, Swap, Unknown }

/** [Open]: a swap nobody has taken. [Waiting]: a manager must decide. */
public enum class RequestStatus { Open, Waiting, Approved, Declined, Withdrawn, Expired, Unknown }

/** Leave or a swap. [leave] or [swap] is filled to match [type]. */
@ConsistentCopyVisibility
public data class StaffRequest internal constructor(
    val id: String,
    val type: RequestType,
    val status: RequestStatus,
    val createdAt: Instant,
    val decidedAt: Instant?,
    val leave: Leave?,
    val swap: Swap?,
)

@ConsistentCopyVisibility
public data class Leave internal constructor(
    val firstDay: LocalDate,
    val lastDay: LocalDate,
    /** Shifts the person still has on those days. Leave does not remove them. */
    val clashingShiftIds: List<String>,
)

@ConsistentCopyVisibility
public data class Swap internal constructor(val shift: Shift, val isTaken: Boolean)

/** A colleague's shift this person may take. */
@ConsistentCopyVisibility
public data class SwapOffer internal constructor(
    val requestId: String,
    val shift: Shift,
    val offeredByName: String?,
)
