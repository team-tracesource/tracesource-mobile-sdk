package co.tracesource.sdk.scheduling.ui

import android.content.Context
import android.text.format.DateFormat
import co.tracesource.sdk.scheduling.Shift
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalDateTime
import kotlinx.datetime.toLocalDateTime
import java.text.NumberFormat
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.DurationUnit
import kotlin.time.Instant

/** Times and days in the phone's language and its 12 or 24 hour setting. */
internal class ShiftFormat(context: Context, private val locale: Locale, private val phoneZone: TimeZone) {
    private val time = pattern(if (DateFormat.is24HourFormat(context)) "Hm" else "hm")
    private val day = pattern("EEEEdMMMM")
    private val dayAndTime = pattern(if (DateFormat.is24HourFormat(context)) "EEEHm" else "EEEhm")
    private val hours = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }

    fun time(at: LocalDateTime): String = time.format(at.toJavaLocalDateTime())

    /** For things that happened on this phone, such as saving the copy. */
    fun phoneTime(at: Instant, today: LocalDate): String {
        val local = at.toLocalDateTime(phoneZone)
        return (if (local.date == today) time else dayAndTime).format(local.toJavaLocalDateTime())
    }

    fun day(date: LocalDate): String =
        day.format(date.toJavaLocalDate()).replaceFirstChar { it.titlecase(locale) }

    fun range(shift: Shift): String = "${time(shift.localStart)} – ${time(shift.localEnd)}"

    fun hours(duration: Duration): String = hours.format(duration.toDouble(DurationUnit.HOURS))

    /** The site's city, only when its clock differs from this phone's. */
    fun otherZone(shift: Shift): String? = shift.timeZone.id.substringAfterLast('/').replace('_', ' ')
        .takeIf { shift.timeZone.offsetAt(shift.startsAt) != phoneZone.offsetAt(shift.startsAt) }

    private fun pattern(parts: String) =
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, parts), locale)
}
