package meshsurvey.ui.builder

import meshsurvey.core.hardware.Assembly
import meshsurvey.core.hardware.Glb
import meshsurvey.core.hardware.HardwarePacks
import meshsurvey.core.hardware.PartSidecar
import meshsurvey.core.hardware.VisualLevel
import meshsurvey.core.util.Sha256
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The MeshSurvey 13 hardware pack that ships with the app reads, matches its file list and places modules on RAK19007. */
class BundledHardwareTest {
    @Test fun builtInPackLoadsWithAllItsParts() {
        val p = assertNotNull(BundledHardware.pack)
        assertEquals(BundledHardware.PACK_ID, p.id)
        assertEquals(150, p.items.size)
        assertTrue(!p.deviceOnly && p.checked)
        val base = p.items.first { it.id == "rak19007" }
        assertTrue(base.links.all { it.url.startsWith("https://") && !it.affiliate })
        assertNotNull(base.assets[VisualLevel.POPULATED])
        assertEquals(150, p.items.count { it.assets.isNotEmpty() })
        assertTrue(p.notes.any { it.startsWith("Comes with the app") })
    }

    @Test fun everyBundledFileMatchesItsListedChecksum() {
        val listing = assertNotNull(BundledHardware.read("files.txt")).decodeToString()
        val sums = listing.lineSequence().filter { it.isNotBlank() }.associate { it.substring(66) to it.substring(0, 64) }
        assertTrue(sums.size > 300)
        for ((path, sha) in sums) assertEquals(sha, Sha256.hex(assertNotNull(BundledHardware.read(path), path)), path)
        // Attribution travels with the derived files.
        listOf("credits/SOURCES.md", "credits/THREE-LICENSE.txt", "credits/adafruit/Adafruit-BME680-PCB.license", "credits/adafruit/Adafruit-BME680-PCB.md")
            .forEach { assertTrue(it in sums, "$it missing") }
    }

    @Test fun weatherRoverPartsSitOnTheBase() {
        val p = assertNotNull(BundledHardware.pack)
        val sc = p.sidecars.mapValues { PartSidecar.parse(it.value) }
        val base = sc.getValue("RAK19007")
        assertEquals(setOf("CORE", "A", "B", "IO", "C", "D"), base.slots.keys)
        assertEquals(listOf("D"), sc.getValue("RAK12500").allowedSlots)
        val m = Glb.read(assertNotNull(BundledHardware.read(assertNotNull(sc.getValue("RAK12500").modelFile))))
        assertTrue(m.triangles > 100)
        assertNotNull(BundledHardware.read("telemetry/profiles.json")); assertNotNull(BundledHardware.read("field/variants.json"))
        assertTrue(HardwarePacks.FORMAT.isNotEmpty())
    }

    @Test fun everySlotOfTheBaseListsItsModulesAndIsMarked() {
        val p = assertNotNull(BundledHardware.pack)
        val sc = p.sidecars.values.map { PartSidecar.parse(it) }
        val base = sc.first { it.sku == "RAK19007" }
        val mods = sc.filter { !it.isBase && it.mounts.isNotEmpty() }
        assertEquals(100, mods.size)
        val at = Assembly.slotAnchors(base, mods)
        assertEquals(base.slots.keys, at.keys)
        assertTrue(at.getValue("A")[1] > at.getValue("C")[1], "slot A (top) sits above slot C (underside)")
        for (slot in base.slots.keys) assertTrue(Assembly.choices(base, mods, slot, emptyMap()).all { it.fits }, slot)
        assertEquals(31, Assembly.choices(base, mods, "A", emptyMap()).size)
        // With a sensor in A, nothing that covers A can go in B, and the sensor can't be listed as fitting B twice over.
        val bme = mods.first { it.sku == "RAK1906" }
        val b = Assembly.choices(base, mods, "B", mapOf("A" to bme))
        assertTrue(b.any { it.fits })
        assertTrue(b.filter { !it.fits }.all { it.reason!!.contains("RAK1906") })
        // Every module still has a model to load when it's picked.
        for (m in mods) assertNotNull(BundledHardware.read(assertNotNull(m.modelFile, m.sku)), m.sku)
    }
}
