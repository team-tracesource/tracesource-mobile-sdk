package co.tracesource.sdk.mock

import co.tracesource.sdk.DataMode
import co.tracesource.sdk.EndUserToken
import co.tracesource.sdk.Person
import co.tracesource.sdk.StorageFolder
import co.tracesource.sdk.TraceSource
import co.tracesource.sdk.TraceSourceConfig
import co.tracesource.sdk.TraceSourceException
import co.tracesource.sdk.scheduling.myshifts.MyShiftsOptions
import co.tracesource.sdk.scheduling.myshifts.MyShiftsPresenter
import co.tracesource.sdk.scheduling.scheduling
import co.tracesource.sdk.tracesight.Decision
import co.tracesource.sdk.tracesight.Prepared
import co.tracesource.sdk.tracesight.picture.RawPhoto
import co.tracesource.sdk.tracesight.testing.DrawnItem
import co.tracesource.sdk.tracesight.tracesight
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpResponse.BodyHandlers
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The mock, behind something that breaks its answers in a repeatable way. */
class OddAnswersTest {
    private val mock = MockServer()
    private val between = Between(mock.address)
    private val folder = Files.createTempDirectory("sdk").toFile()
    private val sdk = TraceSource(TraceSourceConfig("${between.address}/api/v1", DataMode.Test), StorageFolder(folder.path)) { person ->
        val token = mock.issueToken(person.customerId, person.userId)
        EndUserToken(token.token, Instant.parse(token.expiresAt), DataMode.Test, token.customerId, token.userId)
    }

    @AfterTest
    fun stop() {
        between.close()
        mock.close()
        folder.deleteRecursively()
    }

    /** Anything but our own errors would end a partner's app. */
    private suspend fun attempt(call: suspend () -> Unit) {
        try { call() } catch (_: TraceSourceException) {}
    }

    @Test
    fun `no broken answer ends the app`() = runBlocking<Unit> {
        val session = sdk.session(Person(Staff.HOTEL, "emp-101"))
        val scheduling = session.scheduling
        val sight = session.tracesight
        val now = Clock.System.now()
        val camera = sight.camera(Sight.PRODUCT)
        val photo = (sight.prepare(RawPhoto(DrawnItem().jpeg()), camera) as Prepared.Ready).photo
        val escaped = mutableListOf<Throwable>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> escaped += e })
        val screen = MyShiftsPresenter(scheduling, scope, MyShiftsOptions(1.hours, true))
        repeat(ROUNDS) { seed ->
            between.odd = Random(seed)
            attempt { scheduling.shifts(now, now + 28.days).shifts.forEach { it.endsOnLaterDay; it.duration; it.day } }
            attempt { scheduling.availability() }
            attempt { scheduling.requests() }
            attempt { scheduling.swapOffers() }
            attempt { scheduling.timeEntries() }
            attempt { scheduling.refreshClockStatus() }
            attempt { sight.outline(sight.camera(Sight.PRODUCT)) }
            attempt { sight.waitingForPerson(Sight.PRODUCT).items.forEach { sight.photoOf(sight.read(Sight.PRODUCT, it.id)) } }
            if (seed % 10 == 0) attempt { sight.check(Sight.PRODUCT, photo, listOf("test-review", "test-fail", "test-retake").random(Random(seed))) }
            screen.refresh()
            between.odd = null
            attempt { scheduling.savedShifts(now, now + 28.days) }
        }
        delay(500)
        scope.cancel()
        assertEquals(emptyList(), escaped)
    }

    @Test
    fun `no broken answer loses a clock time or sends it twice`() = runBlocking<Unit> {
        repeat(ROUNDS / 3) { seed ->
            val staff = sdk.session(Person(Staff.HOTEL, "emp-odd-$seed")).scheduling
            val start = Instant.fromEpochSeconds(Clock.System.now().epochSeconds) - 5.hours
            val taps = List(4) { start + (it * 40).minutes }
            between.odd = Random(seed)
            taps.forEachIndexed { at, time -> attempt { if (at % 2 == 0) staff.clockIn(at = time) else staff.clockOut(at = time) } }
            between.odd = null
            staff.sendWaitingClocks()
            assertTrue(staff.clockStatus.first().unsent.isEmpty(), "seed $seed")
            val kept = staff.timeEntries().items.flatMap { listOf(it.clockedInAt, it.clockedOutAt!!) }.sorted()
            assertEquals(taps, kept, "seed $seed")
        }
    }

    private companion object { val ROUNDS = System.getenv("ODD_ROUNDS")?.toInt() ?: 60 }
}

/** Passes calls on and, while [odd] is set, breaks many of the answers. */
private class Between(private val to: String) : AutoCloseable {
    private val client = HttpClient.newHttpClient()
    private val threads = Executors.newFixedThreadPool(4)
    private val http = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    val address = "http://127.0.0.1:${http.address.port}"

    @Volatile
    var odd: Random? = null

    init {
        http.executor = threads
        http.createContext("/") { exchange -> exchange.use(::pass) }
        http.start()
    }

    private fun pass(exchange: HttpExchange) {
        val request = HttpRequest.newBuilder(URI("$to${exchange.requestURI}"))
        listOf("Authorization", "Idempotency-Key", "Content-Type").forEach { name -> exchange.requestHeaders.getFirst(name)?.let { request.header(name, it) } }
        val answer = client.send(
            request.method(exchange.requestMethod, BodyPublishers.ofByteArray(exchange.requestBody.readBytes())).build(), BodyHandlers.ofByteArray(),
        )
        val odd = odd
        val body = answer.body()
        when (odd?.let { synchronized(it) { it.nextInt(8) } }) {
            null, 0 -> exchange.answer(answer.statusCode(), body)
            1 -> {}
            2 -> exchange.answer(listOf(200, 204, 302, 400, 403, 404, 409, 413, 418, 422).random(odd), "<html>Sign in to the Wi-Fi</html>".encodeToByteArray())
            3 -> exchange.answer(answer.statusCode(), body.copyOf(body.size / 2))
            else -> {
                val json = runCatching { Json.parseToJsonElement(body.decodeToString()) }.getOrNull()
                exchange.answer(answer.statusCode(), json?.let { broken(it, odd).toString().encodeToByteArray() } ?: body)
            }
        }
    }

    private fun HttpExchange.answer(status: Int, body: ByteArray) {
        val isEmpty = status == 204 || body.isEmpty()
        sendResponseHeaders(status, if (isEmpty) -1 else body.size.toLong())
        if (!isEmpty) responseBody.write(body)
    }

    /** Each value has a small chance to be gone, or to be something else. */
    private fun broken(value: JsonElement, odd: Random): JsonElement = when {
        odd.nextInt(12) == 0 -> ODD.random(odd)
        value is JsonObject -> JsonObject(value.filter { odd.nextInt(25) > 0 }.mapValues { broken(it.value, odd) })
        value is JsonArray -> JsonArray(value.map { broken(it, odd) })
        else -> value
    }

    override fun close() {
        http.stop(0)
        threads.shutdownNow()
    }

    private companion object {
        val ODD = listOf(
            JsonNull, JsonPrimitive(""), JsonPrimitive(-1), JsonPrimitive(0), JsonPrimitive(1e300), JsonPrimitive(Long.MAX_VALUE), JsonPrimitive("Mars/Base"),
            JsonPrimitive("+999999999-12-31T23:59:59Z"), JsonPrimitive("2027-02-31"), JsonPrimitive(true), JsonArray(emptyList()), JsonObject(emptyMap()), JsonPrimitive("a\u0000\uD800"),
        )
    }
}
