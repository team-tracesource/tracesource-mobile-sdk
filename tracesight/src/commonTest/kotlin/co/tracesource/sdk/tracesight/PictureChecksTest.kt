package co.tracesource.sdk.tracesight

import co.tracesource.sdk.tracesight.picture.Box
import co.tracesource.sdk.tracesight.picture.CameraLimits
import co.tracesource.sdk.tracesight.picture.Hint
import co.tracesource.sdk.tracesight.picture.LightAndFraming
import co.tracesource.sdk.tracesight.picture.Pixels
import co.tracesource.sdk.tracesight.picture.RetakeReason
import co.tracesource.sdk.tracesight.picture.cameraHint
import co.tracesource.sdk.tracesight.picture.lightAndFraming
import co.tracesource.sdk.tracesight.picture.sharpness
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// The same frames and numbers as Beaver's tests/unit/tracesight/camera.test.ts. Change both together.

private val GUIDE = Box(0.25, 0.25, 0.5, 0.5)
private val LIMITS = CameraLimits(
    blurMinVariance = 100.0, glareLevel = 250, glareMaxShare = 0.01, exposureMin = 25, exposureMax = 230,
    framingContrast = 25, framingMinMargin = 0.01, framingMinIou = 0.5, guide = GUIDE,
)
private val NO_GUIDE = LIMITS.copy(guide = null)

private fun paint(width: Int, height: Int, colour: (Int, Int) -> IntArray) = Pixels(
    ByteArray(width * height * 4).also { data ->
        for (y in 0 until height) for (x in 0 until width) {
            val at = (y * width + x) * 4
            colour(x, y).forEachIndexed { channel, value -> data[at + channel] = value.toByte() }
            data[at + 3] = ((x + y) % 256).toByte()
        }
    },
    width, height,
)
private fun grey(value: Int) = intArrayOf(value, value, value)
private fun inside(x: Int, y: Int, left: Int, top: Int, right: Int, bottom: Int) = x in left until right && y in top until bottom

/** Made by hivex's own capture.py on these same frames, as in Beaver's test. */
private class Golden(
    val name: String, val frame: Pixels, val mean: Double, val glare: Double, val box: List<Double>?, val sharpness: Double,
    val refused: RetakeReason?, val refusedWithoutGuide: RetakeReason?,
)

private val ENGINE = listOf(
    Golden(
        "a textured part",
        paint(80, 64) { x, y -> if (inside(x, y, 20, 16, 60, 50)) intArrayOf((90 + x * 7 + y * 3) % 160 + 60, (x * 5 + y * 11) % 120 + 90, (x * y) % 200) else intArrayOf(30, 34, 28) },
        60.9087265625, 0.0, listOf(0.25, 0.25, 0.75, 0.78125), 1746.0139504863523, null, null,
    ),
    Golden(
        "colour noise",
        paint(97, 71) { x, y -> intArrayOf((x * 37 + y * 91 + x * y) % 256, (x * 53 + y * 17 + x * x) % 256, (x * 11 + y * 29 + y * y) % 256) },
        127.33807521417162, 0.0001452011035283868, listOf(0.0, 0.0, 1.0, 1.0), 38308.54311808572, RetakeReason.Framing, RetakeReason.Framing,
    ),
    Golden(
        "an edge in two halves", paint(64, 64) { x, y -> grey(if (inside(x, y, 24, 20, 44, 40)) 120 else if (x < 32) 60 else 101) },
        83.95703125, 0.0, listOf(0.375, 0.3125, 0.6875, 0.625), 118.29864724245574, RetakeReason.Framing, null,
    ),
    Golden(
        "a speck and a thin row",
        paint(100, 80) { x, y -> grey(if (inside(x, y, 30, 20, 70, 60) || inside(x, y, 5, 1, 6, 3) || inside(x, y, 30, 70, 34, 71)) 200 else 90) },
        112.0825, 0.0, listOf(0.3, 0.25, 0.7, 0.8875), 612.5979090867519, null, null,
    ),
    Golden(
        "glare on the limit", paint(64, 80) { x, y -> grey(if (inside(x, y, 10, 10, 40, 30)) 249 + (x + y) % 3 else 100) },
        117.578125, 0.078125, listOf(0.15625, 0.125, 0.625, 0.375), 971.0971877584777, RetakeReason.Glare, RetakeReason.Glare,
    ),
    Golden(
        "contrast on the limit", paint(90, 64) { x, y -> grey(if (inside(x, y, 10, 10, 30, 30)) 127 else if (inside(x, y, 40, 20, 70, 50)) 128 else 102) },
        107.79861111111109, 0.0, listOf(0.4444444444444444, 0.3125, 0.7777777777777778, 0.78125), 49.97214076246334, RetakeReason.Framing, null,
    ),
    Golden(
        "a part on the margin", paint(100, 100) { x, y -> grey(if (inside(x, y, 1, 20, 99, 80)) 180 else 70) },
        134.68, 0.0, listOf(0.01, 0.2, 0.99, 0.8), 653.2546396657924, RetakeReason.Framing, null,
    ),
    Golden(
        "a part over the edge", paint(100, 64) { x, y -> grey(if (inside(x, y, 0, 20, 40, 50)) 180 else 70) },
        90.625, 0.0, listOf(0.0, 0.3125, 0.4, 0.78125), 438.1171823568137, RetakeReason.Framing, RetakeReason.Framing,
    ),
    Golden(
        "nothing there", paint(64, 64) { x, y -> grey(80 + (x + y) % 2) },
        80.5, 0.0, null, 15.999999999999545, RetakeReason.Framing, RetakeReason.Framing,
    ),
    Golden(
        "dark", paint(64, 64) { x, y -> grey(if (inside(x, y, 20, 20, 44, 44)) 60 else 10) },
        17.03125, 0.0, listOf(0.3125, 0.3125, 0.6875, 0.6875), 130.07284079084286, RetakeReason.Exposure, RetakeReason.Exposure,
    ),
    Golden(
        "bright", paint(64, 64) { x, y -> grey(if (inside(x, y, 20, 20, 44, 44)) 120 else 249) },
        230.859375, 0.0, listOf(0.3125, 0.3125, 0.6875, 0.6875), 865.816857440166, RetakeReason.Exposure, RetakeReason.Exposure,
    ),
)

class PictureChecksTest {
    @Test
    fun theSameNumbersAsTheEngine() = ENGINE.forEach { golden ->
        val measured = lightAndFraming(golden.frame, LIMITS)
        assertEquals(golden.mean, measured.mean, 5e-10, golden.name)
        assertEquals(golden.glare, measured.glare, golden.name)
        val corners = measured.box?.run { listOf(x, y, x + width, y + height) }
        assertEquals(golden.box == null, corners == null, golden.name)
        golden.box?.zip(corners!!)?.forEach { (expected, found) -> assertEquals(expected, found, 5e-13, golden.name) }
        assertTrue(abs(sharpness(golden.frame) / golden.sharpness - 1) < 1e-9, golden.name)
        assertEquals(golden.refused, cameraHint(measured, LIMITS)?.reason, golden.name)
        assertEquals(golden.refusedWithoutGuide, cameraHint(measured, NO_GUIDE)?.reason, golden.name)
    }

    private fun hint(mean: Double = 120.0, glare: Double = 0.0, box: Box? = GUIDE, limits: CameraLimits = LIMITS) =
        cameraHint(LightAndFraming(mean, glare, box), limits)

    @Test
    fun saysNothingWhenThePhotoWouldBeTaken() = assertNull(hint())

    @Test
    fun lightExactlyOnTheLimitsAndJustPast() {
        assertNull(hint(mean = 25.0))
        assertEquals(Hint.TooDark, hint(mean = 24.99))
        assertNull(hint(mean = 230.0))
        assertEquals(Hint.TooBright, hint(mean = 230.01))
    }

    @Test
    fun shineExactlyOnTheLimitAndJustPast() {
        assertNull(hint(glare = 0.01))
        assertEquals(Hint.Shine, hint(glare = 0.0101))
    }

    @Test
    fun whereToMove() = listOf(
        null to Hint.MoveCloser,
        Box(0.4, 0.4, 0.2, 0.2) to Hint.MoveCloser,
        Box(0.05, 0.05, 0.9, 0.9) to Hint.MoveBack,
        Box(0.0, 0.25, 0.5, 0.5) to Hint.MoveBack,
        Box(0.25, 0.5, 0.5, 0.5) to Hint.MoveBack,
        Box(0.02, 0.25, 0.5, 0.5) to Hint.MoveIntoFrame,
        Box(0.55, 0.3, 0.4, 0.4) to Hint.MoveIntoFrame,
    ).forEach { (box, expected) -> assertEquals(expected, hint(box = box), "$box") }

    @Test
    fun takesAPartThatOverlapsExactlyEnough() {
        assertNull(hint(box = Box(0.25, 0.25, 0.5, 0.25)))
        assertEquals(Hint.MoveCloser, hint(box = Box(0.25, 0.25, 0.5, 0.249)))
    }

    @Test
    fun takesAPartExactlyOnTheMarginOnEverySide() {
        assertNull(hint(box = Box(0.01, 0.01, 0.98, 0.98), limits = NO_GUIDE))
        assertEquals(Hint.MoveBack, hint(box = Box(0.02, 0.02, 0.971, 0.5), limits = NO_GUIDE))
    }

    @Test
    fun withoutAGuideOnlyAsksForAWholePart() {
        assertNull(hint(box = Box(0.4, 0.4, 0.1, 0.1), limits = NO_GUIDE))
        assertEquals(Hint.MoveCloser, hint(box = null, limits = NO_GUIDE))
    }

    @Test
    fun speaksOfLightFirstThenShineThenPlace() {
        assertEquals(RetakeReason.Exposure, hint(mean = 10.0, glare = 1.0, box = null)?.reason)
        assertEquals(RetakeReason.Glare, hint(glare = 1.0, box = null)?.reason)
    }
}
