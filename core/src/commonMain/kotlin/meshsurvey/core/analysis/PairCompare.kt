package meshsurvey.core.analysis

import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.Observation
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.SurveySession
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.util.Geo
import kotlin.math.abs

/** Everything one receiver recorded over the period being compared (own data or imported). */
data class ReceiverData(
    val label: String,
    val receiverNode: Long?,
    val sessions: List<SurveySession>,
    val observations: List<Observation>,
    val track: List<TrackPoint>,
    val windows: List<LoggingWindow>,
)

enum class PairClass(val label: String) {
    BOTH("Observed by both receivers"),
    REFERENCE_ONLY("Reference receiver only"),
    MOBILE_ONLY("Mobile receiver only"),
    OTHER_UNAVAILABLE("Other receiver was not logging"),
    INCOMPATIBLE_CONFIG("Receivers on different radio settings"),
    /** Preset or frequency not known for one receiver: it cannot be shown that both could have heard the packet (MET-02). */
    UNKNOWN_CONFIG("Radio settings not known"),
    AMBIGUOUS("Ambiguous match"),
    /** Neither radio heard the sender's own transmission, only repeated copies: not counted for either radio. */
    RELAYED("Heard only through a repeater"),
}

/**
 * Why a packet's class depends on a repeated copy. A copy that came through a repeater says nothing about whether that radio
 * heard the sender itself, so it is never counted as a hit.
 */
enum class RelayNote {
    /** One radio heard the sender directly, the other only a repeated copy: counted for the direct radio only. */
    OTHER_RELAYED,
    /** As [OTHER_RELAYED], and the repeater's ID byte matches the radio that heard it directly: likely that radio's own echo. */
    OTHER_ECHO,
    /** Both heard only repeated copies, from the same repeater as far as the packets show (one ID byte on Meshtastic). */
    SAME_REPEATER,
    /** Same packet, different source: both heard only repeated copies, each from a different repeater. */
    DIFFERENT_REPEATERS,
    /** Both heard only repeated copies; which repeater sent one of them is not reported. */
    REPEATER_UNKNOWN,
    /** Only one radio logged it, and only through a repeater. */
    ONE_LOG_RELAYED,
}

data class Position(val lat: Double, val lon: Double, val accuracyM: Double?, val fromTrack: Boolean)

/** One packet (sender + packet id) and how the two receivers' logs relate for it. */
data class PairedPacket(
    val fromNode: Long,
    val packetId: Long,
    val cls: PairClass,
    val mobile: Observation?,
    val reference: Observation?,
    /** Where the mobile receiver was at that moment; null when no valid position was recorded (never invented). */
    val mobilePosition: Position?,
    val note: String,
    val relay: RelayNote? = null,
) {
    /**
     * Both receivers heard the copy sent by the original sender itself (MET-04). Only then do their RSSI/SNR describe the same
     * transmitter; a relayed copy, or one whose path is unknown, describes whoever transmitted that copy.
     */
    val bothDirect: Boolean get() = mobile?.let(PairCompare::knownDirect) == true && reference?.let(PairCompare::knownDirect) == true
}

data class PairStats(
    val mobileTotal: Int,
    val referenceTotal: Int,
    val both: Int,
    val referenceOnly: Int,
    val mobileOnly: Int,
    val excludedUnavailable: Int,
    val excludedIncompatible: Int,
    val ambiguous: Int,
    val excludedOwnPackets: Int,
    val excludedLateQueued: Int,
    /** Median of (mobile clock − reference clock) over matched packets, ms. */
    val clockSkewMs: Long?,
    /** Matched packets: mobile minus reference, in dB. */
    val snrDiff: Summary?,
    val rssiDiff: Summary?,
    /** Median distance between the receivers over matched packets where both positions are known (m). */
    val medianSeparationM: Double?,
    val separationSamples: Int,
    /** Left out because preset or frequency was not known for one receiver (kept apart from a known mismatch). */
    val excludedUnknownConfig: Int = 0,
    /** Matched packets left out of [snrDiff]/[rssiDiff] because one copy was relayed or its path is unknown. */
    val signalExcludedNotDirect: Int = 0,
    /**
     * Matched packets whose two positions were recorded by the same device (one station position logged for both radios).
     * They say nothing about how far apart the radios were, so they are not separation samples (MET-09).
     */
    val sharedPositionSamples: Int = 0,
    /** Left out because neither radio heard the sender directly, only repeated copies ([PairClass.RELAYED]). */
    val relayedNotCounted: Int = 0,
    /** Counted for one radio only because the other heard just a repeated copy. */
    val otherHeardRelayed: Int = 0,
    /** Of [otherHeardRelayed]: the repeater's ID byte matches the radio that heard it directly (likely its own echo). */
    val echoedByOtherRadio: Int = 0,
    /** Same packet, different source: both radios heard only repeated copies, from different repeaters. */
    val differentRepeaters: Int = 0,
    /** Both radios heard only repeated copies from the same repeater, as far as the packets show. */
    val sameRepeater: Int = 0,
    /** Counted packets where a copy carries no hop information (older firmware): a relay cannot be ruled out for them. */
    val pathUnknown: Int = 0,
) {
    /** Packets both receivers could fairly have heard: both logging, same settings, unambiguous. */
    val comparable get() = both + referenceOnly + mobileOnly

    /** Of the reference's comparable packets, the share the mobile also logged. Denominator: both + reference-only. */
    val mobileShareOfReference: Double? get() = (both + referenceOnly).takeIf { it > 0 }?.let { both.toDouble() / it }
    val referenceShareOfMobile: Double? get() = (both + mobileOnly).takeIf { it > 0 }?.let { both.toDouble() / it }

    /**
     * True when the receivers were within 100 m for most matched packets, so differences can reflect equipment; null = not
     * known. Only positions each receiver recorded independently count ([medianSeparationM] is over those).
     */
    val coLocated: Boolean? get() = medianSeparationM?.let { it <= 100.0 }.takeIf { separationSamples >= 10 }

    fun shareText(share: Double?, of: String, denominator: Int) = share?.let {
        "${(it * 100).toInt()}% of $denominator packets $of (an overlap of logs, not a packet delivery rate)"
    } ?: "no comparable packets"
}

data class PairResult(val mobile: ReceiverData, val reference: ReceiverData, val packets: List<PairedPacket>, val stats: PairStats)

/**
 * Compares two receivers' logs packet by packet. A packet is identified by sender + packet id, which Meshtastic keeps
 * the same across relays; each receiver logs only the first copy it hears (firmware drops duplicates), so a match
 * means both heard the packet by some path. Unmatched packets are *not* treated as lost: the other receiver may have
 * been filtered by its firmware, out of sync, or simply out of range at its own location.
 */
object PairCompare {
    /** Same packet id further apart than this is not trusted as the same packet. Allows for clock offsets between devices. */
    const val MATCH_WINDOW_MS = 120_000L
    /** A track point is only used as "where the mobile was" if this close in time. */
    const val POSITION_WINDOW_MS = 10_000L

    fun compare(mobile: ReceiverData, reference: ReceiverData): PairResult {
        val own = setOfNotNull(mobile.receiverNode, reference.receiverNode)
        var ownCount = 0; var late = 0
        fun usable(o: Observation): Boolean {
            if (o.fromNode in own) { ownCount++; return false }
            if (o.status == RxStatus.QUEUED_LATE) { late++; return false }   // reception time unknown
            return true
        }
        val m = mobile.observations.filter(::usable).groupBy { it.fromNode to it.packetId }
        val r = reference.observations.filter(::usable).groupBy { it.fromNode to it.packetId }

        // Clock offset (mobile − reference), from the packets both logged with verified settings (the same set counted as
        // "both" below). One-sided packets are checked against the other receiver's logging windows, settings and track in
        // that receiver's own clock; without this, a phone clock a minute off placed reference-only packets on the wrong part
        // of the drive and counted packets as missed while the other receiver was not logging (remediation item 3).
        // No matched packet: the offset cannot be measured and the clocks are taken as agreeing (reported as unknown).
        val skew = Stats.median(m.mapNotNull { (key, ml) ->
            val mo = ml.singleOrNull(); val ro = r[key]?.singleOrNull()
            if (mo != null && ro != null && abs(mo.rxMs - ro.rxMs) <= MATCH_WINDOW_MS &&
                settings(Cfg(mo.preset, mo.region, mo.frequencyMhz), Cfg(ro.preset, ro.region, ro.frequencyMhz)) == Settings.VERIFIED)
                (mo.rxMs - ro.rxMs).toDouble() else null
        })?.toLong()
        val offset = skew ?: 0L

        val packets = ArrayList<PairedPacket>()
        for (key in (m.keys + r.keys)) {
            val ml = m[key].orEmpty(); val rl = r[key].orEmpty()
            val mo = ml.singleOrNull(); val ro = rl.singleOrNull()
            packets += when {
                ml.size > 1 || rl.size > 1 -> PairedPacket(key.first, key.second, PairClass.AMBIGUOUS, ml.firstOrNull(), rl.firstOrNull(),
                    ml.firstOrNull()?.let(::ownPos), "the same packet id appears more than once in one log (id reuse or duplicate import)")
                mo != null && ro != null -> {
                    if (abs(mo.rxMs - ro.rxMs) > MATCH_WINDOW_MS)
                        PairedPacket(key.first, key.second, PairClass.AMBIGUOUS, mo, ro, ownPos(mo),
                            "same packet id but logged ${abs(mo.rxMs - ro.rxMs) / 1000} s apart; probably a reused id")
                    else when (settings(Cfg(mo.preset, mo.region, mo.frequencyMhz), Cfg(ro.preset, ro.region, ro.frequencyMhz))) {
                        Settings.MISMATCH -> PairedPacket(key.first, key.second, PairClass.INCOMPATIBLE_CONFIG, mo, ro, ownPos(mo),
                            "receivers on ${cfgText(mo.preset, mo.region, mo.frequencyMhz)} vs ${cfgText(ro.preset, ro.region, ro.frequencyMhz)}")
                        Settings.UNKNOWN -> PairedPacket(key.first, key.second, PairClass.UNKNOWN_CONFIG, mo, ro, ownPos(mo),
                            "preset or frequency not known for one receiver (${cfgText(mo.preset, mo.region, mo.frequencyMhz)} vs ${cfgText(ro.preset, ro.region, ro.frequencyMhz)})")
                        Settings.VERIFIED -> heardByBoth(key, mo, ro, mobile, reference, ownPos(mo) ?: trackPos(mobile, mo.rxMs))
                    }
                }
                ro != null -> classifyOneSided(ro, ro.rxMs + offset, other = mobile, oneSided = PairClass.REFERENCE_ONLY, mobileSide = false, mobile = mobile)
                else -> classifyOneSided(mo!!, mo.rxMs - offset, other = reference, oneSided = PairClass.MOBILE_ONLY, mobileSide = true, mobile = mobile)
            }.let { p ->
                // only one log has it, and only as a repeated copy: neither radio heard the sender itself
                val o = p.mobile ?: p.reference
                if ((p.cls == PairClass.MOBILE_ONLY || p.cls == PairClass.REFERENCE_ONLY) && o != null && path(o) == CopyPath.RELAYED)
                    p.copy(cls = PairClass.RELAYED, relay = RelayNote.ONE_LOG_RELAYED, note = "heard only through a repeater, and only one radio logged it")
                else p
            }
        }
        packets.sortBy { it.reference?.rxMs ?: it.mobile?.rxMs?.minus(offset) ?: 0 }   // reference clock

        val matched = packets.filter { it.cls == PairClass.BOTH }
        // Separation: only where each receiver's position was recorded by its own device. Two radios on one app are logged
        // with the same station position, which shows nothing about the distance between them (MET-09).
        val positioned = matched.filter { it.mobilePosition != null && it.reference!!.lat != null && it.reference.lon != null }
        val (independent, shared) = positioned.partition { it.mobile!!.originDevice != it.reference!!.originDevice }
        val seps = independent.map { p -> Geo.distanceM(p.mobilePosition!!.lat, p.mobilePosition.lon, p.reference!!.lat!!, p.reference.lon!!) }
        // Signal differences: only packets both heard straight from the sender (MET-04)
        val direct = matched.filter { it.bothDirect }
        val stats = PairStats(
            mobileTotal = m.values.sumOf { it.size }, referenceTotal = r.values.sumOf { it.size },
            both = matched.size,
            referenceOnly = packets.count { it.cls == PairClass.REFERENCE_ONLY },
            mobileOnly = packets.count { it.cls == PairClass.MOBILE_ONLY },
            excludedUnavailable = packets.count { it.cls == PairClass.OTHER_UNAVAILABLE },
            excludedIncompatible = packets.count { it.cls == PairClass.INCOMPATIBLE_CONFIG },
            ambiguous = packets.count { it.cls == PairClass.AMBIGUOUS },
            excludedOwnPackets = ownCount, excludedLateQueued = late, clockSkewMs = skew,
            snrDiff = Stats.summary(direct.mapNotNull { p -> p.mobile!!.snr?.let { a -> p.reference!!.snr?.let { b -> a - b } } }),
            rssiDiff = Stats.summary(direct.mapNotNull { p -> p.mobile!!.rssi?.let { a -> p.reference!!.rssi?.let { b -> (a - b).toDouble() } } }),
            medianSeparationM = Stats.median(seps), separationSamples = seps.size,
            excludedUnknownConfig = packets.count { it.cls == PairClass.UNKNOWN_CONFIG },
            signalExcludedNotDirect = matched.size - direct.size, sharedPositionSamples = shared.size,
            relayedNotCounted = packets.count { it.cls == PairClass.RELAYED },
            otherHeardRelayed = packets.count { it.relay == RelayNote.OTHER_RELAYED || it.relay == RelayNote.OTHER_ECHO },
            echoedByOtherRadio = packets.count { it.relay == RelayNote.OTHER_ECHO },
            differentRepeaters = packets.count { it.relay == RelayNote.DIFFERENT_REPEATERS },
            sameRepeater = packets.count { it.relay == RelayNote.SAME_REPEATER },
            pathUnknown = packets.count { p -> p.cls in COUNTED && listOfNotNull(p.mobile, p.reference).any { path(it) == CopyPath.UNKNOWN } },
        )
        return PairResult(mobile, reference, packets, stats)
    }

    private val COUNTED = setOf(PairClass.BOTH, PairClass.MOBILE_ONLY, PairClass.REFERENCE_ONLY)

    /**
     * Both logs have the packet on the same settings. Only a copy heard straight from the sender counts as a hit: the other
     * test radio (or any repeater) repeating it must not make up for a miss. A copy whose path is not reported is counted as
     * before and reported apart ([PairStats.pathUnknown]).
     */
    private fun heardByBoth(key: Pair<Long, Long>, mo: Observation, ro: Observation, mobile: ReceiverData, reference: ReceiverData,
                            pos: Position?): PairedPacket {
        val pm = path(mo); val pr = path(ro)
        fun echo(relayed: Observation, directNode: Long?) =
            // Meshtastic only: its relay byte is the last byte of the repeater's node number, as the test radio's node number is here
            if (relayed.protocol != "meshcore" && directNode != null && relayed.relayByte != null && relayed.relayByte == (directNode and 0xffL).toInt())
                RelayNote.OTHER_ECHO
            else RelayNote.OTHER_RELAYED
        fun echoText(n: RelayNote, by: String) = if (n == RelayNote.OTHER_ECHO) " (likely repeated by $by, going by the repeater's ID byte)" else ""
        return when {
            pm == CopyPath.RELAYED && pr == CopyPath.RELAYED -> {
                val sm = repeater(mo); val sr = repeater(ro)
                val n = when {
                    sm == null || sr == null -> RelayNote.REPEATER_UNKNOWN
                    sm.startsWith(sr) || sr.startsWith(sm) -> RelayNote.SAME_REPEATER
                    else -> RelayNote.DIFFERENT_REPEATERS
                }
                PairedPacket(key.first, key.second, PairClass.RELAYED, mo, ro, pos, when (n) {
                    RelayNote.DIFFERENT_REPEATERS -> "same packet, different source: each radio heard it through a different repeater"
                    RelayNote.SAME_REPEATER -> "both radios heard it only through the same repeater (as far as the packets show)"
                    else -> "both radios heard it only through a repeater"
                }, n)
            }
            pm == CopyPath.RELAYED -> echo(mo, reference.receiverNode).let { n ->
                PairedPacket(key.first, key.second, PairClass.REFERENCE_ONLY, null, ro, pos,
                    "${mobile.label} heard only a repeated copy" + echoText(n, reference.label), n) }
            pr == CopyPath.RELAYED -> echo(ro, mobile.receiverNode).let { n ->
                PairedPacket(key.first, key.second, PairClass.MOBILE_ONLY, mo, null, pos,
                    "${reference.label} heard only a repeated copy" + echoText(n, mobile.label), n) }
            else -> PairedPacket(key.first, key.second, PairClass.BOTH, mo, ro, pos, "")
        }
    }

    /** The repeater a relayed copy came from, as far as the packet says: MeshCore key prefix, or Meshtastic's one ID byte. */
    private fun repeater(o: Observation): String? =
        o.heardId?.takeIf { it.startsWith("mc:") || it.startsWith("mt:~") } ?: o.relayByte?.takeIf { it > 0 }?.let { "~" + it.toString(16).padStart(2, '0') }

    /** [otherT]: the reception time of [o] converted to [other]'s clock. */
    private fun classifyOneSided(o: Observation, otherT: Long, other: ReceiverData, oneSided: PairClass, mobileSide: Boolean, mobile: ReceiverData): PairedPacket {
        val pos = if (mobileSide) ownPos(o) else trackPos(mobile, otherT)
        if (!logging(other, otherT))
            return PairedPacket(o.fromNode, o.packetId, PairClass.OTHER_UNAVAILABLE, if (mobileSide) o else null, if (mobileSide) null else o, pos,
                "${other.label} was not logging at that time")
        val otherCfg = configAt(other, otherT)
        when (settings(Cfg(o.preset, o.region, o.frequencyMhz), otherCfg)) {
            Settings.MISMATCH -> return PairedPacket(o.fromNode, o.packetId, PairClass.INCOMPATIBLE_CONFIG, if (mobileSide) o else null, if (mobileSide) null else o, pos,
                "${other.label} was on ${cfgText(otherCfg.preset, otherCfg.region, otherCfg.mhz)}")
            Settings.UNKNOWN -> return PairedPacket(o.fromNode, o.packetId, PairClass.UNKNOWN_CONFIG, if (mobileSide) o else null, if (mobileSide) null else o, pos,
                "preset or frequency not known (this packet: ${cfgText(o.preset, o.region, o.frequencyMhz)}; ${other.label}: ${cfgText(otherCfg.preset, otherCfg.region, otherCfg.mhz)})")
            Settings.VERIFIED -> {}
        }
        return PairedPacket(o.fromNode, o.packetId, oneSided, if (mobileSide) o else null, if (mobileSide) null else o, pos,
            if (pos == null && !mobileSide) "no valid mobile position within ${POSITION_WINDOW_MS / 1000} s, so not placed on the map" else "")
    }

    /** Two resolved frequencies closer than this are the same channel (rounding in logs and firmware reports). */
    const val FREQ_TOLERANCE_MHZ = 0.010

    /** How a logged copy reached the radio. */
    enum class CopyPath { DIRECT, RELAYED, UNKNOWN }

    /**
     * Meshtastic: direct when hop_start is reported and equal to hop_limit, relayed when it is reported and differs. MeshCore
     * (no hop_start): a flood packet whose path lists no repeaters (hops_away 0) is direct, one with repeaters is relayed.
     * Anything else (older firmware without hop_start, direct-routed MeshCore packets) is unknown.
     */
    fun path(hopStart: Int?, hopLimit: Int?, hopsAway: Int?): CopyPath = when {
        hopStart != null -> if (hopStart == hopLimit) CopyPath.DIRECT else CopyPath.RELAYED
        hopsAway != null -> if (hopsAway == 0) CopyPath.DIRECT else CopyPath.RELAYED
        else -> CopyPath.UNKNOWN
    }

    fun path(o: Observation): CopyPath = path(o.hopStart, o.hopLimit, o.hopsAway)

    /** The copy heard was sent by the original sender itself ([path] is [CopyPath.DIRECT]). */
    fun knownDirect(o: Observation): Boolean = path(o) == CopyPath.DIRECT

    internal class Cfg(val preset: String?, val region: String?, val mhz: Double?)
    internal enum class Settings { VERIFIED, MISMATCH, UNKNOWN }

    /**
     * Could both receivers have heard the same packet (MET-02)? MISMATCH: a value known on both sides differs. VERIFIED: preset
     * and resolved frequency are known on both sides and equal (the region is then implied). Anything else is UNKNOWN: left
     * out of scoring, and reported apart from a mismatch.
     */
    internal fun settings(a: Cfg, b: Cfg): Settings = when {
        a.preset != null && b.preset != null && a.preset != b.preset -> Settings.MISMATCH
        a.region != null && b.region != null && a.region != b.region -> Settings.MISMATCH
        a.mhz != null && b.mhz != null && abs(a.mhz - b.mhz) > FREQ_TOLERANCE_MHZ -> Settings.MISMATCH
        a.preset == null || b.preset == null || a.mhz == null || b.mhz == null -> Settings.UNKNOWN
        else -> Settings.VERIFIED
    }

    private fun cfgText(preset: String?, region: String?, mhz: Double?) =
        "${preset ?: "preset ?"}/${region ?: "region ?"}/${mhz?.let { "${(it * 1000).toLong() / 1000.0} MHz" } ?: "frequency ?"}"

    private fun ownPos(o: Observation): Position? =
        if (o.lat != null && o.lon != null) Position(o.lat, o.lon, o.accuracyM, fromTrack = false) else null

    /** Nearest recorded track point within ±10 s; null otherwise. Positions are never interpolated or invented. */
    private fun trackPos(d: ReceiverData, t: Long): Position? =
        d.track.minByOrNull { abs(it.ms - t) }?.takeIf { abs(it.ms - t) <= POSITION_WINDOW_MS }?.let { Position(it.lat, it.lon, it.accuracyM, true) }

    /** Was this receiver logging at time t (its own clock)? Uses logging windows, falling back to session spans. */
    fun logging(d: ReceiverData, t: Long): Boolean =
        if (d.windows.isNotEmpty()) d.windows.any { t >= it.startMs - 5_000 && t <= it.endMs + 5_000 }
        else d.sessions.any { t >= it.startedMs && t <= (it.endedMs ?: Long.MAX_VALUE) }

    /** How far in time another reception of the same receiver may be to stand in for a value its session did not record. */
    const val CONFIG_NEIGHBOUR_MS = 300_000L

    /**
     * The receiver's settings at time t: from the session covering t, with values the session did not record taken from that
     * receiver's own reception nearest in time (within [CONFIG_NEIGHBOUR_MS]). Unknown values stay null, never guessed.
     */
    private fun configAt(d: ReceiverData, t: Long): Cfg {
        val s = d.sessions.filter { t >= it.startedMs && t <= (it.endedMs ?: Long.MAX_VALUE) }.maxByOrNull { it.startedMs }
        if (s?.preset != null && s.frequencyMhz != null) return Cfg(s.preset, s.region, s.frequencyMhz)
        val near = d.observations.minByOrNull { abs(it.rxMs - t) }?.takeIf { abs(it.rxMs - t) <= CONFIG_NEIGHBOUR_MS }
        return Cfg(s?.preset ?: near?.preset, s?.region ?: near?.region, s?.frequencyMhz ?: near?.frequencyMhz)
    }
}
