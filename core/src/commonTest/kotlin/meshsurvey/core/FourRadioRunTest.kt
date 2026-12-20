package meshsurvey.core

import meshsurvey.core.MeshCoreTest.Companion.deviceInfo
import meshsurvey.core.MeshCoreTest.Companion.key
import meshsurvey.core.MeshCoreTest.Companion.selfInfo
import meshsurvey.core.analysis.DualPairing
import meshsurvey.core.engine.Station
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.model.Fix
import meshsurvey.core.model.FixSource
import meshsurvey.core.proto.BROADCAST
import meshsurvey.core.proto.Port
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.f
import meshsurvey.core.radio.LinkState
import meshsurvey.core.radio.RadioState
import meshsurvey.core.review.ReviewLoader
import meshsurvey.core.review.ReviewTimeline
import meshsurvey.core.sim.FromRadioEncoder
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import meshsurvey.core.util.ManualClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * P0 acceptance from the 07 brief: four radios in one run (two Meshtastic, two MeshCore), one of them drops and comes
 * back, and every other radio keeps its own session and logging window. Mixed-protocol receptions share the store and the
 * map, but never a pair or a delivery denominator. Frames are built by the test encoders, not captured from real radios.
 */
class FourRadioRunTest {
    private fun mtReady(link: Harness.TestLink, node: Long) {
        val nonce = link.sent.mapNotNull { Wire.parse(it).f(3)?.u32 }.last()   // the latest request, if one timed out
        link.l!!.onFromRadio(FromRadioEncoder.myInfo(node))
        link.l!!.onFromRadio(FromRadioEncoder.loraConfig(0, 1, 20, 3, true))
        link.l!!.onFromRadio(FromRadioEncoder.configComplete(nonce))
    }

    private fun mcReady(link: MeshCoreTest.ProbeLink, first: Int, name: String) {
        val l = link.l!!
        l.onMeshCoreFrame(deviceInfo())
        l.onMeshCoreFrame(selfInfo(key(first), name))
        l.onMeshCoreFrame(byteArrayOf(2, 0, 0, 0, 0))
        l.onMeshCoreFrame(byteArrayOf(4, 0, 0, 0, 0))
    }

    @Test fun fourRadiosKeepTheirOwnSessionsWhenOneDropsAndComesBack() {
        val clock = ManualClock()
        val st = Station(SqlStore(testDriver()), clock)
        val mtA = st.primary; val mtB = st.addReceiver(); val mcC = st.addReceiver(); val mcD = st.addReceiver()
        val linksA = ArrayList<Harness.TestLink>(); val linksB = ArrayList<Harness.TestLink>()
        val linkC = MeshCoreTest.ProbeLink(); val linkD = MeshCoreTest.ProbeLink()
        mtA.connect { Harness.TestLink().also { linksA += it } }
        mtB.connect { Harness.TestLink().also { linksB += it } }
        mcC.connect(linkC); mcD.connect(linkD)
        mtReady(linksA.last(), 0x111); mtReady(linksB.last(), 0x222)
        mcReady(linkC, 0xa1, "Base MC"); mcReady(linkD, 0xb2, "Car MC")
        val all = listOf(mtA, mtB, mcC, mcD)
        assertTrue(all.all { it.radio.state == RadioState.READY })
        val start = clock.wallMs()
        st.onFix(Fix(45.0, -75.0, 4.0, null, clock.wallMs(), clock.monotonicMs(), FixSource.GPS))

        fun hearAll(id: Long) {
            val t = clock.wallMs() / 1000
            linksA.last().l!!.onFromRadio(FromRadioEncoder.packet(0x7, BROADCAST, id, Port.TELEMETRY, byteArrayOf(), snr = 3f, rssi = -100, rxTime = t))
            if (mtB.radio.state == RadioState.READY)
                linksB.last().l!!.onFromRadio(FromRadioEncoder.packet(0x7, BROADCAST, id, Port.TELEMETRY, byteArrayOf(), snr = 1f, rssi = -105, rxTime = t))
            linkC.l!!.onMeshCoreFrame(MeshCoreTest.rx(5, listOf(0x31), byteArrayOf(0x11, id.toByte(), 2, 3, 4)))
            linkD.l!!.onMeshCoreFrame(MeshCoreTest.rx(5, listOf(0x31), byteArrayOf(0x11, id.toByte(), 2, 3, 4)))
        }

        // two full minutes with all four logging
        repeat(4) { i -> hearAll(100L + i); clock.advance(30_000); st.tick() }
        val sessionsBefore = st.store.sessions().associate { it.receiverNode to it.id }
        assertEquals(4, sessionsBefore.size)
        val protocols = st.store.sessions().associate { it.receiverNode to it.protocol }
        assertEquals(2, protocols.values.count { it == "meshtastic" }); assertEquals(2, protocols.values.count { it == "meshcore" })

        // radio B's cable is pulled for a while, then it reconnects on its own
        linksB.last().l!!.onLinkState(LinkState.DISCONNECTED, "cable pulled")
        assertEquals(RadioState.DISCONNECTED, mtB.radio.state)
        repeat(2) { i -> hearAll(200L + i); clock.advance(30_000); st.tick() }
        assertTrue(linksB.size >= 2, "radio B reconnects by itself")
        mtReady(linksB.last(), 0x222)
        assertEquals(RadioState.READY, mtB.radio.state)
        repeat(4) { i -> hearAll(300L + i); clock.advance(30_000); st.tick() }
        val end = clock.wallMs()

        // the three radios that never dropped keep the session they started with, still open
        val sessions = st.store.sessions()
        for (node in sessionsBefore.keys.filter { it != 0x222L }) {
            val mine = sessions.filter { it.receiverNode == node }
            assertEquals(listOf(sessionsBefore[node]), mine.map { it.id }, "receiver $node keeps one session")
            assertNull(mine.single().endedMs)
        }
        // every reception is attributed to the radio that heard it, with its own protocol
        for ((node, proto) in protocols) {
            val obs = st.store.observations(ObsFilter(receiverNode = node))
            assertTrue(obs.isNotEmpty()); assertTrue(obs.all { it.protocol == proto })
        }
        assertEquals(0, st.store.observations(ObsFilter(receiverNode = 0x222)).count { it.rxMs in (start + 120_000) until (start + 180_000) })

        // windows: radio B has a hole where the cable was out; the others are unbroken
        val windows = st.store.windows(null) + all.mapNotNull { it.openWindow(clock.wallMs()) }
        val data = ReviewLoader.load(st.store, start, end, end, all.mapNotNull { it.openWindow(clock.wallMs()) })
        assertEquals(4, data.observers.size)
        val bKey = data.observers.single { it.receiverNode == 0x222L }.key
        val gapMinute = data.minuteAt(start + 150_000)!!
        val b = gapMinute.observers.single { it.observer.key == bKey }
        assertTrue(b.coverage != ReviewTimeline.Coverage.FULL, "B was not logging the whole minute")
        assertNull(b.comparable)
        assertTrue(gapMinute.observers.filter { it.observer.key != bKey }.all { it.coverage == ReviewTimeline.Coverage.FULL })
        assertEquals(ReviewTimeline.Kind.RECEIVER_GAP, ReviewTimeline.advise(gapMinute, data.minutes).kind)
        assertTrue(windows.any { it.receiverNode == 0x222L })

        // pairs never cross protocols
        val sections = DualPairing.sections(all, { it.radio.info.protocol.name })
        assertEquals(2, sections.size)
        sections.forEach { s -> assertEquals(1, setOf(s.a!!, s.b!!).map { it.radio.info.protocol }.toSet().size) }
    }
}

