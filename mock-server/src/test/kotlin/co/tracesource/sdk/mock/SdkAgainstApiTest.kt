package co.tracesource.sdk.mock

import co.tracesource.sdk.DataMode
import co.tracesource.sdk.EndUserToken
import co.tracesource.sdk.IdempotencyKey
import co.tracesource.sdk.InternalTraceSourceApi
import co.tracesource.sdk.Person
import co.tracesource.sdk.Session
import co.tracesource.sdk.SignOut
import co.tracesource.sdk.StorageFolder
import co.tracesource.sdk.TraceSource
import co.tracesource.sdk.TraceSourceConfig
import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.internal.ApiMethod
import co.tracesource.sdk.internal.ApiRequest
import co.tracesource.sdk.scheduling.ClockDelivery
import co.tracesource.sdk.scheduling.scheduling
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The SDK, a partner's server and the real Api together. Only `scripts/join-api/run.sh` runs it.
 * Keys, customers, tokens, limits and repeats are the Api's own; the staff calls are stand-ins.
 */
@OptIn(InternalTraceSourceApi::class)
@EnabledIfEnvironmentVariable(named = "TRACESOURCE_API_URL", matches = ".+")
class SdkAgainstApiTest {
    private val api = System.getenv("TRACESOURCE_API_URL").orEmpty()
    private val servers = mutableListOf<PartnerServer>()
    private val partner = server("TEST")
    private val folder = Files.createTempDirectory("sdk").toFile()
    private val hotel = "join-hotel-${UUID.randomUUID()}"
    private val anna = Person(hotel, "join-emp-1")
    private val day = LocalDate(2027, 3, 15)

    private fun server(key: String) =
        PartnerServer(api, System.getenv("TRACESOURCE_${key}_KEY").orEmpty()).also { servers += it }

    private class PhoneClock(var ahead: Duration = Duration.ZERO) : Clock {
        override fun now() = Clock.System.now() + ahead
    }

    /** An app on a phone. It knows the partner's address and its own sign-in, and no key. */
    private fun phone(
        person: Person = anna,
        server: PartnerServer = partner,
        clock: Clock = Clock.System,
        givesUpAfter: Duration = 30.seconds,
        signedInAs: Person = person,
    ): Session {
        val login = server.signIn(signedInAs.customerId, signedInAs.userId)
        val http = HttpClient(OkHttp) { install(HttpTimeout) { requestTimeoutMillis = givesUpAfter.inWholeMilliseconds } }
        return TraceSource(TraceSourceConfig(api, DataMode.Test), { fetchToken(server, login) }, StorageFolder(folder.path), clock, http)
            .session(person)
    }

    private fun fetchToken(server: PartnerServer, login: String): EndUserToken {
        val call = URI(server.tokenAddress).toURL().openConnection() as HttpURLConnection
        call.setRequestProperty("Session", login)
        check(call.responseCode == 201) { "Our server answered ${call.responseCode}." }
        val token = Json.parseToJsonElement(call.inputStream.readBytes().decodeToString()).jsonObject.getValue("data").jsonObject
        fun text(name: String) = token.getValue(name).jsonPrimitive.content
        return EndUserToken(text("token"), Instant.parse(text("expiresAt")), DataMode.valueOf(text("mode").replaceFirstChar(Char::uppercase)), text("customerId"), text("userId"))
    }

    private suspend fun Session.shiftIds(): List<String> {
        val now = Clock.System.now()
        return scheduling.shifts(now, now + 28.days).also { assertTrue(!it.isOfflineCopy) }.shifts.map { it.id }
    }

    @AfterTest
    fun stop() {
        servers.forEach { it.close() }
        folder.deleteRecursively()
    }

    @Test
    fun `a customer is added, then their people get in`() = runBlocking<Unit> {
        assertFailsWith<TraceSourceException.TokenUnavailable> { phone().shiftIds() }
        assertEquals(200, partner.addCustomer(hotel))
        assertEquals(200, partner.addCustomer(hotel))
        val session = phone()
        List(8) { async { session.shiftIds() } }.awaitAll().forEach { assertEquals(listOf("shift-of-join-emp-1"), it) }
        assertEquals(1, partner.tokensGiven.get())
        assertEquals(listOf("shift-of-join-emp-2"), phone(Person(hotel, "join-emp-2")).shiftIds())
    }

    @Test
    fun `a new token is fetched before the old one ends`() = runBlocking<Unit> {
        partner.addCustomer(hotel)
        val clock = PhoneClock()
        val session = phone(clock = clock)
        session.shiftIds()
        clock.ahead = 13.minutes
        session.shiftIds()
        assertEquals(1, partner.tokensGiven.get())
        clock.ahead = 14.minutes + 30.seconds
        session.shiftIds()
        assertEquals(2, partner.tokensGiven.get())
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "TRACESOURCE_WAIT_FOR_EXPIRY", matches = ".+")
    fun `a token that really ended is replaced, also on a phone with a slow clock`() = runBlocking<Unit> {
        partner.addCustomer(hotel)
        val (status, answer) = partner.issueToken(hotel, "join-emp-1")
        assertEquals(201, status)
        val old = Json.parseToJsonElement(answer).jsonObject.getValue("data").jsonObject.getValue("token").jsonPrimitive.content
        fun oldTokenAnswers() = (URI("$api/scheduling/me/requests").toURL().openConnection() as HttpURLConnection).run {
            setRequestProperty("Authorization", "Bearer $old")
            responseCode to errorStream?.readBytes()?.decodeToString().orEmpty()
        }
        assertEquals(200, oldTokenAnswers().first)
        val slowServer = server("TEST")
        val right = phone()
        val slow = phone(server = slowServer, clock = PhoneClock(-(1.hours)))
        right.shiftIds()
        slow.shiftIds()

        delay(15.minutes + 30.seconds)
        val (refused, why) = oldTokenAnswers()
        assertEquals(401, refused)
        assertTrue("TOKEN_EXPIRED" in why)
        right.shiftIds()
        slow.shiftIds() // it thinks the token has an hour left, is refused once, and recovers
        assertEquals(listOf(2, 2), listOf(partner, slowServer).map { it.tokensGiven.get() })
    }

    @Test
    fun `signing out forgets the token and the copy`() = runBlocking<Unit> {
        partner.addCustomer(hotel)
        val session = phone()
        session.shiftIds()
        assertTrue(folder.walk().any { it.isFile })
        assertEquals(SignOut.Done, session.signOut())
        assertFailsWith<TraceSourceException.SignedOut> { session.shiftIds() }
        assertEquals(emptyList(), folder.walk().drop(1).map { it.name }.toList())
        phone().shiftIds()
        assertEquals(2, partner.tokensGiven.get())
    }

    @Test
    fun `nobody reaches another customer, workspace or mode`() = runBlocking<Unit> {
        val other = "join-hotel-${UUID.randomUUID()}"
        listOf(hotel, other).forEach { partner.addCustomer(it) }
        // Another partner, and this partner's live key, are told the customer does not exist.
        listOf("OTHER", "LIVE").forEach { key ->
            val stranger = server(key)
            assertEquals(404, stranger.issueToken(hotel, "join-emp-1").first)
            assertEquals(404, stranger.deleteCustomer(hotel))
            assertFailsWith<TraceSourceException.TokenUnavailable> { phone(server = stranger).shiftIds() }
        }
        val mine = phone().scheduling.requestLeave(day, day)
        // The same person id at the other customer is another person.
        listOf(Person(other, "join-emp-1"), Person(hotel, "join-emp-2")).forEach {
            val stranger = phone(it).scheduling
            assertEquals(emptyList(), stranger.requests().items)
            assertFailsWith<TraceSourceException.NotFound> { stranger.withdrawRequest(mine.id) }
        }
        assertEquals(listOf(mine), phone().scheduling.requests().items)
        // A partner that mixes people up, and a phone that tries a server's call.
        assertFailsWith<TraceSourceException.WrongPerson> { phone(signedInAs = Person(other, "join-emp-1")).shiftIds() }
        assertFailsWith<TraceSourceException.NotAllowed> { phone().api.call(ApiRequest(ApiMethod.GET, listOf("developer", "customers"))) }
    }

    @Test
    fun `a token stops working when its customer is deleted`() = runBlocking<Unit> {
        partner.addCustomer(hotel)
        val session = phone()
        session.shiftIds()
        assertEquals(204, partner.deleteCustomer(hotel))
        assertFailsWith<TraceSourceException.NotFound> { session.shiftIds() }
        val now = Clock.System.now()
        assertEquals(null, session.scheduling.savedShifts(now, now + 1.days))
    }

    @Test
    fun `too many calls are refused, and work again after the wait`() = runBlocking<Unit> {
        partner.addCustomer(hotel)
        val client = phone().scheduling
        // Early in a minute the wait is over 20 seconds, so the SDK says so instead of waiting itself.
        while (Clock.System.now().epochSeconds % 60 > 20) delay(500)
        var worked = 0
        val busy = assertFailsWith<TraceSourceException.Busy> { repeat(200) { client.requests(); worked++ } }
        assertEquals(60, worked)
        assertEquals(429, busy.status)
        assertEquals("RATE_LIMIT_EXCEEDED", busy.code)
        phone(Person(hotel, "join-emp-2")).scheduling.requests() // someone else is not held up

        val wait = busy.retryAfter!!
        assertTrue(wait in 1.seconds..60.seconds)
        delay(wait - 10.seconds)
        client.requests() // under 20 seconds left: the SDK waits by itself
    }

    @Test
    fun `one key is one leave request`() = runBlocking<Unit> {
        partner.addCustomer(hotel)
        val client = phone().scheduling
        val key = IdempotencyKey.random()
        val all = List(6) { async { client.requestLeave(day, day, key) } }.awaitAll() + client.requestLeave(day, day, key)
        assertEquals(1, all.toSet().size)
        assertEquals(1, client.requests().items.size)
        val reused = assertFailsWith<TraceSourceException.Conflict> { client.requestLeave(day, LocalDate(2027, 3, 16), key) }
        assertEquals("IDEMPOTENCY_KEY_REUSED", reused.code)
        // A key is one person's own: the same one from a colleague is a new request.
        assertTrue(phone(Person(hotel, "join-emp-2")).scheduling.requestLeave(day, day, key).id != all.first().id)
    }

    @Test
    fun `a clock-in the server is still busy with is not lost`() = runBlocking<Unit> {
        partner.addCustomer(hotel)
        // The phone gives up after a second; the server needs nine.
        assertEquals(ClockDelivery.Waiting, phone(givesUpAfter = 1.seconds).scheduling.clockIn("slow"))
        val client = phone().scheduling
        client.sendWaitingClocks()
        assertEquals(emptyList(), client.clockStatus.first().unsent)
        assertEquals(1, client.timeEntries().items.size)
    }
}
