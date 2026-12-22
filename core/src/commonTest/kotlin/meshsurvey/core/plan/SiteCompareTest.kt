package meshsurvey.core.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SiteCompareTest {
    private val hill = SiteCompare.Candidate("a", "Hill", 38.90, -120.80, 40.0)
    private val hollow = SiteCompare.Candidate("b", "Hollow", 38.90, -120.70, 40.0)
    private val rep = SiteCompare.Target("Ridge repeater", 38.95, -120.75, antennaM = 30.0)

    // Flat 500 m ground, with a 300 m ridge on the line from the hollow to the repeater.
    private val elev = Elevation { la, lo ->
        val f = LinkPlan.distanceM(hollow.lat, hollow.lon, la, lo) / LinkPlan.distanceM(hollow.lat, hollow.lon, rep.lat, rep.lon)
        val (pla, plo) = LinkPlan.pointAt(hollow.lat, hollow.lon, rep.lat, rep.lon, f.coerceIn(0.0, 1.0))
        val onHollowLine = LinkPlan.distanceM(la, lo, pla, plo) < 50
        if (onHollowLine && f in 0.45..0.55) 800.0 else 500.0
    }

    @Test fun linksAreClearBlockedOrUnknown() {
        assertEquals(SiteCompare.Link.CLEAR, SiteCompare.link(hill, rep, elev, 915.0))
        assertEquals(SiteCompare.Link.BLOCKED, SiteCompare.link(hollow, rep, elev, 915.0))
        assertEquals(SiteCompare.Link.UNKNOWN, SiteCompare.link(hill, rep, Elevation { _, _ -> null }, 915.0))
    }

    @Test fun evidenceCountsNearbyReceptionsOnly() {
        val pts = listOf(Triple(38.9001, -120.8, 4.0), Triple(38.9002, -120.8001, 8.0), Triple(38.9003, -120.8, null), Triple(38.95, -120.8, 20.0))
        val e = SiteCompare.evidence(pts, 38.90, -120.80)
        assertEquals(3, e.count); assertEquals(6.0, e.medianSnr)
        assertEquals(SiteCompare.Evidence(0, null), SiteCompare.evidence(pts, 10.0, 10.0))
    }

    @Test fun leadersIgnoreUnknownsAndKeepTies() {
        fun row(c: SiteCompare.Candidate, g: Double?) = SiteCompare.Row(c, g, emptyList(), null, true, null, null, SiteCompare.Evidence(0, null))
        val third = hill.copy(id = "c", name = "Third")
        assertEquals(setOf("a", "c"), SiteCompare.leaders(listOf(row(hill, 900.0), row(hollow, 500.0), row(third, 900.0)), { it.groundM }))
        assertEquals(setOf("b"), SiteCompare.leaders(listOf(row(hill, 900.0), row(hollow, 500.0)), { it.groundM }, higherIsBetter = false))
        assertEquals(emptySet(), SiteCompare.leaders(listOf(row(hill, 900.0), row(hollow, null)), { it.groundM }))
    }

    @Test fun bboxWrapsTheCandidates() {
        val b = SiteCompare.bbox(listOf(hill, hollow))!!
        assertEquals(true, b[0] < 38.90 && b[1] > 38.90 && b[2] < -120.80 && b[3] > -120.70)
        assertNull(SiteCompare.bbox(emptyList()))
    }
}
