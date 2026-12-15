package meshsurvey.core

import meshsurvey.core.analysis.DualLeader
import meshsurvey.core.analysis.DualScoring
import meshsurvey.core.analysis.EquipmentCompare
import meshsurvey.core.analysis.LiveCompare
import meshsurvey.core.analysis.MeasurementGroup
import meshsurvey.core.analysis.PairClass
import meshsurvey.core.analysis.PairCompare
import meshsurvey.core.analysis.ReceiverData
import meshsurvey.core.analysis.Results
import meshsurvey.core.analysis.Verdict
import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.Observation
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regressions for MET-02 (radios on different or unknown frequencies scored as comparable), MET-04 (relayed receptions in
 * equipment signal comparisons) and MET-09 (an equipment winner declared without knowing the radios were together).
 */
class ComparisonFairnessTest {
    private val t0 = 1_764_000_000_000L
    private val F = 906.875

    private fun o(node: Long, id: Long, i: Int, snr: Double = 2.0, freq: Double? = F, from: Long = 0x1000L + i % 5,
                  lat: Double? = 45.0, origin: String? = null, hopLimit: Int? = 3, hopStart: Int? = 3): Observation =
        PredictionTest.obs(45.0, -75.0, -100, snr).copy(receiverNode = node, fromNode = from, packetId = id, rxMs = t0 + i * 10_000L,
            sessionId = "s$node", frequencyMhz = freq, lat = lat, lon = lat?.let { -75.0 }, originDevice = origin, hopLimit = hopLimit, hopStart = hopStart)

    private fun data(node: Long, obs: List<Observation>, freq: Double? = F, preset: String? = "LONG_FAST") = ReceiverData(
        if (node == 1L) "A" else "B", node,
        listOf(SurveySession("s$node", t0, t0 + 3_600_000, SessionStatus.ENDED, node, "SERIAL", "2.7", preset, "US", Source.LOCAL_RF, frequencyMhz = freq)),
        obs, emptyList(), listOf(LoggingWindow(t0, t0 + 3_600_000, null, node)))

    // ---------------- MET-02 ----------------

    @Test fun radiosOnDifferentFrequenciesAreNotScoredAgainstEachOther() {
        val r = PairCompare.compare(data(1, (0 until 40).map { o(1, it.toLong(), it) }), data(2, emptyList(), freq = 915.0))
        assertEquals(0, r.stats.comparable)
        assertEquals(40, r.stats.excludedIncompatible)
        assertEquals(0, r.stats.excludedUnknownConfig)
        val s = DualScoring.score(r, confirmedTogether = true)
        assertEquals(DualLeader.NONE, s.leader); assertEquals(0, s.aOnly)
    }

    @Test fun unknownSettingsAreLeftOutAndKeptApartFromAKnownMismatch() {
        val r = PairCompare.compare(data(1, (0 until 40).map { o(1, it.toLong(), it) }), data(2, emptyList(), freq = null))
        assertEquals(0, r.stats.comparable)
        assertEquals(0, r.stats.excludedIncompatible)
        assertEquals(40, r.stats.excludedUnknownConfig)
        assertTrue(r.packets.all { it.cls == PairClass.UNKNOWN_CONFIG })
        val s = DualScoring.score(r, confirmedTogether = true)
        assertEquals(40, s.excludedUnknownSettings)
        assertTrue(s.verdict.contains("settings"), s.verdict)
    }

    @Test fun matchedPacketsNeedVerifiedSettingsToo() {
        val a = listOf(o(1, 1, 1), o(1, 2, 2), o(1, 3, 3), o(1, 4, 4).copy(preset = null))
        val b = listOf(o(2, 1, 1, freq = 915.0), o(2, 2, 2, freq = null), o(2, 3, 3, freq = F + 0.004), o(2, 4, 4))
        val r = PairCompare.compare(data(1, a), data(2, b))
        fun cls(id: Long) = r.packets.first { it.packetId == id }.cls
        assertEquals(PairClass.INCOMPATIBLE_CONFIG, cls(1))
        assertEquals(PairClass.UNKNOWN_CONFIG, cls(2))
        assertEquals(PairClass.BOTH, cls(3))                      // within tolerance
        assertEquals(PairClass.UNKNOWN_CONFIG, cls(4))             // preset unknown
    }

    @Test fun aOneSidedPacketUsesTheOtherRadiosNearbyReceptionsWhenItsSessionHasNoFrequency() {
        val a = (0 until 10).map { o(1, it.toLong(), it) }
        val b = listOf(o(2, 100, 5))                               // B logged on the same frequency around that time
        val r = PairCompare.compare(data(1, a), data(2, b, freq = null))
        assertEquals(10, r.stats.mobileOnly)
    }

    // ---------------- MET-04 ----------------

    @Test fun equipmentSignalComparisonUsesOnlyKnownDirectReceptions() {
        fun group(label: String, rssi: Int, hopLimit: Int?, hopStart: Int?) = MeasurementGroup(label, (0 until 6).flatMap { s ->
            (0 until 6).map { i -> o(1, s * 100L + i, s * 10 + i, from = 0x100L + s, hopLimit = hopLimit, hopStart = hopStart)
                // hops_away follows from hop_start as the logger derives it (null when hop_start is unknown)
                .copy(rssi = rssi, fixSource = "GPS", hopsAway = hopStart?.let { hs -> hs - (hopLimit ?: 0) }) } }, emptyList())
        val direct = group("A", -100, 3, 3)
        val relayed = EquipmentCompare.compare(direct, group("B", -80, 1, 3))
        assertTrue(relayed.strata.isEmpty()); assertFalse(relayed.sufficient)
        assertNull(relayed.matchedRssiDiffDb)
        assertEquals(36, relayed.b.notDirect)
        assertTrue(relayed.limitations.any { it.contains("relay") }, relayed.limitations.toString())
        val unknown = EquipmentCompare.compare(direct, group("B", -80, null, null))
        assertTrue(unknown.strata.isEmpty())
        val ok = EquipmentCompare.compare(direct, group("B", -103, 3, 3))
        assertEquals(6, ok.strata.size); assertEquals(3.0, ok.matchedRssiDiffDb)
    }

    @Test fun sideBySideSignalDifferenceNeedsBothCopiesDirect() {
        val a = (0 until 30).map { o(1, it.toLong(), it, snr = 0.0) }
        // B's copies carry no hop information: they stay counted, but their signal is not compared
        val b = (0 until 30).map { o(2, it.toLong(), it, snr = -4.0, hopLimit = null, hopStart = null).copy(hopsAway = null) }
        val r = PairCompare.compare(data(1, a), data(2, b))
        assertEquals(30, r.stats.both)                                                     // counts stay
        assertEquals(30, r.stats.pathUnknown)
        assertNull(r.stats.snrDiff)
        assertEquals(30, r.stats.signalExcludedNotDirect)
        assertTrue(LiveCompare.deltaSeries(r).isEmpty())
        val card = Results.pair(r, confirmedTogether = true)
        assertEquals(Verdict.INCONCLUSIVE, card.verdict)
        assertTrue(card.text().contains("hop information"), card.text())
        assertTrue(card.facts.contains("Heard by both" to "30"))
    }

    @Test fun sideBySideRelayedCopyIsNotAHit() {
        val a = (0 until 30).map { o(1, it.toLong(), it, snr = 0.0) }
        val b = (0 until 30).map { o(2, it.toLong(), it, snr = -4.0, hopLimit = 2) }       // B heard only a repeater's copy
        val r = PairCompare.compare(data(1, a), data(2, b))
        assertEquals(0, r.stats.both); assertEquals(30, r.stats.mobileOnly)
        assertEquals(30, r.stats.otherHeardRelayed)
        assertNull(r.stats.snrDiff)
        assertTrue(Results.pair(r, confirmedTogether = true).facts.contains("Heard by both" to "0"))
    }

    // ---------------- MET-09 ----------------

    private fun fourDbBetter(latA: Double?, latB: Double?, originB: String? = null): meshsurvey.core.analysis.PairResult {
        val a = (0 until 30).map { o(1, it.toLong(), it, snr = 0.0, lat = latA) }
        val b = (0 until 30).map { o(2, it.toLong(), it, snr = -4.0, lat = latB, origin = originB) }
        return PairCompare.compare(data(1, a), data(2, b))
    }

    @Test fun noWinnerWhenSeparationIsUnknown() {
        val card = Results.pair(fourDbBetter(null, null))
        assertEquals(Verdict.INCONCLUSIVE, card.verdict, card.text())
        assertTrue(card.headline.contains("side by side"), card.headline)
        assertTrue(card.facts.any { it.first.startsWith("SNR") && it.second.contains("+4.0") }, card.text())   // readings stay
    }

    @Test fun aSharedStationPositionIsNotCoLocationEvidence() {
        val r = fourDbBetter(45.0, 45.0)                           // both radios logged with this device's one position
        assertNull(r.stats.coLocated)
        assertEquals(30, r.stats.sharedPositionSamples)
        assertEquals(Verdict.INCONCLUSIVE, Results.pair(r).verdict)
        val confirmed = Results.pair(r, confirmedTogether = true)
        assertEquals(Verdict.GOOD, confirmed.verdict, confirmed.text())
        assertTrue(confirmed.caveats.any { it.contains("confirmed") }, confirmed.text())
    }

    @Test fun independentPositionsDecideAndOverrideAConfirmation() {
        val near = fourDbBetter(45.0, 45.0002, originB = "deviceB")
        assertEquals(true, near.stats.coLocated)
        assertEquals(Verdict.GOOD, Results.pair(near).verdict)
        val far = fourDbBetter(45.0, 45.2, originB = "deviceB")
        assertEquals(false, far.stats.coLocated)
        assertEquals(Verdict.INCONCLUSIVE, Results.pair(far, confirmedTogether = true).verdict)
    }

    @Test fun dualLeaderNeedsCoLocationButKeepsItsCounts() {
        val a = (0 until 70).map { o(1, it.toLong(), it) }
        val b = (0 until 40).map { o(2, it.toLong(), it) } + (70 until 72).map { o(2, it.toLong(), it) }
        val r = PairCompare.compare(data(1, a), data(2, b))
        val open = DualScoring.score(r, "A", "B")
        assertEquals(DualLeader.NONE, open.leader)
        assertEquals(30, open.aOnly); assertEquals(2, open.bOnly)
        assertTrue(open.needsCoLocation)
        assertTrue(open.verdict.contains("side by side"), open.verdict)
        val confirmed = DualScoring.score(r, "A", "B", confirmedTogether = true)
        assertEquals(DualLeader.A, confirmed.leader)
        assertFalse(confirmed.needsCoLocation)
    }

    // ---------------- Opus review of 69f7ee8 ----------------

    /** MeshCore receptions carry no hop_start; a flood packet with no repeaters in its path came straight from the sender. */
    @Test fun meshCoreDirectFloodPacketsCountAsDirect() {
        val mc = o(1, 1, 1, hopStart = null, hopLimit = null)
        assertTrue(PairCompare.knownDirect(mc.copy(hopsAway = 0)))
        assertFalse(PairCompare.knownDirect(mc.copy(hopsAway = 2)))
        assertFalse(PairCompare.knownDirect(mc.copy(hopsAway = null)))        // routed (not flood): path not known here
        // Meshtastic is unchanged: hop_start decides, hops_away alone is not enough
        assertFalse(PairCompare.knownDirect(o(1, 1, 1, hopStart = 3, hopLimit = 1).copy(hopsAway = 0)))
        assertTrue(PairCompare.knownDirect(o(1, 1, 1, hopStart = 0, hopLimit = 0)))   // direct-only test packets: hop_limit 0
    }

    // ---------------- remediation item 3: clock offset between receivers ----------------

    /** Mobile clock 60 s ahead of the reference. Mobile logged (its clock) from t0+60 s to t0+360 s, i.e. reference t0 to t0+300 s. */
    private val skewMs = 60_000L
    private fun skewed(): Pair<ReceiverData, ReceiverData> {
        val shared = (0 until 25).map { o(2, it.toLong(), it) }                        // reference clock: t0 .. t0+240 s
        val mob = shared.map { it.copy(receiverNode = 1, sessionId = "s1", rxMs = it.rxMs + skewMs, lat = null, lon = null) }
        val refOnly = listOf(o(2, 900, 26), o(2, 901, 35))                             // reference t0+260 s and t0+350 s
        // the mobile moved 0.01° north every 10 s of its own clock
        val track = (0..40).map { i -> meshsurvey.core.model.TrackPoint(sessionId = "s1", ms = t0 + i * 10_000L, lat = 45.0 + i * 0.01,
            lon = -75.0, accuracyM = 5.0, radioReady = true, source = meshsurvey.core.model.Source.LOCAL_RF) }
        val mobile = data(1, mob).copy(track = track, windows = listOf(LoggingWindow(t0 + skewMs, t0 + 300_000 + skewMs, null, 1)))
        return mobile to data(2, shared + refOnly)
    }

    @Test fun referenceOnlyPacketsArePlacedOnTheMobileTrackInTheMobilesOwnClock() {
        val (mobile, ref) = skewed()
        val r = PairCompare.compare(mobile, ref)
        assertEquals(skewMs, r.stats.clockSkewMs)
        val p = r.packets.first { it.packetId == 900L }
        assertEquals(PairClass.REFERENCE_ONLY, p.cls)
        // reference t0+260 s is mobile t0+320 s: track point 32, not point 26 (about 6 km further south at 0.01°/point)
        assertEquals(45.0 + 32 * 0.01, p.mobilePosition!!.lat, 1e-9)
    }

    @Test fun aPacketAfterTheMobileStoppedLoggingIsNotCountedAsMissed() {
        val (mobile, ref) = skewed()
        val r = PairCompare.compare(mobile, ref)
        // reference t0+350 s is mobile t0+410 s, after its window closed at t0+360 s
        assertEquals(PairClass.OTHER_UNAVAILABLE, r.packets.first { it.packetId == 901L }.cls)
        assertEquals(1, r.stats.referenceOnly)
    }
}
