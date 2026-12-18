package meshsurvey.core

import meshsurvey.core.analysis.PositionScatter
import meshsurvey.core.plan.RouteAudit
import meshsurvey.core.plan.RouteAudit.Availability
import meshsurvey.core.plan.RoutePoint
import meshsurvey.core.util.Geo
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RouteAuditTest {
    private fun done(o: RouteAudit.Outcome) = assertIs<RouteAudit.Outcome.Done>(o).audit

    @Test
    fun aMissingTileBecomesOneGapAtTheRightDistance() {
        val route = listOf(RoutePoint(38.9, -120.95), RoutePoint(38.9, -120.70))
        val z = 12
        val seen = HashSet<RouteAudit.Tile>()
        val a = done(RouteAudit.check(route, z) { t -> seen += t; if (t.x == 672) Availability.MISSING else Availability.LOCAL })
        val length = Geo.distanceM(38.9, -120.95, 38.9, -120.70)
        assertTrue(abs(a.total - length) < length * 0.002, "total ${a.total} vs $length")
        assertTrue(abs(a.distance(Availability.LOCAL) + a.distance(Availability.MISSING) - a.total) < 1e-6)
        assertEquals(1, a.gaps.size, "${a.gaps}")
        val g = a.gaps.single()
        assertEquals(Availability.MISSING, g.state)
        val (lat, lon) = RouteAudit.latLon(g.mid, z)
        assertTrue(abs(lat - 38.9) < 0.01, "gap midpoint latitude $lat")
        assertEquals(672, ((lon + 180) / 360 * (1 shl z)).toInt(), "the midpoint sits in the missing tile")
        assertTrue(seen.all { it.zoom == z && it.y == seen.first().y }, "a route along one latitude stays in one tile row")
        println("ROUTE-AUDIT: ${route.size}-point route, ${seen.size} tiles at z$z, one missing tile gives one gap from " +
            "${g.start.toInt()} to ${g.end.toInt()} m of ${a.total.toInt()} m")
    }

    @Test
    fun aLookupThatFailsIsUnknownNotSaved() {
        val a = done(RouteAudit.check(listOf(RoutePoint(10.0, 10.0), RoutePoint(10.05, 10.2)), 13) { t ->
            if (t.x % 3 == 0) error("disk read failed") else Availability.LOCAL
        })
        assertTrue(a.distance(Availability.UNKNOWN) > 0)
        assertEquals(0.0, a.distance(Availability.MISSING))
        assertTrue(a.gaps.all { it.state == Availability.UNKNOWN })
    }

    @Test
    fun theDateLineIsCrossedTheShortWay() {
        val a = done(RouteAudit.check(listOf(RoutePoint(-17.0, 179.9), RoutePoint(-17.0, -179.9)), 6) { Availability.LOCAL })
        assertTrue(a.total in 20_000.0..23_000.0, "about 21 km, not most of the world: ${a.total}")
        val far = done(RouteAudit.check(listOf(RoutePoint(-17.0, 179.0), RoutePoint(-17.0, -179.0)), 4) { t ->
            if (t.x == 0) Availability.MISSING else Availability.LOCAL })
        assertTrue(far.distance(Availability.MISSING) > 0 && far.distance(Availability.LOCAL) > 0, "both sides of the line are looked up")
        println("ROUTE-AUDIT: a leg across the date line measures ${a.total.toInt()} m and looks up tiles on both sides")
    }

    @Test
    fun emptyOutsideAndTooBigRoutesSayWhy() {
        assertEquals(RouteAudit.Outcome.Empty, RouteAudit.check(emptyList(), 12) { Availability.LOCAL })
        assertEquals(RouteAudit.Outcome.Empty, RouteAudit.check(listOf(RoutePoint(1.0, 1.0)), 12) { Availability.LOCAL })
        assertEquals(RouteAudit.Outcome.Empty, RouteAudit.check(listOf(RoutePoint(1.0, 1.0), RoutePoint(1.0, 1.0)), 12) { Availability.LOCAL })
        assertIs<RouteAudit.Outcome.Refused>(RouteAudit.check(listOf(RoutePoint(86.0, 0.0), RoutePoint(80.0, 0.0)), 5) { Availability.LOCAL })
        val big = RouteAudit.check(listOf(RoutePoint(0.0, -60.0), RoutePoint(0.0, 60.0)), 16, maxPieces = 500) { Availability.LOCAL }
        assertIs<RouteAudit.Outcome.Refused>(big)
        assertTrue("lower zoom" in big.reason)
        println("ROUTE-AUDIT: an empty route is not assessed; outside the map and over the size limit are refused with a reason")
    }

    @Test
    fun touchingGapsOfOneKindJoinAndKindsStaySeparate() {
        val a = done(RouteAudit.check(listOf(RoutePoint(45.0, 7.0), RoutePoint(45.0, 7.6)), 12) { t ->
            when (t.x % 6) { 0, 1 -> Availability.MISSING; 2 -> Availability.UNKNOWN; else -> Availability.LOCAL }
        })
        a.gaps.zipWithNext().forEach { (p, q) -> assertTrue(p.end < q.start || p.state != q.state, "$p then $q") }
        assertTrue(a.gaps.any { it.state == Availability.MISSING } && a.gaps.any { it.state == Availability.UNKNOWN })
    }
}

class PositionScatterTest {
    private val origin = PositionScatter.Point(38.9, -120.8)
    private fun at(dE: Double, dN: Double, ms: Long, acc: Double? = null): PositionScatter.Sample {
        val m = kotlin.math.PI * 6_371_008.8 / 180
        return PositionScatter.Sample(PositionScatter.Point(origin.lat + dN / m, origin.lon + dE / (m * kotlin.math.cos(origin.lat * kotlin.math.PI / 180))), ms, acc)
    }

    @Test
    fun aStandingSourceShowsItsScatterAndOffset() {
        val pts = listOf(at(3.0, 1.0, 1_000), at(5.0, 1.0, 2_000), at(4.0, 3.0, 3_000), at(4.0, -1.0, 4_000), at(4.0, 1.0, 5_000, 4.5))
        val t = PositionScatter.scatter(origin, pts, nowMs = 5_500, seconds = 10)
        assertEquals(5, t.fixes.size)
        assertTrue(abs(t.offsetM!! - kotlin.math.hypot(4.0, 1.0)) < 0.05, "offset ${t.offsetM}")
        assertTrue(abs(t.rms!! - kotlin.math.sqrt((1 + 1 + 4 + 4 + 0) / 5.0)) < 0.05, "rms ${t.rms}")
        assertEquals(500L, t.ageMs)
        assertEquals(4.5, t.accuracyM)
        assertTrue(!t.looksLikeMovement)
        println("POSITION: five fixes around (4 m E, 1 m N): offset ${(t.offsetM!! * 10).toInt() / 10.0} m, RMS ${(t.rms!! * 100).toInt() / 100.0} m about their own centre")
    }

    @Test
    fun oldDuplicateAndMovingFixesAreHandled() {
        val pts = listOf(at(0.0, 0.0, 1_000), at(1.0, 0.0, 1_000), at(200.0, 0.0, 50_000), at(0.0, 0.0, 59_000))
        val t = PositionScatter.scatter(origin, pts, nowMs = 60_000, seconds = 30)
        assertEquals(2, t.fixes.size, "the fixes from a minute ago are outside a 30 s window")
        assertTrue(t.looksLikeMovement, "200 m apart is movement, not scatter")
        val none = PositionScatter.scatter(origin, pts, nowMs = 200_000, seconds = 10)
        assertEquals(null, none.ageMs); assertEquals(null, none.rms); assertEquals(null, none.accuracyM)
        var h = emptyList<PositionScatter.Sample>()
        repeat(1_000) { h = PositionScatter.bounded(h, at(0.0, 0.0, it.toLong()), max = 900) }
        h = PositionScatter.bounded(h, at(9.0, 9.0, 999))
        assertEquals(900, h.size); assertEquals(100L, h.first().atMs); assertEquals(origin.lat, h.last().point.lat, 1e-9)
        assertEquals(10.0, PositionScatter.ringStep(30.0)); assertEquals(1.0, PositionScatter.ringStep(2.0)); assertEquals(50.0, PositionScatter.ringStep(170.0))
        println("POSITION: old fixes leave the window, repeated timestamps count once, history keeps the newest 900, rings step 1-2-5")
    }
}
