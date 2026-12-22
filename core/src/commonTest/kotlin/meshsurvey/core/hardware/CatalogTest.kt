package meshsurvey.core.hardware

import meshsurvey.core.util.Sha256
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CatalogTest {
    @Test
    fun builtInCatalogReadsCleanlyAndCoversEveryKind() {
        val parsed = HwJson.parse(BuiltInHardware.JSON, HwItem.BUILT_IN)
        assertEquals(emptyList(), parsed.problems)
        val cat = HardwareCatalog(listOf(parsed.items))
        assertEquals(parsed.items.size, cat.items.size, "ids are unique")
        for (c in listOf(HwCategory.BASEBOARD, HwCategory.CORE, HwCategory.MODULE, HwCategory.DEVICE, HwCategory.SOLAR_REPEATER,
            HwCategory.HANDHELD, HwCategory.DEV_BOARD, HwCategory.ANTENNA, HwCategory.FEEDLINE, HwCategory.BATTERY,
            HwCategory.SOLAR_PANEL, HwCategory.CHARGER, HwCategory.ENCLOSURE, HwCategory.MOUNT)) assertTrue(cat.inCategory(c).isNotEmpty(), "$c")
        assertEquals(listOf(60.0, 30.0), cat["rak19007"]!!.sizeMm!!.take(2))
        assertTrue(cat["rak12500"]!!.fitsWith.containsAll(listOf("rak19007:A", "rak19007:C")))
        assertEquals(22.0, cat["heltec-v3"]!!.radio!!.maxTxDbm)
        // nothing built in is an affiliate link, and nothing built in has a model or picture
        assertTrue(cat.items.flatMap { it.links }.none { it.affiliate })
        assertTrue(cat.items.all { it.assets.isEmpty() && it.icon == null })
        assertTrue(cat.search("t-echo").any { it.id == "lilygo-techo" })
        assertTrue(cat.search("sx1262", HwCategory.CORE).isNotEmpty())
    }

    @Test
    fun writeThenReadKeepsEveryField() {
        val src = HwJson.parse(BuiltInHardware.JSON, HwItem.BUILT_IN).items
        val again = HwJson.parse(HwJson.write(src), HwItem.BUILT_IN).items
        assertEquals(src, again)
    }

    @Test
    fun badEntriesAreSkippedWithAReasonAndTheRestKept() {
        val text = """{"items":[
            {"id":"ok-one","category":"antenna","model":"Thing","antenna":{"gainDbi":3}},
            {"id":"../bad","category":"antenna","model":"X"},
            {"id":"no-cat","category":"spaceship","model":"X"},
            {"id":"no-model","category":"antenna"},
            {"id":"bad-link","category":"antenna","model":"Y","links":[{"url":"http://plain.example"}],
             "assets":{"populated":{"path":"../x.glb"},"low":{"path":"ok/y.glb"}}}]}"""
        val p = HwJson.parse(text, "mine")
        assertEquals(listOf("ok-one", "bad-link"), p.items.map { it.id })
        assertEquals(3, p.problems.size)
        val y = p.items[1]
        assertTrue(y.links.isEmpty(), "only https links are kept")
        assertEquals(setOf(VisualLevel.LOW), y.assets.keys)
        assertEquals("mine", y.assets.getValue(VisualLevel.LOW).pack)
        assertTrue(HwJson.parse("not json", "x").problems.isNotEmpty())
    }

    @Test
    fun laterLayersAddToEarlierOnesWithoutLosingFigures() {
        val base = HwJson.parse(BuiltInHardware.JSON, HwItem.BUILT_IN).items
        val pack = HwJson.parse("""[{"id":"rak4631","category":"core","model":"RAK4631","assets":{"populated":{"path":"RAK4631.glb"}},
            "links":[{"label":"Shop","url":"https://shop.example/rak4631","affiliate":true}]}]""", "astra").items
        val cat = HardwareCatalog(listOf(base, pack))
        val r = cat["rak4631"]!!
        assertEquals(22.0, r.radio!!.maxTxDbm, "kept the built-in radio")
        assertEquals("astra", r.assets.getValue(VisualLevel.POPULATED).pack)
        assertTrue(r.links.any { it.affiliate } && r.links.any { !it.affiliate })
        assertEquals(base.size, cat.items.size)
    }

    private fun sha(b: ByteArray) = Sha256.hex(b)

    @Test
    fun ownPackIsCheckedAndDamageIsCaught() {
        val glb = TestGlb.box(floatArrayOf(0f, 0f, 0f), floatArrayOf(0.01f, 0.002f, 0.01f))
        val icon = byteArrayOf(1, 2, 3)
        fun manifest(glbSha: String) = """{"format":"meshsurvey-hardware-pack","id":"demo-pack","name":"Demo","version":2,"distribution":"device-only",
            "files":{"models/box.glb":"$glbSha","icons/box.png":"${sha(icon)}"},
            "items":[{"id":"demo-box","category":"module","manufacturer":"Demo","model":"Box","sizeMm":[10,10,2],
                "assets":{"populated":{"path":"models/box.glb"},"exploded":{"path":"models/missing.glb"}},"icon":"icons/box.png"}]}"""
        val files = mapOf("my-pack/pack.json" to manifest(sha(glb)).encodeToByteArray(), "my-pack/models/box.glb" to glb,
            "my-pack/icons/box.png" to icon, "my-pack/readme.py" to "print(1)".encodeToByteArray(), "my-pack/extra.txt" to byteArrayOf(9))
        val p = HardwarePacks.stage(files)
        assertEquals("demo-pack", p.id); assertEquals(2, p.version); assertTrue(p.deviceOnly); assertTrue(p.checked)
        assertEquals(setOf("models/box.glb", "icons/box.png"), p.files.keys)
        assertEquals("demo-pack", p.items.single().assets.getValue(VisualLevel.POPULATED).pack)
        assertTrue(p.notes.any { it.contains("readme.py") }, "scripts are left out and named")
        assertTrue(p.notes.any { it.contains("extra.txt") }, "unlisted files are left out and named")
        assertTrue(p.notes.any { it.contains("missing.glb") })
        assertTrue(p.sameAs(HardwarePacks.stage(files)), "importing again is the same pack")
        val again = HardwarePacks.fromRecord(HardwarePacks.record(p))!!
        assertEquals(p.items, again.items); assertEquals(p.files, again.files); assertTrue(again.sameAs(p))
        val bad = files + ("my-pack/pack.json" to manifest("0".repeat(64)).encodeToByteArray())
        assertTrue(assertFailsWith<HardwarePacks.Rejected> { HardwarePacks.stage(bad) }.message!!.contains("checksum"))
        assertFailsWith<HardwarePacks.Rejected> { HardwarePacks.stage(mapOf("../pack.json" to byteArrayOf())) }
        assertFailsWith<HardwarePacks.Rejected> { HardwarePacks.stage(mapOf("a.py" to byteArrayOf())) }
    }

    private fun sidecar(sku: String, slotType: String, extra: String = "") = """{"schemaVersion":2,"sku":"$sku","vendor":"RAKwireless","name":"WisBlock $sku",
        "slotType":"$slotType","baseSku":"RAK19007","allowedSlots":["A","C"],"sizeMm":{"width":10,"depth":23},"cadEnvelopeMm":{"width":10.1,"height":2.9,"depth":23.1},
        "glb":{"metersPerUnit":1},"chip":"ZOE-M8Q"$extra}"""

    @Test
    fun sidecarPackWithManifestBecomesCatalogEntries() {
        val sc = sidecar("RAK12500", "sensor").encodeToByteArray()
        val glb = TestGlb.box(floatArrayOf(0f, 0f, 0f), floatArrayOf(0.01f, 0.003f, 0.023f))
        val png = byteArrayOf(7, 7)
        val manifest = """{"packVersion":1,"requiresBase":"RAK19007","parts":["RAK12500"],"distribution":"device-only",
            "sha256":{"RAK12500.json":"${sha(sc)}","RAK12500.glb":"${sha(glb)}","RAK12500.png":"${sha(png)}"}}"""
        val p = HardwarePacks.stage(mapOf("Batch2-Field.json" to manifest.encodeToByteArray(), "RAK12500.json" to sc, "RAK12500.glb" to glb,
            "RAK12500.png" to png, "CLAUDE.md" to byteArrayOf(1), "verify.py" to byteArrayOf(1)))
        assertEquals("Batch2-Field", p.id); assertTrue(p.checked); assertTrue(p.deviceOnly)
        val i = p.items.single()
        assertEquals("rak12500", i.id); assertEquals(HwCategory.MODULE, i.category); assertEquals("RAKwireless", i.manufacturer)
        assertEquals(listOf(10.0, 23.0, 2.9), i.sizeMm)
        assertEquals(listOf("rak19007:A", "rak19007:C"), i.fitsWith)
        assertEquals("RAK12500.glb", i.assets.getValue(VisualLevel.POPULATED).path)
        assertEquals("Batch2-Field", i.assets.getValue(VisualLevel.POPULATED).pack)
        assertEquals("RAK12500.png", i.icon)
        assertNotNull(p.sidecars["RAK12500"])
        assertTrue("CLAUDE.md" !in p.files.keys)
        val wrong = mapOf("Batch2-Field.json" to manifest.encodeToByteArray(), "RAK12500.json" to sc, "RAK12500.glb" to glb + byteArrayOf(0), "RAK12500.png" to png)
        assertFailsWith<HardwarePacks.Rejected> { HardwarePacks.stage(wrong) }
    }

    @Test
    fun looseSidecarsWorkButSayTheyWerentChecked() {
        val base = sidecar("RAK19007", "base", ""","slots":{"A":{"side":"top","moduleToBaseMeters":[[1,0,0,0],[0,1,0,0],[0,0,1,0],[0,0,0,1]]}}""")
        val p = HardwarePacks.stage(mapOf("RAK19007.json" to base.encodeToByteArray(), "notes.txt" to byteArrayOf(1)))
        assertEquals(HwCategory.BASEBOARD, p.items.single().category)
        assertTrue(!p.checked && p.notes.any { it.contains("checksums") })
        assertTrue(p.notes.any { it.contains("no .glb") })
        assertNull(p.items.single().icon)
        assertFailsWith<HardwarePacks.Rejected> { HardwarePacks.stage(mapOf("notes.txt" to byteArrayOf(1))) }
    }
}
