package meshsurvey.core.toolkit

import meshsurvey.core.map.Grid
import meshsurvey.core.model.Observation
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.util.Geo
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos

/**
 * A defined route to limit a comparison to (toolkit, spec 2/3 "optional defined route"): the map squares a recorded trip passed
 * through, widened by [widthCells] squares on every side so a slightly different line on the next drive still counts. Gaps
 * between far-apart GPS points are filled in a straight line. Only positions with the radio ready count as the route.
 */
object Corridor {
    fun cells(grid: Grid, route: List<TrackPoint>, widthCells: Int = 1): Set<Long> {
        val pts = route.filter { it.radioReady }.sortedBy { it.ms }
        val out = HashSet<Long>()
        val dLat = grid.sizeM / 111_320.0
        fun add(lat: Double, lon: Double) {
            val dLon = grid.sizeM / (111_320.0 * cos(lat * PI / 180).coerceAtLeast(0.01))
            for (dy in -widthCells..widthCells) for (dx in -widthCells..widthCells) out += grid.key(lat + dy * dLat, lon + dx * dLon)
        }
        pts.forEachIndexed { i, p ->
            add(p.lat, p.lon)
            val q = pts.getOrNull(i + 1) ?: return@forEachIndexed
            val steps = ceil(Geo.distanceM(p.lat, p.lon, q.lat, q.lon) / (grid.sizeM / 2)).toInt()
            // Fill gaps, but not across a jump so long it is a new start rather than a gap (over 5 km).
            if (steps in 2..(10_000 / grid.sizeM).toInt().coerceAtLeast(2)) for (s in 1 until steps) {
                val f = s.toDouble() / steps
                add(p.lat + (q.lat - p.lat) * f, p.lon + (q.lon - p.lon) * f)
            }
        }
        return out
    }

    /** Receptions and track points inside [corridor] (null leaves them as they are). */
    fun limit(grid: Grid, corridor: Set<Long>?, obs: List<Observation>, track: List<TrackPoint>): Pair<List<Observation>, List<TrackPoint>> =
        if (corridor == null) obs to track
        else obs.filter { it.lat != null && it.lon != null && grid.key(it.lat!!, it.lon!!) in corridor } to
            track.filter { grid.key(it.lat, it.lon) in corridor }
}
