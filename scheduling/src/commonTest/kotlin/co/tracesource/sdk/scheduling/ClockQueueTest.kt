package co.tracesource.sdk.scheduling

import co.tracesource.sdk.TraceSourceException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class ClockQueueTest {
    private val api = FakeApi()
    private val start: Instant = api.clock.time

    private fun answerAll() {
        api.answer = {
            when (it.path) {
                "clock-in" -> 201 to """{"data":${entryJson("2027-03-01T06:00:00Z", shift = "a")}}"""
                "clock-out" -> 200 to """{"data":${entryJson("2027-03-01T06:00:00Z", "2027-03-01T14:00:00Z", "a")}}"""
                else -> page()
            }
        }
    }

    @Test
    fun offlineTapsSurviveARestartAndGoOutInOrderWithTheirOwnTime() = runTest {
        assertEquals(ClockDelivery.Waiting, api.open().clockIn("a"))
        api.clock.time += 8.hours
        assertEquals(ClockDelivery.Waiting, api.open().clockOut())
        val offlineKey = api.sent.first().key

        api.sent.clear()
        api.clock.time += 3.hours
        answerAll()
        val client = api.open()
        assertEquals(2, client.clockStatus.first().unsent.size)
        client.sendWaitingClocks()
        assertEquals(listOf("clock-in", "clock-out"), api.sent.map { it.path })
        assertEquals("""{"at":"$start","shiftId":"a"}""", api.sent[0].body)
        assertEquals("""{"at":"${start + 8.hours}"}""", api.sent[1].body)
        assertEquals(offlineKey, api.sent[0].key)
        assertTrue(client.clockStatus.first().unsent.isEmpty())

        client.sendWaitingClocks()
        assertEquals(2, api.sent.size)
    }

    @Test
    fun sendersAtTheSameTimeSendOnce() = runTest {
        val client = api.open()
        client.clockIn()
        api.sent.clear()
        answerAll()
        List(5) { async { client.sendWaitingClocks() } }.awaitAll()
        assertEquals(1, api.sent.size)
    }

    @Test
    fun aRefusedTapThrowsOnceAndIsNotKept() = runTest {
        api.answer = { refusal(409, "ALREADY_CLOCKED_IN") }
        val client = api.open()
        val refused = assertFailsWith<TraceSourceException.Conflict> { client.clockIn() }
        assertEquals("ALREADY_CLOCKED_IN", refused.code)
        assertTrue(client.clockStatus.first().unsent.isEmpty())
    }

    @Test
    fun aTapRefusedLaterIsKeptToShowAndDoesNotBlockTheNext() = runTest {
        api.open().clockIn()
        api.open().clockOut()
        val good = api.answer
        answerAll()
        val works = api.answer
        api.answer = { if (it.path == "clock-in") refusal(422, "VALIDATION_FAILED") else works(it) }
        val client = api.open()
        client.sendWaitingClocks()
        val left = client.clockStatus.first().unsent.single()
        assertEquals("VALIDATION_FAILED", left.refusedCode)
        assertEquals(ClockDirection.In, left.direction)
        client.dismissRefusedClock(left.id)
        assertTrue(client.clockStatus.first().unsent.isEmpty())
        api.answer = good
    }

    @Test
    fun aWaitingTapCannotBeDismissed() = runTest {
        val client = api.open()
        client.clockIn()
        client.dismissRefusedClock(client.clockStatus.first().unsent.single().id)
        assertEquals(1, client.clockStatus.first().unsent.size)
    }

    @Test
    fun aSignInProblemOrBusyServerKeepsTheTap() = runTest {
        val client = api.open()
        listOf(refusal(401, "UNAUTHORIZED"), refusal(403, "FORBIDDEN"), refusal(500, "OOPS")).forEachIndexed { i, answer ->
            api.answer = { answer }
            assertEquals(ClockDelivery.Waiting, client.clockIn())
            assertFailsWith<TraceSourceException.Refused> { client.sendWaitingClocks() }
            assertEquals(i + 1, client.clockStatus.first().unsent.size)
        }
    }

    @Test
    fun aTapTheServerIsStillBusyWithIsKept() = runTest {
        val client = api.open()
        api.answer = { refusal(409, "IDEMPOTENCY_KEY_IN_USE") }
        api.retryAfter = "1"
        assertEquals(ClockDelivery.Waiting, client.clockIn())
        assertFalse(client.clockStatus.first().unsent.single().isRefused)
        answerAll()
        client.sendWaitingClocks()
        assertTrue(client.clockStatus.first().unsent.isEmpty())
    }

    @Test
    fun statusCountsTapsThatStillWait() = runTest {
        val client = api.open()
        assertFalse(client.clockStatus.first().isAtWork)
        client.clockIn("a")
        assertEquals(start to "a", client.clockStatus.first().let { it.clockedInAt to it.shiftId })
        client.clockOut()
        assertFalse(client.clockStatus.first().isAtWork)
    }

    @Test
    fun theServerDecidesWhetherSomeoneIsAtWork() = runTest {
        api.answer = { page(entryJson("2027-02-28T21:00:00Z", shift = "night")) }
        val status = api.open().refreshClockStatus()
        assertEquals("night", status.shiftId)
        // And it is remembered for when there is no connection.
        api.answer = { null }
        assertTrue(api.open().clockStatus.first().isAtWork)
    }
}
