package co.tracesource.sdk

import co.tracesource.sdk.internal.ApiMethod
import co.tracesource.sdk.internal.ApiRequest
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class) // currentTime
class ApiClientTest {
    private val get = ApiRequest(ApiMethod.GET, listOf("things", "a/b c"), mapOf("cursor" to null, "from" to "2027-03-01T00:00:00+01:00"))
    private val post = ApiRequest(ApiMethod.POST, listOf("things"), key = IdempotencyKey.random())
    private val ok = """{"data":"yes"}"""

    private suspend fun TraceSource.get(request: ApiRequest = get) = session(ANNA).api.call(request, String.serializer())

    @Test
    fun buildsTheAddressAndSendsTheToken() = runTest {
        var seen: HttpRequestData? = null
        val answer = sdk { seen = it; json("""{"data":"yes","added":"later"}""") }.get()
        assertEquals("yes", answer)
        assertEquals("https://api.example.com/api/v1/things/a%2Fb%20c", seen!!.url.toString().substringBefore("?"))
        assertEquals("2027-03-01T00:00:00+01:00", seen.url.parameters["from"])
        assertNull(seen.url.parameters["cursor"])
        assertEquals("Bearer secret-token", seen.headers[HttpHeaders.Authorization])
    }

    @Test
    fun manyCallsShareOneTokenRequest() = runTest {
        var asked = 0
        val gate = CompletableDeferred<Unit>()
        val sdk = sdk(tokens = { asked++; gate.await(); tokenFor(it, "t", TestClock()) }) { json(ok) }
        val calls = List(20) { async { sdk.get() } }
        // One caller giving up must not fail the others.
        val quitter = launch { sdk.get() }
        testScheduler.runCurrent()
        quitter.cancel()
        gate.complete(Unit)
        calls.awaitAll()
        assertEquals(1, asked)
    }

    @Test
    fun aFailedTokenIsSharedAndThenTriedAgain() = runTest {
        var asked = 0
        val sdk = sdk(tokens = { if (++asked == 1) error("no session") else tokenFor(it, "t", TestClock()) }) { json(ok) }
        val failure = assertFailsWith<TraceSourceException.TokenUnavailable> { sdk.get() }
        assertIs<IllegalStateException>(failure.cause)
        assertEquals("yes", sdk.get())
    }

    @Test
    fun a401FetchesOneNewTokenThenGivesUp() = runTest {
        var asked = 0
        val used = mutableListOf<String?>()
        val sdk = sdk(tokens = { tokenFor(it, "t${++asked}", TestClock()) }) {
            used += it.headers[HttpHeaders.Authorization]
            error(401, "UNAUTHORIZED")
        }
        assertFailsWith<TraceSourceException.NotSignedIn> { sdk.get() }
        assertEquals(listOf<String?>("Bearer t1", "Bearer t2"), used)
    }

    @Test
    fun fetchesANewTokenBeforeTheOldOneEnds() = runTest {
        val clock = TestClock()
        var asked = 0
        val sdk = sdk(clock, tokens = { asked++; tokenFor(it, "t", clock) }) { json(ok) }
        sdk.get()
        clock.time += 13.minutes
        sdk.get()
        assertEquals(1, asked)
        clock.time += 90.seconds
        sdk.get()
        assertEquals(2, asked)
    }

    @Test
    fun aWrongPhoneClockDoesNotAskForATokenOnEveryCall() = runTest {
        val clock = TestClock()
        var asked = 0
        val sdk = sdk(clock, tokens = {
            asked++
            EndUserToken("t", clock.now() - 3.hours, DataMode.Test, it.customerId, it.userId)
        }) { json(ok) }
        repeat(5) { sdk.get() }
        assertEquals(1, asked)
    }

    @Test
    fun refusesATokenForSomeoneElse() = runTest {
        var calls = 0
        val sdk = sdk(tokens = { tokenFor(NOOR, "t", TestClock()) }) { calls++; json(ok) }
        assertFailsWith<TraceSourceException.WrongPerson> { sdk.get() }
        assertEquals(0, calls)
    }

    @Test
    fun refusesALiveTokenInATestApp() = runTest {
        var calls = 0
        val sdk = sdk(tokens = { tokenFor(it, "t", TestClock(), DataMode.Live) }) { calls++; json(ok) }
        assertFailsWith<TraceSourceException.WrongMode> { sdk.get() }
        assertEquals(0, calls)
    }

    @Test
    fun keepsTheSameKeyAcrossRetries() = runTest {
        val keys = mutableListOf<String?>()
        val sdk = sdk {
            keys += it.headers["Idempotency-Key"]
            when (keys.size) {
                1 -> throw IOException("lost")
                2 -> error(503, "BUSY", retryAfter = "7")
                else -> json(ok)
            }
        }
        assertEquals("yes", sdk.get(post))
        assertEquals(3, keys.size)
        assertEquals(setOf<String?>(post.key!!.value), keys.toSet())
        assertTrue(currentTime in 7_500..8_000, "waited $currentTime ms")
    }

    /** The server still works on the first try with this key. */
    @Test
    fun aConflictWithAWaitIsTriedAgainAndIsNeverFinal() = runTest {
        var calls = 0
        val quick = sdk { if (++calls < 3) error(409, "IDEMPOTENCY_KEY_IN_USE", retryAfter = "1") else json(ok) }
        assertEquals("yes", quick.get(post))
        val slow = sdk { error(409, "IDEMPOTENCY_KEY_IN_USE", retryAfter = "1") }
        assertEquals("IDEMPOTENCY_KEY_IN_USE", assertFailsWith<TraceSourceException.Busy> { slow.get(post) }.code)
    }

    /** Only the code says it, also when something in between drops the wait. */
    @Test
    fun theFirstTryStillRunsAlsoWithoutAWait() = runTest {
        var calls = 0
        val sdk = sdk { if (++calls < 3) error(409, "IDEMPOTENCY_KEY_IN_USE") else json(ok) }
        assertEquals("yes", sdk.get(post))
        val taken = sdk { calls++; error(409, "ALREADY_CLOCKED_IN", retryAfter = "1") }
        calls = 0
        assertFailsWith<TraceSourceException.Conflict> { taken.get(post) }
        assertEquals(1, calls)
    }

    /** A hotel's Wi-Fi page or a proxy must not look like a "no" from the API: work would be thrown away. */
    @Test
    fun anAnswerFromSomethingElseIsNeverARefusal() = runTest {
        listOf(400, 403, 404, 409, 413, 422).forEach { status ->
            val failure = assertFailsWith<TraceSourceException>("$status") { sdk { json("<html>", status) }.get(post) }
            assertEquals(status, assertIs<TraceSourceException.UnexpectedAnswer>(failure).status)
        }
        assertFailsWith<TraceSourceException.NotSignedIn> { sdk { json("<html>", 401) }.get() }
        assertFailsWith<TraceSourceException.Busy> { sdk { json("<html>", 502) }.get() }
    }

    @Test
    fun neverWaitsLongerThanTwentySecondsByItself() = runTest {
        val sdk = sdk { error(429, "TOO_MANY", retryAfter = "600") }
        val busy = assertFailsWith<TraceSourceException.Busy> { sdk.get() }
        assertEquals(600.seconds, busy.retryAfter)
        assertEquals(0, currentTime)
    }

    @Test
    fun readsARetryDateAndIgnoresNonsense() = runTest {
        val clock = TestClock()
        val late = sdk(clock) { error(503, "BUSY", retryAfter = "Mon, 01 Mar 2027 07:00:00 GMT") }
        assertEquals(1.hours, assertFailsWith<TraceSourceException.Busy> { late.get() }.retryAfter)
        val odd = sdk { error(503, "BUSY", retryAfter = "soon") }
        assertNull(assertFailsWith<TraceSourceException.Busy> { odd.get() }.retryAfter)
    }

    @Test
    fun givesUpAfterThreeLostConnections() = runTest {
        var calls = 0
        val sdk = sdk { calls++; throw IOException("https://secret") }
        assertFailsWith<TraceSourceException.ConnectionFailed> { sdk.get() }
        assertEquals(3, calls)
    }

    @Test
    fun errorsHaveTypesAndLeakNothing() = runTest {
        suspend fun failure(status: Int, body: String? = null) = assertFailsWith<TraceSourceException> {
            sdk { if (body == null) error(status, "CODE_A") else json(body, status) }.get()
        }
        assertIs<TraceSourceException.NotAllowed>(failure(403))
        assertIs<TraceSourceException.NotFound>(failure(404))
        assertIs<TraceSourceException.Conflict>(failure(409))
        assertIs<TraceSourceException.Busy>(failure(500))
        assertIs<TraceSourceException.UnexpectedAnswer>(failure(302))
        val invalid = assertIs<TraceSourceException.Invalid>(failure(422))
        assertEquals(listOf("at", "CODE_A", "r1"), listOf(invalid.fields.single().path, invalid.code, invalid.requestId))
        assertEquals("Anna Svensson", invalid.serverMessage)
        val broken = failure(200, """{"data":{"name":"Anna Svensson"}}""")
        assertIs<TraceSourceException.UnexpectedAnswer>(broken)
        assertIs<TraceSourceException.UnexpectedAnswer>(failure(200, "not json"))
        assertIs<TraceSourceException.UnexpectedAnswer>(failure(200, "{}"))
        listOf(invalid, broken).forEach {
            assertFalse("Svensson" in it.stackTraceToString())
            assertFalse("secret-token" in it.stackTraceToString())
        }
        assertFalse("secret" in tokenFor(ANNA, "secret", TestClock()).toString())
        assertFalse("101" in ANNA.toString())
    }

    @Test
    fun signingOutEndsCallsStillRunning() = runTest {
        val gate = CompletableDeferred<Unit>()
        val sdk = sdk { gate.await(); json(ok) }
        val session = sdk.session(ANNA)
        val call = async { runCatching { session.api.call(get, String.serializer()) } }
        testScheduler.runCurrent()
        session.signOut()
        gate.complete(Unit)
        assertIs<TraceSourceException.SignedOut>(call.await().exceptionOrNull())
        assertFailsWith<TraceSourceException.SignedOut> { session.api.call(get, String.serializer()) }
        assertTrue(sdk.session(ANNA) !== session)
        assertEquals("yes", sdk.get())
    }

    @Test
    fun aRepeatedCursorCannotLoopForEver() = runTest {
        assertFailsWith<TraceSourceException.UnexpectedAnswer> { readAllPages { Page(listOf(1), "same") } }
    }

    @Test
    fun refusesUnsafeSettings() {
        listOf("http://api.example.com", "api.example.com", "", "ftp://localhost", "https://u:p@example.com", "https://example.com?a=b")
            .forEach { assertFailsWith<IllegalArgumentException>(it) { TraceSourceConfig(it, DataMode.Live) } }
        TraceSourceConfig("http://10.0.2.2:8787/api/v1", DataMode.Test)
        listOf("", "anna@example.com", "a/b", "a".repeat(101))
            .forEach { assertFailsWith<IllegalArgumentException>(it) { Person("hotel", it) } }
        assertFailsWith<IllegalArgumentException> { ApiRequest(ApiMethod.POST, listOf("a")) }
        assertFailsWith<TraceSourceException.NotFound> { ApiRequest(ApiMethod.GET, listOf("..")) }
    }
}
