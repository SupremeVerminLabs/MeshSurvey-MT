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
        listOf("credits/SOURCES.md", "credits/THREE-LICENSE.txt", "credits/adafruit/Adafruit-BME680-PCB.license", "credits/adafruit/Adafruit-BME680-PCB.md", "bases/RAK19010.json", "hardware/RAK12500-standard.glb")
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

    @Test fun everyBaseListsItsModulesAndIsMarked() {
        val p = assertNotNull(BundledHardware.pack)
        val sc = p.sidecars.values.map { PartSidecar.parse(it) }
        val bases = sc.filter { it.slots.isNotEmpty() }
        assertEquals(setOf("RAK19001", "RAK19003", "RAK19007", "RAK19009", "RAK19010", "RAK19011", "RAK19026"), bases.map { it.sku }.toSet())
        val mods = sc.filter { !it.isBase }
        for (base in bases) {
            val at = Assembly.slotAnchors(base, mods)
            assertEquals(base.slots.keys, at.keys, base.sku)
            for (slot in base.slots.keys) {
                val c = Assembly.choices(base, mods, slot, emptyMap())
                assertTrue(c.isNotEmpty(), "${base.sku} $slot lists nothing")
                if (base.previewOnly) assertTrue(c.none { it.fits }, "${base.sku} is look-only")
            }
        }
        val b07 = bases.first { it.sku == "RAK19007" }
        assertTrue(Assembly.slotAnchors(b07, mods).let { it.getValue("A")[1] > it.getValue("C")[1] }, "slot A (top) sits above slot C (underside)")
        // RAK13302 is locked on RAK19007's IO (it needs a RAK3401 core), with the pack's reason.
        val io = Assembly.choices(b07, mods, "IO", emptyMap()).first { it.module.sku == "RAK13302" }
        assertTrue(io.reason!!.contains("RAK3401"))
        // On RAK19010 a GNSS board in A also covers B, so nothing else can go in B and the reason names it.
        val b10 = bases.first { it.sku == "RAK19010" }
        val gnss = mods.first { it.sku == "RAK12500" }
        assertEquals(listOf("A", "B"), Assembly.reserves(b10, gnss, "A"))
        val withGnss = Assembly.place(b10, gnss, "A", emptyMap()).first
        assertTrue(Assembly.choices(b10, mods, "B", withGnss).all { it.reason == "Slot B is already taken by RAK12500" })
        // The power boards go only on the bases with a POWER slot, never on RAK19007.
        val power = mods.first { it.sku == "RAK19012" }
        assertTrue(b07.slots.keys.all { Assembly.fitReason(b07, power, it) != null })
        assertNotNull(Assembly.mountOf(bases.first { it.sku == "RAK19009" }, power, "POWER"))
        // Every module still has a lite model to fall back on, and the sharper tier reads with the app's own reader.
        for (m in mods) assertNotNull(BundledHardware.read(assertNotNull(m.modelFile, m.sku)), m.sku)
        val std = p.items.first { it.id == "rak12500" }.assets.getValue(meshsurvey.core.hardware.VisualLevel.POPULATED)
        assertTrue(std.path.endsWith("-standard.glb"))
        assertEquals(42158, Glb.read(assertNotNull(BundledHardware.read(std.path))).triangles)
    }

    @Test fun everySharperModelDecodesWithAllItsTriangles() {
        val index = kotlinx.serialization.json.Json.parseToJsonElement(assertNotNull(BundledHardware.read("hardware/index.json")).decodeToString())
        var n = 0
        for (r in (index as kotlinx.serialization.json.JsonArray)) {
            val std = ((r as kotlinx.serialization.json.JsonObject)["lods"] as? kotlinx.serialization.json.JsonObject)?.get("standard") as? kotlinx.serialization.json.JsonObject ?: continue
            val file = (std["file"] as kotlinx.serialization.json.JsonPrimitive).content
            val want = (std["triangles"] as kotlinx.serialization.json.JsonPrimitive).content.toDouble().toInt()
            val m = Glb.read(assertNotNull(BundledHardware.read("hardware/$file"), file))
            assertEquals(want, m.triangles, file)
            assertTrue(m.warnings.none { it.contains("whole numbers") || it.contains("not read") }, "$file: ${m.warnings}")
            n++
        }
        assertEquals(150, n)
    }
}
