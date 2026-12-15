package meshsurvey.core

import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.observer.ObserverRover
import meshsurvey.core.observer.ObserverRover.Unjudged
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ObserverRoverTest {
    private val t0 = 1_800_000_000_000L
    private fun ob(from: Long, id: Long, t: Long, lat: Double? = null, lon: Double? = null, fixAge: Long? = 500, preset: String? = "LONG_FAST",
                   protocol: String = "meshtastic") =
        Observation(sessionId = "s", receiverNode = 1, rxMs = t, nodeRxTime = null, lat = lat, lon = lon, accuracyM = lat?.let { 5.0 }, fixAgeMs = fixAge,
            rssi = -100, snr = 5.0, packetId = id, fromNode = from, toNode = -1, channel = 0, portnum = 67, type = PacketType.TELEMETRY,
            status = RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = 0, relayByte = null, payloadLen = 20, preset = preset, region = "US",
            frequencyMhz = null, summary = null, source = Source.LOCAL_RF, protocol = protocol)

    /** Observer hears packets 1..20 every 10 s; the rover's clock runs 37 s ahead and it heard all but 15..17. */
    private fun scene(roverClock: Long = 37_000L, roverMissing: Set<Long> = setOf(15, 16, 17), roverFix: Boolean = true): Pair<List<Observation>, List<Observation>> {
        val ref = (1L..20L).map { ob(0xAA, it, t0 + it * 10_000) }
        val rover = (1L..20L).filter { it !in roverMissing }.map { i ->
            ob(0xAA, i, t0 + i * 10_000 + roverClock + (i % 3) * 300, lat = if (roverFix) 45.0 + i * 0.001 else null, lon = if (roverFix) -75.0 else null)
        }
        return ref to rover
    }

    @Test fun calibratesTheClockAndMatches() {
        val (ref, rover) = scene()
        val r = ObserverRover.compare(ref, rover)
        assertTrue(r.offsetMs!! in 37_000L..37_600L)
        assertEquals(17, r.matched.size)
        assertEquals(17, r.offsetPairs)
        // 15..17 fall inside the rover's session and its link was alive (heard 14 and 18 within 60 s); 15 and 17 have a rover
        // fix 10 s away, but 16 is 20 s from both, and positions are never filled in across that gap
        assertEquals(listOf(15L, 17L), r.misses.map { it.packetId })
        assertEquals(1, r.unjudged[Unjudged.NO_FIX])
        assertEquals(0, r.roverOnly)
        assertEquals(17.0 / 19, r.heardShare!!, 1e-9)   // 17 heard out of the 19 that could be judged
    }

    @Test fun noPositionMeansNoMissOnTheMap() {
        val (ref, rover) = scene(roverFix = false)
        val r = ObserverRover.compare(ref, rover)
        assertTrue(r.misses.isEmpty())
        assertEquals(3, r.unjudged[Unjudged.NO_FIX])
    }

    @Test fun outsideTheRoverSessionOrAcrossALinkGapIsNotAMiss() {
        val (ref, rover) = scene(roverMissing = (8L..20L).toSet())
        // rover recorded only 1..7: 8..20 are after its last reception (not listening)
        val r = ObserverRover.compare(ref, rover)
        assertEquals(13, r.unjudged[Unjudged.NOT_LISTENING])
        // the same, but the rover's session ran to the end: only 8..13 are within 60 s of its last reception? no: 8 is 10 s
        // after 7, so the gap rule keeps the first few as judgeable and the rest are link gaps
        val windows = listOf(t0..t0 + 400_000)
        val g = ObserverRover.compare(ref, rover, windows)
        assertTrue((g.unjudged[Unjudged.LINK_GAP] ?: 0) > 0)
        assertEquals(13, g.misses.size + (g.unjudged[Unjudged.LINK_GAP] ?: 0) + (g.unjudged[Unjudged.NO_FIX] ?: 0))
    }

    @Test fun tooFewSharedPacketsLeavesTheClockUncalibrated() {
        val ref = (1L..3L).map { ob(0xAA, it, t0 + it * 10_000) } + ob(0xAA, 9, t0 + 90_000)
        val rover = (1L..3L).map { ob(0xAA, it, t0 + it * 10_000 + 5_000, 45.0, -75.0) }
        val r = ObserverRover.compare(ref, rover)
        assertNull(r.offsetMs)
        assertEquals(3, r.matched.size)              // still matched by sender and packet within the largest believable offset
        assertEquals(1, r.unjudged[Unjudged.CLOCK])
        assertTrue(r.misses.isEmpty())
    }

    @Test fun duplicatesProtocolsAndSettingsAreKeptApart() {
        val (ref, rover) = scene(roverMissing = emptySet())
        val dupes = rover + rover.take(4).map { it.copy(rxMs = it.rxMs + 800) }
        val other = (1L..20L).map { ob(0xAA, it, t0 + it * 10_000, protocol = "meshcore") }   // never matched with Meshtastic
        val r = ObserverRover.compare(ref, dupes + other)
        assertEquals(20, r.matched.size); assertEquals(4, r.duplicatesIgnored); assertEquals(0, r.roverOnly)
        // a rover on another preset is not judged against the observer
        val (ref2, rover2) = scene()
        val onOther = rover2.map { it.copy(preset = "MEDIUM_FAST") }
        val s = ObserverRover.compare(ref2, onOther + ref2.take(6).map { it.copy(rxMs = it.rxMs + 37_000, preset = "LONG_FAST", lat = 45.0, lon = -75.0) })
        assertTrue(s.misses.none { it.packetId in 15L..17L } || (s.unjudged[Unjudged.OTHER_SETTINGS] ?: 0) > 0)
    }
}
