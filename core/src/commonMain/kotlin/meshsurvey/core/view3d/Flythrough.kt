package meshsurvey.core.view3d

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Terrain flythrough: replays a recorded track as a camera moving along the route, with receptions appearing where and when they
 * were recorded. Long stops are shortened so a parked hour doesn't make an hour of nothing. Reads stored data only.
 */
object Flythrough {
    /** A track point in local metres. */
    class Point(val ms: Long, val x: Double, val y: Double)
    /** A reception at its recorded place; [snr] may be missing. */
    class Event(val ms: Long, val x: Double, val y: Double, val snr: Double?)
    /** Where the camera is: recorded time [ms], position, and the direction of travel in degrees from north. */
    data class Pose(val ms: Long, val x: Double, val y: Double, val headingDeg: Double)

    /** A gap between track points longer than this plays as [GAP_PLAYS_MS]. */
    const val LONG_GAP_MS = 60_000L
    const val GAP_PLAYS_MS = 2_000L

    /**
     * Playback time for each point: real time, except that any gap over [LONG_GAP_MS] counts as [GAP_PLAYS_MS]. The track must be
     * in time order; the first point is 0.
     */
    fun playTimes(track: List<Point>): LongArray {
        val out = LongArray(track.size)
        for (i in 1 until track.size) {
            val gap = (track[i].ms - track[i - 1].ms).coerceAtLeast(0)
            out[i] = out[i - 1] + if (gap > LONG_GAP_MS) GAP_PLAYS_MS else gap
        }
        return out
    }

    /** The pose at playback fraction [t] (0 = start, 1 = end); null with fewer than two points. */
    fun at(track: List<Point>, play: LongArray, t: Double): Pose? {
        if (track.size < 2) return null
        val total = play.last().coerceAtLeast(1)
        val target = (t.coerceIn(0.0, 1.0) * total)
        var k = play.indexOfFirst { it >= target }.let { if (it <= 0) 1 else it }
        if (k >= track.size) k = track.size - 1
        val a = track[k - 1]; val b = track[k]
        val span = (play[k] - play[k - 1]).toDouble()
        val u = if (span <= 0) 1.0 else ((target - play[k - 1]) / span).coerceIn(0.0, 1.0)
        val x = a.x + (b.x - a.x) * u; val y = a.y + (b.y - a.y) * u
        // Recorded time: real time between the two points, so receptions during a shortened stop still show at its end.
        val ms = a.ms + ((b.ms - a.ms) * u).toLong()
        return Pose(ms, x, y, heading(track, k, x, y))
    }

    /** Direction of travel near point [k]: towards the first later point at least [MIN_MOVE_M] away, else from the last earlier one. */
    fun heading(track: List<Point>, k: Int, x: Double, y: Double): Double {
        for (i in k until track.size) if (hypot(track[i].x - x, track[i].y - y) >= MIN_MOVE_M) return bearing(x, y, track[i].x, track[i].y)
        for (i in k - 1 downTo 0) if (hypot(x - track[i].x, y - track[i].y) >= MIN_MOVE_M) return bearing(track[i].x, track[i].y, x, y)
        return 0.0
    }
    const val MIN_MOVE_M = 15.0

    /** Degrees from north, clockwise, 0 until 360. */
    fun bearing(x0: Double, y0: Double, x1: Double, y1: Double): Double =
        ((atan2(x1 - x0, y1 - y0) * 180 / PI) + 360) % 360

    /** Receptions recorded at or before [ms]: the ones on screen at that moment. */
    fun shown(events: List<Event>, ms: Long): List<Event> = events.filter { it.ms <= ms }

    /** The camera for a pose: just behind and above, looking along the route. Keeps the user's height setting. */
    fun camera(pose: Pose, base: Orbit): Orbit =
        base.copy(yawDeg = pose.headingDeg, pitchDeg = 26.0, distance = 0.9, lookX = pose.x, lookY = pose.y)

    /** Turns [from] toward [to] by [f] of the way, the short way round. For smoothing the camera between frames. */
    fun ease(from: Double, to: Double, f: Double): Double {
        val d = ((to - from + 540) % 360) - 180
        return (from + d * f + 360) % 360
    }
}
