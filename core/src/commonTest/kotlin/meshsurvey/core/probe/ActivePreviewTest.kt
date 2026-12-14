package meshsurvey.core.probe

import meshsurvey.core.radio.MeshProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ActivePreviewTest {
    private val t0 = 1_700_000_000_000L
    private fun east(km: Double, kmh: Double) = ActivePreview.alongRoute(
        listOf(45.40 to -75.70, 45.40 to -75.70 + km * 1000 / (111_320.0 * kotlin.math.cos(45.40 * kotlin.math.PI / 180))), kmh, t0)

    @Test fun liberalMeshCoreAlternatesPingAndDiscoveryEvery15s() {
        val r = ActivePreview.run(ActivePreview.Settings(MeshProtocol.MESHCORE, 15, 0, false), east(5.0, 50.0), emptySet())
        // 5 km at 50 km/h = 360 s: a probe at 0, 15, ... 360 s = 25, ping first
        assertEquals(13, r.sent[ProbeKind.MC_PING]); assertEquals(12, r.sent[ProbeKind.MC_DISCOVER])
        assertEquals(ProbeKind.MC_PING, r.events.first().probe)
        assertEquals(0, r.deferredTimes)
        assertTrue(r.distanceM in 4_990.0..5_010.0, "${r.distanceM}")
    }

    @Test fun meshtasticWaitsForItsListeningWindowAndNeverGoesUnder30s() {
        val r = ActivePreview.run(ActivePreview.Settings(MeshProtocol.MESHTASTIC, 15, 0, false), east(5.0, 50.0), emptySet())
        // interval raised to 30 s, but each channel ping listens 45 s: 0, 45, ... 360 = 9 pings
        assertEquals(9, r.sent[ProbeKind.MT_CHANNEL])
        assertEquals(null, r.sent[ProbeKind.MT_TRACEROUTE])
    }

    @Test fun coveredSquaresHoldFloodsAndTheDiscoveryAfterThem() {
        val track = east(3.0, 36.0)                                     // 300 s at 10 m/s across ~10 squares
        val all = track.map { ActivePreview.square(it.lat, it.lon) }.toSet() +
            (0..30).map { i -> ActivePreview.square(45.40, -75.70 + i * 0.0005) }
        val r = ActivePreview.run(ActivePreview.Settings(MeshProtocol.MESHCORE, 30, 25, true), track, all)
        assertEquals(0, r.total)
        assertTrue(r.deferredTimes >= 1)
        assertEquals(1, r.events.count { it.type == ActivePreview.Type.DEFERRED })   // one continuous hold
    }

    @Test fun assumingPingsAreHeardDefersTheSecondPassOverTheSameSquares() {
        val out = east(2.0, 36.0)
        val back = out.reversed().mapIndexed { i, p -> p.copy(ms = out.last().ms + 1000 + (out.last().ms - p.ms)) }
        val s = ActivePreview.Settings(MeshProtocol.MESHCORE, 30, 25, true)
        val heard = ActivePreview.run(s, out + back, emptySet())
        val silent = ActivePreview.run(s.copy(assumeHeard = false), out + back, emptySet())
        assertTrue(heard.total < silent.total, "${heard.total} vs ${silent.total}")
        assertTrue(heard.deferredSquares.isNotEmpty())
    }

    @Test fun stopsWhenStandingStillFor30MinutesAndReportsAirtime() {
        val still = listOf(ActivePreview.Point(t0, 45.4, -75.7), ActivePreview.Point(t0 + 40 * 60_000L, 45.4, -75.7))
        val gapless = (0..(40 * 60) step 5).map { ActivePreview.Point(t0 + it * 1000L, 45.4, -75.7) }
        val r = ActivePreview.run(ActivePreview.Settings(MeshProtocol.MESHCORE, 15, 0, false), gapless, emptySet(), airtimeMsPerProbe = 100.0)
        assertNotNull(r.stopReason); assertTrue(r.stopReason!!.contains("30 min"))
        assertEquals(r.total * 100.0, r.airtimeMs)
        // a track with a long gap has no fix in between: nothing is sent while waiting
        val gap = ActivePreview.run(ActivePreview.Settings(MeshProtocol.MESHCORE, 15, 0, false), still, emptySet())
        assertTrue(gap.events.any { it.type == ActivePreview.Type.NO_FIX })
    }
}
