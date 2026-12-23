package meshsurvey.ui.builder

import kotlinx.coroutines.runBlocking
import meshsurvey.core.hardware.HwCategory
import meshsurvey.core.hardware.StepImport
import meshsurvey.core.hardware.VisualLevel
import meshsurvey.ui.PickedFile
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The STEP tool against stand-in converters written in Python (skipped where Python isn't installed). */
class StepPacksTest {
    private val python: String? = listOf("python3", "python").firstOrNull { p ->
        runCatching { ProcessBuilder(p, "--version").redirectErrorStream(true).start().waitFor() == 0 }.getOrDefault(false)
    }
    private val step = PickedFile("RAK test board.step") { "ISO-10303-21; not a real model".encodeToByteArray() }
    private val opts = StepImport.Options()

    private fun objWriter(py: String) =
        "$py -I -c \"import sys; open(sys.argv[2], 'w').write('v 0 0 0\\nv 60 0 0\\nv 60 30 0\\nv 0 0 2\\nf 1 2 3\\nf 1 2 4\\n')\" {in} {out}.obj"

    @Test fun ownConverterMakesADeviceOnlyPackThatInstalls() = runBlocking {
        val py = python ?: return@runBlocking
        val tool = DesktopStepImport()
        val custom = objWriter(py)
        assertTrue(tool.check(custom).ready)
        assertFalse(tool.check("$py {in}").ready)
        val stray = PickedFile("notes.txt") { "x".encodeToByteArray() }
        val r = StepPackMaker.make(tool, listOf(step, stray), "Bench parts", "RAKwireless", HwCategory.BASEBOARD, opts, custom, "Dec 22, 2026") {}
        assertEquals(1, r.parts, r.report.toString())
        assertTrue(r.report.any { it.startsWith("notes.txt: skipped") })
        assertTrue(r.report.any { it.startsWith("RAK test board.step: 60 × 30 × 2.0 mm") }, r.report.toString())
        val dir = Files.createTempDirectory("packs").toFile()
        val store = FilePackStore(dir)
        val installed = store.install(r.files!!.map { (n, b) -> PickedFile(n) { b } })
        assertTrue(installed.pack.deviceOnly); assertTrue(installed.pack.checked)
        val item = installed.pack.items.single()
        assertEquals("step-bench-parts.RAK-test-board", item.id)
        assertEquals("RAK-test-board.glb", item.assets[VisualLevel.POPULATED]?.path)
        assertTrue(store.read(installed.pack.id, "RAK-test-board.glb")!!.size > 100)
        dir.deleteRecursively()
    }

    @Test fun converterFailuresAndTimeoutsAreReportedPlainly() = runBlocking {
        val py = python ?: return@runBlocking
        val failing = "$py -I -c \"import sys; print('could not mesh'); sys.exit(2)\" {in} {out}"
        val r = StepPackMaker.make(DesktopStepImport(), listOf(step), "x", "", HwCategory.MODULE, opts, failing, "today") {}
        assertNull(r.files)
        assertTrue(r.report.single().contains("code 2: could not mesh"), r.report.toString())
        val slow = "$py -I -c \"import time; time.sleep(30)\" {in} {out}"
        val t = StepPackMaker.make(DesktopStepImport(timeoutSeconds = 2), listOf(step), "x", "", HwCategory.MODULE, opts, slow, "today") {}
        assertTrue(t.report.single().contains("longer than 2 seconds"), t.report.toString())
        val missing = StepPackMaker.make(DesktopStepImport(), listOf(step), "x", "", HwCategory.MODULE, opts, "no-such-converter-xyz {in} {out}", "today") {}
        assertTrue(missing.report.single().contains("couldn't be started"), missing.report.toString())
    }

    /** Runs only where Python has cascadio (not in CI): a made-up STEP file all the way to an upright, real-size model. */
    @Test fun cascadioConvertsASyntheticStepFile() = runBlocking {
        val tool = DesktopStepImport()
        if (!tool.check(null).ready) return@runBlocking
        val bytes = javaClass.getResourceAsStream("/step/synthetic-board.step")!!.readBytes()
        val r = StepPackMaker.make(tool, listOf(PickedFile("synthetic-board.step") { bytes }), "Synthetic", "Test", HwCategory.BASEBOARD, opts, null, "today") {}
        assertEquals(1, r.parts, r.report.toString())
        val size = r.files!!.keys.single { it.endsWith(".glb") }.let { StepImport.readModel(it, r.files!!.getValue(it)) }.bounds
        assertTrue(kotlin.math.abs((size.second[1] - size.first[1]) * 1000 - 4.6) < 0.05)
        assertTrue(r.report.single().startsWith("synthetic-board.step: 60 × 30 × 4.6 mm"), r.report.toString())
    }
}
