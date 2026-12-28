package co.tracesource.sdk.tracesight.picture

import kotlin.math.min
import kotlin.math.roundToInt

/** RGBA, row by row, top left first. */
public class Pixels(public val data: ByteArray, public val width: Int, public val height: Int) {
    init {
        require(width >= MIN_SIDE && height >= MIN_SIDE) { "A picture is at least $MIN_SIDE pixels on each side" }
        require(data.size == width * height * 4) { "RGBA needs ${width * height * 4} bytes, not ${data.size}" }
    }

    public val size: PhotoSize get() = PhotoSize(width, height)

    // The order of the sum matters: it gives the engine's floats bit for bit, so a pixel on a limit falls the same way.
    internal fun lumaAt(at: Int): Double =
        (data[at].toInt() and 0xFF) * 0.299 + (data[at + 1].toInt() and 0xFF) * 0.587 + (data[at + 2].toInt() and 0xFF) * 0.114

    internal companion object {
        /** The smallest picture the engine takes. */
        const val MIN_SIDE = 64
    }
}

public data class PhotoSize(val width: Int, val height: Int) {
    /** The same shape, this wide. A shape too flat for that stays as it is. */
    public fun scaledTo(width: Int): PhotoSize {
        val height = (this.height * (width.toDouble() / this.width)).roundToInt()
        return if (height < Pixels.MIN_SIDE) this else PhotoSize(width, height)
    }

    /**
     * How many times smaller (1, 2, 4...) a picture of this size may be read when only [wanted] is needed. It stays at least
     * that sharp, and a 12-megapixel photo then takes a quarter of the memory.
     */
    internal fun shrinkFor(wanted: PhotoSize): Int {
        val middle = middleFor(wanted)
        return generateSequence(1) { it * 2 }.takeWhile { middle.width / it >= wanted.width && middle.height / it >= wanted.height }.lastOrNull() ?: 1
    }

    internal fun turned(isSideways: Boolean): PhotoSize = if (isSideways) PhotoSize(height, width) else this

    /** The middle of a picture of this size that has the [wanted] shape. Preview, live frames and photo all use it. */
    public fun middleFor(wanted: PhotoSize): PixelBox {
        val scale = min(width.toDouble() / wanted.width, height.toDouble() / wanted.height)
        val across = (wanted.width * scale).roundToInt().coerceIn(1, width)
        val down = (wanted.height * scale).roundToInt().coerceIn(1, height)
        return PixelBox((width - across) / 2, (height - down) / 2, across, down)
    }
}

public data class PixelBox(val x: Int, val y: Int, val width: Int, val height: Int)

/** A place in a picture, in shares of its width and height, from the top left. */
public data class Box(val x: Double, val y: Double, val width: Double, val height: Double)
