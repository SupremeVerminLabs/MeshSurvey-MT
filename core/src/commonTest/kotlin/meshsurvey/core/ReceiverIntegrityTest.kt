package meshsurvey.core

import meshsurvey.core.abtest.TestPayload
import meshsurvey.core.engine.RadioGpsSource
import meshsurvey.core.engine.Station
import meshsurvey.core.model.EquipmentProfile
import meshsurvey.core.model.Fix
import meshsurvey.core.model.FixSource
import meshsurvey.core.proto.BROADCAST
import meshsurvey.core.proto.Port
import meshsurvey.core.proto.PositionInfo
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.f
import meshsurvey.core.sim.FromRadioEncoder
import meshsurvey.core.sim.SimWorld
import meshsurvey.core.sim.SimulatedLink
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import meshsurvey.core.util.ManualClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regressions for audit findings RAD-01 to RAD-03 and MET-11 (receiver identity, packet provenance, simulated positions). */
class ReceiverIntegrityTest {
    private val peer = 0x0b0b0b0bL

    private fun ready(link: Harness.TestLink, node: Long) {
        val nonce = Wire.parse(link.sent.last { Wire.parse(it).f(3) != null }).f(3)!!.u32
        link.l!!.onFromRadio(FromRadioEncoder.myInfo(node))
        link.l!!.onFromRadio(FromRadioEncoder.loraConfig(0, 1, 20, 3, true))
        link.l!!.onFromRadio(FromRadioEncoder.configComplete(nonce))
    }

    // ---------------- RAD-01 ----------------

    @Test fun mqttTestPacketsAreNotRfEvidenceAndBufferedOnesGetNoPosition() {
        val b = Harness(myNode = peer)
        b.fix()
        fun test(seq: Int, id: Long, rxTimeS: Long, mqtt: Boolean) = b.rx(FromRadioEncoder.packet(0x123, peer, id, Port.PRIVATE,
            TestPayload("0011223344556677", seq, rxTimeS).encode(), snr = 3f, rssi = -100, rxTime = rxTimeS, viaMqtt = mqtt))
        test(1, 10, b.liveTime(), mqtt = true)
        assertTrue(b.store.testRx(null).isEmpty())
        assertNull(b.engine.reference.state.session)          // an MQTT copy does not even start a session
        test(2, 11, b.liveTime() - 600, mqtt = false)          // heard 10 min ago while the app was away, delivered now
        test(3, 12, b.liveTime(), mqtt = false)                // live
        val rows = b.store.testRx(null).sortedBy { it.seq }
        assertEquals(listOf(2, 3), rows.map { it.seq })
        assertNull(rows[0].lat); assertNull(rows[0].lon)       // received, but not where we are now
        assertNotNull(rows[1].lat)
    }

    @Test fun dmAnswersAreNotSentForMessagesThatArrivedThroughMqtt() {
        val b = Harness(myNode = peer).also { it.engine.shared.setExperimentalTx(true) }
        b.engine.reference.start(600); b.engine.reference.setAckDms(true)
        b.rx(FromRadioEncoder.packet(0x123, peer, 20, Port.TEXT, "ping test 42".encodeToByteArray(), snr = 3f, rssi = -100,
            rxTime = b.liveTime(), viaMqtt = true, pki = true))
        assertEquals(0, b.engine.reference.state.acksSent)
    }

    // ---------------- RAD-02 ----------------

    @Test fun anotherRadioOnTheSameSlotDoesNotInheritTheProfile() {
        val h = Harness()                                       // radio 0x0a0a0a0a connected
        h.engine.saveProfile(EquipmentProfile("yagi", "Yagi 9 dBi"))
        h.engine.setActiveProfile("yagi")
        val l2 = Harness.TestLink(); h.engine.connect(l2); ready(l2, 0x222)
        assertNull(h.engine.activeProfileId.value)
        assertNull(h.store.sessions().first { it.receiverNode == 0x222L }.profileId)
        val l3 = Harness.TestLink(); h.engine.connect(l3); ready(l3, 0x0a0a0a0a)
        assertEquals("yagi", h.engine.activeProfileId.value)    // the first radio still has its own
    }

    @Test fun aProfileChosenBeforeConnectingGoesToTheFirstRadioOnly() {
        val clock = ManualClock()
        val st = Station(SqlStore(testDriver()), clock)
        val e = st.primary
        e.saveProfile(EquipmentProfile("omni", "Omni 3 dBi"))
        e.setActiveProfile("omni")                               // no radio yet
        val l1 = Harness.TestLink(); e.connect(l1); ready(l1, 0x111)
        assertEquals("omni", st.store.sessions().first { it.receiverNode == 0x111L }.profileId)
        val l2 = Harness.TestLink(); e.connect(l2); ready(l2, 0x222)
        assertNull(st.store.sessions().first { it.receiverNode == 0x222L }.profileId)
    }

    // ---------------- RAD-03 ----------------

    @Test fun gpsQualityOfThePreviousRadioIsForgottenOnReset() {
        val clock = ManualClock()
        val g = RadioGpsSource(clock)
        var saved: String? = null
        g.onQuality = { saved = it }
        g.onQualityHeard(PositionInfo(45.0, -75.0, 50, null, 2, 150, 0, 7, 32))
        assertEquals(7, g.satellites)
        g.reset()                                                // next radio on this slot
        assertNull(g.satellites); assertNull(g.shortAccuracy)
        g.restoreQuality(saved)                                  // only that radio's own saved quality comes back
        assertEquals(7, g.satellites)
    }

    // ---------------- MET-11 ----------------

    @Test fun simulatedPositionNeverReachesARealRadiosData() {
        val clock = ManualClock()
        val real = SqlStore(testDriver()); val sim = SqlStore(testDriver())
        val st = Station(real, clock, simStoreFactory = { sim })
        val a = st.primary; val la = Harness.TestLink(); a.connect(la); ready(la, 0x111)
        val s = st.addSimulatedReceiver().also { it.connect(SimulatedLink(SimWorld(seed = 3), clock, { 45.0 to -75.0 })) }
        fun simFix() = Fix(45.0, -75.0, 5.0, null, clock.wallMs(), clock.monotonicMs(), FixSource.SIMULATED)
        repeat(30) { clock.advance(1000); st.onFix(simFix()) }
        assertNull(a.fix.value)
        la.l!!.onFromRadio(FromRadioEncoder.packet(7, BROADCAST, 1, Port.TELEMETRY, byteArrayOf(), snr = 3f, rssi = -100, rxTime = clock.wallMs() / 1000))
        assertTrue(real.observations().all { it.lat == null && it.fixSource == null })
        assertTrue(real.track().isEmpty())
        assertNotNull(s.fix.value)                               // the simulated radio still follows it
        // switching to a real source: the old fix is dropped, the real one is used
        st.clearFix()
        st.onFix(Fix(46.0, -74.0, 5.0, null, clock.wallMs(), clock.monotonicMs(), FixSource.GPS))
        assertEquals(46.0, a.fix.value!!.lat)
    }
}
