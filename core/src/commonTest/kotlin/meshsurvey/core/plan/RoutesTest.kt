package meshsurvey.core.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoutesTest {
    private val gpx = """<?xml version="1.0"?>
<gpx version="1.1" creator="test">
  <wpt lat="38.90" lon="-120.80"><name>Trailhead &amp; lot</name></wpt>
  <trk><name><![CDATA[Ridge road]]></name>
    <trkseg><trkpt lat="38.900" lon="-120.800"><ele>800</ele></trkpt><trkpt lon="-120.790" lat="38.905"/></trkseg>
    <trkseg><trkpt lat="38.910" lon="-120.780"/><trkpt lat="999" lon="-120.770"/></trkseg>
  </trk>
  <rte><rtept lat="38.8" lon="-120.9"/></rte>
</gpx>"""

    @Test fun gpxTracksJoinSegmentsAndWaypointsBecomeSpots() {
        val p = RouteImport.parse("drive.gpx", gpx)
        assertEquals(1, p.routes.size)
        val r = p.routes.single()
        assertEquals("Ridge road", r.name)
        assertEquals(3, r.points.size)                     // both segments joined, the bad latitude dropped
        assertEquals(-120.79, r.points[1].lon, 1e-9)       // attribute order doesn't matter
        assertEquals(listOf("Trailhead & lot"), p.spots.map { it.name })
        assertTrue(p.notes.any { "fewer than two" in it })  // the one-point route is named, not silently lost
        assertTrue(p.notes.any { "no valid position" in it })
        assertTrue(r.lengthM in 1_000.0..3_000.0)
    }

    @Test fun kmlLinesTracksAndPoints() {
        val kml = """<kml xmlns="http://www.opengis.net/kml/2.2" xmlns:gx="http://www.google.com/kml/ext/2.2"><Document>
          <Placemark><name>Fire road</name><LineString><coordinates>
            -120.8,38.9,0 -120.79,38.91,0
            -120.78,38.92</coordinates></LineString></Placemark>
          <Placemark><name>Drive</name><gx:Track><gx:coord>-120.7 38.8 100</gx:coord><gx:coord>-120.71 38.81 100</gx:coord></gx:Track></Placemark>
          <Placemark><name>Lookout</name><Point><coordinates>-120.75,38.95,0</coordinates></Point></Placemark>
        </Document></kml>"""
        val p = RouteImport.parse("map.kml", kml)
        assertEquals(listOf("Fire road", "Drive"), p.routes.map { it.name })
        assertEquals(3, p.routes[0].points.size)
        assertEquals(38.81, p.routes[1].points[1].lat, 1e-9)
        assertEquals("Lookout", p.spots.single().name)
        assertEquals(38.95, p.spots.single().lat, 1e-9)
    }

    @Test fun otherFilesAndHugeRoutesAreHandledPlainly() {
        assertTrue(RouteImport.parse("notes.txt", "hello").let { it.empty && it.notes.single().contains("GPX or KML") })
        val many = (0 until 9_000).joinToString("") { "<trkpt lat=\"${38 + it * 1e-5}\" lon=\"-120\"/>" }
        val p = RouteImport.parse("long.gpx", "<gpx><trk><trkseg>$many</trkseg></trk></gpx>")
        assertEquals(RouteImport.MAX_POINTS, p.routes.single().points.size)
        assertEquals(38.0, p.routes.single().points.first().lat, 1e-9)
        assertEquals(38 + 8_999 * 1e-5, p.routes.single().points.last().lat, 1e-9)   // ends kept
        assertTrue(p.notes.any { "evenly spaced" in it })
    }

    @Test fun namesAreCleanedOfMarkupAndSeparators() {
        assertEquals("A <b> road", RouteImport.name("A &lt;b&gt;\n road"))
        assertEquals("x y", RouteImport.name("x|y"))
        assertEquals(null, RouteImport.name("  <i></i> "))
        assertEquals(60, RouteImport.name("a".repeat(100))!!.length)
    }

    @Test fun routesAndBookmarksSurviveSavingAndSkipDamagedLines() {
        val r = RouteImport.parse("drive.gpx", gpx).routes
        val saved = SavedRoutes.add(emptyList(), r + r)
        assertEquals(listOf(1L, 2L), saved.map { it.id })
        val back = SavedRoutes.decode(SavedRoutes.encode(saved) + "\nr1|x|broken|1,2")
        assertEquals(2, back.size)
        assertEquals(saved[0].points, back[0].points)
        assertEquals(20, SavedRoutes.add(emptyList(), List(25) { r[0] }).size)

        var b = Bookmarks.add(emptyList(), listOf(Bookmark(0, "Tower", 38.9, -120.8, 14.0), Bookmark(0, "Gate", 38.91, -120.81)))
        b = Bookmarks.add(b, listOf(Bookmark(0, "Tower again", 38.900001, -120.800001)))   // same spot: replaced
        assertEquals(listOf("Gate", "Tower again"), b.map { it.name })
        val decoded = Bookmarks.decode(Bookmarks.encode(b) + "\nb1|9|bad|200|0|")
        assertEquals(b, decoded)
        assertEquals(listOf("Gate"), Bookmarks.remove(b, b[1].id).map { it.name })
    }

    @Test fun packReadinessNamesMissingTerrainAndMapGaps() {
        val box = doubleArrayOf(38.9, -120.8, 38.95, -120.7)
        val none = PackReadiness.check(box, 1_000.0, emptySet(), null, null)
        assertEquals(PackReadiness.State.MISSING, PackReadiness.overall(none))
        assertTrue(none[0].detail.contains("N38W121"))
        val ready = PackReadiness.check(box, 1_000.0, setOf(38 to -121), listOf(-121.0, 38.0, -120.0, 39.5), "Sierra")
        assertEquals(PackReadiness.State.READY, PackReadiness.overall(ready))
        val part = PackReadiness.check(box, 1_000.0, setOf(38 to -121), listOf(-120.75, 38.0, -120.0, 39.5), null)
        assertEquals(PackReadiness.State.PARTLY, part[1].state)
    }
}
