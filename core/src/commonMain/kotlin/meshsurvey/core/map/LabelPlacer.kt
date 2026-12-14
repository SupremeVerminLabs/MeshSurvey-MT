package meshsurvey.core.map

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.PI

/**
 * Map name labels without pile-ups (toolkit M2). Works in screen pixels after the map is turned: each label is an upright box
 * next to its marker. Labels are placed most important first (selected, then heard, then newest), each trying right, left,
 * above and below its marker, and skipped when every spot would cover another label or another marker. Same input gives the
 * same result, so labels don't jump between redraws.
 */
object LabelPlacer {
    class Cand(val id: Int, val x: Float, val y: Float, val w: Float, val h: Float, val priority: Int, val newestMs: Long = 0L,
               /** Half the marker's size: labels sit just outside it. */ val markR: Float)
    class Placed(val id: Int, val dx: Float, val dy: Float)
    class Result(val placed: List<Placed>, val hidden: Int)

    private class Box(val l: Float, val t: Float, val r: Float, val b: Float) {
        fun hits(o: Box) = l < o.r && o.l < r && t < o.b && o.t < b
    }

    /** A point in the turned frame as it lands on the screen (relative positions are all that matter here). */
    fun toScreen(x: Float, y: Float, bearingDeg: Double): Pair<Float, Float> {
        if (bearingDeg == 0.0) return x to y
        val r = -bearingDeg * PI / 180; val c = cos(r); val s = sin(r)
        return (x * c - y * s).toFloat() to (x * s + y * c).toFloat()
    }

    fun place(cands: List<Cand>, gap: Float = 2f): Result {
        val markers = cands.map { Box(it.x - it.markR, it.y - it.markR, it.x + it.markR, it.y + it.markR) }
        val taken = ArrayList<Box>()
        val out = ArrayList<Placed>()
        var hidden = 0
        val order = cands.indices.sortedWith(compareByDescending<Int> { cands[it].priority }.thenByDescending { cands[it].newestMs }.thenBy { cands[it].id })
        for (i in order) {
            val c = cands[i]
            val spots = listOf(
                c.markR + gap to -c.h / 2,                 // right
                -c.markR - gap - c.w to -c.h / 2,          // left
                -c.w / 2 to -c.markR - gap - c.h,          // above
                -c.w / 2 to c.markR + gap,                 // below
            )
            val pick = spots.firstOrNull { (dx, dy) ->
                val b = Box(c.x + dx, c.y + dy, c.x + dx + c.w, c.y + dy + c.h)
                taken.none { it.hits(b) } && markers.withIndex().none { (j, m) -> j != i && m.hits(b) }
            }
            if (pick == null) { hidden++; continue }
            taken += Box(c.x + pick.first, c.y + pick.second, c.x + pick.first + c.w, c.y + pick.second + c.h)
            out += Placed(c.id, pick.first, pick.second)
        }
        return Result(out, hidden)
    }
}
