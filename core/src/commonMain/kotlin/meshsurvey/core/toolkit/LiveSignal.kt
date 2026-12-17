package meshsurvey.core.toolkit

import meshsurvey.core.model.Observation
import meshsurvey.core.proto.MeshEnums

/**
 * The live signal chart on Live packets: each packet as one dot (SNR or RSSI against time), packets per minute under it,
 * and the same numbers as a CSV file. Only what the radios already logged; nothing is sent.
 */
object LiveSignal {
    enum class Measure(val label: String, val unit: String) { SNR("SNR", "dB"), RSSI("RSSI", "dBm") }

    /** One packet as the chart draws it. [radio] is the receiving radio's name; [direct] = heard at zero hops. */
    data class Point(val tMs: Long, val snr: Double?, val rssi: Int?, val radio: String, val from: Long, val direct: Boolean) {
        fun value(m: Measure): Double? = when (m) { Measure.SNR -> snr; Measure.RSSI -> rssi?.toDouble() }
    }

    data class Summary(val count: Int, val perMinute: Double, val median: Double?, val best: Double?, val worst: Double?)

    /** Points from (radio name, observation) pairs, oldest first, only those inside the last [windowMs] before [nowMs]. */
    fun points(rows: List<Pair<String, Observation>>, nowMs: Long, windowMs: Long = 15 * 60_000L): List<Point> =
        rows.asSequence().filter { (_, o) -> o.rxMs in (nowMs - windowMs)..nowMs }
            .map { (r, o) -> Point(o.rxMs, o.snr, o.rssi, r, o.fromNode, o.hopsAway == 0) }
            .sortedBy { it.tMs }.toList()

    /** Packets in each whole minute of the window, oldest minute first; the last bucket is the minute now running. */
    fun perMinute(points: List<Point>, nowMs: Long, minutes: Int = 15): IntArray {
        val out = IntArray(minutes.coerceAtLeast(1))
        for (p in points) {
            val back = ((nowMs - p.tMs) / 60_000L).toInt()
            if (back in out.indices) out[out.size - 1 - back]++
        }
        return out
    }

    /** Count, rate over the window, and the median, best and worst of [m] (null when no packet had it). */
    fun summary(points: List<Point>, m: Measure, windowMs: Long = 15 * 60_000L): Summary {
        val v = points.mapNotNull { it.value(m) }.sorted()
        val median = if (v.isEmpty()) null else if (v.size % 2 == 1) v[v.size / 2] else (v[v.size / 2 - 1] + v[v.size / 2]) / 2
        return Summary(points.size, points.size / (windowMs / 60_000.0), median, v.lastOrNull(), v.firstOrNull())
    }

    /** The y range the chart uses: a sensible fixed span for each measure, widened to fit what was heard. */
    fun range(points: List<Point>, m: Measure): Pair<Double, Double> {
        val (lo, hi) = when (m) { Measure.SNR -> -20.0 to 12.0; Measure.RSSI -> -130.0 to -60.0 }
        val v = points.mapNotNull { it.value(m) }
        return minOf(lo, v.minOrNull() ?: lo) to maxOf(hi, v.maxOrNull() ?: hi)
    }

    /** Radio names in the order they first appear, so each keeps its colour while the chart runs. */
    fun radios(points: List<Point>): List<String> = points.map { it.radio }.distinct()

    /** The chart's points as a CSV file (newest last). [includeIds] off leaves the sending node out. */
    fun csv(points: List<Point>, includeIds: Boolean = true): String = buildString {
        append(if (includeIds) "rx_ms,radio,from,snr_db,rssi_dbm,direct\n" else "rx_ms,radio,snr_db,rssi_dbm,direct\n")
        for (p in points) {
            val radio = if (p.radio.any { it == ',' || it == '"' }) "\"" + p.radio.replace("\"", "\"\"") + "\"" else p.radio
            append(p.tMs).append(',').append(radio).append(',')
            if (includeIds) append(MeshEnums.nodeId(p.from)).append(',')
            append(p.snr ?: "").append(',').append(p.rssi ?: "").append(',').append(if (p.direct) "yes" else "no").append('\n')
        }
    }
}
