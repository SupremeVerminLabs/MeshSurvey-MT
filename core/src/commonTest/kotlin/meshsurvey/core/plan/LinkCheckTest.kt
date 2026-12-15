package meshsurvey.core.plan

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LinkCheckTest {
    private val flat2km = List(41) { 0.0 }

    @Test fun longFastSensitivityIsAboutMinus131() {
        val s = LinkCheck.estimatedSensitivityDbm(250.0, 11)
        assertTrue(abs(s - (-131.5)) < 0.1, "got $s")
    }

    @Test fun shortClearPathPassesBothWays() {
        val l = LinkCheck.check(flat2km, 2_000.0, 1.5, 6.0, LinkCheck.Request())
        assertEquals(LinkCheck.Verdict.PASS, l.verdict)
        val a = assertNotNull(l.toSite); val b = assertNotNull(l.toOrigin)
        assertTrue(a.lossDb in 90.0..150.0, "loss ${a.lossDb}")
        // the same radios at both ends: the two directions come out within a few dB of each other
        assertTrue(abs(a.marginDb - b.marginDb) < 3.0)
    }

    @Test fun weakerDirectionDecides() {
        // a low-power handheld: the site hears it worse than it hears the site
        val weak = LinkCheck.DEFAULT_RADIO.copy(txPowerDbm = -5.0)
        val l = LinkCheck.check(flat2km, 2_000.0, 1.5, 6.0, LinkCheck.Request(origin = weak))
        val a = assertNotNull(l.toSite); val b = assertNotNull(l.toOrigin)
        assertTrue(a.marginDb < b.marginDb - 20)
        assertEquals(a.marginDb, l.weakerMarginDb)
    }

    @Test fun mountainInTheWayFails_missingTerrainIsUnknown() {
        val ridge = List(201) { i -> if (i in 95..105) 900.0 else 0.0 }   // 20 km path with a 900 m ridge in the middle
        val blocked = LinkCheck.check(ridge, 20_000.0, 1.5, 3.0, LinkCheck.Request(reserveDb = 10.0))
        assertTrue(blocked.verdict != LinkCheck.Verdict.PASS, "a 900 m wall should not pass, got ${blocked.verdict} ${blocked.weakerMarginDb}")
        val holes = flat2km.mapIndexed { i, z -> if (i == 20) null else z }
        assertEquals(LinkCheck.Verdict.UNKNOWN, LinkCheck.check(holes, 2_000.0, 1.5, 6.0, LinkCheck.Request()).verdict)
    }

    @Test fun rankingDropsFailingSitesAndBackfills() {
        val lat0 = 37.0; val lon0 = -122.0
        fun east(lon: Double) = (lon - lon0) * 111_320.0 * cos(lat0 * PI / 180)
        val ridge = Elevation { _, lo -> val e = east(lo); if (abs(e - 1_600) <= 40) 120.0 else 0.0 }
        val req = SiteFinder.SiteRequest(lat0, lon0, searchRadiusM = 3_000.0, studyRadiusM = 4_000.0, cellM = 100.0, maxResults = 2)
        val r = assertNotNull(SiteFinder.run(req, ridge))
        assertTrue(r.shortlist.size >= r.sites.size)
        // radios so deaf that nothing passes: every shown site is listed as not passing, nothing is recommended
        val deaf = LinkCheck.DEFAULT_RADIO.copy(sensitivityDbm = -40.0)
        val none = assertNotNull(LinkCheck.rank(r, ridge, LinkCheck.Request(origin = deaf, site = deaf)))
        assertTrue(none.passing.isEmpty())
        assertEquals(r.sites.size, none.notPassing.size)
        // ordinary radios a few km apart on clear paths: the shown sites pass, in terrain order
        val ok = assertNotNull(LinkCheck.rank(r, ridge, LinkCheck.Request()))
        assertEquals(r.sites.size, ok.passing.size)
        assertEquals(r.sites.map { it.lat to it.lon }, ok.passing.map { it.site.lat to it.site.lon })
    }

    @Test fun fillTakesOnlyWhatIsKnown() {
        val a = LinkCheck.fillFrom(20, 7, true, 5.0)
        assertEquals(20.0, a.powerDbm); assertEquals(7, a.preset); assertEquals(5.0, a.gainDbi)
        val b = LinkCheck.fillFrom(0, 8, true, null)
        assertEquals(null, b.powerDbm); assertEquals(null, b.preset); assertEquals(null, b.gainDbi)
        assertEquals(3, b.notes.size)
        val c = LinkCheck.fillFrom(null, 0, false, 99.0)
        assertEquals(null, c.powerDbm); assertEquals(null, c.preset); assertEquals(null, c.gainDbi)
    }
}
