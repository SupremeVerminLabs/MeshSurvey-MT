package meshsurvey.core

import meshsurvey.core.analysis.BenchEvidence
import meshsurvey.core.analysis.BenchEvidence.Result
import meshsurvey.core.model.Source
import meshsurvey.core.model.TestRx
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TxStatus
import meshsurvey.core.proto.Port
import meshsurvey.core.radio.RadioClient
import meshsurvey.core.sim.FromRadioEncoder
import meshsurvey.core.util.ManualClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Regressions for VER-01 (bench B3 counted any frame as a probe answer) and VER-02 (bench B5 matched by destination only). Offline fakes only. */
class BenchEvidenceTest {
    private val a = 0x0a0a0a0aL
    private val b = 0x0b0b0b0bL
    private val other = 0x0c0c0c0cL

    private fun readyClient(): Pair<RadioClient, TransmitSafetyTest.QueueLink> {
        val c = RadioClient(ManualClock()); val l = TransmitSafetyTest.QueueLink()
        c.connect(l); l.ready(a)
        return c to l
    }

    // ---------------- VER-01: only a real reply to the probe counts ----------------

    @Test fun unrelatedTrafficIsNotAHeartbeatAnswer() {
        val (c, l) = readyClient()
        assertTrue(c.sendHeartbeat())
        // ordinary mesh traffic, a node-info frame and a queue status that belongs to some packet: none of it answers the heartbeat
        l.rx(FromRadioEncoder.packet(other, 0xffffffffL, 77, Port.TEXT, "hi".encodeToByteArray()))
        l.rx(FromRadioEncoder.nodeInfo(other, "Other", "OT", 0, null, null))
        l.rx(FromRadioEncoder.queueStatus(0, 10, 16, 1234))
        assertEquals(0, c.heartbeatReplies)
        assertTrue(c.lastFromRadioMono >= 0)      // the old test (any frame) would have passed here
    }

    @Test fun aQueueStatusWithoutAPacketIsAHeartbeatAnswer() {
        val (c, l) = readyClient()
        c.sendHeartbeat()
        l.rx(FromRadioEncoder.queueStatus(0, 16, 16, 0))
        assertEquals(1, c.heartbeatReplies)
    }

    @Test fun unrelatedTrafficIsNotAnOwnInfoAnswer() {
        val (c, l) = readyClient()
        assertTrue(c.requestOwnInfo())
        l.rx(FromRadioEncoder.packet(other, 0xffffffffL, 78, Port.TEXT, "hi".encodeToByteArray()))
        l.rx(FromRadioEncoder.configComplete(424242))     // a config_complete for some other request
        assertEquals(0, c.ownInfoReplies)
        l.rx(FromRadioEncoder.configComplete(RadioClient.NONCE_ONLY_CONFIG))
        assertEquals(1, c.ownInfoReplies)
    }

    @Test fun probeVerdictLabelsTheFallback() {
        assertEquals(Result.PASS, BenchEvidence.linkProbe(heartbeatAnswered = true, ownInfoAnswered = false).result)
        val fb = BenchEvidence.linkProbe(heartbeatAnswered = false, ownInfoAnswered = true)
        assertEquals(Result.INFO, fb.result)                       // works, but is not the heartbeat path
        assertTrue(fb.detail.contains("fallback"), fb.detail)
        assertEquals(Result.FAIL, BenchEvidence.linkProbe(heartbeatAnswered = false, ownInfoAnswered = false).result)
    }

    // ---------------- VER-02: only the matching test delivery counts ----------------

    private fun tx(status: TxStatus, session: String = "s1", seq: Int = 0, packetId: Long? = 500, err: String? = null) = TestTx(
        id = 1, testSessionId = session, seq = seq, sentMs = 1000, packetId = packetId, toNode = b, fromNode = a, lat = null, lon = null,
        accuracyM = null, fixAgeMs = null, wantAck = true, status = status, statusMs = 1000, routingError = err, source = Source.LOCAL_RF)

    private fun rx(session: String = "s1", seq: Int = 0, from: Long = a, to: Long? = b, packetId: Long = 500) = TestRx(
        id = 1, testSessionId = session, seq = seq, fromNode = from, toNode = to, packetId = packetId, rxMs = 2000, senderTimeS = null,
        rssi = -80, snr = 5.0, hopStart = null, hopLimit = null, relayByte = null, lat = null, lon = null, accuracyM = null, source = Source.LOCAL_RF)

    @Test fun matchingReceptionAtBPasses() {
        val v = BenchEvidence.ping(tx(TxStatus.DELIVERED), listOf(rx()), a, b)
        assertEquals(Result.PASS, v.result, v.detail)
    }

    @Test fun anUnrelatedReceptionAtBDoesNotPass() {
        // B logged a test to itself, but from another sender / another session / another packet
        val tx = tx(TxStatus.DELIVERED)
        for (r in listOf(rx(from = other), rx(session = "s2"), rx(seq = 7), rx(packetId = 999))) {
            val v = BenchEvidence.ping(tx, listOf(r), a, b)
            assertEquals(Result.FAIL, v.result, "$r: ${v.detail}")
        }
    }

    @Test fun aLocalRefusalNeverPasses() {
        val noB = BenchEvidence.ping(tx(TxStatus.NOT_TRANSMITTED, packetId = null, err = "DUTY_CYCLE_LIMIT"), emptyList(), a, null)
        assertEquals(Result.FAIL, noB.result, noB.detail)
        assertTrue(noB.detail.contains("refused") || noB.detail.contains("not transmitted"), noB.detail)
        // even with an unrelated reception present
        val withB = BenchEvidence.ping(tx(TxStatus.NOT_TRANSMITTED, packetId = null), listOf(rx(session = "s2")), a, b)
        assertEquals(Result.FAIL, withB.result, withB.detail)
    }

    @Test fun ackAloneIsReportedSeparatelyFromReceptionAtB() {
        val v = BenchEvidence.ping(tx(TxStatus.DELIVERED), emptyList(), a, b)
        assertEquals(Result.FAIL, v.result, v.detail)          // B was armed and did not log it
        assertTrue(v.detail.contains("ACK") && v.detail.contains("did not log"), v.detail)
        // no second radio: the destination's ACK is the only evidence there is, and says so
        val noB = BenchEvidence.ping(tx(TxStatus.DELIVERED), emptyList(), a, null)
        assertEquals(Result.PASS, noB.result, noB.detail)
        assertTrue(noB.detail.contains("ACK"), noB.detail)
    }

    @Test fun receptionWithoutAckStillPassesButSaysSo() {
        val v = BenchEvidence.ping(tx(TxStatus.SENT), listOf(rx()), a, b)
        assertEquals(Result.PASS, v.result, v.detail)
        assertTrue(v.detail.contains("no ACK"), v.detail)
    }

    // ---------------- the simulated radio the CI bench uses must still earn a pass honestly ----------------

    @Test fun simulatedRadioAnswersTheHeartbeatAndTheOwnInfoRequest() {
        val clock = ManualClock(); val world = meshsurvey.core.sim.SimWorld(seed = 3)
        val st = meshsurvey.core.engine.Station(meshsurvey.core.store.SqlStore(meshsurvey.core.testsupport.testDriver()), clock)
        val e = st.primary
        e.connect(meshsurvey.core.sim.SimulatedLink(world, clock, { world.centerLat to world.centerLon }))
        repeat(5) { clock.advance(1000); st.tick() }
        val hb0 = e.radio.heartbeatReplies; val own0 = e.radio.ownInfoReplies
        assertTrue(e.radio.sendHeartbeat()); repeat(2) { clock.advance(1000); st.tick() }
        assertTrue(e.radio.heartbeatReplies > hb0)
        assertTrue(e.radio.requestOwnInfo()); repeat(2) { clock.advance(1000); st.tick() }
        assertTrue(e.radio.ownInfoReplies > own0)
    }

    @Test fun simulatedPingIsDeliveredAndPassesWithoutASecondRadio() {
        val clock = ManualClock(); val world = meshsurvey.core.sim.SimWorld(seed = 3)
        val st = meshsurvey.core.engine.Station(meshsurvey.core.store.SqlStore(meshsurvey.core.testsupport.testDriver()), clock)
        val e = st.primary
        e.connect(meshsurvey.core.sim.SimulatedLink(world, clock, { world.centerLat to world.centerLon }))
        repeat(5) { clock.advance(1000); st.tick() }
        e.ab.setRole(meshsurvey.core.model.TestRole.A_SURVEY); e.ab.setPeer(world.peerNodeNum, confirmed = true)
        assertEquals(null, e.ab.sendSingle())
        repeat(60) { clock.advance(1000); st.tick() }
        val v = BenchEvidence.ping(st.store.testTx().lastOrNull(), emptyList(), e.radio.info.myNodeNum, null)
        assertEquals(Result.PASS, v.result, v.detail)
    }
}
