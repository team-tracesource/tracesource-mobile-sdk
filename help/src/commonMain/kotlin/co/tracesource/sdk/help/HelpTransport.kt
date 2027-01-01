package co.tracesource.sdk.help

import co.tracesource.sdk.help.internal.newHelpHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Request payload for `POST {baseUrl}/api/v1/embed/support/answer`. */
public data class HelpAnswerRequest(
    public val key: String,
    public val question: String,
    public val route: String,
    public val conversationId: String? = null,
    public val locale: String? = null,
    public val screenContext: HelpScreenContext,
) {
    /** Omits key, question, and conversationId so sensitive data is never logged. */
    override fun toString(): String = "HelpAnswerRequest(route=$route, targets=${screenContext.targets.size})"
}

/** Response payload from `POST {baseUrl}/api/v1/embed/support/answer`. */
public data class HelpAnswerResponse(
    public val answer: String,
    public val conversationId: String? = null,
    public val suggestedWalkthroughId: String? = null,
    public val suggestedWalkthroughTitle: String? = null,
    public val suggestedTargetIds: List<String> = emptyList(),
    public val steps: List<HelpWalkthroughStep> = emptyList(),
) {
    /** Omits answer body and conversationId so sensitive data is never logged. */
    override fun toString(): String =
        "HelpAnswerResponse(hasWalkthrough=${suggestedWalkthroughId != null}, steps=${steps.size})"
}

/** Request payload for `POST {baseUrl}/api/v1/embed/support/report`. */
public data class HelpReportRequest(
    public val key: String,
    public val summary: String,
    public val details: String,
    public val route: String,
) {
    /** Omits key, summary, and details so sensitive data is never logged. */
    override fun toString(): String = "HelpReportRequest(route=$route)"
}

/** Request payload for `POST {baseUrl}/api/v1/embed/support/feedback`. */
public data class HelpFeedbackRequest(
    public val key: String,
    public val event: HelpFeedbackEvent,
    public val walkthroughId: String? = null,
    public val route: String,
) {
    /** Omits key so credentials are never logged. */
    override fun toString(): String = "HelpFeedbackRequest(event=${event.wireValue}, route=$route)"
}

/** Pluggable network transport for tests, previews, and custom networking stacks. */
public interface HelpTransport {
    public suspend fun answer(request: HelpAnswerRequest): HelpAnswerResponse
    public suspend fun report(request: HelpReportRequest)
    public suspend fun feedback(request: HelpFeedbackRequest)
}

/** Default Ktor-backed HTTP transport implementing the TraceSource Embed Support wire contract. */
public class HttpHelpTransport(
    private val config: HelpConfig,
    private val http: HttpClient = newHelpHttpClient(),
) : HelpTransport {
    override suspend fun answer(request: HelpAnswerRequest): HelpAnswerResponse {
        val wire = AnswerRequestWire(
            key = request.key,
            question = request.question,
            route = request.route,
            conversationId = request.conversationId,
            locale = request.locale,
            screenContext = ScreenContextWire(
                screenTitle = request.screenContext.screenTitle,
                route = request.screenContext.route,
                platform = request.screenContext.platform.wireValue,
                targets = request.screenContext.targets.map {
                    TargetWire(id = it.id, label = it.label, role = it.role, section = it.section)
                },
                availableWalkthroughs = request.screenContext.availableWalkthroughs.map {
                    WalkthroughSummaryWire(id = it.id, title = it.title, stepCount = it.stepCount)
                },
            ),
        )
        val reply = postJson("${config.normalizedBaseUrl}$ANSWER_PATH", json.encodeToString(wire))
        val status = reply.status.value
        if (status !in 200..299) throw HelpException.ServerError(status)
        val text = readText(reply)
        // Drop deserialization cause so answer bodies never leak into exception chains.
        val decoded = try {
            json.decodeFromString<AnswerResponseWire>(text)
        } catch (_: RuntimeException) {
            throw HelpException.UnexpectedAnswer(status)
        }
        val answer = decoded.answer ?: throw HelpException.UnexpectedAnswer(status)
        return HelpAnswerResponse(
            answer = answer,
            conversationId = decoded.conversationId,
            suggestedWalkthroughId = decoded.suggestedWalkthroughId,
            suggestedWalkthroughTitle = decoded.suggestedWalkthroughTitle,
            suggestedTargetIds = decoded.suggestedTargetIds.orEmpty(),
            steps = decoded.steps.orEmpty().map {
                HelpWalkthroughStep(targetId = it.targetId, title = it.title, body = it.body)
            },
        )
    }

    override suspend fun report(request: HelpReportRequest) {
        val wire = ReportRequestWire(
            key = request.key,
            summary = request.summary,
            details = request.details,
            route = request.route,
        )
        val reply = postJson("${config.normalizedBaseUrl}$REPORT_PATH", json.encodeToString(wire))
        val status = reply.status.value
        if (status !in 200..299) throw HelpException.ServerError(status)
    }

    override suspend fun feedback(request: HelpFeedbackRequest) {
        val wire = FeedbackRequestWire(
            key = request.key,
            event = request.event.wireValue,
            walkthroughId = request.walkthroughId,
            route = request.route,
        )
        val reply = postJson("${config.normalizedBaseUrl}$FEEDBACK_PATH", json.encodeToString(wire))
        val status = reply.status.value
        if (status !in 200..299) throw HelpException.ServerError(status)
    }

    private suspend fun postJson(url: String, body: String): HttpResponse = connecting {
        http.post(url) {
            header(HttpHeaders.Accept, ContentType.Application.Json.toString())
            header(HttpHeaders.UserAgent, USER_AGENT)
            setBody(TextContent(body, ContentType.Application.Json))
        }
    }

    private suspend fun readText(reply: HttpResponse): String = connecting { reply.bodyAsText() }

    private suspend inline fun <T> connecting(block: () -> T): T = try {
        block()
    } catch (_: IOException) {
        throw HelpException.ConnectionFailed()
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive()
        throw HelpException.ConnectionFailed()
    } catch (_: RuntimeException) {
        throw HelpException.ConnectionFailed()
    }

    public companion object {
        public const val ANSWER_PATH: String = "/api/v1/embed/support/answer"
        public const val REPORT_PATH: String = "/api/v1/embed/support/report"
        public const val FEEDBACK_PATH: String = "/api/v1/embed/support/feedback"
        private const val USER_AGENT: String = "TraceSourceHelpSDK/0.1.0"

        internal val json: Json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            explicitNulls = false
        }
    }
}

@Serializable
private class AnswerRequestWire(
    val key: String,
    val question: String,
    val route: String,
    val conversationId: String? = null,
    val locale: String? = null,
    val screenContext: ScreenContextWire,
)

@Serializable
private class ScreenContextWire(
    val screenTitle: String,
    val route: String,
    val platform: String,
    val targets: List<TargetWire>,
    val availableWalkthroughs: List<WalkthroughSummaryWire>,
)

@Serializable
private class TargetWire(
    val id: String,
    val label: String,
    val role: String,
    val section: String? = null,
)

@Serializable
private class WalkthroughSummaryWire(
    val id: String,
    val title: String,
    val stepCount: Int,
)

@Serializable
private class AnswerResponseWire(
    val answer: String? = null,
    val conversationId: String? = null,
    val suggestedWalkthroughId: String? = null,
    val suggestedWalkthroughTitle: String? = null,
    val suggestedTargetIds: List<String>? = null,
    val steps: List<StepWire>? = null,
)

@Serializable
private class StepWire(
    val targetId: String,
    val title: String,
    val body: String,
)

@Serializable
private class ReportRequestWire(
    val key: String,
    val summary: String,
    val details: String,
    val route: String,
)

@Serializable
private class FeedbackRequestWire(
    val key: String,
    val event: String,
    val walkthroughId: String? = null,
    val route: String,
)
