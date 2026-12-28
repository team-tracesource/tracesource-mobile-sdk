package co.tracesource.sdk.internal

import co.tracesource.sdk.EndUserToken
import co.tracesource.sdk.FieldProblem
import co.tracesource.sdk.IdempotencyKey
import co.tracesource.sdk.InternalTraceSourceApi
import co.tracesource.sdk.TraceSourceException
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.appendPathSegments
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.content.TextContent
import io.ktor.http.fromHttpToGmtDate
import io.ktor.http.takeFrom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.io.IOException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@InternalTraceSourceApi
public enum class ApiMethod { GET, POST, PUT, DELETE }

/** One call. Every call here is safe to repeat: a POST must carry a key. */
@InternalTraceSourceApi
public class ApiRequest(
    public val method: ApiMethod,
    public val path: List<String>,
    public val query: Map<String, String?> = emptyMap(),
    public val body: JsonObject? = null,
    public val key: IdempotencyKey? = null,
    /** False when the caller has its own queue and wants a quick "no connection". */
    public val retryConnection: Boolean = true,
) {
    init {
        require(method != ApiMethod.POST || key != null) { "A POST needs an idempotency key." }
        // No id like this exists, and in an address it would point somewhere else.
        if (path.any { it.isEmpty() || it == "." || it == ".." }) throw TraceSourceException.NotFound(null, null, null)
    }
}

/** [retryAfter] is set when the work is not finished and the server said when to look again. */
@InternalTraceSourceApi
public class Reply<T> internal constructor(public val data: T, public val retryAfter: Duration?)

@InternalTraceSourceApi
public class FileAnswer internal constructor(public val status: Int, public val bytes: ByteArray)

/** The only place that talks to the API: tokens, retries and errors live here once. */
@InternalTraceSourceApi
public class ApiClient internal constructor(
    private val baseUrl: String,
    private val http: HttpClient,
    private val tokens: TokenSource,
    private val clock: Clock,
    private val random: Random = Random.Default,
) {
    private val closed = MutableStateFlow(false)

    internal fun close() {
        closed.value = true
        tokens.forget()
    }

    /** Sends [request] and reads `data` from the answer. */
    public suspend fun <T> call(request: ApiRequest, answer: KSerializer<T>): T = reply(request, answer).data

    public suspend fun <T> reply(request: ApiRequest, answer: KSerializer<T>): Reply<T> {
        val reply = send(request)
        val text = readText(reply)
        ensureOpen()
        // The cause is dropped on purpose: it quotes the answer, which holds personal data.
        return try {
            Reply(json.decodeFromString(Answer.serializer(answer), text).data, reply.retryAfter())
        } catch (_: RuntimeException) {
            throw TraceSourceException.UnexpectedAnswer(reply.status.value, null)
        }
    }

    /** For calls that answer with nothing. */
    public suspend fun call(request: ApiRequest) {
        send(request)
    }

    /**
     * Sends [bytes] to a signed address from the API, or reads one when there are none. The address is
     * the permission, so the token never goes with it.
     */
    public suspend fun file(url: String, headers: Map<String, String> = emptyMap(), bytes: ByteArray? = null): FileAnswer {
        ensureOpen()
        val answer = connecting {
            val reply = http.request(url) {
                method = if (bytes == null) HttpMethod.Get else HttpMethod.Put
                timeout { requestTimeoutMillis = FILE_WAIT.inWholeMilliseconds }
                headers.forEach { (name, value) -> if (name != HttpHeaders.ContentType) header(name, value) }
                if (bytes != null) setBody(ByteArrayContent(bytes, headers[HttpHeaders.ContentType]?.let(ContentType::parse)))
            }
            FileAnswer(reply.status.value, reply.bodyAsBytes())
        }
        ensureOpen()
        return answer
    }

    private suspend fun send(request: ApiRequest): HttpResponse {
        var refused: EndUserToken? = null
        var attempt = 1
        while (true) {
            ensureOpen()
            val token = tokens.token(refused)
            val reply = try {
                sendOnce(request, token)
            } catch (failure: TraceSourceException.ConnectionFailed) {
                if (!request.retryConnection || attempt >= MAX_ATTEMPTS) throw failure
                null
            }
            ensureOpen()
            val status = reply?.status?.value
            when {
                reply == null -> delay(backoff(attempt++))
                status!! in 200..299 -> return reply
                status == 401 && refused == null -> refused = token
                else -> {
                    val problem = problem(reply)
                    val wait = (problem as? TraceSourceException.Busy)?.retryAfter
                    val canRetry = problem is TraceSourceException.Busy && status in RETRIED && attempt < MAX_ATTEMPTS
                    if (!canRetry || (wait != null && wait > LONGEST_WAIT)) throw problem
                    delay(wait ?: backoff(attempt))
                    attempt++
                }
            }
        }
    }

    private suspend fun sendOnce(request: ApiRequest, token: EndUserToken): HttpResponse = connecting {
        http.request {
            method = HttpMethod(request.method.name)
            url {
                takeFrom(baseUrl)
                appendPathSegments(request.path, encodeSlash = true)
                request.query.forEach { (name, value) -> if (value != null) parameters.append(name, value) }
            }
            bearerAuth(token.token)
            header(HttpHeaders.Accept, ContentType.Application.Json.toString())
            header(HttpHeaders.UserAgent, USER_AGENT)
            request.key?.let { header("Idempotency-Key", it.value) }
            request.body?.let { setBody(TextContent(it.toString(), ContentType.Application.Json)) }
        }
    }

    private suspend fun readText(reply: HttpResponse): String = connecting { reply.bodyAsText() }

    /** Turns every way an engine says "no connection" into one error. */
    private suspend inline fun <T> connecting(block: () -> T): T = try {
        block()
    } catch (_: IOException) {
        throw TraceSourceException.ConnectionFailed()
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive() // the caller really was cancelled
        throw TraceSourceException.ConnectionFailed()
    } catch (_: RuntimeException) { // an engine's own kinds, such as "no address found"
        throw TraceSourceException.ConnectionFailed()
    }

    private suspend fun problem(reply: HttpResponse): TraceSourceException {
        val status = reply.status.value
        val error = runCatching { json.decodeFromString<ErrorAnswer>(readText(reply)).error }
            .onFailure { currentCoroutineContext().ensureActive() }
            .getOrNull()
        val code = error?.code
        val id = error?.requestId
        val text = error?.message
        return when {
            status == 401 -> TraceSourceException.NotSignedIn(code, id, text)
            status == 429 || status in 500..599 || (status == 409 && code == STILL_RUNNING) ->
                TraceSourceException.Busy(status, code, id, text, reply.retryAfter())
            // The API always gives a code. This came from something in between, such as a hotel's Wi-Fi page.
            code == null -> TraceSourceException.UnexpectedAnswer(status, id)
            status == 400 || status == 413 || status == 422 -> TraceSourceException.Invalid(
                status, code, id, text,
                error.errors.map { FieldProblem(it.path, it.code, it.message) },
            )
            status == 403 -> TraceSourceException.NotAllowed(code, id, text)
            status == 404 -> TraceSourceException.NotFound(code, id, text)
            status == 409 -> TraceSourceException.Conflict(code, id, text)
            else -> TraceSourceException.UnexpectedAnswer(status, id)
        }
    }

    private fun HttpResponse.retryAfter(): Duration? {
        val value = headers[HttpHeaders.RetryAfter]?.trim() ?: return null
        value.toLongOrNull()?.let { return it.coerceAtLeast(0).seconds }
        // A proxy in between may send a date instead of seconds.
        return runCatching { value.fromHttpToGmtDate().timestamp - clock.now().toEpochMilliseconds() }
            .getOrNull()?.coerceAtLeast(0)?.milliseconds
    }

    /** 0.5 s, 1 s, 2 s, with up to half as much again so phones do not all return at once. */
    private fun backoff(attempt: Int): Duration =
        FIRST_WAIT * (1 shl (attempt - 1)) * (1 + random.nextDouble() / 2)

    private fun ensureOpen() {
        if (closed.value) throw TraceSourceException.SignedOut()
    }

    public companion object {
        /** Unknown fields are ignored and unknown values become the default: both may be added. */
        public val json: Json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            explicitNulls = false
        }

        private const val MAX_ATTEMPTS = 3
        private val FIRST_WAIT = 500.milliseconds
        private val LONGEST_WAIT = 20.seconds
        private val FILE_WAIT = 2.minutes // 10 MB on a slow connection
        /** Of the busy ones. A 409 is busy only while [STILL_RUNNING]. */
        private val RETRIED = setOf(409, 429, 502, 503, 504)
        /** The first try with this key is not finished. Its answer comes later. */
        private const val STILL_RUNNING = "IDEMPOTENCY_KEY_IN_USE"
        private val USER_AGENT = "TraceSourceSDK/$SDK_VERSION ($PLATFORM_NAME)"
    }
}

@Serializable
private class Answer<T>(val data: T)

@Serializable
private class ErrorAnswer(val error: ErrorBody)

@Serializable
private class ErrorBody(
    val code: String? = null,
    val message: String? = null,
    val requestId: String? = null,
    val errors: List<ErrorField> = emptyList(),
)

@Serializable
private class ErrorField(val path: String = "", val code: String = "", val message: String = "")
