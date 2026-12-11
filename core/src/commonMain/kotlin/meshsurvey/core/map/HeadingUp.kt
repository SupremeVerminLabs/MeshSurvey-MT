package meshsurvey.core.map

import meshsurvey.core.model.Fix
import meshsurvey.core.util.Geo
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Chooses which way a heading-up map faces.
 *
 * - Moving (about walking pace or faster, over more ground than the GPS error): the direction of travel worked out from
 *   successive position fixes. A phone's compass is unreliable inside a car, and the direction of travel is what a driver
 *   wants at the top of the screen.
 * - Stopped: the direction of travel is kept for [holdCourseMs] (a red light, a short pause), then the compass takes over
 *   where the device has one (the phone), so the map turns as you turn on the spot.
 * - No compass (Windows) and not moving: the last heading stays, so the map does not snap back to north.
 *
 * All times are the engine's monotonic clock in milliseconds.
 */
class HeadingUp(
    /** Least ground covered before a direction of travel is worked out, in metres (never less than 1.5 × the GPS error). */
    private val minMoveM: Double = 8.0,
    /** Slower than this (about 3.4 mph) counts as standing still: GPS wander would otherwise spin the map. */
    private val minSpeedMps: Double = 1.5,
    /** Fixes worse than this are ignored for the direction of travel. */
    private val maxAccuracyM: Double = 30.0,
    /** How long the direction of travel is kept after the last movement. */
    private val holdCourseMs: Long = 10_000,
    /** A compass reading older than this is not used. */
    private val compassMaxAgeMs: Long = 3_000,
) {
    enum class Source { COURSE, COMPASS, LAST, NONE }

    private var anchor: Fix? = null
    private var course: Double? = null
    private var courseMs = Long.MIN_VALUE
    private var compass: Double? = null
    private var compassMs = Long.MIN_VALUE
    private var last: Double? = null

    /** Where [current] got its answer the last time it was asked. */
    var source = Source.NONE
        private set

    fun onFix(f: Fix) {
        val acc = f.accuracyM ?: 10.0
        if (acc > maxAccuracyM || !Geo.validLatLon(f.lat, f.lon)) return
        val a = anchor
        if (a == null || f.monotonicMs <= a.monotonicMs) { anchor = f; return }
        val d = Geo.distanceM(a.lat, a.lon, f.lat, f.lon)
        val need = max(minMoveM, 1.5 * max(acc, a.accuracyM ?: 10.0))
        val dtS = (f.monotonicMs - a.monotonicMs) / 1000.0
        when {
            d >= need -> {
                if (d / dtS >= minSpeedMps) {
                    val b = Geo.bearingDeg(a.lat, a.lon, f.lat, f.lon)
                    course = course?.let { blend(it, b, 0.6) } ?: b
                    courseMs = f.monotonicMs
                }
                anchor = f
            }
            // standing still: move the starting point up now and then, so slow GPS drift never adds up to a "direction"
            dtS > 20 -> anchor = f
        }
    }

    /** A compass reading, degrees from true north. */
    fun onCompass(deg: Double, nowMs: Long) {
        compass = norm(deg); compassMs = nowMs
    }

    /** The heading to put at the top of the map now, or null when nothing is known yet (the map stays north up). */
    fun current(nowMs: Long): Double? {
        val c = course
        val h: Double?
        when {
            c != null && nowMs - courseMs <= holdCourseMs -> { h = c; source = Source.COURSE }
            compass != null && nowMs - compassMs <= compassMaxAgeMs -> { h = compass; source = Source.COMPASS }
            last != null -> { h = last; source = Source.LAST }
            else -> { h = null; source = Source.NONE }
        }
        if (h != null) last = h
        return h
    }

    companion object {
        fun norm(deg: Double) = ((deg % 360.0) + 360.0) % 360.0
        /** Smallest angle between two headings, 0..180. */
        fun diff(a: Double, b: Double) = abs(((b - a) % 360.0 + 540.0) % 360.0 - 180.0)
        /** Moves heading [a] towards [b] by [w] (0..1) the short way round (350° and 10° blend through 0°, not 180°). */
        fun blend(a: Double, b: Double, w: Double): Double {
            val d = ((b - a) % 360.0 + 540.0) % 360.0 - 180.0
            return norm(a + w * d)
        }
    }
}

/**
 * Turning the map: the map is drawn in a north-up "frame" that is rotated by -bearing about the screen centre, so the heading
 * points up. The frame is a square as wide as the screen's diagonal, so the turned picture still fills every corner.
 */
object MapTurn {
    /** Side of the drawing frame in pixels (the screen size itself when the map is north up). */
    fun frameSize(w: Float, h: Float, bearingDeg: Double): Pair<Float, Float> =
        if (bearingDeg == 0.0) w to h else ceil(sqrt(w * w + h * h)).let { it to it }

    /**
     * A screen vector (a drag, or a point relative to the screen centre) as the same vector in the north-up frame.
     * The screen shows the frame turned by -bearing, so this turns it back by +bearing.
     */
    fun toFrame(dx: Double, dy: Double, bearingDeg: Double): Pair<Double, Double> {
        if (bearingDeg == 0.0) return dx to dy
        val r = bearingDeg * PI / 180
        val c = cos(r); val s = sin(r)
        return (dx * c - dy * s) to (dx * s + dy * c)
    }

    /** The other way: a frame vector as it appears on the screen. */
    fun toScreen(dx: Double, dy: Double, bearingDeg: Double): Pair<Double, Double> = toFrame(dx, dy, -bearingDeg)

    /** Direction of the heading [deg] as a unit vector in the north-up frame (x east, y down the screen). */
    fun headingVector(deg: Double): Pair<Double, Double> = sin(deg * PI / 180) to -cos(deg * PI / 180)
}
