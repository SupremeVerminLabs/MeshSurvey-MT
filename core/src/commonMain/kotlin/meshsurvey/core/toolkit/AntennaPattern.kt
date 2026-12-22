package meshsurvey.core.toolkit

import kotlin.math.roundToInt

/**
 * Antenna polar study (spec item 19): bearing sweeps kept under a name (the antenna and how it was mounted), so several can be laid
 * over each other. Built only from the median SNR the sweep noted in each 15° bin; a bin nobody sampled stays empty and is never
 * filled in. Figures describe that antenna at that spot towards that one transmitter; they are not a lab radiation pattern.
 */
object AntennaPattern {
    /** The most patterns kept on this device, and the most drawn at once. */
    const val MAX_KEPT = 12
    const val MAX_SHOWN = 4

    data class Pattern(
        val id: String,
        /** The antenna, as the user named it ("Yagi 9 element"). */
        val antenna: String,
        /** How it was set up ("vertical, 3 m mast"). */
        val orientation: String,
        /** The transmitter the sweep listened to, as shown when it was saved. */
        val target: String,
        val savedMs: Long,
        val bins: List<BearingSweep.Bin>,
    ) {
        val sampled: Int get() = bins.count { it.medianSnr != null && it.count > 0 }
        val title: String get() = listOf(antenna, orientation).filter { it.isNotBlank() }.joinToString(", ").ifEmpty { "Unnamed sweep" }
    }

    /** What the sweep shows about its own shape. Nulls mean the bins needed were not sampled well enough to say. */
    data class Shape(
        val peak: BearingSweep.Bin?,
        /** Median SNR at the peak minus the median straight behind it (180°), in dB. */
        val frontToBackDb: Double?,
        /** Width of the main lobe where the median stays within 3 dB of the peak, in degrees, counted in whole bins. */
        val halfPowerWidthDeg: Int?,
    )

    fun shape(bins: List<BearingSweep.Bin>, minCount: Int = AntennaAim.MIN_SURE): Shape {
        val peak = BearingSweep.peak(bins, minCount) ?: return Shape(null, null, null)
        val n = bins.size
        fun at(i: Int) = bins[((i % n) + n) % n]
        fun good(b: BearingSweep.Bin) = b.medianSnr != null && b.count >= minCount
        val back = at(peak.index + n / 2)
        val ftb = if (good(back)) peak.medianSnr!! - back.medianSnr!! else null
        // walk out from the peak while bins stay within 3 dB; a gap in sampling before the edge means the width is unknown
        val limit = peak.medianSnr!! - 3.0
        fun walk(step: Int): Int? {
            var k = 0
            while (k < n / 2) {
                val b = at(peak.index + step * (k + 1))
                if (!good(b)) return null
                if (b.medianSnr!! < limit) return k
                k++
            }
            return null
        }
        val left = walk(-1); val right = walk(1)
        val width = if (left != null && right != null) (left + right + 1) * BearingSweep.BIN_DEG else null
        return Shape(peak, ftb, width)
    }

    /** Each bin's median relative to the pattern's own peak (0 at the peak, negative below it), for overlaying different antennas. */
    fun relative(bins: List<BearingSweep.Bin>): List<Double?> {
        val top = bins.mapNotNull { it.medianSnr }.maxOrNull() ?: return bins.map { null }
        return bins.map { b -> b.medianSnr?.let { it - top } }
    }

    // ---------------------------------------------------------------- storage (one line per pattern, in the app's settings)

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('|', '/').trim().take(40)

    /** One line: id, antenna, orientation, target, savedMs, then 24 bins as "snr:count" or "-". */
    fun encode(p: Pattern): String = listOf(clean(p.id), clean(p.antenna), clean(p.orientation), clean(p.target), p.savedMs.toString(),
        p.bins.joinToString(",") { b -> b.medianSnr?.let { "${(it * 10).roundToInt() / 10.0}:${b.count}" } ?: "-" }).joinToString("|")

    fun decode(line: String): Pattern? {
        val f = line.split('|')
        if (f.size != 6) return null
        val saved = f[4].toLongOrNull() ?: return null
        val cells = f[5].split(',')
        if (cells.size != BearingSweep.BINS) return null
        val bins = cells.mapIndexed { i, c ->
            if (c == "-") BearingSweep.Bin(i, null, 0)
            else {
                val (s, n) = c.split(':').takeIf { it.size == 2 } ?: return null
                BearingSweep.Bin(i, s.toDoubleOrNull() ?: return null, n.toIntOrNull()?.coerceAtLeast(0) ?: return null)
            }
        }
        return Pattern(f[0], f[1], f[2], f[3], saved, bins)
    }

    fun encodeAll(list: List<Pattern>): String = list.take(MAX_KEPT).joinToString("\n") { encode(it) }

    /** Damaged lines are skipped, never guessed. */
    fun decodeAll(text: String?): List<Pattern> = text.orEmpty().lineSequence().filter { it.isNotBlank() }.mapNotNull { decode(it) }.toList()

    /** Adds [p] first, keeping at most [MAX_KEPT]; a pattern with the same id is replaced. */
    fun add(list: List<Pattern>, p: Pattern): List<Pattern> = (listOf(p) + list.filter { it.id != p.id }).take(MAX_KEPT)
}
