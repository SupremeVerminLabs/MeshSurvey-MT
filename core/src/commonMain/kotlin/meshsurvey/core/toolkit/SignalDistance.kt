package meshsurvey.core.toolkit

import meshsurvey.core.map.NodeIdentity
import meshsurvey.core.model.KnownNode
import meshsurvey.core.model.Observation
import meshsurvey.core.util.Geo

/**
 * Signal vs distance for one stationary site (toolkit, Tools > Survey). Uses only packets this device heard straight from the
 * site (not relayed, so the distance means something), with a receiver position good to [MAX_ACCURACY_M]. The site's position
 * is what it advertises, often rounded, so distances are approximate. Measurements are binned by distance; a bin shows a
 * median and a 25–75 % band only with at least [MIN_BIN] readings, and the trend line breaks across bins without them.
 * Nothing is interpolated.
 */
object SignalDistance {
    const val MIN_BIN = 5
    const val MAX_ACCURACY_M = 100.0
    /** Bin widths to choose from, so a plot has at most [MAX_BINS] bins. */
    val WIDTHS = listOf(100.0, 250.0, 500.0, 1000.0, 2000.0, 5000.0, 10_000.0, 20_000.0)
    const val MAX_BINS = 24

    enum class Metric(val label: String, val unit: String) { SNR("SNR", "dB"), RSSI("RSSI", "dBm") }

    data class Sample(val ms: Long, val distM: Double, val value: Double, val receiver: Long?, val session: String?)

    /** Why receptions from the site were left out, so the screen can say so. */
    data class Counts(val direct: Int, val relayed: Int, val noPosition: Int, val noValue: Int)

    data class Bin(val fromM: Double, val toM: Double, val count: Int, val median: Double?, val p25: Double?, val p75: Double?) {
        val enough get() = count >= MIN_BIN
    }

    data class Plot(val widthM: Double, val bins: List<Bin>, val samples: List<Sample>, val line: String)

    /** Known nodes with a position that this device heard straight at least once, most direct packets first. */
    fun sites(obs: List<Observation>, known: List<KnownNode>): List<Pair<KnownNode, Int>> {
        val placed = known.filter { it.lat != null && it.lon != null }
        return obs.asSequence().filter { direct(it) }.mapNotNull { it.heardId }
            .groupingBy { it }.eachCount().entries
            .mapNotNull { (id, n) -> site(id, placed)?.let { it to n } }
            .groupBy({ it.first.nodeId }).map { (_, l) -> l.first().first to l.sumOf { it.second } }
            .sortedByDescending { it.second }
    }

    /** The one known node behind [heardId], or null when none or several fit. */
    fun site(heardId: String, known: List<KnownNode>): KnownNode? =
        NodeIdentity.resolve(heardId, known)?.takeIf { it.siteUsable }?.candidates?.singleOrNull()

    private fun direct(o: Observation) = (o.hopsAway == null || o.hopsAway == 0) && o.heardId != null && !o.heardId!!.startsWith("mt:~")

    /** Readings of [site] from [obs], plus what was left out and why. */
    fun samples(obs: List<Observation>, site: KnownNode, known: List<KnownNode>, metric: Metric): Pair<List<Sample>, Counts> {
        val sLat = site.lat ?: return emptyList<Sample>() to Counts(0, 0, 0, 0)
        val sLon = site.lon ?: return emptyList<Sample>() to Counts(0, 0, 0, 0)
        val mine = obs.filter { o -> o.heardId?.let { site(it, known)?.nodeId == site.nodeId } == true || relayedFrom(o, site) }
        var relayed = 0; var noPos = 0; var noVal = 0
        val out = ArrayList<Sample>()
        for (o in mine) {
            if (!direct(o)) { relayed++; continue }
            val lat = o.lat; val lon = o.lon
            if (lat == null || lon == null || (o.accuracyM ?: 0.0) > MAX_ACCURACY_M) { noPos++; continue }
            val v = when (metric) { Metric.SNR -> o.snr; Metric.RSSI -> o.rssi?.toDouble() }
            if (v == null) { noVal++; continue }
            out += Sample(o.rxMs, Geo.distanceM(lat, lon, sLat, sLon), v, o.receiverNode, o.sessionId)
        }
        return out to Counts(out.size, relayed, noPos, noVal)
    }

    /** Packets the site sent that reached this device through another node (Meshtastic: from-node matches the site). */
    private fun relayedFrom(o: Observation, site: KnownNode): Boolean {
        if (site.protocol != "meshtastic" || direct(o)) return false
        val num = NodeIdentity.keyHex(site).toLongOrNull(16) ?: return false
        return o.fromNode == num
    }

    fun widthFor(maxM: Double): Double = WIDTHS.firstOrNull { maxM / it <= MAX_BINS } ?: WIDTHS.last()

    fun plot(samples: List<Sample>, metric: Metric, widthM: Double? = null): Plot {
        if (samples.isEmpty()) return Plot(widthM ?: WIDTHS[2], emptyList(), samples, "No direct readings with a usable position yet.")
        val w = widthM ?: widthFor(samples.maxOf { it.distM })
        val byBin = samples.groupBy { (it.distM / w).toInt() }
        val last = byBin.keys.max()
        val bins = (0..last).map { i ->
            val v = byBin[i]?.map { it.value }?.sorted() ?: emptyList()
            val ok = v.size >= MIN_BIN
            Bin(i * w, (i + 1) * w, v.size, if (ok) pct(v, 0.5) else null, if (ok) pct(v, 0.25) else null, if (ok) pct(v, 0.75) else null)
        }
        val good = bins.filter { it.enough }
        val line = when {
            good.isEmpty() -> "No distance band has $MIN_BIN readings yet, so no trend is shown. Each dot is one packet."
            good.size == 1 -> "Only one band has enough readings: median ${fmt(good[0].median!!)} ${metric.unit} at ${km(good[0].fromM)}–${km(good[0].toM)}."
            else -> {
                val near = good.first(); val far = good.last()
                "Median ${metric.label} ${fmt(near.median!!)} ${metric.unit} at ${km(near.fromM)}–${km(near.toM)}, " +
                    "${fmt(far.median!!)} ${metric.unit} at ${km(far.fromM)}–${km(far.toM)}."
            }
        }
        return Plot(w, bins, samples, line)
    }

    /** Linear-interpolated percentile of a sorted list. */
    fun pct(sorted: List<Double>, p: Double): Double {
        if (sorted.size == 1) return sorted[0]
        val x = p * (sorted.size - 1)
        val lo = x.toInt(); val hi = minOf(lo + 1, sorted.size - 1)
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (x - lo)
    }

    fun km(m: Double): String = if (m < 1000) "${m.toInt()} m" else fmt(m / 1000) + " km"
    private fun fmt(v: Double): String { val r = kotlin.math.round(v * 10) / 10; return if (r == r.toLong().toDouble()) r.toLong().toString() else r.toString() }
}
