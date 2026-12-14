package meshsurvey.core.plan

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoutePlanTest {
    private val lat0 = 37.0; private val lon0 = -122.0
    private val k = 111_320.0 * cos(lat0 * PI / 180)
    private fun east(lon: Double) = (lon - lon0) * k
    private fun lonAt(e: Double) = lon0 + e / k
    private fun latAt(n: Double) = lat0 + n / 111_320.0
    private val req = SiteFinder.SiteRequest(lat0, lon0, searchRadiusM = 3_000.0, studyRadiusM = 4_000.0, cellM = 100.0)

    /** Two narrow ridges, east and west of you; the land behind each is hidden from your spot. */
    private val twoRidges = Elevation { _, lo -> val e = east(lo); if (abs(e - 1_600) <= 40 || abs(e + 1_600) <= 40) 120.0 else 0.0 }
    /** A road running north-south behind the east ridge. */
    private val road = Route(1, "East road", listOf(RoutePoint(latAt(-3_000.0), lonAt(2_600.0)), RoutePoint(latAt(3_000.0), lonAt(2_600.0))))

    private fun scan() = assertNotNull(SiteFinder.run(req, twoRidges))

    @Test fun focusMarksOnlyCellsNearTheRoute() {
        val r = scan()
        val f = assertNotNull(RoutePlan.focus(r.grid, road, 200.0))
        val g = r.grid
        for (i in f.indices) if (f[i]) assertTrue(abs(g.east(i % g.n) - 2_600) <= 250, "cell at ${g.east(i % g.n)} m east")
        assertTrue(f.count { it } > 50)
        // a route nowhere near the study area gives no focus
        val far = Route(2, "Far", listOf(RoutePoint(38.0, -121.0), RoutePoint(38.1, -121.0)))
        assertNull(RoutePlan.focus(g, far, 200.0))
    }

    @Test fun focusPutsTheRidgeThatSeesTheRoadFirst() {
        val r = scan()
        val focus = RoutePlan.focus(r.grid, road, 200.0)
        val gains = RoutePlan.gains(r, r.baseline.visible, focus)
        assertTrue(gains.isNotEmpty())
        assertTrue(east(gains.first().site.lon) > 1_000, "first pick should be on the east ridge")
        // west-ridge sites see nothing of the road, so they are left out with a focus
        assertTrue(gains.none { east(it.site.lon) < -1_000 })
        val share = assertNotNull(RoutePlan.focusShare(r, r.baseline.visible, focus))
        assertTrue(share < 0.2, "the road is mostly hidden from you, share $share")
    }

    @Test fun choosingASiteRecountsTheOthers() {
        val r = scan()
        val first = RoutePlan.gains(r, r.baseline.visible, null).first()
        val covered = RoutePlan.choose(r.baseline.visible, first.site)
        val after = RoutePlan.gains(r, covered, null, chosen = listOf(first.site))
        assertTrue(after.none { it.site === first.site })
        // a site on the same ridge as the first pick now adds far less than it did
        val sameSide = { s: SiteFinder.Site -> (east(s.lon) > 0) == (east(first.site.lon) > 0) }
        val before = RoutePlan.gains(r, r.baseline.visible, null).filter { it.site !== first.site && sameSide(it.site) }
        before.forEach { b -> after.firstOrNull { it.site === b.site }?.let { a -> assertTrue(a.addedM2 < b.addedM2 * 0.5) } }
        // and the best remaining site is on the other ridge
        assertTrue(!sameSide(after.first().site))
    }

    @Test fun anExistingRepeaterCountsAsCovered() {
        val r = scan()
        val tower = RoutePlan.Existing("East tower", lat0, lonAt(1_600.0), 6.0)
        val c = assertNotNull(RoutePlan.cover(r, twoRidges, listOf(tower, RoutePlan.Existing("Far one", 40.0, -100.0, 6.0))))
        assertEquals(listOf("East tower"), c.cast)
        assertTrue(c.skipped.single().startsWith("Far one"))
        assertTrue(c.networkM2 > 1_000_000)
        val gains = RoutePlan.gains(r, c.covered, null)
        assertTrue(east(gains.first().site.lon) < 0, "with the east covered, the west ridge comes first")
        // with the road already covered by the tower, almost nothing is left to add along it
        val focus = RoutePlan.focus(r.grid, road, 200.0)
        assertTrue(assertNotNull(RoutePlan.focusShare(r, c.covered, focus)) > 0.8)
    }

    @Test fun anImportedRouteWorksAsACorridorToo() {
        val track = road.asTrack()
        assertTrue(track.size in 55..65, "6 km filled in about every 100 m, got ${track.size}")
        assertTrue(track.all { it.radioReady })
        val cells = meshsurvey.core.toolkit.Corridor.cells(meshsurvey.core.map.Grid(250.0), track)
        assertTrue(cells.size > 20)
    }
}
