package meshsurvey.core.planner

import meshsurvey.core.plan.Elevation
import meshsurvey.core.plan.RoutePoint
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin

/**
 * Ridgeline optimisation (spec 7): candidate repeater spots along a ridgeline or inside an area, each scored on predicted coverage,
 * links to existing repeaters, coverage of chosen destinations, redundancy, how open the horizon is and (optionally) sun exposure.
 * Every figure is a terrain-model estimate.
 */
object RidgeOptimizer {
    data class Weights(val coverage: Double = 0.35, val repeaters: Double = 0.2, val destinations: Double = 0.2, val redundancy: Double = 0.1,
                       val openness: Double = 0.15, val solar: Double = 0.0)

    class Candidate(
        val lat: Double, val lon: Double, val groundM: Double,
        /** Predicted area at 0 dB margin or better for a handheld, km². */
        val areaKm2: Double,
        /** Existing repeaters predicted reachable, and how many destinations are covered. */
        val repeaters: Int, val destinations: Int,
        /** Mean terrain horizon angle all round, degrees (lower = more open). */
        val horizonDeg: Double,
        /** Share of the southern sky (east-south-east to west-south-west, above 15°) not hidden by terrain, 0..1. */
        val solar: Double,
        /** 0..1, higher is better. */
        val score: Double,
    )

    /** Candidates every [spacingM] along a line (a ridgeline or route), inside the planner area. */
    fun alongLine(g: AreaGrid, line: List<RoutePoint>, spacingM: Double, max: Int = 80): List<Pair<Double, Double>> {
        val r = PlannerRoute.of(line, stepM = spacingM, maxStations = max) ?: return emptyList()
        return (0 until r.size).map { r.lat[it] to r.lon[it] }.filter { (la, lo) -> g.knownAt(g.frame.x(lo), g.frame.y(la)) }
    }

    /** Candidates on a regular grid inside a polygon (lat/lon ring), at most about [max]. */
    fun insideArea(g: AreaGrid, ring: List<RoutePoint>, max: Int = 100): List<Pair<Double, Double>> {
        if (ring.size < 3) return emptyList()
        val xs = ring.map { g.frame.x(it.lon) }; val ys = ring.map { g.frame.y(it.lat) }
        val minX = xs.min(); val maxX = xs.max(); val minY = ys.min(); val maxY = ys.max()
        fun inside(x: Double, y: Double): Boolean {
            var c = false; var j = ring.size - 1
            for (i in ring.indices) {
                if ((ys[i] > y) != (ys[j] > y) && x < (xs[j] - xs[i]) * (y - ys[i]) / (ys[j] - ys[i]) + xs[i]) c = !c
                j = i
            }
            return c
        }
        var step = max(g.step, kotlin.math.sqrt((maxX - minX) * (maxY - minY) / max.coerceAtLeast(1)))
        while (true) {
            val out = ArrayList<Pair<Double, Double>>()
            var y = minY + step / 2
            while (y < maxY) {
                var x = minX + step / 2
                while (x < maxX) { if (inside(x, y) && g.knownAt(x, y)) out += g.frame.lat(y) to g.frame.lon(x); x += step }
                y += step
            }
            if (out.size <= max) return out
            step *= 1.2
        }
    }

    fun horizonDeg(g: AreaGrid, x: Double, y: Double, hM: Double, azimuths: IntRange = 0 until 360, every: Int = 15): Double {
        val z0 = g.at(x, y) + hM
        var sum = 0.0; var cnt = 0
        for (az in azimuths step every) sum += horizonAt(g, x, y, z0, az.toDouble()).also { cnt++ }
        return if (cnt == 0) 0.0 else sum / cnt
    }

    private fun horizonAt(g: AreaGrid, x: Double, y: Double, z0: Double, azDeg: Double): Double {
        val a = azDeg * PI / 180
        var best = -90.0
        var d = g.step
        while (true) {
            val px = x + sin(a) * d; val py = y + cos(a) * d
            if (!g.inside(px, py)) break
            val e = atan2(g.at(px, py) - PlannerMath.drop(d) - z0, d) * 180 / PI
            if (e > best) best = e
            d += g.step
        }
        return max(best, 0.0)
    }

    /**
     * Scores [spots]. The candidate repeater uses [radio] (its antenna height is the mast); coverage is for a handheld listener.
     * [existing] are repeaters already there, [destinations] places that should be covered (both may be empty).
     */
    fun run(g: AreaGrid, spots: List<Pair<Double, Double>>, radio: PlannerRadio, existing: List<PlannerTarget>, destinations: List<PlannerTarget>,
            elev: Elevation, w: Weights = Weights(), isCancelled: () -> Boolean = { false }): List<Candidate>? {
        class Raw(val lat: Double, val lon: Double, val ground: Double, val area: Double, val rep: Int, val dest: Int, val hor: Double, val sun: Double)
        val raws = ArrayList<Raw>()
        for ((la, lo) in spots) {
            if (isCancelled()) return null
            val x = g.frame.x(lo); val y = g.frame.y(la)
            val ground = elev.at(la, lo) ?: g.at(x, y)      // the real tile under the spot, not the coarse grid's blend
            val fp = Propagation.fast(g, x, y, radio, 2, txGroundM = ground)
            val rep = existing.count { RepeaterLinks.evaluate(la, lo, radio.copy(listenerM = it.heightM), it, elev, false, 120.0, 150).reachable }
            val dest = destinations.count { d ->
                val dx = g.frame.x(d.lon); val dy = g.frame.y(d.lat)
                if (g.inside(dx, dy)) {
                    // nearest cell, as AreaGrid.knownAt reads it
                    val i = round((dx + g.halfM) / g.step).toInt().coerceIn(0, g.n - 1); val j = round((dy + g.halfM) / g.step).toInt().coerceIn(0, g.n - 1)
                    val v = fp[i, j]; !v.isNaN() && v >= 0
                } else RepeaterLinks.evaluate(la, lo, radio, d, elev, false, 120.0, 150).reachable
            }
            val hor = horizonDeg(g, x, y, radio.antennaM)
            val sun = if (w.solar > 0) {
                val z0 = g.at(x, y) + radio.antennaM
                val south = if (g.frame.lat0 >= 0) 180.0 else 0.0
                val az = (-60..60 step 15).map { south + it }
                az.count { horizonAt(g, x, y, z0, it) < 15.0 }.toDouble() / az.size
            } else 1.0
            raws += Raw(la, lo, ground, fp.areaKm2(g), rep, dest, hor, sun)
        }
        if (raws.isEmpty()) return emptyList()
        val maxArea = raws.maxOf { it.area }.coerceAtLeast(1e-9)
        val maxRep = raws.maxOf { it.rep }.coerceAtLeast(1)
        val maxDest = raws.maxOf { it.dest }.coerceAtLeast(1)
        val maxHor = raws.maxOf { it.hor }.coerceAtLeast(1e-9); val minHor = raws.minOf { it.hor }
        val total = (w.coverage + w.repeaters + w.destinations + w.redundancy + w.openness + w.solar).coerceAtLeast(1e-9)
        return raws.map { r ->
            val open = if (maxHor - minHor < 1e-6) 1.0 else 1 - (r.hor - minHor) / (maxHor - minHor)
            val redund = min(max(0, r.rep - 1), 3) / 3.0
            val s = (w.coverage * r.area / maxArea + w.repeaters * r.rep / maxRep + w.destinations * r.dest / maxDest +
                w.redundancy * redund + w.openness * open + w.solar * r.sun) / total
            Candidate(r.lat, r.lon, r.ground, r.area, r.rep, r.dest, r.hor, r.sun, s)
        }.sortedByDescending { it.score }
    }
}
