package meshsurvey.core.analysis

import meshsurvey.core.map.Grid
import meshsurvey.core.model.EquipmentProfile
import meshsurvey.core.model.Observation
import meshsurvey.core.model.SurveySession
import meshsurvey.core.quality.ConfidenceRules
import kotlin.math.abs
import kotlin.math.roundToLong

/** A set of measurements to compare: e.g. one antenna, one radio, one installation, or one period. */
data class MeasurementGroup(
    val label: String,
    val observations: List<Observation>,
    val sessions: List<SurveySession>,
    val profiles: List<EquipmentProfile> = emptyList(),
)

data class GroupStats(
    val label: String,
    val total: Int,
    /** Observations usable for comparison (confidence Valid or Limited, with position and signal values). */
    val usable: Int,
    val excludedLowConfidence: Int,
    val senders: Int,
    val snr: Summary?,
    val rssi: Summary?,
    val presets: Set<String>,
    val regions: Set<String>,
    val firmware: Set<String>,
    val hwModels: Set<Int>,
    val firstMs: Long?,
    val lastMs: Long?,
    val loggedHours: Double,
    /** Usable receptions that were relayed or whose path is unknown: described above, left out of the matched comparison. */
    val notDirect: Int = 0,
)

/**
 * One place (map cell) and sender heard by both groups on the same radio settings (preset, region, frequency), so equipment
 * is compared under like conditions.
 */
data class Stratum(val cell: Long, val fromNode: Long, val nA: Int, val nB: Int, val snrDiff: Double?, val rssiDiff: Double?,
                   val settings: String = "")

data class EquipmentComparison(
    val a: GroupStats,
    val b: GroupStats,
    /** Same-place, same-sender pairs with enough samples on both sides. */
    val strata: List<Stratum>,
    /** Median over strata of (A − B), dB. Positive = A received stronger. */
    val matchedSnrDiffDb: Double?,
    val matchedSnrCi95: Pair<Double, Double>?,
    val matchedRssiDiffDb: Double?,
    val matchedRssiCi95: Pair<Double, Double>?,
    /** Unmatched difference of overall medians: shown for completeness only, it mixes places and senders. */
    val naiveSnrDiffDb: Double?,
    val limitations: List<String>,
    /** Direct receptions left out because their preset or frequency is not known (A, B): no like-for-like check is possible. */
    val unknownSettingsA: Int = 0,
    val unknownSettingsB: Int = 0,
    /** Direct receptions left out because the other group heard that place and sender only on different settings (A, B). */
    val otherSettingsA: Int = 0,
    val otherSettingsB: Int = 0,
) {
    val sufficient get() = strata.size >= EquipmentCompare.MIN_STRATA
}

/**
 * Compares two groups of measurements fairly: only observations of the **same sender in the same map cell on the same radio
 * settings** are compared, and only receptions known to have come straight from that sender (MET-04): a relayed copy's
 * RSSI/SNR describe the relay that transmitted it. Receptions whose preset or frequency is not known are left out (review
 * item 4): it cannot be shown that both groups listened alike. So differences in where, from whom, by which path and on which
 * settings each group listened do not masquerade as equipment differences.
 * Results are in dB (never percentages). The overall-median difference is reported separately and labelled as such.
 */
object EquipmentCompare {
    const val CELL_M = 100
    const val MIN_PER_STRATUM = 3
    const val MIN_STRATA = 5

    fun usable(o: Observation) = ConfidenceRules.classify(o).usableForAggregates && o.lat != null && o.lon != null && (o.snr != null || o.rssi != null)

    fun stats(g: MeasurementGroup): GroupStats {
        val u = g.observations.filter(::usable)
        val sessionsSpan = g.sessions.sumOf { s -> ((s.endedMs ?: s.startedMs) - s.startedMs).coerceAtLeast(0) }
        return GroupStats(
            label = g.label, total = g.observations.size, usable = u.size, excludedLowConfidence = g.observations.size - u.size,
            senders = u.map { it.fromNode }.toSet().size,
            snr = Stats.summary(u.mapNotNull { it.snr }), rssi = Stats.summary(u.mapNotNull { it.rssi?.toDouble() }),
            presets = (u.mapNotNull { it.preset } + g.sessions.mapNotNull { it.preset }).toSet(),
            regions = (u.mapNotNull { it.region } + g.sessions.mapNotNull { it.region }).toSet(),
            firmware = g.sessions.mapNotNull { it.firmware }.toSet(), hwModels = g.sessions.mapNotNull { it.hwModel }.toSet(),
            firstMs = u.minOfOrNull { it.rxMs }, lastMs = u.maxOfOrNull { it.rxMs }, loggedHours = sessionsSpan / 3_600_000.0,
            notDirect = u.count { !PairCompare.knownDirect(it) },
        )
    }

    fun compare(a: MeasurementGroup, b: MeasurementGroup): EquipmentComparison {
        val sa = stats(a); val sb = stats(b)
        val grid = Grid(CELL_M.toDouble())
        val direct = { g: MeasurementGroup -> g.observations.filter { usable(it) && PairCompare.knownDirect(it) } }
        val da = direct(a).map { it to settingsOf(it, a.sessions) }; val db = direct(b).map { it to settingsOf(it, b.sessions) }
        fun strata(d: List<Pair<Observation, SettingsKey?>>) = d.filter { it.second != null }
            .groupBy({ Triple(grid.key(it.first.lat!!, it.first.lon!!), it.first.fromNode, it.second!!) }, { it.first })
        val ga = strata(da); val gb = strata(db)
        val st = ga.keys.intersect(gb.keys).mapNotNull { k ->
            val la = ga[k]!!; val lb = gb[k]!!
            if (la.size < MIN_PER_STRATUM || lb.size < MIN_PER_STRATUM) return@mapNotNull null
            val snr = Stats.median(la.mapNotNull { it.snr })?.let { x -> Stats.median(lb.mapNotNull { it.snr })?.let { y -> x - y } }
            val rssi = Stats.median(la.mapNotNull { it.rssi?.toDouble() })?.let { x -> Stats.median(lb.mapNotNull { it.rssi?.toDouble() })?.let { y -> x - y } }
            Stratum(k.first, k.second, la.size, lb.size, snr, rssi, k.third.text)
        }
        // heard at the same place from the same sender by both groups, but never on the same settings
        val placesA = ga.keys.map { it.first to it.second }.toSet(); val placesB = gb.keys.map { it.first to it.second }.toSet()
        fun other(g: Map<Triple<Long, Long, SettingsKey>, List<Observation>>, og: Map<Triple<Long, Long, SettingsKey>, List<Observation>>,
                  otherPlaces: Set<Pair<Long, Long>>) =
            g.entries.filter { (k, _) -> (k.first to k.second) in otherPlaces && k !in og }.sumOf { it.value.size }
        val otherA = other(ga, gb, placesB); val otherB = other(gb, ga, placesA)
        val unknownA = da.count { it.second == null }; val unknownB = db.count { it.second == null }
        val snrD = st.mapNotNull { it.snrDiff }; val rssiD = st.mapNotNull { it.rssiDiff }

        val lim = ArrayList<String>()
        if (st.size < MIN_STRATA) lim += "Only ${st.size} place-and-sender combinations were heard by both groups with at least $MIN_PER_STRATUM " +
            "direct receptions each on the same radio settings (need $MIN_STRATA). The groups listened in different places, to different senders, " +
            "through relays or on different settings, so no fair comparison is possible."
        if (sa.notDirect > 0 || sb.notDirect > 0) lim += "${sa.notDirect} and ${sb.notDirect} receptions were relayed or of unknown path and are left out " +
            "of the matched comparison: their RSSI/SNR describe the relay that transmitted the copy, not the sender."
        if (unknownA > 0 || unknownB > 0) lim += "$unknownA and $unknownB direct receptions have no known preset or frequency and are left out " +
            "of the matched comparison: it cannot be shown that both groups listened on the same settings."
        if (otherA > 0 || otherB > 0) lim += "$otherA and $otherB receptions were heard at shared places from shared senders, but only on different " +
            "radio settings, and are left out of the matched comparison: SNR and range differ by preset and frequency."
        if (sa.presets.size > 1 || sb.presets.size > 1 || (sa.presets.isNotEmpty() && sb.presets.isNotEmpty() && sa.presets != sb.presets))
            lim += "Different modem presets (${sa.presets.joinToString().ifEmpty { "?" }} vs ${sb.presets.joinToString().ifEmpty { "?" }}): only " +
                "receptions on the same settings are matched; the overall-median difference mixes presets."
        val pooled = st.map { it.settings }.toSet()
        if (pooled.size > 1) lim += "The matched pairs come from ${pooled.size} different radio settings (${pooled.joinToString()}). Each pair is " +
            "like-for-like, but the combined figure pools them."
        if (sa.regions.isNotEmpty() && sb.regions.isNotEmpty() && sa.regions != sb.regions) lim += "Different regions (${sa.regions} vs ${sb.regions})."
        if (sa.firmware.isNotEmpty() && sb.firmware.isNotEmpty() && sa.firmware != sb.firmware) lim += "Different firmware (${sa.firmware.joinToString()} vs ${sb.firmware.joinToString()})."
        if (sa.hwModels.isNotEmpty() && sb.hwModels.isNotEmpty() && sa.hwModels != sb.hwModels) lim += "Different radio models were used; that may be the point of the comparison, but chipset and front-end differences then mix with antenna differences."
        val gapDays = if (sa.lastMs != null && sb.firstMs != null && sb.lastMs != null && sa.firstMs != null)
            minOf(abs(sa.firstMs - sb.lastMs), abs(sb.firstMs - sa.lastMs)) / 86_400_000 else null
        if (gapDays != null && gapDays > 30) lim += "Measurements are $gapDays days apart: foliage, weather and the senders' own setups may have changed."
        if (a.profiles.size > 1 || b.profiles.size > 1) lim += "A group mixes several equipment profiles."
        if (sa.usable < 30 || sb.usable < 30) lim += "Small samples (${sa.usable} and ${sb.usable} usable receptions)."
        if (sa.excludedLowConfidence > sa.total / 3 || sb.excludedLowConfidence > sb.total / 3)
            lim += "Many receptions were excluded as low-confidence (${sa.excludedLowConfidence} and ${sb.excludedLowConfidence})."
        lim += "RSSI/SNR show what reached the receiver; they cannot by themselves prove a defective antenna, impedance mismatch or high SWR."

        return EquipmentComparison(sa, sb, st,
            Stats.median(snrD), Stats.medianCi95(snrD), Stats.median(rssiD), Stats.medianCi95(rssiD),
            sa.snr?.median?.let { x -> sb.snr?.median?.let { y -> x - y } }, lim, unknownA, unknownB, otherA, otherB)
    }

    /** The radio settings a reception was made on; values the reception lacks come from its own session. */
    internal data class SettingsKey(val preset: String, val region: String?, val khz10: Long) {
        val text get() = "$preset/${region ?: "region ?"}/${khz10 / 100.0} MHz"
    }

    /**
     * Preset, region and frequency of one reception, taking values it did not record from its own session. Null when the
     * preset or the frequency is still not known: such a reception cannot be shown to match the other group's settings.
     * Frequencies are compared to 10 kHz ([PairCompare.FREQ_TOLERANCE_MHZ]); a known region must match, an unknown one only
     * matches another unknown one.
     */
    internal fun settingsOf(o: Observation, sessions: List<SurveySession>): SettingsKey? {
        val s = o.sessionId?.let { id -> sessions.firstOrNull { it.id == id } }
        val preset = o.preset ?: s?.preset ?: return null
        val mhz = o.frequencyMhz ?: s?.frequencyMhz ?: return null
        return SettingsKey(preset, o.region ?: s?.region, (mhz / PairCompare.FREQ_TOLERANCE_MHZ).roundToLong())
    }

    /** Plain-language difference, always in dB. */
    fun describe(diffDb: Double?, a: String, b: String): String = when {
        diffDb == null -> "no comparable values"
        abs(diffDb) < 0.5 -> "$a and $b within 0.5 dB of each other"
        diffDb > 0 -> "$a ${fmt1(diffDb)} dB stronger than $b"
        else -> "$a ${fmt1(-diffDb)} dB weaker than $b"
    }

    internal fun fmt1(d: Double) = ((d * 10).toLong() / 10.0).toString()
}
