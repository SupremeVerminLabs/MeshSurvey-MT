package meshsurvey.core.plan

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkPlanTest {
    private fun near(e: Double, a: Double, tol: Double) = assertTrue(abs(e - a) <= tol, "expected $e, got $a")
    // 10 km due east along the equator
    private val lon10k = 10_000.0 / (Clearance.EARTH_RADIUS_M * Math.PI / 180)
    private val a = LinkPlan.End("A", 0.0, 0.0, "typed")
    private val b = LinkPlan.End("B", 0.0, lon10k, "typed")

    @Test fun distanceAndBearing() {
        near(111_195.0, LinkPlan.distanceM(0.0, 0.0, 0.0, 1.0), 1.0)
        near(90.0, LinkPlan.bearingDeg(0.0, 0.0, 0.0, 1.0), 1e-9)
        near(0.0, LinkPlan.bearingDeg(0.0, 0.0, 1.0, 0.0), 1e-9)
        val mid = LinkPlan.pointAt(10.0, 20.0, 12.0, 24.0, 0.5)
        near(LinkPlan.distanceM(10.0, 20.0, mid.first, mid.second), LinkPlan.distanceM(mid.first, mid.second, 12.0, 24.0), 1e-3)
    }

    /** The spec fixture: 10 km, flat ground at 0 m, 20 m antennas, 915 MHz, k = 4/3. */
    @Test fun flatTenKilometres() {
        val r = LinkPlan.run(LinkPlan.Request(a, b, 20.0, 20.0, 915.0), { _, _ -> 0.0 }, stepM = 50.0)
        near(10_000.0, r.distanceM, 0.01)
        assertEquals(Clearance.Status.CLEAR, r.clearance.status)
        near(20.0 - 1.47, r.minClearM, 0.01)
        near(5_000.0, r.minClearAtM, 1.0)
        near(20.0 - 1.47 - 0.6 * 28.62, r.minMarginM, 0.02)
        assertTrue(LinkPlan.verdict(r).all { "clear" in it })
    }

    @Test fun ridgeBlocksAndTallerMastsClear() {
        val ridge = Elevation { _, lon -> if (abs(lon - lon10k * 0.3) < lon10k * 0.01) 40.0 else 0.0 }
        val r = LinkPlan.run(LinkPlan.Request(a, b, 10.0, 10.0, 915.0), ridge, stepM = 25.0)
        assertEquals(Clearance.Status.OBSTRUCTED, r.clearance.status)
        assertTrue(r.minClearM < 0)
        near(3_000.0, r.minClearAtM, 120.0)
        assertTrue(LinkPlan.verdict(r).first().startsWith("The ground blocks"))
        // Raise both antennas without reading terrain again
        val up = LinkPlan.withRequest(r, r.request.copy(heightAM = 80.0, heightBM = 80.0))
        assertTrue(up.minClearM > 0)
        assertEquals(r.profile, up.profile)
        val ro = LinkPlan.readout(up, 0.3)
        assertTrue(ro.clearM != null && ro.groundM == 40.0)
        assertNull(LinkPlan.readout(up, 0.0).clearM)
    }

    @Test fun missingTerrainIsNeverClear() {
        val holes = Elevation { _, lon -> if (lon > lon10k * 0.6 && lon < lon10k * 0.62) null else 0.0 }
        val r = LinkPlan.run(LinkPlan.Request(a, b, 50.0, 50.0, 915.0), holes, stepM = 25.0)
        assertFalse(r.complete)
        assertTrue(r.unknownPoints > 0)
        assertEquals(Clearance.Status.UNKNOWN, r.clearance.status)
        assertNull(r.chart)
        val v = LinkPlan.verdict(r)
        assertEquals(1, v.size); assertTrue(v[0].startsWith("Incomplete profile"))
        assertNull(LinkPlan.readout(r, 0.3).clearM)
    }

    @Test fun requestProblems() {
        assertTrue(LinkPlan.Request(a, a, 2.0, 2.0, 915.0).problems().any { "same place" in it })
        assertTrue(LinkPlan.Request(a, LinkPlan.End("B", 0.0, 3.0, "typed"), 2.0, 2.0, 915.0).problems().any { "200 km" in it })
        assertTrue(LinkPlan.Request(a, b, -1.0, 2.0, 915.0).problems().isNotEmpty())
        assertTrue(LinkPlan.Request(a, b, 2.0, 2.0, 915.0).problems().isEmpty())
        assertEquals(LinkPlan.MAX_POINTS, LinkPlan.pointsFor(199_000.0, 15.0))
        assertEquals("20 m", LinkPlan.distText(15.0)); assertEquals("2.7 km", LinkPlan.distText(2_740.0)); assertEquals("27 km", LinkPlan.distText(27_400.0))
    }
}
