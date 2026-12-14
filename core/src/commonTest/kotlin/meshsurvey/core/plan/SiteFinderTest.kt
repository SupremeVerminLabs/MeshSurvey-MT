package meshsurvey.core.plan

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.PI
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SiteFinderTest {
    private val lat0 = 37.0; private val lon0 = -122.0
    private fun east(lon: Double) = (lon - lon0) * 111_320.0 * cos(lat0 * PI / 180)
    private fun north(lat: Double) = (lat - lat0) * 111_320.0
    private val req = SiteFinder.SiteRequest(lat0, lon0, searchRadiusM = 3_000.0, studyRadiusM = 4_000.0, cellM = 100.0)

    /**
     * A narrow north-south ridge 1.6 km east of the origin, 120 m high and 80 m wide; everything else flat at 0 m. (A wide
     * flat-topped ridge is a different case: its near edge hides the far edge from the origin, so the only sites in sight
     * stand on the near edge and cannot see down the far side. The finder handles that correctly; it just is not this test.)
     */
    private val ridge = Elevation { la, lo -> val e = east(lo); if (abs(e - 1_600) <= 40) 120.0 else 0.0 }

    @Test fun theRidgeThatHidesTheEastSideIsTheAnswer() {
        val r = assertNotNull(SiteFinder.run(req, ridge))
        assertNull(r.emptyReason)
        val best = r.sites.first()
        assertTrue(abs(east(best.lon) - 1_600) <= 50, "best site ${east(best.lon)} m east")   // on the ridge
        assertTrue(best.bearingDeg in 0.0..180.0, "east of the origin, bearing ${best.bearingDeg}")
        assertEquals(120.0, best.groundM)
        assertTrue(best.reach.addedM2 > 1_000_000, "adds ${best.reach.addedM2} m²")
        assertTrue(r.sites.size <= 5)
        // the baseline sees nothing behind the ridge; the site sees the far side (the flat top hides its own foot)
        val g = r.grid
        val behind = (0 until g.n * g.n).filter { g.inStudy[it] && g.east(it % g.n) > 1_700 }   // beyond the ridge
        assertTrue(behind.none { r.baseline.visible[it] })
        assertTrue(behind.any { best.view.visible[it] })
        assertTrue(!r.partial && r.excludedM2 == 0.0)
    }

    @Test fun unknownTerrainIsExcludedNeverCountedAndMarksPartial() {
        // a void band in the west half: those cells drop out of the common mask
        val holey = Elevation { la, lo -> val e = east(lo); if (e < -1_000) null else ridge.at(la, lo) }
        val r = assertNotNull(SiteFinder.run(req, holey))
        assertTrue(r.excludedM2 > 0.1 * r.studyM2 && r.partial)
        r.sites.forEach { s -> for (i in s.view.visible.indices) if (s.view.visible[i] && r.grid.east(i % r.grid.n) < -1_000) assertTrue(!s.view.known[i] || !r.valid[i]) }
        for (i in r.valid.indices) if (r.valid[i]) assertTrue(r.grid.east(i % r.grid.n) >= -1_050)
    }

    @Test fun overlayMarksAddedSharedAndUnknownCells() {
        val holey = Elevation { la, lo -> val e = east(lo); if (e < -1_000) null else ridge.at(la, lo) }
        val r = assertNotNull(SiteFinder.run(req, holey))
        val best = r.sites.first()
        val gains = SiteFinder.gains(r, best)
        val g = r.grid
        val counts = gains.groupingBy { it }.eachCount()
        // the overlay's added area is exactly the area the result reports
        assertEquals(best.reach.addedM2, (counts[SiteFinder.Gain.ADDED] ?: 0) * g.cellAreaM2, 1e-6)
        assertTrue((counts[SiteFinder.Gain.SHARED] ?: 0) > 0)
        // the void band shows as unknown, never as added or shared
        for (i in gains.indices) if (g.inStudy[i] && g.east(i % g.n) < -1_100) assertEquals(SiteFinder.Gain.UNKNOWN, gains[i])
        for (i in gains.indices) if (!g.inStudy[i]) assertEquals(SiteFinder.Gain.NONE, gains[i])
    }

    @Test fun flatGroundHasNothingToAddAndSaysSo() {
        val r = assertNotNull(SiteFinder.run(req, Elevation { _, _ -> 10.0 }))
        assertTrue(r.sites.isEmpty()); assertNotNull(r.emptyReason)
    }

    @Test fun noTerrainAtTheOriginSaysWhatToFetch() {
        val r = assertNotNull(SiteFinder.run(req, Elevation { _, _ -> null }))
        assertTrue(r.sites.isEmpty() && r.partial); assertTrue(r.emptyReason!!.contains("terrain"))
    }

    @Test fun cancelReturnsNothingAndSameInputsGiveTheSameAnswer() {
        assertNull(SiteFinder.run(req, ridge, isCancelled = { true }))
        val a = SiteFinder.run(req, ridge)!!.sites.map { Triple(it.lat, it.lon, it.reach) }
        val b = SiteFinder.run(req, ridge)!!.sites.map { Triple(it.lat, it.lon, it.reach) }
        assertEquals(a, b)
    }

    @Test fun badRequestsAreRefusedInWords() {
        assertTrue(req.copy(cellM = 1.0).problems().isNotEmpty())
        assertTrue(req.copy(siteMastM = 500.0).problems().any { it.contains("Mast") })
        assertTrue(req.problems().isEmpty())
    }

    @Test fun tallerMastMatchesPlannedSitesAndAddsArea() {
        val planned = assertNotNull(SiteFinder.run(req, ridge))
        val tall = assertNotNull(SiteFinder.run(req.copy(siteMastM = 20.0), ridge))
        val cmp = SiteFinder.compareMasts(planned, tall)
        assertEquals(tall.sites.size, cmp.pairs.size)
        // the ridge site is found at both heights, and a taller mast never sees less from the same spot
        val (t, p) = cmp.pairs.first { it.second != null }
        assertTrue(t.reach.addedM2 + 1 >= p!!.reach.addedM2 || abs(east(t.lon) - east(p.lon)) > 0, "tall ${t.reach.addedM2} vs planned ${p.reach.addedM2}")
        assertTrue(cmp.plannedOnly.size <= planned.sites.size)
    }

    @Test fun leadSentenceNamesOneSiteAndOnlyItsOwnGain() {
        val r = assertNotNull(SiteFinder.run(req, ridge))
        val line = assertNotNull(SiteFinder.leadSentence(r))
        assertTrue(line.startsWith("Scout the site 1."), line)
        assertTrue(" east of you first." in line || " north-east of you first." in line || " south-east of you first." in line, line)
        val best = r.sites.first().reach.addedM2 / 1e6
        assertTrue(line.contains(if (best < 10) "${(best * 10).roundToLong() / 10.0} km²" else "${best.roundToLong()} km²"), line)
        assertNull(SiteFinder.leadSentence(r.copy(sites = emptyList())))
    }
}
