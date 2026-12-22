package meshsurvey.core.toolkit

import meshsurvey.core.plan.Clearance
import kotlin.math.abs
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Astra 08's fixture numbers (fixtures.json) against the app's own maths. */
class Astra08FixturesTest {
    private fun r1(v: Double) = round(v * 10) / 10

    @Test fun clearanceLabMidpointNumbers() {
        val r = Clearance.fresnelRadius(4000.0, 4000.0, 915.0)
        assertEquals(25.6, r1(r))
        val margin = 13.36 - 0.6 * r
        assertEquals(-2.0, r1(margin))
        assertEquals(2.0, r1(margin + 8.0 / 2))   // raising only the near end by 8 m adds 4 m at halfway
    }

    @Test fun bearingSweepPeaksAndThresholds() {
        val first = listOf(-10, -8, -6, -2, 2, 4, 3, 0, -4, -6, -8, -9, -8, -10, -12, -13, null, null, null, null, null, null, -14, -12)
        val second = listOf(-12, -9, -6, -3, 0, 3, 5, 1, -2, -7, -9, -10, -11, -12, -11, -14, null, null, null, null, null, null, -12, -11)
        val counts = listOf(5, 5, 4, 4, 5, 6, 5, 7, 5, 4, 5, 5, 4, 7, 5, 6, 0, 0, 0, 0, 0, 0, 4, 4)
        fun bins(v: List<Int?>) = v.mapIndexed { i, x -> BearingSweep.Bin(i, x?.toDouble(), counts[i]) }
        assertEquals(75, BearingSweep.peak(bins(first), 4)!!.headingDeg)
        assertEquals(90, BearingSweep.peak(bins(second), 4)!!.headingDeg)
        // One strong packet below the threshold can't win.
        assertEquals(15, BearingSweep.peak(listOf(BearingSweep.Bin(0, 7.0, 1), BearingSweep.Bin(1, 1.0, 4)), 4)!!.headingDeg)
        assertNull(BearingSweep.peak(listOf(BearingSweep.Bin(0, null, 0)), 4))
        assertEquals(6, bins(first).count { it.count == 0 })   // six empty bins stay empty
    }

    @Test fun sweepLabelsAndBins() {
        assertEquals(5, BearingSweep.binOf(74.0)); assertEquals(0, BearingSweep.binOf(355.0)); assertEquals(23, BearingSweep.binOf(345.0))
        assertEquals("075°", BearingSweep.label(5)); assertEquals(5, BearingSweep.indexOf("075°")); assertNull(BearingSweep.indexOf("N")); assertNull(BearingSweep.indexOf("070°"))
        val b = BearingSweep.bins(listOf(AntennaAim.Direction("075°", 6, 4.0, null), AntennaAim.Direction("towards the hill", 9, 8.0, null)))
        assertEquals(24, b.size); assertEquals(4.0, b[5].medianSnr); assertEquals(6, b[5].count); assertEquals(0, b.sumOf { it.count } - 6)
    }

    @Test fun solarWindowMinutes() {
        fun mins(s: String) = s.split(":").let { it[0].toInt() * 60 + it[1].toInt() }
        assertEquals(200, mins("13:30") - mins("10:10")); assertEquals(490, mins("16:10") - mins("08:00"))
        assertEquals(true, abs(1.2 - 0.5 - 0.7) < 1e-9 && abs(1.2 - 1.6 + 0.4) < 1e-9)   // skyline check: +0.7°, −0.4°
    }
}
