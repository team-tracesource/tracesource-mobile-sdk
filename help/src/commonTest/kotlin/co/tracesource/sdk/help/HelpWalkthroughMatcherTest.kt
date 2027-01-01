package co.tracesource.sdk.help

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HelpWalkthroughMatcherTest {
    private val matcher = HelpWalkthroughMatcher()

    private val walkthroughs = listOf(
        HelpWalkthrough(
            id = "wt-clock-in",
            title = "Clock in for your shift",
            description = "Start tracking time when your shift opens.",
            steps = listOf(
                HelpWalkthroughStep("btn_clock_in", "Tap Clock in", "Opens 1 hour before your shift."),
                HelpWalkthroughStep("status_banner", "Check confirmation", "Works offline too."),
            ),
        ),
        HelpWalkthrough(
            id = "wt-request-leave",
            title = "Request time off",
            description = "Submit vacation or sick leave dates for approval.",
            steps = listOf(
                HelpWalkthroughStep("btn_leave", "Open leave form", "Pick your first and last day."),
            ),
        ),
    )

    private val targets = listOf(
        HelpScreenTarget(id = "btn_export_csv", label = "Export CSV", role = "button", section = "Reports"),
        HelpScreenTarget(id = "switch_notifications", label = "Shift reminders", role = "switch", section = "Settings"),
        HelpScreenTarget(id = "btn_clock_in", label = "Clock in", role = "button", section = "Today"),
    )

    @Test
    fun matchesRegisteredWalkthroughAtZeroCredits() {
        val result = matcher.match("How do I request time off or vacation?", walkthroughs, targets)
        val match = assertIs<HelpMatchResult.WalkthroughMatch>(result)
        assertEquals("wt-request-leave", match.walkthrough.id)
        assertTrue(match.score >= HelpWalkthroughMatcher.DEFAULT_MIN_SCORE)
    }

    @Test
    fun synthesizesLocalSpotlightFromLiveScreenTargets() {
        val result = matcher.match("Where can I export CSV reports?", walkthroughs, targets)
        val match = assertIs<HelpMatchResult.SynthesizedTargetMatch>(result)
        assertEquals("local-target:btn_export_csv", match.walkthrough.id)
        assertEquals("btn_export_csv", match.walkthrough.steps.first().targetId)
        assertTrue(match.walkthrough.steps.first().body.contains("Reports"))
    }

    @Test
    fun tokenizesCamelCaseAndStemsPlurals() {
        val result = matcher.match("enable shift reminder", emptyList(), targets)
        val match = assertIs<HelpMatchResult.SynthesizedTargetMatch>(result)
        assertEquals("switch_notifications", match.walkthrough.steps.first().targetId)
        assertTrue(match.walkthrough.steps.first().body.startsWith("Toggle"))
    }

    @Test
    fun returnsNoMatchWhenQuestionIsUnrelated() {
        val result = matcher.match("Why was my invoice tax rate adjusted last quarter?", walkthroughs, targets)
        assertEquals(HelpMatchResult.NoMatch, result)
    }
}
