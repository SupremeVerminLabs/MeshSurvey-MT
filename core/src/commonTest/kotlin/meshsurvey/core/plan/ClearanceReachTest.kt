package meshsurvey.core.plan

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClearanceReachTest {
    private fun near(e: Double, a: Double, tol: Double = 0.01) = assertTrue(abs(e - a) <= tol, "expected $e, got $a")

    /** Spec fixture: 10 km, 915 MHz, k = 4/3, flat ground at 0 m, both antennas 20 m. */
    @Test fun specFresnelFixture() {
        near(28.62, Clearance.fresnelRadius(5000.0, 5000.0, 915.0))
        near(1.47, Clearance.earthBulge(5000.0, 5000.0))
        val flat = List(101) { 0.0 }
        val r = Clearance.analyze(flat, 10_000.0, 915.0, 20.0, 20.0)
        assertEquals(Clearance.Status.CLEAR, r.status)
        near(18.53, r.minClearanceM); near(1.36, r.minFresnelMarginM); assertEquals(50, r.worstIndex)
    }

    @Test fun ridgesAndVoids() {
        fun withMid(h: Double?) = List<Double?>(101) { if (it == 50) h else 0.0 }
        assertEquals(Clearance.Status.FRESNEL_INTRUSION, Clearance.analyze(withMid(5.0), 10_000.0, 915.0, 20.0, 20.0).status)
        assertEquals(Clearance.Status.OBSTRUCTED, Clearance.analyze(withMid(25.0), 10_000.0, 915.0, 20.0, 20.0).status)
        val v = Clearance.analyze(withMid(null), 10_000.0, 915.0, 20.0, 20.0)
        assertEquals(Clearance.Status.UNKNOWN, v.status); assertTrue(v.minClearanceM.isNaN())
    }

    /** Spec fixture: baseline {1,2,3}, summit {1,2,3,4}, ridge {3,4,5,6}, cell 6 unknown, equal areas. */
    @Test fun specReachFixture() {
        fun cells(vararg c: Int) = BooleanArray(7) { it in c }
        val base = cells(1, 2, 3); val valid = BooleanArray(7) { it != 6 }; val area = DoubleArray(7) { 1.0 }
        val summit = reach(base, cells(1, 2, 3, 4), valid, area)
        val ridge = reach(base, cells(3, 4, 5, 6), valid, area)
        assertEquals(Reach(1.0, 3.0), summit)
        assertEquals(Reach(2.0, 1.0), ridge)
        assertTrue(ridge.addedM2 > summit.addedM2)
    }
}
