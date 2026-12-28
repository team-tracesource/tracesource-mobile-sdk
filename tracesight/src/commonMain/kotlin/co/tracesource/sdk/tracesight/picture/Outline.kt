package co.tracesource.sdk.tracesight.picture

import kotlin.math.abs

/** The good photo as thin lines, to hold the item against. [lines] are flat boxes in shares of the photo. */
public class Outline internal constructor(public val lines: List<Box>)

/** Keeps the strongest edges only, so a busy photo does not become a grey sheet. */
private const val MOST_EDGE_SHARE = 0.05
private const val LEAST_EDGE = 24.0

internal fun outlineOf(photo: Pixels): Outline {
    val (width, height) = photo.size
    val edges = DoubleArray(width * height)
    for (y in 1 until height) for (x in 1 until width) {
        val at = (y * width + x) * 4
        val luma = photo.lumaAt(at)
        edges[y * width + x] = abs(luma - photo.lumaAt(at - 4)) + abs(luma - photo.lumaAt(at - width * 4))
    }
    val strongest = edges.sortedArrayDescending()[(edges.size * MOST_EDGE_SHARE).toInt()]
    val limit = maxOf(strongest, LEAST_EDGE)
    val lines = buildList {
        for (y in 0 until height) {
            var x = 0
            while (x < width) {
                val start = x
                while (x < width && edges[y * width + x] > limit) x++
                if (x > start) add(Box(start.toDouble() / width, y.toDouble() / height, (x - start).toDouble() / width, 1.0 / height))
                x++
            }
        }
    }
    return Outline(lines)
}
