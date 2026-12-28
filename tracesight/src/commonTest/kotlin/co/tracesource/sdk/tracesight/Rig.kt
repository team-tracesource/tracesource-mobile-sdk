package co.tracesource.sdk.tracesight

import co.tracesource.sdk.DataMode
import co.tracesource.sdk.EndUserToken
import co.tracesource.sdk.IdempotencyKey
import co.tracesource.sdk.Person
import co.tracesource.sdk.Session
import co.tracesource.sdk.StorageFolder
import co.tracesource.sdk.TraceSource
import co.tracesource.sdk.TraceSourceConfig
import co.tracesource.sdk.tracesight.picture.RawPhoto
import co.tracesource.sdk.tracesight.testing.DrawnItem
import co.tracesource.sdk.tracesight.testing.FakeAnswer
import co.tracesource.sdk.tracesight.testing.FakeRefusal
import co.tracesource.sdk.tracesight.testing.FakeTraceSight
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

const val PRODUCT = "box-a"

class SetClock(var time: Instant = Instant.parse("2027-02-03T09:00:00Z")) : Clock {
    override fun now(): Instant = time
}

/** One phone: the real session, files and HTTP client, with the fake server where the network would be. */
class Rig(private val work: CoroutineDispatcher) {
    val clock = SetClock()
    val server = FakeTraceSight({ PHOTOS }, clock).apply { addProduct("customer-1", PRODUCT) }
    var isOnline = true
    var isBusy = false

    /** The next check is made, but its answer is lost on the way. */
    var losesNextCheckAnswer = false

    /** The next checks are made, but the phone is told these instead. */
    val nextCheckRefusals = mutableListOf<HttpStatusCode>()

    /** The next checks never reach the server: something in between answers with this status and no words of ours. */
    val nextStrangers = mutableListOf<HttpStatusCode>()

    /** Seconds, on the answer that a check still runs. */
    var retryAfter: Int? = null
    val filesWithToken = mutableListOf<String>()

    private val folder = Path(SystemTemporaryDirectory, "tracesight-${IdempotencyKey.random()}")
    val files: List<String> get() = names(folder)
    val photosOnDisk get() = files.count { ".jpg" in it }

    private val lock = Mutex()
    private val answered = mutableMapOf<String, FakeAnswer>()
    private val sdk = newSdk()

    /** The same person as before, after the app was closed and opened. */
    fun restarted(): TraceSightClient = phone(sdk = newSdk())

    fun phone(customerId: String = "customer-1", userId: String = "person-1", sdk: TraceSource = this.sdk) =
        TraceSightClient(session(customerId, userId, sdk), work)

    fun session(customerId: String = "customer-1", userId: String = "person-1", sdk: TraceSource = this.sdk): Session =
        sdk.session(Person(customerId, userId))

    private fun newSdk() = TraceSource(
        TraceSourceConfig(API, DataMode.Test),
        { EndUserToken("${it.customerId}|${it.userId}", clock.now() + 15.minutes, DataMode.Test, it.customerId, it.userId) },
        StorageFolder(folder.toString()), clock,
        HttpClient(MockEngine { answer(it) }) { expectSuccess = false; install(HttpTimeout) },
    )

    private suspend fun MockRequestHandleScope.answer(request: HttpRequestData): HttpResponseData = lock.withLock {
        if (!isOnline) throw IOException("offline")
        val url = request.url.toString()
        val token = request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")
        val bytes = request.body.toByteArray()
        if (url.startsWith(PHOTOS)) {
            if (token != null) filesWithToken += url
            val id = url.removePrefix(PHOTOS)
            return if (request.method == HttpMethod.Put) {
                respond("", HttpStatusCode.fromValue(server.put(id, request.body.contentType?.toString(), bytes)))
            } else {
                server.get(id)?.let { respond(it) } ?: respond("", HttpStatusCode.Forbidden)
            }
        }
        if (isBusy) return respond("", HttpStatusCode.ServiceUnavailable)
        if (url.endsWith("/checks")) nextStrangers.removeFirstOrNull()?.let { return respond("<html>", it) }
        val (customerId, userId) = token!!.split("|")
        val parts = url.removePrefix("$API/tracesight/").substringBefore('?').split("/")
        val path = buildMap { parts.getOrNull(1)?.let { put("productId", it) }; parts.getOrNull(3)?.let { put("checkId", it) } }
        val operation = when {
            parts == listOf("uploads") -> "createTraceSightUpload"
            parts.last() == "camera" -> "getTraceSightCamera"
            parts.last() == "decision" -> "decideTraceSightCheck"
            parts.last() != "checks" -> "getTraceSightCheck"
            request.method == HttpMethod.Post -> "createTraceSightCheck"
            else -> "listTraceSightChecks"
        }
        val body = bytes.decodeToString().ifEmpty { "{}" }.let { Json.parseToJsonElement(it).jsonObject }
        val key = request.headers["Idempotency-Key"]
        val answer = try {
            answered[key]?.let(server::again)
                ?: server.run(operation, customerId, userId, path, body).also { if (key != null) answered[key] = it }
        } catch (no: FakeRefusal) {
            val field = no.field?.let { (name, code) -> """,{"path":"$name","code":"$code","message":""}""".drop(1) }.orEmpty()
            return respond("""{"error":{"code":"${no.code}","requestId":"req_fake","errors":[$field]}}""", HttpStatusCode.fromValue(no.status))
        }
        if (losesNextCheckAnswer && operation == "createTraceSightCheck") {
            losesNextCheckAnswer = false
            isOnline = false
            throw IOException("lost")
        }
        if (operation == "createTraceSightCheck") nextCheckRefusals.removeFirstOrNull()?.let { status ->
            val wait = if (status == HttpStatusCode.Conflict) headersOf(HttpHeaders.RetryAfter, "1") else headersOf()
            return respond("""{"error":{"code":"IDEMPOTENCY_KEY_IN_USE"}}""", status, wait)
        }
        val wait = retryAfter?.takeIf { answer.status == 202 }?.let { headersOf(HttpHeaders.RetryAfter, "$it") } ?: headersOf()
        respond(JsonObject(mapOf("data" to answer.data)).toString(), HttpStatusCode.fromValue(answer.status), wait)
    }

    private fun names(folder: Path): List<String> = if (!SystemFileSystem.exists(folder)) emptyList() else {
        SystemFileSystem.list(folder).flatMap { if (SystemFileSystem.metadataOrNull(it)?.isDirectory == true) names(it) else listOf(it.name) }
    }

    private companion object {
        const val API = "https://api.example.com/api/v1"
        const val PHOTOS = "https://photos.example.com/"
    }
}

val GOOD_JPEG: ByteArray by lazy { DrawnItem().jpeg() }

fun CheckDelivery.check(): Check = (this as? CheckDelivery.Done)?.check ?: fail("Not done: $this")
suspend fun TraceSightClient.status(): PhotoStatus = photoStatus.first()

suspend fun TraceSightClient.goodPhoto(camera: SightCamera): ReadyPhoto = when (val prepared = prepare(RawPhoto(GOOD_JPEG, turn = 0), camera)) {
    is Prepared.Ready -> prepared.photo
    is Prepared.Retake -> fail("Refused: ${prepared.reason}")
}

inline fun <reified T> CheckDelivery.assertWaitsFor() {
    assertTrue(this is CheckDelivery.Waiting && reason is T, "$this")
}
