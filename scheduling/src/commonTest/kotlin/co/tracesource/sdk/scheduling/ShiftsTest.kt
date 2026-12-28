package co.tracesource.sdk.scheduling

import co.tracesource.sdk.TraceSourceException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.io.files.SystemFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

class ShiftsTest {
    private val api = FakeApi()
    private val from = moment("2027-03-01T00:00:00Z")
    private val day = shiftJson("a", "2027-03-02T07:00:00+01:00", "2027-03-02T15:00:00+01:00")
    private val later = shiftJson("b", "2027-03-10T07:00:00+01:00", "2027-03-10T15:00:00+01:00")

    private suspend fun one(json: String): Shift {
        api.answer = { page(json) }
        return api.open().shifts(moment("2027-01-01T00:00:00Z"), moment("2027-12-31T00:00:00Z")).shifts.single()
    }

    @Test
    fun aNightShiftBelongsToTheEveningItStarts() = runTest {
        val night = one(shiftJson("n", "2027-03-02T22:00:00+01:00", "2027-03-03T06:00:00+01:00"))
        assertEquals(LocalDate(2027, 3, 2), night.day)
        assertTrue(night.endsOnLaterDay)
        assertEquals(8.hours, night.duration)
    }

    @Test
    fun aNightWhenClocksChangeHasItsRealLength() = runTest {
        val spring = one(shiftJson("s", "2027-03-27T22:00:00+01:00", "2027-03-28T06:00:00+02:00"))
        assertEquals(7.hours, spring.duration)
        assertEquals(LocalTime(6, 0), spring.localEnd.time)
        val autumn = one(shiftJson("w", "2027-10-30T22:00:00+02:00", "2027-10-31T06:00:00+01:00"))
        assertEquals(9.hours, autumn.duration)
        assertEquals(LocalTime(22, 0) to LocalTime(6, 0), autumn.localStart.time to autumn.localEnd.time)
    }

    @Test
    fun timesAreTheSitesWhateverTheOffsetSent() = runTest {
        // Sent in UTC, shown as the wall clock in Dubai, where it is already the next day.
        val shift = one(shiftJson("d", "2027-03-02T21:00:00Z", "2027-03-03T05:00:00Z", zone = "Asia/Dubai"))
        assertEquals(LocalDate(2027, 3, 3), shift.day)
        assertEquals(LocalTime(1, 0), shift.localStart.time)
        assertFalse(shift.endsOnLaterDay)
    }

    @Test
    fun aZoneThePhoneDoesNotKnowFallsBackToTheOffset() = runTest {
        val shift = one(shiftJson("m", "2027-03-02T07:00:00+05:00", "2027-03-02T15:00:00+05:00", zone = "Mars/Base"))
        assertEquals(LocalTime(7, 0), shift.localStart.time)
    }

    @Test
    fun readsEveryPageAndTheOfflineCopyIsTheSame() = runTest {
        api.answer = { if ("cursor" in it.query) page(later) else page(day, next = "c2") }
        val online = api.open().shifts(from, from + 28.days)
        assertEquals(listOf("a", "b"), online.shifts.map { it.id })
        api.answer = { null }
        api.clock.time += 5.hours
        val offline = api.open().shifts(from, from + 28.days)
        assertEquals(online.shifts, offline.shifts)
        assertTrue(offline.isOfflineCopy)
        assertEquals(moment("2027-03-01T06:00:00Z"), offline.savedAt)
    }

    @Test
    fun theNextDayTheCopyStillAnswersAndSaysHowFarItKnows() = runTest {
        api.answer = { page(day, later) }
        api.open().shifts(from, from + 28.days)
        api.answer = { null }
        val copy = api.open().shifts(from + 1.days, from + 29.days)
        assertEquals(from + 28.days, copy.knownUntil)
        assertFailsWith<TraceSourceException.ConnectionFailed> { api.open().shifts(from - 1.days, from + 2.days) }
        assertFailsWith<TraceSourceException.ConnectionFailed> { api.open().shifts(from + 40.days, from + 50.days) }
    }

    @Test
    fun aRemovedShiftLeavesTheCopyAndOtherWeeksStay() = runTest {
        api.answer = { page(day, later) }
        api.open().shifts(from, from + 28.days)
        api.answer = { page() }
        api.open().shifts(from, from + 5.days)
        assertEquals(listOf("b"), api.open().savedShifts(from, from + 28.days)?.shifts?.map { it.id })
        // A shift that moved is shown once, at its new time.
        api.answer = { page(shiftJson("b", "2027-03-03T07:00:00+01:00", "2027-03-03T15:00:00+01:00")) }
        api.open().shifts(from, from + 5.days)
        assertEquals(LocalDate(2027, 3, 3), api.open().savedShifts(from, from + 28.days)?.shifts?.single()?.day)
    }

    /** An app that asks from now on, week by week, still knows the shift that began last night. */
    @Test
    fun readingLaterWeeksKeepsTheShiftThatIsRunning() = runTest {
        val night = shiftJson("n", "2027-02-28T22:00:00+01:00", "2027-03-01T08:00:00+01:00")
        val now = api.clock.time
        api.answer = { page(night, day) }
        api.open().shifts(now, now + 7.days)
        api.answer = { page(later) }
        api.open().shifts(now + 7.days, now + 14.days)
        assertEquals(listOf("n", "a", "b"), api.open().savedShifts(now, now + 14.days)?.shifts?.map { it.id })
        // It is gone once the server no longer has it.
        api.answer = { page() }
        api.open().shifts(now, now + 1.days)
        assertEquals(listOf("a", "b"), api.open().savedShifts(now, now + 14.days)?.shifts?.map { it.id })
    }

    @Test
    fun aFullPhoneStillShowsWhatTheServerSaid() = runTest {
        SystemFileSystem.sink(api.path).close() // a file where the folder should be, so nothing can be saved
        api.answer = { page(day) }
        assertEquals(listOf("a"), api.open().shifts(from, from + 28.days).shifts.map { it.id })
    }

    @Test
    fun aTimeNoCalendarHasIsABrokenAnswer() = runTest {
        listOf("+999999999-12-31T23:59:59Z", "-999999999-01-01T00:00:00Z", "2027-03-02T25:00:00Z", "").forEach { odd ->
            api.answer = { page(shiftJson("x", "2027-03-02T07:00:00+01:00", odd, zone = "Pacific/Kiritimati")) }
            val shown = runCatching { api.open().shifts(from, from + 28.days).shifts.map { listOf(it.day, it.localEnd, it.endsOnLaterDay) } }
            shown.exceptionOrNull()?.let { assertIs<TraceSourceException>(it, odd) }
        }
    }

    @Test
    fun losingAccessAlsoEmptiesThePhone() = runTest {
        api.answer = { page(day) }
        api.open().shifts(from, from + 28.days)
        api.answer = { refusal(403, "FORBIDDEN") }
        assertFailsWith<TraceSourceException.NotAllowed> { api.open().shifts(from, from + 28.days) }
        assertNull(api.open().savedShifts(from, from + 28.days))
    }

    @Test
    fun aBrokenAnswerIsAnErrorAndIsNotSaved() = runTest {
        api.answer = { page(shiftJson("x", "yesterday", "2027-03-02T15:00:00+01:00")) }
        assertFailsWith<TraceSourceException.UnexpectedAnswer> { api.open().shifts(from, from + 28.days) }
        assertNull(api.open().savedShifts(from, from + 28.days))
    }

    @Test
    fun valuesAddedLaterBecomeUnknown() = runTest {
        api.answer = {
            page("""{"requestId":"r","type":"training","status":"paused","staffId":"e","createdAt":"2027-02-20T08:00:00Z","decidedAt":null,"new":1}""")
        }
        val request = api.open().requests().items.single()
        assertEquals(RequestType.Unknown to RequestStatus.Unknown, request.type to request.status)
    }

    @Test
    fun wrongInputIsATypedErrorWithoutACall() = runTest {
        val client = api.open()
        assertFailsWith<TraceSourceException.Invalid> { client.shifts(from, from) }
        assertFailsWith<TraceSourceException.Invalid> { client.requestLeave(LocalDate(2027, 3, 2), LocalDate(2027, 3, 1)) }
        assertFailsWith<TraceSourceException.NotFound> { client.withdrawRequest("..") }
        assertTrue(api.sent.isEmpty())
    }
}
