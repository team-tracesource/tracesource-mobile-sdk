package co.tracesource.sdk.scheduling

import co.tracesource.sdk.IdempotencyKey
import co.tracesource.sdk.Page
import co.tracesource.sdk.Session
import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.internal.ApiMethod
import co.tracesource.sdk.internal.ApiRequest
import co.tracesource.sdk.readAllPages
import co.tracesource.sdk.scheduling.internal.ClockQueue
import co.tracesource.sdk.scheduling.internal.SavedClock
import co.tracesource.sdk.scheduling.internal.SavedStretch
import co.tracesource.sdk.scheduling.internal.ShiftCopy
import co.tracesource.sdk.scheduling.internal.WireAvailability
import co.tracesource.sdk.scheduling.internal.WirePage
import co.tracesource.sdk.scheduling.internal.WireRequest
import co.tracesource.sdk.scheduling.internal.WireShift
import co.tracesource.sdk.scheduling.internal.WireSwapOffer
import co.tracesource.sdk.scheduling.internal.WireTimeEntry
import co.tracesource.sdk.scheduling.internal.toPage
import co.tracesource.sdk.scheduling.internal.toShifts
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock
import kotlin.time.Instant

/** Scheduling for the person in this session. */
public val Session.scheduling: SchedulingClient
    get() = part("scheduling") { SchedulingClient(it) }

/**
 * What one person can do with their own schedule. Who it is always comes from the token.
 *
 * Every call throws [TraceSourceException] when it fails, and nothing else.
 */
public class SchedulingClient internal constructor(private val session: Session) {
    private val api = session.api
    internal val clock: Clock = session.clock
    private val copy = ShiftCopy(session.store)
    private val clocks = ClockQueue(session.store, api)

    internal suspend fun awaitSignOut() = session.awaitSignOut()

    // Shifts

    /**
     * Published shifts between two moments, at most 62 days apart. They are saved on the phone, and
     * the saved copy answers when the server cannot: see [ShiftList.isOfflineCopy].
     */
    public suspend fun shifts(from: Instant, to: Instant): ShiftList {
        requireInOrder(from < to)
        return try {
            val askedAt = clock.now()
            val query = mapOf("from" to from.toString(), "to" to to.toString())
            val rows = readAllPages { cursor -> page("shifts", WireShift.serializer(), cursor, query) { it } }
            val shifts = answered { rows.toShifts(from, to) }
            try {
                copy.save(SavedStretch(from, to, askedAt, rows))
            } catch (_: TraceSourceException.StorageFailed) {
                // A full phone can still show what the server said.
            }
            ShiftList(shifts, askedAt, isOfflineCopy = false, knownUntil = to)
        } catch (failure: TraceSourceException) {
            when (failure) {
                is TraceSourceException.ConnectionFailed, is TraceSourceException.Busy ->
                    copy.read(from, to) ?: throw failure
                is TraceSourceException.NotAllowed, is TraceSourceException.NotFound -> {
                    copy.clear() // they may no longer see it, on the phone either
                    throw failure
                }
                else -> throw failure
            }
        }
    }

    /** Only the copy on the phone: quick, and never a call. `null` if nothing is saved for [from]. */
    public suspend fun savedShifts(from: Instant, to: Instant): ShiftList? {
        requireInOrder(from < to)
        return copy.read(from, to)
    }

    // Days I cannot work

    public suspend fun availability(): Availability =
        api.call(ApiRequest(ApiMethod.GET, me("availability")), WireAvailability.serializer())
            .let { answered(it::toAvailability) }

    /** Marks [date], or part of it. Marking the same day again replaces it. */
    public suspend fun markUnavailable(date: LocalDate, hours: UnavailableHours? = null): Availability {
        val body = buildJsonObject {
            hours?.let {
                put("startTime", it.start.toHourAndMinute())
                put("endTime", it.end.toHourAndMinute())
            }
        }
        return api.call(
            ApiRequest(ApiMethod.PUT, me("availability", date.toString()), body = body),
            WireAvailability.serializer(),
        ).let { answered(it::toAvailability) }
    }

    public suspend fun clearUnavailable(date: LocalDate) {
        api.call(ApiRequest(ApiMethod.DELETE, me("availability", date.toString())))
    }

    // Leave and swaps

    /** Leave and swaps this person asked for, newest first. */
    public suspend fun requests(cursor: String? = null): Page<StaffRequest> =
        page("requests", WireRequest.serializer(), cursor) { it.toRequest() }

    /** Asks a manager for leave. There is no field for a reason, on purpose. */
    public suspend fun requestLeave(
        firstDay: LocalDate,
        lastDay: LocalDate,
        key: IdempotencyKey = IdempotencyKey.random(),
    ): StaffRequest {
        requireInOrder(firstDay <= lastDay)
        return ask(me("leave-requests"), key, buildJsonObject {
            put("firstDay", firstDay.toString())
            put("lastDay", lastDay.toString())
        })
    }

    /** Takes back leave or a swap offer that is not decided yet. */
    public suspend fun withdrawRequest(requestId: String) {
        api.call(ApiRequest(ApiMethod.DELETE, me("requests", requestId)))
    }

    /** Colleagues' shifts this person may take, earliest first. */
    public suspend fun swapOffers(cursor: String? = null): Page<SwapOffer> =
        page("swap-offers", WireSwapOffer.serializer(), cursor) { it.toOffer() }

    /** Offers one of the person's own shifts. It stays theirs until the swap is approved. */
    public suspend fun offerShift(shiftId: String, key: IdempotencyKey = IdempotencyKey.random()): StaffRequest =
        ask(me("swap-offers"), key, buildJsonObject { put("shiftId", shiftId) })

    /**
     * Takes a colleague's shift. First come, first served: a [TraceSourceException.Conflict] with
     * `OFFER_GONE` means someone was faster, `SWAP_BREAKS_RULES` that it no longer fits.
     */
    public suspend fun takeSwapOffer(requestId: String, key: IdempotencyKey = IdempotencyKey.random()): StaffRequest =
        ask(me("swap-offers", requestId, "take"), key, body = null)

    // Clocking in and out

    /** At work or not, now and after every change. It never makes a call. */
    public val clockStatus: Flow<ClockStatus> get() = clocks.status

    /**
     * Saves the tap on the phone, then tries to send it. Offline it answers
     * [ClockDelivery.Waiting], and [sendWaitingClocks] sends it later with this same time.
     */
    public suspend fun clockIn(shiftId: String? = null, at: Instant = clock.now()): ClockDelivery =
        clocks.add(SavedClock(IdempotencyKey.random().value, ClockDirection.In, at, shiftId))

    /** See [clockIn]. */
    public suspend fun clockOut(at: Instant = clock.now()): ClockDelivery =
        clocks.add(SavedClock(IdempotencyKey.random().value, ClockDirection.Out, at))

    /**
     * Sends taps that wait, oldest first. Call it when your app opens or the connection returns.
     * The server refuses times older than the customer allows, 72 hours unless they chose something else. If taps still wait afterwards, it throws why.
     */
    public suspend fun sendWaitingClocks(): Unit = clocks.sendWaiting()

    /** Sends waiting taps, then asks the server whether the person is at work. */
    public suspend fun refreshClockStatus(): ClockStatus = clocks.refresh {
        page("time-entries", WireTimeEntry.serializer(), null) { it }.items.firstOrNull { it.isAtWork }
    }

    /** Removes a refused tap once the person has seen it. A tap that still waits is kept. */
    public suspend fun dismissRefusedClock(id: String): Unit = clocks.dismiss(id)

    /** Clocked time, newest first. Taps that still wait are not in it. */
    public suspend fun timeEntries(cursor: String? = null): Page<TimeEntry> =
        page("time-entries", WireTimeEntry.serializer(), cursor) { it.toEntry() }

    private suspend fun ask(path: List<String>, key: IdempotencyKey, body: JsonObject?): StaffRequest =
        api.call(ApiRequest(ApiMethod.POST, path, body = body, key = key), WireRequest.serializer())
            .let { answered(it::toRequest) }

    private suspend fun <T, R : Any> page(
        name: String,
        row: KSerializer<T>,
        cursor: String?,
        query: Map<String, String> = emptyMap(),
        map: (T) -> R,
    ): Page<R> {
        val all = query + mapOf("limit" to PAGE_SIZE, "cursor" to cursor)
        val page = api.call(ApiRequest(ApiMethod.GET, me(name), all), WirePage.serializer(row))
        return answered { page.toPage(map) }
    }

    private fun me(vararg path: String) = listOf("scheduling", "me", *path)

    /** A time that cannot be read, or that no calendar has, is a broken answer and not a crash in the app. */
    private fun <T> answered(read: () -> T): T = try {
        read()
    } catch (_: RuntimeException) {
        throw TraceSourceException.UnexpectedAnswer(200, null)
    }

    private fun requireInOrder(ok: Boolean) {
        if (!ok) throw TraceSourceException.Invalid(422, "END_BEFORE_START", null, null, emptyList())
    }

    private fun kotlinx.datetime.LocalTime.toHourAndMinute() =
        "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"

    private companion object {
        const val PAGE_SIZE = "100"
    }
}
