package meshsurvey.core.view3d

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Metres east ([x]) and north ([y]) of a centre point. Equirectangular: well within a metre over the few tens of km shown. */
class LocalFrame(val lat0: Double, val lon0: Double) {
    private val mLat = 111_320.0
    private val mLon = 111_320.0 * cos(lat0 * PI / 180).coerceAtLeast(0.01)
    fun x(lon: Double) = (lon - lon0) * mLon
    fun y(lat: Double) = (lat - lat0) * mLat
    fun lat(y: Double) = lat0 + y / mLat
    fun lon(x: Double) = lon0 + x / mLon
}

/**
 * Ground heights on an [n] × [n] grid covering ±[halfM] metres around the frame's centre, in metres. Points with no terrain data
 * take the mean of the known ones, so a missing corner sits flat instead of dropping to sea level; [known] says how many were real.
 */
class HeightGrid(val frame: LocalFrame, val n: Int, val halfM: Double, val h: DoubleArray, val known: Int) {
    val step get() = 2 * halfM / (n - 1)
    val min = h.minOrNull() ?: 0.0
    val max = h.maxOrNull() ?: 0.0
    fun xOf(i: Int) = -halfM + i * step
    fun yOf(j: Int) = -halfM + j * step
    operator fun get(i: Int, j: Int) = h[j * n + i]

    /** Bilinear ground height at local [x], [y]; the edge value outside the grid. */
    fun at(x: Double, y: Double): Double {
        val fx = ((x + halfM) / step).coerceIn(0.0, n - 1.0); val fy = ((y + halfM) / step).coerceIn(0.0, n - 1.0)
        val i = min(floor(fx).toInt(), n - 2); val j = min(floor(fy).toInt(), n - 2)
        val u = fx - i; val v = fy - j
        return (1 - u) * (1 - v) * get(i, j) + u * (1 - v) * get(i + 1, j) + (1 - u) * v * get(i, j + 1) + u * v * get(i + 1, j + 1)
    }

    companion object {
        fun sample(frame: LocalFrame, n: Int, halfM: Double, elevation: (Double, Double) -> Double?): HeightGrid {
            require(n >= 2)
            val step = 2 * halfM / (n - 1)
            val raw = DoubleArray(n * n) { k ->
                val i = k % n; val j = k / n
                elevation(frame.lat(-halfM + j * step), frame.lon(-halfM + i * step))?.takeIf { it.isFinite() && it > -500 && it < 9_000 } ?: Double.NaN
            }
            val real = raw.filter { !it.isNaN() }
            val fill = if (real.isEmpty()) 0.0 else real.average()
            return HeightGrid(frame, n, halfM, DoubleArray(n * n) { if (raw[it].isNaN()) fill else raw[it] }, real.size)
        }
    }
}

/** A point on screen: [x], [y] in pixels and [depth] from the camera (bigger is farther). */
data class P2(val x: Float, val y: Float, val depth: Float)

/**
 * The orbit camera: it looks at ([lookX], [lookY]) metres from the centre (the centre itself unless a flythrough moves it) from
 * [yawDeg] (0 = from the south, looking north), [pitchDeg] above the horizon, at [distance] grid half-widths away. Heights are
 * drawn [exaggeration] times their true size.
 */
data class Orbit(val yawDeg: Double = 20.0, val pitchDeg: Double = 38.0, val distance: Double = 2.6, val exaggeration: Double = 2.0,
                 val lookX: Double = 0.0, val lookY: Double = 0.0) {
    fun turned(dx: Float, dy: Float) = copy(yawDeg = (yawDeg - dx * 0.35) % 360.0, pitchDeg = (pitchDeg + dy * 0.25).coerceIn(8.0, 85.0))
    fun zoomed(f: Float) = copy(distance = (distance / f).coerceIn(0.6, 6.0))

    companion object {
        /** Straight down, north up. */
        val TOP = Orbit(yawDeg = 0.0, pitchDeg = 85.0, distance = 2.6)
        /** The opening view. */
        val OBLIQUE = Orbit()
        /** Low over the ground, for ridgelines. */
        val LOW = Orbit(yawDeg = 20.0, pitchDeg = 12.0, distance = 2.2)
    }

    /** Projects local metres ([x] east, [y] north, [z] up) for a grid of half-width [halfM] onto a [w] × [h] view; null if behind. */
    fun project(x: Double, y: Double, z: Double, halfM: Double, zMid: Double, w: Float, h: Float): P2? {
        val s = 1.0 / halfM
        val px = (x - lookX) * s; val py = (y - lookY) * s; val pz = (z - zMid) * s * exaggeration
        val yaw = yawDeg * PI / 180; val p = pitchDeg * PI / 180
        val xr = px * cos(yaw) - py * sin(yaw)
        val yr = px * sin(yaw) + py * cos(yaw)
        val depth = yr * cos(p) - pz * sin(p) + distance
        if (depth < 0.05) return null
        val sx = xr
        val sy = yr * sin(p) + pz * cos(p)
        val f = min(w, h) * 0.62 * distance
        return P2((w / 2 + f * sx / depth).toFloat(), (h / 2 - f * sy / depth).toFloat(), depth.toFloat())
    }
}

/** Colours for the ground. */
object Shade {
    /** Light on a slope with surface normal ([nx], [ny], [nz]) from a sun in the north-west, 40° up: 0.35 in shadow to 1. */
    fun light(nx: Double, ny: Double, nz: Double): Double {
        val lx = -0.54; val ly = 0.54; val lz = 0.64
        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-9)
        return 0.35 + 0.65 * max(0.0, (nx * lx + ny * ly + nz * lz) / len)
    }

    /** Height colour from low ([t] = 0, green) through tan and brown to pale rock (1), as 0xRRGGBB. */
    fun height(t: Double): Int {
        val stops = listOf(0.0 to 0x3E7B47, 0.35 to 0x8FA65A, 0.6 to 0xB59A62, 0.82 to 0x8C6E50, 1.0 to 0xE8E2D6)
        val c = t.coerceIn(0.0, 1.0)
        val k = stops.indexOfFirst { it.first >= c }.coerceAtLeast(1)
        val (t0, a) = stops[k - 1]; val (t1, b) = stops[k]
        return mix(a, b, if (t1 > t0) (c - t0) / (t1 - t0) else 0.0)
    }

    fun mix(a: Int, b: Int, t: Double): Int {
        fun ch(v: Int, sh: Int) = (v shr sh) and 0xff
        fun m(sh: Int) = (ch(a, sh) + (ch(b, sh) - ch(a, sh)) * t).toInt().coerceIn(0, 255)
        return (m(16) shl 16) or (m(8) shl 8) or m(0)
    }

    fun scale(c: Int, f: Double): Int = mix(0, c, f.coerceIn(0.0, 1.2).coerceAtMost(1.0))
}

/** The ground as quads for one camera, back to front so nearer ones paint over farther ones: 8 floats (x, y × 4 corners) and one colour per quad. */
class GroundMesh(val positions: FloatArray, val colors: IntArray) { val size get() = colors.size }

object Ground {
    /** The Relief Atlas look: one teal, lit by slope, with lighter lines every [contourM] metres and darker walls round the block. */
    const val TEAL_DARK = 0x123B44
    const val TEAL_LIGHT = 0xB9F2EC
    const val WALL = 0x0F2630

    /**
     * Builds the ground mesh: the surface, then side walls down to a base below the lowest point. [tint] may give a 0xRRGGBB colour
     * for the quad whose south-west corner is (i, j) (a prediction layer under it), mixed 60 % over the ground colour. Quads with a
     * corner behind the camera are left out.
     */
    fun mesh(g: HeightGrid, o: Orbit, w: Float, h: Float, contourM: Double = contourStep(g.max - g.min),
             tint: (Int, Int) -> Int? = { _, _ -> null }): GroundMesh {
        val n = g.n
        val zMid = (g.min + g.max) / 2
        val span = (g.max - g.min).coerceAtLeast(1.0)
        val base = g.min - span * 0.25 - 20
        fun pt(i: Int, j: Int, z: Double) = o.project(g.xOf(i), g.yOf(j), z, g.halfM, zMid, w, h)
        val top = arrayOfNulls<P2>(n * n)
        for (j in 0 until n) for (i in 0 until n) top[j * n + i] = pt(i, j, g[i, j])
        class Quad(val p: Array<P2>, val depth: Float, val rgb: Int)
        val quads = ArrayList<Quad>(n * n + 4 * n)
        val st = g.step * 2 / o.exaggeration.coerceAtLeast(0.1)
        for (j in 0 until n - 1) for (i in 0 until n - 1) {
            val a = top[j * n + i] ?: continue; val b = top[j * n + i + 1] ?: continue
            val c = top[(j + 1) * n + i] ?: continue; val d = top[(j + 1) * n + i + 1] ?: continue
            val nx = -(g[i + 1, j] - g[i, j] + g[i + 1, j + 1] - g[i, j + 1]); val ny = -(g[i, j + 1] - g[i, j] + g[i + 1, j + 1] - g[i + 1, j])
            val light = Shade.light(nx, ny, st)
            val hs = doubleArrayOf(g[i, j], g[i + 1, j], g[i, j + 1], g[i + 1, j + 1])
            val lift = 0.15 * ((hs.average() - g.min) / span)
            var col = Shade.mix(TEAL_DARK, TEAL_LIGHT, (light - 0.35) / 0.65 * 0.85 + lift)
            if (contourM > 0 && floor(hs.min() / contourM) != floor(hs.max() / contourM)) col = Shade.mix(col, 0xFFFFFF, 0.28)
            tint(i, j)?.let { col = Shade.mix(col, it, 0.6) }
            quads += Quad(arrayOf(a, b, d, c), (a.depth + b.depth + c.depth + d.depth) / 4, col)
        }
        // Walls: each edge strip from the ground down to the base.
        fun wall(i0: Int, j0: Int, i1: Int, j1: Int, shade: Double) {
            val a = top[j0 * n + i0] ?: return; val b = top[j1 * n + i1] ?: return
            val c = pt(i1, j1, base) ?: return; val d = pt(i0, j0, base) ?: return
            quads += Quad(arrayOf(a, b, c, d), (a.depth + b.depth + c.depth + d.depth) / 4 + 1e-4f, Shade.scale(WALL, shade))
        }
        for (k in 0 until n - 1) {
            wall(k, 0, k + 1, 0, 1.0); wall(k, n - 1, k + 1, n - 1, 0.8)
            wall(0, k, 0, k + 1, 0.9); wall(n - 1, k, n - 1, k + 1, 0.7)
        }
        quads.sortByDescending { it.depth }
        val pos = FloatArray(quads.size * 8); val col = IntArray(quads.size)
        quads.forEachIndexed { q, quad ->
            quad.p.forEachIndexed { k, p -> pos[q * 8 + k * 2] = p.x; pos[q * 8 + k * 2 + 1] = p.y }
            col[q] = quad.rgb
        }
        return GroundMesh(pos, col)
    }

    /** A round contour interval giving roughly eight lines over [span] metres. */
    fun contourStep(span: Double): Double {
        val raw = (span / 8).coerceAtLeast(1.0)
        val mag = listOf(1.0, 2.0, 5.0, 10.0, 20.0, 25.0, 50.0, 100.0, 200.0, 250.0, 500.0, 1000.0)
        return mag.firstOrNull { it >= raw } ?: 1000.0
    }
}

/** Astra's sample-dot bands: ≥ 0 dB, −6 to < 0 dB, < −6 dB, and no SNR (heard nothing or no value). 0xRRGGBB. */
fun snrBand(snr: Double?): Int = when {
    snr == null || !snr.isFinite() -> 0x8190A3
    snr >= 0 -> 0x71F3CD
    snr >= -6 -> 0x72BDFF
    else -> 0xFFBC70
}
