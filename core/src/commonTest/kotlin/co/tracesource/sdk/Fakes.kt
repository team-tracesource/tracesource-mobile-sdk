package co.tracesource.sdk

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.io.files.Path
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

val ANNA = Person("hotel-12", "emp-101")
val NOOR = Person("hotel-12", "emp-102")

class TestClock(var time: Instant = Instant.parse("2027-03-01T06:00:00Z")) : Clock {
    override fun now() = time
}

fun newFolder() = StorageFolder(Path(SystemTemporaryDirectory, "sdk-${IdempotencyKey.random()}").toString())

fun tokenFor(person: Person, name: String, clock: Clock, mode: DataMode = DataMode.Test) =
    EndUserToken(name, clock.now() + 15.minutes, mode, person.customerId, person.userId)

fun MockRequestHandleScope.json(body: String, status: Int = 200, retryAfter: String? = null): HttpResponseData = respond(
    body,
    HttpStatusCode.fromValue(status),
    retryAfter?.let { headersOf(HttpHeaders.RetryAfter, it) } ?: headersOf(),
)

fun MockRequestHandleScope.error(status: Int, code: String, retryAfter: String? = null) = json(
    """{"error":{"code":"$code","message":"Anna Svensson","requestId":"r1","errors":[{"path":"at","code":"X","message":"m"}]}}""",
    status, retryAfter,
)

fun sdk(
    clock: Clock = TestClock(),
    folder: StorageFolder = newFolder(),
    tokens: TokenProvider = TokenProvider { tokenFor(it, "secret-token", clock) },
    answer: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
) = TraceSource(
    TraceSourceConfig("https://api.example.com/api/v1/", DataMode.Test),
    tokens, folder, clock,
    HttpClient(MockEngine(answer)) { expectSuccess = false },
)
