package co.tracesource.sdk.scheduling

import co.tracesource.sdk.DataMode
import co.tracesource.sdk.EndUserToken
import co.tracesource.sdk.IdempotencyKey
import co.tracesource.sdk.Person
import co.tracesource.sdk.Session
import co.tracesource.sdk.StorageFolder
import co.tracesource.sdk.TraceSource
import co.tracesource.sdk.TraceSourceConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.io.IOException
import kotlinx.io.files.Path
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

fun moment(text: String) = Instant.parse(text)

class TestClock(var time: Instant) : Clock {
    override fun now() = time
}

class Sent(val method: String, val path: String, val query: Map<String, String>, val key: String?, val body: String)

/** Answers by path. An answer that is not set is a lost connection. */
class FakeApi(now: String = "2027-03-01T06:00:00Z") {
    val clock = TestClock(moment(now))
    val sent = mutableListOf<Sent>()
    var retryAfter: String? = null
    var answer: (Sent) -> Pair<Int, String>? = { null }
    val path = Path(SystemTemporaryDirectory, "sdk-${IdempotencyKey.random()}")
    private val folder = StorageFolder(path.toString())

    /** A new one each time, as after the app was closed and opened. */
    fun open(): SchedulingClient = session().scheduling

    fun session(): Session = TraceSource(
        TraceSourceConfig("https://api.example.com", DataMode.Test),
        { EndUserToken("t", clock.now() + 1.hours, DataMode.Test, it.customerId, it.userId) },
        folder, clock,
        HttpClient(MockEngine { request ->
            val call = Sent(
                request.method.value,
                request.url.encodedPath.removePrefix("/scheduling/me/"),
                request.url.parameters.entries().associate { it.key to it.value.first() },
                request.headers["Idempotency-Key"],
                request.body.toByteArray().decodeToString(),
            )
            sent += call
            val (status, body) = answer(call) ?: throw IOException("offline")
            respond(body, HttpStatusCode.fromValue(status), retryAfter?.let { headersOf(HttpHeaders.RetryAfter, it) } ?: headersOf())
        }) { expectSuccess = false },
    ).session(Person("hotel-12", "emp-101"))
}

fun page(vararg rows: String, next: String? = null) =
    200 to """{"data":{"items":[${rows.joinToString()}],"nextCursor":${next?.let { "\"$it\"" }}}}"""

fun shiftJson(id: String, start: String, end: String, zone: String = "Europe/Stockholm") =
    """{"shiftId":"$id","roleId":"desk","siteId":"city","timeZone":"$zone","startsAt":"$start","endsAt":"$end","updatedAt":"2027-02-01T00:00:00Z"}"""

fun entryJson(inAt: String, outAt: String? = null, shift: String? = null, status: String = if (outAt == null) "open" else "closed") =
    """{"entryId":"tim_1","staffId":"emp-101","shiftId":${shift?.let { "\"$it\"" }},"clockedInAt":"$inAt","clockedOutAt":${outAt?.let { "\"$it\"" }},"status":"$status","sentLate":false}"""

fun refusal(status: Int, code: String) = status to """{"error":{"code":"$code","message":"no"}}"""

/** A 422 for the time of a tap. */
fun wrongTime(code: String) = 422 to """{"error":{"code":"VALIDATION_FAILED","message":"no","errors":[{"path":"at","code":"$code","message":"no"}]}}"""
