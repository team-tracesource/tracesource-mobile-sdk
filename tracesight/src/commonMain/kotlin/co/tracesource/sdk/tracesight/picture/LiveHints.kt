package co.tracesource.sdk.tracesight.picture

import kotlin.math.abs

/** How many pixels the picture moved between two looks, along the side that moved most. It sees up to [MOST_SEEN]. */
internal fun movement(before: Pixels, now: Pixels): Int {
    if (before.size != now.size) return 0
    return maxOf(shift(columnsOf(before), columnsOf(now)), shift(rowsOf(before), rowsOf(now)))
}

private const val MOST_SEEN = 12

/** A move has to explain this much of the change, or it is only noise. */
private const val EXPLAINED = 0.7

private fun columnsOf(pixels: Pixels) = profile(pixels.width, pixels.height) { x, y -> pixels.lumaAt((y * pixels.width + x) * 4) }
private fun rowsOf(pixels: Pixels) = profile(pixels.height, pixels.width) { y, x -> pixels.lumaAt((y * pixels.width + x) * 4) }

/** The mean of each line across, without the overall light, so a cloud is not a move. */
private inline fun profile(length: Int, across: Int, lumaAt: (Int, Int) -> Double): DoubleArray {
    val means = DoubleArray(length) { at -> (0 until across).sumOf { lumaAt(at, it) } / across }
    val light = means.average()
    return DoubleArray(length) { means[it] - light }
}

private fun shift(before: DoubleArray, now: DoubleArray): Int {
    fun differenceAt(shift: Int) = (MOST_SEEN until now.size - MOST_SEEN).sumOf { abs(now[it] - before[it + shift]) }
    val best = (-MOST_SEEN..MOST_SEEN).minBy(::differenceAt)
    return if (differenceAt(best) < EXPLAINED * differenceAt(0)) abs(best) else 0
}

/** What to say while aiming. It changes only when two looks agree, or it flickers. */
internal class LiveHints(private val limits: CameraLimits, private val isFixed: Boolean) {
    private var before: Pixels? = null
    private var last: Hint? = null
    private var looks = 0

    var said: Hint? = null
        private set

    /** Two looks in a row found nothing to change. */
    val isReady get() = looks >= 2 && said == null && last == null

    fun look(frame: Pixels): Hint? {
        val now = cameraHint(lightAndFraming(frame, limits), limits) ?: steadyHint(frame)
        if (looks > 0 && now == last) said = now
        last = now
        before = frame
        looks++
        return said
    }

    private fun steadyHint(frame: Pixels): Hint? {
        val before = before
        return Hint.HoldSteady.takeIf { !isFixed && before != null && movement(before, frame) > MOST_MOVEMENT }
    }

    internal companion object {
        /** On a live frame, 240 pixels wide. Our own choice from drawn pictures, not a limit of the engine. */
        const val MOST_MOVEMENT = 2
    }
}
