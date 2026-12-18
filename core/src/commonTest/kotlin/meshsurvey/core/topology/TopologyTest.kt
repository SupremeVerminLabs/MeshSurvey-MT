package meshsurvey.core.topology

import meshsurvey.core.model.KnownNode
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.probe.ProbeHeard
import meshsurvey.core.probe.ProbeKind
import meshsurvey.core.probe.ProbeOutcome
import meshsurvey.core.probe.ProbeResult
import meshsurvey.core.topology.Topology.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TopologyTest {
    private val me = 0x0d0000aaL
    private fun obs(ms: Long, from: Long, heard: String?, snr: Double = 5.0, protocol: String = "meshtastic", summary: String? = null) = Observation(
        sessionId = "s", receiverNode = me, rxMs = ms, nodeRxTime = null, lat = null, lon = null, accuracyM = null, fixAgeMs = null,
        rssi = -90, snr = snr, packetId = ms, fromNode = from, toNode = 0xffffffffL, channel = 0, portnum = 1, type = PacketType.TEXT,
        status = RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = 0, relayByte = null, payloadLen = 10, preset = "LONG_FAST",
        region = "US", frequencyMhz = null, summary = summary, source = Source.LOCAL_RF, protocol = protocol, heardId = heard)
    private fun known(id: String, name: String, protocol: String = "meshtastic") = KnownNode(protocol, id, name, null, 38.9, -120.8, 0, "nodedb")

    @Test fun directReceptionsAreObservedWithDirectionCountsAndTimes() {
        val g = Topology.build(listOf(obs(1_000, 0x0d000003, "mt:!0d000003", 2.0), obs(5_000, 0x0d000003, "mt:!0d000003", 6.5)),
            emptyList(), listOf(known("!0d000003", "Water Tower")))
        val l = g.links.single()
        assertEquals("mt:!0d000003" to Topology.mt(me), l.from to l.to)
        assertEquals(Kind.OBSERVED, l.kind)
        assertEquals(2, l.count); assertEquals(1_000L, l.firstMs); assertEquals(5_000L, l.lastMs); assertEquals(6.5, l.bestSnr)
        assertEquals("Water Tower", g.node("mt:!0d000003")?.name)
        assertTrue(g.node(Topology.mt(me))!!.isYours)
        assertEquals(mapOf(Topology.mt(me) to 0, "mt:!0d000003" to 1), g.hops())
    }

    private fun rec(num: Long, hops: Int?, heardS: Long?, snr: Float? = 4.5f, name: String? = null, lat: Double? = null, lon: Double? = null,
                    mqtt: Boolean = false, role: Int? = null) =
        meshsurvey.core.proto.NodeRecord(num, null, name, null, null, role, lat, lon, heardS, snr, hops, mqtt)

    @Test fun nodeListDirectNeighboursAreObservedWithoutAPacketCount() {
        val nowMs = 100_000_000L
        val list = listOf(
            rec(0x0d000003, 0, 99_000, 6.25f, "Water Tower", 38.9, -120.8, role = 2),  // heard directly, in the window
            rec(0x0d000004, 1, 99_000),                    // one hop away: not a direct neighbour
            rec(0x0d000005, null, 99_000),                 // hops unknown: left out
            rec(0x0d000006, 0, 99_000, mqtt = true),       // over MQTT, not radio
            rec(0x0d000007, 0, 10_000),                    // heard before the window
            rec(0x0d000008, 0, null),                      // never heard
            rec(0x0d000009, 0, 100_100, 1.0f, "Creek"),    // radio clock 100 s ahead: read as now
            rec(0x0d00000a, 0, 101_000),                   // 1000 s ahead: not trusted
            rec(me, 0, 99_000),                            // the radio itself
            rec(0xffffffffL, 0, 99_000),                   // broadcast
        )
        val direct = Topology.directFrom(list, me, sinceMs = 50_000_000, nowMs = nowMs)
        assertEquals(listOf("mt:!0d000003", "mt:!0d000009"), direct.map { it.heardId })
        assertEquals(nowMs, direct[1].lastMs)
        val g = Topology.build(emptyList(), emptyList(), emptyList(), 50_000_000, direct)
        val l = g.links.first { it.from == "mt:!0d000003" }
        assertEquals(Topology.mt(me), l.to); assertEquals(Kind.OBSERVED, l.kind); assertEquals(setOf("node list"), l.sources)
        assertEquals(6.25, l.bestSnr); assertEquals(99_000_000L, l.lastMs); assertEquals(0, l.count)
        val n = g.node("mt:!0d000003")!!
        assertEquals("Water Tower", n.name); assertEquals(38.9, n.lat); assertEquals(meshsurvey.core.proto.MeshEnums.role(2), n.kind)
        assertTrue(g.node(Topology.mt(me))!!.isYours)
        // a stored name wins over the node list's
        val named = Topology.build(emptyList(), emptyList(), listOf(known("!0d000003", "Tower (saved)")), 50_000_000, direct)
        assertEquals("Tower (saved)", named.node("mt:!0d000003")?.name)
    }

    @Test fun fillTheMapGuessesALinkOneHopCloserOnlyWhenAskedAndNeverCountsIt() {
        val nowMs = 100_000_000L
        val list = listOf(
            rec(0x0d000001, 0, 99_000, name = "Porch"),                     // a client heard directly
            rec(0x0d000002, 0, 99_000, name = "Ridge", role = 2),           // a router heard directly
            rec(0x0d000010, 1, 99_000, name = "One"),                       // one hop: through the router (relaying role first)
            rec(0x0d000011, 2, 99_000, name = "Two"),                       // two hops: through the only one-hop node
            rec(0x0d000012, 3, 99_100, name = "Three"),
            rec(0x0d000013, 5, 99_000, name = "Five"),                      // nobody at four: the nearest closer level (three)
            rec(0x0d000014, 1, 99_000, mqtt = true),                        // over MQTT: left out
            rec(0x0d000015, null, 99_000),                                  // hops unknown: left out
            rec(0x0d000016, 9, 99_000),                                     // farther than 7 hops: left out
        )
        val listed = Topology.listedFrom(list, me, 50_000_000, nowMs)
        assertEquals(listOf(0, 0, 1, 2, 3, 5), listed.map { it.hops })
        assertEquals(listOf("mt:!0d000001", "mt:!0d000002"), Topology.directFrom(list, me, 50_000_000, nowMs).map { it.heardId })
        val guesses = Topology.hopGuesses(listed).associate { it.from to it.to }
        assertEquals(mapOf("mt:!0d000010" to "mt:!0d000002", "mt:!0d000011" to "mt:!0d000010", "mt:!0d000012" to "mt:!0d000011",
            "mt:!0d000013" to "mt:!0d000012"), guesses)

        // off: farther nodes only name things; nothing guessed is added
        val off = Topology.build(emptyList(), emptyList(), emptyList(), 50_000_000, listed)
        assertTrue(off.links.none { it.kind == Kind.INFERRED })
        assertEquals(setOf("mt:!0d000001", "mt:!0d000002"), off.links.map { it.from }.toSet())
        // on: each farther node gets one guessed "hop count" link, with no count and no signal
        val on = Topology.build(emptyList(), emptyList(), emptyList(), 50_000_000, listed, fill = true)
        val hop = on.links.filter { it.kind == Kind.INFERRED }
        assertEquals(4, hop.size)
        assertTrue(hop.all { it.sources == setOf("hop count") && it.count == 0 && it.bestSnr == null })
        assertEquals("Three", on.node("mt:!0d000012")?.name)
        assertEquals(99_100_000L, hop.single { it.from == "mt:!0d000012" }.lastMs)
    }

    @Test fun fillTheMapPicksTheNearestCloserNodeAndFallsBackToYourRadio() {
        val nowMs = 100_000_000L
        val near = listOf(
            rec(0x0d000001, 0, 99_000, lat = 38.90, lon = -120.80),
            rec(0x0d000002, 0, 99_000, lat = 38.95, lon = -120.70),
            rec(0x0d000010, 1, 99_000, lat = 38.951, lon = -120.701),      // next to the second
        )
        assertEquals("mt:!0d000002", Topology.hopGuesses(Topology.listedFrom(near, me, 0, nowMs)).single().to)
        // nobody listed closer at all: drawn to your radio
        val alone = Topology.hopGuesses(Topology.listedFrom(listOf(rec(0x0d000020, 2, 99_000)), me, 0, nowMs)).single()
        assertEquals(Topology.mt(me), alone.to); assertEquals(2, alone.hops)
    }

    @Test fun singleHopsAndConnectByRulesPickTheCloserNodeTheirOwnWay() {
        val nowMs = 100_000_000L
        val list = listOf(
            rec(0x0d000001, 0, 99_000, snr = 9f, lat = 38.90, lon = -120.80),                 // strongest signal, far away
            rec(0x0d000002, 0, 99_000, snr = -12f, lat = 38.95, lon = -120.70),               // weak, but next to the one-hop node
            rec(0x0d000003, 0, 99_000, snr = 1f, lat = 38.70, lon = -120.40, role = 2),       // a router, farthest
            rec(0x0d000010, 1, 99_000, lat = 38.951, lon = -120.701),
            rec(0x0d000011, 2, 99_000),
        )
        val listed = Topology.listedFrom(list, me, 0, nowMs)
        fun via(rule: Topology.GuessRule, seed: Int = 0) =
            Topology.hopGuesses(listed, rule = rule, seed = seed).single { it.from == "mt:!0d000010" }.to
        assertEquals("mt:!0d000003", via(Topology.GuessRule.BEST))       // relaying role first
        assertEquals("mt:!0d000003", via(Topology.GuessRule.ROLE))
        assertEquals("mt:!0d000002", via(Topology.GuessRule.DISTANCE))   // nearest by shared position
        assertEquals("mt:!0d000001", via(Topology.GuessRule.SIGNAL))     // strongest signal
        // random: the same seed always gives the same pick; some seed picks each of the three
        val direct = setOf("mt:!0d000001", "mt:!0d000002", "mt:!0d000003")
        assertEquals(via(Topology.GuessRule.RANDOM, 7), via(Topology.GuessRule.RANDOM, 7))
        assertEquals(direct, (0 until 60).map { via(Topology.GuessRule.RANDOM, it) }.toSet())

        // single hops: only nodes one hop out are guessed, always to a direct neighbour
        val singles = Topology.hopGuesses(listed, maxHops = 1)
        assertEquals(listOf("mt:!0d000010"), singles.map { it.from })
        assertTrue(singles.single().to in direct)
        val built = Topology.build(emptyList(), emptyList(), emptyList(), 0, listed, fill = true, maxGuessHops = 1,
            rule = Topology.GuessRule.DISTANCE)
        val hop = built.links.filter { it.kind == Kind.INFERRED }
        assertEquals(listOf("mt:!0d000010" to "mt:!0d000002"), hop.map { it.from to it.to })
    }

    @Test fun relayBytesAreGuessedOnlyWhenOneNodeFits() {
        val k = listOf(known("!0d000005", "Valley Relay"), known("!0e000077", "A"), known("!0f000077", "B"))
        val g = Topology.build(listOf(obs(1, 0x0d000099, "mt:~05"), obs(2, 0x0d000099, "mt:~77"), obs(3, 0x0d000099, "mt:~42")), emptyList(), k)
        val l = g.links.single()
        assertEquals(Kind.INFERRED, l.kind)
        assertEquals("mt:!0d000005", l.from)
        assertEquals(1, g.ambiguousRelays); assertEquals(1, g.unresolvedRelays)
    }

    @Test fun tracerouteHopsAreReportedInOrderAwayFromYou() {
        val p = ProbeResult("p", "s", me, ProbeKind.MT_TRACEROUTE, 10_000, null, null, null, "!0d000013", ProbeOutcome.HEARD, null,
            listOf(ProbeHeard("mt:!0d000002", snr = -8.0, hops = 2), ProbeHeard("mt:!0d000003", snr = 4.0, hops = 1),
                ProbeHeard("mt:!0d000013", snr = -2.0, hops = 3)), "1")
        val g = Topology.build(emptyList(), listOf(p), emptyList())
        val chain = g.links.map { it.from to it.to }.toSet()
        assertEquals(setOf(Topology.mt(me) to "mt:!0d000003", "mt:!0d000003" to "mt:!0d000002", "mt:!0d000002" to "mt:!0d000013"), chain)
        assertTrue(g.links.all { it.kind == Kind.REPORTED && "traceroute" in it.sources })
        assertEquals(4.0, g.links.first { it.to == "mt:!0d000003" }.bestSnr)
        assertEquals(3, g.hops()["mt:!0d000013"])
        // a failed traceroute adds nothing
        assertTrue(Topology.build(emptyList(), listOf(p.copy(outcome = ProbeOutcome.NONE)), emptyList()).links.isEmpty())
    }

    @Test fun tracerouteNeverBridgesAnUnknownOrMissingHop() {
        fun trace(vararg heard: ProbeHeard) = ProbeResult("p", "s", me, ProbeKind.MT_TRACEROUTE, 10_000, null, null, null, "!0d000013",
            ProbeOutcome.HEARD, null, heard.toList(), "1")
        // hop 2 can't be named: you -> 3 stays, 3 -> 13 must not be invented across the gap
        val gap = Topology.build(emptyList(), listOf(trace(ProbeHeard("mt:!0d000003", snr = 4.0, hops = 1),
            ProbeHeard("?unknown", snr = 1.0, hops = 2), ProbeHeard("mt:!0d000013", snr = -2.0, hops = 3))), emptyList())
        assertEquals(setOf(Topology.mt(me) to "mt:!0d000003"), gap.links.map { it.from to it.to }.toSet())
        assertEquals(1, gap.brokenTraceHops)
        // hop 2 missing from the report entirely: no 3 -> 13 link either
        val missing = Topology.build(emptyList(), listOf(trace(ProbeHeard("mt:!0d000003", hops = 1), ProbeHeard("mt:!0d000013", hops = 3))), emptyList())
        assertEquals(setOf(Topology.mt(me) to "mt:!0d000003"), missing.links.map { it.from to it.to }.toSet())
        // order not certain (a hop without a number, or a number twice): nothing is split into hops
        val unnumbered = Topology.build(emptyList(), listOf(trace(ProbeHeard("mt:!0d000003", hops = 1), ProbeHeard("mt:!0d000013"))), emptyList())
        assertTrue(unnumbered.links.isEmpty()); assertEquals(1, unnumbered.unorderedTraces)
        val twice = Topology.build(emptyList(), listOf(trace(ProbeHeard("mt:!0d000003", hops = 1), ProbeHeard("mt:!0d000013", hops = 1))), emptyList())
        assertTrue(twice.links.isEmpty())
    }

    @Test fun directReceptionsKeepTheirStrongestRssi() {
        val g = Topology.build(listOf(obs(1_000, 0x0d000003, "mt:!0d000003"), obs(2_000, 0x0d000003, "mt:!0d000003").copy(rssi = -82)),
            emptyList(), emptyList())
        assertEquals(-82, g.links.single().bestRssi)
    }

    @Test fun meshcoreAnswersGiveBothDirectionsAndResolveUniquePrefixes() {
        val k = listOf(known("a1b2c3d4e5f60718", "Hilltop", "meshcore"))
        val p = ProbeResult("p", "s", null, ProbeKind.MC_DISCOVER, 10_000, null, null, null, null, ProbeOutcome.HEARD, null,
            listOf(ProbeHeard("mc:a1b2", snr = 3.0, remoteSnr = -1.5), ProbeHeard("mc:ffee", snr = -9.0)), "7")
        val g = Topology.build(listOf(obs(20_000, 1, "mc:a1b2", 2.0, protocol = "meshcore")), listOf(p), k)
        val hill = "mc:a1b2c3d4e5f6"
        assertNotNull(g.links.firstOrNull { it.from == hill && it.to == "radio:meshcore" && it.kind == Kind.OBSERVED && it.count == 2 })
        assertEquals(-1.5, g.links.first { it.from == "radio:meshcore" && it.to == hill }.bestSnr)
        assertEquals("Hilltop", g.node(hill)?.name)
        // no remote SNR from the unknown repeater: only the direction you heard
        assertNull(g.links.firstOrNull { it.from == "radio:meshcore" && it.to == "mc:ffee" })
        assertEquals("Your radio", g.node("radio:meshcore")?.name)
    }

    @Test fun messageTextIsNeverUsedAndOldItemsAreLeftOut() {
        val g = Topology.build(listOf(obs(1_000, 3, "mt:!00000003", summary = "secret words"), obs(9_000, 4, "mt:!00000004")), emptyList(), emptyList(), sinceMs = 5_000)
        assertEquals(listOf("mt:!00000004"), g.links.map { it.from })
        assertTrue(g.nodes.none { (it.name ?: "").contains("secret") })
        val d = Topology.demo(1_000_000_000)
        assertTrue(d.links.map { it.kind }.toSet() == Kind.values().toSet())
        assertEquals(3, d.hops()["mt:!0d000013"])
    }
}
