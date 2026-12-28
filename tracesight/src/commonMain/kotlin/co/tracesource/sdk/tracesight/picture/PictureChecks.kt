package co.tracesource.sdk.tracesight.picture

import co.tracesource.sdk.InternalTraceSourceApi
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

// A port of Beaver's app/utils/sightCamera.ts, with its tests. Change both together.

internal data class LightAndFraming(val mean: Double, val glare: Double, val box: Box?)

/** Why a photo cannot be used. The first four are measured here too; the server can answer any of them. */
public enum class RetakeReason { Exposure, Glare, Framing, Blur, Alignment, WrongSize, Unreadable, Other }

/** One thing to change now. */
public enum class Hint(public val reason: RetakeReason) {
    TooDark(RetakeReason.Exposure),
    TooBright(RetakeReason.Exposure),
    Shine(RetakeReason.Glare),
    MoveCloser(RetakeReason.Framing),
    MoveBack(RetakeReason.Framing),
    MoveIntoFrame(RetakeReason.Framing),

    /** Ours, not the engine's: a tip while aiming. It never stops a photo. */
    HoldSteady(RetakeReason.Blur),
}

/** A row or column is part of the box when it holds this share of the busiest one's pixels. */
private const val BOX_ROW_SHARE = 0.1

private fun edgeMedian(pixels: Pixels): Double {
    val (width, height) = pixels.size
    val edge = DoubleArray(2 * width + 2 * (height - 2))
    var next = 0
    fun add(x: Int, y: Int) { edge[next++] = pixels.lumaAt((y * width + x) * 4) }
    for (x in 0 until width) { add(x, 0); add(x, height - 1) }
    for (y in 1 until height - 1) { add(0, y); add(width - 1, y) }
    edge.sort()
    // A frame always has an even number of edge pixels.
    return (edge[edge.size / 2 - 1] + edge[edge.size / 2]) / 2
}

/** Where the item starts, and how far it goes, along one side. */
private fun spanOf(counts: IntArray): Pair<Double, Double> {
    val enough = BOX_ROW_SHARE * counts.max()
    val start = counts.indexOfFirst { it >= enough }.toDouble() / counts.size
    val end = (counts.indexOfLast { it >= enough } + 1).toDouble() / counts.size
    return start to end - start
}

private fun boxOf(columns: IntArray, rows: IntArray): Box? {
    if (rows.none { it > 0 }) return null
    val (x, width) = spanOf(columns)
    val (y, height) = spanOf(rows)
    return Box(x, y, width, height)
}

internal fun lightAndFraming(pixels: Pixels, limits: CameraLimits): LightAndFraming {
    val (width, height) = pixels.size
    val background = edgeMedian(pixels)
    val columns = IntArray(width)
    val rows = IntArray(height)
    var sum = 0.0
    var glaring = 0
    var at = 0
    for (y in 0 until height) for (x in 0 until width) {
        val luma = pixels.lumaAt(at)
        at += 4
        sum += luma
        if (luma >= limits.glareLevel) glaring++
        if (abs(luma - background) > limits.framingContrast) { columns[x]++; rows[y]++ }
    }
    val count = (width * height).toDouble()
    return LightAndFraming(sum / count, glaring / count, boxOf(columns, rows))
}

/** The variance of the Laplacian, holding three rows at a time. */
internal fun sharpness(pixels: Pixels): Double {
    val (width, height) = pixels.size
    fun fill(row: DoubleArray, y: Int) { for (x in 0 until width) row[x] = pixels.lumaAt((y * width + x) * 4) }
    var above = DoubleArray(width)
    var here = DoubleArray(width)
    var below = DoubleArray(width)
    fill(above, 0)
    fill(here, 1)
    var sum = 0.0
    var squares = 0.0
    for (y in 1 until height - 1) {
        fill(below, y + 1)
        for (x in 1 until width - 1) {
            val value = above[x] + below[x] + here[x - 1] + here[x + 1] - 4 * here[x]
            sum += value
            squares += value * value
        }
        val spare = above
        above = here
        here = below
        below = spare
    }
    val count = (width - 2).toDouble() * (height - 2)
    val mean = sum / count
    return squares / count - mean * mean
}

private class Corners(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val area get() = (right - left) * (bottom - top)
}

// A start plus a size can land a hair off the engine's own end; twelve places bring it back.
private fun endOf(start: Double, size: Double) = round((start + size) * 1e12) / 1e12
private fun cornersOf(box: Box) = Corners(box.x, box.y, endOf(box.x, box.width), endOf(box.y, box.height))

/** Intersection over union. */
private fun overlap(a: Corners, b: Corners): Double {
    val across = min(a.right, b.right) - max(a.left, b.left)
    val down = min(a.bottom, b.bottom) - max(a.top, b.top)
    val shared = max(0.0, across) * max(0.0, down)
    val union = a.area + b.area - shared
    return if (union > 0) shared / union else 0.0
}

private fun centredOn(box: Box, guide: Box) =
    box.copy(x = guide.x + (guide.width - box.width) / 2, y = guide.y + (guide.height - box.height) / 2)

private fun framingHint(box: Box?, limits: CameraLimits): Hint? {
    if (box == null) return Hint.MoveCloser
    val item = cornersOf(box)
    if (minOf(item.left, item.top, 1 - item.right, 1 - item.bottom) < limits.framingMinMargin) return Hint.MoveBack
    val guide = limits.guide ?: return null
    val outline = cornersOf(guide)
    if (overlap(item, outline) >= limits.framingMinIou) return null
    // Size is the trouble only when centring the item would not be enough.
    if (overlap(cornersOf(centredOn(box, guide)), outline) >= limits.framingMinIou) return Hint.MoveIntoFrame
    return if (item.area < outline.area) Hint.MoveCloser else Hint.MoveBack
}

/** What to change now, or null when the engine would take the photo as far as light and framing go. */
internal fun cameraHint(measured: LightAndFraming, limits: CameraLimits): Hint? = when {
    measured.mean < limits.exposureMin -> Hint.TooDark
    measured.mean > limits.exposureMax -> Hint.TooBright
    measured.glare > limits.glareMaxShare -> Hint.Shine
    else -> framingHint(measured.box, limits)
}

/** Why the engine would refuse this photo, or null. The same order as Beaver: light, shine, place, blur. */
@InternalTraceSourceApi
public fun retakeReason(photo: Pixels, limits: CameraLimits): RetakeReason? =
    cameraHint(lightAndFraming(photo, limits), limits)?.reason
        ?: RetakeReason.Blur.takeIf { sharpness(photo) < limits.blurMinVariance }
