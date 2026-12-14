package meshsurvey.core.toolkit

import meshsurvey.core.analysis.DualPoint
import meshsurvey.core.analysis.PairClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompareFeedTest {
    private fun p(ms: Long, cls: PairClass, a: Double?, b: Double?) = DualPoint(ms, cls, 1L, null, null, a, b, 0)

    @Test fun countsScoreAndEdgeOnlyFromCountedPackets() {
        val pts = listOf(
            p(1, PairClass.BOTH, 5.0, 3.0), p(2, PairClass.BOTH, 7.0, 4.0), p(3, PairClass.REFERENCE_ONLY, 2.0, null),
            p(4, PairClass.OTHER_UNAVAILABLE, 9.0, null), p(5, PairClass.BOTH, 6.0, 5.0), p(6, PairClass.MOBILE_ONLY, null, -3.0),
            p(7, PairClass.REFERENCE_ONLY, 1.0, null),
        )
        val l = CompareFeed.from(pts)
        assertEquals(3, l.both); assertEquals(2, l.aOnly); assertEquals(1, l.bOnly); assertEquals(1, l.scoreA)
        assertEquals(6, l.events.size, "the left-out packet is not drawn")
        assertEquals(2.0, l.snrEdgeDb!!, 1e-9)     // (2 + 3 + 1) / 3
        assertEquals(3, l.matched)
        assertEquals(7L, l.lastA); assertEquals(6L, l.lastB)
    }

    @Test fun edgeWaitsForThreeMatchedPacketsAndKeepsTheNewest() {
        assertNull(CompareFeed.from(listOf(p(1, PairClass.BOTH, 1.0, 0.0), p(2, PairClass.BOTH, 1.0, 0.0))).snrEdgeDb)
        val many = (1..50).map { p(it.toLong(), PairClass.BOTH, if (it > 30) 4.0 else 0.0, 0.0) }
        val l = CompareFeed.from(many, keep = 40, window = 20)
        assertEquals(40, l.events.size); assertEquals(11L, l.events.first().ms)
        assertEquals(4.0, l.snrEdgeDb!!, 1e-9, "only the newest 20 matched packets count")
    }

    @Test fun levelBarsRunFromTheDecodingLimit() {
        assertEquals(0, CompareFeed.level(null))
        assertEquals(1, CompareFeed.level(-30.0, -17.5))
        assertEquals(1, CompareFeed.level(-17.5, -17.5))
        assertEquals(10, CompareFeed.level(5.0, -17.5))
        assertEquals(10, CompareFeed.level(15.0, -17.5))
        assertTrue(CompareFeed.level(-5.0, -17.5) in 5..6)
    }

    @Test fun needleIsCentredAndBounded() {
        assertEquals(0f, CompareFeed.needle(0))
        assertEquals(0.5f, CompareFeed.needle(10))
        assertEquals(-0.5f, CompareFeed.needle(-10))
        assertTrue(CompareFeed.needle(1000) < 1f)
    }

    @Test fun demoIsRepeatableAndFavoursA() {
        val a = CompareDemo(3); val b = CompareDemo(3)
        val pa = (0 until 600).map { a.next(it * 1000L) }; val pb = (0 until 600).map { b.next(it * 1000L) }
        assertEquals(pa.map { Triple(it.cls, it.snrA, it.snrB) }, pb.map { Triple(it.cls, it.snrA, it.snrB) })
        val l = CompareFeed.from(pa)
        assertTrue(l.aOnly > l.bOnly, "A is the better antenna in the demo")
        assertTrue(l.snrEdgeDb!! > 0)
        assertEquals(pa.last().scoreA, l.scoreA, "the demo's running score agrees with the counts")
        assertTrue((0 until 100).map { a.gapMs() }.all { it in 600L..2400L })
    }
}
