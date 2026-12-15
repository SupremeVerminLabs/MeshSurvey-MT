package meshsurvey.core.toolkit

import meshsurvey.core.model.Observation
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * "Before and after" with one radio: listen for a while, change one thing (antenna, height, cable, spot), listen again, and
 * compare how the same transmitters were heard. Works for someone with only their own radio and a busy or quiet mesh alike.
 *
 * Signal is compared per transmitter heard on the air (the last hop, [Observation.heardId]), never per original sender, so a
 * relayed packet counts for the relay it was heard from. Only transmitters heard at least [MIN_PER_NODE] times in both windows
 * are compared; the verdict is the median of their per-transmitter median changes, and needs [MIN_COMMON] of them.
 */
object BeforeAfter {
    const val MIN_PER_NODE = 3
    const val MIN_COMMON = 3
    /** Changes within ±1 dB are called the same: smaller than run-to-run spread on real meshes. */
    const val SAME_DB = 1.0

    enum class Verdict { BETTER, WORSE, SAME, NOT_ENOUGH }

    data class Window(val startMs: Long, val endMs: Long) { val minutes get() = (endMs - startMs) / 60_000.0 }

    data class NodeChange(
        val heardId: String, val beforeN: Int, val afterN: Int,
        val beforeSnr: Double?, val afterSnr: Double?, val deltaSnr: Double?,
        val beforeRssi: Double?, val afterRssi: Double?, val deltaRssi: Double?,
    )

    data class Result(
        val before: Window, val after: Window,
        val beforePackets: Int, val afterPackets: Int,
        /** Heard enough times in both windows; biggest change first. */
        val common: List<NodeChange>,
        /** Heard enough times in one window only. */
        val onlyBefore: List<String>, val onlyAfter: List<String>,
        val medianDeltaSnr: Double?, val medianDeltaRssi: Double?,
        val improved: Int, val worsened: Int,
        val verdict: Verdict,
    ) {
        /** One line for the top of the result. */
        fun headline(): String = when (verdict) {
            Verdict.NOT_ENOUGH -> "Not enough to compare yet: ${common.size} of $MIN_COMMON transmitters were heard $MIN_PER_NODE or more times in both windows."
            Verdict.SAME -> "About the same: ${sign(medianDeltaSnr!!)} dB SNR on the median transmitter (${common.size} compared)."
            Verdict.BETTER -> "Better after: ${sign(medianDeltaSnr!!)} dB SNR on the median transmitter, $improved of ${common.size} improved."
            Verdict.WORSE -> "Worse after: ${sign(medianDeltaSnr!!)} dB SNR on the median transmitter, $worsened of ${common.size} got weaker."
        }

        /** Hints that matter for trusting the result. */
        fun cautions(): List<String> = buildList {
            val rB = beforePackets / before.minutes.coerceAtLeast(0.1); val rA = afterPackets / after.minutes.coerceAtLeast(0.1)
            if (before.minutes < 10 || after.minutes < 10) add("A window was under 10 minutes; 10 to 15 minutes each gives a steadier answer.")
            if (rB > 0 && rA > 0 && (rA / rB > 2 || rB / rA > 2)) add("Traffic changed a lot between the windows (${f1(rB)} vs ${f1(rA)} packets a minute), so counts are less telling than signal.")
            if (onlyAfter.size > onlyBefore.size + 1) add("${onlyAfter.size} transmitters were heard only after the change: new reach, or just new traffic.")
            if (onlyBefore.size > onlyAfter.size + 1) add("${onlyBefore.size} transmitters were heard only before the change.")
        }
    }

    fun compare(before: Window, after: Window, beforeObs: List<Observation>, afterObs: List<Observation>): Result {
        fun group(obs: List<Observation>) = obs.filter { it.heardId != null && (it.snr != null || it.rssi != null) }.groupBy { it.heardId!! }
        val b = group(beforeObs); val a = group(afterObs)
        val enoughB = b.filterValues { it.size >= MIN_PER_NODE }; val enoughA = a.filterValues { it.size >= MIN_PER_NODE }
        val common = (enoughB.keys intersect enoughA.keys).map { id ->
            val bs = median(enoughB[id]!!.mapNotNull { it.snr }); val asn = median(enoughA[id]!!.mapNotNull { it.snr })
            val br = median(enoughB[id]!!.mapNotNull { it.rssi?.toDouble() }); val ar = median(enoughA[id]!!.mapNotNull { it.rssi?.toDouble() })
            NodeChange(id, enoughB[id]!!.size, enoughA[id]!!.size, bs, asn, if (bs != null && asn != null) asn - bs else null,
                br, ar, if (br != null && ar != null) ar - br else null)
        }.sortedWith(compareByDescending<NodeChange> { abs(it.deltaSnr ?: 0.0) }.thenBy { it.heardId })
        val snrDeltas = common.mapNotNull { it.deltaSnr }
        val med = median(snrDeltas)
        val improved = snrDeltas.count { it > SAME_DB }; val worsened = snrDeltas.count { it < -SAME_DB }
        val verdict = when {
            snrDeltas.size < MIN_COMMON || med == null -> Verdict.NOT_ENOUGH
            med > SAME_DB && improved > worsened -> Verdict.BETTER
            med < -SAME_DB && worsened > improved -> Verdict.WORSE
            else -> Verdict.SAME
        }
        return Result(before, after, beforeObs.size, afterObs.size, common,
            (enoughB.keys - enoughA.keys).sorted(), (enoughA.keys - enoughB.keys).sorted(),
            med, median(common.mapNotNull { it.deltaRssi }), improved, worsened, verdict)
    }

    fun median(v: List<Double>): Double? {
        if (v.isEmpty()) return null
        val s = v.sorted(); val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
    }

    private fun f1(v: Double) = ((v * 10).roundToInt() / 10.0).toString()
    internal fun sign(v: Double): String = f1(v).let { if (v > 0) "+$it" else it }
}
