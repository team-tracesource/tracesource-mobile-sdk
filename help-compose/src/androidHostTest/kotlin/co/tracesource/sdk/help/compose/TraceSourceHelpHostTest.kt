package co.tracesource.sdk.help.compose

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import co.tracesource.sdk.help.HelpAnswerRequest
import co.tracesource.sdk.help.HelpAnswerResponse
import co.tracesource.sdk.help.HelpFeedbackRequest
import co.tracesource.sdk.help.HelpReportRequest
import co.tracesource.sdk.help.HelpTransport
import co.tracesource.sdk.help.HelpWalkthrough
import co.tracesource.sdk.help.HelpWalkthroughStep
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class TraceSourceHelpHostTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private class CountingTransport : HelpTransport {
        var answerCalls = 0
        var feedbackCalls = 0

        override suspend fun answer(request: HelpAnswerRequest): HelpAnswerResponse {
            answerCalls++
            return HelpAnswerResponse(answer = "Remote fallback answer")
        }

        override suspend fun report(request: HelpReportRequest) = Unit

        override suspend fun feedback(request: HelpFeedbackRequest) {
            feedbackCalls++
        }
    }

    @Test
    fun localQuestionStartsSpotlightWalkthroughAndCompletes() {
        val transport = CountingTransport()
        val walkthrough = HelpWalkthrough(
            id = "wt-clock",
            title = "Clock in for shift",
            description = "Start your shift cleanly.",
            steps = listOf(
                HelpWalkthroughStep("btn_clock_in", "Tap Clock in", "Opens one hour before start."),
                HelpWalkthroughStep("btn_breaks", "Track breaks", "Log break time here."),
            ),
        )
        var showBreaks by mutableStateOf(true)

        compose.setContent {
            MaterialTheme(lightColorScheme()) {
                TraceSourceHelpHost(
                    siteKey = "ts_pk_compose_test",
                    walkthroughs = listOf(walkthrough),
                    route = "/shifts",
                    screenTitle = "My shifts",
                    transport = transport,
                ) {
                    Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                        Button(
                            onClick = {},
                            modifier = Modifier.traceSourceHelpTarget("btn_clock_in", "Clock in", section = "Today"),
                        ) {
                            Text("Clock in")
                        }
                        if (showBreaks) {
                            Button(
                                onClick = {},
                                modifier = Modifier.traceSourceHelpTarget("btn_breaks", "Breaks", section = "Today"),
                            ) {
                                Text("Breaks")
                            }
                        }
                    }
                }
            }
        }

        compose.onNodeWithText("Help").assertIsDisplayed().performClick()
        compose.onNodeWithText("Ask how to do something…").performTextInput("How do I clock in?")
        compose.onNodeWithText("Ask").performClick()

        compose.onNodeWithText("Instant guide").assertIsDisplayed()
        assertEquals(0, transport.answerCalls)

        compose.onNodeWithText("Start walkthrough").performClick()
        compose.onNodeWithText("Step 1 of 2").assertIsDisplayed()
        compose.onNodeWithText("Help · Walkthrough 1/2").assertIsDisplayed()

        compose.onNodeWithText("Next step").performClick()
        compose.onNodeWithText("Step 2 of 2").assertIsDisplayed()
        compose.onNodeWithText("Help · Walkthrough 2/2").assertIsDisplayed()

        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithText("Help").assertIsDisplayed().performClick()
        compose.onNodeWithText("Walkthroughs").performClick()
        compose.onNodeWithText("Completed").assertIsDisplayed()

        // Ensure disposing a target does not crash.
        compose.runOnUiThread { showBreaks = false }
        compose.waitForIdle()
    }
}
