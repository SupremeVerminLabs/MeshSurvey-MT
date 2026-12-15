package meshsurvey.core.toolkit

import meshsurvey.core.map.Grid
import kotlin.math.abs
import kotlin.math.cos

/**
 * Keyboard stepping between squares that hold data (toolkit M2, Windows inspector): from the selected square, the nearest
 * square whose centre lies within 45° of the arrow's direction. Squares with no data are skipped, so an arrow never lands on
 * empty map.
 */
object CellNav {
    enum class Dir(val dx: Int, val dy: Int) { UP(0, 1), DOWN(0, -1), LEFT(-1, 0), RIGHT(1, 0) }

    fun next(grid: Grid, keys: Collection<Long>, from: Long, dir: Dir): Long? {
        val o = grid.bounds(from)
        val kx = cos(o.centerLat * kotlin.math.PI / 180)
        var best: Long? = null; var bestD = Double.MAX_VALUE
        for (k in keys) {
            if (k == from) continue
            val b = grid.bounds(k)
            val east = (b.centerLon - o.centerLon) * kx; val north = b.centerLat - o.centerLat
            val along = east * dir.dx + north * dir.dy
            val across = abs(east * dir.dy) + abs(north * dir.dx)
            if (along <= 0 || across > along) continue
            val d = along * along + across * across
            if (d < bestD) { bestD = d; best = k }
        }
        return best
    }
}
