package co.tracesource.sdk.mock

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** Makes the next calls to one operation go wrong. */
@Serializable
class Fault(
    val operationId: String,
    /** Answer this status instead of doing the call. */
    val status: Int? = null,
    /** With a 409 it means the first try still runs, as in the contract. */
    val retryAfter: Int? = null,
    /** Do the call, then drop the connection without an answer. */
    val loseAnswer: Boolean = false,
    /** Do the call, with a photo link that has already run out. */
    val oldLink: Boolean = false,
    var times: Int = 1,
)

/** The answer of `POST /developer/end-user-tokens`. */
@Serializable
class IssuedToken(
    val token: String,
    val expiresAt: String,
    val mode: String,
    val customerId: String,
    val userId: String,
    val scopes: List<String>,
)

/** The answer of the partner's own sign-in: what a phone sends for a token, and whose session to open. */
@Serializable
private class SignedIn(val session: String, val customerId: String, val userId: String)

/** [sent] is the address and the body, as the phone sent them. */
class Call(val operationId: String, val key: String?, val status: Int?, val sent: String)

/**
 * Answers the calls in the OpenAPI file on this computer only. Requests and its own answers are both
 * checked against the file, so the mock cannot drift from the design.
 */
class MockServer(
    port: Int = 0, specs: List<String> = listOf("scheduling", "tracesight").map(::bundledSpec), private val clock: Clock = Clock.systemUTC(),
) : AutoCloseable {
    private class Token(val who: Who, val expiresAt: Instant, val scopes: List<String>)
    private class Done(val request: String, val status: Int, val answer: JsonElement?)

    private val operations = specs.flatMap { Spec(it).operations }
    private val staff = Staff(clock)
    val sight = Sight({ "$address$PHOTOS" }, clock)
    private val partner = Partner()
    private val tokens = mutableMapOf<String, Token>()
    private val done = mutableMapOf<List<String>, Done>()
    private val threads = Executors.newFixedThreadPool(4)
    private val http = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0)

    /** Set and read these from tests, or post a [Fault] to `/mock/faults`. */
    val faults: MutableList<Fault> = CopyOnWriteArrayList()
    val calls: MutableList<Call> = CopyOnWriteArrayList()

    /** True: every connection ends without an answer. Also `/mock/offline` and `/mock/online`. */
    @Volatile
    var isOffline: Boolean = false

    val address: String get() = "http://127.0.0.1:${http.address.port}"
    val apiAddress: String get() = "$address/api/v1"

    init {
        http.executor = threads
        http.createContext("/") { exchange -> exchange.use { synchronized(this) { answer(it) } } }
        http.start()
    }

    /** What the partner's own server would do after its own sign-in. */
    fun issueToken(customerId: String, userId: String, scopes: List<String> = SCOPES): IssuedToken = synchronized(this) {
        val token = "mock-${UUID.randomUUID()}"
        val expiresAt = clock.instant().truncatedTo(ChronoUnit.SECONDS).plusSeconds(15 * 60) // whole seconds, as the Api
        tokens[token] = Token(Who(customerId, userId), expiresAt, scopes)
        IssuedToken(token, expiresAt.toString(), "test", customerId, userId, scopes)
    }

    fun operationsWithServerKey(): List<Operation> = operations.filter { it.takesServerKey }

    fun endAllTokens() = synchronized(this) { tokens.clear() }

    override fun close() {
        http.stop(0)
        threads.shutdownNow()
    }

    private fun answer(exchange: HttpExchange) {
        val path = exchange.requestURI.rawPath
        val query = query(exchange.requestURI.rawQuery)
        val bytes = exchange.requestBody.readBytes()
        val text = bytes.decodeToString()
        if (isOffline && !path.startsWith("/mock/")) return
        try {
            when (path) {
                "/partner/sign-in" -> {
                    val name = Json.parseToJsonElement(text).jsonObject.getValue("name").jsonPrimitive.content
                    val who = Who(Staff.HOTEL, Staff.PEOPLE[name] ?: name)
                    exchange.sendData(200, SignedIn(partner.signIn(who), who.customerId, who.userId))
                }
                "/partner/token" -> {
                    val who = partner.whoIs(exchange.requestHeaders.getFirst(Partner.SESSION), exchange.requestURI.rawQuery.orEmpty() + text)
                    exchange.sendData(201, issueToken(who.customerId, who.userId))
                }
                "/mock/faults" -> {
                    faults += Json.decodeFromString<Fault>(text)
                    exchange.send(204, null)
                }
                "/mock/offline", "/mock/online" -> {
                    isOffline = path.endsWith("offline")
                    exchange.send(204, null)
                }
                "/mock/item.jpg" -> exchange.sendPhoto(sight.drawing(query))
                else -> if (path.startsWith(PHOTOS)) answerPhoto(exchange, path.removePrefix(PHOTOS), bytes) else answerApi(exchange, path.removePrefix("/api/v1"), query, text)
            }
        } catch (refusal: Refusal) {
            exchange.refuse(refusal)
        } catch (broken: Exception) {
            exchange.refuse(Refusal(500, "MOCK_BROKEN", broken.toString()))
        }
    }

    /** Photo storage: no token, only the address. A token sent here would leak, so it is refused. */
    private fun answerPhoto(exchange: HttpExchange, id: String, bytes: ByteArray) {
        if (exchange.requestHeaders.containsKey("Authorization")) return exchange.send(400, null)
        if (exchange.requestMethod == "PUT") return exchange.send(sight.fake.put(id, exchange.requestHeaders.getFirst("Content-Type"), bytes), null)
        sight.fake.get(id)?.let { exchange.sendPhoto(it) } ?: exchange.send(403, null)
    }

    private fun answerApi(exchange: HttpExchange, path: String, query: Map<String, String>, text: String) {
        val (operation, inPath) = find(exchange.requestMethod, path) ?: throw Refusal(404, "NOT_FOUND", "No such call.")
        val key = exchange.requestHeaders.getFirst("Idempotency-Key")
        val fault = faults.firstOrNull { it.operationId == operation.id && it.times-- > 0 }
        fun log(status: Int?) = calls.add(Call(operation.id, key, status, "${exchange.requestURI} $text"))

        if (fault?.status != null) {
            fault.retryAfter?.let { exchange.responseHeaders.add("Retry-After", it.toString()) }
            log(fault.status)
            val stillRuns = fault.status == 409 && fault.retryAfter != null
            throw Refusal(fault.status, if (stillRuns) "IDEMPOTENCY_KEY_IN_USE" else "MOCK_FAULT", "The mock was asked to fail.")
        }
        if (fault?.oldLink == true) sight.fake.nextLinkIsTooOld = true
        val (status, answer) = try {
            val who = signIn(exchange, operation)
            val body = readBody(operation, text)
            checkParameters(operation, who, inPath, query, key)
            val isSight = who != null && operation.id in Sight.CALLS
            once(who, key, "$path $text", again = { if (isSight) sight.again(it.status, it.answer!!.jsonObject) else it.status to it.answer }) {
                when {
                    who == null -> operation.status to operation.example?.jsonObject?.get("data")
                    isSight -> sight.run(operation.id, who, inPath, body)
                    else -> operation.status to staff.run(operation.id, who, inPath, query, body)
                }
            }
        } catch (refusal: Refusal) {
            log(refusal.status)
            throw refusal
        }
        if (fault?.loseAnswer == true) {
            log(null)
            return // closing without an answer is what a lost connection looks like
        }
        log(status)
        val whole = answer?.let { JsonObject(mapOf("data" to it)) }
        operation.answer?.let { schema ->
            val wrong = operation.spec.shapes.check(whole ?: JsonObject(emptyMap()), schema)
            check(wrong.isEmpty()) { "The mock broke the design at ${wrong.map { "${it.path} ${it.code}" }}" }
        }
        if (status == 202) exchange.responseHeaders.add("Retry-After", "1")
        exchange.send(status, whole)
    }

    private fun find(method: String, path: String): Pair<Operation, Map<String, String>>? =
        operations.filter { it.method == method }.firstNotNullOfOrNull { op -> op.match(path)?.let { op to it } }

    /** `null` means a server key: those calls answer with the example from the file. */
    private fun signIn(exchange: HttpExchange, operation: Operation): Who? {
        val given = exchange.requestHeaders.getFirst("Authorization")?.removePrefix("Bearer ")
        if (given == TEST_KEY && operation.takesServerKey) return null
        val token = tokens[given]?.takeIf { it.expiresAt > clock.instant() }
            ?: throw Refusal(401, "UNAUTHORIZED", "The key or token is wrong, or has ended.")
        if (operation.tokenScopes.isEmpty()) throw Refusal(403, "FORBIDDEN", "This call needs your server key.")
        if (operation.tokenScopes.none { token.scopes.containsAll(it) }) {
            throw Refusal(403, "FORBIDDEN", "This token needs the scope ${operation.tokenScopes.first().joinToString()}.")
        }
        return token.who
    }

    private fun readBody(operation: Operation, text: String): JsonObject {
        val schema = operation.body ?: return JsonObject(emptyMap())
        val body = runCatching { Json.parseToJsonElement(text) }.getOrElse { throw Refusal(400, "BAD_JSON", "The JSON cannot be read.") }
        val wrong = operation.spec.shapes.check(body, schema)
        if (wrong.isNotEmpty()) throw Refusal(422, "VALIDATION_FAILED", "Some fields are wrong.", wrong)
        return body.jsonObject
    }

    private fun checkParameters(operation: Operation, who: Who?, inPath: Map<String, String>, query: Map<String, String>, key: String?) {
        fun refuseCustomer(code: String): Nothing =
            throw Refusal(422, "VALIDATION_FAILED", "One field is wrong.", listOf(Problem(CUSTOMER, code, "The token names the customer, or your server does.")))
        if (who != null && CUSTOMER in query) refuseCustomer("NOT_ALLOWED")
        operation.parameters.forEach { parameter ->
            val name = parameter.getValue("name").toString().trim('"')
            val value = when (parameter.getValue("in").toString().trim('"')) {
                "header" -> key
                "path" -> inPath[name]
                else -> query[name]
            }
            val needed = parameter["required"].toString() == "true"
            if (value == null) {
                if (name == CUSTOMER && who == null) refuseCustomer("REQUIRED")
                if (name == "Idempotency-Key" && needed) throw Refusal(400, "IDEMPOTENCY_KEY_REQUIRED", "$name is needed.")
                if (needed) throw Refusal(400, "MISSING_PARAMETER", "$name is needed.")
                return@forEach
            }
            val schema = parameter.getValue("schema")
            val json = when (operation.spec.resolve(schema)["type"].toString().trim('"')) {
                "integer", "boolean" -> Json.parseToJsonElement(value)
                else -> JsonPrimitive(value)
            }
            val wrong = operation.spec.shapes.check(json, schema, name)
            if (wrong.isNotEmpty()) throw Refusal(422, "VALIDATION_FAILED", "$name is wrong.", wrong)
        }
    }

    private fun once(
        who: Who?, key: String?, request: String, again: (Done) -> Pair<Int, JsonElement?>, run: () -> Pair<Int, JsonElement?>,
    ): Pair<Int, JsonElement?> {
        if (key == null) return run()
        val id = listOf(who.toString(), key)
        val before = done[id] ?: return run().also { (status, answer) -> done[id] = Done(request, status, answer) }
        if (before.request != request) throw Refusal(409, "IDEMPOTENCY_KEY_REUSED", "This key was used for something else.")
        return again(before)
    }

    private fun HttpExchange.refuse(refusal: Refusal) = send(refusal.status, buildJsonObject {
        put("error", buildJsonObject {
            put("code", refusal.code)
            put("message", refusal.message)
            put("requestId", "mock-${calls.size}")
            put("errors", JsonArray(refusal.fields.map {
                buildJsonObject {
                    put("path", it.path)
                    put("code", it.code)
                    put("message", it.message)
                }
            }))
        })
    })

    private inline fun <reified T> HttpExchange.sendData(status: Int, data: T) =
        send(status, JsonObject(mapOf("data" to Json.encodeToJsonElement(data))))

    private fun HttpExchange.send(status: Int, body: JsonElement?) {
        val bytes = body?.toString()?.encodeToByteArray()
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(status, bytes?.size?.toLong() ?: -1)
        bytes?.let { responseBody.write(it) }
    }

    private fun HttpExchange.sendPhoto(jpeg: ByteArray) {
        responseHeaders.add("Content-Type", "image/jpeg")
        sendResponseHeaders(200, jpeg.size.toLong())
        responseBody.write(jpeg)
    }

    private fun query(raw: String?): Map<String, String> = raw.orEmpty().split("&").filter { "=" in it }.associate {
        val (name, value) = it.split("=", limit = 2)
        URLDecoder.decode(name, Charsets.UTF_8) to URLDecoder.decode(value, Charsets.UTF_8)
    }

    companion object {
        /** Not a secret: it only opens this mock. */
        const val TEST_KEY = "ts_sk_test_mock"

        /** What a new token may do. */
        val SCOPES = listOf("scheduling:self", "tracesight:capture", "tracesight:review")

        private const val CUSTOMER = "customerId"
        private const val PHOTOS = "/photos/"

        private fun bundledSpec(product: String) = checkNotNull(MockServer::class.java.getResource("/$product.yaml")).readText()
    }
}
