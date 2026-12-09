package meshsurvey.core

import meshsurvey.core.abtest.AdaptiveKind
import meshsurvey.core.engine.Station
import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.Port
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Map mode bar: Hybrid uses the adaptive-ping path with all its checks; STOP ends everything this app sends, on every radio. */
class MapBarTest {
    private fun station(): Triple<Station, ManualClock, SimulatedLink> {
        val clock = ManualClock()
        val world = SimWorld(seed = 5)
        val st = Station(SqlStore(testDriver()), clock)
        val link = SimulatedLink(world, clock, { world.centerLat to world.centerLon })
        st.primary.connect(link)
        repeat(3) { clock.advance(1000); st.tick() }
        st.primary.onFix(meshsurvey.core.model.Fix(world.centerLat, world.centerLon, 5.0, null, clock.wallMs(), clock.monotonicMs(), meshsurvey.core.model.FixSource.GPS))
        st.primary.ab.setPeer(world.peerNodeNum, confirmed = true)
        return Triple(st, clock, link)
    }

    @Test fun hybridNeedsExperimentalAndRespectsRxOnly() {
        val (st, _, _) = station()
        st.shared.setExperimentalTx(false)
        assertNotNull(st.primary.startAdaptivePings())                          // the gate still works when switched off
        st.shared.setExperimentalTx(true); st.setRxOnly(true)
        assertNotNull(st.primary.startAdaptivePings())                          // RX-only blocks it
        st.setRxOnly(false)
        assertNull(st.primary.startAdaptivePings())
        assertEquals(AdaptiveKind.MOBILE, st.primary.ab.state.adaptive)
        assertTrue(st.anySending())
    }

    @Test fun stopEndsSessionsArmedBeaconsAndAnswersOnEveryRadio() {
        val (st, clock, _) = station()
        st.shared.setExperimentalTx(true)
        assertNull(st.primary.ab.startAdaptive(AdaptiveKind.BEACON, 60, 60, 120))
        repeat(125) { clock.advance(1000); st.primary.onFix(meshsurvey.core.model.Fix(45.0, -75.0, 5.0, null, clock.wallMs(), clock.monotonicMs(),
            meshsurvey.core.model.FixSource.GPS)); st.tick() }
        assertFalse(st.primary.ab.state.autoRunning)                       // ended by its time limit …
        assertTrue(st.anySending())                                        // … but its DM restart is armed: STOP must show
        st.primary.reference.start(600)
        st.primary.reference.setAckDms(true)
        st.stopAllTransmissions()
        assertFalse(st.anySending())
        assertNull(st.primary.ab.state.restartPin)
        assertFalse(st.primary.reference.state.ackDms)
        assertTrue(st.primary.radio.state == meshsurvey.core.radio.RadioState.READY)   // still connected and logging
    }

    /** Windows: no stationary ramp — a steady ≥ 30 s interval while parked (user decision 2026-11-28). */
    @Test fun noStationaryRampWhenDisabled() {
        val s = meshsurvey.core.abtest.AdaptiveScheduler(AdaptiveKind.MOBILE, 15, 60, stationaryBackoff = false)
        val sends = ArrayList<Int>()
        for (t in 0..1200) {
            s.onPosition(t * 1000L, 45.0, -75.0)
            val d = s.decide(t * 1000L, 1.0, 400.0)
            if (d.send) { s.recordSend(t * 1000L, 400.0, d); sends += t }
        }
        val gaps = sends.zipWithNext { a, b -> b - a }
        assertTrue(gaps.isNotEmpty() && gaps.all { it in 30..60 }, gaps.toString())
    }
}
