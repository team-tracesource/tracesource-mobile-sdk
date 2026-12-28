package co.tracesource.sdk.tracesight

import co.tracesource.sdk.tracesight.picture.PhotoSize
import co.tracesource.sdk.tracesight.picture.RawPhoto
import co.tracesource.sdk.tracesight.picture.readUpright
import co.tracesource.sdk.tracesight.picture.withoutMetadata
import co.tracesource.sdk.tracesight.testing.DrawnItem
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val EXIF = 0xE1
private const val COMMENT = 0xFE

/** A made-up part with a place in it. */
private fun part(marker: Int, text: String) =
    byteArrayOf(-1, marker.toByte(), 0, (text.length + 2).toByte()) + text.encodeToByteArray()

private fun ByteArray.holds(text: String) = decodeToString().contains(text)

class JpegTest : PictureTest() {
    @Test
    fun takesOutThePlaceTheCommentAndWhatFollowsTheEnd() {
        val start = GOOD_JPEG.copyOfRange(0, 2)
        val rest = GOOD_JPEG.copyOfRange(2, GOOD_JPEG.size)
        val withPlace = start + part(EXIF, "GPS 59.33 18.07") + part(COMMENT, "by a person") + rest + "motion GPS".encodeToByteArray()
        val clean = assertNotNull(withoutMetadata(withPlace))
        assertTrue(!clean.holds("GPS") && !clean.holds("by a person"))
        assertContentEquals(withoutMetadata(GOOD_JPEG), clean)
        assertNotNull(readUpright(RawPhoto(clean, turn = 0), DrawnItem.SIZE))
    }

    @Test
    fun refusesWhatIsNotAWholeJpeg() {
        assertNull(withoutMetadata(ByteArray(0)))
        assertNull(withoutMetadata("not a photo".encodeToByteArray()))
        assertNull(withoutMetadata(GOOD_JPEG.copyOf(GOOD_JPEG.size / 2)))
    }

    /** The clips are high and the label is low, so a wrong turn or a mirror shows. */
    @Test
    fun turnsAndDrawsTheRightWayUp() {
        val good = assertNotNull(readUpright(RawPhoto(GOOD_JPEG, turn = 0), DrawnItem.SIZE))
        val expected = DrawnItem().draw(DrawnItem.SIZE)
        fun differenceTo(turn: Int) = readUpright(RawPhoto(GOOD_JPEG, turn), DrawnItem.SIZE)!!.let { found ->
            found.data.indices.step(37).sumOf { abs((found.data[it].toInt() and 0xFF) - (expected.data[it].toInt() and 0xFF)) } / (found.data.size / 37.0)
        }
        assertTrue(good.data.size == expected.data.size)
        assertTrue(differenceTo(0) < 2, "${differenceTo(0)}")
        assertTrue(differenceTo(180) > 2 * differenceTo(0), "${differenceTo(180)} and ${differenceTo(0)}")
    }

    @Test
    fun aBigPhotoIsReadSmallerButNeverTooSmall() {
        val phone = PhotoSize(4032, 3024)
        assertEquals(2, phone.shrinkFor(DrawnItem.SIZE))
        assertEquals(1, phone.turned(isSideways = true).shrinkFor(DrawnItem.SIZE))
        assertEquals(8, phone.shrinkFor(PhotoSize(480, 360)))
        assertEquals(1, phone.shrinkFor(phone))
        assertEquals(1, PhotoSize(640, 480).shrinkFor(DrawnItem.SIZE))
    }

    @Test
    fun aBigPhotoGivesTheSamePicture() {
        val big = PhotoSize(3200, 2400)
        val found = assertNotNull(readUpright(RawPhoto(DrawnItem().jpeg(big), turn = 0), PhotoSize(800, 600)))
        val expected = DrawnItem().draw(PhotoSize(800, 600))
        val difference = found.data.indices.sumOf { abs((found.data[it].toInt() and 0xFF) - (expected.data[it].toInt() and 0xFF)) } / found.data.size.toDouble()
        assertTrue(difference < 3, "$difference")
    }
}
