package meshsurvey.core.toolkit

import meshsurvey.core.toolkit.LinkCues.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LinkCuesTest {
    private fun r(ready: Boolean, wanted: Boolean = true) = listOf(LinkCues.Radio("a", "Truck", ready, wanted))

    @Test fun firstConnectAndShortDropAreQuietLongDropCuesOnceThenBack() {
        val w = LinkCues.Watcher()
        assertTrue(w.update(0, r(false)).isEmpty())          // still connecting
        assertTrue(w.update(1_000, r(true)).isEmpty())       // first connection: no cue
        assertTrue(w.update(2_000, r(false)).isEmpty())
        assertTrue(w.update(4_000, r(true)).isEmpty())       // 2 s hiccup: no cue
        assertTrue(w.update(5_000, r(false)).isEmpty())
        assertEquals(listOf(LinkCues.Cue(Kind.LOST, "Truck")), w.update(10_000, r(false)))
        assertTrue(w.update(20_000, r(false)).isEmpty())     // once per drop
        assertEquals(listOf(LinkCues.Cue(Kind.BACK, "Truck")), w.update(21_000, r(true)))
    }

    @Test fun disconnectingYourselfIsQuiet() {
        val w = LinkCues.Watcher()
        w.update(0, r(true))
        assertTrue(w.update(1_000, r(false, wanted = false)).isEmpty())
        assertTrue(w.update(60_000, r(false, wanted = false)).isEmpty())
        assertTrue(w.update(61_000, r(true)).isEmpty())       // a fresh connection, not a recovery
    }

    @Test fun flappingLinkWaitsForTheGap() {
        val w = LinkCues.Watcher(lostAfterMs = 5_000, minGapMs = 60_000)
        w.update(0, r(true)); w.update(1_000, r(false))
        assertEquals(Kind.LOST, w.update(6_000, r(false)).single().kind)
        assertEquals(Kind.BACK, w.update(7_000, r(true)).single().kind)
        w.update(8_000, r(false))
        assertTrue(w.update(20_000, r(false)).isEmpty())     // second drop inside the minute
        assertEquals(Kind.LOST, w.update(66_000, r(false)).single().kind)
    }
}
