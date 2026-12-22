package meshsurvey.core.sky

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RidgeFinderTest {
    @Test fun signedTurnMatchesAstrasFixture() {
        assertEquals(14.0, RidgeFinder.turn(74.0, 60.0))
        assertEquals(4.0, RidgeFinder.turn(2.0, 358.0))
        assertEquals(-4.0, RidgeFinder.turn(358.0, 2.0))
        assertEquals(-180.0, RidgeFinder.turn(180.0, 0.0))
    }

    @Test fun placesTargetsByTrueBearingNearestFirstWithAges() {
        val now = 10_000_000L
        val east = RidgeFinder.Target("a", "East hill", 38.9, -120.7, positionMs = now - 360_000)
        val north = RidgeFinder.Target("b", "North ridge", 38.95, -120.8, heardMs = now - 120_000)
        val p = RidgeFinder.place(38.9, -120.8, null, listOf(east, north), 60.0, now)
        assertEquals(listOf("b", "a"), p.map { it.target.id })                 // north ridge is 5.6 km, east hill 8.7 km
        val e = p[1]
        assertTrue(abs(e.bearingDeg - 90.0) < 0.2, "${e.bearingDeg}")
        assertTrue(abs(e.turnDeg!! - 30.0) < 0.2)
        assertEquals(360L, e.positionAgeS); assertNull(e.heardAgeS); assertNull(e.elevationDeg)   // no heights: bearing rail
        assertEquals("6 min", RidgeFinder.age(360)); assertEquals("2 min", RidgeFinder.age(120))
        assertEquals("8.7 km", RidgeFinder.distance(e.distanceM)); assertEquals("640 m", RidgeFinder.distance(640.4))
        assertEquals("074° T", RidgeFinder.bearing(74.2)); assertEquals("000° T", RidgeFinder.bearing(359.8))
        assertEquals("NE", RidgeFinder.point(405)); assertNull(RidgeFinder.point(30))
    }

    @Test fun twoNearbyBearingsAcrossNorthStayDistinct() {
        val now = 0L
        val t1 = RidgeFinder.Target("x", "West of north", 38.95, -120.802)
        val t2 = RidgeFinder.Target("y", "East of north", 38.95, -120.798)
        val p = RidgeFinder.place(38.9, -120.8, null, listOf(t1, t2), 0.0, now)
        val byId = p.associateBy { it.target.id }
        assertTrue(byId.getValue("x").turnDeg!! < 0 && byId.getValue("y").turnDeg!! > 0)   // labels keep their own side and id
        assertTrue(RidgeFinder.crowded(byId.getValue("x"), byId.getValue("y")))
    }
}
