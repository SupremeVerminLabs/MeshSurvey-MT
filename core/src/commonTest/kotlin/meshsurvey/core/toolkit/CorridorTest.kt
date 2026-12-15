package meshsurvey.core.toolkit

import meshsurvey.core.map.Grid
import meshsurvey.core.model.Source
import meshsurvey.core.model.TrackPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CorridorTest {
    private val grid = Grid(250.0)
    private fun tp(lat: Double, lon: Double = -122.0, ms: Long = 0, ready: Boolean = true) =
        TrackPoint(sessionId = "s", ms = ms, lat = lat, lon = lon, accuracyM = 5.0, radioReady = ready, source = Source.LOCAL_RF)

    @Test fun oneSquareEachSideOfTheRoute() {
        val c = Corridor.cells(grid, listOf(tp(37.0)))
        assertEquals(9, c.size)
        assertTrue(grid.key(37.0 + 250 / 111_320.0, -122.0) in c)          // the square north of it
        assertFalse(grid.key(37.0 + 3 * 250 / 111_320.0, -122.0) in c)     // three squares away
    }

    @Test fun gapsBetweenPointsAreFilledButLongJumpsAreNot() {
        // Two points 2 km apart: the squares between them are part of the route.
        val c = Corridor.cells(grid, listOf(tp(37.0, ms = 0), tp(37.018, ms = 1)), widthCells = 0)
        assertTrue(grid.key(37.009, -122.0) in c)
        // 20 km apart: a new start, not a gap.
        val far = Corridor.cells(grid, listOf(tp(37.0, ms = 0), tp(37.18, ms = 1)), widthCells = 0)
        assertFalse(grid.key(37.09, -122.0) in far)
        assertEquals(2, far.size)
    }

    @Test fun radioOffPointsAreNotTheRouteAndLimitKeepsOnlyInside() {
        assertTrue(Corridor.cells(grid, listOf(tp(37.0, ready = false))).isEmpty())
        val c = Corridor.cells(grid, listOf(tp(37.0)), widthCells = 0)
        val (_, t) = Corridor.limit(grid, c, emptyList(), listOf(tp(37.0), tp(37.1)))
        assertEquals(1, t.size)
        val (_, all) = Corridor.limit(grid, null, emptyList(), listOf(tp(37.0), tp(37.1)))
        assertEquals(2, all.size)
    }
}
