package meshsurvey.ui.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Astra 08 concept 07: three groups of 16 joined only through one relay. */
class BridgeViewTest {
    private fun l(a: String, b: String) = Link(PairId(a, b), true, false, 1, 3.0, null, 60)
    private val groups = listOf("valley", "north", "south")
    private val links = groups.flatMap { g -> (1 until 16).map { i -> l("$g-$i", "$g-${i - 1}") } } + groups.map { g -> l("$g-0", "heron") }
    private val nodes = (groups.flatMap { g -> (0 until 16).map { "$g-$it" } } + "heron").toSet()

    @Test fun hidingTheBridgeLeavesThreeGroups() {
        assertEquals(49, nodes.size)
        val split = bridgeSplit("heron", nodes, links)
        assertEquals(1, split.before); assertEquals(3, split.after)
        assertTrue(split.groups.all { it.size == 16 })
    }

    @Test fun anIndependentEdgeBetweenTwoGroupsLeavesTwo() {
        assertEquals(2, bridgeSplit("heron", nodes, links + l("north-7", "south-3")).after)
    }

    @Test fun thePreviewIsReversibleAndKeepsPositions() {
        val net = Network(nodes.map { Radio(it, it, Role.UNKNOWN, null, null, XY(it.hashCode() % 100 / 100f, 0f), XYZ(0f, 0f, 0f), null) }, links)
        val s = Settings(selected = "heron", hidden = "heron")
        val v = net.visible(s)
        assertFalse(v.nodes.any { it.id == "heron" }); assertTrue(v.links.none { it.touches("heron") })
        val f = v.project(s, Camera(), 800f, 600f, false)
        assertEquals(3, f.points.map { it.rgb }.toSet().size)     // one colour per remaining group
        val back = net.visible(s.copy(hidden = null)).project(s.copy(hidden = null), Camera(), 800f, 600f, false)
        val before = back.points.associate { it.n.id to (it.x to it.y) }
        assertTrue(f.points.all { before[it.n.id] == (it.x to it.y) })   // nothing moved while previewing
        assertNull(s.choose(net.nodes.first()).hidden)
    }
}
