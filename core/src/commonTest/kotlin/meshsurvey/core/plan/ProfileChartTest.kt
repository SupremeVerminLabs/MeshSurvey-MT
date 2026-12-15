package meshsurvey.core.plan

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProfileChartTest {
    @Test fun flatGroundRunsFromAntennaToAntenna() {
        val c = Clearance.chart(List(11) { 100.0 }, 1000.0, 915.0, 2.0, 10.0)!!
        assertEquals(11, c.distM.size)
        assertEquals(102.0, c.ray.first()); assertEquals(110.0, c.ray.last())
        assertEquals(1000.0, c.distM.last())
        // Ends sit on the ground; the middle carries the earth bulge
        assertEquals(100.0, c.ground.first())
        assertTrue(c.ground[5] > 100.0)
        // The Fresnel edge is below the ray inside the path and meets it at the ends
        assertTrue(c.fresnelLow[5] < c.ray[5]); assertEquals(c.ray.last(), c.fresnelLow.last())
        assertTrue(c.minY <= 100.0 && c.maxY >= 110.0)
    }

    @Test fun unknownGroundGivesNoChart() {
        assertNull(Clearance.chart(listOf(100.0, null, 100.0), 500.0, 915.0, 2.0, 2.0))
    }

    @Test fun thinningKeepsTheOnePeak() {
        val g = MutableList<Double?>(2001) { 100.0 }
        g[1234] = 180.0
        val c = Clearance.chart(g, 20_000.0, 915.0, 2.0, 10.0, maxPoints = 100)!!
        assertTrue(c.distM.size <= 100, "thinned to ${c.distM.size}")
        assertEquals(0.0, c.distM.first()); assertEquals(20_000.0, c.distM.last())
        assertTrue(c.worst >= 0)
        assertTrue(abs(c.distM[c.worst] - 20_000.0 * 1234 / 2000) < 1e-6, "worst at ${c.distM[c.worst]}")
        assertTrue(c.ground[c.worst] > 180.0)
        // Agrees with the clearance analysis on the same path
        val r = Clearance.analyze(g, 20_000.0, 915.0, 2.0, 10.0)
        assertEquals(r.minFresnelMarginM, c.fresnelLow[c.worst] - c.ground[c.worst], 1e-9)
    }
}
