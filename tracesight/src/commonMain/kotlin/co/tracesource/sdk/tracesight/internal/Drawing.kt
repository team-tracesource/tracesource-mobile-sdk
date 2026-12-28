package co.tracesource.sdk.tracesight.internal

import co.tracesource.sdk.InternalTraceSourceApi
import co.tracesource.sdk.tracesight.picture.RetakeReason
import co.tracesource.sdk.tracesight.flow.SightProblem
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A place in a drawing, from 0 to 1. */
@InternalTraceSourceApi
public class Spot(public val x: Float, public val y: Float)

/** Thin line drawings, the same on both phones. Each part is one line through its spots. */
@InternalTraceSourceApi
public enum class Drawing(public val lines: List<List<Spot>>) {
    Tick(listOf(ring(), line(.33, .51, .45, .63, .68, .39))),
    Cross(listOf(ring(), line(.38, .38, .62, .62), line(.62, .38, .38, .62))),
    Person(listOf(ring(.5, .32, .15), arc(.5, .84, .3, 180, 360), line(.2, .84, .8, .84))),
    NoConnection(listOf(arc(.5, .74, .44, 225, 315), arc(.5, .74, .27, 225, 315), ring(.5, .74, .035), line(.16, .16, .84, .84))),
    Waiting(listOf(ring(), line(.5, .27, .5, .5, .65, .6))),
    NoCamera(listOf(
        line(.1, .32, .3, .32, .38, .2, .62, .2, .7, .32, .9, .32, .9, .78, .1, .78, .1, .32), ring(.5, .54, .14), line(.12, .08, .88, .92),
    )),
    Blur(listOf(frame(.12, .24, .52, .52), frame(.24, .24, .52, .52), frame(.36, .24, .52, .52))),
    Light(listOf(ring(.5, .5, .17)) + List(8) { ray(it * 45, .28, .4) }),
    Shine(listOf(frame(.12, .3, .76, .5), line(.26, .62, .42, .42), line(.4, .64, .56, .44), line(.74, .06, .74, .22), line(.66, .14, .82, .14))),
    Frame(CORNERS + listOf(frame(.5, .46, .5, .36))),
    LineUp(CORNERS + listOf(frame(.27, .32, .46, .36), line(.5, .02, .5, .2), line(.5, .8, .5, .98))),
}

@InternalTraceSourceApi
public val RetakeReason.drawing: Drawing
    get() = when (this) {
        RetakeReason.Blur -> Drawing.Blur
        RetakeReason.Exposure -> Drawing.Light
        RetakeReason.Glare -> Drawing.Shine
        RetakeReason.Framing -> Drawing.Frame
        RetakeReason.Alignment -> Drawing.LineUp
        RetakeReason.WrongSize, RetakeReason.Unreadable, RetakeReason.Other -> Drawing.Cross
    }

@InternalTraceSourceApi
public val SightProblem.drawing: Drawing
    get() = when (this) {
        SightProblem.Offline -> Drawing.NoConnection
        SightProblem.Busy, SightProblem.StillChecking, SightProblem.NotReady, SightProblem.Expired -> Drawing.Waiting
        else -> Drawing.Cross
    }

private val CORNERS get() = listOf(
    line(.1, .3, .1, .14, .26, .14), line(.74, .14, .9, .14, .9, .3), line(.9, .7, .9, .86, .74, .86), line(.26, .86, .1, .86, .1, .7),
)

private fun line(vararg xy: Double) = xy.toList().chunked(2) { (x, y) -> Spot(x.toFloat(), y.toFloat()) }
private fun frame(x: Double, y: Double, width: Double, height: Double) = line(x, y, x + width, y, x + width, y + height, x, y + height, x, y)
private fun ring(x: Double = .5, y: Double = .5, radius: Double = .42) = arc(x, y, radius, 0, 360)

/** Clockwise from the right, in degrees. */
private fun arc(x: Double, y: Double, radius: Double, from: Int, to: Int) = (from..to step 5).map { spot(x, y, radius, it) }
private fun ray(degrees: Int, from: Double, to: Double) = listOf(spot(.5, .5, from, degrees), spot(.5, .5, to, degrees))
private fun spot(x: Double, y: Double, radius: Double, degrees: Int) =
    Spot((x + radius * cos(degrees * PI / 180)).toFloat(), (y + radius * sin(degrees * PI / 180)).toFloat())
