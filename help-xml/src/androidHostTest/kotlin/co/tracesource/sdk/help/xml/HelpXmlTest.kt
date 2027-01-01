package co.tracesource.sdk.help.xml

import android.app.Activity
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import co.tracesource.sdk.help.HelpAnswerRequest
import co.tracesource.sdk.help.HelpAnswerResponse
import co.tracesource.sdk.help.HelpFeedbackRequest
import co.tracesource.sdk.help.HelpReportRequest
import co.tracesource.sdk.help.HelpTransport
import co.tracesource.sdk.help.HelpWalkthrough
import co.tracesource.sdk.help.HelpWalkthroughStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HelpXmlTest {
    private class StubTransport : HelpTransport {
        var answerCalls = 0
        val feedbackEvents = mutableListOf<String>()

        override suspend fun answer(request: HelpAnswerRequest): HelpAnswerResponse {
            answerCalls++
            return HelpAnswerResponse(answer = "Remote reply")
        }

        override suspend fun report(request: HelpReportRequest) = Unit

        override suspend fun feedback(request: HelpFeedbackRequest) {
            feedbackEvents += request.event.wireValue
        }
    }

    @Test
    fun parsesExplicitTagsAndExcludesEditTextAndPasswords() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()

        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        val taggedButton = Button(activity).apply {
            text = "Clock in"
            tag = "ts:btn_clock_in|Clock in|Today"
        }
        val tagIdButton = Button(activity).apply {
            text = "Offer swap"
            setTag(R.id.tracesource_help_target_id, "btn_offer_swap")
            setTag(R.id.tracesource_help_target_section, "Actions")
        }
        val autoButton = Button(activity).apply {
            text = "Export CSV"
            isClickable = true
        }
        val secretEditText = EditText(activity).apply {
            setText("SuperSecretPassword123!")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isClickable = true
        }
        val taggedEditText = EditText(activity).apply {
            tag = "ts:notes_field"
            hint = "Shift notes"
            setText("Private typed text alice@example.com")
        }
        val emailTextView = TextView(activity).apply {
            text = "alice@example.com"
            isClickable = true
        }

        listOf(taggedButton, tagIdButton, autoButton, secretEditText, taggedEditText, emailTextView).forEach {
            root.addView(it, LinearLayout.LayoutParams(240, 80))
        }
        activity.setContentView(root)
        layoutView(activity.window.decorView)

        val scanned = HelpXmlTargetScanner.scan(activity.window.decorView, autoDiscover = true)
        val byId = scanned.associateBy { it.target.id }

        assertNotNull(byId["btn_clock_in"])
        assertEquals("Clock in", byId["btn_clock_in"]!!.target.label)
        assertEquals("Today", byId["btn_clock_in"]!!.target.section)
        assertTrue(byId["btn_clock_in"]!!.bounds.isValid)

        assertNotNull(byId["btn_offer_swap"])
        assertEquals("Actions", byId["btn_offer_swap"]!!.target.section)

        assertTrue(scanned.any { it.target.label == "Export CSV" })

        // Privacy checks: EditText text & passwords MUST NEVER appear anywhere.
        assertEquals("Shift notes", byId["notes_field"]!!.target.label)
        assertFalse(scanned.any { it.target.label.contains("SuperSecretPassword") })
        assertFalse(scanned.any { it.target.label.contains("Private typed text") })
        assertFalse(scanned.any { it.target.label.contains("alice@example.com") })
    }

    @Test
    fun attachOverlayWalksThroughStepsAndDetachesCleanly() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        activity.title = "Shift overview"

        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val btn = Button(activity).apply {
            text = "Clock in"
            tag = "ts:btn_clock_in"
        }
        root.addView(btn, LinearLayout.LayoutParams(240, 80))
        activity.setContentView(root)
        layoutView(activity.window.decorView)

        val transport = StubTransport()
        val walkthrough = HelpWalkthrough(
            id = "wt-clock",
            title = "Clock in",
            description = "Start shift.",
            steps = listOf(
                HelpWalkthroughStep("btn_clock_in", "Tap Clock in", "Starts your shift."),
                HelpWalkthroughStep("btn_clock_in", "Confirm", "You are clocked in."),
            ),
        )

        val handle = TraceSourceHelp.attach(
            activity = activity,
            siteKey = "ts_pk_xml_test",
            walkthroughs = listOf(walkthrough),
            transport = transport,
        )

        assertTrue(handle.overlayView.parent === activity.window.decorView)
        assertTrue(handle.presenter.state.value.registeredTargets.containsKey("btn_clock_in"))

        handle.presenter.ask("How do I clock in?")
        assertEquals(0, transport.answerCalls)
        assertTrue(handle.startWalkthrough("wt-clock"))
        assertEquals(0, handle.presenter.state.value.currentStepIndex)

        handle.presenter.nextStep()
        assertEquals(1, handle.presenter.state.value.currentStepIndex)

        handle.presenter.nextStep()
        assertNull(handle.presenter.state.value.activeWalkthrough)
        assertTrue("wt-clock" in handle.presenter.state.value.completedIds)

        handle.detach()
        assertNull(handle.overlayView.parent)
    }

    private fun layoutView(view: View) {
        val w = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
        val h = View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
        view.measure(w, h)
        view.layout(0, 0, 1080, 1920)
    }
}
