package meshsurvey.core.planner

import meshsurvey.core.plan.Elevation
import meshsurvey.core.predict.CoveragePredictor
import meshsurvey.core.predict.Itm
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Predicted link margin (dB) from the virtual radio to a listener at every cell of the planner grid; NaN where there is not enough
 * terrain data to say. [detailed] tells the quick preview (shown while dragging) from the terrain-model result (on release).
 */
class Footprint(val n: Int, val margin: FloatArray, val detailed: Boolean, val listenerM: Double) {
    operator fun get(i: Int, j: Int) = margin[j * n + i]
    /** Cells at or above [minDb]. */
    fun count(minDb: Double = 0.0) = margin.count { !it.isNaN() && it >= minDb }
    fun areaKm2(g: AreaGrid, minDb: Double = 0.0) = count(minDb) * g.step * g.step / 1e6
    val knownCells get() = margin.count { !it.isNaN() }
}

/**
 * Coverage around the virtual radio, in two speeds (the spec's progressive calculation):
 * * [fast]: a terrain profile to each cell over the planner grid, free-space loss plus the worst single knife edge (earth curvature
 *   included). Cheap enough to redo on every slider move.
 * * [detailed]: the app's Irregular Terrain Model (Longley-Rice, the Coverage prediction settings) on a finer profile read from the
 *   real terrain tiles where available. Done once the slider is let go.
 * Neither draws a circle: every cell has its own profile. Cells over missing terrain stay unknown.
 */
object Propagation {
    /**
     * [txX], [txY]: the radio in local metres. [stride] 2 computes every other cell and fills the rest from their neighbours, for
     * slow phones. [listenerM] overrides the radio's listener height (the volume view's layers). [txGroundM] is the real ground under
     * the radio (from the terrain tiles) when known: the grid is coarse, and a summit between its samples would otherwise put the
     * antenna tens of metres low.
     */
    fun fast(g: AreaGrid, txX: Double, txY: Double, radio: PlannerRadio, stride: Int = 1, listenerM: Double = radio.listenerM,
             txGroundM: Double? = null): Footprint {
        val n = g.n
        val out = FloatArray(n * n) { Float.NaN }
        if (!g.knownAt(txX, txY)) return Footprint(n, out, false, listenerM)
        val zt = (txGroundM ?: g.at(txX, txY)) + radio.antennaM
        val lambda = radio.wavelengthM
        val sampleStep = g.step * 0.75
        val s = stride.coerceIn(1, 4)
        for (j in 0 until n step s) for (i in 0 until n step s) {
            if (!g.known[j * n + i]) continue
            out[j * n + i] = cell(g, txX, txY, zt, g.xOf(i), g.yOf(j), g[i, j], radio, listenerM, lambda, sampleStep)
        }
        if (s > 1) fill(g, out, s)
        return Footprint(n, out, false, listenerM)
    }

    /** One cell for [fast]: NaN if its profile crosses unknown terrain. */
    private fun cell(g: AreaGrid, x0: Double, y0: Double, zt: Double, x: Double, y: Double, ground: Double, radio: PlannerRadio,
                     listenerM: Double, lambda: Double, sampleStep: Double): Float {
        val d = max(hypot(x - x0, y - y0), g.step * 0.5)
        val zr = ground + listenerM - PlannerMath.drop(d)
        val m = max(2, ceil(d / sampleStep).toInt())
        var vMax = Double.NEGATIVE_INFINITY
        for (k in 1 until m) {
            val f = k.toDouble() / m
            val px = x0 + (x - x0) * f; val py = y0 + (y - y0) * f
            if (!g.knownAt(px, py)) return Float.NaN
            val dk = d * f
            val gk = g.at(px, py)
            var zk = gk - PlannerMath.drop(dk)
            if (radio.clutterM > 0 && gk > 0) zk += radio.clutterM     // trees on land only, as in the detailed run
            val line = zt + (zr - zt) * f
            val v = PlannerMath.v(zk - line, dk, d - dk, lambda)
            if (v > vMax) vMax = v
        }
        val loss = PlannerMath.fsplDb(d, radio.freqMhz) + PlannerMath.knifeEdgeDb(vMax)
        return radio.marginDb(loss).toFloat()
    }

    /** Fills the cells a strided pass skipped from the computed ones around them (unknown stays unknown). */
    private fun fill(g: AreaGrid, out: FloatArray, s: Int) {
        val n = g.n
        for (j in 0 until n) for (i in 0 until n) {
            if (i % s == 0 && j % s == 0) continue
            if (!g.known[j * n + i]) continue
            val i0 = (i / s) * s; val j0 = (j / s) * s
            val i1 = min(n - 1, i0 + s).let { if (it % s == 0) it else i0 }; val j1 = min(n - 1, j0 + s).let { if (it % s == 0) it else j0 }
            var sum = 0.0; var w = 0.0
            for ((ii, jj) in listOf(i0 to j0, i1 to j0, i0 to j1, i1 to j1)) {
                val v = out[jj * n + ii]
                if (v.isNaN()) continue
                val wt = 1.0 / (1 + (ii - i) * (ii - i) + (jj - j) * (jj - j))
                sum += v * wt; w += wt
            }
            if (w > 0) out[j * n + i] = (sum / w).toFloat()
        }
    }

    /**
     * Terrain-model coverage. [elev] reads the real tiles (null: use the grid). Each profile is sampled about every [stepM] m (at most
     * [maxPoints] points). Cells the model refuses keep the quick estimate. [isCancelled] is checked once per row.
     */
    fun detailed(g: AreaGrid, txX: Double, txY: Double, radio: PlannerRadio, elev: Elevation?, stepM: Double = 30.0, maxPoints: Int = 160,
                 listenerM: Double = radio.listenerM, isCancelled: () -> Boolean = { false }): Footprint? {
        val txLat = g.frame.lat(txY); val txLon = g.frame.lon(txX)
        val txGround = elev?.at(txLat, txLon)
        val quick = fast(g, txX, txY, radio, 1, listenerM, txGround)
        val n = g.n
        val out = quick.margin.copyOf()
        if (!g.knownAt(txX, txY)) return quick
        val p = PlannerMath.ITM
        val tx0 = txGround ?: g.at(txX, txY)
        for (j in 0 until n) {
            if (isCancelled()) return null
            for (i in 0 until n) {
                if (out[j * n + i].isNaN()) continue
                val x = g.xOf(i); val y = g.yOf(j)
                val d = hypot(x - txX, y - txY)
                if (d < 2 * stepM) continue          // too close for the model: the quick value stands
                val np = min(maxPoints - 1, max(2, ceil(d / stepM).toInt()))
                val pfl = DoubleArray(np + 3)
                pfl[0] = np.toDouble(); pfl[1] = d / np
                var bad = false
                for (k in 0..np) {
                    val f = k.toDouble() / np
                    val px = txX + (x - txX) * f; val py = txY + (y - txY) * f
                    val e = if (k == 0) tx0 else elev?.at(g.frame.lat(py), g.frame.lon(px)) ?: if (g.knownAt(px, py)) g.at(px, py) else null
                    if (e == null) { bad = true; break }
                    pfl[k + 2] = if (k in 1 until np && radio.clutterM > 0 && e > 0) e + radio.clutterM else e
                }
                if (bad) { out[j * n + i] = Float.NaN; continue }
                val r = Itm.p2pTls(radio.antennaM, listenerM, pfl, p.climate, p.n0, radio.freqMhz, p.polarization, p.epsilon, p.sigma,
                    CoveragePredictor.MDVAR, p.timePct, CoveragePredictor.LOCATION_PCT, p.situationPct)
                if (r.ok && r.lossDb.isFinite()) out[j * n + i] = radio.marginDb(r.lossDb).toFloat()
            }
        }
        return Footprint(n, out, true, listenerM)
    }

    /** The volume view's listener heights: a handheld, a rooftop and a tall mast (spec 2, "multiple receiver heights"). */
    val VOLUME_HEIGHTS = doubleArrayOf(1.5, 10.0, 30.0)
}
