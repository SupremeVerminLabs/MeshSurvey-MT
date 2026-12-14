package meshsurvey.core.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MarkerGroupsTest {
    @Test fun nearbyMarkersShareAGroupAndFarOnesDont() {
        val g = MarkerGroups.group(listOf(MarkerGroups.Pt(1, 0f, 0f), MarkerGroups.Pt(2, 10f, 0f), MarkerGroups.Pt(3, 100f, 0f)), 20f)
        assertEquals(2, g.size)
        assertEquals(listOf(1, 2), g.first { 1 in it.ids }.ids)
        assertEquals(listOf(3), g.first { 3 in it.ids }.ids)
    }

    @Test fun groupSitsOnItsMostImportantMarker() {
        val g = MarkerGroups.group(listOf(MarkerGroups.Pt(1, 0f, 0f, 1), MarkerGroups.Pt(2, 10f, 0f, 2)), 20f).single()
        assertEquals(10f, g.x); assertEquals(listOf(2, 1), g.ids)
    }

    @Test fun stackedMarkersAllGroupAndOrderDoesNotMatter() {
        val pts = (1..6).map { MarkerGroups.Pt(it, 50f, 50f) }
        assertEquals(6, MarkerGroups.group(pts, 18f).single().size)
        assertEquals(MarkerGroups.group(pts, 18f), MarkerGroups.group(pts.reversed(), 18f))
    }

    @Test fun tapFindsTheNearestGroup() {
        val g = MarkerGroups.group(listOf(MarkerGroups.Pt(1, 0f, 0f), MarkerGroups.Pt(2, 60f, 0f)), 20f)
        assertEquals(listOf(2), MarkerGroups.hit(g, 55f, 3f, 22f)!!.ids)
        assertNull(MarkerGroups.hit(g, 30f, 30f, 22f))
    }
}
