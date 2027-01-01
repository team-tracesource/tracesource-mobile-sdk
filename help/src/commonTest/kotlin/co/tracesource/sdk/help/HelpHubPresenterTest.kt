package co.tracesource.sdk.help

import co.tracesource.sdk.DataMode
import co.tracesource.sdk.EndUserToken
import co.tracesource.sdk.IdempotencyKey
import co.tracesource.sdk.Person
import co.tracesource.sdk.StorageFolder
import co.tracesource.sdk.TraceSource
import co.tracesource.sdk.TraceSourceConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class HelpHubPresenterTest {
    private class FakeTransport(
        var answerHandler: suspend (HelpAnswerRequest) -> HelpAnswerResponse = {
            HelpAnswerResponse(
                answer = "Remote AI answer",
                conversationId = "conv-42",
                suggestedTargetIds = listOf("btn_export"),
            )
        },
        var reportError: Throwable? = null,
    ) : HelpTransport {
        val answerRequests = mutableListOf<HelpAnswerRequest>()
        val reportRequests = mutableListOf<HelpReportRequest>()
        val feedbackRequests = mutableListOf<HelpFeedbackRequest>()

        override suspend fun answer(request: HelpAnswerRequest): HelpAnswerResponse {
            answerRequests += request
            return answerHandler(request)
        }

        override suspend fun report(request: HelpReportRequest) {
            reportRequests += request
            reportError?.let { throw it }
        }

        override suspend fun feedback(request: HelpFeedbackRequest) {
            feedbackRequests += request
        }
    }

    private val config = HelpConfig(siteKey = "ts_pk_test_123", baseUrl = "https://app.tracesource.co", locale = "en-US")

    private val sampleWalkthrough = HelpWalkthrough(
        id = "wt-swap",
        title = "Offer a shift swap",
        description = "Share your upcoming shift with teammates.",
        steps = listOf(
            HelpWalkthroughStep("shift_card", "Select your shift", "Tap the shift you want to trade."),
            HelpWalkthroughStep("btn_offer_swap", "Tap Offer swap", "Teammates can claim it once posted."),
        ),
    )

    @Test
    fun answersLocallyAtZeroCreditsWithoutTouchingTransport() = runTest {
        val transport = FakeTransport()
        val presenter = HelpHubPresenter(
            config = config,
            scope = backgroundScope,
            initialWalkthroughs = listOf(sampleWalkthrough),
            transport = transport,
        )

        presenter.ask("How do I offer a shift swap?")
        runCurrent()

        assertTrue(transport.answerRequests.isEmpty(), "Local match should spend 0 AI credits")
        val turn = presenter.state.value.turns.single()
        assertEquals(HelpAnswerSource.LOCAL_MATCH, turn.source)
        assertEquals("wt-swap", turn.suggestedWalkthrough?.id)
    }

    @Test
    fun fallsBackToRemoteWithSanitizedScreenContextWhenNoLocalMatch() = runTest {
        val transport = FakeTransport()
        val presenter = HelpHubPresenter(
            config = config,
            scope = backgroundScope,
            platform = HelpPlatform.ANDROID_COMPOSE,
            initialWalkthroughs = listOf(sampleWalkthrough),
            transport = transport,
        )
        presenter.updateScreen("/payroll?user=jane@example.com", "Payroll for jane@example.com")
        presenter.registerTarget(
            HelpScreenTarget("btn_export", "Export for +1 415-555-0100", section = "Toolbar"),
            HelpTargetBounds(10f, 20f, 110f, 68f),
        )

        presenter.ask("Why is overtime calculated weekly?")
        runCurrent()

        val req = transport.answerRequests.single()
        assertEquals("ts_pk_test_123", req.key)
        assertEquals("/payroll", req.route)
        assertEquals("Payroll for", req.screenContext.screenTitle)
        assertEquals(HelpPlatform.ANDROID_COMPOSE, req.screenContext.platform)
        assertEquals("Export for", req.screenContext.targets.single().label)
        assertEquals(1, req.screenContext.availableWalkthroughs.size)

        val turn = presenter.state.value.turns.single()
        assertEquals(HelpAnswerSource.REMOTE_AI, turn.source)
        assertEquals("conv-42", presenter.state.value.conversationId)
        assertEquals("btn_export", turn.suggestedWalkthrough?.steps?.single()?.targetId)
    }

    @Test
    fun navigatesWalkthroughStepsRecordsTelemetryAndMarksCompleted() = runTest {
        val transport = FakeTransport()
        val presenter = HelpHubPresenter(
            config = config,
            scope = backgroundScope,
            initialWalkthroughs = listOf(sampleWalkthrough),
            transport = transport,
        )
        presenter.open()
        assertTrue(presenter.startWalkthrough("wt-swap"))
        runCurrent()

        assertFalse(presenter.state.value.isOpen)
        assertEquals(0, presenter.state.value.currentStepIndex)
        assertEquals("shift_card", presenter.state.value.currentStep?.targetId)

        presenter.nextStep()
        assertEquals(1, presenter.state.value.currentStepIndex)
        assertEquals("btn_offer_swap", presenter.state.value.currentStep?.targetId)

        presenter.previousStep()
        assertEquals(0, presenter.state.value.currentStepIndex)

        presenter.nextStep()
        presenter.nextStep()
        runCurrent()

        assertNull(presenter.state.value.activeWalkthrough)
        assertTrue("wt-swap" in presenter.state.value.completedIds)
        assertEquals(
            listOf(HelpFeedbackEvent.WALKTHROUGH_STARTED, HelpFeedbackEvent.WALKTHROUGH_COMPLETED),
            transport.feedbackRequests.map { it.event },
        )
    }

    @Test
    fun skipWalkthroughClearsActiveGuideAndSendsSkippedFeedback() = runTest {
        val transport = FakeTransport()
        val presenter = HelpHubPresenter(
            config = config,
            scope = backgroundScope,
            initialWalkthroughs = listOf(sampleWalkthrough),
            transport = transport,
        )

        presenter.startWalkthrough(sampleWalkthrough)
        presenter.skipWalkthrough()
        runCurrent()

        assertNull(presenter.state.value.activeWalkthrough)
        assertFalse("wt-swap" in presenter.state.value.completedIds)
        assertEquals(HelpFeedbackEvent.WALKTHROUGH_SKIPPED, transport.feedbackRequests.last().event)
    }

    @Test
    fun submitsReportAndTracksTurnFeedback() = runTest {
        val transport = FakeTransport()
        val presenter = HelpHubPresenter(
            config = config,
            scope = backgroundScope,
            transport = transport,
        )
        presenter.updateScreen("/settings", "Settings")

        presenter.ask("Explain audit logs")
        runCurrent()
        val turn = presenter.state.value.turns.single()
        presenter.recordFeedback(HelpFeedbackEvent.HELPFUL, turnId = turn.id)
        presenter.submitReport("Missing button", "Could not locate save control")
        runCurrent()

        assertEquals(HelpFeedbackEvent.HELPFUL, presenter.state.value.turns.single().feedbackGiven)
        assertEquals(HelpReportStatus.SUBMITTED, presenter.state.value.reportStatus)
        assertEquals("/settings", transport.reportRequests.single().route)
        assertEquals("Missing button", transport.reportRequests.single().summary)
    }

    @Test
    fun clearsSessionOnManualCallAndOnTraceSourceSignOut() = runTest {
        val transport = FakeTransport()
        val mockHttp = HttpClient(MockEngine { respondOk("{}") })
        val sdk = TraceSource(
            config = TraceSourceConfig("https://api.example.com/api/v1", DataMode.Test),
            tokenProvider = {
                EndUserToken("tok", Clock.System.now() + 15.minutes, DataMode.Test, it.customerId, it.userId)
            },
            storage = StorageFolder(Path(SystemTemporaryDirectory, "help-sdk-${IdempotencyKey.random()}").toString()),
            clock = Clock.System,
            http = mockHttp,
        )
        val session = sdk.session(Person("hotel-12", "emp-101"))

        val presenter = HelpHubPresenter(
            config = config,
            scope = backgroundScope,
            initialWalkthroughs = listOf(sampleWalkthrough),
            transport = transport,
            session = session,
        )

        presenter.ask("How do I offer a shift swap?")
        presenter.startWalkthrough(sampleWalkthrough)
        runCurrent()
        assertNotNull(presenter.state.value.activeWalkthrough)
        assertEquals(1, presenter.state.value.turns.size)

        session.signOut(deleteUnsent = true)
        val cleared = presenter.state.first { it.isSignedOut }
        assertTrue(cleared.isSignedOut)
        assertTrue(cleared.turns.isEmpty())
        assertNull(cleared.activeWalkthrough)
        assertNull(cleared.conversationId)
        assertFalse(cleared.isOpen)
    }
}
