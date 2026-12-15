package meshsurvey.core

import meshsurvey.core.map.OfflineAreas
import meshsurvey.core.map.OfflineAreas.Area
import meshsurvey.core.map.OfflineAreas.Bounds
import meshsurvey.core.map.OfflineAreas.Layer
import meshsurvey.core.map.OfflineAreas.State
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNull

class OfflineAreasTest {
    // A made-up area about 10 km across (not a real survey location of the user's).
    private val b = Bounds(-100.05, 40.0, -99.95, 40.08)

    @Test fun tileMathMatchesKnownTiles() {
        assertEquals(0, OfflineAreas.tileX(-180.0, 3))
        assertEquals(7, OfflineAreas.tileX(179.99, 3))
        assertEquals(4, OfflineAreas.tileX(0.0, 3))
        assertEquals(4, OfflineAreas.tileY(0.0, 3))
        assertEquals(0, OfflineAreas.tileY(85.0, 3))
    }

    @Test fun countGrowsAboutFourTimesPerLevelAndSequenceMatches() {
        val c14 = OfflineAreas.count(b, 14, 14); val c15 = OfflineAreas.count(b, 15, 15)
        assertTrue(c15 in (c14 * 3)..(c14 * 5), "$c14 -> $c15")
        assertEquals(OfflineAreas.count(b, 8, 14), OfflineAreas.tiles(b, 8, 14).count().toLong())
        assertEquals(8, OfflineAreas.tiles(b, 8, 14).first().first, "widest level comes first")
        assertEquals(2 * OfflineAreas.count(b, 8, 12), OfflineAreas.totalTiles(b, 8, 12, listOf(Layer.TOPO, Layer.RELIEF)))
    }

    @Test fun deepestAllowedRespectsTheLimit() {
        val z = OfflineAreas.deepestAllowed(b, 8, listOf(Layer.TOPO, Layer.SATELLITE))!!
        assertTrue(OfflineAreas.totalTiles(b, 8, z, listOf(Layer.TOPO, Layer.SATELLITE)) <= OfflineAreas.MAX_TILES)
        if (z < OfflineAreas.MAX_ZOOM) assertTrue(OfflineAreas.totalTiles(b, 8, z + 1, listOf(Layer.TOPO, Layer.SATELLITE)) > OfflineAreas.MAX_TILES)
        assertNull(OfflineAreas.deepestAllowed(Bounds(-120.0, 30.0, -80.0, 48.0), 14, listOf(Layer.TOPO)))
    }

    @Test fun roundTripsAndSkipsDamagedRecords() {
        val a = Area(1, "Ridge", b.west, b.south, b.east, b.north, 8, 14, listOf(Layer.TOPO, Layer.RELIEF), 1000, 400, 120, 2, 3_000_000, State.DOWNLOADING)
        val text = OfflineAreas.encode(listOf(a, a.copy(id = 2, name = "")))
        val back = OfflineAreas.decode(text)
        assertEquals(listOf(a, a.copy(id = 2, name = "Saved area")), back)
        val damaged = text.replace("\"Ridge\",\"w\":-100.05", "\"Ridge\",\"w\":\"x\"")
        assertEquals(1, OfflineAreas.decode(damaged).size)
        assertEquals(emptyList(), OfflineAreas.decode("not json"))
        assertEquals(State.PAUSED, OfflineAreas.afterRestart(back)[0].state)
    }

    @Test fun plainWords() {
        assertEquals("8.5 × 8.8 km", OfflineAreas.extent(b))
        assertEquals("2.5 MB", OfflineAreas.sizeText(2_621_440))
        assertEquals("512 KB", OfflineAreas.sizeText(524_288))
    }
}
