package co.tracesource.sdk.help

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class HttpHelpTransportTest {
    private val config = HelpConfig(siteKey = "ts_pk_wire_secret", baseUrl = "https://app.tracesource.co", locale = "en-US")

    @Test
    fun answerMatchesExactEmbedSupportWireContract() = runTest {
        var capturedUrl = ""
        var capturedBody = ""
        val engine = MockEngine { req ->
            capturedUrl = req.url.toString()
            capturedBody = req.body.toByteArray().decodeToString()
            respond(
                content = """
                    {
                      "answer": "Tap Clock in to start your shift.",
                      "conversationId": "conv_99",
                      "suggestedWalkthroughId": "wt-clock",
                      "suggestedWalkthroughTitle": "Clock in guide",
                      "suggestedTargetIds": ["btn_clock_in"],
                      "steps": [
                        { "targetId": "btn_clock_in", "title": "Clock in", "body": "Tap here to start." }
                      ]
                    }
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val transport = HttpHelpTransport(config, HttpClient(engine))

        val response = transport.answer(
            HelpAnswerRequest(
                key = config.siteKey,
                question = "Where do I clock in?",
                route = "/shifts",
                conversationId = "conv_98",
                locale = "en-US",
                screenContext = HelpScreenContext(
                    screenTitle = "My shifts",
                    route = "/shifts",
                    platform = HelpPlatform.ANDROID_COMPOSE,
                    targets = listOf(HelpScreenTarget("btn_clock_in", "Clock in", "button", "Today")),
                    availableWalkthroughs = listOf(HelpWalkthroughSummary("wt-clock", "Clock in guide", 1)),
                ),
            ),
        )

        assertEquals("https://app.tracesource.co/api/v1/embed/support/answer", capturedUrl)
        val payload = Json.parseToJsonElement(capturedBody).jsonObject
        assertEquals("ts_pk_wire_secret", payload["key"]?.jsonPrimitive?.content)
        assertEquals("Where do I clock in?", payload["question"]?.jsonPrimitive?.content)
        assertEquals("/shifts", payload["route"]?.jsonPrimitive?.content)
        assertEquals("conv_98", payload["conversationId"]?.jsonPrimitive?.content)
        assertEquals("en-US", payload["locale"]?.jsonPrimitive?.content)

        val ctx = payload["screenContext"]!!.jsonObject
        assertEquals("My shifts", ctx["screenTitle"]?.jsonPrimitive?.content)
        assertEquals("android-compose", ctx["platform"]?.jsonPrimitive?.content)
        assertEquals("btn_clock_in", ctx["targets"]!!.jsonArray[0].jsonObject["id"]?.jsonPrimitive?.content)
        assertEquals(1, ctx["availableWalkthroughs"]!!.jsonArray[0].jsonObject["stepCount"]?.jsonPrimitive?.content?.toInt())

        assertEquals("Tap Clock in to start your shift.", response.answer)
        assertEquals("conv_99", response.conversationId)
        assertEquals("wt-clock", response.suggestedWalkthroughId)
        assertEquals("Clock in guide", response.suggestedWalkthroughTitle)
        assertEquals(listOf("btn_clock_in"), response.suggestedTargetIds)
        assertEquals("btn_clock_in", response.steps.single().targetId)
    }

    @Test
    fun reportAndFeedbackSendExactPayloads() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val engine = MockEngine { req ->
            calls += req.url.toString() to req.body.toByteArray().decodeToString()
            respond("""{"ok":true}""", HttpStatusCode.OK)
        }
        val transport = HttpHelpTransport(config, HttpClient(engine))

        transport.report(HelpReportRequest(config.siteKey, "Bug", "Details here", "/shifts"))
        transport.feedback(HelpFeedbackRequest(config.siteKey, HelpFeedbackEvent.WALKTHROUGH_COMPLETED, "wt-1", "/shifts"))

        assertEquals("https://app.tracesource.co/api/v1/embed/support/report", calls[0].first)
        val reportJson = Json.parseToJsonElement(calls[0].second).jsonObject
        assertEquals("ts_pk_wire_secret", reportJson["key"]?.jsonPrimitive?.content)
        assertEquals("Bug", reportJson["summary"]?.jsonPrimitive?.content)
        assertEquals("Details here", reportJson["details"]?.jsonPrimitive?.content)
        assertEquals("/shifts", reportJson["route"]?.jsonPrimitive?.content)

        assertEquals("https://app.tracesource.co/api/v1/embed/support/feedback", calls[1].first)
        val fbJson = Json.parseToJsonElement(calls[1].second).jsonObject
        assertEquals("walkthrough_completed", fbJson["event"]?.jsonPrimitive?.content)
        assertEquals("wt-1", fbJson["walkthroughId"]?.jsonPrimitive?.content)
    }

    @Test
    fun malformedResponseNeverLeaksSecretOrBodyInException() = runTest {
        val engine = MockEngine {
            respond(
                content = """not-json-SENSITIVE_BODY_DATA_999""",
                status = HttpStatusCode.OK,
            )
        }
        val transport = HttpHelpTransport(config, HttpClient(engine))

        val error = assertFailsWith<HelpException.UnexpectedAnswer> {
            transport.answer(
                HelpAnswerRequest(
                    key = config.siteKey,
                    question = "Hello",
                    route = "/",
                    screenContext = HelpScreenContext("", "/", HelpPlatform.ANDROID_XML, emptyList(), emptyList()),
                ),
            )
        }
        assertNull(error.cause)
        assertFalse(error.message.orEmpty().contains("SENSITIVE_BODY_DATA_999"))
        assertFalse(error.message.orEmpty().contains("ts_pk_wire_secret"))
    }
}
