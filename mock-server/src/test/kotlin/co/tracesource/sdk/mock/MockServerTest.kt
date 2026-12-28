package co.tracesource.sdk.mock

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MockServerTest {
    private val mock = MockServer()

    @AfterTest
    fun stop() = mock.close()

    private fun call(method: String, path: String, token: String?, body: String? = null, key: String? = null): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI(mock.apiAddress + path))
            .method(method, body?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody())
        token?.let { request.header("Authorization", "Bearer $it") }
        key?.let { request.header("Idempotency-Key", it) }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun token() = mock.issueToken("hotel-12", "emp-101").token

    @Test
    fun `every call in the file answers with its own shape`() {
        // The mock answers 500 if an example or its own data breaks the schema.
        mock.operationsWithServerKey().forEach { operation ->
            val path = operation.path.replace(Regex("\\{.+?\\}"), "x1")
            val answer = call(operation.method, "$path?customerId=hotel-12", MockServer.TEST_KEY, "{}", "12345678")
            assert(answer.statusCode() != 500) { "${operation.id}: ${answer.body()}" }
        }
    }

    @Test
    fun `refuses what the design refuses`() {
        assertEquals(401, call("GET", "/scheduling/me/availability", null).statusCode())
        assertEquals(401, call("GET", "/scheduling/me/availability", MockServer.TEST_KEY).statusCode())
        assertContains(call("POST", "/scheduling/me/swap-offers", token(), """{"shiftId":"a"}""").body(), "IDEMPOTENCY_KEY_REQUIRED")
        assertEquals(403, call("GET", "/developer/customers", token()).statusCode())
        val unknown = call("POST", "/scheduling/me/leave-requests", token(), """{"firstDay":"2027-01-01","lastDay":"2027-01-02","reason":"x"}""", "12345678")
        assertEquals(422, unknown.statusCode())
        assertContains(unknown.body(), "UNKNOWN_FIELD")
    }

    @Test
    fun `a server names the customer and a phone never does`() {
        assertContains(call("GET", "/tracesight/products", MockServer.TEST_KEY).body(), "REQUIRED")
        listOf("/scheduling/me/availability", "/tracesight/products/test-product/camera").forEach {
            assertEquals(200, call("GET", it, token()).statusCode())
            val refused = call("GET", "$it?customerId=hotel-12", token())
            assertEquals(422, refused.statusCode())
            assertContains(refused.body(), "NOT_ALLOWED")
        }
    }

    @Test
    fun `the partner's server decides who someone is`() {
        fun partner(path: String, body: String = "", session: String? = null): HttpResponse<String> {
            val request = HttpRequest.newBuilder(URI("${mock.address}/partner/$path")).POST(HttpRequest.BodyPublishers.ofString(body))
            session?.let { request.header("Session", it) }
            return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString())
        }
        fun data(answer: HttpResponse<String>) = Json.parseToJsonElement(answer.body()).jsonObject.getValue("data").jsonObject
        val session = data(partner("sign-in", """{"name":"noor"}""")).getValue("session").jsonPrimitive.content
        val token = data(partner("token", session = session))
        assertEquals(listOf("test", "hotel-12", "emp-102"), listOf("mode", "customerId", "userId").map { token.getValue(it).jsonPrimitive.content })
        assertEquals(401, partner("token").statusCode())
        assertEquals(400, partner("token?userId=emp-101", session = session).statusCode())
        assertEquals(400, partner("token", """{"customerId":"hotel-13"}""", session).statusCode())
    }

    @Test
    fun `a token's end has whole seconds, as the Api sends it`() {
        assertTrue(Regex("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\dZ").matches(mock.issueToken("hotel-12", "emp-101").expiresAt))
    }

    @Test
    fun `one key cannot do two things`() {
        val token = token()
        call("POST", "/scheduling/me/leave-requests", token, """{"firstDay":"2027-01-01","lastDay":"2027-01-02"}""", "12345678")
        val second = call("POST", "/scheduling/me/leave-requests", token, """{"firstDay":"2027-01-01","lastDay":"2027-01-03"}""", "12345678")
        assertContains(second.body(), "IDEMPOTENCY_KEY_REUSED")
    }
}
