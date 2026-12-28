package co.tracesource.sdk.tracesight.picture

import co.tracesource.sdk.InternalTraceSourceApi

/** A photo as the camera or gallery gave it. */
public class RawPhoto(
    public val bytes: ByteArray,
    /** Turn it clockwise by this much to stand upright. Null: read it from the photo. */
    public val turn: Int? = null,
)

/** Upright, cut to the middle and scaled to exactly [size]. Null when it cannot be read. */
@InternalTraceSourceApi
public expect fun readUpright(photo: RawPhoto, size: PhotoSize): Pixels?

/** [quality] from 1 to 100. */
@InternalTraceSourceApi
public expect fun writeJpeg(pixels: Pixels, quality: Int): ByteArray

private const val START = 0xD8
private const val END = 0xD9
private const val SCAN = 0xDA
private const val COMMENT = 0xFE

internal fun Int.isSideways() = this % 180 != 0

private fun ByteArray.at(index: Int) = this[index].toInt() and 0xFF

/**
 * The same picture without place, time, phone or comments, and without anything after its end.
 * Only what is needed to draw it stays. Null when it is not a whole JPEG.
 */
internal fun withoutMetadata(jpeg: ByteArray): ByteArray? {
    if (jpeg.size < 4 || jpeg.at(0) != 0xFF || jpeg.at(1) != START) return null
    val kept = ByteArray(jpeg.size)
    var size = 0
    fun keep(from: Int, to: Int) { jpeg.copyInto(kept, size, from, to); size += to - from }
    keep(0, 2)
    var at = 2
    while (at + 1 < jpeg.size) {
        if (jpeg.at(at) != 0xFF) return null
        val marker = jpeg.at(at + 1)
        if (marker == 0xFF) { at++; continue }
        if (marker == END) { keep(at, at + 2); return kept.copyOf(size) }
        if (at + 3 >= jpeg.size) return null
        val next = at + 2 + (jpeg.at(at + 2) shl 8) + jpeg.at(at + 3)
        if (next > jpeg.size) return null
        // E0 is the plain JFIF header and EE tells how colours are stored. The other APP parts can hold a place or a small copy.
        val isPrivate = marker == COMMENT || marker in 0xE1..0xEF && marker != 0xEE
        if (!isPrivate) keep(at, next)
        at = next
        if (marker == SCAN) {
            val start = at
            while (at + 1 < jpeg.size && !(jpeg.at(at) == 0xFF && jpeg.at(at + 1) != 0 && jpeg.at(at + 1) !in 0xD0..0xD7)) at++
            keep(start, at)
        }
    }
    return null
}
