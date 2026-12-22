package meshsurvey.ui.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Dependency simulator (Vermin's spec item 13): who loses the way to your radio when repeaters go quiet. */
class DependencySimTest {
    private fun l(a: String, b: String) = Link(PairId(a, b), true, false, 1, 3.0, null, 60)
    // me - r1 - r2 - {a, b}; me - r3 - c; and a second way to b through r3.
    private val links = listOf(l("r1", "me"), l("r2", "r1"), l("a", "r2"), l("b", "r2"), l("r3", "me"), l("c", "r3"))
    private val nodes = setOf("me", "r1", "r2", "r3", "a", "b", "c")

    @Test fun cutOffFollowsWhatsTakenOut() {
        assertTrue(cutOff("me", nodes, links, emptySet()).isEmpty())
        assertEquals(setOf("r2", "a", "b"), cutOff("me", nodes, links, setOf("r1")))
        assertEquals(setOf("a", "b", "c"), cutOff("me", nodes, links, setOf("r2", "r3")))
    }

    @Test fun criticalRanksByHowManyDependOnIt() {
        assertEquals(listOf("r1" to 3, "r2" to 2, "r3" to 1), critical("me", nodes, links))
        // A second way to b through r3: r1 no longer cuts anyone off, r2 only cuts off a.
        val more = links + l("b", "r3")
        assertEquals(listOf("r2" to 1, "r3" to 1), critical("me", nodes, more))
        // With r1 already out, r3 is the only one that still matters.
        assertEquals(listOf("r3" to 1), critical("me", nodes, links, setOf("r1")))
    }

    @Test fun takenOutNodesLeaveTheShownGraphAndColourTheGroups() {
        val net = Network(nodes.map { Radio(it, it, Role.UNKNOWN, null, null, XY(it.hashCode() % 100 / 100f, 0f), XYZ(0f, 0f, 0f), null) }, links)
        val s = Settings(removed = setOf("r1"))
        val v = net.visible(s)
        assertFalse(v.nodes.any { it.id == "r1" }); assertTrue(v.links.none { it.touches("r1") })
        val f = v.project(s, Camera(), 800f, 600f, false)
        assertEquals(2, f.points.map { it.rgb }.toSet().size)      // me + r3 + c, and r2 + a + b
        assertEquals(setOf("r1"), s.copy(hidden = null).out); assertEquals(setOf("r1", "r3"), s.copy(hidden = "r3").out)
    }
}
