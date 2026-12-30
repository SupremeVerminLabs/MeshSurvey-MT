package meshsurvey.core.hardware

import kotlin.math.max
import kotlin.math.min

/**
 * Where to put the small name tag under each slot circle on the builder's board so tags never sit on top of each other or
 * on another circle. Pure screen geometry (pixels), kept here so it can be tested without a screen.
 */
object MarkerLayout {
    /** A slot circle: centre and radius in pixels. */
    class Circle(val x: Float, val y: Float, val r: Float)

    /** A tag's top-left corner, or null when no spot is free (the tag is then left out and the circle keeps its letter). */
    class Spot(val x: Float, val y: Float)

    /**
     * For each circle in [circles] with a tag of [sizes] (width, height; null = no tag), the first free spot of: below,
     * above, right, left, clamped inside [width] × [height]. Tags already placed, and every circle, count as taken. [gap]
     * is the space kept between a circle and its tag.
     */
    fun place(circles: List<Circle>, sizes: List<Pair<Float, Float>?>, width: Float, height: Float, gap: Float = 4f): List<Spot?> {
        val taken = ArrayList<FloatArray>() // l, t, r, b
        circles.forEach { c -> taken += floatArrayOf(c.x - c.r, c.y - c.r, c.x + c.r, c.y + c.r) }
        return circles.mapIndexed { i, c ->
            val (w, h) = sizes.getOrNull(i) ?: return@mapIndexed null
            val tries = listOf(
                c.x - w / 2 to c.y + c.r + gap,          // below
                c.x - w / 2 to c.y - c.r - gap - h,      // above
                c.x + c.r + gap to c.y - h / 2,          // right
                c.x - c.r - gap - w to c.y - h / 2,      // left
            )
            val pick = tries.map { (x, y) -> clamp(x, 0f, width - w) to clamp(y, 0f, height - h) }.firstOrNull { (x, y) ->
                val box = floatArrayOf(x, y, x + w, y + h)
                taken.withIndex().none { (j, t) -> j != i && overlaps(box, t) }
            } ?: return@mapIndexed null
            taken += floatArrayOf(pick.first, pick.second, pick.first + w, pick.second + h)
            Spot(pick.first, pick.second)
        }
    }

    /**
     * Slot circles pushed apart until none touches another (keeping [gap] between them), each staying inside
     * [width] × [height]. On a small board, or with the picker sheet open, slots sit closer than the 44 dp circles.
     */
    fun separate(circles: List<Circle>, width: Float, height: Float, gap: Float = 4f): List<Circle> {
        val x = FloatArray(circles.size) { circles[it].x }; val y = FloatArray(circles.size) { circles[it].y }
        repeat(12) {
            for (i in circles.indices) for (j in i + 1 until circles.size) {
                val need = circles[i].r + circles[j].r + gap
                var dx = x[j] - x[i]; var dy = y[j] - y[i]
                var d = kotlin.math.hypot(dx, dy)
                if (d >= need) continue
                if (d < 0.01f) { dx = 0f; dy = 1f; d = 1f } // same spot: split them up and down
                val push = (need - d) / 2f
                x[i] -= dx / d * push; y[i] -= dy / d * push; x[j] += dx / d * push; y[j] += dy / d * push
            }
            for (i in circles.indices) { val r = circles[i].r; x[i] = clamp(x[i], r, width - r); y[i] = clamp(y[i], r, height - r) }
        }
        return circles.mapIndexed { i, c -> Circle(x[i], y[i], c.r) }
    }

    /** The outline of [points] (x, y pairs): the smallest convex polygon around them, counter-clockwise on screen. */
    fun hull(points: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        val p = points.distinct().sortedWith(compareBy({ it.first }, { it.second }))
        if (p.size < 3) return p
        fun cross(o: Pair<Float, Float>, a: Pair<Float, Float>, b: Pair<Float, Float>) =
            (a.first - o.first) * (b.second - o.second) - (a.second - o.second) * (b.first - o.first)
        val lower = ArrayList<Pair<Float, Float>>()
        for (q in p) { while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), q) <= 0) lower.removeAt(lower.size - 1); lower += q }
        val upper = ArrayList<Pair<Float, Float>>()
        for (q in p.reversed()) { while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), q) <= 0) upper.removeAt(upper.size - 1); upper += q }
        return lower.dropLast(1) + upper.dropLast(1)
    }

    private fun clamp(v: Float, lo: Float, hi: Float) = min(max(v, lo), max(lo, hi))
    private fun overlaps(a: FloatArray, b: FloatArray) = a[0] < b[2] && a[2] > b[0] && a[1] < b[3] && a[3] > b[1]
}
