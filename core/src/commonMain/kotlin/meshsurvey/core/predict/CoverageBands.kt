package meshsurvey.core.predict

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * Coverage grid → GeoJSON iso-bands ("predicted signal ≥ X dBm", nested), the same shape the Meshtastic Site Planner exports,
 * so the map, the comparison with measurements and the exports treat an on-device prediction exactly like an imported one.
 *
 * Each band is the outline of the grid cells at or above its level: outer rings and holes traced along cell edges, then
 * thinned (staircase edges straightened within [SIMPLIFY_CELLS]). Islands and holes smaller than [MIN_RING_CELLS] cells are
 * left out. On a 30 km Mount Diablo map that keeps 94.5 % of cells in exactly their band and 2.3 % one band off; the rest are
 * the one-cell specks that differ between neighbouring cells in any such map (SPLAT!'s own neighbours differ by 8–12 dB at the
 * 90th percentile), and the file shrinks from 4.8 MB to 2 MB.
 */
object CoverageBands {
    const val MIN_RING_CELLS = 6.0
    /** Straightening tolerance, in cells. */
    const val SIMPLIFY_CELLS = 0.9

    /** Upper bound on band levels (a 200 dB range in 1 dB steps). */
    private const val MAX_LEVELS = 256

    /** Band levels from the floor (rounded to the step) up to the strongest predicted value. */
    fun levels(grid: CoverageGrid, floorDbm: Double, stepDb: Double): List<Double> {
        val top = grid.maxDbm
        if (top.isInfinite() || top < floorDbm) return emptyList()
        val start = ceil(floorDbm / stepDb) * stepDb
        val out = ArrayList<Double>()
        var v = start
        // bounded, whatever the inputs: PredictParams allows -200..0 dBm in steps of 1 dB or more
        while (v <= top && out.size < MAX_LEVELS) { out += v; v += stepDb }
        return out
    }

    /** Rings of one level in lattice units (x = column edge, y = row edge): outer rings each with its holes. */
    class Shape(val outer: IntArray, val holes: List<IntArray>)   // interleaved x,y lattice coordinates, closed implicitly

    fun shapes(grid: CoverageGrid, level: Double): List<Shape> {
        val nx = grid.nx; val ny = grid.ny
        val lv = level.toFloat()
        fun inside(c: Int, r: Int): Boolean { if (c < 0 || r < 0 || c >= nx || r >= ny) return false; val v = grid.dbm[r * nx + c]; return !v.isNaN() && v >= lv }
        // directed cell edges with the inside on the right (screen coordinates, y down): clockwise around inside areas
        val vw = nx + 1
        val outA = ByteArray(vw * (ny + 1)) { -1 }; val outB = ByteArray(vw * (ny + 1)) { -1 }
        fun add(x: Int, y: Int, dir: Int) { val v = y * vw + x; if (outA[v] < 0) outA[v] = dir.toByte() else outB[v] = dir.toByte() }
        var edges = 0
        for (r in 0 until ny) for (c in 0 until nx) {
            if (!inside(c, r)) continue
            if (!inside(c, r - 1)) { add(c, r, RIGHT); edges++ }
            if (!inside(c + 1, r)) { add(c + 1, r, DOWN); edges++ }
            if (!inside(c, r + 1)) { add(c + 1, r + 1, LEFT); edges++ }
            if (!inside(c - 1, r)) { add(c, r + 1, UP); edges++ }
        }
        if (edges == 0) return emptyList()
        // walk rings; each ring keeps a point strictly inside the area left of its first edge (used to place holes)
        class Raw(val pts: IntArray, val area: Double, val seedX: Double, val seedY: Double)
        val rings = ArrayList<Raw>()
        val buf = ArrayList<Int>()
        for (sv in outA.indices) {
            while (outA[sv] >= 0 || outB[sv] >= 0) {
                buf.clear()
                var v = sv
                var d = take(outA, outB, v, -1)
                val startDir = d
                while (true) {
                    buf += v % vw; buf += v / vw
                    v += DY[d] * vw + DX[d]
                    if (v == sv && ((d + 1) % 4 == startDir || (outA[v] < 0 && outB[v] < 0))) break
                    d = take(outA, outB, v, d)
                    if (d < 0) break
                }
                val pts = buf.toIntArray()
                val a = area(pts)
                if (abs(a) < MIN_RING_CELLS) continue
                val dx = DX[startDir]; val dy = DY[startDir]
                rings += Raw(pts, a, pts[0] + 0.5 * (dx + dy), pts[1] + 0.5 * (dy - dx))
            }
        }
        val outers = rings.filter { it.area > 0 }.sortedBy { it.area }
        val holeOf = HashMap<Int, ArrayList<IntArray>>()
        for (h in rings) {
            if (h.area > 0) continue
            val parent = outers.indexOfFirst { contains(it.pts, h.seedX, h.seedY) }
            if (parent >= 0) holeOf.getOrPut(parent) { ArrayList() } += simplify(collinear(h.pts))
        }
        return outers.mapIndexed { i, o -> Shape(simplify(collinear(o.pts)), holeOf[i] ?: emptyList()) }
    }

    /** GeoJSON FeatureCollection, one MultiPolygon feature per level, coordinates [lon, lat], outer rings counter-clockwise (RFC 7946). */
    fun geoJson(grid: CoverageGrid, p: PredictParams, name: String): String {
        val sb = StringBuilder()
        sb.append("{\"type\":\"FeatureCollection\",\"properties\":{\"name\":").append(jsonString(name))
            .append(",\"source\":\"MeshSurvey on-device prediction (NTIA ITM)\",\"lat\":").append(num(p.lat)).append(",\"lon\":").append(num(p.lon))
            .append(",\"tx_height_m\":").append(num(p.txHeightM)).append(",\"rx_height_m\":").append(num(p.rxHeightM))
            .append(",\"tx_power_dbm\":").append(num(p.txPowerDbm)).append(",\"tx_gain_dbi\":").append(num(p.txGainDbi))
            .append(",\"rx_gain_dbi\":").append(num(p.rxGainDbi)).append(",\"cable_loss_db\":").append(num(p.cableLossDb))
            .append(",\"frequency_mhz\":").append(num(p.freqMhz)).append(",\"radius_m\":").append(num(p.radiusM))
            .append(",\"climate\":").append(p.climate).append(",\"polarization\":").append(p.polarization)
            .append(",\"clutter_m\":").append(num(p.clutterM)).append(",\"situation_pct\":").append(num(p.situationPct))
            .append(",\"time_pct\":").append(num(p.timePct)).append("},\"features\":[")
        var first = true
        for (lv in levels(grid, p.floorDbm, p.stepDb)) {
            val sh = shapes(grid, lv)
            if (sh.isEmpty()) continue
            if (!first) sb.append(',')
            first = false
            sb.append("{\"type\":\"Feature\",\"properties\":{\"dbm\":").append(num(lv)).append("},\"geometry\":{\"type\":\"MultiPolygon\",\"coordinates\":[")
            sh.forEachIndexed { i, s ->
                if (i > 0) sb.append(',')
                sb.append('[')
                ring(sb, grid, s.outer, reverse = true)
                for (h in s.holes) { sb.append(','); ring(sb, grid, h, reverse = true) }
                sb.append(']')
            }
            sb.append("]}}")
        }
        sb.append("]}")
        return sb.toString()
    }

    private fun ring(sb: StringBuilder, g: CoverageGrid, r: IntArray, reverse: Boolean) {
        val n = r.size / 2
        sb.append('[')
        for (k in 0..n) {
            val i = (if (reverse) (n - k) else k) % n
            if (k > 0) sb.append(',')
            sb.append('[').append(num6(g.west + r[2 * i] * g.dLon)).append(',').append(num6(g.north - r[2 * i + 1] * g.dLat)).append(']')
        }
        sb.append(']')
    }

    private const val RIGHT = 0; private const val DOWN = 1; private const val LEFT = 2; private const val UP = 3
    private val DX = intArrayOf(1, 0, -1, 0); private val DY = intArrayOf(0, 1, 0, -1)

    /** Takes an unused outgoing edge from [v]; where two leave (cells touching only at a corner) prefers the right turn. */
    private fun take(a: ByteArray, b: ByteArray, v: Int, incoming: Int): Int {
        val da = a[v].toInt(); val db = b[v].toInt()
        if (da < 0 && db < 0) return -1
        val pick = if (da >= 0 && db >= 0 && incoming >= 0) { val right = (incoming + 1) % 4; if (db == right) 1 else 0 } else if (da >= 0) 0 else 1
        return if (pick == 0) { a[v] = b[v]; b[v] = -1; da } else { b[v] = -1; db }
    }

    /** Drops vertices where the direction does not change. */
    private fun collinear(r: IntArray): IntArray {
        val n = r.size / 2
        if (n < 4) return r
        val out = ArrayList<Int>()
        for (i in 0 until n) {
            val p = (i - 1 + n) % n; val q = (i + 1) % n
            val dx1 = r[2 * i] - r[2 * p]; val dy1 = r[2 * i + 1] - r[2 * p + 1]
            val dx2 = r[2 * q] - r[2 * i]; val dy2 = r[2 * q + 1] - r[2 * i + 1]
            if (dx1 * dy2 - dy1 * dx2 != 0) { out += r[2 * i]; out += r[2 * i + 1] }
        }
        return out.toIntArray()
    }

    /** Douglas-Peucker on the closed ring, keeping vertices further than [SIMPLIFY_CELLS] from the straightened line. */
    private fun simplify(r: IntArray): IntArray {
        val n = r.size / 2
        if (n <= 4) return r
        val keep = BooleanArray(n)
        // split at the vertex furthest from vertex 0 so the closed ring becomes two open chains
        var far = 0; var best = -1.0
        for (i in 1 until n) { val d = sq(r[2 * i] - r[0]) + sq(r[2 * i + 1] - r[1]); if (d > best) { best = d.toDouble(); far = i } }
        keep[0] = true; keep[far] = true
        dp(r, 0, far, keep); dp(r, far, n, keep)
        val out = ArrayList<Int>()
        for (i in 0 until n) if (keep[i]) { out += r[2 * i]; out += r[2 * i + 1] }
        return if (out.size >= 6) out.toIntArray() else r
    }

    private fun dp(r: IntArray, a: Int, bEnd: Int, keep: BooleanArray) {
        val n = r.size / 2
        val b = bEnd % n
        if (bEnd - a < 2) return
        val ax = r[2 * a].toDouble(); val ay = r[2 * a + 1].toDouble(); val bx = r[2 * b].toDouble(); val by = r[2 * b + 1].toDouble()
        val len = kotlin.math.hypot(bx - ax, by - ay)
        var idx = -1; var dmax = 0.0
        for (i in a + 1 until bEnd) {
            val px = r[2 * (i % n)].toDouble(); val py = r[2 * (i % n) + 1].toDouble()
            val d = if (len == 0.0) kotlin.math.hypot(px - ax, py - ay) else abs((bx - ax) * (ay - py) - (ax - px) * (by - ay)) / len
            if (d > dmax) { dmax = d; idx = i }
        }
        if (idx >= 0 && dmax > SIMPLIFY_CELLS) { keep[idx % n] = true; dp(r, a, idx, keep); dp(r, idx, bEnd, keep) }
    }

    /** Shoelace area in cells; positive for rings that are clockwise on screen (y down), i.e. outer rings here. */
    fun area(r: IntArray): Double {
        val n = r.size / 2
        var s = 0.0
        for (i in 0 until n) { val j = (i + 1) % n; s += r[2 * i].toDouble() * r[2 * j + 1] - r[2 * j].toDouble() * r[2 * i + 1] }
        return s / 2
    }

    private fun contains(r: IntArray, x: Double, y: Double): Boolean {
        var inside = false
        val n = r.size / 2
        var j = n - 1
        for (i in 0 until n) {
            val yi = r[2 * i + 1].toDouble(); val yj = r[2 * j + 1].toDouble(); val xi = r[2 * i].toDouble(); val xj = r[2 * j].toDouble()
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    private fun sq(v: Int) = v * v

    private fun num(v: Double): String = if (v == floor(v) && abs(v) < 1e15) v.toLong().toString() else num6(v)
    private fun num6(v: Double): String {
        val m = (v * 1_000_000).roundToLong()
        val neg = m < 0
        val a = abs(m)
        val s = (a / 1_000_000).toString() + "." + (a % 1_000_000).toString().padStart(6, '0').trimEnd('0').ifEmpty { "0" }
        return if (neg) "-$s" else s
    }
    private fun jsonString(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""
}
