package meshsurvey.core.toolkit

import meshsurvey.core.map.Grid
import meshsurvey.core.map.PredictionCompare
import meshsurvey.core.model.Observation
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.util.Geo

/**
 * "Where should I go back?" (toolkit, Tools > Plan): squares you have visited, ranked by how much a new visit would add.
 * A visit is one session (or one day when a session is unknown) passing through a square with the radio ready, so parking in
 * one spot for an hour still counts once. The last visit and the last reception are kept apart. Squares never visited are
 * not listed and nothing is filled in between squares. Older than [freshDays] counts as old.
 */
object Revisit {
    enum class Reason(val label: String) {
        ONE_VISIT("Only one visit"),
        NOTHING_HEARD("Nothing heard there"),
        HEARD_LONG_AGO("Last heard a long time ago"),
        VISITED_LONG_AGO("Not visited for a long time"),
        /** The loaded prediction and your measurements disagree here; another visit shows whether it holds. */
        PREDICTION_DISAGREES("Measured differs from the prediction"),
    }

    data class Cell(
        val key: Long, val lat: Double, val lon: Double, val visits: Int, val receptions: Int,
        val lastVisitMs: Long, val lastHeardMs: Long?, val reasons: List<Reason>, val score: Int,
        /** How the loaded prediction compares here, when it disagrees. */
        val disagree: PredictionCompare.CellClass? = null,
    )

    private const val DAY = 86_400_000L

    private fun visitId(session: String?, ms: Long) = session ?: "day:${ms / DAY}"

    /**
     * [centerLat]/[centerLon]/[radiusM] limit the list to an area. Squares visited [freshVisits] times or more and heard within
     * [freshDays] are left out: going back there adds little.
     */
    fun rank(grid: Grid, obs: List<Observation>, track: List<TrackPoint>, nowMs: Long, freshDays: Int,
             centerLat: Double, centerLon: Double, radiusM: Double, freshVisits: Int = 3, limit: Int = 30,
             /** Square key to the loaded prediction's comparison class, on the same grid; empty when no prediction is loaded. */
             compared: Map<Long, PredictionCompare.CellClass> = emptyMap(),
             /** A box (south, north, west, east) to use instead of the circle, such as the part of the map on screen. */
             box: Box? = null): List<Cell> {
        class Acc { val visits = HashSet<String>(); var rx = 0; var lastVisit = 0L; var lastHeard: Long? = null }
        val acc = HashMap<Long, Acc>()
        fun near(lat: Double, lon: Double) = box?.contains(lat, lon) ?: (Geo.distanceM(lat, lon, centerLat, centerLon) <= radiusM)
        for (t in track) {
            if (!t.radioReady || !near(t.lat, t.lon)) continue
            val a = acc.getOrPut(grid.key(t.lat, t.lon)) { Acc() }
            a.visits += visitId(t.sessionId, t.ms); a.lastVisit = maxOf(a.lastVisit, t.ms)
        }
        for (o in obs) {
            val lat = o.lat ?: continue; val lon = o.lon ?: continue
            if (!near(lat, lon)) continue
            val a = acc.getOrPut(grid.key(lat, lon)) { Acc() }
            a.visits += visitId(o.sessionId, o.rxMs); a.rx++
            a.lastVisit = maxOf(a.lastVisit, o.rxMs); a.lastHeard = maxOf(a.lastHeard ?: 0L, o.rxMs)
        }
        val oldMs = freshDays * DAY
        return acc.map { (k, a) ->
            val dis = compared[k]?.takeIf { it in DISAGREES }
            val reasons = buildList {
                if (a.visits.size == 1) add(Reason.ONE_VISIT)
                if (a.lastHeard == null) add(Reason.NOTHING_HEARD)
                else if (nowMs - a.lastHeard!! > oldMs) add(Reason.HEARD_LONG_AGO)
                if (nowMs - a.lastVisit > oldMs) add(Reason.VISITED_LONG_AGO)
                if (dis != null) add(Reason.PREDICTION_DISAGREES)
            }
            val score: Int = reasons.sumOf { r: Reason -> when (r) { Reason.ONE_VISIT -> 3; Reason.NOTHING_HEARD -> 2; Reason.HEARD_LONG_AGO -> 2; Reason.VISITED_LONG_AGO -> 1; Reason.PREDICTION_DISAGREES -> 2 }.toInt() }
            val b = grid.bounds(k)
            Cell(k, b.centerLat, b.centerLon, a.visits.size, a.rx, a.lastVisit, a.lastHeard, reasons, score, dis)
        }.filter { it.reasons.isNotEmpty() && !(it.visits >= freshVisits && it.lastHeardMs != null && nowMs - it.lastHeardMs <= oldMs) }
            .sortedWith(compareByDescending<Cell> { it.score }.thenBy { it.lastVisitMs })
            .take(limit)
    }

    data class Box(val south: Double, val north: Double, val west: Double, val east: Double) {
        fun contains(lat: Double, lon: Double) = lat in south..north && (if (west <= east) lon in west..east else lon >= west || lon <= east)
    }

    /** Comparison classes that count as a disagreement. "Passed through, not heard" is weak evidence and does not count. */
    val DISAGREES = setOf(PredictionCompare.CellClass.STRONGER, PredictionCompare.CellClass.WEAKER, PredictionCompare.CellClass.HEARD_NOT_PREDICTED)

    // A saved revisit list: one "lat,lon" per entry, kept in local settings under [META_KEY].
    const val META_KEY = "revisit_list"
    fun encode(cells: List<Pair<Double, Double>>) = cells.joinToString(";") { "${it.first},${it.second}" }
    fun decode(s: String?): List<Pair<Double, Double>> = s.orEmpty().split(';').mapNotNull { p ->
        val xy = p.split(','); if (xy.size != 2) null else xy[0].toDoubleOrNull()?.let { la -> xy[1].toDoubleOrNull()?.let { lo -> la to lo } }
    }
}
