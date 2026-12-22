package meshsurvey.core.hardware

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BuildExtrasTest {
    private val cat = HardwareCatalog(listOf(BuiltInHardware.items))
    private val b = NodeBuild("b1", "Ridge", listOf(BuildLine("rak19007"), BuildLine("rak4631"), BuildLine("ant-omni-5"),
        BuildLine("coax-lmr240", metres = 3.0), BuildLine("batt-lifepo4-6000", qty = 2), BuildLine("solar-5w"), BuildLine("box-ip65-small")),
        antennaHeightM = 6.0, cold = true, checked = setOf("Set the region and preset on the radio before it goes up"))

    @Test
    fun inventoryRoundTripsAndCountsWhatsLeftToGet() {
        val owned = mapOf("rak4631" to 1, "batt-lifepo4-6000" to 1, "zero" to 0)
        assertEquals(mapOf("rak4631" to 1, "batt-lifepo4-6000" to 1), Inventory.decode(Inventory.encode(owned)))
        val buy = Inventory.toBuy(b, owned)
        assertEquals(1, buy["batt-lifepo4-6000"]); assertTrue("rak4631" !in buy); assertEquals(1, buy["rak19007"])
    }

    @Test
    fun checklistFollowsThePartsAndTheReportSaysItsAModel() {
        val c = BuildExtras.checklist(b, cat)
        assertTrue(c.any { it.contains("Weatherproof") }); assertTrue(c.any { it.contains("LiFePO4") })
        assertTrue(c.any { it.contains("below freezing") }); assertTrue(c.any { it.contains("power lines") })
        assertTrue(c.none { it.contains("WisBlock module") }, "no modules in this build")
        val r = BuildExtras.report(b, cat, mapOf("rak4631" to 1))
        assertTrue(r.startsWith("# Ridge")); assertTrue(r.contains("not a measurement"))
        assertTrue(r.contains("- [x] Set the region")); assertTrue(r.contains("## Still to get"))
        assertTrue(r.contains("Effective radiated power (EIRP)"))
    }

    @Test
    fun importingBuildsNeverOverwrites() {
        val file = NodeBuilds.encode(listOf(b, NodeBuild("b9", "Other")))
        val (merged, n) = NodeBuilds.importFile(listOf(b.copy(name = "Mine")), file) { i -> "new$i" }
        assertEquals(2, n)
        assertEquals(listOf("Mine", "Ridge", "Other"), merged.map { it.name })
        assertEquals(listOf("b1", "new0", "b9"), merged.map { it.id })
        assertEquals(b.checked, NodeBuilds.decode(file).first().checked)
    }
}
