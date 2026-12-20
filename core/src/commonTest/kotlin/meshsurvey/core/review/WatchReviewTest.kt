package meshsurvey.core.review

import meshsurvey.core.review.WatchReview.Connectivity
import meshsurvey.core.review.WatchReview.Outage
import meshsurvey.core.review.WatchReview.Watch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WatchReviewTest {
    private val now = 1_800_000_000_000L
    private val quiet = 30 * 60_000L

    @Test fun oneReceiverOutIsOneIncidentNotThreeSitesDown() {
        // Astra's acceptance case: seven sites, three heard only by receiver A and four by B. Receiver A is unplugged.
        val (watches, outages) = WatchReview.learnExample(now)
        val r = WatchReview.review(watches, outages, now, quiet)
        assertEquals(1, r.incidents.size)
        assertEquals("example:A", r.incidents.single().observer)
        assertEquals(3, r.incidents.single().sites.size)
        assertEquals(3, r.uncertain)
        assertEquals(0, r.confirmedDown)
        assertEquals(4, r.sites.count { it.connectivity == Connectivity.HEARD })
    }

    @Test fun aSiteHeardByAnotherWorkingReceiverIsHeardAndLastHeardStaysPerReceiver() {
        val w = listOf(Watch("s1", "Hilltop", "A", now - 2 * 3_600_000L), Watch("s1", "Hilltop", "B", now - 60_000))
        val r = WatchReview.review(w, listOf(Outage("A", now - 3 * 3_600_000L, null)), now, quiet)
        val s = r.sites.single()
        assertEquals(Connectivity.HEARD, s.connectivity)
        assertEquals(mapOf("A" to now - 2 * 3_600_000L, "B" to now - 60_000), s.lastHeard)
        assertTrue(r.incidents.isEmpty())
    }

    @Test fun quietWithWorkingReceiversIsQuietAndOnlyAReportConfirmsDown() {
        val w = listOf(Watch("s1", "Hilltop", "A", now - 2 * 3_600_000L),
            Watch("s2", "Ridge", "A", now - 2 * 3_600_000L, reportedDown = true))
        val r = WatchReview.review(w, emptyList(), now, quiet)
        assertEquals(Connectivity.QUIET, r.sites.first { it.site == "s1" }.connectivity)
        assertEquals(false, r.sites.first { it.site == "s1" }.confirmedDown)
        assertEquals(true, r.sites.first { it.site == "s2" }.confirmedDown)
        assertEquals(1, r.confirmedDown)
    }

    @Test fun anOutageThatEndedBeforeTheSiteWentQuietIsNotTheCause() {
        val w = listOf(Watch("s1", "Hilltop", "A", now - 2 * 3_600_000L))
        val r = WatchReview.review(w, listOf(Outage("A", now - 5 * 3_600_000L, now - 4 * 3_600_000L)), now, quiet)
        assertEquals(Connectivity.QUIET, r.sites.single().connectivity)
        assertTrue(r.incidents.isEmpty())
    }

    @Test fun outagesComeFromGapsBetweenLoggingWindows() {
        val m = 60_000L
        val w = listOf(now - 60 * m to now - 40 * m, now - 39 * m to now - 30 * m, now - 20 * m to now - 5 * m)
        assertEquals(listOf(Outage("A", now - 30 * m, now - 20 * m), Outage("A", now - 5 * m, null)),
            WatchReview.outagesFromWindows("A", w, now - 120 * m, now, loggingNow = false))
        assertEquals(listOf(Outage("A", now - 30 * m, now - 20 * m)),
            WatchReview.outagesFromWindows("A", w + (now - 5 * m to now), now - 120 * m, now, loggingNow = true))
        assertEquals(listOf(Outage("A", now - 120 * m, null)), WatchReview.outagesFromWindows("A", emptyList(), now - 120 * m, now, loggingNow = false))
    }
}
