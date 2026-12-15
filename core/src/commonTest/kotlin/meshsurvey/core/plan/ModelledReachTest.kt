package meshsurvey.core.plan

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ModelledReachTest {
    private val lat0 = 37.0; private val lon0 = -122.0
    private fun east(lon: Double) = (lon - lon0) * 111_320.0 * cos(lat0 * PI / 180)
    private val req = SiteFinder.SiteRequest(lat0, lon0, searchRadiusM = 3_000.0, studyRadiusM = 4_000.0, cellM = 100.0)
    private val ridge = Elevation { _, lo -> val e = east(lo); if (abs(e - 1_600) <= 40) 120.0 else 0.0 }

    @Test fun ridgeSiteAddsModelledReachBehindTheRidge() {
        val r = assertNotNull(SiteFinder.run(req, ridge))
        val k = assertNotNull(LinkCheck.rank(r, ridge, LinkCheck.Request(reserveDb = 10.0)))
        assertTrue(k.passing.isNotEmpty())
        val m = assertNotNull(ModelledReach.run(r, ridge, k))
        assertEquals(k.passing.size, m.sites.size)
        assertTrue(m.sites.first().addedM2 > 0, "adds ${m.sites.first().addedM2}")
        assertTrue(m.baselineM2 > 0 && m.baselineM2 <= m.sampledM2)
        // sorted by added modelled reach
        assertTrue(m.sites.zipWithNext().all { (a, b) -> a.addedM2 >= b.addedM2 })
    }

    @Test fun anImpossibleReserveReachesNothingAndAnyReserveKeepsTheSameMask() {
        val r = assertNotNull(SiteFinder.run(req, ridge))
        val k = assertNotNull(LinkCheck.rank(r, ridge, LinkCheck.Request(reserveDb = 10.0)))
        val hard = LinkCheck.Ranking(k.passing, k.notPassing, k.backfilled, k.request.copy(reserveDb = 500.0))
        val m = assertNotNull(ModelledReach.run(r, ridge, hard))
        assertEquals(0.0, m.baselineM2)
        assertTrue(m.sites.all { it.addedM2 == 0.0 && it.sharedM2 == 0.0 && it.oneWayM2 == 0.0 })
        val easy = assertNotNull(ModelledReach.run(r, ridge, k))
        assertEquals(easy.sampledM2, m.sampledM2)
    }

    @Test fun scoreUsesOneMaskAndCountsOneWayApart() {
        val r = assertNotNull(SiteFinder.run(req, ridge))
        val k = assertNotNull(LinkCheck.rank(r, ridge, LinkCheck.Request()))
        val c = k.passing.first()
        //            cell:      0      1      2      3
        val base = ModelledReach.Cast(booleanArrayOf(true, false, false, false), BooleanArray(4), booleanArrayOf(true, true, true, true))
        val site = ModelledReach.Cast(booleanArrayOf(true, true, false, true), booleanArrayOf(false, false, true, false), booleanArrayOf(true, true, true, false))
        val s = ModelledReach.score(r, 2, base, listOf(c to site), k.request)
        val area = r.grid.cellAreaM2 * 4
        val one = s.sites.single()
        assertEquals(area, one.addedM2)      // cell 1 (cell 3 unknown for the site: out of the mask for both)
        assertEquals(area, one.sharedM2)     // cell 0
        assertEquals(area, one.oneWayM2)     // cell 2
        assertEquals(area, s.baselineM2); assertEquals(3 * area, s.sampledM2); assertEquals(area, s.excludedM2)
    }
}
