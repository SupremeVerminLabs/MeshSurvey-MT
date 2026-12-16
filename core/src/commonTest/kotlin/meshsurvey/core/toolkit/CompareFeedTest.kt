package meshsurvey.core.toolkit

import meshsurvey.core.analysis.DualPoint
import meshsurvey.core.analysis.PairClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompareFeedTest {
    private fun p(ms: Long, cls: PairClass, a: Double?, b: Double?) = DualPoint(ms, cls, 1L, null, null, a, b, 0)

    @Test fun countsScoreAndEdgeOnlyFromCountedPackets() {
        val pts = listOf(
            p(1, PairClass.BOTH, 5.0, 3.0), p(2, PairClass.BOTH, 7.0, 4.0), p(3, PairClass.MOBILE_ONLY, 2.0, null),
            p(4, PairClass.OTHER_UNAVAILABLE, 9.0, null), p(5, PairClass.BOTH, 6.0, 5.0), p(6, PairClass.REFERENCE_ONLY, null, -3.0),
            p(7, PairClass.MOBILE_ONLY, 1.0, null),
        )
        val l = CompareFeed.from(pts)
        assertEquals(3, l.both); assertEquals(2, l.aOnly); assertEquals(1, l.bOnly); assertEquals(1, l.scoreA)
        assertEquals(6, l.events.size, "the left-out packet is not drawn")
        assertEquals(2.0, l.snrEdgeDb!!, 1e-9)     // (2 + 3 + 1) / 3
        assertEquals(3, l.matched)
        assertEquals(7L, l.lastA); assertEquals(6L, l.lastB)
    }

    @Test fun leftOutPacketsAreShownButNeverScored() {
        val counted = listOf(p(1, PairClass.BOTH, 5.0, 3.0), p(3, PairClass.MOBILE_ONLY, 2.0, null))
        val left = CompareFeed.leftOutEvents(listOf(
            DualPoint(2, PairClass.RELAYED, 9L, null, null, null, -4.0, 0, heardA = false, heardB = true)))
        val all = CompareFeed.merge(CompareFeed.events(counted), left)
        assertEquals(3, all.size)
        val l = CompareFeed.of(all)
        assertEquals(1, l.both); assertEquals(1, l.aOnly); assertEquals(0, l.bOnly); assertEquals(1, l.leftOut)
        assertEquals(2, l.events.size, "only scored packets feed the history")
        assertTrue(CompareFeed.Mode.AUTO.matches(left.single())); assertFalse(CompareFeed.Mode.A_ONLY.matches(left.single()))
        assertTrue(CompareFeed.sentence(CompareFeed.Shown(2, left.single()), CompareFeed.Mode.AUTO).contains("left out of the score"))
    }

    @Test fun radioAIsTheMobileReceiver() {
        val e = CompareFeed.events(listOf(p(1, PairClass.MOBILE_ONLY, 4.0, null), p(2, PairClass.REFERENCE_ONLY, null, 1.0)))
        assertTrue(e[0].a && !e[0].b, "mobile-only is a packet only radio A heard")
        assertTrue(!e[1].a && e[1].b)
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

    @Test
    fun buttonsPickTheNewestPacketOfTheirKindAndNumberItFromTheStart() {
        val counted = listOf(
            CompareFeed.Event(1_000, true, true, 4.5, -2.0, -98, -105),
            CompareFeed.Event(2_000, true, false, 1.0, null, -101, null),
            CompareFeed.Event(4_000, true, true, 3.0, 3.0, -99, -99),
        )
        val sent = CompareFeed.sent('A', 0x55L, listOf(
            CompareFeed.Heard(3_000, 0x55L, 8.0, -82, hops = 0),
            CompareFeed.Heard(3_500, 0x55L, 2.0, -110, hops = 1),   // relayed copy: not straight from A
            CompareFeed.Heard(3_600, 0x99L, 2.0, -110, hops = 0),   // another node
        ))
        assertEquals(1, sent.size)
        val all = CompareFeed.merge(counted, sent)
        assertEquals(listOf(1_000L, 2_000L, 3_000L, 4_000L), all.map { it.ms })

        val auto = CompareFeed.pick(all, CompareFeed.Mode.AUTO)!!
        assertEquals(4, auto.seq)
        assertEquals("Both heard packet 004. Both had the same SNR.", CompareFeed.sentence(auto, CompareFeed.Mode.AUTO))

        val link = CompareFeed.pick(all, CompareFeed.Mode.A_TO_B)!!
        assertEquals(3, link.seq)
        assertEquals("Radio A sent packet 003. Radio B heard it straight from A at SNR +8.0 dB.", CompareFeed.sentence(link, CompareFeed.Mode.A_TO_B))

        val first = CompareFeed.pick(all.take(1), CompareFeed.Mode.BOTH)!!
        assertEquals("Both heard packet 001. Radio A had 6.5 dB higher SNR.", CompareFeed.sentence(first, CompareFeed.Mode.BOTH))
        assertEquals("Only Radio A heard packet 002 at SNR +1.0 dB. Radio B missed it.",
            CompareFeed.sentence(CompareFeed.pick(all, CompareFeed.Mode.A_ONLY), CompareFeed.Mode.A_ONLY))

        assertNull(CompareFeed.pick(all, CompareFeed.Mode.B_ONLY))
        assertTrue(CompareFeed.sentence(null, CompareFeed.Mode.B_TO_A).startsWith("Radio A has not heard Radio B directly"))
        // direct-link packets never change the score or the bars
        val live = CompareFeed.of(all)
        assertEquals(3, live.total); assertEquals(1, live.scoreA)
        assertEquals("-2.0", CompareFeed.db(-2.0)); assertEquals("+4.5", CompareFeed.db(4.5)); assertEquals("0.0", CompareFeed.db(0.0))
    }

    @Test
    fun demoProbesAreDirectLinkPackets() {
        val d = CompareDemo(seed = 3)
        val p = d.probe(10, 'B')
        assertEquals('B', p.sentBy); assertTrue(p.a && !p.b && p.snrA != null && p.rssiA != null)
        assertTrue(CompareFeed.Mode.B_TO_A.matches(p)); assertFalse(CompareFeed.Mode.AUTO.matches(p).not())
    }
}
