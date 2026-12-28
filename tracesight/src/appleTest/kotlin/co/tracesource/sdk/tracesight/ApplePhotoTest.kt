package co.tracesource.sdk.tracesight

import co.tracesource.sdk.tracesight.picture.PhotoSize
import co.tracesource.sdk.tracesight.picture.RawPhoto
import co.tracesource.sdk.tracesight.picture.readUpright
import kotlin.test.Test
import kotlin.test.assertTrue

/** A real Exif part that says "turn by 90 clockwise". */
private val TURNED = byteArrayOf(-1, 0xE1.toByte(), 0, 34) + "Exif".encodeToByteArray() + byteArrayOf(0, 0) +
    "MM".encodeToByteArray() + byteArrayOf(0, 42, 0, 0, 0, 8, 0, 1, 1, 18, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0)

class ApplePhotoTest {
    @Test
    fun readsTheTurnFromThePhoto() {
        val turned = GOOD_JPEG.copyOfRange(0, 2) + TURNED + GOOD_JPEG.copyOfRange(2, GOOD_JPEG.size)
        val size = PhotoSize(300, 400)
        val expected = readUpright(RawPhoto(GOOD_JPEG, turn = 90), size)!!.data.map { (it.toInt() and 0xFF) / 64 }
        val found = readUpright(RawPhoto(turned), size)!!.data.map { (it.toInt() and 0xFF) / 64 }
        // Scaling may round a line's edge another way.
        assertTrue(expected.indices.count { expected[it] != found[it] } < expected.size / 100)
    }
}
