package meshsurvey.core.toolkit

import meshsurvey.core.analysis.DualPoint
import meshsurvey.core.analysis.PairClass
import kotlin.random.Random

/**
 * What the Field Edition Compare console draws: the latest packets of a two-radio run (who heard each one), a reception
 * level per radio, and the signal edge on packets both radios heard. Built from the run's scored packets, live or demo.
 * Only packets the score counts (heard by both, only A, only B) are used, so the console never disagrees with the score.
 */
object CompareFeed {
    /** One counted packet: which radios heard it and the SNR (dB) each one measured. */
    class Event(val ms: Long, val a: Boolean, val b: Boolean, val snrA: Double?, val snrB: Double?)

    class Live(
        /** Oldest first, at most the newest `keep` packets. */
        val events: List<Event>,
        val both: Int, val aOnly: Int, val bOnly: Int,
        /** Zero-sum game score of A (B's is minus this). */
        val scoreA: Int,
        /** Mean SNR of each radio over the newest `window` packets heard by both; null with fewer than [MIN_MATCHED]. */
        val avgSnrA: Double?, val avgSnrB: Double?,
        /** Mean of (SNR A − SNR B) over those packets: positive means A hears the same packets more strongly. */
        val snrEdgeDb: Double?,
        /** Packets the edge is based on. */
        val matched: Int,
        /** Reception bars 0..10 per radio, from the last few packets each radio heard. */
        val levelA: Int, val levelB: Int,
        /** When each radio last heard a counted packet. */
        val lastA: Long?, val lastB: Long?,
    ) {
        val total: Int get() = both + aOnly + bOnly
    }

    const val MIN_MATCHED = 3
    /** Bars run from the decoding limit (1 bar) to this many dB above it (10 bars). */
    const val LEVEL_SPAN_DB = 22.5

    fun events(points: List<DualPoint>): List<Event> = points.mapNotNull { p ->
        when (p.cls) {
            PairClass.BOTH -> Event(p.ms, true, true, p.snrA, p.snrB)
            PairClass.REFERENCE_ONLY -> Event(p.ms, true, false, p.snrA, null)
            PairClass.MOBILE_ONLY -> Event(p.ms, false, true, null, p.snrB)
            else -> null
        }
    }

    fun from(points: List<DualPoint>, keep: Int = 40, window: Int = 20, demodLimitDb: Double = DEFAULT_LIMIT_DB): Live = of(events(points), keep, window, demodLimitDb)

    fun of(all: List<Event>, keep: Int = 40, window: Int = 20, demodLimitDb: Double = DEFAULT_LIMIT_DB): Live {
        val both = all.count { it.a && it.b }; val aOnly = all.count { it.a && !it.b }; val bOnly = all.count { !it.a && it.b }
        val matched = all.filter { it.a && it.b && it.snrA != null && it.snrB != null }.takeLast(window)
        val ok = matched.size >= MIN_MATCHED
        fun recent(heard: (Event) -> Double?): Double? = all.asReversed().asSequence().mapNotNull(heard).take(5).toList().takeIf { it.isNotEmpty() }?.average()
        return Live(
            events = all.takeLast(keep),
            both = both, aOnly = aOnly, bOnly = bOnly, scoreA = aOnly - bOnly,
            avgSnrA = if (ok) matched.map { it.snrA!! }.average() else null,
            avgSnrB = if (ok) matched.map { it.snrB!! }.average() else null,
            snrEdgeDb = if (ok) matched.map { it.snrA!! - it.snrB!! }.average() else null,
            matched = matched.size,
            levelA = level(recent { if (it.a) it.snrA else null }, demodLimitDb),
            levelB = level(recent { if (it.b) it.snrB else null }, demodLimitDb),
            lastA = all.lastOrNull { it.a }?.ms, lastB = all.lastOrNull { it.b }?.ms,
        )
    }

    /** LongFast's decoding limit, used when the preset is not known. */
    const val DEFAULT_LIMIT_DB = -17.5

    /** Bars 0..10: 0 with no reading, 1 at or below the decoding limit, 10 at [LEVEL_SPAN_DB] above it or more. */
    fun level(snr: Double?, demodLimitDb: Double = DEFAULT_LIMIT_DB): Int {
        snr ?: return 0
        val f = (snr - demodLimitDb) / LEVEL_SPAN_DB
        return (1 + (f * 9).toInt()).coerceIn(1, 10)
    }

    /** Needle position of the comparison gauge, −1 (B far ahead) to +1 (A far ahead); half way at a lead of 10 packets. */
    fun needle(scoreA: Int): Float = (scoreA / (kotlin.math.abs(scoreA) + 10.0)).toFloat()
}

/**
 * Made-up packets for the Compare demo: two radios side by side, A on the better antenna. Nothing is sent or received;
 * the same seed always gives the same packets, so the demo can be checked in tests.
 */
class CompareDemo(seed: Int = 7, private val pBoth: Double = 0.74, private val pAOnly: Double = 0.16, private val edgeDb: Double = 1.8) {
    private val rnd = Random(seed)
    private var score = 0
    private val senders = longArrayOf(0x11110001L, 0x11110002L, 0x11110003L, 0x11110004L, 0x11110005L)
    private var n = 0

    /** The next packet at [ms]. */
    fun next(ms: Long): DualPoint {
        val roll = rnd.nextDouble()
        val cls = when {
            roll < pBoth -> PairClass.BOTH
            roll < pBoth + pAOnly -> PairClass.REFERENCE_ONLY
            else -> PairClass.MOBILE_ONLY
        }
        val base = -14.0 + rnd.nextDouble() * 22.0
        val snrA = if (cls == PairClass.MOBILE_ONLY) null else round1(base + edgeDb / 2 + (rnd.nextDouble() - 0.5) * 2)
        val snrB = if (cls == PairClass.REFERENCE_ONLY) null else round1(base - edgeDb / 2 + (rnd.nextDouble() - 0.5) * 2)
        if (cls == PairClass.REFERENCE_ONLY) score++ else if (cls == PairClass.MOBILE_ONLY) score--
        val from = senders[n++ % senders.size]
        fun rssi(s: Double?) = s?.let { (-118 + it * 1.6).toInt() }
        return DualPoint(ms, cls, from, rssi(snrA), rssi(snrB), snrA, snrB, score)
    }

    /** Milliseconds until the next made-up packet: 0.6 to 2.4 s, like a busy local mesh. */
    fun gapMs(): Long = 600L + rnd.nextLong(1800L)

    /** True about one time in eight: the demo shows this app sending a probe from one radio. */
    fun sendsProbe(): Boolean = rnd.nextInt(8) == 0

    private fun round1(v: Double) = kotlin.math.round(v * 10) / 10
}
