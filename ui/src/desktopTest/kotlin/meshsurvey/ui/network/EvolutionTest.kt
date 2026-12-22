package meshsurvey.ui.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Network evolution (Vermin's spec item 14): links appear when first heard and fade once quiet. */
class EvolutionTest {
    // ab: first heard 5 h ago, last 4 h ago. bc: first 3 h ago, still heard now. cd: first 30 min ago, last 10 min ago.
    private fun l(a: String, b: String, first: Long, last: Long) = Link(PairId(a, b), true, false, 1, 2.0, null, last, firstSeconds = first)
    private val links = listOf(l("a", "b", 18_000, 14_400), l("b", "c", 10_800, 5), l("c", "d", 1_800, 600))
    private val net = Network(listOf("a", "b", "c", "d").map { Radio(it, it, Role.UNKNOWN, null, null, XY(0f, 0f), XYZ(0f, 0f, 0f), null) }, links)
    private fun shown(at: Long?) = net.visible(Settings(evolve = at)).links.map { "${it.id.from}${it.id.to}" }.toSet()

    @Test fun linksComeAndGoWithTheCursor() {
        assertEquals(emptySet(), shown(20_000))                   // before anything was heard
        assertEquals(setOf("ab"), shown(16_000))                   // ab heard then
        assertEquals(setOf("ab"), shown(14_000))                   // quiet 400 s at the cursor: still fading, still shown
        assertEquals(setOf("bc"), shown(10_000))                   // ab faded out; bc born
        assertEquals(setOf("bc", "cd"), shown(1_000))
        assertEquals(setOf("ab", "bc", "cd"), shown(null))        // off: as now
    }

    @Test fun quietLinksAreMarkedForFading() {
        val ab = links[0]
        assertTrue(ab.quietAt(14_000)); assertTrue(!ab.quietAt(15_000))
        assertTrue(ab.bornBy(18_000)); assertTrue(!ab.bornBy(18_001))
        // Unknown first sighting: the last one stands in.
        assertTrue(Link(PairId("x", "y"), true, false, 1, null, null, 500).bornBy(500))
    }
}
