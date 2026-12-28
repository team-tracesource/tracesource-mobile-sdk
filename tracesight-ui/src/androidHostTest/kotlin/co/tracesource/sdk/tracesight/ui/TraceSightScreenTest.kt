package co.tracesource.sdk.tracesight.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import co.tracesource.sdk.DataMode
import co.tracesource.sdk.EndUserToken
import co.tracesource.sdk.Person
import co.tracesource.sdk.StorageFolder
import co.tracesource.sdk.TokenProvider
import co.tracesource.sdk.TraceSource
import co.tracesource.sdk.TraceSourceConfig
import co.tracesource.sdk.mock.Fault
import co.tracesource.sdk.mock.MockServer
import co.tracesource.sdk.mock.Sight
import co.tracesource.sdk.mock.Staff
import co.tracesource.sdk.tracesight.Prepared
import co.tracesource.sdk.tracesight.TraceSightClient
import co.tracesource.sdk.tracesight.flow.CameraOpening
import co.tracesource.sdk.tracesight.flow.CheckFlow
import co.tracesource.sdk.tracesight.flow.CheckState
import co.tracesource.sdk.tracesight.picture.RawPhoto
import co.tracesource.sdk.tracesight.testing.DrawnItem
import co.tracesource.sdk.tracesight.testing.FakeCamera
import co.tracesource.sdk.tracesight.tracesight
import co.tracesource.sdk.ui.TraceSourceTheme
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import java.io.FileOutputStream
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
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

/** The real screens on the real SDK and the mock server, with a drawn item. Set SDK_SHOTS to a folder to keep pictures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class TraceSightScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val mock = MockServer()
    private val camera = FakeCamera()
    private var item by mutableStateOf(DrawnItem())
    private lateinit var sight: TraceSightClient
    private lateinit var flow: CheckFlow

    // What a picture can change without starting again.
    private var isDark by mutableStateOf(false)
    private var hasOwnTheme by mutableStateOf(false)
    private var canDecide by mutableStateOf(true)
    private var textSize by mutableStateOf(1f)
    private var userId by mutableStateOf("emp-101")

    /** Robolectric can lock up for ever when two threads draw for the first time at once. A phone does not. */
    @Before
    fun drawOnceAlone() { DrawnItem().jpeg() }

    @After
    fun tearDown() = mock.close()

    private fun newClient(clock: Clock = Clock.System): TraceSightClient {
        val folder = StorageFolder(File(compose.activity.noBackupFilesDir, "photos").path)
        val tokens = TokenProvider { person ->
            val token = mock.issueToken(person.customerId, person.userId)
            EndUserToken(token.token, Instant.parse(token.expiresAt), DataMode.Test, token.customerId, token.userId)
        }
        // The usual start of the SDK has no clock to set.
        val http = HttpClient(OkHttp) { install(HttpTimeout) }
        val sdk = TraceSource(TraceSourceConfig(mock.apiAddress, DataMode.Test), tokens, folder, clock, http)
        return sdk.session(Person(Staff.HOTEL, userId)).tracesight
    }

    private fun show(productId: String = Sight.PRODUCT) {
        compose.setContent {
            val scope = rememberCoroutineScope()
            sight = remember(userId) { newClient() }
            flow = remember(sight) { CheckFlow(sight, camera, productId, scope).also { it.itemId = "test-pass" } }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, textSize)) {
                MaterialTheme(if (isDark) darkColorScheme() else lightColorScheme()) { Screen() }
            }
        }
    }

    @Composable
    private fun Screen() {
        val theme = if (hasOwnTheme) {
            TraceSourceTheme.fromMaterial(accent = Color(0xFF1D4ED8), background = Color.White, cardShape = RoundedCornerShape(4.dp), buttonShape = RoundedCornerShape(10.dp))
        } else {
            TraceSourceTheme.fromMaterial()
        }
        val options = TraceSightOptions("Box A", canDecide, onNext = { flow.next("test-pass") }, onClose = {})
        TraceSightContent(flow, options, theme = theme) { place ->
            camera.item = item
            val jpeg = remember(item) { camera.preview() }
            Image(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size).asImageBitmap(), null, place, contentScale = ContentScale.Crop)
        }
    }

    private fun start() = compose.runOnUiThread { flow.start() }

    private fun waitFor(text: String) =
        compose.waitUntil(30_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private inline fun <reified T : CheckState> waitForState(crossinline until: (T) -> Boolean = { true }) =
        compose.waitUntil(30_000) { flow.state.value.let { it is T && until(it) } }

    private fun photograph(item: String) {
        compose.runOnUiThread { flow.itemId = item }
        waitForState<CheckState.Aiming> { it.isReady && it.isLocked && it.outline != null }
        compose.onNodeWithContentDescription("Take the photo").performClick()
    }

    private fun picture(name: String) {
        val folder = System.getenv("SDK_SHOTS") ?: return
        compose.waitForIdle()
        Thread.sleep(300) // photos are read away from the main thread
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        File(folder).mkdirs()
        FileOutputStream(File(folder, "android-sight-$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun fromTheCameraToPassed() {
        item = DrawnItem(right = 0.06, down = -0.04, light = 0.1)
        show()
        compose.onNodeWithText("Opening the camera").assertIsDisplayed()
        picture("01-opening")
        start()
        waitFor("It is too dark")
        picture("02-guide-hint")
        item = DrawnItem()
        waitForState<CheckState.Aiming> { it.isLocked && it.outline != null }
        compose.onNodeWithText("Focus again").assertIsDisplayed()
        picture("03-guide-ready")
        mock.sight.fake.looksBeforeResult = 2
        photograph("test-pass")
        waitFor("Looking")
        picture("04-looking")
        waitFor("Passed")
        compose.onNodeWithText("4 regions look right").assertIsDisplayed()
        picture("05-passed")
        isDark = true
        picture("05-passed-dark")
        compose.onNodeWithText("Next item").performClick()
        waitForState<CheckState.Aiming>()
    }

    /** The same place in the app, now for someone else. */
    @Test
    fun theNextPersonNeverSeesTheLastOnesPhoto() {
        show()
        start()
        photograph("test-fail")
        waitFor("Not found")
        val before = flow
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { userId = "emp-102" }
        while (flow === before) compose.mainClock.advanceTimeByFrame()
        assertTrue(compose.onAllNodesWithText("Not found").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithContentDescription("The photo", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun saysWhatIsNotRight() {
        item = DrawnItem(hasLabel = false)
        show()
        start()
        photograph("test-fail")
        waitFor("Not found")
        compose.onNodeWithText("Label").assertIsDisplayed()
        picture("06-not-right")
        isDark = true
        picture("06-not-right-dark")
        isDark = false
        hasOwnTheme = true
        picture("06-not-right-own-theme")
        hasOwnTheme = false
        textSize = 1.8f
        compose.onNodeWithText("Fixed, check again").performScrollTo()
        picture("06-not-right-large-text")
        compose.onNodeWithText("Fixed, check again").performClick()
        waitForState<CheckState.Aiming>()
    }

    @Test
    fun aPersonDecides() {
        canDecide = false
        show()
        start()
        photograph("test-review")
        waitFor("A person must look")
        picture("07-person-must-look")
        canDecide = true
        waitFor("Is it right?")
        picture("08-decision")
        mock.faults += Fault("decideTraceSightCheck", status = 503, times = 9)
        compose.onNodeWithText("It is right").performScrollTo().performClick()
        waitFor("Not saved, try again")
        picture("09-decision-not-saved")
        mock.faults.clear()
        compose.onNodeWithText("It is right").performScrollTo().performClick()
        waitFor("Saved as right")
        picture("10-decided")
    }

    @Test
    fun asksForABetterPhoto() {
        show()
        start()
        photograph("test-retake")
        waitFor("Line it up with the outline")
        picture("11-retake-line-up")
        compose.onNodeWithText("Take it again").performClick()
        waitForState<CheckState.Aiming> { it.isReady }
        item = DrawnItem(isBlurred = true)
        compose.onNodeWithContentDescription("Take the photo").performClick()
        waitFor("It is blurred")
        picture("12-retake-blur")
    }

    @Test
    fun keepsThePhotoWhenOffline() {
        show()
        start()
        waitForState<CheckState.Aiming> { it.isReady && it.outline != null }
        mock.isOffline = true
        compose.onNodeWithContentDescription("Take the photo").performClick()
        waitFor("The photo is saved on this phone")
        picture("13-offline")
        mock.isOffline = false
        compose.onNodeWithText("Try again").performClick()
        waitFor("Passed")
    }

    @Test
    fun saysHowManyPhotosWereDeleted() {
        runBlocking {
            val lastWeek = newClient(object : Clock { override fun now() = Clock.System.now() - 8.days })
            val limits = lastWeek.camera(Sight.PRODUCT)
            mock.isOffline = true
            repeat(2) { lastWeek.check(Sight.PRODUCT, (lastWeek.prepare(RawPhoto(item.jpeg()), limits) as Prepared.Ready).photo) }
            mock.isOffline = false
        }
        show()
        start()
        waitFor("2 unsent photos were deleted after 7 days")
        waitForState<CheckState.Aiming> { it.outline != null }
        picture("19-photos-deleted")
        compose.onNodeWithText("OK").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("unsent", substring = true).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun saysWhenTheCameraIsOffOrMissing() {
        camera.opening = CameraOpening.NoPermission
        show()
        start()
        waitFor("The camera is off")
        compose.onNodeWithText("Open settings").assertIsDisplayed()
        picture("14-camera-off")
        camera.opening = CameraOpening.NoCamera
        compose.onNodeWithText("Try again").performClick()
        waitFor("No camera here")
        assertTrue(compose.onAllNodesWithText("Open settings").fetchSemanticsNodes().isEmpty())
        picture("15-no-camera")
    }

    @Test
    fun saysWhenAProductIsNotReady() {
        show(Sight.NOT_READY)
        start()
        waitFor("This product is not ready yet")
        picture("16-not-ready")
        assertEquals(1, mock.calls.size)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w852dp-h393dp-land-xxhdpi")
    fun fitsAPhoneOnItsSide() {
        show()
        start()
        waitForState<CheckState.Aiming> { it.isLocked && it.outline != null }
        picture("17-guide-landscape")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
    fun fitsASmallPhoneWithLargeText() {
        textSize = 1.8f
        show()
        start()
        waitForState<CheckState.Aiming> { it.isLocked && it.outline != null }
        compose.onNodeWithContentDescription("Take the photo").assertIsDisplayed()
        picture("18-guide-small-large-text")
    }
}
