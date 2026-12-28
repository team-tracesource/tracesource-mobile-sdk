package co.tracesource.sdk.scheduling.internal

import co.tracesource.sdk.Page
import co.tracesource.sdk.scheduling.Availability
import co.tracesource.sdk.scheduling.Leave
import co.tracesource.sdk.scheduling.RequestStatus
import co.tracesource.sdk.scheduling.RequestType
import co.tracesource.sdk.scheduling.Shift
import co.tracesource.sdk.scheduling.StaffRequest
import co.tracesource.sdk.scheduling.Swap
import co.tracesource.sdk.scheduling.SwapOffer
import co.tracesource.sdk.scheduling.TimeEntry
import co.tracesource.sdk.scheduling.TimeEntryStatus
import co.tracesource.sdk.scheduling.UnavailableDay
import co.tracesource.sdk.scheduling.UnavailableHours
import kotlinx.datetime.FixedOffsetTimeZone
import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.format.DateTimeComponents
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Instant

// The JSON of openapi/scheduling.yaml, field for field. Kept apart from the public classes so a
// change in the JSON does not have to break apps.

@Serializable
internal data class WirePage<T>(val items: List<T>, val nextCursor: String? = null)

internal fun <T, R : Any> WirePage<T>.toPage(map: (T) -> R): Page<R> = Page(items.map(map), nextCursor)

@Serializable
internal data class WireShift(
    val shiftId: String,
    val roleId: String,
    val siteId: String,
    val timeZone: String,
    val startsAt: String,
    val endsAt: String,
    val updatedAt: Instant,
) {
    fun toShift(): Shift = Shift(
        id = shiftId,
        roleId = roleId,
        siteId = siteId,
        timeZone = zoneOf(timeZone, startsAt),
        startsAt = Instant.parse(startsAt),
        endsAt = Instant.parse(endsAt),
        updatedAt = updatedAt,
    ).also { it.localEnd } // throws here, not later on a screen
}

/** An old phone may not know a new zone. The offset sent with the time is then still right. */
internal fun zoneOf(id: String, time: String? = null): TimeZone = try {
    TimeZone.of(id)
} catch (_: IllegalTimeZoneException) {
    val offset = time?.let { DateTimeComponents.Formats.ISO_DATE_TIME_OFFSET.parse(it).toUtcOffset() }
    FixedOffsetTimeZone(offset ?: UtcOffset.ZERO)
}

@Serializable
internal data class WireAvailability(val timeZone: String, val unavailable: List<Day>) {
    @Serializable
    data class Day(
        val date: LocalDate,
        val startTime: LocalTime? = null,
        val endTime: LocalTime? = null,
        val clashingShiftIds: List<String> = emptyList(),
    )

    fun toAvailability(): Availability = Availability(
        timeZone = zoneOf(timeZone),
        days = unavailable.map { day ->
            val hours = if (day.startTime != null && day.endTime != null) {
                UnavailableHours(day.startTime, day.endTime)
            } else {
                null
            }
            UnavailableDay(day.date, hours, day.clashingShiftIds)
        },
    )
}

@Serializable
internal enum class WireRequestType(val type: RequestType) {
    @SerialName("leave") Leave(RequestType.Leave),
    @SerialName("swap") Swap(RequestType.Swap),
    Unknown(RequestType.Unknown),
}

@Serializable
internal enum class WireRequestStatus(val status: RequestStatus) {
    @SerialName("open") Open(RequestStatus.Open),
    @SerialName("waiting") Waiting(RequestStatus.Waiting),
    @SerialName("approved") Approved(RequestStatus.Approved),
    @SerialName("declined") Declined(RequestStatus.Declined),
    @SerialName("withdrawn") Withdrawn(RequestStatus.Withdrawn),
    @SerialName("expired") Expired(RequestStatus.Expired),
    Unknown(RequestStatus.Unknown),
}

@Serializable
internal data class WireRequest(
    val requestId: String,
    // A value we add later becomes Unknown instead of breaking an older app.
    val type: WireRequestType = WireRequestType.Unknown,
    val status: WireRequestStatus = WireRequestStatus.Unknown,
    val createdAt: Instant,
    val decidedAt: Instant? = null,
    val leave: WireLeave? = null,
    val swap: WireSwap? = null,
) {
    @Serializable
    data class WireLeave(
        val firstDay: LocalDate,
        val lastDay: LocalDate,
        val clashingShiftIds: List<String> = emptyList(),
    )

    @Serializable
    data class WireSwap(val shift: WireShift, val takenByStaffId: String? = null)

    fun toRequest(): StaffRequest = StaffRequest(
        id = requestId,
        type = type.type,
        status = status.status,
        createdAt = createdAt,
        decidedAt = decidedAt,
        leave = leave?.let { Leave(it.firstDay, it.lastDay, it.clashingShiftIds) },
        swap = swap?.let { Swap(it.shift.toShift(), it.takenByStaffId != null) },
    )
}

@Serializable
internal data class WireSwapOffer(val requestId: String, val shift: WireShift, val offeredByName: String? = null) {
    fun toOffer(): SwapOffer = SwapOffer(requestId, shift.toShift(), offeredByName)
}

@Serializable
internal enum class WireTimeEntryStatus(val status: TimeEntryStatus) {
    @SerialName("open") Open(TimeEntryStatus.Open),
    @SerialName("closed") Closed(TimeEntryStatus.Closed),
    @SerialName("needs_correction") NeedsCorrection(TimeEntryStatus.NeedsCorrection),
    Unknown(TimeEntryStatus.Unknown),
}

@Serializable
internal data class WireTimeEntry(
    val entryId: String,
    val shiftId: String? = null,
    val clockedInAt: Instant,
    val clockedOutAt: Instant? = null,
    val status: WireTimeEntryStatus = WireTimeEntryStatus.Unknown,
    val sentLate: Boolean = false,
) {
    /** Not while it needs a correction: then the person went home and forgot to clock out. */
    val isAtWork get() = status == WireTimeEntryStatus.Open

    fun toEntry(): TimeEntry = TimeEntry(entryId, shiftId, clockedInAt, clockedOutAt, status.status, sentLate)
}
