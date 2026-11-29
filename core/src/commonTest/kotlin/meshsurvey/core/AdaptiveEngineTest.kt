package meshsurvey.core

import meshsurvey.core.abtest.AdaptiveKind
import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.Port
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.f
import meshsurvey.core.sim.FromRadioEncoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Adaptive pings, beacon restart and observer acknowledgements through the real engine and radio client. */
class AdaptiveEngineTest {
    private val peer = 0x0b0b0b0bL
    private val me = 0x0a0a0a0aL
    private fun sent(h: Harness) = h.link.sent.mapNotNull { Wire.parse(it).f(1)?.bytes }.map { MeshProto.decodePacket(it) }
    private fun step(h: Harness, seconds: Int, lat: (Int) -> Double = { 45.0 }) {
        repeat(seconds) { h.clock.advance(1000); h.fix(lat(it)); h.engine.tick() }
    }
    private fun text(h: Harness, from: Long, to: Long, id: Long, t: String, pki: Boolean = true) =
        h.rx(FromRadioEncoder.packet(from, to, id, Port.TEXT, t.encodeToByteArray(), snr = 3f, rssi = -100, rxTime = h.liveTime(), pki = pki))

    @Test fun stationaryAdaptiveSessionBacksOff() {
        val h = Harness(myNode = me).also { it.engine.shared.setExperimentalTx(true) }
        h.engine.ab.setPeer(peer, confirmed = true); h.fix()
        assertNull(h.engine.ab.startAdaptive(AdaptiveKind.MOBILE, 15, 60, 3600))
        step(h, 400)
        val tx = h.store.testTx()
        assertEquals(listOf(30L, 45L, 60L, 90L, 150L), tx.zipWithNext { a, b -> (b.sentMs - a.sentMs) / 1000 }.take(5))
        assertTrue(sent(h).all { it.portnum == Port.PRIVATE && it.to == peer })
        assertTrue(h.engine.ab.state.adaptiveNote!!.contains("stationary"))
    }

    @Test fun beaconRunsAtMostOneHourAndRestartsOnlyFromItsPeerWithThePin() {
        val h = Harness(myNode = me).also { it.engine.shared.setExperimentalTx(true) }
        h.engine.ab.setPeer(peer, confirmed = true); h.fix()
        assertNotNull(h.engine.ab.startAdaptive(AdaptiveKind.BEACON, 30, 30, 600))       // faster than once a minute
        assertNotNull(h.engine.ab.startAdaptive(AdaptiveKind.BEACON, 60, 60, 7200))      // longer than an hour
        assertNull(h.engine.ab.startAdaptive(AdaptiveKind.BEACON, 60, 60, 600))
        val pin = h.engine.ab.state.restartPin!!
        step(h, 601)
        val tx = h.store.testTx()
        // every 60 s, until the 3 %-of-10-minutes airtime cap stops it (ACKed LONG_FAST ≈ 2 s worst case per ping)
        assertTrue(tx.zipWithNext { a, b -> b.sentMs - a.sentMs }.all { it >= 60_000 })
        assertTrue(tx.size in 8..10, tx.size.toString())
        assertEquals(false, h.engine.ab.state.autoRunning)
        text(h, 0x123, me, 1, "restart $pin")                                            // not the approved node
        text(h, peer, me, 2, "restart 000000")                                           // wrong PIN
        assertEquals(false, h.engine.ab.state.autoRunning)
        text(h, peer, me, 3, "restart $pin")
        assertEquals(true, h.engine.ab.state.autoRunning)
        assertEquals(AdaptiveKind.BEACON, h.engine.ab.state.adaptive)
        h.engine.ab.stop()
        text(h, peer, me, 3, "restart $pin")                                             // the same packet again
        assertEquals(false, h.engine.ab.state.autoRunning)
    }

    @Test fun observerAnswersDirectMessagesOnlyWhenOnAndDuringASession() {
        val b = Harness(myNode = peer).also { it.engine.shared.setExperimentalTx(true) }
        text(b, 0x123, peer, 1, "ping test 1")
        b.engine.reference.setAckDms(true)
        text(b, 0x123, peer, 2, "ping test 2")                                           // no reference session
        assertNull(b.engine.reference.start(600))
        b.engine.reference.setAckDms(true)
        text(b, 0x123, 0xffffffffL, 3, "broadcast msg")                                  // not a DM
        text(b, 0x123, peer, 4, "ping test 42")
        val acks = sent(b).filter { it.portnum == Port.TEXT }
        assertEquals(1, acks.size)
        assertEquals(0x123L, acks[0].to); assertEquals("st 42", acks[0].payload!!.decodeToString())
        assertEquals(1, b.engine.referenceState.value.acksSent)
    }

    /** The switch is gone from the UI and defaults on (user decision 2026-11-28); the gate itself still works when off. */
    @Test fun experimentalTransmitFeaturesCanStillBeSwitchedOff() {
        val h = Harness(myNode = me).also { it.engine.shared.setExperimentalTx(false) }
        h.engine.ab.setPeer(peer, confirmed = true); h.fix()
        assertTrue(h.engine.ab.startAdaptive(AdaptiveKind.MOBILE, 15, 60, 3600)!!.contains("experimental"))
        h.engine.remoteAdmin.setTarget(peer)
        assertTrue(h.engine.remoteAdmin.read()!!.contains("experimental"))
        val b = Harness(myNode = peer).also { it.engine.shared.setExperimentalTx(false) }
        b.engine.reference.start(600); b.engine.reference.setAckDms(true)
        text(b, 0x123, peer, 4, "ping test 42")
        assertTrue(sent(b).none { it.portnum == Port.TEXT })
        assertTrue(sent(h).isEmpty())
    }

    private fun beaconEnded(h: Harness): Int {
        h.engine.ab.setPeer(peer, confirmed = true); h.fix()
        assertNull(h.engine.ab.startAdaptive(AdaptiveKind.BEACON, 60, 60, 600))
        val pin = h.engine.ab.state.restartPin!!
        step(h, 601)
        return pin
    }

    /** Review TX-03: a restart DM that is not end-to-end encrypted is ignored. */
    @Test fun beaconRestartNeedsAnEncryptedDm() {
        val h = Harness(myNode = me).also { it.engine.shared.setExperimentalTx(true) }
        val pin = beaconEnded(h)
        text(h, peer, me, 50, "restart $pin", pki = false)
        assertEquals(false, h.engine.ab.state.autoRunning)
        assertTrue(h.engine.ab.state.message!!.contains("encrypted"))
        text(h, peer, me, 51, "restart $pin")
        assertEquals(true, h.engine.ab.state.autoRunning)
    }

    /** Review TX-01: STOP and the app going to the background disarm the restart, so nothing restarts unattended. */
    @Test fun stopAndBackgroundDisarmTheBeaconRestart() {
        val h = Harness(myNode = me).also { it.engine.shared.setExperimentalTx(true) }
        h.engine.ab.setPeer(peer, confirmed = true); h.fix()
        h.engine.ab.startAdaptive(AdaptiveKind.BEACON, 60, 60, 600)
        val pin = h.engine.ab.state.restartPin!!
        h.engine.ab.stop()
        text(h, peer, me, 60, "restart $pin")
        assertEquals(false, h.engine.ab.state.autoRunning); assertNull(h.engine.ab.state.restartPin)
        val g = Harness(myNode = me).also { it.engine.shared.setExperimentalTx(true) }
        val pin2 = beaconEnded(g)
        g.engine.onAppBackground()
        text(g, peer, me, 61, "restart $pin2")
        assertEquals(false, g.engine.ab.state.autoRunning)
    }

    /** Review TX-04/05: switching experimental features off stops sessions and DM answers; answers stop in the background. */
    @Test fun experimentalOffStopsRunningSessionsAndAnswers() {
        val h = Harness(myNode = me).also { it.engine.shared.setExperimentalTx(true) }
        h.engine.ab.setPeer(peer, confirmed = true); h.fix()
        h.engine.ab.startAdaptive(AdaptiveKind.MOBILE, 15, 60, 3600)
        step(h, 5)
        h.engine.shared.setExperimentalTx(false)
        step(h, 2)
        assertEquals(false, h.engine.ab.state.autoRunning)
        val b = Harness(myNode = peer).also { it.engine.shared.setExperimentalTx(true) }
        b.engine.reference.start(600); assertNull(b.engine.reference.setAckDms(true))
        b.engine.onAppBackground()
        assertEquals(true, b.engine.referenceState.value.ackDms)                 // keeps answering for 15 minutes …
        repeat(15 * 60) { b.clock.advance(1000); b.engine.tick() }
        assertEquals(false, b.engine.referenceState.value.ackDms)                // … then stops
        b.engine.onAppForeground()
        b.engine.shared.setExperimentalTx(false)
        assertNotNull(b.engine.reference.setAckDms(true))
        text(b, 0x123, peer, 70, "ping test 70")
        assertTrue(sent(b).none { it.portnum == Port.TEXT })
    }
}
