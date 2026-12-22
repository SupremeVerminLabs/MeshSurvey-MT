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
}
