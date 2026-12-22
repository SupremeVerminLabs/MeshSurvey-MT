package meshsurvey.core.planner

import meshsurvey.core.model.Observation
import meshsurvey.core.model.TrackPoint
import kotlin.math.abs
import kotlin.math.round

/**
 * Measured versus predicted (spec 9): recorded receptions from one transmitter next to the planner's prediction for that
 * transmitter, square by square on the planner grid. Measured and predicted stay separate values; the calibration offset is
 * only applied when the user turns it on, and the result is still labelled predicted (calibrated).
 *
 * Same rules as the map's prediction check: only direct receptions with a position and an RSSI count (a relayed packet's RSSI is
 * the relay's), and readings near the noise (SNR below −5 dB) are left out because their RSSI reads high.
 */
object MeasuredVsPredicted {
    enum class Kind(val label: String, val rgb: Int) {
        AGREE("As predicted", 0x71F3CD),
        STRONGER("Stronger than predicted", 0x72BDFF),
        WEAKER("Weaker than predicted", 0xFFBC70),
        HEARD_DESPITE_OBSTRUCTION("Heard where no link was predicted", 0xE36BFF),
        PASSED_NOT_HEARD("Passed with the radio on, nothing heard, link predicted", 0xF0453A),
        NEEDS_DATA("Marginal prediction, no survey yet", 0x8C96A0),
    }

    class Cell(val i: Int, val j: Int, val kind: Kind, val measuredDbm: Double?, val predictedDbm: Double?, val n: Int)

    class Result(val cells: List<Cell>, val used: Int, val relayed: Int, val nearNoise: Int, val noPosition: Int, val toleranceDb: Double) {
        fun count(k: Kind) = cells.count { it.kind == k }
        /** Median of measured minus predicted over squares with both, dB; null with fewer than [minCells] such squares. */
        fun offsetDb(minCells: Int = 5): Double? {
            val r = cells.filter { it.measuredDbm != null && it.predictedDbm != null }.map { it.measuredDbm!! - it.predictedDbm!! }.sorted()
            if (r.size < minCells) return null
            val m = if (r.size % 2 == 1) r[r.size / 2] else (r[r.size / 2 - 1] + r[r.size / 2]) / 2
            return round(m * 10) / 10
        }
        val compared get() = cells.count { it.measuredDbm != null && it.predictedDbm != null }
    }

    /**
     * [fp] is the prediction from the transmitter (margins for [radio]); [obs] receptions of that transmitter; [track] positions taken
     * with the radio ready, so squares passed in silence count.
     */
    fun run(g: AreaGrid, fp: Footprint, radio: PlannerRadio, obs: List<Observation>, track: List<TrackPoint>, toleranceDb: Double = 6.0): Result {
        val n = g.n
        val rssi = HashMap<Int, ArrayList<Double>>()
        var relayed = 0; var noise = 0; var nopos = 0; var used = 0
        fun cellOf(lat: Double, lon: Double): Int? {
            val x = g.frame.x(lon); val y = g.frame.y(lat)
            if (!g.inside(x, y)) return null
            val i = round((x + g.halfM) / g.step).toInt().coerceIn(0, n - 1); val j = round((y + g.halfM) / g.step).toInt().coerceIn(0, n - 1)
            return j * n + i
        }
        for (o in obs) {
            if ((o.hopsAway ?: 0) > 0) { relayed++; continue }
            val la = o.lat; val lo = o.lon
            if (la == null || lo == null) { nopos++; continue }
            val r = o.rssi ?: continue
            if ((o.snr ?: 0.0) < -5.0) { noise++; continue }
            val c = cellOf(la, lo) ?: continue
            rssi.getOrPut(c) { ArrayList() } += r.toDouble(); used++
        }
        val passed = HashSet<Int>()
        for (t in track) if (t.radioReady) cellOf(t.lat, t.lon)?.let { passed += it }
        val out = ArrayList<Cell>()
        fun predDbm(c: Int): Double? = fp.margin[c].takeIf { !it.isNaN() }?.let { it + radio.sensitivityDbm }
        for ((c, list) in rssi) {
            val m = list.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }
            val p = predDbm(c)
            val margin = fp.margin[c]
            val kind = when {
                p == null -> continue
                margin < 0 -> Kind.HEARD_DESPITE_OBSTRUCTION
                m - p > toleranceDb -> Kind.STRONGER
                p - m > toleranceDb -> Kind.WEAKER
                else -> Kind.AGREE
            }
            out += Cell(c % n, c / n, kind, m, p, list.size)
        }
        for (c in passed) if (c !in rssi && !fp.margin[c].isNaN() && fp.margin[c] >= toleranceDb)
            out += Cell(c % n, c / n, Kind.PASSED_NOT_HEARD, null, predDbm(c), 0)
        for (c in 0 until n * n) {
            val v = fp.margin[c]
            if (!v.isNaN() && v >= 0 && v < Band.FAVOURABLE_DB && c !in rssi && c !in passed) out += Cell(c % n, c / n, Kind.NEEDS_DATA, null, predDbm(c), 0)
        }
        return Result(out, used, relayed, noise, nopos, toleranceDb)
    }

    /** Whether two predicted margins are within [db] of each other (for tests and the calibrated label). */
    fun close(a: Double, b: Double, db: Double) = abs(a - b) <= db
}
