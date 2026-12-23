package meshsurvey.core.planner

import meshsurvey.core.view3d.Ground
import meshsurvey.core.view3d.GroundMesh
import meshsurvey.core.view3d.Orbit
import meshsurvey.core.view3d.P2
import meshsurvey.core.view3d.Shade
import kotlin.math.floor

/**
 * The planner's ground mesh: the Relief Atlas look ([Ground]) with the camera aimed at any point ([cx], [cy] in local metres), so
 * the camera can follow the moving radio. Quads come back to front with one colour each; [tint] mixes a prediction colour in.
 */
object PlannerMesh {
    fun project(o: Orbit, g: AreaGrid, cx: Double, cy: Double, w: Float, h: Float, x: Double, y: Double, z: Double): P2? =
        o.project(x - cx, y - cy, z, g.halfM, (g.min + g.max) / 2, w, h)

    fun build(g: AreaGrid, o: Orbit, w: Float, h: Float, cx: Double, cy: Double, tintShare: Double = 0.6,
              tint: (Int, Int) -> Int? = { _, _ -> null }): GroundMesh {
        val n = g.n
        val span = (g.max - g.min).coerceAtLeast(1.0)
        val base = g.min - span * 0.25 - 20
        val contourM = Ground.contourStep(g.max - g.min)
        fun pt(i: Int, j: Int, z: Double) = project(o, g, cx, cy, w, h, g.xOf(i), g.yOf(j), z)
        val top = arrayOfNulls<P2>(n * n)
        for (j in 0 until n) for (i in 0 until n) top[j * n + i] = pt(i, j, g[i, j])
        val pos = ArrayList<FloatArray>(n * n + 4 * n)
        val depth = ArrayList<Float>(n * n + 4 * n)
        val col = ArrayList<Int>(n * n + 4 * n)
        fun add(p: Array<P2>, d: Float, c: Int) {
            pos += floatArrayOf(p[0].x, p[0].y, p[1].x, p[1].y, p[2].x, p[2].y, p[3].x, p[3].y); depth += d; col += c
        }
        val st = g.step * 2 / o.exaggeration.coerceAtLeast(0.1)
        for (j in 0 until n - 1) for (i in 0 until n - 1) {
            val a = top[j * n + i] ?: continue; val b = top[j * n + i + 1] ?: continue
            val c = top[(j + 1) * n + i] ?: continue; val d = top[(j + 1) * n + i + 1] ?: continue
            val nx = -(g[i + 1, j] - g[i, j] + g[i + 1, j + 1] - g[i, j + 1]); val ny = -(g[i, j + 1] - g[i, j] + g[i + 1, j + 1] - g[i + 1, j])
            val light = Shade.light(nx, ny, st)
            val lo = minOf(g[i, j], g[i + 1, j], g[i, j + 1], g[i + 1, j + 1]); val hi = maxOf(g[i, j], g[i + 1, j], g[i, j + 1], g[i + 1, j + 1])
            val lift = 0.15 * (((lo + hi) / 2 - g.min) / span)
            var rgb = Shade.mix(Ground.TEAL_DARK, Ground.TEAL_LIGHT, (light - 0.35) / 0.65 * 0.85 + lift)
            if (floor(lo / contourM) != floor(hi / contourM)) rgb = Shade.mix(rgb, 0xFFFFFF, 0.28)
            tint(i, j)?.let { rgb = Shade.mix(rgb, Shade.scale(it, 0.55 + 0.45 * light), tintShare) }
            add(arrayOf(a, b, d, c), (a.depth + b.depth + c.depth + d.depth) / 4, rgb)
        }
        fun wall(i0: Int, j0: Int, i1: Int, j1: Int, shade: Double) {
            val a = top[j0 * n + i0] ?: return; val b = top[j1 * n + i1] ?: return
            val c = pt(i1, j1, base) ?: return; val d = pt(i0, j0, base) ?: return
            add(arrayOf(a, b, c, d), (a.depth + b.depth + c.depth + d.depth) / 4 + 1e-4f, Shade.scale(Ground.WALL, shade))
        }
        for (k in 0 until n - 1) {
            wall(k, 0, k + 1, 0, 1.0); wall(k, n - 1, k + 1, n - 1, 0.8)
            wall(0, k, 0, k + 1, 0.9); wall(n - 1, k, n - 1, k + 1, 0.7)
        }
        val order = depth.indices.sortedByDescending { depth[it] }
        val out = FloatArray(order.size * 8); val cs = IntArray(order.size)
        order.forEachIndexed { q, src -> pos[src].copyInto(out, q * 8); cs[q] = col[src] }
        return GroundMesh(out, cs)
    }
}
