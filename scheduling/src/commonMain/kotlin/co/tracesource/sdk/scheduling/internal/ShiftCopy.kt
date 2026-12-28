package co.tracesource.sdk.scheduling.internal

import co.tracesource.sdk.internal.SessionStore
import co.tracesource.sdk.scheduling.ShiftList
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** The shifts of one stretch of time, exactly as the server gave them. */
@Serializable
internal data class SavedStretch(
    val from: Instant,
    val to: Instant,
    val savedAt: Instant,
    val shifts: List<WireShift>,
)

@Serializable
internal data class SavedShifts(val stretches: List<SavedStretch>) {

    /** A fresh stretch replaces what we knew about that time, so a removed shift disappears. */
    fun with(fresh: SavedStretch): SavedShifts {
        val freshIds = fresh.shifts.mapTo(mutableSetOf()) { it.shiftId }
        fun SavedStretch.cut(from: Instant, to: Instant) = copy(
            from = from,
            to = to,
            // The fresh answer has every shift that touches its time, so one that is not in it is gone.
            shifts = shifts.filter { it.shiftId !in freshIds && it.touches(from, to) && !it.touches(fresh.from, fresh.to) },
        ).takeIf { from < to }

        val rest = stretches.filter { it.to > fresh.savedAt - KEEP }.flatMap { old ->
            listOfNotNull(
                old.cut(old.from, minOf(old.to, fresh.from)),
                old.cut(maxOf(old.from, fresh.to), old.to),
            )
        }
        return SavedShifts((rest + fresh).sortedBy { it.from })
    }

    /** What we know from [from] on, up to the first gap. `null` if we know nothing about [from]. */
    fun read(from: Instant, to: Instant): ShiftList? {
        val used = mutableListOf<SavedStretch>()
        var until = from
        for (stretch in stretches) {
            if (stretch.from <= until && stretch.to > until && until < to) {
                used += stretch
                until = stretch.to
            }
        }
        if (used.isEmpty()) return null
        return ShiftList(
            shifts = used.flatMap { it.shifts }.distinctBy { it.shiftId }.toShifts(from, to),
            savedAt = used.minOf { it.savedAt },
            isOfflineCopy = true,
            knownUntil = minOf(until, to),
        )
    }
}

private val KEEP = 31.days

private fun WireShift.touches(from: Instant, to: Instant) = Instant.parse(endsAt) > from && Instant.parse(startsAt) < to

/** A night shift that started before [from] still counts while it runs. */
internal fun List<WireShift>.toShifts(from: Instant, to: Instant) =
    map { it.toShift() }.filter { it.endsAt > from && it.startsAt < to }.sortedBy { it.startsAt }

internal class ShiftCopy(private val store: SessionStore) {
    suspend fun read(from: Instant, to: Instant): ShiftList? =
        store.read(NAME, SavedShifts.serializer())?.read(from, to)

    suspend fun save(fresh: SavedStretch) {
        store.update(NAME, SavedShifts.serializer()) { (it ?: SavedShifts(emptyList())).with(fresh) }
    }

    suspend fun clear() {
        store.update(NAME, SavedShifts.serializer()) { null }
    }

    private companion object {
        const val NAME = "shifts"
    }
}
