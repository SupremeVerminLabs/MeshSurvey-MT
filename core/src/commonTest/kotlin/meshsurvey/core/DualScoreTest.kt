package meshsurvey.core

import meshsurvey.core.analysis.CheckState
import meshsurvey.core.analysis.DualLeader
import meshsurvey.core.analysis.DualQuality
import meshsurvey.core.analysis.DualScoring
import meshsurvey.core.analysis.DualSetup
import meshsurvey.core.analysis.LinkQuality
import meshsurvey.core.analysis.PairCompare
import meshsurvey.core.analysis.ReceiverData
import meshsurvey.core.engine.LinkHealth
import meshsurvey.core.engine.Station
import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.Observation
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import meshsurvey.core.proto.BROADCAST
import meshsurvey.core.proto.Port
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.f
import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.RadioInfo
import meshsurvey.core.sim.FromRadioEncoder
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import meshsurvey.core.util.ManualClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DualScoreTest {
    private val t0 = 1_764_000_000_000L
    private fun session(node: Long) = SurveySession("s$node", t0, t0 + 3_600_000, SessionStatus.ENDED, node, "SERIAL", "2.7", "LONG_FAST", "US", Source.LOCAL_RF, frequencyMhz = 906.875)
    private fun o(node: Long, from: Long, id: Long, i: Int, rssi: Int = -100): Observation =
        PredictionTest.obs(45.0, -75.0, rssi, 2.0).copy(receiverNode = node, fromNode = from, packetId = id, rxMs = t0 + i * 10_000L, sessionId = "s$node", frequencyMhz = 906.875)
    private fun data(node: Long, obs: List<Observation>, windows: List<LoggingWindow> = listOf(LoggingWindow(t0, t0 + 3_600_000, null, node))) =
        ReceiverData(if (node == 1L) "A" else "B", node, listOf(session(node)), obs, emptyList(), windows)

    /** [both] packets both heard, then [aOnly] only A heard, then [bOnly] only B heard; senders cycle through [senders]. */
    private fun run(both: Int, aOnly: Int, bOnly: Int, senders: Int = 5, bWindows: List<LoggingWindow>? = null): meshsurvey.core.analysis.DualScore {
        val a = ArrayList<Observation>(); val b = ArrayList<Observation>()
        var i = 0
        fun from(k: Int) = 0x1000L + (k % senders)
        repeat(both) { a += o(1, from(i), i.toLong(), i); b += o(2, from(i), i.toLong(), i); i++ }
        repeat(aOnly) { a += o(1, from(i), i.toLong(), i); i++ }
        repeat(bOnly) { b += o(2, from(i), i.toLong(), i); i++ }
        val r = PairCompare.compare(data(1, a), if (bWindows == null) data(2, b) else data(2, b, bWindows))
        return DualScoring.score(r, confirmedTogether = true)     // side by side confirmed for the run; ComparisonFairnessTest covers "not confirmed"
    }

    @Test fun scoreIsZeroSumAndCountsOnlyOneSidedPackets() {
        val s = run(both = 40, aOnly = 7, bOnly = 2)
        assertEquals(7, s.aOnly); assertEquals(2, s.bOnly); assertEquals(40, s.both)
        assertEquals(5, s.scoreA); assertEquals(-5, s.scoreB)
        assertEquals(5, s.points.last().scoreA)                       // running score ends at the total
        assertEquals(49, s.points.size)
    }

    @Test fun noLeaderBeforeEnoughPacketsOrWhenSplitCouldBeChance() {
        val early = run(both = 10, aOnly = 8, bOnly = 0)
        assertEquals(DualLeader.NONE, early.leader); assertTrue(early.verdict.startsWith("Too early"))
        val close = run(both = 60, aOnly = 9, bOnly = 6)
        assertEquals(DualLeader.NONE, close.leader); assertTrue(close.verdict.contains("could be chance"))
        assertNull(close.dependsOnOneSender)                             // a weak lead is chance, not blamed on one sender
        val clear = run(both = 60, aOnly = 25, bOnly = 3)
        assertEquals(DualLeader.A, clear.leader)
        assertTrue(clear.pValue!! < 0.001)
    }

    @Test fun leadFromASingleSenderIsNotCalled() {
        // all A-only packets come from one sender (senders = 1 makes every packet the same sender, so use a custom set)
        val a = ArrayList<Observation>(); val b = ArrayList<Observation>()
        var i = 0
        repeat(60) { a += o(1, 0x2000L + it % 6, i.toLong(), i); b += o(2, 0x2000L + it % 6, i.toLong(), i); i++ }
        repeat(20) { a += o(1, 0x9999L, i.toLong(), i); i++ }          // one chatty node only A hears
        repeat(2) { b += o(2, 0x2001L, i.toLong(), i); i++ }
        val s = DualScoring.score(PairCompare.compare(data(1, a), data(2, b)), confirmedTogether = true)
        assertEquals(DualLeader.NONE, s.leader)
        assertEquals(0x9999L, s.dependsOnOneSender)
    }

    @Test fun packetsDuringTheOtherRadiosLinkGapAreExcludedNotScored() {
        // B stopped logging after packet 50 (link down / silent); A's later packets must not count against B
        val gap = listOf(LoggingWindow(t0, t0 + 49 * 10_000L + 1_000, null, 2L))
        val s = run(both = 50, aOnly = 20, bOnly = 0, bWindows = gap)
        assertEquals(0, s.aOnly)
        assertEquals(20, s.excludedLinkGaps)
        assertEquals(0, s.scoreA)
    }

    @Test fun signTestMatchesKnownValues() {
        assertEquals(1.0, DualScoring.signTest(5, 10), 1e-9)
        assertEquals(0.021484375, DualScoring.signTest(1, 10), 1e-9)       // 2 * (1 + 10) / 1024
        assertTrue(DualScoring.signTest(400, 1000) < 1e-9)                 // large n stays finite
    }

    @Test fun qualityBadgeNeverClaimsMoreThanItCanSee() {
        val s = run(both = 40, aOnly = 3, bOnly = 3)
        assertEquals(LinkQuality.CLEAN, DualQuality.of(s, LinkHealth(), LinkHealth(), 600_000))
        assertEquals(LinkQuality.GAPS, DualQuality.of(s, LinkHealth(drops = 1), LinkHealth(), 600_000))
        assertEquals(LinkQuality.UNRELIABLE, DualQuality.of(s, LinkHealth(stalls = 1, stalledMs = 120_000), LinkHealth(), 600_000))
        assertEquals("No link gaps detected", LinkQuality.CLEAN.label)
    }

    @Test fun setupChecksFlagMismatchesAndBluetooth() {
        val a = RadioInfo(preset = "LONG_FAST", region = "US", channelNum = 20, txPowerDbm = 30, firmware = "2.7.1", linkKind = LinkKind.BLE)
        val c = DualSetup.checks(a, a.copy(preset = "MEDIUM_FAST", linkKind = LinkKind.BLE), androidPhone = true)
        assertEquals(CheckState.WARN, c.first { it.title == "Same preset" }.state)
        assertEquals(CheckState.OK, c.first { it.title == "Same region" }.state)
        assertEquals(CheckState.WARN, c.first { it.title == "Both radios on Bluetooth" }.state)
        assertTrue(c.any { it.title == "Phone battery setting" })
        val wired = DualSetup.checks(a.copy(linkKind = LinkKind.SERIAL), a.copy(linkKind = LinkKind.SERIAL, firmware = null), androidPhone = false)
        assertEquals(CheckState.OK, wired.first { it.title == "Wired or network links" }.state)
        assertEquals(CheckState.ASK, wired.first { it.title == "Same firmware" }.state)
    }

    @Test fun csvHasOneRowPerScoredPacket() {
        val s = run(both = 3, aOnly = 1, bOnly = 1)
        val lines = DualScoring.csv(s, t0, "T-Beam, Supreme", "Heltec V3").trim().lines()
        assertEquals(6, lines.size)
        assertTrue(lines[0].contains("rssi_A_T-Beam_Supreme"))
        assertFalse(lines[0].contains("\""))
    }

    // ---------------- link watch on real engines ----------------

    private fun ready(link: Harness.TestLink, node: Long) {
        val nonce = Wire.parse(link.sent.first()).f(3)!!.u32
        link.l!!.onFromRadio(FromRadioEncoder.myInfo(node))
        link.l!!.onFromRadio(FromRadioEncoder.loraConfig(0, 1, 20, 3, true))
        link.l!!.onFromRadio(FromRadioEncoder.configComplete(nonce))
    }

    @Test fun silentLinkEndsLoggingWindowAndReopensWhenFramesReturn() {
        val clock = ManualClock()
        val st = Station(SqlStore(testDriver()), clock)
        val a = st.primary; val b = st.addReceiver()
        val la = Harness.TestLink(); val lb = Harness.TestLink()
        a.connect(la); b.connect(lb); ready(la, 0x111); ready(lb, 0x222)
        val sentBefore = la.sent.size
        // A keeps receiving; B's link goes silent (no frames) while staying "ready"
        for (s in 1..60) {
            clock.advance(1_000); st.tick()
            if (s % 5 == 0) la.l!!.onFromRadio(FromRadioEncoder.packet(7, BROADCAST, s.toLong(), Port.TELEMETRY, byteArrayOf(), snr = 3f, rssi = -100, rxTime = clock.wallMs() / 1000))
        }
        assertTrue(la.sent.size > sentBefore, "watched radios are polled over the local link")
        assertTrue(b.linkHealth.value.stalledNow); assertEquals(1, b.linkHealth.value.stalls)
        assertFalse(a.linkHealth.value.stalledNow)
        assertNull(b.openWindow(clock.wallMs()))
        val bw = st.store.windows(null).filter { it.receiverNode == 0x222L }
        assertTrue(bw.maxOf { it.endMs } <= clock.wallMs() - 45_000, "B's window ends at its last frame, not now")
        // a frame arrives again: the stall ends and a new window opens
        lb.l!!.onFromRadio(FromRadioEncoder.packet(8, BROADCAST, 99, Port.TELEMETRY, byteArrayOf(), snr = 3f, rssi = -90, rxTime = clock.wallMs() / 1000))
        clock.advance(1_000); st.tick()
        assertFalse(b.linkHealth.value.stalledNow)
        assertNotNull(b.openWindow(clock.wallMs()))
        assertTrue(b.linkHealth.value.stalledMs >= 45_000)
    }

    @Test fun aSingleRadioIsWatchedToo() {
        // one radio whose link goes silent: the silent stretch must not be logged as "heard nothing here"
        val clock = ManualClock()
        val st = Station(SqlStore(testDriver()), clock)
        val la = Harness.TestLink(); st.primary.connect(la); ready(la, 0x111)
        val sentBefore = la.sent.size
        for (s in 1..120) { clock.advance(1_000); st.tick() }
        assertTrue(la.sent.size > sentBefore, "a single radio is polled over the local link")
        assertEquals(1, st.primary.linkHealth.value.stalls)
        assertNull(st.primary.openWindow(clock.wallMs()))
        la.l!!.onFromRadio(FromRadioEncoder.packet(8, BROADCAST, 99, Port.TELEMETRY, byteArrayOf(), snr = 3f, rssi = -90, rxTime = clock.wallMs() / 1000))
        clock.advance(1_000); st.tick()
        assertNotNull(st.primary.openWindow(clock.wallMs()))
    }

    @Test fun aSingleRadioThatKeepsTalkingIsNeverMarkedSilent() {
        val clock = ManualClock()
        val st = Station(SqlStore(testDriver()), clock)
        val la = Harness.TestLink(); st.primary.connect(la); ready(la, 0x111)
        for (s in 1..300) {
            clock.advance(1_000); st.tick()
            if (s % 10 == 0) la.l!!.onFromRadio(FromRadioEncoder.packet(7, BROADCAST, s.toLong(), Port.TELEMETRY, byteArrayOf(), snr = 3f, rssi = -100, rxTime = clock.wallMs() / 1000))
        }
        assertEquals(0, st.primary.linkHealth.value.stalls)
        assertNotNull(st.primary.openWindow(clock.wallMs()))
    }
}
