package co.tracesource.sdk.tracesight

import co.tracesource.sdk.tracesight.picture.Hint
import co.tracesource.sdk.tracesight.picture.LiveHints
import co.tracesource.sdk.tracesight.picture.PhotoSize
import co.tracesource.sdk.tracesight.picture.PixelBox
import co.tracesource.sdk.tracesight.picture.movement
import co.tracesource.sdk.tracesight.picture.outlineOf
import co.tracesource.sdk.tracesight.testing.DrawnItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val LIVE = PhotoSize(240, 180)

class LivePictureTest {
    private fun frame(item: DrawnItem = DrawnItem()) = item.draw(LIVE)
    private fun moved(pixels: Double) = DrawnItem(right = pixels / LIVE.width)

    @Test
    fun measuresHowFarThePictureMoved() {
        assertEquals(0, movement(frame(), frame()))
        assertEquals(1, movement(frame(), frame(moved(1.0))))
        assertEquals(5, movement(frame(moved(5.0)), frame()))
        assertEquals(4, movement(frame(), frame(DrawnItem(down = 4.0 / LIVE.height))))
        assertEquals(0, movement(frame(), frame(DrawnItem(light = 0.8))), "A change of light is not a move")
    }

    @Test
    fun saysHoldSteadyOnlyInTheHand() {
        listOf(false to Hint.HoldSteady, true to null).forEach { (isFixed, expected) ->
            val hints = LiveHints(DrawnItem.LIMITS, isFixed)
            listOf(0.0, 6.0, 0.0, 6.0).forEach { hints.look(frame(moved(it))) }
            assertEquals(expected, hints.said)
        }
    }

    @Test
    fun changesOnlyWhenTwoLooksAgree() {
        val hints = LiveHints(DrawnItem.LIMITS, isFixed = true)
        val dark = frame(DrawnItem(light = 0.05))
        assertNull(hints.look(dark))
        assertEquals(Hint.TooDark, hints.look(dark))
        assertEquals(Hint.TooDark, hints.look(frame()))
        assertFalse(hints.isReady)
        assertNull(hints.look(frame()))
        assertTrue(hints.isReady)
    }

    @Test
    fun drawsTheGoodPhotoAsAFewLines() {
        val lines = outlineOf(frame()).lines
        assertTrue(lines.isNotEmpty())
        assertTrue(lines.sumOf { it.width * it.height } <= 0.05, "Only thin lines")
        assertTrue(lines.all { it.x >= 0.19 && it.x + it.width <= 0.81 }, "Nothing on the empty table")
    }

    @Test
    fun cutsTheSameMiddleForEveryPicture() {
        assertEquals(PixelBox(0, 0, 4000, 3000), PhotoSize(4000, 3000).middleFor(PhotoSize(1600, 1200)))
        assertEquals(PixelBox(0, 875, 3000, 2250), PhotoSize(3000, 4000).middleFor(PhotoSize(1600, 1200)))
        assertEquals(PhotoSize(240, 180), PhotoSize(1600, 1200).scaledTo(240))
        assertEquals(PhotoSize(2000, 100), PhotoSize(2000, 100).scaledTo(240))
    }
}
