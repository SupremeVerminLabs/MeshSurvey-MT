package meshsurvey.core.hardware

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NodeBuildTest {
    private val cat = HardwareCatalog(listOf(BuiltInHardware.items))
    private val repeater = NodeBuild("b1", "Ridge repeater", listOf(
        BuildLine("rak19007"), BuildLine("rak4631"), BuildLine("ant-omni-5"), BuildLine("coax-lmr240", metres = 3.0),
        BuildLine("conn-n", qty = 2), BuildLine("batt-18650-3000", qty = 2), BuildLine("solar-5w"), BuildLine("chg-mppt"),
        BuildLine("box-ip65-small"), BuildLine("mount-pole-clamp")), antennaHeightM = 6.0, txDbm = 22.0, priceUsd = mapOf("rak4631" to 25.0))

    @Test
    fun buildsRoundTrip() {
        val list = listOf(repeater, NodeBuild("b2", "Empty"))
        assertEquals(list, NodeBuilds.decode(NodeBuilds.encode(list)))
        assertTrue(NodeBuilds.decode("garbage").isEmpty())
        assertEquals("Renamed", NodeBuilds.upsert(list, repeater.copy(name = "Renamed")).first().name)
    }

    @Test
    fun estimatesSayWhatTheyCameFromAndWhatIsMissing() {
        val r = BuildPerformance.run(repeater, cat)
        assertEquals("rak4631", r.radio!!.id)
        assertEquals(11.0, r["avgMa"]!!.value!!, 3.0) // listening plus a little sending
        assertNotNull(r["noSunDays"]!!.value)
        assertNotNull(r["winterBalance"]!!.value)
        assertEquals(5.8, r["gain"]!!.value)
        val loss = r["lineLoss"]!!.value!!
        val expected = meshsurvey.core.plan.RfCalc.Coax.LMR240.lossDb(3.0, 915.0) + 2 * meshsurvey.core.plan.RfCalc.CONNECTOR_DB
        assertTrue(abs(loss - expected) < 1e-9)
        assertEquals(22.0 + 5.8 - expected, r["eirp"]!!.value!!, 1e-9)
        assertEquals(25.0, r["cost"]!!.value)
        assertTrue(r["cost"]!!.missing.any { it.contains("RAK19007") }, "parts without a price are named")
        assertTrue(r.unknownParts.isEmpty())
    }

    @Test
    fun aBuildWithNoRadioOrBatteryLeavesThoseFiguresEmpty() {
        val r = BuildPerformance.run(NodeBuild("x", "Just an antenna", listOf(BuildLine("ant-stub-2"), BuildLine("not-a-part"))), cat)
        assertNull(r.radio); assertNull(r["avgMa"]!!.value); assertNull(r["eirp"]!!.value)
        assertEquals(listOf("not-a-part"), r.unknownParts)
        assertTrue(r.notes.any { it.contains("No radio") })
        // a board without power figures says which figure is missing
        val v4 = BuildPerformance.run(NodeBuild("y", "V4", listOf(BuildLine("heltec-v4"))), cat)
        assertTrue(v4["avgMa"]!!.missing.any { it.contains("listening") })
    }

    @Test
    fun aSixVoltPanelStraightOnAWisBlockBaseIsWarned() {
        // 5 W panel, 6 V, on a RAK19007 with no separate charger: over the board's 5.5 V solar input.
        val direct = NodeBuild("s", "Solar", listOf(BuildLine("rak19007"), BuildLine("rak4631"), BuildLine("solar-5w")))
        assertTrue(BuildPerformance.run(direct, cat).notes.any { it.contains("5.5 V") })
        assertTrue(BuildExport.warnings(direct, cat).any { it.contains("5.5 V") })
        assertTrue(BuildExport.warnings(direct).isEmpty(), "without the catalog the panel's voltage isn't known")
        // The board's own charger is still the board's input, so it doesn't clear the warning; RAK19003 is the same.
        assertTrue(BuildExport.warnings(direct.copy(lines = direct.lines + BuildLine("chg-board")), cat).isNotEmpty())
        val mini = direct.copy(lines = listOf(BuildLine("rak19003"), BuildLine("rak4631"), BuildLine("solar-10w")))
        assertTrue(BuildExport.solarVoltageWarning(mini, cat)!!.startsWith("RAK19003"))
        // A separate charger, a 5 V panel or a board other than these clears it.
        assertNull(BuildExport.solarVoltageWarning(direct.copy(lines = direct.lines + BuildLine("chg-mppt")), cat))
        assertNull(BuildExport.solarVoltageWarning(direct.copy(lines = listOf(BuildLine("rak19007"), BuildLine("solar-1w"))), cat))
        assertNull(BuildExport.solarVoltageWarning(NodeBuild("h", "Heltec", listOf(BuildLine("heltec-v3"), BuildLine("solar-5w"))), cat))
        assertTrue(BuildPerformance.run(repeater, cat).notes.none { it.contains("5.5 V") }, "the example repeater has an MPPT charger")
    }

    @Test
    fun outputAboveTheChipIsCappedAndSaid() {
        val r = BuildPerformance.run(repeater.copy(txDbm = 30.0), cat)
        assertEquals(22.0, r["txDbm"]!!.value)
        assertTrue(r.notes.any { it.contains("above the chip") })
    }

    @Test
    fun swappingOnePartChangesOnlyTheFiguresThatUseIt() {
        val antennaIndex = repeater.lines.indexOfFirst { it.itemId == "ant-omni-5" }
        val changed = BuildPerformance.changedBy(repeater, antennaIndex, "ant-yagi-9", cat).map { it.key }.toSet()
        assertEquals(setOf("gain", "eirp"), changed)
        val battIndex = repeater.lines.indexOfFirst { it.itemId == "batt-18650-3000" }
        val battChanged = BuildPerformance.changedBy(repeater, battIndex, "batt-lifepo4-6000", cat).map { it.key }.toSet()
        assertTrue("noSunDays" in battChanged && "eirp" !in battChanged && "gain" !in battChanged)
        val cmp = BuildPerformance.compare(repeater, repeater.copy(lines = repeater.lines + BuildLine("solar-5w")), cat)
        assertEquals(listOf("Generic 5 W panel, 6 V ×1"), cmp.onlyInB)
        assertTrue(cmp.rows.first { it.key == "winterBalance" }.delta!! > 0)
    }

    @Test
    fun buildBecomesAnEquipmentProfileWithOnlyWhatItSays() {
        val p = BuildPerformance.toEquipmentProfile(repeater, cat, "eq1", 1000)
        assertEquals("RAKwireless", p.radioMake); assertEquals("RAK4631", p.radioModel); assertEquals("nRF52840 + SX1262", p.chipset)
        assertEquals(5.8, p.antennaGainDbi); assertEquals(6.0, p.antennaHeightM); assertEquals("LMR240", p.feedlineType); assertEquals(3.0, p.feedlineLengthM)
        assertEquals("Generic Small IP65 box", p.enclosure)
        val bare = BuildPerformance.toEquipmentProfile(NodeBuild("z", "Bare", listOf(BuildLine("heltec-v3"))), cat, "eq2", 1)
        assertNull(bare.antennaGainDbi); assertNull(bare.antennaHeightM); assertNull(bare.feedlineType)
    }

    private fun yRange(sc: PartScene): Pair<Float, Float> {
        var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
        for (i in 0 until sc.n * 9 step 3) { lo = minOf(lo, sc.pos[i + 1]); hi = maxOf(hi, sc.pos[i + 1]) }
        return lo to hi
    }

    @Test
    fun buildScenesDrawEveryLayoutAndLevel() {
        for (layout in BuildScene.Layout.entries) for (level in VisualLevel.entries) {
            val sc = BuildScene.scene(repeater, cat, level, layout)
            assertTrue(sc.n > 0, "$layout $level")
        }
        // put together, the antenna stands above the case top (the small box is 50 mm tall)
        val (_, top) = yRange(BuildScene.scene(repeater, cat, VisualLevel.ENCLOSED, BuildScene.Layout.ASSEMBLED))
        assertTrue(top > 0.05 + 0.9, "omni on top of 3 m of cable (drawn as 1 m): $top")
        // side by side, everything lies on the bench
        val (lo, hi) = yRange(BuildScene.scene(repeater, cat, VisualLevel.POPULATED, BuildScene.Layout.BENCH))
        assertTrue(lo >= -1e-6 && hi < 0.06, "bench: $lo..$hi")
    }

    @Test
    fun glbWriterKeepsRealSizeAndReadsBack() {
        val sc = BuildScene.scene(repeater, cat, VisualLevel.POPULATED, BuildScene.Layout.BENCH)
        val bytes = GlbWriter.write(sc, "Ridge \"repeater\"")
        val m = Glb.read(bytes)
        assertEquals(sc.n, m.triangles)
        assertTrue(m.warnings.isEmpty(), m.warnings.joinToString())
        val (lo, hi) = yRange(sc)
        assertEquals(lo.toDouble(), m.bounds.first[1], 1e-6); assertEquals(hi.toDouble(), m.bounds.second[1], 1e-6)
        assertEquals(0, GlbWriter.write(PartScene()).size % 4)
    }
}
