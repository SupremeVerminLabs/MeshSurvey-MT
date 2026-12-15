package meshsurvey.core.map

import meshsurvey.core.model.Observation
import kotlin.math.abs
import kotlin.math.round

/**
 * Toolkit section 5, part 2: how far measured signal sits from a loaded prediction, as a histogram, plus a fair test of
 * whether a single offset would help: learn it on earlier visits, then check it on a visit it never saw.
 *
 * Rules kept from the spec: only direct receptions with a position and an RSSI count (a relayed packet's RSSI is the relay's);
 * a predicted band is an interval, so a reading inside it has residual 0 and outside it the distance to the nearest edge;
 * squares where nothing was predicted, or nothing was heard, never supply a number; near-noise readings (SNR below −5 dB)
 * are left out because their RSSI reads high. Every exclusion is counted and shown. The original bands are never changed:
 * the offset is only applied inside this check.
 */
object PredictionCheck {
    /** One square on one visit: the median measured RSSI there and the predicted band at its receptions. */
    data class CellVisit(val cell: Long, val visit: String, val rssi: Double, val lo: Double, val hi: Double?, val n: Int) {
        fun residual(shiftDb: Double = 0.0): Double {
            val l = lo + shiftDb; val h = hi?.plus(shiftDb)
            return when { rssi < l -> rssi - l; h != null && rssi > h -> rssi - h; else -> 0.0 }
        }
    }

    data class Excluded(val noPosition: Int = 0, val noRssi: Int = 0, val relayed: Int = 0, val nearNoise: Int = 0,
                        val outside: Int = 0, val nothingPredicted: Int = 0) {
        val total get() = noPosition + noRssi + relayed + nearNoise + outside + nothingPredicted
        fun lines(): List<String> = listOfNotNull(
            relayed.takeIf { it > 0 }?.let { "$it relayed (their signal is the relay's, not the transmitter's)" },
            nearNoise.takeIf { it > 0 }?.let { "$it near the noise (SNR below −5 dB, RSSI reads high there)" },
            noRssi.takeIf { it > 0 }?.let { "$it with no RSSI" },
            noPosition.takeIf { it > 0 }?.let { "$it with no position" },
            outside.takeIf { it > 0 }?.let { "$it outside the prediction's area" },
            nothingPredicted.takeIf { it > 0 }?.let { "$it where the prediction shows no coverage (no band to compare with)" })
    }

    /** One bar: residuals in [lo, hi) dB; the middle bar (lo = hi = 0) is "inside the predicted band". */
    data class Bin(val label: String, val lo: Double, val hi: Double, val count: Int)

    data class Holdout(
        val visit: String, val trainVisits: Int, val trainCells: Int, val testCells: Int,
        val offsetDb: Double, val fitBefore: Double, val fitAfter: Double,
    )

    data class Report(
        val cells: List<CellVisit>, val visits: List<String>, val excluded: Excluded, val bins: List<Bin>,
        val medianResidualDb: Double?, val toleranceDb: Double, val holdout: Holdout?, val holdoutWhyNot: String?,
    ) {
        val withinTolerance get() = if (cells.isEmpty()) 0.0 else cells.count { abs(it.residual()) <= toleranceDb }.toDouble() / cells.size
        fun lines(): List<String> = buildList {
            if (cells.isEmpty()) { add("Nothing to compare yet: no direct reception with a position and an RSSI inside the predicted coverage."); return@buildList }
            add("${cells.size} square${s(cells.size)} measured " + (if (visits.size == 1) "on 1 visit" else "across ${visits.size} visits") + ": " +
                "${pct(withinTolerance)} within ±${toleranceDb.toInt()} dB of the predicted band.")
            medianResidualDb?.let { r -> add(when {
                abs(r) < 0.5 -> "Typically inside the predicted band."
                r < 0 -> "Typically ${f1(-r)} dB weaker than predicted."
                else -> "Typically ${f1(r)} dB stronger than predicted." }) }
            holdout?.let { h ->
                val better = h.fitAfter - h.fitBefore
                add("Test on a visit it never saw (${h.visit}, ${h.testCells} squares): an offset of ${sign(h.offsetDb)} dB, learned on " +
                    "${h.trainVisits} earlier visit${s(h.trainVisits)} (${h.trainCells} squares), changes the fit from ${pct(h.fitBefore)} to ${pct(h.fitAfter)}.")
                add(when {
                    abs(h.offsetDb) < 1.0 -> "No consistent offset: the prediction's level already matches what you measure."
                    better >= 0.10 -> "The offset holds up on new data, so part of the difference is consistent (antenna, cable, height or clutter are usual causes). It is not a calibration."
                    better <= -0.05 -> "The offset makes the new visit worse, so the difference is not consistent; it may be the day, the route or the receiver."
                    else -> "The offset barely changes the new visit: not enough evidence of a consistent difference."
                })
            } ?: holdoutWhyNot?.let { add(it) }
        }
    }

    private const val MIN_TRAIN = 10
    private const val MIN_TEST = 5

    /**
     * [obs]: receptions of the predicted transmitter (any hop count; relayed ones are excluded here). [visitOf] names a
     * visit, e.g. the local day; the newest visit (by its last reception) is withheld for the test.
     */
    fun run(pred: PredictionMap, grid: Grid, obs: List<Observation>, visitOf: (Observation) -> String, toleranceDb: Double = 6.0): Report {
        var ex = Excluded()
        class Acc(val rssi: ArrayList<Double> = ArrayList(), val lo: ArrayList<Double> = ArrayList(), val hi: ArrayList<Double?> = ArrayList())
        val acc = LinkedHashMap<Pair<Long, String>, Acc>()
        val lastMs = HashMap<String, Long>()
        for (o in obs) {
            if ((o.hopsAway ?: 0) > 0) { ex = ex.copy(relayed = ex.relayed + 1); continue }
            val lat = o.lat; val lon = o.lon
            if (lat == null || lon == null) { ex = ex.copy(noPosition = ex.noPosition + 1); continue }
            val rssi = o.rssi ?: run { ex = ex.copy(noRssi = ex.noRssi + 1); null } ?: continue
            if ((o.snr ?: 0.0) < -5.0) { ex = ex.copy(nearNoise = ex.nearNoise + 1); continue }
            when (val at = pred.at(lat, lon)) {
                is PredictionMap.At.Outside -> { ex = ex.copy(outside = ex.outside + 1); continue }
                is PredictionMap.At.Below -> { ex = ex.copy(nothingPredicted = ex.nothingPredicted + 1); continue }
                is PredictionMap.At.InBand -> {
                    val v = visitOf(o)
                    lastMs[v] = maxOf(lastMs[v] ?: Long.MIN_VALUE, o.rxMs)
                    val a = acc.getOrPut(grid.key(lat, lon) to v) { Acc() }
                    a.rssi += rssi.toDouble(); a.lo += at.lo; a.hi += at.hi
                }
            }
        }
        val cells = acc.map { (k, a) ->
            val hiKnown = a.hi.filterNotNull()
            CellVisit(k.first, k.second, CellStats.median(a.rssi)!!, CellStats.median(a.lo)!!,
                if (hiKnown.size * 2 >= a.hi.size && hiKnown.isNotEmpty()) CellStats.median(hiKnown) else null, a.rssi.size)
        }
        val visits = lastMs.entries.sortedBy { it.value }.map { it.key }
        val res = cells.map { it.residual() }
        val bins = bin(res)

        var why: String? = null
        var hold: Holdout? = null
        if (visits.size < 2) why = "A fair test needs a second visit on another day: one to learn from, one to check."
        else {
            val test = visits.last()
            val train = cells.filter { it.visit != test }; val tst = cells.filter { it.visit == test }
            if (train.size < MIN_TRAIN || tst.size < MIN_TEST)
                why = "Too few squares for a fair test yet (${train.size} to learn from, ${tst.size} to check; needs $MIN_TRAIN and $MIN_TEST)."
            else {
                val off = round(CellStats.median(train.map { it.residual() })!!)
                fun fit(shift: Double) = tst.count { abs(it.residual(shift)) <= toleranceDb }.toDouble() / tst.size
                hold = Holdout(test, visits.size - 1, train.size, tst.size, off, fit(0.0), fit(off))
            }
        }
        return Report(cells, visits, ex, bins, CellStats.median(res), toleranceDb, hold, why)
    }

    /** Fixed 6 dB bars from "24 or more weaker" to "24 or more stronger", with "inside the band" in the middle. */
    fun bin(res: List<Double>): List<Bin> {
        val edges = listOf(-24.0, -18.0, -12.0, -6.0)
        val out = ArrayList<Bin>()
        out += Bin("24+ weaker", Double.NEGATIVE_INFINITY, -24.0, res.count { it < -24 })
        for (i in 0 until edges.size - 1) out += Bin("${-edges[i + 1].toInt()}–${-edges[i].toInt()} weaker", edges[i], edges[i + 1], res.count { it >= edges[i] && it < edges[i + 1] })
        out += Bin("0–6 weaker", -6.0, 0.0, res.count { it >= -6 && it < 0 })
        out += Bin("inside the band", 0.0, 0.0, res.count { it == 0.0 })
        out += Bin("0–6 stronger", 0.0, 6.0, res.count { it > 0 && it <= 6 })
        for (e in listOf(6.0, 12.0, 18.0)) out += Bin("${e.toInt()}–${(e + 6).toInt()} stronger", e, e + 6, res.count { it > e && it <= e + 6 })
        out += Bin("24+ stronger", 24.0, Double.POSITIVE_INFINITY, res.count { it > 24 })
        return out
    }

    private fun s(n: Int) = if (n == 1) "" else "s"
    private fun pct(v: Double) = "${round(v * 100).toInt()} %"
    private fun f1(v: Double) = (round(v * 10) / 10).toString()
    private fun sign(v: Double) = if (v > 0) "+${v.toInt()}" else "${v.toInt()}".replace("-", "−")
}
