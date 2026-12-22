package meshsurvey.core.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CoverageHistoryTest {
    private val grid = Grid(250.0)
    private val day = 86_400_000L
    private fun s(d: Int, lat: Double, snr: Double?) = CoverageHistory.Sample(d * day + 3_600_000, lat, -120.8, snr)
    private val a = 38.900; private val b = 38.905; private val c = 38.910   // three squares, one row apart

    @Test fun stepsThroughDaysWithNewStrongerAndWeaker() {
        val h = CoverageHistory.build(listOf(
            s(0, a, 3.0), s(0, a, 5.0), s(0, b, -4.0),
            s(2, b, 2.0), s(2, c, -9.0),            // day 1 had no survey, so it isn't a step
            s(5, a, -8.0), s(5, a, -7.0),
        ), grid) { it / day * day }
        assertEquals(3, h.days.size)
        val d0 = h.after(0)
        assertEquals(2, d0.new.size); assertEquals(2, d0.latest.size); assertTrue(d0.stronger.isEmpty() && d0.weaker.isEmpty())
        assertEquals(4.0, d0.latest[grid.key(a, -120.8)])                      // median of 3 and 5
        val d1 = h.after(1)
        assertEquals(setOf(grid.key(c, -120.8)), d1.new)
        assertEquals(setOf(grid.key(b, -120.8)), d1.stronger)                  // −4 to +2 moves up a band
        assertEquals(3, d1.latest.size); assertEquals(1, d1.revisited)
        val d2 = h.after(2)
        assertEquals(setOf(grid.key(a, -120.8)), d2.weaker)                    // +4 then −7.5
        assertEquals(3, d2.latest.size)                                         // c wasn't revisited: it keeps its value, not lost
        assertEquals(-9.0, d2.latest[grid.key(c, -120.8)])
    }

    @Test fun noValueNeverCountsAsAChange() {
        val h = CoverageHistory.build(listOf(s(0, a, 3.0), s(1, a, null)), grid) { it / day * day }
        val d1 = h.after(1)
        assertTrue(d1.stronger.isEmpty() && d1.weaker.isEmpty())
        assertEquals(null, d1.latest[grid.key(a, -120.8)])
    }
}
