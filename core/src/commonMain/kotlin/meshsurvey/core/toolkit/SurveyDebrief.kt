package meshsurvey.core.toolkit

import meshsurvey.core.map.Grid
import meshsurvey.core.model.Observation
import meshsurvey.core.model.Source
import meshsurvey.core.model.TrackPoint
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Automatic survey debrief (spec item 25): after a recording, what it found and what to do next, from the session's own
 * local receptions and track. Builds on [TripReview]. Everything is measured, and the wording keeps it that way:
 *  - strongest and weakest squares need at least [MIN_SAMPLES] receptions with a usable fix;
 *  - "thin" squares were heard fewer times than that, so they are a reason to go back, not a result;
 *  - squares passed during a radio gap are unknown, never "nothing heard";
 *  - unexplored squares are ones next to the route that no recording has ever visited (a suggestion, not a hole);
 *  - unusual events are things worth a look: a node first heard on this trip, a reception far stronger than the rest of its
 *    square, or a GPS jump.
 * Read-only and offline; nothing is sent.
 */
object SurveyDebrief {
    const val MIN_SAMPLES = 3
    const val MAX_LIST = 5
    /** A reception this many dB above its square's median stands out. */
    const val OUTLIER_DB = 12.0

    data class Cell(val key: Long, val lat: Double, val lon: Double, val count: Int, val medianSnr: Double?, val medianRssi: Int?)

    enum class EventKind { NEW_NODE, STRONG_OUTLIER, GPS_JUMPS }
    data class Event(val ms: Long?, val kind: EventKind, val text: String, val lat: Double? = null, val lon: Double? = null)

    data class FollowUp(val text: String, val lat: Double? = null, val lon: Double? = null)

    data class Debrief(
        val review: TripReview.Review,
        /** Every square this trip has receptions in, measured. */
        val cells: List<Cell>,
        val strongest: List<Cell>, val weakest: List<Cell>, val thin: List<Cell>,
        /** Centres of squares passed while the radio was not ready: unknown, not empty. */
        val gapSquares: List<Pair<Double, Double>>,
        /** Centres of squares beside the route that no recording has visited. */
        val unexplored: List<Pair<Double, Double>>,
        val events: List<Event>, val followUps: List<FollowUp>,
        /** One sentence that sums it up. */
        val headline: String,
    )

    private fun median(v: List<Double>): Double? {
        if (v.isEmpty()) return null
        val s = v.sorted(); val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
    }

    private fun usable(o: Observation) = o.source == Source.LOCAL_RF && o.lat != null && o.lon != null &&
        (o.accuracyM ?: Double.MAX_VALUE) <= TripReview.USABLE_ACCURACY_M

    fun build(grid: Grid, review: TripReview.Review, track: List<TrackPoint>, obs: List<Observation>,
              beforeTrack: List<TrackPoint>, beforeObs: List<Observation>): Debrief {
        val located = obs.filter(::usable)
        val byCell = located.groupBy { grid.key(it.lat!!, it.lon!!) }
        val cells = byCell.map { (k, list) ->
            val b = grid.bounds(k)
            Cell(k, b.centerLat, b.centerLon, list.size, median(list.mapNotNull { it.snr }), median(list.mapNotNull { it.rssi?.toDouble() })?.roundToInt())
        }
        val solid = cells.filter { it.count >= MIN_SAMPLES && it.medianSnr != null }
        // With few squares, split them: the better half can be "strongest", the rest "weakest", never both.
        val strongest = solid.sortedByDescending { it.medianSnr }.take(minOf(MAX_LIST, (solid.size + 1) / 2))
        val weakest = solid.sortedBy { it.medianSnr }.filter { it !in strongest }.take(minOf(MAX_LIST, solid.size / 2))
        val thin = cells.filter { it.count < MIN_SAMPLES }.sortedBy { it.count }

        // Squares passed while the radio wasn't ready (inside a trip review gap): unknown.
        val gapKeys = LinkedHashSet<Long>()
        for (p in track) if (review.gaps.any { p.ms in it.fromMs until it.toMs } && (p.accuracyM ?: Double.MAX_VALUE) <= TripReview.USABLE_ACCURACY_M)
            gapKeys += grid.key(p.lat, p.lon)
        val heardKeys = byCell.keys
        val gapSquares = gapKeys.filter { it !in heardKeys }.map { grid.bounds(it).let { b -> b.centerLat to b.centerLon } }

        // Unexplored: the eight neighbours of visited squares that no recording (this one or earlier) ever visited.
        val visited = HashSet<Long>()
        (track + beforeTrack).filter { it.radioReady }.forEach { visited += grid.key(it.lat, it.lon) }
        (obs + beforeObs).forEach { o -> if (o.lat != null && o.lon != null) visited += grid.key(o.lat!!, o.lon!!) }
        val step = grid.sizeM / 111_320.0
        val unexploredKeys = LinkedHashSet<Long>()
        for (c in cells) for (dy in -1..1) for (dx in -1..1) {
            if (dx == 0 && dy == 0) continue
            val la = c.lat + dy * step
            val lo = c.lon + dx * step / kotlin.math.cos(c.lat * kotlin.math.PI / 180).coerceAtLeast(0.05)
            val k = grid.key(la, lo)
            if (k !in visited) unexploredKeys += k
        }
        val unexplored = unexploredKeys.take(40).map { grid.bounds(it).let { b -> b.centerLat to b.centerLon } }

        // Unusual events.
        val events = ArrayList<Event>()
        val earlierNodes = beforeObs.map { it.fromNode }.toSet()
        obs.filter { it.source == Source.LOCAL_RF }.groupBy { it.fromNode }.forEach { (node, list) ->
            if (node !in earlierNodes) {
                val first = list.minBy { it.rxMs }
                events += Event(first.rxMs, EventKind.NEW_NODE, "First time this device heard node ${nodeName(node)} (${list.size} reception${if (list.size == 1) "" else "s"}).",
                    first.lat, first.lon)
            }
        }
        for (list in byCell.values) {
            val med = median(list.mapNotNull { it.snr }) ?: continue
            if (list.size < MIN_SAMPLES) continue
            list.filter { (it.snr ?: med) - med >= OUTLIER_DB }.maxByOrNull { it.snr!! }?.let { o ->
                events += Event(o.rxMs, EventKind.STRONG_OUTLIER, "One reception at ${fmtDb(o.snr!!)} SNR, ${fmtDb(o.snr!! - med).removePrefix("+")} above the rest of its square " +
                    "(median ${fmtDb(med)}). A passing vehicle, a reflection or a different sender can do this.", o.lat, o.lon)
            }
        }
        if (review.gpsJumps > 0) events += Event(null, EventKind.GPS_JUMPS, "${review.gpsJumps} GPS jump${if (review.gpsJumps == 1) "" else "s"} left out of the distance.")
        events.sortBy { it.ms ?: Long.MAX_VALUE }

        // Follow-ups, most useful first.
        val follow = ArrayList<FollowUp>()
        review.gaps.maxByOrNull { it.toMs - it.fromMs }?.let { g ->
            val at = track.firstOrNull { it.ms >= g.fromMs }
            follow += FollowUp("Drive the stretch from the ${g.minutes.roundToInt()}-minute radio gap again with the radio connected: those squares are unknown.", at?.lat, at?.lon)
        }
        thin.take(3).forEach { c -> follow += FollowUp("Go back to a square heard only ${c.count} time${if (c.count == 1) "" else "s"}; $MIN_SAMPLES or more makes it count.", c.lat, c.lon) }
        weakest.firstOrNull()?.let { c -> follow += FollowUp("Check the weakest square (median ${fmtDb(c.medianSnr!!)}) with a second receiver or a different antenna before calling it a dead spot.", c.lat, c.lon) }
        if (unexplored.isNotEmpty()) follow += FollowUp("${unexplored.size} square${if (unexplored.size == 1) "" else "s"} next to this route ha${if (unexplored.size == 1) "s" else "ve"} never been surveyed; a short detour would fill the edge.",
            unexplored.first().first, unexplored.first().second)
        review.usableGpsShare?.takeIf { it < 0.8 }?.let { follow += FollowUp("Only ${(it * 100).roundToInt()} % of positions were good; mount the phone with a clear view of the sky next time.") }

        val headline = when {
            obs.isEmpty() -> "Nothing was received on this trip. Check that the radio was connected and on the right preset before treating the area as quiet."
            strongest.isEmpty() -> "${obs.size} receptions, but no square reached $MIN_SAMPLES with a good fix yet, so there are no strongest or weakest areas to name."
            else -> "${obs.size} receptions in ${cells.size} squares. Best square median ${fmtDb(strongest.first().medianSnr!!)}" +
                (weakest.firstOrNull()?.let { ", weakest ${fmtDb(it.medianSnr!!)}" } ?: "") +
                (if (review.gaps.isNotEmpty()) ", with ${review.gaps.size} radio gap${if (review.gaps.size == 1) "" else "s"}." else ".")
        }
        return Debrief(review, cells, strongest, weakest, thin, gapSquares, unexplored, events.take(12), follow, headline)
    }

    fun fmtDb(v: Double): String = ((v * 10).roundToInt() / 10.0).let { (if (it > 0) "+" else if (it < 0) "−" else "") + abs(it).toString() + " dB" }

    private fun nodeName(n: Long): String = n.toString(16).padStart(8, '0').takeLast(8)
}
