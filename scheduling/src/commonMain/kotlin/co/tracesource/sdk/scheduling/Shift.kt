package co.tracesource.sdk.scheduling

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * One of the person's shifts. [startsAt] and [endsAt] are exact moments; the `local` values are
 * what the clock on the wall at the site shows.
 */
@ConsistentCopyVisibility
public data class Shift internal constructor(
    val id: String,
    /** Your own id. The API does not hold names, so your app gives the text to show. */
    val roleId: String,
    val siteId: String,
    /** The site's zone, not the phone's. */
    val timeZone: TimeZone,
    val startsAt: Instant,
    val endsAt: Instant,
    val updatedAt: Instant,
) {
    public val localStart: LocalDateTime get() = startsAt.toLocalDateTime(timeZone)
    public val localEnd: LocalDateTime get() = endsAt.toLocalDateTime(timeZone)

    /** The day it starts, at the site. A night shift belongs to the evening it starts. */
    public val day: LocalDate get() = localStart.date

    /** True for a night shift. */
    public val endsOnLaterDay: Boolean get() = localEnd.date > day

    /** Real time worked, so 22:00 to 06:00 is 7 or 9 hours when the clocks change. */
    public val duration: Duration get() = endsAt - startsAt
}

/** Shifts, and how much the answer can be trusted. */
@ConsistentCopyVisibility
public data class ShiftList internal constructor(
    /** Earliest first. */
    val shifts: List<Shift>,
    /** When this came from the server. */
    val savedAt: Instant,
    /** True when the server could not be reached and this is the copy on the phone. */
    val isOfflineCopy: Boolean,
    /** The copy may end before the time you asked for. After this moment we do not know. */
    val knownUntil: Instant,
)
