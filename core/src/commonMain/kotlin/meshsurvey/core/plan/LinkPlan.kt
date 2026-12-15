package meshsurvey.core.plan

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * "Plan a link" (toolkit section 5): the ground between two points you choose, with the straight path between the antenna
 * tops and the first Fresnel zone, from terrain on this device. Offline, sends nothing. The path follows the great circle;
 * curvature is the declared k (4/3 by default), applied once. Line-of-sight clearance and 60 % Fresnel clearance are
 * reported separately. Any point without terrain makes the profile incomplete, and an incomplete profile is never "clear".
 * Trees, buildings, weather and the terrain's resolution are outside the model; the screen says so.
 */
object LinkPlan {
    const val MAX_DISTANCE_M = 200_000.0
    const val MAX_POINTS = 4000

    /** One end: where it is and where that position came from ("your GPS", "saved site S2", "typed", ...). */
    data class End(val label: String, val lat: Double, val lon: Double, val source: String)

    data class Request(
        val a: End, val b: End,
        /** Antenna height above the ground at each end, metres. */
        val heightAM: Double, val heightBM: Double,
        val freqMHz: Double,
        val k: Double = Clearance.STANDARD_K,
    ) {
        fun problems(): List<String> = buildList {
            listOf(a, b).forEach { e -> if (e.lat !in -85.0..85.0 || e.lon !in -180.0..180.0) add("${e.label}: the position is not valid") }
            if (isEmpty()) {
                val d = distanceM(a.lat, a.lon, b.lat, b.lon)
                if (d < 20) add("The two ends are the same place")
                if (d > MAX_DISTANCE_M) add("The ends are ${(d / 1000).roundToInt()} km apart; this planner stops at ${(MAX_DISTANCE_M / 1000).toInt()} km")
            }
            if (heightAM !in 0.0..300.0 || heightBM !in 0.0..300.0) add("Antenna heights must be 0 to 300 m above the ground")
            if (freqMHz !in 30.0..6_000.0) add("Frequency must be 30 to 6000 MHz")
            if (k !in 0.5..10.0) add("The earth factor k must be 0.5 to 10")
        }
    }

    data class Result(
        val request: Request,
        val distanceM: Double,
        /** True bearing from A to B, degrees. */
        val bearingDeg: Double,
        /** Terrain at evenly spaced points from A to B, both ends included; null = no terrain there. */
        val profile: List<Double?>,
        val unknownPoints: Int,
        val clearance: Clearance.Result,
        /** Drawing data; null while the profile is incomplete. */
        val chart: Clearance.Chart?,
        /** Smallest line-of-sight clearance and where (metres from A); NaN while incomplete. */
        val minClearM: Double, val minClearAtM: Double,
        /** Smallest 60 % Fresnel margin and where (metres from A); NaN while incomplete. */
        val minMarginM: Double, val minMarginAtM: Double,
    ) {
        val complete get() = unknownPoints == 0
    }

    private const val R = Clearance.EARTH_RADIUS_M
    private fun rad(d: Double) = d * PI / 180
    private fun deg(r: Double) = r * 180 / PI

    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = rad(lat2 - lat1); val dLon = rad(lon2 - lon1)
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(rad(lat1)) * cos(rad(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * R * asin(min(1.0, sqrt(h)))
    }

    fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val y = sin(rad(lon2 - lon1)) * cos(rad(lat2))
        val x = cos(rad(lat1)) * sin(rad(lat2)) - sin(rad(lat1)) * cos(rad(lat2)) * cos(rad(lon2 - lon1))
        return (deg(atan2(y, x)) + 360) % 360
    }

    /** The point a fraction [f] of the way along the great circle from 1 to 2. */
    fun pointAt(lat1: Double, lon1: Double, lat2: Double, lon2: Double, f: Double): Pair<Double, Double> {
        val d = distanceM(lat1, lon1, lat2, lon2) / R
        if (d < 1e-12) return lat1 to lon1
        val a = sin((1 - f) * d) / sin(d); val b = sin(f * d) / sin(d)
        val x = a * cos(rad(lat1)) * cos(rad(lon1)) + b * cos(rad(lat2)) * cos(rad(lon2))
        val y = a * cos(rad(lat1)) * sin(rad(lon1)) + b * cos(rad(lat2)) * sin(rad(lon2))
        val z = a * sin(rad(lat1)) + b * sin(rad(lat2))
        return deg(atan2(z, sqrt(x * x + y * y))) to deg(atan2(y, x))
    }

    /** Terrain tiles the path crosses, A to B, in order, each once. */
    fun tilesFor(req: Request): List<Pair<Int, Int>> {
        val d = distanceM(req.a.lat, req.a.lon, req.b.lat, req.b.lon)
        val steps = max(2, ceil(d / 2_000.0).toInt())
        val out = LinkedHashSet<Pair<Int, Int>>()
        for (i in 0..steps) {
            val (la, lo) = pointAt(req.a.lat, req.a.lon, req.b.lat, req.b.lon, i.toDouble() / steps)
            out += meshsurvey.core.predict.Terrain.tilesFor(la, lo, 1_500.0)
        }
        return out.toList()
    }

    /** Sample count for a path: about every [stepM] (half the terrain spacing), at least 3, at most [MAX_POINTS]. */
    fun pointsFor(distanceM: Double, stepM: Double): Int = min(MAX_POINTS, max(3, ceil(distanceM / max(1.0, stepM)).toInt() + 1))

    /** Reads the terrain along the path once, then works out the clearances. [stepM] defaults to half of 1 arc-second. */
    fun run(req: Request, elev: Elevation, stepM: Double = 15.0): Result {
        require(req.problems().isEmpty()) { req.problems().joinToString("; ") }
        val d = distanceM(req.a.lat, req.a.lon, req.b.lat, req.b.lon)
        val n = pointsFor(d, stepM)
        val prof = List(n) { i -> val (la, lo) = pointAt(req.a.lat, req.a.lon, req.b.lat, req.b.lon, i.toDouble() / (n - 1)); elev.at(la, lo) }
        return evaluate(req, d, prof)
    }

    /** Same path and terrain with other heights, frequency or k: no terrain is read again. */
    fun withRequest(r: Result, req: Request): Result {
        require(req.a == r.request.a && req.b == r.request.b) { "the ends changed: run again" }
        require(req.problems().isEmpty()) { req.problems().joinToString("; ") }
        return evaluate(req, r.distanceM, r.profile)
    }

    private fun evaluate(req: Request, d: Double, prof: List<Double?>): Result {
        val unknown = prof.count { it == null || !it.isFinite() }
        val cl = Clearance.analyze(prof, d, req.freqMHz, req.heightAM, req.heightBM, req.k)
        val bearing = bearingDeg(req.a.lat, req.a.lon, req.b.lat, req.b.lon)
        if (unknown > 0) return Result(req, d, bearing, prof, unknown, cl, null, Double.NaN, Double.NaN, Double.NaN, Double.NaN)
        val g = prof.map { it!! }
        val n = g.size - 1
        var minC = Double.POSITIVE_INFINITY; var atC = Double.NaN; var minM = Double.POSITIVE_INFINITY; var atM = Double.NaN
        for (i in 1 until n) {
            val (c, m) = at(g, i, d, req)
            if (c < minC) { minC = c; atC = d * i / n }
            if (m < minM) { minM = m; atM = d * i / n }
        }
        return Result(req, d, bearing, prof, 0, cl, Clearance.chart(prof, d, req.freqMHz, req.heightAM, req.heightBM, req.k),
            minC, atC, minM, atM)
    }

    /** Line-of-sight clearance and 60 % Fresnel margin at inner point [i]. */
    private fun at(g: List<Double>, i: Int, d: Double, req: Request): Pair<Double, Double> {
        val n = g.size - 1
        val d1 = d * i / n; val d2 = d - d1
        val a = g.first() + req.heightAM; val b = g.last() + req.heightBM
        val clear = a + (b - a) * i / n - (g[i] + Clearance.earthBulge(d1, d2, req.k))
        return clear to clear - 0.6 * Clearance.fresnelRadius(d1, d2, req.freqMHz)
    }

    /** What the crosshair shows at a fraction [f] of the way from A to B. Clearances are null at the ends and where unknown. */
    data class Readout(val fromAM: Double, val groundM: Double?, val clearM: Double?, val marginM: Double?)

    fun readout(r: Result, f: Double): Readout {
        val n = r.profile.size - 1
        val i = (f.coerceIn(0.0, 1.0) * n).roundToInt()
        val ground = r.profile[i]
        val inner = i in 1 until n
        val (c, m) = if (inner && r.complete) at(r.profile.map { it!! }, i, r.distanceM, r.request) else null to null
        return Readout(r.distanceM * i / n, ground, c, m)
    }

    /** A distance along the path in words: metres under 1 km, then km. */
    fun distText(m: Double): String = when {
        m < 1_000 -> "${(m / 10).roundToInt() * 10} m"
        m < 10_000 -> "${(m / 100).roundToInt() / 10.0} km"
        else -> "${(m / 1000).roundToInt()} km"
    }

    /** The answer in plain words: line of sight, then the 60 % Fresnel zone. Never "clear" while incomplete. */
    fun verdict(r: Result): List<String> {
        fun mm(m: Double) = "${kotlin.math.abs(m).roundToInt()} m"
        if (!r.complete) return listOf(
            "Incomplete profile: ${r.unknownPoints} of ${r.profile.size} points along the path have no terrain on this device, so nothing is " +
                "called clear. Get the missing tiles in Tools > Coverage prediction.")
        val los = if (r.minClearM > 0) "The straight line between the antennas clears the ground by ${mm(r.minClearM)} at its closest, ${distText(r.minClearAtM)} from ${r.request.a.label}."
            else "The ground blocks the straight line by ${mm(r.minClearM)}, ${distText(r.minClearAtM)} from ${r.request.a.label}."
        val fz = if (r.minMarginM >= 0) "60 % of the first Fresnel zone is clear too, with ${mm(r.minMarginM)} to spare."
            else if (r.minClearM > 0) "But 60 % of the first Fresnel zone is not clear: the ground comes ${mm(r.minMarginM)} into it, ${distText(r.minMarginAtM)} from " +
                "${r.request.a.label}. Expect a weaker signal than open ground would give; taller antennas help."
            else "With the line blocked, the Fresnel zone is blocked too."
        return listOf(los, fz)
    }
}
