package meshsurvey.ui.studies

import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.plan.Clearance
import meshsurvey.core.plan.LinkPlan
import meshsurvey.core.plan.SolarPlan
import meshsurvey.core.radio.LoraParams
import meshsurvey.core.toolkit.CompareFeed
import meshsurvey.core.toolkit.NetSim
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The numbers behind the moving studies: each must come from real records or the planner's own sums, never made up. */
class StudyModelsTest {
    private fun obs(rx: Long, snr: Double?, direct: Boolean = true, from: Long = 0xabcd) =
        Observation(sessionId = "s", receiverNode = 1, rxMs = rx, nodeRxTime = null, lat = 45.0, lon = -75.0, accuracyM = 5.0, fixAgeMs = 0,
            rssi = -100, snr = snr, packetId = rx, fromNode = from, toNode = 0xffffffffL, channel = 0, portnum = 3, type = PacketType.POSITION,
            status = RxStatus.DECODED, hopStart = 3, hopLimit = if (direct) 3 else 1, hopsAway = null, relayByte = null, payloadLen = 20,
            preset = "LONG_FAST", region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF)

    @Test fun waterfallCountsOnlyDirectCopiesAndNeverSqueezesOutliersOntoTheEdge() {
        val now = 10_000_000L
        val list = listOf(
            obs(now - 1_000, 5.4),                    // newest slice, bin 5 dB
            obs(now - 5_000, 5.9),                    // same bin
            obs(now - 25_000, -7.2),                  // second-newest slice
            obs(now - 2_000, 3.0, direct = false),    // relayed: left out
            obs(now - 3_000, null),                   // no SNR
            obs(now - 4_000, 30.0),                   // outside the chart
            obs(now - Waterfall.WINDOW_MS - 1, 1.0),  // too old
            obs(now + 10, 1.0),                       // in the future
        )
        val w = Waterfall.build(list, now)
        assertEquals(45, w.slices); assertEquals(32, w.bins)
        assertEquals(3, w.counted); assertEquals(1, w.notDirect); assertEquals(1, w.noSnr); assertEquals(1, w.outOfRange)
        assertEquals(2, w.counts.last()[5 - Waterfall.MIN_DB])
        assertEquals(1, w.counts[w.slices - 2][-8 - Waterfall.MIN_DB])
        assertEquals(5, w.modeDb)
        assertEquals(0, w.counts.sumOf { it.sum() } - w.counted)
        println("STUDY waterfall: 3 direct counted, relayed/no-SNR/out-of-range each reported apart")
    }

    // a line of five repeaters 1-2-3-4-5, plus 6 hearing both 2 and 4 (a second way round 3)
    private fun node(id: Int, lon: Double, relays: Boolean = true) =
        NetSim.Node(id, "N$id", 45.0, lon, role = if (relays) NetSim.Role.REPEATER else NetSim.Role.QUIET)
    private fun link(a: Int, b: Int, m: Double = 10.0) = NetSim.Link(a, b, 2.0, 120.0, m, m, false)

    @Test fun outageFindsWhoIsCutOffAndWhoTakesAnotherWay() {
        val nodes = listOf(node(1, 0.0), node(2, 0.01), node(3, 0.02), node(4, 0.03), node(5, 0.04), node(6, 0.025), node(7, 0.05))
        // 1 hears 3 directly; 3-7 is too weak to use
        val links = listOf(link(1, 2), link(1, 3), link(2, 3), link(3, 4), link(4, 5), link(2, 6, 3.0), link(6, 4, 3.0), link(5, 7), link(3, 7, -5.0))
        val r = Outage.run(nodes, links, source = 1, hopLimit = 7, removed = 3)
        assertEquals(setOf(2, 3, 4, 5, 6, 7), r.before.keys - 1)
        assertTrue(3 !in r.after)
        assertTrue(r.cutOff.isEmpty(), "everyone is still reached the other way round: ${r.cutOff}")
        assertEquals(setOf(4, 5, 7), r.rerouted.toSet())
        assertEquals(7, r.target)
        assertEquals(listOf(1, 3, 4, 5, 7), r.pathBefore)
        assertEquals(listOf(1, 2, 6, 4, 5, 7), r.pathAfter)
        assertEquals(r.before[r.target!!], r.pathBefore.size - 1)
        assertEquals(r.after[r.target!!], r.pathAfter.size - 1)
        // the same flood the simulator reports, so the study never disagrees with the screen it sits in
        val usable = links.filter { it.margin >= 0 || it.marginAB >= 0 || it.marginBA >= 0 }
        assertEquals(NetSim.flood(nodes, usable, 1, 7, setOf(3)), r.after)

        val cut = Outage.run(nodes, links, source = 1, hopLimit = 7, removed = 5)
        assertEquals(listOf(7), cut.cutOff)
        assertEquals(7, cut.target)
        assertTrue(cut.pathAfter.isEmpty())
        println("STUDY outage: rerouted via N6 when N3 is off; N7 cut off when N5 is off")
    }

    @Test fun outagePathOnlyPassesThroughNodesThatRelay() {
        val nodes = listOf(node(1, 0.0), node(2, 0.01, relays = false), node(3, 0.02))
        val r = Outage.run(nodes, listOf(link(1, 2), link(2, 3)), 1, 5, removed = 2)
        assertTrue(3 !in r.before, "a quiet client never passes the message on")
        println("STUDY outage: quiet clients are not used as a path")
    }

    @Test fun splitSortsPacketsByWhoHeardThemAndLeavesTheRadiosOwnPacketsOff() {
        val ev = listOf(
            CompareFeed.Event(1, a = true, b = true, snrA = 1.0, snrB = 2.0),
            CompareFeed.Event(2, a = true, b = false, snrA = 1.0, snrB = null),
            CompareFeed.Event(3, a = false, b = true, snrA = null, snrB = -3.0),
            CompareFeed.Event(4, a = true, b = false, snrA = 4.0, snrB = null, sentBy = 'B'),
            CompareFeed.Event(5, a = true, b = false, snrA = 2.0, snrB = null, leftOut = meshsurvey.core.analysis.PairClass.entries.first()),
        )
        val c = Split.cells(ev)
        assertEquals(listOf(Split.Kind.BOTH, Split.Kind.A_ONLY, Split.Kind.B_ONLY, Split.Kind.LEFT_OUT), c.map { it.kind })
        assertEquals(2, Split.cells(ev, keep = 2).size)
        println("STUDY split: both / A only / B only / left out; sent-by-radio packets left off")
    }

    private val a = LinkPlan.End("A", 45.0, -75.0, "test")
    private val b = LinkPlan.End("B", 45.0, -74.95, "test")

    private fun ridge(heightB: Double, peak: Double = 60.0, gap: Boolean = false): LinkPlan.Result {
        val req = LinkPlan.Request(a, b, 5.0, heightB, 915.0)
        val ground = meshsurvey.core.plan.Elevation { _, lon ->
            if (gap && lon in -74.976..-74.974) null else 100.0 + peak * maxOf(0.0, 1 - abs(lon + 74.975) / 0.01)
        }
        return LinkPlan.run(req, ground)
    }

    @Test fun ridgeNeededHeightIsTheFirstHeightThePlannerCallsClear() {
        val r = ridge(5.0)
        assertTrue(r.minMarginM < 0, "the ridge blocks at 5 m")
        val need = assertNotNull(RidgeSweep.neededHeightB(r))
        fun margin(h: Double) = Clearance.analyze(r.profile, r.distanceM, 915.0, 5.0, h, r.request.k).minFresnelMarginM
        assertTrue(margin(need) >= 0, "clear at the needed height")
        assertTrue(margin(need - 0.2) < 0, "not clear just below it")
        val atNeed = RidgeSweep.at(r, need)
        assertTrue(atNeed.minMarginM >= -1e-6, "the planner agrees: ${atNeed.minMarginM}")
        val hs = RidgeSweep.heights(r, need)
        assertEquals(41, hs.size); assertEquals(5.0, hs.first()); assertTrue(hs.last() >= need)
        assertNull(RidgeSweep.neededHeightB(ridge(5.0, gap = true)), "unknown terrain: no answer")
        assertNull(RidgeSweep.neededHeightB(ridge(5.0, peak = 5_000.0)), "no height up to the limit clears a mountain")
        println("STUDY ridge: needs ${need} m at B, matches the planner's clearance")
    }

    private fun tp(ms: Long) = TrackPoint(sessionId = "s", ms = ms, lat = 45.0, lon = -75.0, accuracyM = 5.0, radioReady = true, source = Source.LOCAL_RF)

    @Test fun trailMarksStretchesWithNoPositionAndOnlyShowsDirectSignal() {
        val from = 0L; val to = 600_000L
        val track = listOf(10_000L, 40_000L, 70_000L, 300_000L, 330_000L, 560_000L).map { tp(it) }
        val r = Trail.build(track, listOf(obs(50_000, 4.0), obs(60_000, 2.0, direct = false), obs(400_000, -6.0)), from, to)
        assertEquals(listOf(70_000L to 300_000L, 330_000L to 560_000L), r.gaps.map { it.fromMs to it.toMs })
        assertEquals(2, r.samples.size); assertEquals(1, r.notDirect)
        assertTrue(Trail.inGap(r, 200_000)); assertFalse(Trail.inGap(r, 20_000))
        assertEquals(4.0, Trail.at(r, 100_000)?.snr)
        assertNull(Trail.at(r, 250_000), "a two-minute-old reading is not shown as current")
        assertEquals(listOf(from to to), Trail.build(emptyList(), emptyList(), from, to).gaps.map { it.fromMs to it.toMs })
        println("STUDY trail: GPS gaps marked, relayed copies left out, stale readings not shown")
    }

    @Test fun winterDayHarvestsExactlyWhatThePlannerCountsForTheDarkestMonth() {
        val i = SolarPlan.Inputs(listenMa = 12.0, txExtraMa = 120.0, sendsPerHour = 2, params = LoraParams(250.0, 11, 5),
            batteryMah = 3000.0, panelW = 2.0, worstSunH = 2.0, bestSunH = 6.0)
        val p = SolarPlan.run(i)
        val d = WinterDay.run(i.panelW, i.efficiency, i.worstSunH, p.loadWhPerDay, p.usableBatteryWh, 38.9, southern = false)
        assertFalse(d.capped)
        assertTrue(abs(d.harvestWh - p.worstHarvestWh) < 0.01 * p.worstHarvestWh, "${d.harvestWh} vs ${p.worstHarvestWh}")
        assertTrue(abs(d.loadWh - p.loadWhPerDay) < 1e-9)
        assertTrue(d.dayLengthH in 9.0..10.0, "Dec day at 38.9°N: ${d.dayLengthH}")
        assertEquals(d.harvestWh >= d.loadWh, d.keepsUp)
        assertTrue(d.points.all { it.batteryWh in 0.0..p.usableBatteryWh })
        assertTrue(d.points.all { it.panelW <= i.panelW * i.efficiency + 1e-9 })

        val assumed = WinterDay.run(2.0, 0.6, 2.0, 1.0, 10.0, null, false)
        assertTrue(assumed.latitudeAssumed); assertEquals(WinterDay.ASSUMED_LATITUDE, assumed.latitudeDeg)
        val capped = WinterDay.run(1.0, 0.6, 8.0, 1.0, 10.0, 60.0, false)
        assertTrue(capped.capped, "eight sun hours can't fit a six-hour day")
        assertTrue(capped.harvestWh < 1.0 * 0.6 * 8.0)
        val south = WinterDay.run(2.0, 0.6, 2.0, 1.0, 10.0, -33.9, true)
        assertTrue(south.dayLengthH in 9.5..10.5, "June day at 33.9°S: ${south.dayLengthH}")
        println("STUDY winter sun: harvest ${"%.2f".format(d.harvestWh)} Wh = planner ${"%.2f".format(p.worstHarvestWh)} Wh; cap and assumed latitude flagged")
    }

    @Test fun skylineTurnsTheShortWayRound() {
        assertEquals(-20.0, Skyline.turn(10.0, 350.0), 1e-9)
        assertEquals(20.0, Skyline.turn(350.0, 10.0), 1e-9)
        assertEquals(180.0, Skyline.turn(0.0, 180.0), 1e-9)
        assertEquals("Facing it", Skyline.turnText(0.3)); assertEquals("20° left", Skyline.turnText(-20.0))
        val t = Skyline.targets(45.0, -75.0, listOf("E" to (45.0 to -74.9), "N" to (45.1 to -75.0)))
        assertTrue(abs(t[0].bearingDeg - 90.0) < 0.1); assertTrue(abs(t[1].bearingDeg) < 0.1 || abs(t[1].bearingDeg - 360) < 0.1)
        assertEquals("N", Skyline.nearest(10.0, t)?.name)
        println("STUDY skyline: true bearings, shortest turn left or right")
    }
}
