package meshsurvey.ui.network

import kotlin.math.*

/**
 * The synthetic hills under the demo network's Terrain view: a straight port of the design reference's noise and elevation, so
 * demo markers (whose heights come from [elev]) sit on the same slopes the relief draws. Used only for the demo.
 */
object DemoRelief {
    private fun hash(i: Int, j: Int): Double {
        var q = i * 15731 + j * 789221
        q = (q xor (q ushr 15)) * 0x85ebca6b.toInt()
        q = (q xor (q ushr 13)) * 0xc2b2ae35.toInt()
        return ((q xor (q ushr 16)).toLong() and 0xffffffffL) / 4294967296.0
    }

    fun noise(x: Double, y: Double): Double {
        val fi = floor(x); val fj = floor(y)
        val i = fi.toInt(); val j = fj.toInt()
        var p = x - fi; var q = y - fj
        p = p * p * (3 - 2 * p); q = q * q * (3 - 2 * q)
        return (1 - p) * ((1 - q) * hash(i, j) + q * hash(i, j + 1)) + p * ((1 - q) * hash(i + 1, j) + q * hash(i + 1, j + 1))
    }

    /** Height 0..about 1 at a point of the normalized map plane (x across, y down). */
    fun elev(x: Double, y: Double): Double {
        var v = 0.0; var a = .52; var f = 2.3
        repeat(7) { v += a * (1 - abs(2 * noise(x * f + 3.16, y * f + 5) - 1)); f *= 2.08; a *= .51 }
        return v * min(1.0, abs(river(x, y)) * 3.2)
    }

    /** Signed distance-like value from the demo's river line; the river is where it is near zero. */
    fun river(x: Double, y: Double) = x + .3 * y + .15 * sin(y * 6) + .033 * sin(y * 21)
}

/**
 * Hill-shaded relief for the Terrain view, drawn the way the design reference draws it: rows marched front to back, each column
 * raised by its height, contour and grid lines, and a fade at the top and bottom. The picture is [width] × [height] pixels and
 * covers the graph viewport exactly (the reference renders at 1.3× the viewport and draws it scaled into it), so a point of the
 * normalized map plane lands on the same spot as a marker projected by [project] at zoom 1 with no pan.
 *
 * [z] gives the normalized height (about 0..1) at plane point (x across, y down); return NaN where nothing is known and that
 * column is left out. Pixels never written stay transparent, so the canvas background shows through. Pure computation: run it
 * off the UI thread and cache the result; never call it while drawing.
 */
object ReliefRaster {
    fun render(width: Int, height: Int, phone: Boolean, river: ((Double, Double) -> Double)?, z: (Double, Double) -> Double): IntArray {
        val w = width; val h = height
        val out = IntArray(w * h)
        val row = FloatArray(w)
        val known = BooleanArray(w)
        val scale = if (phone) .415 else .43
        val gridStep = (h * .092).roundToInt().coerceAtLeast(1)
        for (j in -50 until h + 150) {
            val yy = (j.toDouble() / h - .58) / .35
            val spread = scale * (1 + .17 * yy)
            var old = 0.0
            for (i in 0 until w) {
                val xx = (i.toDouble() / w - .5) / spread
                val raw = z(xx, yy)
                if (raw.isNaN()) { known[i] = false; old = 0.0; continue }
                val zz = raw
                val p = row[i].toDouble()
                val l = tanh((zz - old) * w * .038 + (zz - p) * h * .038)
                val top = floor(j - zz * h * .11).toInt()
                val last = floor(j - 1 - p * h * .11).toInt()
                val wasKnown = known[i]
                row[i] = zz.toFloat(); known[i] = true; old = zz
                if (!wasKnown && j > -50) continue
                val a = (if (abs(zz * 12 - (zz * 12).roundHalfUp()) < .048) 9 else 0) +
                    (if (abs(xx * 5 - (xx * 5).roundHalfUp()) < .006 || jsMod(j, gridStep) == 0) 12 else 0)
                val f = ((j.toDouble() / h - .05) * 3.4).coerceIn(0.0, 1.0) * ((1.21 - j.toDouble() / h) * 3).coerceIn(0.0, 1.0)
                val inRiver = river != null && abs(river(xx, yy)) < .009
                val r = if (inRiver) 18.0 else 25 + 45 * zz + 34 * l + a
                val g = if (inRiver) 88.0 else 39 + 49 * zz + 37 * l + a
                val b = if (inRiver) 110.0 else 46 + 36 * zz + 25 * l + a
                val pr = clamp8(8 + f * (r - 8)); val pg = clamp8(16 + f * (g - 16)); val pb = clamp8(27 + f * (b - 27))
                val color = (0xff shl 24) or (pr shl 16) or (pg shl 8) or pb
                val from = max(0, min(top, last)); val to = min(h - 1, max(top, last))
                for (t in from..to) out[t * w + i] = color
            }
        }
        return out
    }

    /** JavaScript's Math.round: halves go up. */
    private fun Double.roundHalfUp() = floor(this + .5)
    /** JavaScript's % on integers keeps the sign of the dividend. */
    private fun jsMod(a: Int, b: Int) = a % b
    /** Uint8ClampedArray: round to nearest, halves to even, clamp to 0..255. */
    private fun clamp8(v: Double) = round(v).coerceIn(0.0, 255.0).toInt()
}

/**
 * The flat map plane shared by Terrain markers and their relief. Fixes are placed around the middle of the radios that have one;
 * x grows east, y grows south, and the farthest radio sits at about 0.82 of the half-width so it stays on screen.
 */
data class MapPlane(val latC: Double, val lonC: Double, val halfDeg: Double) {
    private val k = cos(latC * PI / 180).coerceAtLeast(.05)
    fun toXY(lat: Double, lon: Double) = XY(((lon - lonC) * k / halfDeg).toFloat(), (-(lat - latC) / halfDeg).toFloat())
    fun toLatLon(x: Double, y: Double) = (latC - y * halfDeg) to (lonC + x * halfDeg / k)

    companion object {
        /** About 300 m: a single radio, or radios on one hill, still get a readable patch of ground around them. */
        const val MIN_HALF_DEG = .003

        fun around(fixes: List<Pair<Double, Double>>): MapPlane? {
            val ok = fixes.filter { (la, lo) -> la.isFinite() && lo.isFinite() && la in -85.0..85.0 && lo in -180.0..180.0 && !(la == 0.0 && lo == 0.0) }
            if (ok.isEmpty()) return null
            val latC = (ok.minOf { it.first } + ok.maxOf { it.first }) / 2
            val lonC = (ok.minOf { it.second } + ok.maxOf { it.second }) / 2
            val k = cos(latC * PI / 180).coerceAtLeast(.05)
            val reach = ok.maxOf { (la, lo) -> max(abs(la - latC), abs(lo - lonC) * k) }
            return MapPlane(latC, lonC, max(MIN_HALF_DEG, reach / .82))
        }
    }
}

/**
 * Turns elevations in metres into the normalized heights the Terrain view lifts markers and relief by. The range is measured
 * over the part of the plane the view can show, so markers and relief share one scale; ground flatter than [minRangeM] isn't
 * stretched into hills.
 */
class HeightScale(private val lowM: Double, private val rangeM: Double) {
    fun of(m: Double?): Double = if (m == null || !m.isFinite()) Double.NaN else ((m - lowM) / rangeM).coerceIn(0.0, 1.2)

    companion object {
        const val MIN_RANGE_M = 40.0

        /** Samples [elevation] on a coarse grid over the visible plane; null when no sample is known. */
        fun measure(plane: MapPlane, elevation: (Double, Double) -> Double?): HeightScale? {
            val values = ArrayList<Double>()
            for (gy in 0..40) for (gx in 0..40) {
                val x = -1.3 + 2.6 * gx / 40; val y = -1.75 + 3.6 * gy / 40
                val (la, lo) = plane.toLatLon(x, y)
                elevation(la, lo)?.takeIf { it.isFinite() }?.let { values += it }
            }
            if (values.isEmpty()) return null
            values.sort()
            val low = values[(values.size * .02).toInt()]
            val high = values[((values.size - 1) * .98).toInt()]
            return HeightScale(low, max(MIN_RANGE_M, high - low))
        }
    }
}
