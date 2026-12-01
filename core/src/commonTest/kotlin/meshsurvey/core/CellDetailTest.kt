package meshsurvey.core

import meshsurvey.core.map.Coverage
import meshsurvey.core.map.Grid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** GUI-05: the Map's cell dialog lists the same receptions the map drew its cell from, not a second query with other filters. */
class CellDetailTest {
    private val g = Grid(250.0)
    private fun at(lat: Double, lon: Double, i: Int, packet: Long = i.toLong()) =
        PredictionTest.obs(lat, lon, -100, 2.0).copy(packetId = packet, rxMs = 1_000L * i)

    @Test fun listsOnlyReceptionsInTheCellNewestFirst() {
        val inCell = listOf(at(45.0, -75.0, 1), at(45.0, -75.0, 3), at(45.0, -75.0, 2))
        val elsewhere = listOf(at(45.05, -75.0, 4))
        val key = g.key(45.0, -75.0)
        val shown = Coverage.cellObservations(inCell + elsewhere, g, key)
        assertEquals(listOf(3L, 2L, 1L), shown.map { it.packetId })
    }

    @Test fun listMatchesTheCountTheMapShowsForTheCell() {
        // Same loaded set feeds both, so the dialog's list can never disagree with the cell's reception count.
        val all = (0 until 30).map { at(45.0, -75.0, it) } + (0 until 5).map { at(45.1, -75.0, 100 + it) }
        val key = g.key(45.0, -75.0)
        val mapCell = Coverage.aggregate(g, all, emptyList(), emptyList())[key]!!
        assertEquals(mapCell.observations, Coverage.cellObservations(all, g, key).size)
        assertTrue(mapCell.observations == 30)
    }

    @Test fun receptionsWithoutAPositionAreSkipped() {
        val noPos = at(45.0, -75.0, 1).copy(lat = null, lon = null)
        assertEquals(0, Coverage.cellObservations(listOf(noPos), g, g.key(45.0, -75.0)).size)
    }
}
