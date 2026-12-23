package meshsurvey.core.planner

import meshsurvey.core.plan.Elevation
import meshsurvey.core.plan.LinkPlan
import meshsurvey.core.plan.RoutePoint
import meshsurvey.core.view3d.LocalFrame
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlannerCoreTest {
    private val lat0 = 38.9; private val lon0 = -120.8
    private val frame = LocalFrame(lat0, lon0)

    /** Flat ground at 500 m with a north-south ridge [ridgeM] high, 200 m wide, at x = 0. */
    private fun ridgeGround(ridgeM: Double) = { la: Double, lo: Double -> if (abs(frame.x(lo)) < 100) 500.0 + ridgeM else 500.0 }

    @Test fun routeStationsAreEvenAndInterpolate() {
        val pts = listOf(RoutePoint(lat0, lon0), RoutePoint(lat0, lon0 + 0.02), RoutePoint(lat0 + 0.01, lon0 + 0.02))
        val r = assertNotNull(PlannerRoute.of(pts, stepM = 50.0))
        val total = LinkPlan.distanceM(lat0, lon0, lat0, lon0 + 0.02) + LinkPlan.distanceM(lat0, lon0 + 0.02, lat0 + 0.01, lon0 + 0.02)
        assertTrue(abs(r.lengthM - total) < 1.0, "${r.lengthM} vs $total")
        assertTrue(abs(r.distM[1] - 50.0) < 1e-6)
        val mid = r.at(0.5)
        assertTrue(abs(mid.distM - total / 2) < 1e-6)
        val end = r.at(1.0)
        assertTrue(abs(end.lat - (lat0 + 0.01)) < 1e-6 && abs(end.lon - (lon0 + 0.02)) < 1e-6)
        // first leg runs east, last leg north
        assertTrue(abs(r.at(0.1).headingDeg - 90) < 1, "${r.at(0.1).headingDeg}")
        assertTrue(r.at(0.95).headingDeg < 1 || r.at(0.95).headingDeg > 359)
        assertNull(PlannerRoute.of(listOf(RoutePoint(lat0, lon0))))
        assertEquals(1, PlannerRoute.of(listOf(RoutePoint(lat0, lon0)), allowSingle = true)!!.size)
        val long = PlannerRoute.of(listOf(RoutePoint(lat0, lon0), RoutePoint(lat0, lon0 + 1.0)), stepM = 10.0, maxStations = 100)!!
        assertEquals(100, long.size)
    }

    @Test fun bandsAndScales() {
        assertEquals(Band.STRONG, Band.of(25.0)); assertEquals(Band.FAVOURABLE, Band.of(12.0)); assertEquals(Band.MARGINAL, Band.of(6.0))
        assertEquals(Band.UNRELIABLE, Band.of(1.0)); assertEquals(Band.UNLIKELY, Band.of(-3.0)); assertEquals(Band.NO_DATA, Band.of(Double.NaN))
        BandScale.entries.forEach { assertEquals(Band.entries.size, it.colours.size) }
    }

    @Test fun flatGroundFallsOffWithDistance() {
        val g = AreaGrid.sample(frame, 41, 4_000.0) { _, _ -> 500.0 }
        val fp = Propagation.fast(g, 0.0, 0.0, PlannerRadio())
        val near = fp[25, 20]; val far = fp[40, 20]
        assertTrue(near > far, "near $near far $far")
        // no edge in the way on flat ground (antennas above it): close to free space
        val dFar = g.xOf(40)
        val expect = PlannerRadio().marginDb(PlannerMath.fsplDb(dFar, 915.0))
        assertTrue(abs(far - expect) < 7.0, "far $far vs free space $expect")
        assertEquals(41 * 41, fp.knownCells)
    }

    @Test fun ridgeCastsAShadow() {
        val g = AreaGrid.sample(frame, 61, 3_000.0, ridgeGround(80.0))
        val radio = PlannerRadio()
        val fp = Propagation.fast(g, -1_500.0, 0.0, radio)
        val mid = 30
        val sameSide = fp[10, mid]           // x = -2000, on the radio's side
        val behind = fp[50, mid]             // x = +2000, behind the ridge, about as far
        assertTrue(sameSide - behind > 15, "same side $sameSide, behind $behind")
        // the strided preview agrees with the full one within a few dB away from edges
        val coarse = Propagation.fast(g, -1_500.0, 0.0, radio, stride = 2)
        assertTrue(abs(coarse[11, mid] - fp[11, mid]) < 6)
    }

    @Test fun unknownTerrainIsGrayNotGuessed() {
        val g = AreaGrid.sample(frame, 31, 2_000.0) { la, lo -> if (frame.x(lo) > 500) null else 400.0 }
        val fp = Propagation.fast(g, -1_000.0, 0.0, PlannerRadio())
        assertTrue(fp[30, 15].isNaN())
        assertTrue(!fp[5, 15].isNaN())
        val none = Propagation.fast(g, 1_500.0, 0.0, PlannerRadio())
        assertEquals(0, none.knownCells)
    }

    @Test fun detailedUsesTheTerrainModelAndKeepsTheShadow() {
        val elevation = ridgeGround(80.0)
        val g = AreaGrid.sample(frame, 31, 3_000.0, elevation)
        val fp = assertNotNull(Propagation.detailed(g, -1_500.0, 0.0, PlannerRadio(), { la, lo -> elevation(la, lo) }))
        assertTrue(fp.detailed)
        assertTrue(fp[5, 15] - fp[25, 15] > 10, "${fp[5, 15]} vs ${fp[25, 15]}")
        var cancelled = Propagation.detailed(g, -1_500.0, 0.0, PlannerRadio(), null) { true }
        assertNull(cancelled)
    }

    @Test fun repeaterLinkFindsTheControllingRidge() {
        val elevation = ridgeGround(120.0)
        val elev = Elevation { la, lo -> elevation(la, lo) }
        val t = PlannerTarget("r1", "Ridge repeater", lat0, frame.lon(2_000.0), 6.0)
        val link = RepeaterLinks.evaluate(lat0, frame.lon(-2_000.0), PlannerRadio(), t, elev, detailed = false, stepM = 20.0)
        assertTrue(link.state == LinkState.UNFAVOURABLE || link.state == LinkState.MARGINAL, "${link.state} ${link.marginDb}")
        val obs = assertNotNull(link.obstruction)
        assertTrue(abs(obs.fromRadioM - 2_000.0) < 150, "${obs.fromRadioM}")
        assertTrue(obs.deficitM > 100)
        assertTrue(link.excessLossDb > 15)
        // with the ridge gone and masts tall enough to clear the Fresnel zone, the link is favourable; at handheld height on
        // flat ground the zone dips into the earth, so it is only marginal
        val low = RepeaterLinks.evaluate(lat0, frame.lon(-2_000.0), PlannerRadio(), t, Elevation { _, _ -> 500.0 }, detailed = true)
        assertEquals(LinkState.MARGINAL, low.state)
        val open = RepeaterLinks.evaluate(lat0, frame.lon(-2_000.0), PlannerRadio(antennaM = 10.0), t.copy(heightM = 30.0), Elevation { _, _ -> 500.0 }, detailed = true)
        assertEquals(LinkState.FAVOURABLE, open.state)
        assertTrue(open.reachable)
        // the terrain-model run also says how tall the radio's antenna must be to clear 60 % of the zone over the ridge
        val det = RepeaterLinks.evaluate(lat0, frame.lon(-2_000.0), PlannerRadio(), t, elev, detailed = true, stepM = 20.0)
        val need = assertNotNull(det.minAntennaM)
        assertTrue(need > 100, "$need")
        assertNotNull(det.envelope)
        val clear = RepeaterLinks.evaluate(lat0, frame.lon(-2_000.0), PlannerRadio(antennaM = need + 5), t, elev, detailed = true, stepM = 20.0)
        assertTrue(clear.clearance.minFresnelMarginM > -2, "${clear.clearance.minFresnelMarginM}")
        // missing terrain on the path: unknown, never favourable
        val gap = RepeaterLinks.evaluate(lat0, frame.lon(-2_000.0), PlannerRadio(), t, Elevation { la, lo -> if (abs(frame.x(lo)) < 50) null else 500.0 }, false, 20.0)
        assertEquals(LinkState.UNKNOWN, gap.state)
    }

    @Test fun areaFitsOrFollows() {
        val short = PlannerRoute.of(listOf(RoutePoint(lat0, lon0), RoutePoint(lat0, lon0 + 0.03)))!!
        val s = PlannerArea.forRoute(short, 10_000.0)
        assertTrue(!s.follows && s.halfM < 10_000)
        assertNull(PlannerArea.follow(s, lat0, lon0 + 0.5))
        val long = PlannerRoute.of(listOf(RoutePoint(lat0, lon0), RoutePoint(lat0, lon0 + 0.5)))!!
        val f = PlannerArea.forRoute(long, 8_000.0)
        assertTrue(f.follows)
        assertNull(PlannerArea.follow(f, lat0, lon0 + 0.01))
        assertNotNull(PlannerArea.follow(f, lat0, lon0 + 0.09))
        assertEquals(96, PlannerArea.gridSize(20_000.0, 96))
        assertEquals(32, PlannerArea.gridSize(500.0, 96))
    }

    @Test fun contourAroundAHillAndNotIntoUnknown() {
        val n = 9
        val v = FloatArray(n * n) { k -> val i = k % n - 4; val j = k / n - 4; (10 - (i * i + j * j)).toFloat() }
        val seg = Contours.segments(v, n, 0f)
        assertTrue(seg.size >= 4 * 8 && seg.size % 4 == 0, "${seg.size}")
        // every endpoint sits about sqrt(10) from the centre
        for (k in seg.indices step 2) { val r = kotlin.math.hypot(seg[k] - 4.0, seg[k + 1] - 4.0); assertTrue(abs(r - 3.16) < 0.6, "$r") }
        v[4 * n + 7] = Float.NaN
        assertTrue(Contours.segments(v, n, 0f).size < seg.size)
        assertEquals(0, Contours.segments(FloatArray(n * n) { 5f }, n, 0f).size)
    }

    @Test fun meshFollowsTheCameraCentre() {
        val g = AreaGrid.sample(frame, 21, 2_000.0, ridgeGround(50.0))
        val o = meshsurvey.core.view3d.Orbit()
        val a = PlannerMesh.build(g, o, 800f, 600f, 0.0, 0.0)
        val b = PlannerMesh.build(g, o, 800f, 600f, 1_000.0, 0.0)
        assertTrue(a.size > 20 * 20 && b.size > 0)
        // the point the camera aims at lands in the middle of the view
        val p = assertNotNull(PlannerMesh.project(o, g, 1_000.0, 0.0, 800f, 600f, 1_000.0, 0.0, (g.min + g.max) / 2))
        assertTrue(abs(p.x - 400f) < 1f && abs(p.y - 300f) < 1f, "${p.x} ${p.y}")
    }

    @Test fun forecastSummaryFiguresAndStops() {
        fun st(d: Double, db: Double, reach: Int = if (db >= 0) 1 else 0) = RouteForecast.Station(d, lat0, lon0, 500.0, db, "r", reach)
        // 10 km route, stations every km: covered 0-3 km, gap 3-6 km, covered again with two repeaters 6-10 km
        val list = (0..10).map { k -> val d = k * 1000.0; when { k < 3 -> st(d, 8.0 + k); k < 6 -> st(d, -5.0); else -> st(d, 12.0, 2) } }
        val r = RouteForecast.summarise(list, 10_000.0)
        assertTrue(abs(r.unfavourableM - 3_000.0) < 1, "${r.unfavourableM}")
        assertTrue(abs(r.coveredShare - 0.7) < 0.01, "${r.coveredShare}")
        val gap = assertNotNull(r.longestGap)
        assertTrue(abs(gap.fromM - 2_500) < 1 && abs(gap.toM - 5_500) < 1, "$gap")
        assertEquals(1, r.multi.size)
        assertTrue(abs(r.multi[0].fromM - 5_500) < 1)
        assertEquals(1_000.0, r.untilConnected(5_000.0))
        assertNull(r.untilConnected(1_000.0))
        assertEquals(3, r.stops.size)
        assertTrue(r.stops.zipWithNext().all { (a, b) -> b.distM - a.distM >= 1_000 })
    }

    @Test fun forecastAcrossARidgeAndRouteLayers() {
        val elevation = ridgeGround(150.0)
        val elev = Elevation { la, lo -> elevation(la, lo) }
        val route = PlannerRoute.of(listOf(RoutePoint(lat0, frame.lon(-2_500.0)), RoutePoint(lat0, frame.lon(2_500.0))))!!
        val t = PlannerTarget("r1", "West repeater", lat0 + 0.01, frame.lon(-2_000.0), 10.0)
        // a weak radio (0 dBm into a -110 dBm receiver), so the ridge decides; LoRa at full power would get over it
        val weak = PlannerRadio(txPowerDbm = 0.0, sensitivityDbm = -110.0)
        val r = assertNotNull(RouteForecast.run(route, weak, listOf(t), elev, maxStations = 40))
        // the west half sees the repeater, the far side of the ridge does not
        assertTrue(r.stations.first().bestDb > r.stations.last().bestDb + 10, "${r.stations.first().bestDb} ${r.stations.last().bestDb}")
        assertTrue(r.unfavourableM > 500, "${r.unfavourableM}")
        val g = AreaGrid.sample(frame, 41, 3_000.0, elevation)
        val layers = assertNotNull(RouteLayers.run(g, route, PlannerRadio(), samples = 12))
        assertTrue(layers.stations >= 10)
        val sumBrief = (0 until 41 * 41).count { layers.colour(RouteLayers.Kind.BRIEF, it % 41, it / 41, BandScale.CLASSIC) != null }
        val sumAll = (0 until 41 * 41).count { layers.colour(RouteLayers.Kind.COMBINED, it % 41, it / 41, BandScale.CLASSIC) != null }
        assertTrue(sumAll > sumBrief && sumAll > 0)
        assertNull(RouteLayers.run(g, route, PlannerRadio(), samples = 12) { true })
    }

    @Test fun ridgeOptimiserPrefersTheSummit() {
        // one round hill 300 m high at the centre
        val hill = { la: Double, lo: Double -> val x = frame.x(lo); val y = frame.y(la); 500.0 + 300.0 * kotlin.math.exp(-(x * x + y * y) / (2 * 600.0 * 600.0)) }
        val g = AreaGrid.sample(frame, 41, 4_000.0, hill)
        val line = listOf(RoutePoint(lat0, frame.lon(-3_000.0)), RoutePoint(lat0, frame.lon(3_000.0)))
        val spots = RidgeOptimizer.alongLine(g, line, 250.0)
        assertTrue(spots.size in 20..30, "${spots.size}")
        val existing = listOf(PlannerTarget("e", "Existing", lat0 + 0.03, lon0, 10.0))
        val ranked = assertNotNull(RidgeOptimizer.run(g, spots, PlannerRadio(antennaM = 6.0), existing, emptyList(), Elevation { la, lo -> hill(la, lo) }))
        val top = ranked.first()
        assertTrue(abs(frame.x(top.lon)) < 600, "best at ${frame.x(top.lon)}")
        assertTrue(top.score >= ranked.last().score && top.score <= 1.0001)
        assertTrue(top.horizonDeg <= ranked.last().horizonDeg + 1e-9)
        // area candidates stay inside the ring
        val ring = listOf(RoutePoint(frame.lat(-1_000.0), frame.lon(-1_000.0)), RoutePoint(frame.lat(-1_000.0), frame.lon(1_000.0)),
            RoutePoint(frame.lat(1_000.0), frame.lon(1_000.0)), RoutePoint(frame.lat(1_000.0), frame.lon(-1_000.0)))
        val inside = RidgeOptimizer.insideArea(g, ring, 50)
        assertTrue(inside.isNotEmpty() && inside.size <= 50)
        assertTrue(inside.all { (la, lo) -> abs(frame.x(lo)) <= 1_000 && abs(frame.y(la)) <= 1_000 })
        assertNull(RidgeOptimizer.run(g, spots, PlannerRadio(), existing, emptyList(), Elevation { _, _ -> 500.0 }) { true })
    }

    private fun obs(lat: Double, lon: Double, rssi: Int, snr: Double = 5.0, hops: Int = 0) = meshsurvey.core.model.Observation(
        sessionId = "s", receiverNode = 1, rxMs = 1, nodeRxTime = null, lat = lat, lon = lon, accuracyM = 5.0, fixAgeMs = 0, rssi = rssi, snr = snr,
        packetId = 1, fromNode = 2, toNode = 3, channel = 0, portnum = 3, type = meshsurvey.core.model.PacketType.POSITION,
        status = meshsurvey.core.model.RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = hops, relayByte = null, payloadLen = 20,
        preset = "LONG_FAST", region = "US", frequencyMhz = null, summary = null, source = meshsurvey.core.model.Source.LOCAL_RF)

    @Test fun measuredAgainstPredictedAndCalibration() {
        val g = AreaGrid.sample(frame, 21, 2_000.0, ridgeGround(120.0))
        val radio = PlannerRadio()
        val fp = Propagation.fast(g, -1_500.0, 0.0, radio)
        fun predDbm(i: Int, j: Int) = fp[i, j] + radio.sensitivityDbm
        // squares on the radio's side measured 10 dB weaker than predicted; one square behind the ridge heard anyway
        val weakObs = (2..6).flatMap { i -> listOf(8, 10, 12).map { j -> obs(frame.lat(g.yOf(j)), frame.lon(g.xOf(i)), (predDbm(i, j) - 10).toInt()) } }
        val behind = (18 until 21).firstOrNull { fp[it, 10] < 0 }
        val extra = if (behind != null) listOf(obs(frame.lat(g.yOf(10)), frame.lon(g.xOf(behind)), -120)) else emptyList()
        val relayed = listOf(obs(lat0, lon0, -90, hops = 2), obs(lat0, lon0, -90, snr = -9.0))
        val r = MeasuredVsPredicted.run(g, fp, radio, weakObs + extra + relayed, emptyList())
        assertEquals(1, r.relayed); assertEquals(1, r.nearNoise)
        assertTrue(r.count(MeasuredVsPredicted.Kind.WEAKER) >= 12, "${r.count(MeasuredVsPredicted.Kind.WEAKER)}")
        if (behind != null) assertEquals(1, r.count(MeasuredVsPredicted.Kind.HEARD_DESPITE_OBSTRUCTION))
        val off = assertNotNull(r.offsetDb())
        assertTrue(abs(off + 10) < 1.5, "$off")
        assertTrue(r.count(MeasuredVsPredicted.Kind.NEEDS_DATA) >= 0)
        // calibration shifts every predicted margin by the offset
        val cal = Propagation.fast(g, -1_500.0, 0.0, radio.copy(calibrationDb = off))
        assertTrue(abs((cal[4, 10] - fp[4, 10]) - off) < 0.01)
    }

    @Test fun profilesDriveTheRadioAndSurviveJson() {
        val hp = RadioProfiles.builtIn.first { it.id == "high-power" }
        val r = hp.toward()
        assertEquals(30.0, r.txPowerDbm); assertEquals(10.0, r.antennaM)
        assertEquals(RadioProfile.HANDHELD.receiverLimitDbm, r.sensitivityDbm)
        // SF7 hears less far than SF11
        val sf7 = RadioProfiles.builtIn.first { it.id == "mt-short-fast" }
        assertTrue(sf7.receiverLimitDbm > RadioProfile.HANDHELD.receiverLimitDbm + 8)
        // two-way: the weaker direction decides (the handheld's 22 dBm back to the 30 dBm node)
        assertTrue(hp.twoWayMarginDb(RadioProfile.HANDHELD, 120.0) < hp.toward().marginDb(120.0))
        val mine = RadioProfile("nb-1", "My solar build", "meshcore", 22.0, 6.0, 1.2, 915.0, 62.5, 8, null, 6.0, 5.0, 189.0, "node-builder")
        assertEquals(listOf(mine, hp), listOf(mine, hp).map { RadioProfiles.fromJson(RadioProfiles.toJson(it)) })
        assertEquals(null, RadioProfiles.fromJson(kotlinx.serialization.json.buildJsonObject { put("id", kotlinx.serialization.json.JsonPrimitive("x")); put("tx", kotlinx.serialization.json.JsonPrimitive(99)) }))   // out of range: skipped
    }

    @Test fun networkPlanOverlapCostAndProtocolSeparation() {
        val g = AreaGrid.sample(frame, 31, 4_000.0) { _, _ -> 500.0 }
        val elev = Elevation { _, _ -> 500.0 }
        val rep = RadioProfiles.builtIn.first { it.id == "solar-repeater" }
        val mt = rep.copy(protocol = "meshtastic", costUsd = 150.0)
        val mc = rep.copy(protocol = "meshcore")
        val nodes = listOf(
            NetworkPlan.Node("a", "A", lat0, frame.lon(-1_000.0), mt),
            NetworkPlan.Node("b", "B", lat0, frame.lon(1_000.0), mt),
            NetworkPlan.Node("c", "C", frame.lat(1_500.0), lon0, mc, proposed = false))
        val s = NetworkPlan.Scenario("s1", "Ridge plan", nodes)
        val r = assertNotNull(NetworkPlan.run(g, s, elev))
        assertTrue(r.redundantKm2 > 0 && r.redundantKm2 <= r.coveredKm2)
        assertEquals(300.0, r.costUsd); assertEquals(0, r.uncosted)
        // A and B (same protocol) are linked; C (another protocol) is never linked to them
        assertTrue(r.links.any { setOf(it.a, it.b) == setOf("a", "b") })
        assertTrue(r.links.none { it.a == "c" || it.b == "c" })
        assertEquals(1, r.groups["meshtastic"]!!.size); assertEquals(1, r.groups["meshcore"]!!.size)
        val (all, less) = assertNotNull(NetworkPlan.withoutNode(g, s, "a", elev))
        assertTrue(all >= less)
        val back = NetworkPlan.decode(NetworkPlan.encode(listOf(s)))
        assertEquals(listOf(s), back)
    }

    @Test fun treesStandOnLandOnlyInTheQuickModelAndLinks() {
        val water = AreaGrid.sample(frame, 31, 3_000.0) { _, _ -> 0.0 }
        val bare = Propagation.fast(water, 0.0, 0.0, PlannerRadio())
        val trees = Propagation.fast(water, 0.0, 0.0, PlannerRadio(clutterM = 10.0))
        assertEquals(bare[30, 15], trees[30, 15])                 // no "trees" on open water
        val land = AreaGrid.sample(frame, 31, 3_000.0) { _, _ -> 2.0 }
        assertTrue(Propagation.fast(land, 0.0, 0.0, PlannerRadio(clutterM = 10.0))[30, 15] < Propagation.fast(land, 0.0, 0.0, PlannerRadio())[30, 15])
        // Across water the link's clearance verdict and its envelope agree (both leave the water bare).
        val t = PlannerTarget("r", "Far shore", lat0, frame.lon(3_000.0), 6.0)
        val elev = Elevation { _, lo -> val x = frame.x(lo); if (x < -2_990 || x > 2_990) 5.0 else 0.0 }
        val l = RepeaterLinks.evaluate(lat0, frame.lon(-3_000.0), PlannerRadio(antennaM = 2.0, clutterM = 10.0), t, elev, detailed = true)
        val env = assertNotNull(l.envelope)
        assertTrue(abs(env.minClearM - l.clearance.minClearanceM) < 0.5, "envelope ${env.minClearM} vs clearance ${l.clearance.minClearanceM}")
        assertTrue(env.minClearM > 0)
        assertTrue(l.minAntennaM!! < 30, "${l.minAntennaM}")
    }

    @Test fun realGroundUnderTheRadioLiftsTheQuickModel() {
        val g = AreaGrid.sample(frame, 61, 3_000.0, ridgeGround(80.0))
        val radio = PlannerRadio()
        val grid = Propagation.fast(g, -1_500.0, 0.0, radio)
        assertEquals(grid[50, 30], Propagation.fast(g, -1_500.0, 0.0, radio, txGroundM = g.at(-1_500.0, 0.0))[50, 30])
        // a summit the coarse grid smooths away: the antenna really stands 100 m higher and clears the ridge
        val summit = Propagation.fast(g, -1_500.0, 0.0, radio, txGroundM = 600.0)
        assertTrue(summit[50, 30] - grid[50, 30] > 10, "summit ${summit[50, 30]} grid ${grid[50, 30]}")
    }

    @Test fun standingNextToTheRepeaterIsFavourable() {
        val t = PlannerTarget("r", "Here", lat0, lon0, 6.0)
        val l = RepeaterLinks.evaluate(lat0, frame.lon(5.0), PlannerRadio(), t, Elevation { _, _ -> null }, detailed = false)
        assertEquals(LinkState.FAVOURABLE, l.state)
        assertTrue(l.reachable && l.marginDb.isFinite() && l.marginDb > 50, "${l.marginDb}")
    }

    @Test fun routeAcrossTheAntimeridianStaysNearIt() {
        val r = assertNotNull(PlannerRoute.of(listOf(RoutePoint(-17.0, 179.99), RoutePoint(-17.0, -179.99)), stepM = 50.0))
        for (f in listOf(0.0, 0.25, 0.5, 0.75, 1.0)) {
            val lo = r.at(f).lon
            assertTrue(abs(lo) > 179.98 && abs(lo) <= 180.0, "f $f lon $lo")
        }
    }
}
