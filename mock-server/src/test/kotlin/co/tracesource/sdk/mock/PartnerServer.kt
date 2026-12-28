package co.tracesource.sdk.mock

import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpResponse.BodyHandlers
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The smallest server a partner can have. It alone holds the server key, and it decides who someone
 * is from its own sign-in, never from what the phone says.
 */
class PartnerServer(private val api: String, private val serverKey: String) : AutoCloseable {
    private val signedIn = ConcurrentHashMap<String, Pair<String, String>>()
    private val client = HttpClient.newHttpClient()
    private val http = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    val tokensGiven = AtomicInteger()
    val tokenAddress = "http://127.0.0.1:${http.address.port}/token"

    init {
        http.createContext("/token") { exchange ->
            exchange.use {
                val person = signedIn[it.requestHeaders.getFirst("Session")]
                val (status, body) = if (person == null) 401 to "" else issueToken(person.first, person.second)
                if (status == 201) tokensGiven.incrementAndGet()
                val bytes = body.encodeToByteArray()
                it.sendResponseHeaders(status, bytes.size.toLong().takeIf { size -> size > 0 } ?: -1)
                it.responseBody.write(bytes)
            }
        }
        http.start()
    }

    /** The partner's own sign-in. Gives the app a session of the partner's, not a token of ours. */
    fun signIn(customerId: String, userId: String): String =
        UUID.randomUUID().toString().also { signedIn[it] = customerId to userId }

    fun addCustomer(customerId: String): Int = call("PUT", "customers/$customerId", buildJsonObject {
        put("name", "Harbour Hotel")
        put("timeZone", "Europe/Stockholm")
    }).first

    fun deleteCustomer(customerId: String): Int = call("DELETE", "customers/$customerId").first

    fun issueToken(customerId: String, userId: String): Pair<Int, String> = call("POST", "end-user-tokens", buildJsonObject {
        put("customerId", customerId)
        put("userId", userId)
        put("scopes", JsonArray(listOf(JsonPrimitive("scheduling:self"))))
    })

    private fun call(method: String, path: String, body: JsonObject? = null): Pair<Int, String> {
        val request = HttpRequest.newBuilder(URI("$api/developer/$path"))
            .header("Authorization", "Bearer $serverKey")
            .header("Content-Type", "application/json")
            .method(method, body?.let { BodyPublishers.ofString(it.toString()) } ?: BodyPublishers.noBody())
        val answer = client.send(request.build(), BodyHandlers.ofString())
        return answer.statusCode() to answer.body()
    }

    override fun close() = http.stop(0)
}
