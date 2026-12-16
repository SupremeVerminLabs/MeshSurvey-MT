package meshsurvey.core.analysis

import meshsurvey.core.engine.LinkHealth
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.RadioInfo
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/** One packet in a two-radio run, in time order, with the running score of radio A after it. */
data class DualPoint(
    val ms: Long, val cls: PairClass, val fromNode: Long,
    val rssiA: Int?, val rssiB: Int?, val snrA: Double?, val snrB: Double?,
    val scoreA: Int,
    /** Which radio heard it. Defaults to "has a reading"; packets left out of the score pass it explicitly. */
    val heardA: Boolean = snrA != null || rssiA != null, val heardB: Boolean = snrB != null || rssiB != null,
)

enum class DualLeader { NONE, A, B }

/**
 * The game-style score of a two-radio run. Only packets that at least one radio heard can be counted (a packet neither
 * heard leaves no trace). A packet only one radio heard is +1 for that radio and −1 for the other, so the score is
 * zero-sum: radio B's score is always −[scoreA]. Only a copy heard straight from the sender is a hit: when one radio heard
 * only a repeated copy (for example the other radio's own rebroadcast), the packet counts for the direct radio alone, and a
 * packet neither heard directly is left out ([PairClass.RELAYED]). Packets heard while the other radio's link was down or silent, on
 * different or unverified settings (preset and frequency must be known and equal), or with an ambiguous packet id are
 * excluded, not scored. A leader is only named when the radios are known to be together.
 */
data class DualScore(
    val aOnly: Int, val bOnly: Int, val both: Int,
    /** Excluded because the other radio was not logging (disconnected, link silent, or not started). */
    val excludedLinkGaps: Int,
    /** Excluded for different radio settings or an ambiguous packet id. */
    val excludedOther: Int,
    val points: List<DualPoint>,
    /** Two-sided exact binomial (sign) test of A-only vs B-only packets against an even split; null with none. */
    val pValue: Double?,
    val leader: DualLeader,
    /** Set when the lead disappears if the single sender that helped the leader most is left out. */
    val dependsOnOneSender: Long?,
    val verdict: String,
    /** Left out because preset or frequency was not known for one radio (not the same as a known mismatch, see [excludedOther]). */
    val excludedUnknownSettings: Int = 0,
    /**
     * The counts would name a leader, but nothing shows the radios were side by side (MET-09): no leader is named until the
     * user confirms it for this run. The counts and signal readings stay as they are.
     */
    val needsCoLocation: Boolean = false,
    /** Left out because neither radio heard the sender itself, only repeated copies. */
    val excludedRelayed: Int = 0,
    /** Packets at least one radio heard that are not in the score (relayed, different settings, link gap...), in time order. */
    val leftOut: List<DualPoint> = emptyList(),
) {
    val scoreA get() = aOnly - bOnly
    val scoreB get() = bOnly - aOnly
    val comparable get() = aOnly + bOnly + both
}

object DualScoring {
    /** Below this many comparable packets the score is shown but no leader is named. */
    const val MIN_COMPARABLE = 30
    /** At least this many one-sided packets before a lead can be called. */
    const val MIN_ONE_SIDED = 10

    /**
     * [r] from [PairCompare.compare] with radio A as "mobile" and radio B as "reference". [confirmedTogether]: the user
     * confirmed for this run that the radios are side by side; needed unless positions each radio's own device recorded show
     * it. Two radios on one app share the station's position, which does not. Measured separation over 100 m always wins.
     */
    fun score(r: PairResult, nameA: String = "A", nameB: String = "B", confirmedTogether: Boolean = false): DualScore {
        var s = 0
        val points = r.packets
            .filter { it.cls == PairClass.BOTH || it.cls == PairClass.MOBILE_ONLY || it.cls == PairClass.REFERENCE_ONLY }
            .sortedBy { it.mobile?.rxMs ?: it.reference?.rxMs ?: 0 }
            .map { p ->
                when (p.cls) { PairClass.MOBILE_ONLY -> s++; PairClass.REFERENCE_ONLY -> s--; else -> {} }
                DualPoint(p.mobile?.rxMs ?: p.reference!!.rxMs, p.cls, p.fromNode, p.mobile?.rssi, p.reference?.rssi,
                    p.mobile?.snr, p.reference?.snr, s)
            }
        val leftOut = r.packets
            .filter { it.cls != PairClass.BOTH && it.cls != PairClass.MOBILE_ONLY && it.cls != PairClass.REFERENCE_ONLY }
            .sortedBy { it.mobile?.rxMs ?: it.reference?.rxMs ?: 0 }
            .map { p -> DualPoint(p.mobile?.rxMs ?: p.reference!!.rxMs, p.cls, p.fromNode, p.mobile?.rssi, p.reference?.rssi,
                p.mobile?.snr, p.reference?.snr, 0, heardA = p.mobile != null, heardB = p.reference != null) }
        val aOnly = points.count { it.cls == PairClass.MOBILE_ONLY }
        val bOnly = points.count { it.cls == PairClass.REFERENCE_ONLY }
        val both = points.count { it.cls == PairClass.BOTH }
        val n1 = aOnly + bOnly
        val p = if (n1 == 0) null else signTest(minOf(aOnly, bOnly), n1)
        val lead = when { aOnly > bOnly -> DualLeader.A; bOnly > aOnly -> DualLeader.B; else -> DualLeader.NONE }

        // Robustness: one chatty sender (e.g. a node right next to one antenna) should not decide the result alone.
        val net = points.filter { it.cls != PairClass.BOTH }.groupBy { it.fromNode }
            .mapValues { (_, v) -> v.count { it.cls == PairClass.MOBILE_ONLY } - v.count { it.cls == PairClass.REFERENCE_ONLY } }
        val oneSender = when (lead) {
            DualLeader.A -> net.maxByOrNull { it.value }?.takeIf { it.value > 0 && (aOnly - bOnly) - it.value <= 0 }?.key
            DualLeader.B -> net.minByOrNull { it.value }?.takeIf { it.value < 0 && (bOnly - aOnly) + it.value <= 0 }?.key
            DualLeader.NONE -> null
        }
        val comparable = aOnly + bOnly + both
        val significant = comparable >= MIN_COMPARABLE && n1 >= MIN_ONE_SIDED && p != null && p < 0.05 && lead != DualLeader.NONE
        val together = r.stats.coLocated == true || (confirmedTogether && r.stats.coLocated != false)
        val called = significant && oneSender == null && together
        val unknownCfg = r.stats.excludedUnknownConfig
        val more = "${if (lead == DualLeader.A) nameA else nameB} heard more: ${max(aOnly, bOnly)} vs ${minOf(aOnly, bOnly)} heard by only one radio"
        val verdict = when {
            comparable < MIN_COMPARABLE -> "Too early to call: $comparable of $MIN_COMPARABLE packets so far" +
                (if (unknownCfg > 0) " · $unknownCfg left out: settings not known" else "") +
                (if (r.stats.excludedIncompatible > 0) " · ${r.stats.excludedIncompatible} left out: different settings" else "") +
                (if (r.stats.relayedNotCounted > 0) " · ${r.stats.relayedNotCounted} left out: heard only through a repeater" else "")
            significant && oneSender == null && r.stats.coLocated == false -> "No equipment verdict: the radios were over 100 m apart ($more)"
            significant && oneSender == null && !together -> "No equipment verdict yet: confirm the radios are side by side ($more)"
            n1 == 0 -> "Even: both radios heard every one of $comparable packets"
            called -> "${if (lead == DualLeader.A) nameA else nameB} is hearing more packets " +
                "(${max(aOnly, bOnly)} vs ${minOf(aOnly, bOnly)} heard by only one radio; sign test p = ${fmtP(p!!)})"
            significant && oneSender != null -> "Too close to call: the lead comes from one sender (${MeshEnums.nodeId(oneSender)}) alone"
            else -> "Too close to call: $aOnly vs $bOnly packets heard by only one radio could be chance" +
                (p?.let { " (p = ${fmtP(it)})" } ?: "")
        }
        return DualScore(aOnly, bOnly, both,
            excludedLinkGaps = r.stats.excludedUnavailable, excludedOther = r.stats.excludedIncompatible + r.stats.ambiguous,
            points = points, pValue = p, leader = if (called) lead else DualLeader.NONE,
            dependsOnOneSender = oneSender.takeIf { significant }, verdict = verdict, excludedUnknownSettings = unknownCfg,
            needsCoLocation = significant && oneSender == null && r.stats.coLocated == null && !confirmedTogether,
            excludedRelayed = r.stats.relayedNotCounted, leftOut = leftOut)
    }

    private fun fmtP(p: Double) = if (p < 0.001) "< 0.001" else ((p * 1000).toInt() / 1000.0).toString()

    /** Two-sided exact binomial test with p = 0.5: probability of a split at least this uneven ([k] = the smaller count). */
    fun signTest(k: Int, n: Int): Double {
        require(n > 0 && k in 0..n)
        val kk = minOf(k, n - k)
        // sum_{i<=kk} C(n,i) / 2^n in log space (n can be thousands)
        var logC = 0.0
        val terms = ArrayList<Double>(kk + 1)
        for (i in 0..kk) {
            if (i > 0) logC += ln((n - i + 1).toDouble()) - ln(i.toDouble())
            terms += logC - n * ln(2.0)
        }
        val m = terms.max()
        val cdf = exp(m) * terms.sumOf { exp(it - m) }
        return minOf(1.0, 2 * cdf)
    }

    /** CSV of a run for re-plotting (spreadsheets, video editors). Times are ms since the run started. */
    fun csv(score: DualScore, startMs: Long, nameA: String, nameB: String): String = buildString {
        fun col(n: String) = n.replace(Regex("[^A-Za-z0-9_-]+"), "_").trim('_').ifEmpty { "radio" }
        val ca = "A_" + col(nameA); val cb = "B_" + col(nameB)
        appendLine("seconds_since_start,heard_by,from,rssi_$ca,rssi_$cb,snr_$ca,snr_$cb,score_$ca,score_$cb")
        score.points.forEach { p ->
            val by = when (p.cls) { PairClass.BOTH -> "both"; PairClass.MOBILE_ONLY -> "A_only"; else -> "B_only" }
            appendLine(listOf(((p.ms - startMs) / 1000.0).toString(), by, MeshEnums.nodeId(p.fromNode), p.rssiA?.toString().orEmpty(),
                p.rssiB?.toString().orEmpty(), p.snrA?.toString().orEmpty(), p.snrB?.toString().orEmpty(), p.scoreA.toString(), (-p.scoreA).toString())
                .joinToString(","))
        }
    }
}

enum class LinkQuality(val label: String) {
    CLEAN("No link gaps detected"),
    GAPS("Some link gaps"),
    UNRELIABLE("Unreliable link"),
}

object DualQuality {
    /**
     * Badge for a run. "No link gaps detected" is not "no losses": a link can lose a packet without any sign at all.
     * [a] and [b] are each radio's link trouble during the run (cumulative health minus the value at the run's start).
     */
    fun of(score: DualScore, a: LinkHealth, b: LinkHealth, runMs: Long): LinkQuality {
        val events = a.drops + b.drops + a.stalls + b.stalls
        val stalled = a.stalledMs + b.stalledMs
        val excludedShare = score.excludedLinkGaps.toDouble() / max(1, score.comparable + score.excludedLinkGaps)
        return when {
            events >= 3 || (runMs > 0 && stalled > runMs / 10) || excludedShare > 0.2 || a.stalledNow || b.stalledNow -> LinkQuality.UNRELIABLE
            events > 0 || score.excludedLinkGaps > 0 -> LinkQuality.GAPS
            else -> LinkQuality.CLEAN
        }
    }
}

enum class CheckState { OK, WARN, ASK }
data class SetupCheck(val title: String, val state: CheckState, val detail: String)

/** Setup checks for a fair two-radio comparison: what the app can read from both radios, plus what only the user can confirm. */
object DualSetup {
    fun checks(a: RadioInfo, b: RadioInfo, androidPhone: Boolean): List<SetupCheck> {
        val out = ArrayList<SetupCheck>()
        fun same(title: String, va: Any?, vb: Any?, why: String) {
            out += when {
                va == null || vb == null -> SetupCheck(title, CheckState.ASK, "Not reported by ${if (va == null) "A" else "B"}; check it on the radios. $why")
                va == vb -> SetupCheck(title, CheckState.OK, "Both $va")
                else -> SetupCheck(title, CheckState.WARN, "A: $va, B: $vb. $why")
            }
        }
        same("Same preset", a.preset, b.preset, "Packets on different settings are left out of the score.")
        same("Same region", a.region, b.region, "Different regions use different frequencies.")
        same("Same frequency slot", a.overrideFrequencyMhz ?: a.channelNum, b.overrideFrequencyMhz ?: b.channelNum,
            "Different slots hear different traffic.")
        same("Same transmit power", a.txPowerDbm, b.txPowerDbm, "Matters for pings you send; receiving is not affected.")
        same("Same firmware", a.firmware, b.firmware, "Firmware versions can differ in filtering and reporting.")
        val ble = listOf(a.linkKind, b.linkKind).count { it == LinkKind.BLE }
        out += when (ble) {
            0 -> SetupCheck("Wired or network links", CheckState.OK, "Neither radio is on Bluetooth")
            1 -> SetupCheck("One radio on Bluetooth", CheckState.WARN,
                "Bluetooth drops packets more often than USB. If the Bluetooth radio loses, swap the links and repeat.")
            else -> SetupCheck("Both radios on Bluetooth", CheckState.WARN,
                "Two Bluetooth radios on one device is the least reliable setup. Use USB for at least one if you can.")
        }
        if (androidPhone) out += SetupCheck("Phone battery setting", CheckState.ASK,
            "Settings → Background logging → allow unrestricted use, or Android may pause the app with the screen off.")
        out += SetupCheck("Antennas matched", CheckState.ASK, "Same height and orientation, same cable length, away from metal and each other's near field.")
        out += SetupCheck("Spacing", CheckState.ASK, "At least about a wavelength apart (≈ 35 cm at 915 MHz, 70 cm at 433 MHz) and in the same spot otherwise.")
        out += SetupCheck("Nothing else connected", CheckState.ASK, "Close other apps using these radios and don't change their settings mid-run.")
        return out
    }

    fun modelName(i: RadioInfo): String? = i.hwModel?.let { MeshEnums.hwModelName(it).replace('_', ' ') }
}
