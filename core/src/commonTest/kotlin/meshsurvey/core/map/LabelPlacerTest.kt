package meshsurvey.core.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LabelPlacerTest {
    private fun c(id: Int, x: Float, y: Float, pr: Int = 1) = LabelPlacer.Cand(id, x, y, 60f, 14f, pr, markR = 6f)

    @Test fun farApartAllGoRight() {
        val r = LabelPlacer.place(listOf(c(0, 0f, 0f), c(1, 200f, 0f)))
        assertEquals(2, r.placed.size); assertEquals(0, r.hidden)
        assertTrue(r.placed.all { it.dx > 0 })
    }

    @Test fun neighbourMovesOrHides() {
        // second marker right next to the first: its label can't go right over the first label, so it goes elsewhere
        val r = LabelPlacer.place(listOf(c(0, 0f, 0f), c(1, 0f, 10f)))
        assertEquals(2, r.placed.size)
        val a = r.placed.first { it.id == 0 }; val b = r.placed.first { it.id == 1 }
        assertTrue(a.dx > 0)
        assertTrue(b.dx < 0 || b.dy > 0, "second label should go left or below")
    }

    @Test fun importantWinsInAStack() {
        // five markers on one spot: only a few labels fit, and the selected one (priority 5) is always among them
        val cands = (0 until 5).map { c(it, 0f, 0f, pr = if (it == 3) 5 else 1) }
        val r = LabelPlacer.place(cands)
        assertTrue(r.placed.any { it.id == 3 })
        assertEquals(5, r.placed.size + r.hidden)
        assertTrue(r.hidden >= 1)
        // same input, same answer
        assertEquals(r.placed.map { it.id }, LabelPlacer.place(cands).placed.map { it.id })
    }
}
