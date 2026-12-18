package meshsurvey.core.analysis

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * How steady a position source is while you stand still: recent fixes drawn in metres east and north of one reference point,
 * with their scatter. A local flat-earth approximation, fine for a small cluster of fixes; it says how repeatable a source is,
 * not where the truth is. The reference is whatever point you chose, not ground truth.
 */
object PositionScatter {
    data class Point(val lat: Double, val lon: Double) {
        init { require(lat in -90.0..90.0 && lon in -180.0..180.0) }
    }

    /** One fix: where, when (wall clock ms, one clock for every source) and the accuracy the source reported, if any. */
    data class Sample(val point: Point, val atMs: Long, val accuracyM: Double? = null)

    data class Local(val east: Double, val north: Double) { val radius: Double get() = hypot(east, north) }

    /**
     * [fixes] relative to the reference, oldest first. [rms] is the scatter about the fixes' own centre (null under two
     * fixes); [offsetM] is how far the newest fix is from the reference; [spreadM] is the largest distance of a fix from the
     * fixes' centre, used to tell a standing source from a moving one. [ageMs] is null when there is no fix in the window.
     */
    data class Trace(val fixes: List<Local>, val rms: Double?, val offsetM: Double?, val spreadM: Double?, val ageMs: Long?, val accuracyM: Double?) {
        /** More than this far from their own centre and the fixes look like movement, not scatter. */
        val looksLikeMovement: Boolean get() = (spreadM ?: 0.0) > MOVING_SPREAD_M
    }

    const val MOVING_SPREAD_M = 60.0
    private const val METRE_PER_DEGREE = PI * 6_371_008.8 / 180

    /** Keeps the newest [max] samples with distinct timestamps, oldest first: a bounded local history. */
    fun bounded(history: List<Sample>, add: Sample, max: Int = 900): List<Sample> =
        if (history.any { it.atMs == add.atMs }) history else (history + add).sortedBy { it.atMs }.takeLast(max)

    fun scatter(origin: Point, readings: List<Sample>, nowMs: Long, seconds: Int): Trace {
        require(seconds in 1..3600)
        val window = readings.filter { it.atMs in (nowMs - seconds * 1000L + 1)..nowMs }.sortedBy { it.atMs }.distinctBy { it.atMs }
        val points = window.map {
            val d = (it.point.lon - origin.lon + 540) % 360 - 180   // the shorter way round the date line
            Local(d * METRE_PER_DEGREE * cos(origin.lat * PI / 180), (it.point.lat - origin.lat) * METRE_PER_DEGREE)
        }
        val cx = points.map { it.east }.average(); val cy = points.map { it.north }.average()
        val rms = if (points.size < 2) null else sqrt(points.map { (it.east - cx).pow(2) + (it.north - cy).pow(2) }.average())
        val spread = if (points.size < 2) null else points.maxOf { hypot(it.east - cx, it.north - cy) }
        val last = window.lastOrNull()
        return Trace(points, rms, points.lastOrNull()?.radius, spread, last?.let { nowMs - it.atMs },
            last?.accuracyM?.takeIf { it.isFinite() && it >= 0 })
    }

    /** Ring spacing for a plot whose outer ring must reach [extentM]: 1, 2 or 5 times a power of ten, four rings. */
    fun ringStep(extentM: Double): Double {
        val target = maxOf(extentM, 4.0) / 4
        var p = 1.0
        while (p * 10 <= target) p *= 10
        while (p > target) p /= 10
        return listOf(1.0, 2.0, 5.0, 10.0).map { it * p }.first { it >= target }
    }
}
