package meshsurvey.ui.builder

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
}
