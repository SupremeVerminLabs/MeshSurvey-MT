package meshsurvey.core

import meshsurvey.core.abtest.Outcome
import meshsurvey.core.abtest.SessionCompare
import meshsurvey.core.analysis.DualScoring
import meshsurvey.core.analysis.PairClass
import meshsurvey.core.analysis.PairCompare
import meshsurvey.core.analysis.ReceiverData
import meshsurvey.core.analysis.RelayNote
import meshsurvey.core.analysis.Results
import meshsurvey.core.model.DeliveryMode
import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.Observation
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import meshsurvey.core.model.TestRx
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TxStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A copy that came through a repeater (the other test radio included) is never a hit for the radio that logged it. */
class RelayedCopyTest {
    private val t0 = 1_764_000_000_000L
    private val nodeA = 0x1a2b3c01L
    private val nodeB = 0x5e6f7002L
    private val sender = 0xabcdL

    private fun session(node: Long) = SurveySession("s$node", t0, t0 + 3_600_000, SessionStatus.ENDED, node, "SERIAL", "2.7", "LONG_FAST", "US",
        Source.LOCAL_RF, frequencyMhz = 906.875)

    /** Direct copy by default; [relay] makes it a copy repeated by the node whose last ID byte is [relay]. */
    private fun o(node: Long, id: Long, relay: Int? = null): Observation {
        val base = PredictionTest.obs(45.0, -75.0, -100, 2.0).copy(receiverNode = node, fromNode = sender, packetId = id,
            rxMs = t0 + id * 10_000L, sessionId = "s$node", frequencyMhz = 906.875)
        return if (relay == null) base
        else base.copy(hopStart = 3, hopLimit = 2, hopsAway = 1, relayByte = relay, heardId = "mt:~" + relay.toString(16).padStart(2, '0'))
    }

    private fun data(node: Long, obs: List<Observation>) =
        ReceiverData(if (node == nodeA) "A" else "B", node, listOf(session(node)), obs, emptyList(), listOf(LoggingWindow(t0, t0 + 3_600_000, null, node)))

    private fun pair(a: List<Observation>, b: List<Observation>) = PairCompare.compare(data(nodeA, a), data(nodeB, b))

    @Test fun theOtherRadiosEchoDoesNotCountAsAHit() {
        // A heard the sender; B missed it and logged A's own rebroadcast (relay byte = A's last ID byte)
        val r = pair(listOf(o(nodeA, 1)), listOf(o(nodeB, 1, relay = (nodeA and 0xff).toInt())))
        val p = r.packets.single()
        assertEquals(PairClass.MOBILE_ONLY, p.cls)
        assertEquals(RelayNote.OTHER_ECHO, p.relay)
        assertNull(p.reference)                                   // the repeated copy's signal is not shown as B's reading
        assertEquals(0, r.stats.both); assertEquals(1, r.stats.mobileOnly)
        assertEquals(1, r.stats.otherHeardRelayed); assertEquals(1, r.stats.echoedByOtherRadio)
        val s = DualScoring.score(r, confirmedTogether = true)
        assertEquals(1, s.aOnly); assertEquals(0, s.both)
        assertTrue(Results.pair(r, "A", "B", confirmedTogether = true).caveats.any { "likely the other test radio's own rebroadcast" in it })
    }

    @Test fun aCopyFromAnyOtherRepeaterIsAMissButNotAnEcho() {
        val r = pair(listOf(o(nodeA, 1, relay = 0x77)), listOf(o(nodeB, 1)))
        val p = r.packets.single()
        assertEquals(PairClass.REFERENCE_ONLY, p.cls)
        assertEquals(RelayNote.OTHER_RELAYED, p.relay)
        assertEquals(0, r.stats.echoedByOtherRadio)
    }

    @Test fun samePacketFromDifferentRepeatersIsItsOwnCategoryAndNotScored() {
        val r = pair(listOf(o(nodeA, 1, relay = 0x11), o(nodeA, 2, relay = 0x33)), listOf(o(nodeB, 1, relay = 0x22), o(nodeB, 2, relay = 0x33)))
        assertTrue(r.packets.all { it.cls == PairClass.RELAYED })
        assertEquals(RelayNote.DIFFERENT_REPEATERS, r.packets.first { it.packetId == 1L }.relay)
        assertEquals(RelayNote.SAME_REPEATER, r.packets.first { it.packetId == 2L }.relay)
        assertEquals(1, r.stats.differentRepeaters); assertEquals(1, r.stats.sameRepeater); assertEquals(2, r.stats.relayedNotCounted)
        assertEquals(0, r.stats.comparable)
        val s = DualScoring.score(r, confirmedTogether = true)
        assertEquals(0, s.comparable); assertEquals(2, s.excludedRelayed)
        assertTrue("heard only through a repeater" in s.verdict)
    }

    @Test fun meshCoreRepeatersAreToldApartByTheirKeyPrefix() {
        fun mc(node: Long, prefix: String) = o(node, 1).copy(protocol = "meshcore", hopStart = null, hopLimit = null, hopsAway = 1,
            relayByte = prefix.take(2).toInt(16), heardId = "mc:$prefix")
        assertEquals(RelayNote.DIFFERENT_REPEATERS, pair(listOf(mc(nodeA, "a1")), listOf(mc(nodeB, "b2"))).packets.single().relay)
        assertEquals(RelayNote.SAME_REPEATER, pair(listOf(mc(nodeA, "a1")), listOf(mc(nodeB, "a1"))).packets.single().relay)
    }

    @Test fun aRelayedCopyOnlyOneRadioLoggedIsNotScored() {
        val r = pair(listOf(o(nodeA, 1, relay = 0x44)), emptyList())
        assertEquals(PairClass.RELAYED, r.packets.single().cls)
        assertEquals(RelayNote.ONE_LOG_RELAYED, r.packets.single().relay)
        assertEquals(0, r.stats.mobileOnly)
    }

    @Test fun copiesWithoutHopInformationStayCountedButAreReported() {
        fun old(node: Long) = o(node, 1).copy(hopStart = null, hopLimit = null, hopsAway = null, relayByte = null, heardId = null)
        val r = pair(listOf(old(nodeA)), listOf(old(nodeB)))
        assertEquals(PairClass.BOTH, r.packets.single().cls)
        assertEquals(1, r.stats.pathUnknown)
        assertTrue(Results.pair(r, "A", "B").caveats.any { "no hop information" in it })
    }

    // ------------------------------------------------------------------ A/B tests

    private fun tx(seq: Int, mode: DeliveryMode, hop: Int?, status: TxStatus = TxStatus.DELIVERED) = TestTx(testSessionId = "0011223344556677", seq = seq, sentMs = t0 + seq * 60_000L,
        packetId = seq.toLong(), toNode = nodeB, fromNode = nodeA, lat = null, lon = null, accuracyM = null, fixAgeMs = null,
        wantAck = mode == DeliveryMode.ACKED, status = status, statusMs = null, routingError = null, source = Source.LOCAL_RF,
        deliveryMode = mode, hopLimit = hop)

    private fun rx(seq: Int, hopStart: Int?, hopLimit: Int?, relay: Int? = null) = TestRx(testSessionId = "0011223344556677", seq = seq,
        fromNode = nodeA, toNode = nodeB, packetId = seq.toLong(), rxMs = t0 + seq * 60_000L + 500, senderTimeS = null, rssi = -90, snr = 3.0,
        hopStart = hopStart, hopLimit = hopLimit, relayByte = relay, lat = null, lon = null, accuracyM = null, source = Source.LOCAL_RF)

    @Test fun abTestCountsARelayedCopyApartFromADirectHit() {
        val window = listOf(LoggingWindow(t0 - 1_000, t0 + 3_600_000, null, nodeB))
        val sends = (0 until 3).map { tx(it, DeliveryMode.ACKED, 3) } + tx(3, DeliveryMode.ACKED, 3, TxStatus.NO_ACK)
        val got = listOf(rx(0, 3, 3), rx(1, 3, 2, relay = 0x77), rx(2, null, null))   // seq 3: B was logging, nothing arrived
        val c = SessionCompare.compare(sends, got, window)
        assertEquals(listOf(Outcome.RECEIVED_AT_B, Outcome.RELAYED_TO_B, Outcome.RECEIVED_PATH_UNKNOWN, Outcome.NOT_RECEIVED), c.rows.map { it.outcome })
        assertEquals(0.75, c.measuredDeliveryRatio)                // reached B by any path: 3 of 4
        assertEquals(1.0 / 3, c.directRatio!!, 1e-9)              // straight from A: 1 of the 3 with a known path
    }

    @Test fun directOnlyTestsCannotBeRelayedEvenWithoutHopInformation() {
        val window = listOf(LoggingWindow(t0 - 1_000, t0 + 3_600_000, null, nodeB))
        val c = SessionCompare.compare(listOf(tx(0, DeliveryMode.DIRECT_ONLY, 0)), listOf(rx(0, null, null)), window)
        assertEquals(Outcome.RECEIVED_AT_B, c.rows.single().outcome)
    }
}
