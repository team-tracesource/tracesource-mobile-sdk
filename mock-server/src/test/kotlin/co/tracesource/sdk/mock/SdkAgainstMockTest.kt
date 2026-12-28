package co.tracesource.sdk.mock

import co.tracesource.sdk.DataMode
import co.tracesource.sdk.EndUserToken
import co.tracesource.sdk.IdempotencyKey
import co.tracesource.sdk.Person
import co.tracesource.sdk.StorageFolder
import co.tracesource.sdk.TraceSource
import co.tracesource.sdk.TraceSourceConfig
import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.scheduling.ClockDelivery
import co.tracesource.sdk.scheduling.ClockRefusal
import co.tracesource.sdk.scheduling.RequestStatus
import co.tracesource.sdk.scheduling.SchedulingClient
import co.tracesource.sdk.scheduling.TimeEntryStatus
import co.tracesource.sdk.scheduling.UnavailableHours
import co.tracesource.sdk.scheduling.scheduling
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** The real SDK over real HTTP. The mock checks every request against the OpenAPI file. */
class SdkAgainstMockTest {
    private val mock = MockServer()
    private val folder = Files.createTempDirectory("sdk").toFile()
    private var tokensAsked = 0
    private val sdk = TraceSource(TraceSourceConfig(mock.apiAddress, DataMode.Test), StorageFolder(folder.path)) { person ->
        tokensAsked++
        val token = mock.issueToken(person.customerId, person.userId)
        EndUserToken(token.token, Instant.parse(token.expiresAt), DataMode.Test, token.customerId, token.userId)
    }
    private val now = Clock.System.now()

    private fun staff(id: String): SchedulingClient = sdk.session(Person(Staff.HOTEL, id)).scheduling

    @AfterTest
    fun stop() {
        assertTrue(mock.calls.none { "customerId" in it.sent || "userId" in it.sent }) // the token says who and where
        mock.close()
        folder.deleteRecursively()
    }

    @Test
    fun `reads my shifts and only mine`() = runBlocking<Unit> {
        val mine = staff("emp-101").shifts(now, now + 28.days)
        val theirs = staff("emp-102").shifts(now, now + 28.days)
        assertTrue(mine.shifts.size > 5)
        assertFalse(mine.isOfflineCopy)
        assertTrue(mine.shifts.any { it.endsOnLaterDay })
        assertTrue(mine.shifts.map { it.id }.intersect(theirs.shifts.map { it.id }.toSet()).isEmpty())
        assertTrue(staff("emp-900").shifts(now, now + 28.days).shifts.isEmpty())
    }

    @Test
    fun `shows the saved copy when the server is gone`() = runBlocking<Unit> {
        val client = staff("emp-101")
        val online = client.shifts(now, now + 28.days)
        mock.close()
        val offline = client.shifts(now, now + 28.days)
        assertTrue(offline.isOfflineCopy)
        assertEquals(online.shifts, offline.shifts)
        assertFailsWith<TraceSourceException.ConnectionFailed> { staff("emp-102").shifts(now, now + 28.days) }
    }

    @Test
    fun `asks for one token when many calls need one`() = runBlocking<Unit> {
        val client = staff("emp-101")
        List(8) { async { client.availability() } }.awaitAll()
        assertEquals(1, tokensAsked)
        mock.endAllTokens()
        List(8) { async { client.availability() } }.awaitAll()
        assertEquals(2, tokensAsked)
    }

    @Test
    fun `marks and clears days`() = runBlocking<Unit> {
        val client = staff("emp-101")
        val date = client.shifts(now, now + 28.days).shifts.last().day
        client.markUnavailable(date)
        val part = client.markUnavailable(date.plus(1, kotlinx.datetime.DateTimeUnit.DAY), UnavailableHours(LocalTime(8, 0), LocalTime(12, 30)))
        assertEquals(listOf(null, UnavailableHours(LocalTime(8, 0), LocalTime(12, 30))), part.days.map { it.hours })
        assertEquals(1, part.days.first().clashingShiftIds.size)
        client.clearUnavailable(date)
        client.clearUnavailable(date)
        assertEquals(1, client.availability().days.size)
    }

    @Test
    fun `leave asked twice with one key is asked once`() = runBlocking<Unit> {
        val client = staff("emp-101")
        val day = client.shifts(now, now + 28.days).shifts.last().day
        val key = IdempotencyKey.random()
        mock.faults += Fault("requestLeave", loseAnswer = true)
        val leave = client.requestLeave(day, day, key)
        assertEquals(leave, client.requestLeave(day, day, key))
        assertEquals(RequestStatus.Waiting, leave.status)
        assertEquals(listOf(leave), client.requests().items)
        client.withdrawRequest(leave.id)
        assertEquals(RequestStatus.Withdrawn, client.requests().items.single().status)
        assertFailsWith<TraceSourceException.NotFound> { staff("emp-102").withdrawRequest(leave.id) }
    }

    @Test
    fun `offers and takes a shift once`() = runBlocking<Unit> {
        val offers = staff("emp-101").swapOffers().items
        assertEquals("Noor", offers.first().offeredByName)
        assertEquals(RequestStatus.Waiting, staff("emp-101").takeSwapOffer(offers.first().requestId).status)
        val late = assertFailsWith<TraceSourceException.Conflict> { staff("emp-900").takeSwapOffer(offers.first().requestId) }
        assertEquals("OFFER_GONE", late.code)

        val shift = staff("emp-102").shifts(now, now + 28.days).shifts.last()
        assertFailsWith<TraceSourceException.NotFound> { staff("emp-101").offerShift(shift.id) }
        assertEquals(shift.id, staff("emp-102").offerShift(shift.id).swap?.shift?.id)
    }

    @Test
    fun `a clock-in with a lost answer is done once`() = runBlocking<Unit> {
        val client = staff("emp-101")
        val at = now - 2.hours
        mock.faults += Fault("clockIn", loseAnswer = true, times = 4)
        assertEquals(ClockDelivery.Waiting, client.clockIn(at = at))
        mock.faults.clear()
        client.sendWaitingClocks()
        val entry = client.timeEntries().items.single()
        assertEquals(at, entry.clockedInAt)
        assertTrue(entry.sentLate)
        assertEquals(1, mock.calls.filter { it.operationId == "clockIn" }.map { it.key }.distinct().size)
    }

    @Test
    fun `taps made offline are sent later, in order, with their own time`() = runBlocking<Unit> {
        val client = staff("emp-101")
        mock.faults += Fault("clockIn", status = 503, retryAfter = 60)
        assertEquals(ClockDelivery.Waiting, client.clockIn(at = now - 5.hours))
        mock.faults += Fault("clockIn", status = 503, retryAfter = 60)
        assertEquals(ClockDelivery.Waiting, client.clockOut(at = now - 1.hours))
        assertEquals(false, client.refreshClockStatus().isAtWork)
        val entry = client.timeEntries().items.single()
        assertEquals(now - 5.hours to now - 1.hours, entry.clockedInAt to entry.clockedOutAt)
        assertNull(client.refreshClockStatus().unsent.firstOrNull())
    }

    @Test
    fun `a time the server refuses is named, now and after being offline`() = runBlocking<Unit> {
        val client = staff("emp-101")
        fun code(failure: TraceSourceException.Invalid) = failure.fields.single().code
        assertEquals("TIME_IN_FUTURE", code(assertFailsWith { client.clockIn(at = now + 1.hours) }))
        assertEquals("TIME_TOO_OLD", code(assertFailsWith { client.clockIn(at = now - 73.hours) }))
        assertEquals("NOT_CLOCKED_IN", assertFailsWith<TraceSourceException.Conflict> { client.clockOut() }.code)
        client.clockIn(at = now - 4.hours)
        assertEquals("ALREADY_CLOCKED_IN", assertFailsWith<TraceSourceException.Conflict> { client.clockIn() }.code)
        assertEquals("OUT_BEFORE_IN", code(assertFailsWith { client.clockOut(at = now - 5.hours) }))
        client.clockOut(at = now - 1.hours)
        assertEquals("TIME_OVERLAPS", assertFailsWith<TraceSourceException.Conflict> { client.clockIn(at = now - 2.hours) }.code)

        mock.isOffline = true
        assertEquals(ClockDelivery.Waiting, client.clockIn(at = now - 73.hours))
        mock.isOffline = false
        client.sendWaitingClocks()
        assertEquals(ClockRefusal.TooOld, client.clockStatus.first().unsent.single().refusal)
    }

    @Test
    fun `a forgotten clock-out needs a correction and does not block the next day`() = runBlocking<Unit> {
        val client = staff("emp-101")
        client.clockIn(at = now - 30.hours)
        assertFalse(client.refreshClockStatus().isAtWork)
        assertEquals(TimeEntryStatus.NeedsCorrection, client.timeEntries().items.single().status)
        client.clockIn(at = now - 2.hours)
        assertTrue(client.refreshClockStatus().isAtWork)
        client.clockOut()
        client.clockOut(at = now - 22.hours) // found later on another phone
        assertEquals(listOf(TimeEntryStatus.Closed, TimeEntryStatus.Closed), client.timeEntries().items.map { it.status })
    }

    @Test
    fun `a live app refuses the mock's test token`() = runBlocking<Unit> {
        val live = TraceSource(TraceSourceConfig(mock.apiAddress, DataMode.Live), StorageFolder(folder.path)) { person ->
            val token = mock.issueToken(person.customerId, person.userId)
            EndUserToken(token.token, Instant.parse(token.expiresAt), DataMode.valueOf(token.mode.replaceFirstChar(Char::uppercase)), token.customerId, token.userId)
        }
        assertFailsWith<TraceSourceException.WrongMode> { live.session(Person(Staff.HOTEL, "emp-101")).scheduling.availability() }
        assertTrue(mock.calls.isEmpty())
    }

    @Test
    fun `waits as long as the server asks`() = runBlocking<Unit> {
        mock.faults += Fault("getMyAvailability", status = 429, retryAfter = 1)
        val start = System.nanoTime()
        staff("emp-101").availability()
        assertTrue(System.nanoTime() - start > 900_000_000)

        mock.faults += Fault("getMyAvailability", status = 429, retryAfter = 600)
        val busy = assertFailsWith<TraceSourceException.Busy> { staff("emp-101").availability() }
        assertEquals(600, busy.retryAfter?.inWholeSeconds)
    }
}
