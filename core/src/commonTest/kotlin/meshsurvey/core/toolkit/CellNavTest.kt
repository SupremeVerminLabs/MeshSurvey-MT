package meshsurvey.core.toolkit

import meshsurvey.core.map.Grid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CellNavTest {
    private val g = Grid(250.0)
    private val lat = 37.0; private val lon = -122.0
    private val step = 250.0 / 111_320.0
    private val here = g.key(lat, lon)
    private val north2 = g.key(lat + 2 * step, lon)
    private val north5 = g.key(lat + 5 * step, lon)
    private val east1 = g.key(lat, lon + 1.3 * step)
    private val keys = listOf(here, north2, north5, east1)

    @Test fun arrowsStepToTheNearestSquareInThatDirection() {
        assertEquals(north2, CellNav.next(g, keys, here, CellNav.Dir.UP))
        assertEquals(east1, CellNav.next(g, keys, here, CellNav.Dir.RIGHT))
        assertEquals(north5, CellNav.next(g, keys, north2, CellNav.Dir.UP))
    }

    @Test fun nothingThatWayMeansStayPut() {
        assertNull(CellNav.next(g, keys, here, CellNav.Dir.DOWN))
        assertNull(CellNav.next(g, keys, here, CellNav.Dir.LEFT))
    }
}
