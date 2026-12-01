package meshsurvey.core

import meshsurvey.core.analysis.LiveCompare
import meshsurvey.core.analysis.PairCompare
import meshsurvey.core.analysis.ReceiverData
import meshsurvey.core.analysis.Results
import meshsurvey.core.analysis.Verdict
import meshsurvey.core.model.DeliveryMode
import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import meshsurvey.core.model.TestMode
import meshsurvey.core.model.TestRole
import meshsurvey.core.model.TestSession
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TxStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ResultsTest {
    private val t0 = 1_764_000_000_000L
    private fun session(node: Long) = SurveySession("s$node", t0, t0 + 3_600_000, SessionStatus.ENDED, node, "SERIAL", "2.7", "LONG_FAST", "US", Source.LOCAL_RF, frequencyMhz = 906.875)
    private fun o(node: Long, from: Long, id: Long, snr: Double, i: Int) =
        PredictionTest.obs(45.0 + i * 0.0005, -75.0, -100, snr).copy(receiverNode = node, fromNode = from, packetId = id, rxMs = t0 + i * 30_000L, sessionId = "s$node", frequencyMhz = 906.875)

    @Test fun surveyNeedsEnoughDataAndCountsSquares() {
        val few = Results.survey(session(1), (0 until 5).map { o(1, 0xabc, it.toLong(), 2.0, it) }, emptyList())
        assertEquals(Verdict.INCONCLUSIVE, few.verdict)
        val many = Results.survey(session(1), (0 until 40).map { o(1, 0xabcL + it % 3, it.toLong(), -12.0, it) }, emptyList())
        assertEquals(Verdict.POOR, many.verdict)
        assertTrue(many.headline.startsWith("Heard 3 nodes in"), many.headline)
    }

    // MET-07: judge SNR by the number of SNR samples, not by the number of receptions that happen to carry any signal field.
    private fun rssiOnly(i: Int, from: Long = 0xabc) = o(1, from, i.toLong(), 0.0, i).copy(snr = null, rssi = -105)

    @Test fun surveyWithOnlyRssiIsNotReportedAsNothingHeard() {
        val c = Results.survey(session(1), (0 until 30).map { rssiOnly(it, 0xabcL + it % 2) }, emptyList())
        assertTrue(c.headline.startsWith("Heard 2 nodes"), c.headline)
        assertTrue("no SNR" in c.headline, c.headline)
        assertEquals(Verdict.INCONCLUSIVE, c.verdict)
        assertTrue(c.caveats.any { "SNR" in it }, c.caveats.toString())
    }

    @Test fun oneSnrSampleAmongManyReceptionsGivesNoVerdict() {
        val obs = (0 until 30).map { rssiOnly(it) } + o(1, 0xabc, 99, 8.0, 31)
        val c = Results.survey(session(1), obs, emptyList())
        assertEquals(Verdict.INCONCLUSIVE, c.verdict)
        assertTrue(c.caveats.any { "1 of 31" in it }, c.caveats.toString())
    }

    @Test fun nothingHeardOnlyWhenNothingWasReceived() =
        assertEquals("Nothing heard yet", Results.survey(session(1), emptyList(), emptyList()).headline)

    @Test fun loggedReceptionsWithoutSignalMetricsStillCountAsHeard() {
        val obs = (0 until 20).map { rssiOnly(it).copy(rssi = null) }
        val card = Results.survey(session(1), obs, emptyList())
        assertTrue(card.headline.startsWith("Heard 1 node"), card.headline)
        assertTrue(card.facts.contains("Receptions" to "20 from 1 nodes"))
        assertTrue(card.caveats.any { "0 of 20" in it })
        assertEquals(Verdict.INCONCLUSIVE, card.verdict)
    }

    @Test fun linkTestNeverCountsUnknownAsLost() {
        val s = TestSession("t", TestRole.A_SURVEY, TestMode.AUTO, 0xB, 0xA, t0, null, 60, 600, null, Source.LOCAL_RF, deliveryMode = DeliveryMode.ACKED)
        fun tx(i: Int, st: TxStatus) = TestTx(testSessionId = "t", seq = i, sentMs = t0 + i, packetId = i.toLong(), toNode = 0xB, fromNode = 0xA,
            lat = null, lon = null, accuracyM = null, fixAgeMs = null, wantAck = true, status = st, statusMs = t0, routingError = null, source = Source.LOCAL_RF)
        val good = Results.test(s, (0 until 10).map { tx(it, TxStatus.DELIVERED) }, emptyList())
        assertEquals(Verdict.GOOD, good.verdict); assertTrue(good.headline.startsWith("At least 100 %"))
        val unknown = Results.test(s, (0 until 10).map { tx(it, if (it < 2) TxStatus.DELIVERED else TxStatus.NO_ACK) }, emptyList())
        assertEquals(Verdict.INCONCLUSIVE, unknown.verdict)
        val direct = Results.test(s.copy(deliveryMode = DeliveryMode.DIRECT_ONLY), (0 until 10).map { tx(it, TxStatus.UNKNOWN) }, emptyList())
        assertEquals(Verdict.INCONCLUSIVE, direct.verdict); assertTrue(direct.caveats.any { it.contains("Device B's log") })
    }

    @Test fun sideBySideSaysWhichRadioHearsBetter() {
        // 30 packets heard by both: A 4 dB better; 5 only by A
        val a = (0 until 35).map { o(0xA, 0x77, it.toLong(), if (it < 30) 0.0 else -15.0, it) }
        val b = (0 until 30).map { o(0xB, 0x77, it.toLong(), -4.0, it) }
        fun rd(label: String, node: Long, obs: List<meshsurvey.core.model.Observation>) =
            ReceiverData(label, node, listOf(session(node)), obs, emptyList(), listOf(LoggingWindow(t0, t0 + 3_600_000, null, node)))
        val r = PairCompare.compare(rd("Car", 0xA, a), rd("Home", 0xB, b))
        val card = Results.pair(r, confirmedTogether = true)     // both radios on this device: co-location is the user's word (MET-09)
        assertEquals(Verdict.GOOD, card.verdict)
        assertTrue(card.headline.startsWith("Car hears +4.0 dB better than Home"), card.headline)
        assertTrue(card.facts.contains("Only Car" to "5"))
        assertTrue(LiveCompare.deltaSeries(r).all { it.second == 4.0 })
        val same = Results.pair(PairCompare.compare(rd("Car", 0xA, b.map { it.copy(receiverNode = 0xA, sessionId = "s10") }), rd("Home", 0xB, b)), confirmedTogether = true)
        assertEquals(Verdict.SAME, same.verdict)
    }
}

/** Review MI-02 / MI-05 / MI-06 regression tests. */
class ResultsReviewTest {
    private val t0 = 1_764_000_000_000L
    private fun session(node: Long) = SurveySession("s$node", t0, t0 + 3_600_000, SessionStatus.ENDED, node, "SERIAL", "2.7", "LONG_FAST", "US", Source.LOCAL_RF, frequencyMhz = 906.875)
    private fun o(node: Long, id: Long, snr: Double, i: Int) =
        PredictionTest.obs(45.0, -75.0, -100, snr).copy(receiverNode = node, fromNode = 0x77, packetId = id, rxMs = t0 + i * 30_000L, sessionId = "s$node", frequencyMhz = 906.875)
    private fun rd(label: String, node: Long, obs: List<meshsurvey.core.model.Observation>) =
        ReceiverData(label, node, listOf(session(node)), obs, emptyList(), listOf(LoggingWindow(t0, t0 + 3_600_000, null, node)))

    @Test fun noVerdictWhenTheDifferenceDoesNotHoldForMostPackets() {
        // median +2 dB, but half the packets favour B: within the spread
        val a = (0 until 40).map { o(0xA, it.toLong(), if (it % 2 == 0) 6.0 else -3.0, it) }
        val b = (0 until 40).map { o(0xB, it.toLong(), 0.0, it) }
        val card = Results.pair(PairCompare.compare(rd("Car", 0xA, a), rd("Home", 0xB, b)), confirmedTogether = true)
        assertEquals(Verdict.INCONCLUSIVE, card.verdict, card.headline)
    }

    @Test fun ackedButNotLoggedCountsAsDelivered() {
        val rows = listOf(meshsurvey.core.abtest.Outcome.RECEIVED_AT_B, meshsurvey.core.abtest.Outcome.ACK_BUT_NOT_LOGGED,
            meshsurvey.core.abtest.Outcome.NOT_RECEIVED, meshsurvey.core.abtest.Outcome.NOT_RECEIVED).map { oc ->
            meshsurvey.core.abtest.CompareRow(TestTx(testSessionId = "t", seq = 0, sentMs = t0, packetId = 1, toNode = 2, fromNode = 1, lat = null, lon = null,
                accuracyM = null, fixAgeMs = null, wantAck = true, status = TxStatus.DELIVERED, statusMs = t0, routingError = null, source = Source.LOCAL_RF), null, oc) }
        assertEquals(0.5, meshsurvey.core.abtest.CompareResult(rows).measuredDeliveryRatio)
    }

    @Test fun directOnlyRateLeavesOutTestsSentWhileBWasNotLogging() {
        val s = TestSession("t", TestRole.A_SURVEY, TestMode.AUTO, 0xB, 0xA, t0, null, 60, 600, null, Source.LOCAL_RF, deliveryMode = DeliveryMode.DIRECT_ONLY)
        val tx = (0 until 10).map { i -> TestTx(testSessionId = "t", seq = i, sentMs = t0 + i * 60_000L, packetId = i.toLong(), toNode = 0xB, fromNode = 0xA,
            lat = null, lon = null, accuracyM = null, fixAgeMs = null, wantAck = false, status = TxStatus.UNKNOWN, statusMs = t0, routingError = null, source = Source.LOCAL_RF) }
        // B logged only the first 5 minutes and received all 5 tests sent then
        val rx = (0 until 5).map { i -> meshsurvey.core.model.TestRx(testSessionId = "t", seq = i, fromNode = 0xA, toNode = 0xB, packetId = i.toLong(),
            rxMs = t0 + i * 60_000L + 500, senderTimeS = (t0 + i * 60_000L) / 1000, rssi = -100, snr = 2.0, hopStart = 0, hopLimit = 0, relayByte = null,
            lat = null, lon = null, accuracyM = null, source = Source.LOCAL_RF, preset = "LONG_FAST", frequencyMhz = null, frequencySource = null) }
        val cmp = meshsurvey.core.abtest.SessionCompare.compare(tx, rx, listOf(LoggingWindow(t0 - 1000, t0 + 290_000, null, 0xB)))
        val card = Results.test(s, tx, rx, "B", cmp)
        assertEquals(Verdict.GOOD, card.verdict, card.text())
        assertTrue(card.caveats.any { it.contains("not logging") })
    }

    @Test fun farthestHeardUsesDirectReceptionsAndAdvertisedPositions() {
        val base = PredictionTest.obs(45.0, -75.0, -100, 2.0)
        val direct = base.copy(fromNode = 7, hopStart = 3, hopLimit = 3)
        val relayed = base.copy(fromNode = 8, hopStart = 3, hopLimit = 1)
        val pos = mapOf(7L to (45.0 to -74.0), 8L to (46.0 to -70.0), 9L to (10.0 to 10.0))
        val f = meshsurvey.core.analysis.Results.farthest(listOf(direct, relayed), { pos[it] })!!
        assertEquals(7L, f.node)                                   // the relayed one is farther but not direct
        assertTrue(f.km in 78.0..80.0, "${f.km}")                    // 1 degree of longitude at 45 N is about 78.7 km
        val bogus = base.copy(fromNode = 9, hopStart = 3, hopLimit = 3)
        assertEquals(null, meshsurvey.core.analysis.Results.farthest(listOf(bogus), { pos[it] }))   // > 400 km: bad position
        assertEquals(null, meshsurvey.core.analysis.Results.farthest(listOf(direct.copy(hopStart = null, hopLimit = null)), { pos[it] }))
    }
}
