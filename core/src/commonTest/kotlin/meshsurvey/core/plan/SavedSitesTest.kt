package meshsurvey.core.plan

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SavedSitesTest {
    private val lat0 = 37.0; private val lon0 = -122.0
    private fun east(lon: Double) = (lon - lon0) * 111_320.0 * cos(lat0 * PI / 180)
    private val req = SiteFinder.SiteRequest(lat0, lon0, searchRadiusM = 3_000.0, studyRadiusM = 4_000.0, cellM = 100.0, siteMastM = 9.0)
    private val ridge = Elevation { _, lo -> if (abs(east(lo) - 1_600) <= 40) 120.0 else 0.0 }

    @Test fun aSavedSiteSurvivesARestartAndCanBeScannedAgain() {
        val r = assertNotNull(SiteFinder.run(req, ridge))
        val saved = SavedSites.from(r, r.sites.first(), id = 1, nowMs = 1_000)
        val text = SavedSites.encode(listOf(saved, saved.copy(id = 2, lat = saved.lat + 0.01, checked = true)))
        val back = SavedSites.decode(text)                 // what a reopened app reads from the database
        assertEquals(2, back.size)
        assertEquals(saved, back[0])
        assertTrue(back[1].checked)
        assertEquals(9.0, back[0].request().siteMastM)
        // scanning again from the saved assumptions gives the same best site
        val again = assertNotNull(SiteFinder.run(back[0].request().copy(cellM = 100.0), ridge))
        assertEquals(r.sites.first().lat, again.sites.first().lat, 1e-9)
    }

    @Test fun damagedLinesAreSkippedAndDuplicatesMerge() {
        val s = SavedSite(1, 0, 37.0, -122.0, 100.0, 90.0, 1_600.0, 2e6, 1e6, 37.0, -122.0, 1.5, 6.0, 3e3, 4e3)
        val text = SavedSites.encode(listOf(s)) + "\nv1,garbage\nv9,1,2"
        assertEquals(listOf(s), SavedSites.decode(text))
        assertEquals(1, SavedSites.add(listOf(s), s.copy(id = 2)).size)
        assertEquals(2L, SavedSites.nextId(listOf(s)))
        assertTrue(SavedSites.decode(null).isEmpty())
    }
}
