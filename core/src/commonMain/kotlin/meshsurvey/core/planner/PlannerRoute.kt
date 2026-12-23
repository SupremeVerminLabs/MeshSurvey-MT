package meshsurvey.core.planner

import meshsurvey.core.plan.LinkPlan
import meshsurvey.core.plan.RoutePoint
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * A route for the propagation planner, resampled into evenly spaced stations so the slider moves at a steady pace whatever the
 * source (a drawn line, a GPX track, a saved route, a ridgeline). Stations are along the great circle between the source points.
 */
class PlannerRoute private constructor(val lat: DoubleArray, val lon: DoubleArray, val distM: DoubleArray) {
    val size get() = lat.size
    val lengthM get() = distM.last()

    /** A place on the route: [index] is fractional (between stations), [headingDeg] the direction of travel there. */
    data class Pos(val lat: Double, val lon: Double, val distM: Double, val headingDeg: Double, val index: Double)

    /** The place a fraction [f] (0..1) of the way along the route. */
    fun at(f: Double): Pos = atDistance(f.coerceIn(0.0, 1.0) * lengthM)

    fun atDistance(m: Double): Pos {
        if (size == 1) return Pos(lat[0], lon[0], 0.0, 0.0, 0.0)
        val d = m.coerceIn(0.0, lengthM)
        // stations are evenly spaced, so the index is a division (the last one may be shorter)
        val step = distM[1]
        var i = min(size - 2, floor(d / step).toInt())
        while (i > 0 && distM[i] > d) i--
        while (i < size - 2 && distM[i + 1] < d) i++
        val seg = distM[i + 1] - distM[i]
        val t = if (seg <= 0) 0.0 else ((d - distM[i]) / seg).coerceIn(0.0, 1.0)
        val la = lat[i] + (lat[i + 1] - lat[i]) * t
        // across the antimeridian (179.99 to −179.99) go the short way, not through longitude 0
        var dLon = lon[i + 1] - lon[i]
        if (dLon > 180) dLon -= 360 else if (dLon < -180) dLon += 360
        var lo = lon[i] + dLon * t
        if (lo > 180) lo -= 360 else if (lo < -180) lo += 360
        return Pos(la, lo, d, LinkPlan.bearingDeg(lat[i], lon[i], lat[i + 1], lon[i + 1]), i + t)
    }

    /** Fraction along the route of the station nearest a point, and how far the point is from it (m). */
    fun nearest(la: Double, lo: Double): Pair<Double, Double> {
        var best = 0; var bd = Double.MAX_VALUE
        for (i in 0 until size) { val d = LinkPlan.distanceM(la, lo, lat[i], lon[i]); if (d < bd) { bd = d; best = i } }
        return (if (lengthM > 0) distM[best] / lengthM else 0.0) to bd
    }

    /** South, west, north, east. */
    fun box(): DoubleArray = doubleArrayOf(lat.min(), lon.min(), lat.max(), lon.max())

    companion object {
        /**
         * Stations about every [stepM] metres (made coarser so there are at most [maxStations]); null for fewer than two distinct
         * points. A single point (a parked radio) is allowed with [allowSingle].
         */
        fun of(points: List<RoutePoint>, stepM: Double = 25.0, maxStations: Int = 600, allowSingle: Boolean = false): PlannerRoute? {
            val pts = points.filter { it.lat in -85.0..85.0 && it.lon in -180.0..180.0 }
                .fold(ArrayList<RoutePoint>()) { acc, p -> if (acc.isEmpty() || LinkPlan.distanceM(acc.last().lat, acc.last().lon, p.lat, p.lon) > 0.5) acc += p; acc }
            if (pts.isEmpty()) return null
            if (pts.size == 1) return if (allowSingle) PlannerRoute(doubleArrayOf(pts[0].lat), doubleArrayOf(pts[0].lon), doubleArrayOf(0.0)) else null
            val cum = DoubleArray(pts.size)
            for (i in 1 until pts.size) cum[i] = cum[i - 1] + LinkPlan.distanceM(pts[i - 1].lat, pts[i - 1].lon, pts[i].lat, pts[i].lon)
            val total = cum.last()
            val step = max(stepM, total / (maxStations - 1))
            val n = max(2, ceil(total / step).toInt() + 1)
            val la = DoubleArray(n); val lo = DoubleArray(n); val dd = DoubleArray(n)
            var seg = 0
            for (k in 0 until n) {
                val d = min(total, k * step)
                while (seg < pts.size - 2 && cum[seg + 1] < d) seg++
                val len = cum[seg + 1] - cum[seg]
                val f = if (len <= 0) 0.0 else ((d - cum[seg]) / len).coerceIn(0.0, 1.0)
                val (a, b) = LinkPlan.pointAt(pts[seg].lat, pts[seg].lon, pts[seg + 1].lat, pts[seg + 1].lon, f)
                la[k] = a; lo[k] = b; dd[k] = d
            }
            return PlannerRoute(la, lo, dd)
        }
    }
}
