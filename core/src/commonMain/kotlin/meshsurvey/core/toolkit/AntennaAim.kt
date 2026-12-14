package meshsurvey.core.toolkit

import meshsurvey.core.model.Observation

/**
 * Antenna aim (toolkit, Tools > Compare): point a directional antenna at one transmitter you hear directly. Shows the newest
 * reading large, the median of recent ones, a peak hold and how old the last packet is, and lets you note readings per direction
 * ("N", "towards the hill") to pick the best by median. RX only: it waits for the transmitter's own packets, so it only works
 * as fast as that node sends.
 */
object AntennaAim {
    /** Medians of fewer readings than this are marked unsure. */
    const val MIN_SURE = 5
    /** A direction must beat the next best by more than this (dB, median SNR) to be called the best. */
    const val CLEAR_DB = 1.0
    const val RECENT = 10

    data class Reading(val ms: Long, val snr: Double?, val rssi: Int?)

    /** Only receptions heard straight from [heardId]: relayed copies say nothing about where your antenna points. */
    fun readings(obs: List<Observation>, heardId: String): List<Reading> =
        obs.filter { it.heardId == heardId && (it.hopsAway == null || it.hopsAway == 0) && (it.snr != null || it.rssi != null) }
            .sortedBy { it.rxMs }.map { Reading(it.rxMs, it.snr, it.rssi) }

    /** Transmitters heard straight (not relayed) in [obs], most packets first: the ones you can aim at. */
    fun aimable(obs: List<Observation>): List<Pair<String, Int>> =
        obs.filter { (it.hopsAway == null || it.hopsAway == 0) && it.heardId != null && !it.heardId!!.startsWith("mt:~") }
            .groupingBy { it.heardId!! }.eachCount().entries.sortedByDescending { it.value }.map { it.key to it.value }

    data class Now(
        val last: Reading?, val ageS: Long?, val medianSnr: Double?, val medianRssi: Double?, val peakSnr: Double?, val count: Int,
        val sure: Boolean,
    )

    /** The live readout from all readings since the aim started; the median covers the newest [RECENT]. */
    fun now(r: List<Reading>, nowMs: Long): Now {
        val recent = r.takeLast(RECENT)
        return Now(r.lastOrNull(), r.lastOrNull()?.let { ((nowMs - it.ms) / 1000).coerceAtLeast(0) },
            median(recent.mapNotNull { it.snr }), median(recent.mapNotNull { it.rssi?.toDouble() }),
            r.mapNotNull { it.snr }.maxOrNull(), r.size, recent.size >= MIN_SURE)
    }

    data class Direction(val label: String, val count: Int, val medianSnr: Double?, val medianRssi: Double?) {
        val sure get() = count >= MIN_SURE
    }

    data class Verdict(val best: Direction?, val directions: List<Direction>, val line: String)

    /** [marks]: label → the readings taken while pointing that way. */
    fun compare(marks: Map<String, List<Reading>>): Verdict {
        val dirs = marks.map { (l, r) -> Direction(l, r.size, median(r.mapNotNull { it.snr }), median(r.mapNotNull { it.rssi?.toDouble() })) }
            .sortedByDescending { it.medianSnr ?: Double.NEGATIVE_INFINITY }
        val scored = dirs.filter { it.medianSnr != null }
        if (scored.size < 2) return Verdict(null, dirs, "Note readings in at least two directions to compare them.")
        val top = scored[0]; val next = scored[1]
        val gap = top.medianSnr!! - next.medianSnr!!
        return when {
            !top.sure || !next.sure -> Verdict(null, dirs, "Not enough packets yet: wait for at least $MIN_SURE in each direction.")
            gap <= CLEAR_DB -> Verdict(null, dirs, "No clear best: ${top.label} and ${next.label} are within ${fmt1(CLEAR_DB)} dB.")
            else -> Verdict(top, dirs, "Best: ${top.label}, ${fmt1(gap)} dB better than ${next.label} (median SNR).")
        }
    }

    private fun fmt1(v: Double) = (kotlin.math.round(v * 10) / 10).toString()

    private fun median(v: List<Double>): Double? {
        if (v.isEmpty()) return null
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }
}
