package meshsurvey.core.hardware

import meshsurvey.core.fleet.Deployments
import meshsurvey.core.fleet.FeedLine
import meshsurvey.core.plan.RfCalc
import meshsurvey.core.proto.DeviceMetricsInfo
import meshsurvey.core.proto.NodeRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TwinsTest {
    private val now = 1_800_000_000_000L
    private val cat = HardwareCatalog(listOf(BuiltInHardware.items))
    private val build = NodeBuild("b1", "Hilltop build", listOf(BuildLine("rak19007"), BuildLine("rak4631"), BuildLine("ant-omni-5")), antennaHeightM = 6.0)

    @Test
    fun linksRoundTripAndPrune() {
        val l = Twins.Links().linkDeployment(1, "b1").linkNode(0x0d000009, "b2").linkNode(5, "gone")
        assertEquals(l, Twins.decode(Twins.encode(l)))
        assertEquals(Twins.Links(), Twins.decode("nonsense"))
        val p = l.prune(setOf("b1", "b2"))
        assertEquals(setOf(0x0d000009L), p.byNode.keys)
        assertEquals(Twins.Links(), l.linkDeployment(1, null).linkNode(0x0d000009, null).linkNode(5, null))
    }

    @Test
    fun twinsCoverInstallsAndLinkedNodesAndReadTheirFacts() {
        val deps = Deployments.demo(now)
        val node = NodeRecord(0x0d000001, "!0d000001", "Hilltop Router", "HILL", null, 2, null, null, now / 1000 - 600, 7.5f, 0, false,
            DeviceMetricsInfo(101, 4.1f, 12.5f, 1.2f))
        val links = Twins.Links().linkDeployment(1, "b1").linkNode(0x0d000077, "b1")
        val twins = Twins.list(deps, links, listOf(build), mapOf(node.num to node))
        assertEquals(deps.size + 1, twins.size)
        val hill = twins.first { it.deployment?.id == 1L }
        assertEquals("b1", hill.build?.id)
        val loose = twins.last()
        assertNull(loose.deployment); assertEquals(0x0d000077L, loose.nodeNum); assertEquals("b1", loose.build?.id)
        val f = Twins.facts(hill, cat, FeedLine(RfCalc.Coax.LMR240, 3.0, 2, 915.0, null), emptyList(), now / 1000).toMap()
        assertTrue(f["Build"]!!.startsWith("Hilltop build (RAK19007, RAK4631"))
        assertEquals("2.5", f["Firmware"])
        assertEquals("6 m", f["Antenna height"])
        assertEquals("LMR-240, 3 m, 2 connectors", f["Feed line"])
        assertEquals("2 (latest R2)", f["Installs recorded"])
        assertEquals("10 min ago", f["Last heard"])
        assertEquals("on external power, 4.1 V", f["Battery"])
        assertEquals("SNR 7.5 dB, heard directly", f["Signal here"])
        assertNull(f["Settings backups"])
        // a twin with nothing recorded says so with nulls, not made-up values
        val bare = Twins.facts(loose, cat, null, emptyList(), now / 1000).toMap()
        assertNull(bare["Firmware"]); assertNull(bare["Last heard"]); assertNull(bare["Installed at"])
    }
}
