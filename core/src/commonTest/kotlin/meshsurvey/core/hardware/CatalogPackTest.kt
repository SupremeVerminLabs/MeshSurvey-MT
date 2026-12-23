package meshsurvey.core.hardware

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import meshsurvey.core.util.Sha256
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The catalog hand-off layout (Astra packs 12 and 13), with made-up parts only. */
class CatalogPackTest {
    private fun box(w: Double, h: Double, d: Double, y0: Double = 0.0): ByteArray {
        val x = w / 2000; val z = d / 2000; val y1 = y0 / 1000; val y2 = (y0 + h) / 1000
        val c = listOf(doubleArrayOf(-x, y1, -z), doubleArrayOf(x, y1, -z), doubleArrayOf(x, y1, z), doubleArrayOf(-x, y1, z),
            doubleArrayOf(-x, y2, -z), doubleArrayOf(x, y2, -z), doubleArrayOf(x, y2, z), doubleArrayOf(-x, y2, z))
        val faces = listOf(intArrayOf(0, 1, 2), intArrayOf(0, 2, 3), intArrayOf(4, 6, 5), intArrayOf(4, 7, 6))
        val pos = FloatArray(faces.size * 9); val idx = IntArray(faces.size * 3) { it }
        faces.forEachIndexed { f, t -> t.forEachIndexed { k, v -> for (a in 0..2) pos[f * 9 + k * 3 + a] = c[v][a].toFloat() } }
        val m = GlbModel(listOf(GlbPrimitive(pos, idx, 0)), listOf(GlbMaterial("pcb", 0.1f, 0.4f, 0.2f, 1f, 0f, 0.5f)), emptyList(), null)
        return GlbWriter.write(PartScene().apply { add(m) })
    }

    private val baseGlb = box(60.0, 1.6, 30.0)
    private val modGlb = box(10.0, 2.0, 10.0)
    private val coreGlb = box(20.0, 4.0, 30.0)

    private val flipD = "[[1,0,0,0.01],[0,-1,0,0],[0,0,-1,0],[0,0,0,1]]"
    private val upA = "[[1,0,0,-0.01],[0,1,0,0.0016],[0,0,1,0],[0,0,0,1]]"

    private fun index(baseSha: String = Sha256.hex(baseGlb)) = """[
      {"id":"BASE1","vendor":"Example","name":"BASE1 · Test base","category":"Baseboards","sourceDimensionsXYZmm":[60,1.6,30],
       "lods":{"lite":{"file":"BASE1-lite.glb","sha256":"$baseSha"}},"thumbnail":"BASE1-card.webp","mounts":{},
       "productUrl":"https://example.com/base1","cadUrl":"https://example.com/base1.stp","physicalCheck":false,"manufacturerApproved":false},
      {"id":"MOD1","vendor":"Example","name":"MOD1 · Test sensor","category":"Sensors","sourceDimensionsXYZmm":[10,2,10],
       "lods":{"lite":{"file":"MOD1-lite.glb"}},"mounts":{"A":$upA,"D":$flipD},"productUrl":"http://not-https.example.com/x"},
      {"id":"CORE1","vendor":"Example","name":"CORE1 · Test core","category":"Cores","lods":{"lite":{"file":"CORE1-lite.glb"}},
       "mounts":{"CORE":[[1,0,0,0],[0,1,0,0.0016],[0,0,1,0],[0,0,0,1]]}},
      {"id":"ada1","vendor":"Adafruit","name":"Thing · #1","category":"Wired telemetry","sourceDimensionsXYZmm":[25.4,4.7,17.8],
       "telemetry":{"assumedAddress":"0x77","license":"Example credit"}},
      {"id":"MOD1","vendor":"Duplicate","category":"Sensors"}
    ]"""

    private fun files(idx: String = index()): MutableMap<String, ByteArray> {
        val f = linkedMapOf(
            "manifest.json" to """{"version":13,"catalog":"hardware/index.json","base":"BASE1","slots":{"CORE":["CORE1"],"A":["MOD1"],"D":["MOD1"]}}""".encodeToByteArray(),
            "hardware/index.json" to idx.encodeToByteArray(),
            "hardware/BASE1-lite.glb" to baseGlb, "hardware/MOD1-lite.glb" to modGlb, "hardware/CORE1-lite.glb" to coreGlb,
            "hardware/BASE1-card.webp" to byteArrayOf(1, 2, 3), "hardware/BASE1-detail.glb" to box(1.0, 1.0, 1.0),
            "hardware/BASE1.json" to "{}".encodeToByteArray(),
            "telemetry/profiles.json" to "{}".encodeToByteArray(), "telemetry/builds.json" to
                """[{"name":"Weather","slots":{"CORE":"CORE1","D":"MOD1"},"goal":"Log weather."}]""".encodeToByteArray(),
            "field/Shell.glb" to box(150.0, 50.0, 100.0), "credits/SOURCES.md" to "credits".encodeToByteArray(),
            "verify.py" to "print('never run')".encodeToByteArray(), "telemetry/x.svg" to "<svg/>".encodeToByteArray(),
        )
        f["SHA256SUMS.txt"] = f.entries.joinToString("\n") { "${Sha256.hex(it.value)}  ${it.key}" }.encodeToByteArray()
        return f
    }

    @Test fun readsTheCatalogAsADeviceOnlyCheckedPack() {
        val p = HardwarePacks.stage(files())
        assertEquals("catalog-13", p.id); assertTrue(p.deviceOnly); assertTrue(p.checked)
        assertEquals(listOf("base1", "mod1", "core1", "ada1"), p.items.map { it.id })
        val base = p.items[0]
        assertEquals(HwCategory.BASEBOARD, base.category); assertEquals("Test base", base.summary)
        assertEquals(listOf(60.0, 30.0, 1.6), base.sizeMm) // width, depth, height from X, Z, Y
        assertEquals(listOf("https://example.com/base1", "https://example.com/base1.stp"), base.links.map { it.url })
        assertTrue(base.links.none { it.affiliate })
        assertEquals("hardware/BASE1-lite.glb", base.assets[VisualLevel.POPULATED]?.path)
        assertEquals("hardware/BASE1-card.webp", base.icon)
        assertTrue(base.notes.contains("not checked against a real board and not approved by the maker"))
        assertTrue(p.items[1].links.isEmpty()) // plain http links are dropped
        assertEquals(listOf("base1:A", "base1:D"), p.items[1].fitsWith)
        assertEquals(HwCategory.CORE, p.items[2].category)
        assertTrue("i2c:0x77" in p.items[3].tags && "wired-telemetry" in p.items[3].tags)
        assertTrue(p.items[3].notes.contains("Example credit"))
        // Kept: what screens use. Left out: higher detail, per-part copies, scripts, drawings.
        assertTrue("telemetry/builds.json" in p.files && "field/Shell.glb" in p.files && "credits/SOURCES.md" in p.files)
        assertTrue("hardware/BASE1-detail.glb" !in p.files && "hardware/BASE1.json" !in p.files && "verify.py" !in p.files)
        assertTrue(p.notes.any { it.startsWith("MOD1 appears twice") })
        assertTrue(p.notes.any { it.startsWith("Left out 2 file(s) this app doesn't use") }, p.notes.toString())
    }

    @Test fun damagedFilesAreRefused() {
        val f = files(); f["hardware/MOD1-lite.glb"] = box(11.0, 2.0, 10.0)
        assertFailsWith<HardwarePacks.Rejected> { HardwarePacks.stage(f) }
        // A record's own checksum is checked even without the list.
        val g = files(index(baseSha = "0".repeat(64))); g.remove("SHA256SUMS.txt")
        assertTrue(assertFailsWith<HardwarePacks.Rejected> { HardwarePacks.stage(g) }.message!!.contains("catalog record"))
        val h = files(); h.remove("SHA256SUMS.txt")
        val p = HardwarePacks.stage(h)
        assertTrue(!p.checked); assertTrue(p.notes.any { it.startsWith("No SHA256SUMS list") })
    }

    @Test fun modulesUseTheirOwnSlotTransformsOnTheBase() {
        val p = HardwarePacks.stage(files())
        val sc = p.sidecars.mapValues { PartSidecar.parse(it.value) }
        val base = sc.getValue("BASE1"); val mod = sc.getValue("MOD1"); val core = sc.getValue("CORE1")
        assertEquals(listOf("CORE", "A", "D"), base.slots.keys.toList())
        assertEquals("bottom", base.slots.getValue("D").side)
        assertEquals(listOf("A", "D"), mod.allowedSlots); assertEquals("hardware/MOD1-lite.glb", mod.modelFile)
        assertEquals(listOf("A", "D"), Assembly.usableSlots(base, mod))
        assertNull(Assembly.fitReason(base, core, "CORE"))
        assertNotNull(Assembly.fitReason(base, mod, "CORE"))
        var placed = Assembly.place(base, core, "CORE", emptyMap()).first
        placed = Assembly.place(base, mod, "D", placed).first
        fun part(s: PartSidecar) = BuilderPart(Glb.read(p.files.keys.first { it == s.modelFile }.let { files().getValue(it) }), s)
        val scene = Assembly.scene(part(base), placed.mapValues { part(it.value) })
        val (lo, hi) = Glb.read(GlbWriter.write(scene)).bounds
        // The D module is flipped under the board: it reaches 2 mm below it.
        assertTrue(abs(lo[1] * 1000 + 2.0) < 0.01, "${lo[1]}"); assertTrue(abs(hi[1] * 1000 - 5.6) < 0.01, "${hi[1]}")
        assertTrue(Assembly.notes(base, placed).any { it.startsWith("Mount transforms come from the pack") })
    }

    @Test fun buildsStackSlottedModulesAndExportThem() {
        val p = HardwarePacks.stage(files())
        val cat = HardwareCatalog(listOf(p.items))
        val recipes = CatalogRecipes.builds(files().getValue("telemetry/builds.json").decodeToString(), "base1", 5L)
        val b = recipes.single()
        assertEquals("Weather (example)", b.name); assertTrue(b.id.startsWith("example-1-"))
        assertEquals(listOf(BuildLine("base1"), BuildLine("core1", slot = "CORE"), BuildLine("mod1", slot = "D")), b.lines)
        val sc = p.sidecars.mapValues { PartSidecar.parse(it.value) }
        val mounts = mapOf("core1" to sc.getValue("CORE1").mounts, "mod1" to sc.getValue("MOD1").mounts)
        val models = listOf("base1" to baseGlb, "core1" to coreGlb, "mod1" to modGlb).associate { (id, bytes) ->
            id to (Glb.read(bytes) to cat[id]!!.assets.getValue(VisualLevel.POPULATED)) }
        val scene = BuildScene.scene(b, cat, VisualLevel.POPULATED, BuildScene.Layout.ASSEMBLED, BuildScene.Models(models, mounts))
        val (lo, hi) = Glb.read(GlbWriter.write(scene)).bounds
        // One stack: as wide as the base, from the flipped module under it to the core on top (case floor 4 mm up).
        assertTrue(abs((hi[0] - lo[0]) * 1000 - 60.0) < 0.5, "${(hi[0] - lo[0]) * 1000}")
        assertTrue(abs(lo[1] * 1000 - 2.0) < 0.01 && abs(hi[1] * 1000 - 9.6) < 0.01, "${lo[1]} ${hi[1]}")
        val out = Json.parseToJsonElement(BuildExport.json(b, cat) { mounts[it] ?: emptyMap() }).jsonObject
        assertEquals("base1", out["base"]!!.jsonPrimitive.content)
        val parts = out["parts"]!!.jsonArray
        assertEquals(3, parts.size)
        val mod = parts.first { (it as JsonObject)["id"]!!.jsonPrimitive.content == "mod1" }.jsonObject
        val m = mod["slots"]!!.jsonArray.single().jsonObject["matrix"] as JsonArray
        assertEquals("-1.0", m[1].jsonArray[1].jsonPrimitive.content)
        assertEquals(emptyList(), BuildExport.warnings(b))
        val high = NodeBuild("h", "High", listOf(BuildLine("rak19007"), BuildLine("rak13302", slot = "IO")))
        assertTrue(BuildExport.warnings(high).single().startsWith("RAK13302 only works with a RAK3401 core"))
        assertTrue(BuildExport.warnings(high.copy(lines = high.lines + BuildLine("rak3401"))).isEmpty())
    }
}
