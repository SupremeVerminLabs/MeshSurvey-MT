package meshsurvey.core.planner

import meshsurvey.core.plan.Elevation
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Route connectivity forecast (spec 4): before anyone drives the route, each stretch is coloured by the best predicted margin to the
 * chosen repeaters, with the summary figures a planner wants. All of it is modelled from terrain, never measured.
 */
object RouteForecast {
    /** One station: where along the route, the ground there, the best margin (NaN = unknown) and how many targets are reachable. */
    class Station(val distM: Double, val lat: Double, val lon: Double, val groundM: Double?, val bestDb: Double, val bestId: String?, val reachable: Int)

    /** A stretch of the route between two distances, m. */
    data class Span(val fromM: Double, val toM: Double) { val lengthM get() = toM - fromM }

    class Result(
        val stations: List<Station>,
        val lengthM: Double,
        /** Share of the known length with a margin of 0 dB or more (0..1); NaN when nothing is known. */
        val coveredShare: Double,
        val unfavourableM: Double,
        val unknownM: Double,
        /** Stretches with no predicted link, longest first. */
        val gaps: List<Span>,
        /** Stretches where two or more targets are predicted reachable. */
        val multi: List<Span>,
        /** Up to three places to stop and call: the best margins, spread out along the route. */
        val stops: List<Station>,
    ) {
        val longestGap get() = gaps.firstOrNull()

        /** At [distM] in a gap: how far until a link is predicted again (null when connected now or never again). */
        fun untilConnected(distM: Double): Double? {
            val here = stationAt(distM) ?: return null
            if (here.bestDb >= 0) return null
            val next = stations.firstOrNull { it.distM > distM && !it.bestDb.isNaN() && it.bestDb >= 0 } ?: return null
            return next.distM - distM
        }

        fun stationAt(distM: Double): Station? = stations.minByOrNull { abs(it.distM - distM) }
    }

    /**
     * [targets] are the destinations (the locked repeaters, or every repeater nearby when none is locked). The quick knife-edge
     * link is used at each of at most [maxStations] stations, so the forecast is ready in a moment on a phone.
     */
    fun run(route: PlannerRoute, radio: PlannerRadio, targets: List<PlannerTarget>, elev: Elevation, maxStations: Int = 200,
            isCancelled: () -> Boolean = { false }): Result? {
        val n = min(maxStations, route.size)
        val st = ArrayList<Station>(n)
        for (k in 0 until n) {
            if (isCancelled()) return null
            val d = if (n == 1) 0.0 else route.lengthM * k / (n - 1)
            val p = route.atDistance(d)
            var best = Double.NaN; var bestId: String? = null; var reach = 0
            for (t in targets) {
                val l = RepeaterLinks.evaluate(p.lat, p.lon, radio, t, elev, detailed = false, stepM = 120.0, maxPoints = 150)
                if (l.marginDb.isNaN()) continue
                if (l.marginDb >= 0) reach++
                if (best.isNaN() || l.marginDb > best) { best = l.marginDb; bestId = t.id }
            }
            st += Station(d, p.lat, p.lon, elev.at(p.lat, p.lon), best, bestId, reach)
        }
        return summarise(st, route.lengthM)
    }

    /** The summary from stations (separate so tests can feed stations directly). Each station stands for the stretch around it. */
    fun summarise(st: List<Station>, lengthM: Double): Result {
        fun share(k: Int): Span {
            val a = if (k == 0) 0.0 else (st[k - 1].distM + st[k].distM) / 2
            val b = if (k == st.size - 1) lengthM else (st[k].distM + st[k + 1].distM) / 2
            return Span(a, b)
        }
        var covered = 0.0; var bad = 0.0; var unknown = 0.0
        val gaps = ArrayList<Span>(); val multi = ArrayList<Span>()
        var gapFrom: Double? = null; var multiFrom: Double? = null
        for (k in st.indices) {
            val s = st[k]; val sp = share(k)
            when {
                s.bestDb.isNaN() -> unknown += sp.lengthM
                s.bestDb >= 0 -> covered += sp.lengthM
                else -> bad += sp.lengthM
            }
            val inGap = !s.bestDb.isNaN() && s.bestDb < 0
            if (inGap && gapFrom == null) gapFrom = sp.fromM
            if (!inGap && gapFrom != null) { gaps += Span(gapFrom, sp.fromM); gapFrom = null }
            val many = s.reachable >= 2
            if (many && multiFrom == null) multiFrom = sp.fromM
            if (!many && multiFrom != null) { multi += Span(multiFrom, sp.fromM); multiFrom = null }
        }
        gapFrom?.let { gaps += Span(it, lengthM) }
        multiFrom?.let { multi += Span(it, lengthM) }
        val known = covered + bad
        // Stops: best margins first, each at least a tenth of the route (and 500 m) from the ones already picked.
        val sep = max(500.0, lengthM / 10)
        val stops = ArrayList<Station>()
        for (s in st.filter { !it.bestDb.isNaN() && it.bestDb >= 0 }.sortedByDescending { it.bestDb }) {
            if (stops.none { abs(it.distM - s.distM) < sep }) stops += s
            if (stops.size == 3) break
        }
        return Result(st, lengthM, if (known > 0) covered / known else Double.NaN, bad, unknown,
            gaps.sortedByDescending { it.lengthM }, multi, stops.sortedBy { it.distM })
    }
}

/**
 * Propagation history along a route (spec 8): footprints at evenly spaced stations combined into layers. [combined] is the best
 * margin any station gives a cell; [share] the fraction of stations from which the cell is reachable; [flips] how often the cell
 * switches between reachable and not from one station to the next (where coverage changes quickly).
 */
class RouteLayers(val n: Int, val combined: FloatArray, val share: FloatArray, val flips: IntArray, val stations: Int) {
    enum class Kind(val label: String) { COMBINED("Whole route"), THROUGHOUT("Reachable throughout"), BRIEF("Reachable only briefly"), CHANGING("Changes quickly") }

    /** 0xRRGGBB for a cell in a layer, or null when the cell is not part of it. */
    fun colour(kind: Kind, i: Int, j: Int, scale: BandScale): Int? {
        val k = j * n + i
        return when (kind) {
            Kind.COMBINED -> if (combined[k].isNaN()) null else scale.of(combined[k].toDouble())
            Kind.THROUGHOUT -> if (share[k] >= 0.999f) scale.of(Band.STRONG) else null
            Kind.BRIEF -> if (share[k] > 0f && share[k] <= BRIEF_SHARE) 0xFFBC70 else null
            Kind.CHANGING -> if (flips[k] >= CHANGING_FLIPS) 0xE36BFF else null
        }
    }

    companion object {
        const val BRIEF_SHARE = 0.25f
        const val CHANGING_FLIPS = 3

        fun run(g: AreaGrid, route: PlannerRoute, radio: PlannerRadio, samples: Int = 40, stride: Int = 2, isCancelled: () -> Boolean = { false }): RouteLayers? {
            val n = g.n
            val combined = FloatArray(n * n) { Float.NaN }
            val hits = IntArray(n * n); val seen = IntArray(n * n); val flips = IntArray(n * n)
            val last = ByteArray(n * n) { -1 }
            var used = 0
            val m = if (route.size == 1) 1 else samples.coerceAtLeast(2)
            for (k in 0 until m) {
                if (isCancelled()) return null
                val p = route.at(if (m == 1) 0.0 else k.toDouble() / (m - 1))
                val x = g.frame.x(p.lon); val y = g.frame.y(p.lat)
                if (!g.inside(x, y)) continue
                val fp = Propagation.fast(g, x, y, radio, stride)
                used++
                for (c in 0 until n * n) {
                    val v = fp.margin[c]
                    if (v.isNaN()) continue
                    if (combined[c].isNaN() || v > combined[c]) combined[c] = v
                    seen[c]++
                    val ok: Byte = if (v >= 0f) 1 else 0
                    if (ok == 1.toByte()) hits[c]++
                    if (last[c] >= 0 && last[c] != ok) flips[c]++
                    last[c] = ok
                }
            }
            val share = FloatArray(n * n) { if (seen[it] == 0) 0f else hits[it].toFloat() / seen[it] }
            return RouteLayers(n, combined, share, flips, used)
        }
    }
}
