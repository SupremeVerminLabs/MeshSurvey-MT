package meshsurvey.core

import meshsurvey.core.toolkit.NetSim
import meshsurvey.core.toolkit.NetSim.Node
import meshsurvey.core.toolkit.NetSim.Role
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class NetSimTest {
    private val s = NetSim.Settings()

    /** Nodes in a line, [km] apart, at the equator. */
    private fun line(count: Int, km: Double, role: Role = Role.REPEATER) =
        (1..count).map { Node(it, "N$it", 0.0, (it - 1) * km / 111.32, role = role) }

    @Test fun closeNodesHearEachOtherFarOnesDont() {
        val ls = NetSim.links(listOf(Node(1, "A", 0.0, 0.0), Node(2, "B", 0.0, 0.02), Node(3, "C", 0.0, 1.0)), s)
        val ab = ls.first { it.a == 1 && it.b == 2 }
        val ac = ls.first { it.a == 1 && it.b == 3 }
        assertTrue(ab.margin > 0, "2 km apart should work: ${ab.margin}")
        assertTrue(ac.margin < ab.margin)
        assertEquals(NetSim.Quality.SOLID, ab.quality(s.solidDb))
    }

    @Test fun floodRespectsHopLimitAndRelaying() {
        // links only between neighbours: make them far enough that skipping one fails
        val nodes = line(6, 6.0)
        val ls = NetSim.links(nodes, s.copy(clutter = NetSim.Clutter.TOWN)).map {
            // force a clean chain: neighbours good, everything else dead
            if (it.b - it.a == 1) it.copy(marginAB = 15.0, marginBA = 15.0) else it.copy(marginAB = -5.0, marginBA = -5.0)
        }
        val r = NetSim.flood(nodes, ls, 1, hopLimit = 3)
        assertEquals(mapOf(2 to 1, 3 to 2, 4 to 3, 5 to 4), r)
        val quiet = nodes.map { if (it.id == 3) it.copy(role = Role.QUIET) else it }
        assertEquals(setOf(2, 3), NetSim.flood(quiet, ls, 1, 3).keys)
        val down = nodes.map { if (it.id == 2) it.copy(down = true) else it }
        assertTrue(NetSim.flood(down, ls, 1, 3).isEmpty())
        assertEquals(listOf(listOf(2), listOf(3), listOf(4), listOf(5)), NetSim.floodSteps(r))
    }

    @Test fun findsSinglePointsOfFailure() {
        val nodes = line(4, 6.0)
        val ls = NetSim.links(nodes, s).map {
            if (it.b - it.a == 1) it.copy(marginAB = 15.0, marginBA = 15.0) else it.copy(marginAB = -5.0, marginBA = -5.0)
        }
        val rep = NetSim.analyse(nodes, ls, 1, s)
        assertEquals(listOf(2, 3), rep.failures.map { it.node })
        assertEquals(listOf(3, 4), rep.failures.first().cutOff)
        assertEquals(100, rep.pairsPct)
        assertTrue(rep.isolated.isEmpty())
    }

    @Test fun terrainBlocksAPath() {
        val a = Node(1, "A", 0.0, 0.0, heightM = 2.0); val b = Node(2, "B", 0.0, 0.1, heightM = 2.0)
        val flat = NetSim.pathLoss(a, b, s, { _, _ -> 100.0 })
        val ridge = NetSim.pathLoss(a, b, s, { _, lon -> if (lon in 0.045..0.055) 400.0 else 100.0 })
        assertTrue(flat.third && ridge.third)
        assertTrue(ridge.second > flat.second + 10, "ridge ${ridge.second} vs flat ${flat.second}")
    }

    @Test fun saveAndLoadSkipsRealAndDamaged() {
        val placed = NetSim.demo(37.0, -122.0)
        val text = NetSim.encode(placed + Node(99, "Heard", 37.0, -122.0, real = true))
        val back = NetSim.decode(text)
        assertEquals(placed, back)
        assertTrue(NetSim.decode("{\"items\":[{\"id\":1,\"lat\":999,\"lon\":0}]}").isEmpty())
        assertTrue(NetSim.decode("not json").isEmpty())
        assertFalse(back.any { it.real })
    }
}
