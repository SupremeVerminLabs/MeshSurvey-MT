package meshsurvey.core.hardware

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Preview pictures for the hardware pack: the part alone (four angles, axis gizmo) and on a base slot. In CI it draws the
 * built-in test box. With -Dpart.dir=<folder holding SKU.glb and SKU.json> (and optional -Dpart.sku, -Dpart.out) it draws a
 * real part, for checks sent back to whoever made the model. Third-party models are never stored in this repository.
 */
class PartPreviewRenderTest {
    private val out = File(System.getProperty("part.out") ?: "build/part-captures").apply { mkdirs() }

    @Test
    fun previewPictures() {
        val dir = System.getProperty("part.dir")?.let(::File)
        val sku = System.getProperty("part.sku") ?: "RAK1906"
        val (glb, json) = if (dir != null) File(dir, "$sku.glb").readBytes() to File(dir, "$sku.json").readText()
            else TestGlb.box(floatArrayOf(-0.005f, 0f, -0.0019f), floatArrayOf(0.005f, 0.0023f, 0.0083f)) to SAMPLE_SIDECAR
        val model = Glb.read(glb); val side = PartSidecar.parse(json)
        val report = PartCheck.report(model, side)
        val tag = if (dir != null) side.sku else "testbox"
        File(out, "$tag-report.txt").writeText(report.lines().joinToString("\n") + "\n")
        println("PART-REPORT $tag\n" + report.lines().joinToString("\n"))

        val alone = PartPreview.alone(model, side)
        val views = listOf(Triple("iso", 35.0, 30.0), Triple("top", 0.0, 90.0), Triple("front", 0.0, 0.0), Triple("under", 0.0, -90.0))
        for ((name, az, el) in views) {
            val (centre, ppmm) = SoftRender.fit(alone, az, el, 900, 700, 0.16)
            val img = SoftRender.render(alone, PartCamera(centre, az, el, ppmm), 900, 700, 2, gizmoMm = 6.0)
            save(img, "$tag-alone-$name", listOf("${side.sku} alone · $name view · ${"%.1f".format(ppmm)} px/mm · scale 1 (metres)",
                "Axes at the model origin: X red, Y green, Z blue (6 mm)"), ppmm)
        }

        val mount = PartCheck.mount(model, side, "A") ?: return
        val base = PartCheck.RAK19007
        val onBase = PartPreview.onSlot(model, side, mount, base)
        for ((name, az, el, zoom) in listOf(Quad("iso", 35.0, 32.0, false), Quad("top", 0.0, 90.0, false), Quad("slot-close", 35.0, 32.0, true))) {
            val (centre, ppmm) = if (zoom) doubleArrayOf(mount.positionM[0], mount.positionM[1], mount.positionM[2] - 0.004) to 40.0
                else SoftRender.fit(onBase, az, el, 1000, 700, 0.08)
            val img = SoftRender.render(onBase, PartCamera(centre, az, el, ppmm), 1000, 700, 2, gizmoMm = if (zoom) 6.0 else 10.0)
            save(img, "$tag-slotA-$name", listOf("${side.sku} on ${base.sku} slot A (placeholder board) · $name · turned ${mount.yawDeg}° about +Y",
                "Axes at the base origin (STEP lower-left corner): X red, Y green, Z blue") + mount.notes, ppmm)
        }
        assertTrue(out.listFiles()!!.any { it.name.endsWith(".png") })
    }

    /**
     * Schema 2 assembly: base plus modules on their slots. With -Dpart.dir holding the RAK19007 base and any of the pack's
     * modules, it draws each arrangement below whose parts are all there, top and underneath. In CI it draws a test base and box.
     */
    @Test
    fun assemblyPictures() {
        val dir = System.getProperty("part.dir")?.let(::File)
        fun load(sku: String) = BuilderPart(Glb.read(File(dir, "$sku.glb").readBytes()), PartSidecar.parse(File(dir, "$sku.json").readText()))
        val real = dir != null && File(dir, "RAK19007.json").exists()
        val base = if (real) load("RAK19007") else BuilderPart(Glb.read(TestGlb.box(floatArrayOf(0f, -0.001f, -0.03f), floatArrayOf(0.06f, 0.001f, 0f))),
            PartSidecar.parse(SAMPLE_BASE))
        val parts = if (real) dir!!.listFiles()!!.filter { it.name.endsWith(".glb") && it.name != "RAK19007.glb" && File(dir, it.nameWithoutExtension + ".json").exists() }
            .map { load(it.nameWithoutExtension) }.associateBy { it.sku }
            else listOf(BuilderPart(Glb.read(TestGlb.box(floatArrayOf(-0.005f, 0f, -0.0019f), floatArrayOf(0.005f, 0.0023f, 0.0083f))),
                PartSidecar.parse(SAMPLE_MODULE))).associateBy { it.sku }
        val tag = if (real) base.sku else "testbase"
        val builds = if (real) listOf(
            "pilot" to listOf("RAK4631" to "CORE", "RAK1906" to "A"),
            "pilot-C" to listOf("RAK1906" to "C"), "pilot-D" to listOf("RAK1906" to "D"),
            "field" to listOf("RAK4631" to "CORE", "RAK12500" to "A", "RAK1904" to "C", "RAK1901" to "D"),
            "gnss-C" to listOf("RAK4631" to "CORE", "RAK12500" to "C", "RAK1902" to "B", "RAK1905" to "A", "RAK12019" to "D"),
            "rp2040" to listOf("RAK11310" to "CORE", "RAK12002" to "A", "RAK12010" to "B", "RAK1903" to "C"),
        ).filter { (_, l) -> l.all { it.first in parts } }
            else listOf("one" to listOf("TESTBOX" to "A"), "one-C" to listOf("TESTBOX" to "C"))
        val report = mutableListOf<String>()
        for ((name, picks) in builds) {
            var placed = emptyMap<String, PartSidecar>()
            for ((sku, slot) in picks) {
                val (next, bumped) = Assembly.place(base.sidecar, parts.getValue(sku).sidecar, slot, placed)
                assertTrue(bumped.isEmpty(), "$name: placing $sku in $slot took off $bumped"); placed = next
            }
            val scene = Assembly.scene(base, placed.mapValues { parts.getValue(it.value.sku) })
            val notes = Assembly.notes(base.sidecar, placed)
            val hasTop = placed.keys.any { base.sidecar.slots[it]?.side != "bottom" }
            val hasUnder = placed.keys.any { base.sidecar.slots[it]?.side == "bottom" }
            val views = buildList { if (hasTop) add("top" to (35.0 to 32.0)); if (hasUnder) add("under" to (35.0 to -32.0)) }
            for ((view, angle) in views) {
                val (az, el) = angle
                val (centre, ppmm) = SoftRender.fit(scene, az, el, 1000, 760, 0.08)
                val img = SoftRender.render(scene, PartCamera(centre, az, el, ppmm), 1000, 760, 2, gizmoMm = 10.0)
                save(img, "$tag-build-$name-$view", listOf("${base.sku} with ${placed.entries.joinToString { "${it.value.sku} in ${it.key}" }} · $view",
                    "Axes at the base origin: X red, Y green, Z blue (10 mm)") + notes, ppmm)
            }
            report += "$name: " + notes.joinToString("; ")
        }
        File(out, "$tag-assembly-report.txt").writeText(report.joinToString("\n") + "\n")
        println("ASSEMBLY $tag\n" + report.joinToString("\n"))
        assertTrue(report.isNotEmpty())
    }

    /** Plain shapes for built-in catalog entries at every visual level (no vendor files involved), for CI pictures. */
    @Test
    fun catalogPlaceholders() {
        val cat = HardwareCatalog(listOf(BuiltInHardware.items))
        val picks = listOf("rak19007", "heltec-v3", "wismesh-repeater-mini", "ant-omni-5", "solar-5w", "batt-18650-3000")
        val notes = mutableListOf<String>()
        for (id in picks) {
            val item = cat[id]!!
            for (level in listOf(VisualLevel.BARE, VisualLevel.POPULATED, VisualLevel.EXPLODED, VisualLevel.TRANSPARENT, VisualLevel.DEPLOYED)) {
                val scene = HwVisuals.placeholder(item, level)
                assertTrue(scene.n > 0, "$id $level draws something")
                if (id in setOf("rak19007", "heltec-v3", "wismesh-repeater-mini") || level == VisualLevel.POPULATED) {
                    val (centre, ppmm) = SoftRender.fit(scene, 35.0, 30.0, 480, 360, 0.1)
                    val img = SoftRender.render(scene, PartCamera(centre, 35.0, 30.0, ppmm), 480, 360, 2, gizmoMm = 10.0)
                    save(img, "catalog-$id-${level.name.lowercase()}", listOf("${item.name} · ${level.label}") + listOfNotNull(HwVisuals.placeholderNote(item)), ppmm)
                }
            }
            notes += "${item.id}: ${HwVisuals.drawSizeMm(item).joinToString(" x ")} mm" + (HwVisuals.placeholderNote(item)?.let { " ($it)" } ?: "")
        }
        File(out, "catalog-report.txt").writeText(notes.joinToString("\n") + "\n")
    }

    /** A catalog build (no vendor files) side by side and put together, for CI pictures. */
    @Test
    fun buildPictures() {
        val cat = HardwareCatalog(listOf(BuiltInHardware.items))
        val build = NodeBuild("ci", "Ridge repeater", listOf(BuildLine("rak19007"), BuildLine("rak4631"), BuildLine("rak1906"),
            BuildLine("ant-omni-5"), BuildLine("coax-lmr240", metres = 0.5), BuildLine("batt-18650-3000", qty = 2), BuildLine("solar-5w"),
            BuildLine("chg-mppt"), BuildLine("box-ip65-small"), BuildLine("mount-pole-clamp")), antennaHeightM = 6.0)
        val perf = BuildPerformance.run(build, cat)
        val lines = perf.figures.map { f -> "${f.label}: " + (f.value?.let { v -> "%.2f %s".format(v, f.unit) } ?: "not known" + f.missing.firstOrNull()?.let { " (needs $it)" }.orEmpty()) }
        for ((name, layout, level) in listOf(Triple("bench", BuildScene.Layout.BENCH, VisualLevel.POPULATED),
            Triple("together", BuildScene.Layout.ASSEMBLED, VisualLevel.TRANSPARENT), Triple("installed", BuildScene.Layout.ASSEMBLED, VisualLevel.DEPLOYED))) {
            val scene = BuildScene.scene(build, cat, level, layout)
            val (az, el) = if (layout == BuildScene.Layout.BENCH) 20.0 to 55.0 else 35.0 to 20.0
            val (centre, ppmm) = SoftRender.fit(scene, az, el, 900, 700, 0.12)
            val img = SoftRender.render(scene, PartCamera(centre, az, el, ppmm), 900, 700, 2, gizmoMm = 20.0)
            save(img, "build-$name", listOf("${build.name} · ${layout.label} · ${level.label}"), ppmm)
        }
        File(out, "build-report.txt").writeText((lines + perf.notes).joinToString("\n") + "\n")
    }

    private data class Quad(val name: String, val az: Double, val el: Double, val zoom: Boolean)

    private fun save(img: PartImage, name: String, caption: List<String>, ppmm: Double) {
        val pad = 18 + 17 * caption.size
        val bi = BufferedImage(img.width, img.height + pad, BufferedImage.TYPE_INT_ARGB)
        bi.setRGB(0, 0, img.width, img.height, img.argb, 0, img.width)
        val g = bi.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        img.gizmo?.let { gz ->
            g.font = Font(Font.SANS_SERIF, Font.BOLD, 18)
            listOf("X" to Color(200, 20, 15), "Y" to Color(10, 130, 20), "Z" to Color(15, 50, 210)).forEachIndexed { i, (l, c) ->
                val dx = gz[2 + i * 2] - gz[0]; val dy = gz[3 + i * 2] - gz[1]; val len = kotlin.math.hypot(dx, dy)
                if (len > 3) { g.color = c; g.drawString(l, gz[2 + i * 2] + dx / len * 12 - 6, gz[3 + i * 2] + dy / len * 12 + 6) }
            }
        }
        // 1 mm or 10 mm scale bar
        val barMm = if (ppmm * 10 < img.width * 0.4) 10 else 1
        val bar = (ppmm * barMm).toInt()
        g.color = Color(30, 30, 30); g.stroke = BasicStroke(3f)
        g.drawLine(20, img.height - 20, 20 + bar, img.height - 20); g.drawLine(20, img.height - 26, 20, img.height - 14); g.drawLine(20 + bar, img.height - 26, 20 + bar, img.height - 14)
        g.font = Font(Font.SANS_SERIF, Font.PLAIN, 14); g.drawString("$barMm mm", 26 + bar, img.height - 15)
        g.color = Color(245, 245, 242); g.fillRect(0, img.height, img.width, pad)
        g.color = Color(25, 25, 25); g.font = Font(Font.SANS_SERIF, Font.PLAIN, 13)
        caption.forEachIndexed { i, line -> g.drawString(line, 10, img.height + 18 + i * 17) }
        g.dispose()
        ImageIO.write(bi, "png", File(out, "$name.png"))
    }

    private companion object {
        const val SAMPLE_BASE = """{"schemaVersion":2,"sku":"TESTBASE","slotType":"base","allowedSlots":[],"glb":{"metersPerUnit":1},
            "slots":{"A":{"side":"top","status":"test","moduleToBaseMeters":[[-1,0,0,0.0392501],[0,1,0,0.0011711],[0,0,-1,-0.0018001],[0,0,0,1]]},
            "C":{"side":"bottom","status":"test","moduleToBaseMeters":[[1,0,0,0.0392501],[0,-1,0,-0.0001246],[0,0,-1,-0.0018001],[0,0,0,1]]}}}"""
        const val SAMPLE_MODULE = """{"schemaVersion":2,"sku":"TESTBOX","baseSku":"TESTBASE","allowedSlots":["A","C"],"glb":{"metersPerUnit":1}}"""
        const val SAMPLE_SIDECAR = """{"schemaVersion":1,"sku":"TESTBOX","name":"Test box","sizeMm":{"width":10,"depth":10,"pcbThickness":0.75},
            "cadEnvelopeMm":{"width":10,"depth":10.2,"height":2.3},"glb":{"metersPerUnit":1,"boundsMm":[[-5,0,-1.9],[5,2.3,8.3]]},
            "baseExample":{"sku":"RAK19007","slotCentersMm":{"A":[39.2501,1.8001,1.7911]},"mountTransformVerified":false,"allowedSlots":null}}"""
    }
}
