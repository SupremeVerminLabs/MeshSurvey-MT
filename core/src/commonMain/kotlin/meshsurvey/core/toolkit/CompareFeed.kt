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
    /**
     * One packet: which radios heard it and the SNR (dB) and RSSI (dBm) each one measured. [sentBy] is 'A' or 'B' when one
     * of the two radios itself sent the packet and the other heard it straight from it; those are not counted in the score
     * (a radio cannot hear its own packet), they show the direct link between the two.
     */
    class Event(
        val ms: Long, val a: Boolean, val b: Boolean, val snrA: Double?, val snrB: Double?,
        val rssiA: Int? = null, val rssiB: Int? = null, val sentBy: Char? = null,
        /** Set for a packet that is shown but not scored (why: relayed, different settings, a link gap...). */
        val leftOut: PairClass? = null,
    ) {
        val counted: Boolean get() = sentBy == null && leftOut == null
    }

    /** What the Compare buttons show: the newest packet of one kind, or every packet as it comes ([AUTO]). */
    enum class Mode(val label: String) {
        BOTH("BOTH RX"), A_ONLY("A ONLY"), B_ONLY("B ONLY"), A_TO_B("A TX → B RX"), B_TO_A("B TX → A RX"), AUTO("AUTO REPLAY");

        fun matches(e: Event): Boolean = when (this) {
            BOTH -> e.counted && e.a && e.b
            A_ONLY -> e.counted && e.a && !e.b
            B_ONLY -> e.counted && !e.a && e.b
            A_TO_B -> e.sentBy == 'A'
            B_TO_A -> e.sentBy == 'B'
            AUTO -> true
        }
    }

    /** A packet picked for the big readout, numbered from the start of the run (1 = first packet seen). */
    class Shown(val seq: Int, val e: Event)

    /** The newest packet [mode] shows, from [all] (oldest first, counted and sent packets together). */
    fun pick(all: List<Event>, mode: Mode, firstSeq: Int = 1): Shown? {
        val i = all.indexOfLast { mode.matches(it) }
        return if (i < 0) null else Shown(firstSeq + i, all[i])
    }

    /** Counted packets and direct-link packets in one list, oldest first. */
    fun merge(counted: List<Event>, sent: List<Event>): List<Event> = (counted + sent).sortedBy { it.ms }

    /**
     * Direct-link packets: what radio [to] heard straight from radio [by]'s own node. [heard] is that radio's log as
     * (time, from node, SNR, RSSI, hops taken); relayed copies (hops > 0) are left out, since they did not come straight from it.
     */
    fun sent(by: Char, byNode: Long?, heard: List<Heard>): List<Event> {
        byNode ?: return emptyList()
        return heard.filter { it.from == byNode && (it.hops ?: 0) == 0 }.sortedBy { it.ms }.map {
            if (by == 'A') Event(it.ms, false, true, null, it.snr, null, it.rssi, 'A') else Event(it.ms, true, false, it.snr, null, it.rssi, null, 'B')
        }
    }

    class Heard(val ms: Long, val from: Long, val snr: Double?, val rssi: Int?, val hops: Int? = null)

    /** The plain sentence under the two radios. */
    fun sentence(s: Shown?, mode: Mode): String {
        if (s == null) return when (mode) {
            Mode.AUTO -> "Waiting for the first packet."
            Mode.A_TO_B -> "Radio B has not heard Radio A directly yet. Send a test from A to see it here."
            Mode.B_TO_A -> "Radio A has not heard Radio B directly yet. Send a test from B to see it here."
            else -> "No packet of this kind yet. The newest one shows here when it comes in."
        }
        val e = s.e; val n = s.seq.toString().padStart(3, '0')
        fun at(snr: Double?) = snr?.let { " at SNR ${db(it)} dB" } ?: ""
        return when {
            e.leftOut != null -> "Packet $n left out of the score: ${why(e.leftOut)}." +
                (if (e.a && e.b) " Both radios heard it." else if (e.a) " Only Radio A heard it." else " Only Radio B heard it.")
            e.sentBy == 'A' -> "Radio A sent packet $n. Radio B heard it straight from A${at(e.snrB)}."
            e.sentBy == 'B' -> "Radio B sent packet $n. Radio A heard it straight from B${at(e.snrA)}."
            e.a && e.b -> {
                val d = if (e.snrA != null && e.snrB != null) e.snrA - e.snrB else null
                "Both heard packet $n." + when {
                    d == null -> ""
                    kotlin.math.abs(d) < 0.05 -> " Both had the same SNR."
                    d > 0 -> " Radio A had ${one(d)} dB higher SNR."
                    else -> " Radio B had ${one(-d)} dB higher SNR."
                }
            }
            e.a -> "Only Radio A heard packet $n${at(e.snrA)}. Radio B missed it."
            else -> "Only Radio B heard packet $n${at(e.snrB)}. Radio A missed it."
        }
    }

    /** One decimal place, sign shown: +4.5, -2.0, 0.0. */
    fun db(v: Double): String = (if (v > 0.04) "+" else "") + one(v)

    private fun one(v: Double): String {
        val t = kotlin.math.round(v * 10).toLong()
        val neg = t < 0; val a = kotlin.math.abs(t)
        return (if (neg) "-" else "") + "${a / 10}.${a % 10}"
    }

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
        /** Packets heard but not scored (shown on screen, marked). */
        val leftOut: Int = 0,
    ) {
        val total: Int get() = both + aOnly + bOnly
    }

    const val MIN_MATCHED = 3
    /** Bars run from the decoding limit (1 bar) to this many dB above it (10 bars). */
    const val LEVEL_SPAN_DB = 22.5

    fun events(points: List<DualPoint>): List<Event> = points.mapNotNull { p ->
        when (p.cls) {
            PairClass.BOTH -> Event(p.ms, true, true, p.snrA, p.snrB, p.rssiA, p.rssiB)
            // radio A is the "mobile" receiver in the score, radio B the "reference"
            PairClass.MOBILE_ONLY -> Event(p.ms, true, false, p.snrA, null, p.rssiA, null)
            PairClass.REFERENCE_ONLY -> Event(p.ms, false, true, null, p.snrB, null, p.rssiB)
            else -> null
        }
    }

    /** Packets that were heard but are not scored, so the screen can still show them (marked, never counted). */
    fun leftOutEvents(points: List<DualPoint>): List<Event> = points.map { p ->
        Event(p.ms, p.heardA, p.heardB, p.snrA, p.snrB, p.rssiA, p.rssiB, null, p.cls)
    }

    /** Plain reason a packet was left out of the score. */
    fun why(c: PairClass): String = when (c) {
        PairClass.OTHER_UNAVAILABLE -> "the other radio's link was down or silent"
        PairClass.INCOMPATIBLE_CONFIG -> "the radios were on different settings"
        PairClass.UNKNOWN_CONFIG -> "a radio's preset or frequency is not known"
        PairClass.AMBIGUOUS -> "the packet id could not be matched"
        PairClass.RELAYED -> "only repeated copies were heard"
        else -> "not scored"
    }

    fun from(points: List<DualPoint>, keep: Int = 40, window: Int = 20, demodLimitDb: Double = DEFAULT_LIMIT_DB): Live = of(events(points), keep, window, demodLimitDb)

    fun of(input: List<Event>, keep: Int = 40, window: Int = 20, demodLimitDb: Double = DEFAULT_LIMIT_DB): Live {
        val all = input.filter { it.counted }
        val leftOutCount = input.count { it.leftOut != null }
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
            leftOut = leftOutCount,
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
            roll < pBoth + pAOnly -> PairClass.MOBILE_ONLY
            else -> PairClass.REFERENCE_ONLY
        }
        val base = -14.0 + rnd.nextDouble() * 22.0
        val snrA = if (cls == PairClass.REFERENCE_ONLY) null else round1(base + edgeDb / 2 + (rnd.nextDouble() - 0.5) * 2)
        val snrB = if (cls == PairClass.MOBILE_ONLY) null else round1(base - edgeDb / 2 + (rnd.nextDouble() - 0.5) * 2)
        if (cls == PairClass.MOBILE_ONLY) score++ else if (cls == PairClass.REFERENCE_ONLY) score--
        val from = senders[n++ % senders.size]
        fun rssi(s: Double?) = s?.let { (-118 + it * 1.6).toInt() }
        return DualPoint(ms, cls, from, rssi(snrA), rssi(snrB), snrA, snrB, score)
    }

    /** Milliseconds until the next made-up packet: 0.6 to 2.4 s, like a busy local mesh. */
    fun gapMs(): Long = 600L + rnd.nextLong(1800L)

    /** True about one time in eight: the demo shows this app sending a probe from one radio. */
    fun sendsProbe(): Boolean = rnd.nextInt(8) == 0

    /** A made-up test packet sent by radio [by] ('A' or 'B') and heard straight from it by the other radio. */
    fun probe(ms: Long, by: Char): CompareFeed.Event {
        val snr = round1(2.0 + rnd.nextDouble() * 8.0); val rssi = (-96 + snr * 1.5).toInt()
        return if (by == 'A') CompareFeed.Event(ms, false, true, null, snr, null, rssi, 'A') else CompareFeed.Event(ms, true, false, snr, null, rssi, null, 'B')
    }

    private fun round1(v: Double) = kotlin.math.round(v * 10) / 10
}
