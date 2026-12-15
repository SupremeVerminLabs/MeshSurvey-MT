package meshsurvey.core.toolkit

import meshsurvey.core.map.Grid
import meshsurvey.core.model.KnownNode
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.toolkit.ObservedOverlap.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ObservedOverlapTest {
    private fun node(hex: String, name: String) = KnownNode("meshcore", hex + "0".repeat(64 - hex.length), name, "repeater", 37.0, -122.0, 0, "contacts")
    private val a = node("aa11", "A"); private val b = node("bb22", "B"); private val c = node("aa99", "C")
    private val grid = Grid(250.0)
    // squares along a line, ~1 km apart
    private fun lat(i: Int) = 37.0 + i * 0.01

    private fun obs(heard: String, i: Int, preset: String = "LF") = Observation(
        sessionId = "s", receiverNode = 1, rxMs = 1, nodeRxTime = null, lat = lat(i), lon = -122.0, accuracyM = 5.0, fixAgeMs = null,
        rssi = -100, snr = 1.0, packetId = 1, fromNode = 1, toNode = 0xffffffffL, channel = 0, portnum = 3, type = PacketType.POSITION,
        status = RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = 0, relayByte = 0, payloadLen = 10, preset = preset,
        region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF, heardId = heard)
    private fun tp(i: Int, ready: Boolean = true) = TrackPoint(sessionId = "s", ms = 1, lat = lat(i), lon = -122.0, accuracyM = 5.0, radioReady = ready,
        source = Source.LOCAL_RF)

    @Test fun squaresSplitIntoAOnlyBothBOnlyAndNeither() {
        val known = listOf(a, b)
        val o = listOf(obs("mc:aa11", 0), obs("mc:aa11", 1), obs("mc:bb22", 1), obs("mc:bb22", 2), obs("mc:cc33", 3))
        val r = ObservedOverlap.compute(grid, o, listOf(tp(4), tp(5, ready = false)), a, b, known)
        assertEquals(Kind.A_ONLY, r.cells[grid.key(lat(0), -122.0)])
        assertEquals(Kind.BOTH, r.cells[grid.key(lat(1), -122.0)])
        assertEquals(Kind.B_ONLY, r.cells[grid.key(lat(2), -122.0)])
        assertEquals(Kind.NEITHER, r.cells[grid.key(lat(3), -122.0)])   // heard another node only
        assertEquals(Kind.NEITHER, r.cells[grid.key(lat(4), -122.0)])   // passed through, radio ready
        assertEquals(null, r.cells[grid.key(lat(5), -122.0)])            // radio not ready: not a visit
        assertEquals(listOf(1, 1, 1, 2), r.kinds.map { r.count(it) })
    }

    @Test fun sharedPrefixIsCountedApartAndNeverForASite() {
        val r = ObservedOverlap.compute(grid, listOf(obs("mc:aa", 0), obs("mc:aa11", 1), obs("mc:bb22", 2)), emptyList(), a, b, listOf(a, b, c))
        assertEquals(1, r.ambiguous); assertEquals(1, r.ambiguousCells)
        assertEquals(null, r.cells[grid.key(lat(0), -122.0)])
        assertEquals(1, r.count(Kind.A_ONLY))
    }

    @Test fun onlyTheSharedPresetIsComparedAndMismatchesAreRefused() {
        val o = listOf(obs("mc:aa11", 0, "LF"), obs("mc:aa11", 1, "MF"), obs("mc:bb22", 2, "LF"))
        val r = ObservedOverlap.compute(grid, o, emptyList(), a, b, listOf(a, b))
        assertEquals("LF", r.preset); assertEquals(1, r.count(Kind.A_ONLY)); assertEquals(null, r.cells[grid.key(lat(1), -122.0)])
        val apart = ObservedOverlap.compute(grid, listOf(obs("mc:aa11", 0, "LF"), obs("mc:bb22", 1, "MF")), emptyList(), a, b, listOf(a, b))
        assertTrue(apart.cells.isEmpty()); assertTrue(apart.line.contains("different presets"))
        val mixed = ObservedOverlap.compute(grid, o, emptyList(), a, b.copy(protocol = "meshtastic"), listOf(a, b))
        assertTrue(mixed.line.contains("same kind"))
    }

    private val d = node("dd44", "D")

    @Test fun networkSplitsIntoOneSiteTwoOrMoreAndNone() {
        val known = listOf(a, b, d)
        val o = listOf(obs("mc:aa11", 0), obs("mc:aa11", 1), obs("mc:bb22", 1), obs("mc:dd44", 1), obs("mc:dd44", 2), obs("mc:cc33", 3))
        val r = ObservedOverlap.computeNetwork(grid, o, listOf(tp(4)), listOf(a, b, d), known)
        assertEquals(Kind.ONE_SITE, r.cells[grid.key(lat(0), -122.0)]); assertEquals(a.nodeId, r.onlyAt[grid.key(lat(0), -122.0)])
        assertEquals(Kind.TWO_PLUS, r.cells[grid.key(lat(1), -122.0)])
        assertEquals(d.nodeId, r.onlyAt[grid.key(lat(2), -122.0)])
        assertEquals(Kind.NONE, r.cells[grid.key(lat(3), -122.0)]); assertEquals(Kind.NONE, r.cells[grid.key(lat(4), -122.0)])
        assertEquals(listOf(2, 1, 2), r.kinds.map { r.count(it) })
        assertEquals(1, r.onlyCount(a.nodeId)); assertEquals(0, r.onlyCount(b.nodeId)); assertEquals(3, r.number(d.nodeId))
    }

    @Test fun networkRefusesMixedKindsTooManySitesAndNamesMissingOnes() {
        assertTrue(ObservedOverlap.computeNetwork(grid, emptyList(), emptyList(), listOf(a, b.copy(protocol = "meshtastic")), listOf(a, b)).line.contains("one kind"))
        val many = (1..8).map { node("e$it", "E$it") }
        assertTrue(ObservedOverlap.computeNetwork(grid, emptyList(), emptyList(), many, many).line.contains("at most 7"))
        // D was heard only on another preset: it is left out and the line says one site wasn't heard.
        val r = ObservedOverlap.computeNetwork(grid, listOf(obs("mc:aa11", 0), obs("mc:bb22", 1), obs("mc:dd44", 2, "MF")), emptyList(), listOf(a, b, d), listOf(a, b, d))
        assertEquals("LF", r.preset); assertEquals(null, r.cells[grid.key(lat(2), -122.0)]); assertTrue(r.line.contains("1 of the sites was not heard"))
    }

    @Test fun networkCountsSharedIdsApart() {
        val r = ObservedOverlap.computeNetwork(grid, listOf(obs("mc:aa", 0), obs("mc:aa11", 1), obs("mc:bb22", 2)), emptyList(), listOf(a, b, d), listOf(a, b, c, d))
        assertEquals(1, r.ambiguous); assertEquals(null, r.cells[grid.key(lat(0), -122.0)])
    }
}
