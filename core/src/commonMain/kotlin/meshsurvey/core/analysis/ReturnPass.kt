package meshsurvey.core.analysis

import meshsurvey.core.map.Grid
import meshsurvey.core.model.Observation
import meshsurvey.core.model.Source

/**
 * Return pass (Astra 08, concept 10): the same route surveyed twice, compared square by square. A square is compared only when
 * both visits have enough receptions with an SNR and a good enough fix; the rest are listed with the reason, never shown as a
 * change. Return minus baseline, so swapping the two runs flips every sign. A change is a measurement, never proof of its cause.
 */
object ReturnPass {
    const val MIN_SAMPLES = 3
    const val MAX_ACCURACY_M = 50.0

    enum class Why(val words: String) {
        COARSE_GPS("location fixes too coarse"),
        TOO_FEW("too few receptions"),
        ONE_VISIT("visited only once"),
    }

    data class Cell(val key: Long, val baseMedian: Double, val returnMedian: Double, val baseN: Int, val returnN: Int) {
        val change get() = returnMedian - baseMedian
    }
    data class Excluded(val key: Long, val why: Why, val baseN: Int, val returnN: Int)

    data class Result(val cells: List<Cell>, val excluded: List<Excluded>, val warnings: List<String>) {
        val worst get() = cells.minByOrNull { it.change }
        val best get() = cells.maxByOrNull { it.change }
    }

    /** Local RF receptions with a position and SNR. */
    private fun usable(o: Observation) = o.source == Source.LOCAL_RF && o.lat != null && o.lon != null && o.snr != null

    fun compare(baseline: List<Observation>, second: List<Observation>, grid: Grid, minSamples: Int = MIN_SAMPLES,
                maxAccuracyM: Double = MAX_ACCURACY_M): Result {
        val warnings = buildList {
            fun one(o: List<Observation>, f: (Observation) -> Any?) = o.mapNotNull(f).toSet()
            if (one(baseline) { it.protocol } != one(second) { it.protocol }) add("The two runs used different radio systems.")
            if (one(baseline) { it.preset } != one(second) { it.preset }) add("The two runs used different presets, so signals aren't like for like.")
            if (one(baseline) { it.receiverNode } != one(second) { it.receiverNode }) add("Different receiving radios: an antenna or radio difference is mixed into every change.")
        }
        fun bin(o: List<Observation>) = o.filter(::usable).groupBy { grid.key(it.lat!!, it.lon!!) }
        val a = bin(baseline); val b = bin(second)
        val cells = ArrayList<Cell>(); val excluded = ArrayList<Excluded>()
        for (k in (a.keys + b.keys).sorted()) {
            val ra = a[k].orEmpty(); val rb = b[k].orEmpty()
            val good = { o: Observation -> (o.accuracyM ?: 0.0) <= maxAccuracyM }
            val ga = ra.filter(good); val gb = rb.filter(good)
            when {
                ra.isEmpty() || rb.isEmpty() -> excluded += Excluded(k, Why.ONE_VISIT, ra.size, rb.size)
                ga.isEmpty() || gb.isEmpty() -> excluded += Excluded(k, Why.COARSE_GPS, ra.size, rb.size)
                ga.size < minSamples || gb.size < minSamples -> excluded += Excluded(k, Why.TOO_FEW, ga.size, gb.size)
                else -> cells += Cell(k, Stats.median(ga.map { it.snr!! })!!, Stats.median(gb.map { it.snr!! })!!, ga.size, gb.size)
            }
        }
        return Result(cells, excluded, warnings)
    }
}
