package meshsurvey.core.toolkit

import meshsurvey.core.map.Grid
import meshsurvey.core.model.Observation
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.util.Geo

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
