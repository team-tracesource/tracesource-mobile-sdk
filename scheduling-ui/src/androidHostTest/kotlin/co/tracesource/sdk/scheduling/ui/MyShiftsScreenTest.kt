package co.tracesource.sdk.scheduling.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import co.tracesource.sdk.DataMode
import co.tracesource.sdk.EndUserToken
import co.tracesource.sdk.Person
import co.tracesource.sdk.StorageFolder
import co.tracesource.sdk.TraceSource
import co.tracesource.sdk.TraceSourceConfig
import co.tracesource.sdk.mock.Fault
import co.tracesource.sdk.mock.MockServer
import co.tracesource.sdk.scheduling.SchedulingClient
import co.tracesource.sdk.scheduling.scheduling
import co.tracesource.sdk.ui.TraceSourceTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.TimeZone
import kotlin.time.Instant

/** The real screen on the real SDK and the mock server. Set SDK_SHOTS to a folder to keep pictures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class MyShiftsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val mock = MockServer()
    private val usual = TimeZone.getDefault()

    @Before
    fun setUp() = TimeZone.setDefault(TimeZone.getTimeZone("Europe/Stockholm"))

    @After
    fun tearDown() {
        TimeZone.setDefault(usual)
        mock.close()
    }

    private var person by mutableStateOf("emp-101")
    private var shown: SchedulingClient? = null

    private fun show(userId: String = "emp-101", theme: Boolean = false) {
        person = userId
        val sdk = TraceSource(compose.activity, TraceSourceConfig(mock.apiAddress, DataMode.Test)) { person ->
            val token = mock.issueToken(person.customerId, person.userId)
            EndUserToken(token.token, Instant.parse(token.expiresAt), DataMode.Test, token.customerId, token.userId)
        }
        val names = ShiftNames(
            role = { id -> id.replace('-', ' ').replaceFirstChar { it.uppercase() } },
            site = { id -> id.split('-').joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } } },
        )
        compose.setContent {
            val scheduling = remember(person) { sdk.session(Person("hotel-12", person)).scheduling.also { shown = it } }
            MaterialTheme(lightColorScheme()) {
                if (theme) {
                    val own = TraceSourceTheme.fromMaterial(
                        accent = Color(0xFF0B5D3B), card = Color(0xFFF1F5EE), background = Color.White,
                        cardShape = RoundedCornerShape(6.dp), buttonShape = RoundedCornerShape(6.dp),
                    )
                    MyShiftsScreen(scheduling, names = names, theme = own)
                } else {
                    MyShiftsScreen(scheduling, names = names)
                }
            }
        }
    }

    private fun waitFor(text: String) =
        compose.waitUntil(20_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun picture(name: String) {
        val folder = System.getenv("SDK_SHOTS") ?: return
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        File(folder).mkdirs()
        FileOutputStream(File(folder, "android-$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun showsShiftsAndClocksInAndOut() {
        show()
        waitFor("Clock in")
        compose.onNodeWithText("Today").assertIsDisplayed()
        picture("shifts")
        compose.onNodeWithText("Clock in").performClick()
        waitFor("At work since")
        picture("at-work")
        // The button stays off until the clock-in is on its way.
        compose.waitUntil(20_000) {
            compose.onAllNodes(hasText("Clock out") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Clock out").performClick()
        waitFor("Clock in")
        // The button turns around before the server has answered.
        compose.waitUntil(20_000) { mock.calls.map { it.operationId }.containsAll(listOf("clockIn", "clockOut")) }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w290dp-h640dp-xxhdpi")
    fun aTightLineBecomesTwo() {
        show()
        waitFor("8 h · next day")
        picture("shifts-tight")
    }

    @Test
    fun saysWhenThereIsNothing() {
        show("emp-900")
        waitFor("No shifts")
        picture("empty")
    }

    /** The same place in the app, now for someone else. */
    @Test
    fun theNextPersonNeverSeesTheLastOnesShifts() {
        show()
        waitFor("Clock in")
        val before = shown
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { person = "emp-900" }
        while (shown === before) compose.mainClock.advanceTimeByFrame()
        assertTrue(compose.onAllNodesWithText("Today").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("Clock in").fetchSemanticsNodes().isEmpty())
        compose.mainClock.autoAdvance = true
        waitFor("No shifts")
    }

    @Test
    fun loadingThenOfflineWithNothingSaved() {
        mock.close()
        show()
        compose.onNodeWithContentDescription("Loading shifts").assertIsDisplayed()
        picture("loading")
        waitFor("No connection")
        picture("offline-nothing-saved")
    }

    @Test
    fun offlineKeepsTheListAndTheTap() {
        show()
        waitFor("Clock in")
        mock.close()
        compose.onNodeWithText("Clock in").performClick()
        waitFor("We send it when you are online")
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        waitFor("Could not update. Saved")
        compose.onNodeWithText("Today").assertIsDisplayed()
        picture("offline")
    }

    @Test
    fun saysWhyAClockTimeWasRefused() {
        show()
        waitFor("Clock in")
        // Clocked in on another phone.
        val elsewhere = Files.createTempDirectory("sdk").toString()
        runBlocking {
            TraceSource(TraceSourceConfig(mock.apiAddress, DataMode.Test), StorageFolder(elsewhere)) { person ->
                val token = mock.issueToken(person.customerId, person.userId)
                EndUserToken(token.token, Instant.parse(token.expiresAt), DataMode.Test, token.customerId, token.userId)
            }.session(Person("hotel-12", "emp-101")).scheduling.clockIn()
        }
        compose.onNodeWithText("Clock in").performClick()
        waitFor("already clocked in")
        picture("clock-refused")
    }

    @Test
    fun textStaysReadableOnThePartnersColours() {
        lateinit var light: TraceSourceTheme
        lateinit var plain: TraceSourceTheme
        compose.setContent {
            MaterialTheme(darkColorScheme()) {
                plain = TraceSourceTheme.fromMaterial()
                light = TraceSourceTheme.fromMaterial(background = Color.White, card = Color(0xFFF0F5ED), accent = Color(0xFFFFE066), notice = Color(0xFFFFF3C4))
            }
        }
        compose.waitForIdle()
        listOf(light.text, light.quietText, light.onAccent, light.onNotice).forEach { assertTrue("$it", it.luminance() < 0.2f) }
        assertEquals(darkColorScheme().onSurface, plain.text)
    }

    @Test
    fun takesThePartnersColours() {
        mock.faults += Fault("clockIn", status = 409)
        show(theme = true)
        waitFor("Clock in")
        compose.onNodeWithText("Clock in").performClick()
        waitFor("not accepted")
        picture("own-theme-clock-refused")
        compose.onNodeWithText("OK").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("not accepted", substring = true).fetchSemanticsNodes().isEmpty() }
    }
}
