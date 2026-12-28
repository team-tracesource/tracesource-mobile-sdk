package co.tracesource.sdk.tracesight.testing

import co.tracesource.sdk.tracesight.picture.Box
import co.tracesource.sdk.tracesight.picture.CameraLimits
import co.tracesource.sdk.tracesight.picture.PhotoSize
import co.tracesource.sdk.tracesight.picture.Pixels
import co.tracesource.sdk.tracesight.picture.writeJpeg
import kotlin.math.abs
import kotlin.math.hypot

/** A plain box in thin lines, standing in for an item. It says nothing about real photos. */
public data class DrawnItem(
    /** How far it is from its place, in shares of the photo. */
    val right: Double = 0.0,
    val down: Double = 0.0,
    /** 1 is normal light. */
    val light: Double = 1.0,
    val hasShine: Boolean = false,
    val hasLabel: Boolean = true,
    /** Soft, as when the phone moves. */
    val isBlurred: Boolean = false,
) {
    public fun draw(size: PhotoSize): Pixels {
        val data = ByteArray(size.width * size.height * 4)
        var at = 0
        for (y in 0 until size.height) for (x in 0 until size.width) {
            val ink = inkAt((x + 0.5) / size.width - right, (y + 0.5) / size.height - down)
            val value = (ink * light).toInt().coerceIn(0, 255).toByte()
            repeat(3) { data[at + it] = value }
            data[at + 3] = -1
            at += 4
        }
        return Pixels(if (isBlurred) soften(data, size) else data, size.width, size.height)
    }

    /** As a camera would give it. */
    public fun jpeg(size: PhotoSize = SIZE): ByteArray = writeJpeg(draw(size), quality = 92)

    private fun inkAt(x: Double, y: Double): Int = when {
        hasShine && hypot(x - 0.5, y - 0.5) < 0.12 -> SHINE
        !BODY.holds(x, y) -> TABLE
        onEdge(BODY, x, y) || onLine(LID_LINE, y) -> LINE
        onEdge(LEFT_CLIP, x, y) || onEdge(RIGHT_CLIP, x, y) || onEdge(LID, x, y) -> LINE
        hasLabel && onEdge(LABEL, x, y) -> LINE
        hasLabel && LABEL.holds(x, y) && WRITING.any { abs(y - it) < THIN / 2 } && x in 0.43..0.57 -> LINE
        else -> PAPER
    }

    private fun Box.holds(px: Double, py: Double) = px in x..x + width && py in y..y + height
    private fun onLine(line: Double, y: Double) = abs(y - line) < THIN / 2
    private fun onEdge(box: Box, x: Double, y: Double) = box.holds(x, y) &&
        minOf((x - box.x) * WIDE, (box.x + box.width - x) * WIDE, y - box.y, box.y + box.height - y) < THIN

    /** Three passes along each side; close enough to a soft photo. */
    private fun soften(data: ByteArray, size: PhotoSize): ByteArray {
        val reach = maxOf(2, size.width / 100)
        var from = data
        repeat(2) { from = pass(from, size, 4, reach); from = pass(from, size, size.width * 4, reach) }
        return from
    }

    private fun pass(from: ByteArray, size: PhotoSize, step: Int, reach: Int) = ByteArray(from.size) { at ->
        if (at % 4 == 3) -1 else {
            var sum = 0
            for (offset in -reach..reach) {
                val near = at + offset * step
                val isInside = near in from.indices && (step != 4 || near / (size.width * 4) == at / (size.width * 4))
                sum += from[if (isInside) near else at].toInt() and 0xFF
            }
            (sum / (2 * reach + 1)).toByte()
        }
    }

    public companion object {
        private const val TABLE = 205
        private const val PAPER = 242
        private const val LINE = 70
        private const val SHINE = 255
        private const val THIN = 0.005

        /** The photo is 4 to 3, so lines look the same both ways. */
        private const val WIDE = 4.0 / 3
        private const val LID_LINE = 0.36
        private val WRITING = listOf(0.60, 0.64)

        public val BODY: Box = Box(0.2, 0.18, 0.6, 0.64)
        public val LID: Box = Box(0.42, 0.24, 0.16, 0.06)
        public val LABEL: Box = Box(0.4, 0.54, 0.2, 0.16)
        public val LEFT_CLIP: Box = Box(0.26, 0.31, 0.06, 0.12)
        public val RIGHT_CLIP: Box = Box(0.68, 0.31, 0.06, 0.12)

        public val SIZE: PhotoSize = PhotoSize(1600, 1200)

        /** The example limits in openapi/tracesight.yaml, with an outline for this item. */
        public val LIMITS: CameraLimits = CameraLimits(
            blurMinVariance = 100.0, glareLevel = 250, glareMaxShare = 0.01, exposureMin = 25, exposureMax = 230,
            framingContrast = 25, framingMinMargin = 0.01, framingMinIou = 0.5, guide = BODY,
        )
    }
}
