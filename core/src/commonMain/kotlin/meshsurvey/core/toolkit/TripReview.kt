package meshsurvey.core.toolkit

import meshsurvey.core.map.Grid
import meshsurvey.core.model.Observation
import meshsurvey.core.model.SurveySession
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.store.SqlStore
import meshsurvey.core.util.Geo
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

/**
 * Trip review (toolkit, Tools > Survey): what one recorded session actually covered. Distance is summed only between usable
 * fixes, skipping jumps that would need an impossible speed. A radio gap is a stretch of at least [GAP_MS] with the radio not
 * ready (or no track at all) during the session. New squares are ones never visited before this session started. Nothing here
 * leaves the device; exporting stays a separate, explicit action.
 */
object TripReview {
    const val USABLE_ACCURACY_M = 30.0
    const val GAP_MS = 120_000L
    /** Faster than this between two fixes is treated as a GPS jump, not travel (about 250 km/h). */
    const val MAX_SPEED_MPS = 70.0

    data class Gap(val fromMs: Long, val toMs: Long) { val minutes get() = (toMs - fromMs) / 60_000.0 }

    data class Review(
        val startMs: Long, val endMs: Long, val distanceM: Double, val usableGpsShare: Double?,
        val gaps: List<Gap>, val squares: Int, val newSquares: Int, val receptions: Int, val heardNodes: Int,
        val gpsJumps: Int, val lines: List<String>,
    ) {
        val durationMs get() = endMs - startMs
    }

    /** One session's track and receptions, the earlier ones near it, and which of its senders were heard before it. */
    class Loaded(val track: List<TrackPoint>, val obs: List<Observation>, val beforeTrack: List<TrackPoint>,
                 val beforeObs: List<Observation>, val earlierNodes: Set<Long>)

    /**
     * Loads what [review] and [SurveyDebrief.build] need, shared by Trip review and the debrief. The earlier data is limited to
     * the session's area ([areaAround]) so a long log is never read whole; both only compare squares this session touched
     * and their neighbours, so the results are the same.
     */
    fun load(store: SqlStore, grid: Grid, s: SurveySession): Loaded {
        val t = store.track(sessionId = s.id)
        val o = store.observations(ObsFilter(sessionId = s.id))
        val box = areaAround(grid, t, o)
        val bt = if (box == null) emptyList() else store.track(toMs = s.startedMs, bbox = box)
        val bo = if (box == null) emptyList() else store.observations(ObsFilter(toMs = s.startedMs, bbox = box))
        return Loaded(t, o, bt, bo, store.nodesHeardBefore(s.startedMs, o.map { it.fromNode }))
    }

    /**
     * Box (latMin, latMax, lonMin, lonMax) around the positions, two grid squares wider on every side: one for the square a
     * position falls in, one for its neighbours (the debrief's "never surveyed" squares). Null when nothing has a position.
     */
    fun areaAround(grid: Grid, track: List<TrackPoint>, obs: List<Observation>): DoubleArray? {
        val lats = track.map { it.lat } + obs.mapNotNull { o -> o.lat?.takeIf { o.lon != null } }
        val lons = track.map { it.lon } + obs.mapNotNull { o -> o.lon?.takeIf { o.lat != null } }
        if (lats.isEmpty()) return null
        val dLat = 2 * grid.sizeM / 111_320.0
        val edge = minOf(89.0, maxOf(abs(lats.min()), abs(lats.max())) + dLat)
        val dLon = 2 * grid.sizeM / (111_320.0 * cos(edge * PI / 180).coerceAtLeast(0.01))
        return doubleArrayOf(lats.min() - dLat, lats.max() + dLat, lons.min() - dLon, lons.max() + dLon)
    }

    /** [before] = track points and receptions from earlier sessions, to tell new squares from ones visited already. */
    fun review(grid: Grid, startMs: Long, endMs: Long, track: List<TrackPoint>, obs: List<Observation>,
               beforeTrack: List<TrackPoint>, beforeObs: List<Observation>): Review {
        val t = track.sortedBy { it.ms }
        val usable = t.filter { (it.accuracyM ?: Double.MAX_VALUE) <= USABLE_ACCURACY_M }
        var dist = 0.0; var jumps = 0
        // A fix that would need an impossible speed is an outlier: counted, skipped, and the next fix is measured from the last good one.
        var prev: TrackPoint? = null
        for (b in usable) {
            val a = prev
            if (a == null) { prev = b; continue }
            val d = Geo.distanceM(a.lat, a.lon, b.lat, b.lon); val s = (b.ms - a.ms) / 1000.0
            if (s > 0 && d / s > MAX_SPEED_MPS) jumps++ else { dist += d; prev = b }
        }
        // Radio gaps: walk the session and note stretches with no ready track point for GAP_MS or more.
        val ready = t.filter { it.radioReady }.map { it.ms }
        val gaps = ArrayList<Gap>()
        var last = startMs
        for (ms in ready + endMs) { if (ms - last >= GAP_MS) gaps += Gap(last, ms); last = maxOf(last, ms) }
        val visited = (t.filter { it.radioReady }.map { grid.key(it.lat, it.lon) } +
            obs.mapNotNull { o -> o.lat?.let { la -> o.lon?.let { lo -> grid.key(la, lo) } } }).toSet()
        val earlier = (beforeTrack.filter { it.radioReady }.map { grid.key(it.lat, it.lon) } +
            beforeObs.mapNotNull { o -> o.lat?.let { la -> o.lon?.let { lo -> grid.key(la, lo) } } }).toSet()
        val newSq = visited.count { it !in earlier }
        val share = if (t.isEmpty()) null else usable.size.toDouble() / t.size
        val heard = obs.mapNotNull { it.heardId }.toSet().size
        val lines = buildList {
            if (share != null && share < 0.8) add("Only ${(share * 100).toInt()} % of positions were good to ${USABLE_ACCURACY_M.toInt()} m, so some squares may be off.")
            if (jumps > 0) add("$jumps GPS jump${if (jumps == 1) "" else "s"} left out of the distance.")
            gaps.maxByOrNull { it.toMs - it.fromMs }?.let { g -> add("Longest radio gap: ${g.minutes.toInt()} min. Squares passed then show nothing, which is not the same as nothing heard.") }
            if (visited.isNotEmpty() && newSq == 0) add("Every square was visited before; this trip added repeat evidence, not new area.")
        }
        return Review(startMs, endMs, dist, share, gaps, visited.size, newSq, obs.size, heard, jumps, lines)
    }
}
