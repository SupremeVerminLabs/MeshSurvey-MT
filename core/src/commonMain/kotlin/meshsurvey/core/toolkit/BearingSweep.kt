package meshsurvey.core.toolkit

import kotlin.math.roundToInt

/**
 * Bearing sweep (Astra 08, concept 05): readings noted while a directional antenna points at a true heading, put into 15° bins
 * round the compass. Empty bins stay empty, and a bin needs [minCount] packets before it can be the best, so one strong packet
 * can't win. The best bin describes this antenna setup here; it can't locate a transmitter.
 */
object BearingSweep {
    const val BIN_DEG = 15
    const val BINS = 360 / BIN_DEG

    data class Bin(val index: Int, val medianSnr: Double?, val count: Int) { val headingDeg get() = index * BIN_DEG }

    /** The bin a true heading falls in, centred on multiples of 15° (0 covers 352.5° to 7.5°). */
    fun binOf(headingDeg: Double): Int = ((((headingDeg % 360) + 360) % 360) / BIN_DEG).roundToInt() % BINS

    /** "075°" for a heading direction label, the form the sweep notes readings under. */
    fun label(index: Int): String = (index * BIN_DEG).toString().padStart(3, '0') + "°"

    /** The bin a label like "075°" names, or null for any other label (N, "towards the hill"…). */
    fun indexOf(label: String): Int? = Regex("""^(\d{3})°$""").matchEntire(label.trim())?.groupValues?.get(1)?.toIntOrNull()
        ?.takeIf { it % BIN_DEG == 0 && it < 360 }?.let { it / BIN_DEG }

    /** All 24 bins from the noted directions (label → median SNR and packet count); bins nobody noted have no value and no count. */
    fun bins(directions: List<AntennaAim.Direction>): List<Bin> {
        val byIndex = directions.mapNotNull { d -> indexOf(d.label)?.let { it to d } }.toMap()
        return (0 until BINS).map { i -> byIndex[i]?.let { Bin(i, it.medianSnr, it.count) } ?: Bin(i, null, 0) }
    }

    /** The best-sampled bin: highest median among bins with at least [minCount] packets, or null when none has enough. */
    fun peak(bins: List<Bin>, minCount: Int = AntennaAim.MIN_SURE): Bin? =
        bins.filter { it.medianSnr != null && it.count >= minCount }.maxWithOrNull(compareBy<Bin> { it.medianSnr!! }.thenBy { -it.index })
}
