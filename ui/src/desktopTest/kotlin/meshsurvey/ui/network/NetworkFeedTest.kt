package meshsurvey.ui.network

import meshsurvey.core.model.KnownNode
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.probe.ProbeHeard
import meshsurvey.core.probe.ProbeKind
import meshsurvey.core.probe.ProbeOutcome
import meshsurvey.core.probe.ProbeResult
import meshsurvey.core.store.JdbcSqlDriver
import meshsurvey.core.store.SqlStore
import meshsurvey.core.topology.Topology
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The live Network feed against the real store: passive records in, graph out, nothing sent. */
class NetworkFeedTest {
    private val r1 = 0x0d0000aaL
    private val r2 = 0x0d0000bbL
    private val hour = 3_600_000L
    private val now = 50 * hour

    private fun obs(ms: Long, receiver: Long?, heard: String?, snr: Double = 5.0, rssi: Int = -90, protocol: String = "meshtastic",
                    source: Source = Source.LOCAL_RF) = Observation(
        sessionId = "s", receiverNode = receiver, rxMs = ms, nodeRxTime = null, lat = null, lon = null, accuracyM = null, fixAgeMs = null,
        rssi = rssi, snr = snr, packetId = ms, fromNode = 1, toNode = 0xffffffffL, channel = 0, portnum = 1, type = PacketType.TEXT,
        status = RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = 0, relayByte = null, payloadLen = 10, preset = "LONG_FAST",
        region = "US", frequencyMhz = null, summary = null, source = source, protocol = protocol, heardId = heard)

    private fun store() = SqlStore(JdbcSqlDriver("jdbc:sqlite::memory:")).also { s ->
        s.upsertKnownNode(KnownNode("meshtastic", "!0d000003", "Water Tower", "ROUTER", 38.90, -120.85, 0, "nodedb"))
        s.upsertKnownNode(KnownNode("meshtastic", "!0d000004", "Ridge", "CLIENT", 38.93, -120.80, 0, "nodedb"))
        s.upsertKnownNode(KnownNode("meshtastic", "!0d000005", "Valley Relay", "REPEATER", null, null, 0, "nodedb"))
    }

    private fun receiver(s: SqlStore, node: Long) = NetworkFeed.receivers(s, now - 24 * hour, now).first { it.node == node }

    private fun load(s: SqlStore, r: Receiver, cache: LayoutCache, at: Long = now, window: Long = 86400, filter: Evidence = Evidence.ALL) =
        NetworkFeed.load(s, r, at, window, filter, cache, null, null)

    @Test fun neighbourReportsShowWhatARepeaterHearsWithoutAnythingSent() {
        val s = store()
        val r = Receiver("meshtastic", r1, "My radio", 0)
        // The Water Tower says it hears the Ridge directly; nothing of ours heard either of them.
        meshsurvey.core.topology.NeighbourReports.record(s::getMeta, s::setMeta,
            meshsurvey.core.topology.NeighbourReports.Report(0x0d000003, now - 60_000, listOf(meshsurvey.core.topology.NeighbourReports.Neighbour(0x0d000004, 7.5))), now)
        val g = assertIs<LiveGraph.Ready>(NetworkFeed.load(s, r, now, 3600, Evidence.ALL, LayoutCache(), null, null))
        val l = g.network.links.single()
        assertEquals(PairId("mt:!0d000004", "mt:!0d000003"), l.id)
        assertTrue("neighbour report" in l.source); assertFalse(l.neighbor); assertFalse(l.trace); assertFalse(l.guessed)
        // Outside the window it is not drawn.
        assertIs<LiveGraph.Empty>(NetworkFeed.load(s, r, now + 2 * hour, 3600, Evidence.ALL, LayoutCache(), null, null))
    }

    @Test fun emptyStoreGivesARealReasonNotTheDemo() {
        val s = store()
        assertTrue(NetworkFeed.receivers(s, now - 24 * hour, now).isEmpty())
        val e = NetworkFeed.load(s, Receiver("meshtastic", r1, "My radio", 0), now, 86400, Evidence.ALL, LayoutCache(), null, null)
        assertIs<LiveGraph.Empty>(e)
        assertTrue("recorded nothing" in e.reason)
    }

    @Test fun fillTheMapDrawsHopCountGuessesDashedOnlyWhenOn() {
        val s = store()
        val listed = listOf(
            Topology.Direct(r1, "mt:!0d000003", now - 60_000, 6.0, "Tower", null, null, "ROUTER"),
            Topology.Direct(r1, "mt:!0d000010", now - 60_000, null, "Far One", null, null, "CLIENT", hops = 1),
            Topology.Direct(r1, "mt:!0d000011", now - 60_000, null, "Far Two", null, null, "CLIENT", hops = 2),
        )
        val r = NetworkFeed.receivers(s, now - 24 * hour, now, NetworkFeed.connected(listed)).first { it.node == r1 }
        val me = Topology.mt(r1)
        // off: only the radio's direct neighbour, as before
        val off = assertIs<LiveGraph.Ready>(NetworkFeed.load(s, r, now, 3600, Evidence.ALL, LayoutCache(), null, null, listed))
        assertEquals(setOf(me, "mt:!0d000003"), off.network.byId.keys)
        assertTrue(off.network.links.none { it.guessed })
        // on: the farther nodes join, each through a node one hop closer, marked as guesses with no packets or signal
        val on = assertIs<LiveGraph.Ready>(NetworkFeed.load(s, r, now, 3600, Evidence.ALL, LayoutCache(), null, null, listed, fill = true))
        assertEquals(setOf(me, "mt:!0d000003", "mt:!0d000010", "mt:!0d000011"), on.network.byId.keys)
        val one = on.network.links.single { it.id == PairId("mt:!0d000010", "mt:!0d000003") }
        val two = on.network.links.single { it.id == PairId("mt:!0d000011", "mt:!0d000010") }
        for (l in listOf(one, two)) {
            assertTrue(l.guessed); assertFalse(l.neighbor || l.trace); assertNull(l.packets); assertNull(l.snr)
            assertEquals("Guessed", NetText.evidence(l)); assertEquals(Swatches.UNKNOWN, Swatches.edge(l, Ink.EVIDENCE))
            assertTrue(NetText.linkDesc(l, "My radio").startsWith("A guess from hop counts"))
        }
        assertFalse(on.network.links.single { it.id.from == "mt:!0d000003" }.guessed)   // the measured one stays measured
        assertEquals(0, on.guessed)                                                     // not counted as relay guesses
        // guesses are neither heard nor traced, so the evidence filters leave them out
        val heard = assertIs<LiveGraph.Ready>(NetworkFeed.load(s, r, now, 3600, Evidence.NEIGHBORS, LayoutCache(), null, null, listed, fill = true))
        assertTrue(heard.network.links.none { it.guessed })
        // only farther nodes and the switch off: nothing to draw
        assertIs<LiveGraph.Empty>(NetworkFeed.load(s, r, now, 3600, Evidence.ALL, LayoutCache(), null, null, listed.drop(1)))
        assertIs<LiveGraph.Ready>(NetworkFeed.load(s, r, now, 3600, Evidence.ALL, LayoutCache(), null, null, listed.drop(1), fill = true))
    }

    @Test fun aRadioThatJustConnectedShowsItsDirectNeighboursFromItsNodeList() {
        val s = store()   // nothing recorded yet
        val direct = listOf(
            Topology.Direct(r1, "mt:!0d000003", now - 5 * 60_000, 6.25, "Tower (list)", null, null, "ROUTER"),
            Topology.Direct(r1, "mt:!0d00000c", now - 60_000, -2.5, "Creek", 38.88, -120.9, "CLIENT"),
            Topology.Direct(r2, "mt:!0d000004", now - 60_000, 1.0, null, null, null, null),   // the other radio's: left out
        )
        val rs = NetworkFeed.receivers(s, now - 24 * hour, now, NetworkFeed.connected(direct))
        assertEquals(setOf(r1, r2), rs.map { it.node }.toSet())
        val r = rs.first { it.node == r1 }
        val g = assertIs<LiveGraph.Ready>(NetworkFeed.load(s, r, now, 3600, Evidence.ALL, LayoutCache(), null, null, direct))
        val me = Topology.mt(r1)
        assertEquals(setOf(me, "mt:!0d000003", "mt:!0d00000c"), g.network.byId.keys)
        val tower = g.network.links.single { it.id == PairId("mt:!0d000003", me) }
        assertNull(tower.packets)                       // one node-list entry is not a packet count
        assertEquals(6.25, tower.snr); assertNull(tower.rssi); assertEquals(300L, tower.seconds)
        assertTrue(tower.neighbor && !tower.trace); assertEquals("node list", tower.source)
        assertEquals("Water Tower", g.network.byId.getValue("mt:!0d000003").name)   // the stored name wins
        assertEquals("Creek", g.network.byId.getValue("mt:!0d00000c").name)
        assertTrue(NetText.linkDesc(tower, "My radio").startsWith("From your radio's node list"))
        // shown under Neighbors, not under Traceroutes
        assertIs<LiveGraph.Ready>(NetworkFeed.load(s, r, now, 3600, Evidence.NEIGHBORS, LayoutCache(), null, null, direct))
        assertIs<LiveGraph.Empty>(NetworkFeed.load(s, r, now, 3600, Evidence.TRACES, LayoutCache(), null, null, direct))
        // outside the window it drops out like any other link
        assertIs<LiveGraph.Empty>(NetworkFeed.load(s, r, now, 60, Evidence.ALL, LayoutCache(), null, null, direct.take(1)))
        // a new entry or a changed SNR changes the stamp, so the screen rebuilds
        assertNotEquals(NetworkFeed.directStamp(direct.take(1)), NetworkFeed.directStamp(direct.take(2)))
        assertNotEquals(NetworkFeed.directStamp(direct.take(1)), NetworkFeed.directStamp(listOf(direct[0].copy(snr = 3.0))))
    }

    @Test fun nodeListAddsToRecordedPacketsWithoutChangingTheirCount() {
        val s = store()
        s.insertObservation(obs(now - hour, r1, "mt:!0d000003", 2.0, -101))
        val direct = listOf(Topology.Direct(r1, "mt:!0d000003", now - 60_000, 7.0, null, null, null, null))
        val g = assertIs<LiveGraph.Ready>(NetworkFeed.load(s, receiver(s, r1), now, 86400, Evidence.ALL, LayoutCache(), null, null, direct))
        val tower = g.network.links.single()
        assertEquals(1, tower.packets)                   // the node list adds the link, not a packet
        assertEquals(7.0, tower.snr); assertEquals(60L, tower.seconds); assertEquals(-101, tower.rssi)
        assertEquals("node list, receptions", tower.source)
    }

    @Test fun passiveReceptionsBuildTheGraphAndNewOnesChangeItWithoutReopening() {
        val s = store()
        s.insertObservation(obs(now - 2 * hour, r1, "mt:!0d000003", 6.5, -94))
        s.insertObservation(obs(now - hour, r1, "mt:!0d000003", 2.0, -101))
        s.insertObservation(obs(now - hour, r1, "mt:!0d000004", -3.0, -110))
        val r = receiver(s, r1)
        val cache = LayoutCache()
        val first = assertIs<LiveGraph.Ready>(load(s, r, cache))
        val me = Topology.mt(r1)
        assertEquals(setOf(me, "mt:!0d000003", "mt:!0d000004"), first.network.byId.keys)
        val tower = first.network.links.single { it.id == PairId("mt:!0d000003", me) }
        assertEquals(2, tower.packets); assertEquals(6.5, tower.snr); assertEquals(-94, tower.rssi)
        assertTrue(tower.neighbor && !tower.trace)
        assertEquals(3600L, tower.seconds)
        val before = first.stamp
        val spot = first.network.byId.getValue("mt:!0d000003").flat

        // a new radio is heard: the stamp changes, and the next load has it, with the old radios left where they were
        s.upsertKnownNode(KnownNode("meshtastic", "!0d000006", "Creek", "CLIENT", 38.88, -120.9, 0, "nodedb"))
        s.insertObservation(obs(now - 60_000, r1, "mt:!0d000006"))
        assertNotEquals(before, NetworkFeed.stamp(s, r, now - 24 * hour, now))
        val second = assertIs<LiveGraph.Ready>(load(s, r, cache))
        assertTrue("mt:!0d000006" in second.network.byId)
        assertEquals(spot, second.network.byId.getValue("mt:!0d000003").flat)
    }

    @Test fun twoReceiversStayApartAndAReverseLinkIsItsOwnDirection() {
        val s = store()
        s.insertObservation(obs(now - hour, r1, "mt:!0d000003"))
        s.insertObservation(obs(now - hour, r2, "mt:!0d000004"))
        // r1 traceroutes the tower: r1 -> tower is reported; tower -> r1 was heard
        s.insertProbe(ProbeResult("t1", "s", r1, ProbeKind.MT_TRACEROUTE, now - 30 * 60_000, null, null, null, "!0d000003",
            ProbeOutcome.HEARD, null, listOf(ProbeHeard("mt:!0d000003", snr = 3.0, hops = 1)), "k"))
        assertEquals(2, NetworkFeed.receivers(s, now - 24 * hour, now).size)
        val g = assertIs<LiveGraph.Ready>(load(s, receiver(s, r1), LayoutCache()))
        val me = Topology.mt(r1)
        assertEquals(setOf(me, "mt:!0d000003"), g.network.byId.keys)            // nothing of r2's
        val heard = g.network.links.single { it.id == PairId("mt:!0d000003", me) }
        val back = g.network.links.single { it.id == PairId(me, "mt:!0d000003") }
        assertTrue(heard.neighbor && !heard.trace)
        assertTrue(back.trace && !back.neighbor)
        assertNull(back.packets)                                             // a traceroute answer is not a packet count
        assertEquals(3.0, back.snr)
        // filters summarise each source on its own
        val traces = assertIs<LiveGraph.Ready>(load(s, receiver(s, r1), LayoutCache(), filter = Evidence.TRACES))
        assertEquals(listOf(PairId(me, "mt:!0d000003")), traces.network.links.map { it.id })
        assertIs<LiveGraph.Empty>(load(s, receiver(s, r1), LayoutCache(), filter = Evidence.BOTH))
    }

    @Test fun oldRecordsExpireAsTheWindowMoves() {
        val s = store()
        s.insertObservation(obs(now - 50 * 60_000, r1, "mt:!0d000003"))
        val r = receiver(s, r1)
        assertIs<LiveGraph.Ready>(load(s, r, LayoutCache(), window = 3600))
        assertIs<LiveGraph.Empty>(load(s, r, LayoutCache(), at = now + 20 * 60_000, window = 3600))
    }

    @Test fun guessesShortPrefixesAndOtherSourcesNeverBecomeLinks() {
        val s = store()
        s.insertObservation(obs(now - hour, r1, "mt:~05"))                     // relay byte: a guess, My radio only
        s.insertObservation(obs(now - hour, r1, "mt:!0d000003", source = Source.SIMULATED))
        s.insertObservation(obs(now - hour, r1, "mt:!0d000004", source = Source.IMPORTED))
        val r = receiver(s, r1)
        val e = assertIs<LiveGraph.Empty>(load(s, r, LayoutCache()))
        assertTrue("guessed" in e.reason)
        // MeshCore: a one-byte prefix nobody resolves stays unnamed; a full key is drawn
        s.insertObservation(obs(now - hour, null, "mc:a1", protocol = "meshcore"))
        s.insertObservation(obs(now - hour, null, "mc:b2c3d4e5f60718", protocol = "meshcore"))
        val mc = NetworkFeed.receivers(s, now - 24 * hour, now).first { it.protocol == "meshcore" }
        val g = assertIs<LiveGraph.Ready>(load(s, mc, LayoutCache()))
        assertEquals(setOf("radio:meshcore", "mc:b2c3d4e5f60718"), g.network.byId.keys)
        assertEquals(1, g.unnamed)
    }

    @Test fun readingTheGraphSendsNothing() {
        val s = store()
        s.insertObservation(obs(now - hour, r1, "mt:!0d000003"))
        val probesBefore = s.probes().size
        val r = receiver(s, r1)
        repeat(3) { load(s, r, LayoutCache()); NetworkFeed.stamp(s, r, now - 24 * hour, now) }
        assertTrue(s.testTx().isEmpty())
        assertEquals(probesBefore, s.probes().size)
    }

    @Test fun terrainHeightsUseTheSamePlaneAsMarkers() {
        val s = store()
        s.insertObservation(obs(now - hour, r1, "mt:!0d000003"))
        s.insertObservation(obs(now - hour, r1, "mt:!0d000004"))
        val r = receiver(s, r1)
        val ground = { lat: Double, _: Double -> (lat - 38.8) * 10_000 }        // higher to the north
        val g = assertIs<LiveGraph.Ready>(NetworkFeed.load(s, r, now, 86400, Evidence.ALL, LayoutCache(), null, ground))
        val tower = g.network.byId.getValue("mt:!0d000003"); val ridge = g.network.byId.getValue("mt:!0d000004")
        assertTrue(ridge.height > tower.height)
        assertEquals(g.plane!!.toXY(38.90, -120.85), tower.map)
        assertNull(g.network.byId.getValue(Topology.mt(r1)).map)                 // no fix for the receiver: unplaced, counted
    }
}
