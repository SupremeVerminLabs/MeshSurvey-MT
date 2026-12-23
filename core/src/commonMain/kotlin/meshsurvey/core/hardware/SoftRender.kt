package meshsurvey.core.hardware

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A small software renderer for part previews: flat-shaded triangles with a depth buffer, orthographic camera, two lights and
 * a simple metal/roughness response. It needs no GPU or 3D library, so the same picture comes out on Android, Windows and in
 * CI. It is a checking tool for scale, orientation and placement, not the final catalog look (Astra's renders are that).
 */
class PartScene {
    internal var pos = FloatArray(9 * 1024); internal var n = 0
    internal var col = FloatArray(3 * 1024); internal var metal = FloatArray(1024); internal var rough = FloatArray(1024)
    /** Triangles in the scene. */
    val triangleCount: Int get() = n

    private fun ensure(tris: Int) {
        if (n + tris <= metal.size) return
        val cap = max(metal.size * 2, n + tris)
        pos = pos.copyOf(cap * 9); col = col.copyOf(cap * 3); metal = metal.copyOf(cap); rough = rough.copyOf(cap)
    }

    private fun tri(ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double, cx: Double, cy: Double, cz: Double, m: GlbMaterial) {
        ensure(1)
        val o = n * 9
        pos[o] = ax.toFloat(); pos[o + 1] = ay.toFloat(); pos[o + 2] = az.toFloat()
        pos[o + 3] = bx.toFloat(); pos[o + 4] = by.toFloat(); pos[o + 5] = bz.toFloat()
        pos[o + 6] = cx.toFloat(); pos[o + 7] = cy.toFloat(); pos[o + 8] = cz.toFloat()
        col[n * 3] = m.r; col[n * 3 + 1] = m.g; col[n * 3 + 2] = m.b; metal[n] = m.metallic; rough[n] = m.roughness
        n++
    }

    /** Adds [model] (file units × [scale] = metres), turned [yawDeg] about +Y and then moved by [offset] metres. */
    fun add(model: GlbModel, scale: Double = 1.0, yawDeg: Int = 0, offset: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0)) {
        ensure(model.triangles)
        val fallback = GlbMaterial("default", 0.6f, 0.6f, 0.6f, 1f, 0f, 0.6f)
        for (p in model.primitives) {
            val m = model.materials.getOrNull(p.material) ?: fallback
            val v = p.positions
            fun at(i: Int, out: DoubleArray) {
                val (x, z) = PartCheck.rotY(v[i * 3] * scale, v[i * 3 + 2] * scale, yawDeg)
                out[0] = x + offset[0]; out[1] = v[i * 3 + 1] * scale + offset[1]; out[2] = z + offset[2]
            }
            val a = DoubleArray(3); val b = DoubleArray(3); val c = DoubleArray(3)
            var t = 0
            while (t < p.indices.size) {
                at(p.indices[t], a); at(p.indices[t + 1], b); at(p.indices[t + 2], c)
                tri(a[0], a[1], a[2], b[0], b[1], b[2], c[0], c[1], c[2], m)
                t += 3
            }
        }
    }

    /**
     * Adds [model] (file units × [scale] = metres) moved by [m], a 4 × 4 transform written row by row that multiplies column
     * vectors (world = m × local). Used for modules on base slots.
     */
    fun addTransformed(model: GlbModel, scale: Double, m: DoubleArray) {
        require(m.size == 16)
        ensure(model.triangles)
        val fallback = GlbMaterial("default", 0.6f, 0.6f, 0.6f, 1f, 0f, 0.6f)
        for (p in model.primitives) {
            val mat = model.materials.getOrNull(p.material) ?: fallback
            val v = p.positions
            fun at(i: Int, out: DoubleArray) {
                val x = v[i * 3] * scale; val y = v[i * 3 + 1] * scale; val z = v[i * 3 + 2] * scale
                for (r in 0..2) out[r] = m[r * 4] * x + m[r * 4 + 1] * y + m[r * 4 + 2] * z + m[r * 4 + 3]
            }
            val a = DoubleArray(3); val b = DoubleArray(3); val c = DoubleArray(3)
            var t = 0
            while (t < p.indices.size) {
                at(p.indices[t], a); at(p.indices[t + 1], b); at(p.indices[t + 2], c)
                tri(a[0], a[1], a[2], b[0], b[1], b[2], c[0], c[1], c[2], mat)
                t += 3
            }
        }
    }

    /** Adds an axis-aligned box from [lo] to [hi] (metres), for placeholder boards and sockets. */
    fun addBox(lo: DoubleArray, hi: DoubleArray, m: GlbMaterial) {
        val x = doubleArrayOf(lo[0], hi[0]); val y = doubleArrayOf(lo[1], hi[1]); val z = doubleArrayOf(lo[2], hi[2])
        fun q(a: IntArray, b: IntArray, c: IntArray, d: IntArray) {
            tri(x[a[0]], y[a[1]], z[a[2]], x[b[0]], y[b[1]], z[b[2]], x[c[0]], y[c[1]], z[c[2]], m)
            tri(x[a[0]], y[a[1]], z[a[2]], x[c[0]], y[c[1]], z[c[2]], x[d[0]], y[d[1]], z[d[2]], m)
        }
        for (axis in 0..2) for (side in 0..1) {
            val u = (axis + 1) % 3; val w = (axis + 2) % 3
            fun c(i: Int, j: Int) = IntArray(3).also { it[axis] = side; it[u] = i; it[w] = j }
            q(c(0, 0), c(1, 0), c(1, 1), c(0, 1))
        }
    }

    val triangles get() = n
}

/** Orthographic view: looking at [target] from [azimuthDeg] around +Y (0 = from +Z) and [elevationDeg] above the XZ plane. */
class PartCamera(val target: DoubleArray, val azimuthDeg: Double, val elevationDeg: Double, val pixelsPerMm: Double)

class PartImage(val width: Int, val height: Int, val argb: IntArray,
                /** Screen position of the origin and of the +X, +Y, +Z gizmo tips, as x,y pairs; null when there is no gizmo. */
                val gizmo: FloatArray?)

object SoftRender {
    /** Light grey studio background: the part's dark solder mask stays readable against it. */
    const val BACKGROUND = 0xFFDADDD6.toInt()

    /**
     * Draws [scene] at [width] × [height]. [supersample] 2 smooths edges at four times the work. [gizmoMm] draws X red,
     * Y green, Z blue axes of that length from the world origin, on top of the part.
     */
    fun render(scene: PartScene, cam: PartCamera, width: Int, height: Int, supersample: Int = 2, gizmoMm: Double = 0.0,
               background: Int = BACKGROUND): PartImage {
        val ss = supersample.coerceIn(1, 3)
        val w = width * ss; val h = height * ss
        val (f, sxDir, syDir) = basis(cam.azimuthDeg, cam.elevationDeg)
        val fx = f[0]; val fy = f[1]; val fz = f[2]
        val k = cam.pixelsPerMm * 1000.0 * ss
        val cx = w / 2.0; val cy = h / 2.0
        val t = cam.target
        fun sx(x: Double, y: Double, z: Double) = cx + ((x - t[0]) * sxDir[0] + (y - t[1]) * sxDir[1] + (z - t[2]) * sxDir[2]) * k
        fun sy(x: Double, y: Double, z: Double) = cy - ((x - t[0]) * syDir[0] + (y - t[1]) * syDir[1] + (z - t[2]) * syDir[2]) * k
        fun depth(x: Double, y: Double, z: Double) = (x - t[0]) * fx + (y - t[1]) * fy + (z - t[2]) * fz

        val zbuf = FloatArray(w * h) { Float.MAX_VALUE }
        val r = FloatArray(w * h); val g = FloatArray(w * h); val b = FloatArray(w * h); val a = FloatArray(w * h)
        // lights in world axes (towards the light), unit length
        val key = norm(-0.45, 0.80, 0.55); val fill = norm(0.65, 0.35, -0.30)
        val vx = -fx; val vy = -fy; val vz = -fz // towards the viewer
        val p = scene.pos
        for (i in 0 until scene.n) {
            val o = i * 9
            val ax = p[o].toDouble(); val ay = p[o + 1].toDouble(); val az0 = p[o + 2].toDouble()
            val bx = p[o + 3].toDouble(); val by = p[o + 4].toDouble(); val bz = p[o + 5].toDouble()
            val qx = p[o + 6].toDouble(); val qy = p[o + 7].toDouble(); val qz = p[o + 8].toDouble()
            var nx = (by - ay) * (qz - az0) - (bz - az0) * (qy - ay)
            var ny = (bz - az0) * (qx - ax) - (bx - ax) * (qz - az0)
            var nz = (bx - ax) * (qy - ay) - (by - ay) * (qx - ax)
            val nl = sqrt(nx * nx + ny * ny + nz * nz); if (nl < 1e-18) continue
            nx /= nl; ny /= nl; nz /= nl
            if (nx * vx + ny * vy + nz * vz < 0) { nx = -nx; ny = -ny; nz = -nz } // double sided
            val shade = shade(scene, i, nx, ny, nz, key, fill, vx, vy, vz)
            val x0 = sx(ax, ay, az0); val y0 = sy(ax, ay, az0); val d0 = depth(ax, ay, az0)
            val x1 = sx(bx, by, bz); val y1 = sy(bx, by, bz); val d1 = depth(bx, by, bz)
            val x2 = sx(qx, qy, qz); val y2 = sy(qx, qy, qz); val d2 = depth(qx, qy, qz)
            val area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0)
            if (abs(area) < 1e-12) continue
            val minX = max(0, floor(min(x0, min(x1, x2))).toInt()); val maxX = min(w - 1, ceil(max(x0, max(x1, x2))).toInt())
            val minY = max(0, floor(min(y0, min(y1, y2))).toInt()); val maxY = min(h - 1, ceil(max(y0, max(y1, y2))).toInt())
            for (py in minY..maxY) {
                val yc = py + 0.5
                for (px in minX..maxX) {
                    val xc = px + 0.5
                    val w0 = ((x1 - xc) * (y2 - yc) - (x2 - xc) * (y1 - yc)) / area
                    val w1 = ((x2 - xc) * (y0 - yc) - (x0 - xc) * (y2 - yc)) / area
                    val w2 = 1 - w0 - w1
                    if (w0 < -1e-9 || w1 < -1e-9 || w2 < -1e-9) continue
                    val d = (w0 * d0 + w1 * d1 + w2 * d2).toFloat()
                    val idx = py * w + px
                    if (d < zbuf[idx]) { zbuf[idx] = d; r[idx] = shade[0]; g[idx] = shade[1]; b[idx] = shade[2]; a[idx] = 1f }
                }
            }
        }
        // gizmo: drawn over the part so it never hides inside it
        var giz: FloatArray? = null
        if (gizmoMm > 0) {
            val L = gizmoMm / 1000.0
            val tips = arrayOf(doubleArrayOf(L, 0.0, 0.0), doubleArrayOf(0.0, L, 0.0), doubleArrayOf(0.0, 0.0, L))
            val colors = arrayOf(floatArrayOf(0.85f, 0.08f, 0.06f), floatArrayOf(0.05f, 0.55f, 0.08f), floatArrayOf(0.06f, 0.20f, 0.90f))
            val ox = sx(0.0, 0.0, 0.0); val oy = sy(0.0, 0.0, 0.0)
            giz = FloatArray(8); giz[0] = (ox / ss).toFloat(); giz[1] = (oy / ss).toFloat()
            for (ax in 0..2) {
                val e = tips[ax]
                val ex = sx(e[0], e[1], e[2]); val ey = sy(e[0], e[1], e[2])
                giz[2 + ax * 2] = (ex / ss).toFloat(); giz[3 + ax * 2] = (ey / ss).toFloat()
                line(ox, oy, ex, ey, 1.6 * ss, w, h) { idx -> r[idx] = lin(colors[ax][0]); g[idx] = lin(colors[ax][1]); b[idx] = lin(colors[ax][2]); a[idx] = 1f }
            }
            disc(ox, oy, 3.0 * ss, w, h) { idx -> r[idx] = 0.02f; g[idx] = 0.02f; b[idx] = 0.02f; a[idx] = 1f }
        }
        // downsample, light tone curve, sRGB
        val bgA = (background ushr 24 and 0xFF) / 255f
        val bgR = lin((background shr 16 and 0xFF) / 255f); val bgG = lin((background shr 8 and 0xFF) / 255f); val bgB = lin((background and 0xFF) / 255f)
        val out = IntArray(width * height)
        val inv = 1f / (ss * ss)
        for (y in 0 until height) for (x in 0 until width) {
            var sr = 0f; var sg = 0f; var sb = 0f; var sa = 0f
            for (j in 0 until ss) for (i in 0 until ss) {
                val idx = (y * ss + j) * w + x * ss + i
                sr += r[idx] * a[idx]; sg += g[idx] * a[idx]; sb += b[idx] * a[idx]; sa += a[idx]
            }
            sr *= inv; sg *= inv; sb *= inv; sa *= inv
            val fr = sr + bgR * (1 - sa); val fg = sg + bgG * (1 - sa); val fb = sb + bgB * (1 - sa)
            val alpha = sa + bgA * (1 - sa)
            out[y * width + x] = ((alpha * 255 + 0.5f).toInt().coerceIn(0, 255) shl 24) or (srgb(fr) shl 16) or (srgb(fg) shl 8) or srgb(fb)
        }
        return PartImage(width, height, out, giz)
    }

    /** Where world point [p] (metres) lands in a [width] × [height] picture drawn with [cam]: x, y in pixels, then depth. */
    fun toScreen(cam: PartCamera, width: Int, height: Int, p: DoubleArray): DoubleArray {
        val (f, rt, up) = basis(cam.azimuthDeg, cam.elevationDeg)
        val k = cam.pixelsPerMm * 1000.0; val t = cam.target
        val dx = p[0] - t[0]; val dy = p[1] - t[1]; val dz = p[2] - t[2]
        return doubleArrayOf(width / 2.0 + (dx * rt[0] + dy * rt[1] + dz * rt[2]) * k, height / 2.0 - (dx * up[0] + dy * up[1] + dz * up[2]) * k,
            dx * f[0] + dy * f[1] + dz * f[2])
    }

    /** Pixels per mm that fit [scene] into [width] × [height] with [margin] (0.1 = 10 % each side) from this camera angle. */
    fun fit(scene: PartScene, azimuthDeg: Double, elevationDeg: Double, width: Int, height: Int, margin: Double = 0.12): Pair<DoubleArray, Double> {
        if (scene.n == 0) return doubleArrayOf(0.0, 0.0, 0.0) to 10.0
        val (_, rt, up) = basis(azimuthDeg, elevationDeg)
        var minS = Double.MAX_VALUE; var maxS = -Double.MAX_VALUE; var minT = Double.MAX_VALUE; var maxT = -Double.MAX_VALUE
        val lo = DoubleArray(3) { Double.MAX_VALUE }; val hi = DoubleArray(3) { -Double.MAX_VALUE }
        for (i in 0 until scene.n * 3) {
            val x = scene.pos[i * 3].toDouble(); val y = scene.pos[i * 3 + 1].toDouble(); val z = scene.pos[i * 3 + 2].toDouble()
            val s = x * rt[0] + y * rt[1] + z * rt[2]; val t = x * up[0] + y * up[1] + z * up[2]
            minS = min(minS, s); maxS = max(maxS, s); minT = min(minT, t); maxT = max(maxT, t)
            lo[0] = min(lo[0], x); lo[1] = min(lo[1], y); lo[2] = min(lo[2], z); hi[0] = max(hi[0], x); hi[1] = max(hi[1], y); hi[2] = max(hi[2], z)
        }
        val ppmm = min(width * (1 - 2 * margin) / max((maxS - minS) * 1000, 1e-6), height * (1 - 2 * margin) / max((maxT - minT) * 1000, 1e-6))
        return DoubleArray(3) { (lo[it] + hi[it]) / 2 } to ppmm
    }

    /**
     * Camera axes for an orbit angle: f from the camera toward the target, screen right and screen up. Azimuth 0 looks from +Z
     * (+X to the right); elevation 90 looks straight down with +Z toward the bottom of the screen.
     */
    fun basis(azimuthDeg: Double, elevationDeg: Double): Triple<DoubleArray, DoubleArray, DoubleArray> {
        val az = azimuthDeg * PI / 180; val el = elevationDeg.coerceIn(-90.0, 90.0) * PI / 180
        val f = doubleArrayOf(-sin(az) * cos(el), -sin(el), -cos(az) * cos(el))
        val r = doubleArrayOf(cos(az), 0.0, -sin(az))
        val u = doubleArrayOf(-r[2] * f[1], r[2] * f[0] - r[0] * f[2], r[0] * f[1])
        return Triple(f, r, u)
    }

    private fun shade(s: PartScene, i: Int, nx: Double, ny: Double, nz: Double, key: DoubleArray, fill: DoubleArray,
                      vx: Double, vy: Double, vz: Double): FloatArray {
        val m = s.metal[i].toDouble().coerceIn(0.0, 1.0); val rough = s.rough[i].toDouble().coerceIn(0.05, 1.0)
        val base = doubleArrayOf(s.col[i * 3].toDouble(), s.col[i * 3 + 1].toDouble(), s.col[i * 3 + 2].toDouble())
        val dk = max(0.0, nx * key[0] + ny * key[1] + nz * key[2]); val df = max(0.0, nx * fill[0] + ny * fill[1] + nz * fill[2])
        val sky = 0.5 + 0.5 * ny // hemisphere: brighter facing up
        val diffuse = 0.95 * dk + 0.35 * df + 0.22 * sky + 0.06
        val exp = (2.0 / (rough * rough * rough * rough) - 2).coerceIn(4.0, 400.0)
        fun spec(l: DoubleArray): Double {
            val hx = l[0] + vx; val hy = l[1] + vy; val hz = l[2] + vz; val hl = sqrt(hx * hx + hy * hy + hz * hz)
            val nh = max(0.0, (nx * hx + ny * hy + nz * hz) / hl)
            return nh.pow(exp) * (exp + 8) / (8 * PI)
        }
        val sp = (spec(key) * 0.9 + spec(fill) * 0.3).coerceAtMost(12.0)
        // metals have no diffuse colour; a fake surrounding (sky over a darker floor) stands in for reflections
        val env = 0.18 + 0.30 * sky
        return FloatArray(3) { c ->
            val f0 = 0.04 * (1 - m) + base[c] * m
            val d = base[c] * (1 - m) * diffuse
            (d + f0 * (sp * 0.25 + env * (0.4 + 1.2 * m))).toFloat()
        }
    }

    private inline fun line(x0: Double, y0: Double, x1: Double, y1: Double, halfWidth: Double, w: Int, h: Int, set: (Int) -> Unit) {
        val dx = x1 - x0; val dy = y1 - y0; val len2 = dx * dx + dy * dy
        val minX = max(0, floor(min(x0, x1) - halfWidth).toInt()); val maxX = min(w - 1, ceil(max(x0, x1) + halfWidth).toInt())
        val minY = max(0, floor(min(y0, y1) - halfWidth).toInt()); val maxY = min(h - 1, ceil(max(y0, y1) + halfWidth).toInt())
        for (py in minY..maxY) for (px in minX..maxX) {
            val qx = px + 0.5 - x0; val qy = py + 0.5 - y0
            val tt = if (len2 < 1e-12) 0.0 else ((qx * dx + qy * dy) / len2).coerceIn(0.0, 1.0)
            val ex = qx - tt * dx; val ey = qy - tt * dy
            if (ex * ex + ey * ey <= halfWidth * halfWidth) set(py * w + px)
        }
    }

    private inline fun disc(x: Double, y: Double, rad: Double, w: Int, h: Int, set: (Int) -> Unit) = line(x, y, x, y, rad, w, h, set)

    private fun norm(x: Double, y: Double, z: Double): DoubleArray { val l = sqrt(x * x + y * y + z * z); return doubleArrayOf(x / l, y / l, z / l) }
    private fun lin(c: Float) = c.toDouble().pow(2.2).toFloat()
    private fun srgb(c: Float): Int {
        val v = c.toDouble().coerceAtLeast(0.0); val t = v / (1 + v * 0.15) // gentle roll-off for highlights
        return (t.coerceIn(0.0, 1.0).pow(1 / 2.2) * 255 + 0.5).toInt().coerceIn(0, 255)
    }
}
