package meshsurvey.core.hardware

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalEncodingApi::class)
class StepImportTest {
    /**
     * cascadio's output for a made-up STEP file (a 60 × 30 × 1.6 mm green board with a 10 × 8 × 3 mm grey block on top,
     * Z up, in mm), converted locally. Synthetic: no maker's file is in the repository.
     */
    private val cascadioBoard = Base64.decode("Z2xURgIAAAAsCwAAAAYAAEpTT057ImFjY2Vzc29ycyI6W3siYnVmZmVyVmlldyI6MCwiYnl0ZU9mZnNldCI6MCwiY29tcG9uZW50VHlwZSI6NTEyNiwiY291bnQiOjI0LCJtYXgiOlswLjA2LDAuMDMsMC4wMDE2XSwibWluIjpbMC4wLDAuMCwwLjBdLCJ0eXBlIjoiVkVDMyJ9LHsiYnVmZmVyVmlldyI6MCwiYnl0ZU9mZnNldCI6Mjg4LCJjb21wb25lbnRUeXBlIjo1MTI2LCJjb3VudCI6MjQsIm1heCI6WzAuMDE1LDAuMDEzMDAwMDAwMDAwMDAwMDAxLDAuMDA0Nl0sIm1pbiI6WzAuMDA1LDAuMDA1LDAuMDAxNl0sInR5cGUiOiJWRUMzIn0seyJidWZmZXJWaWV3IjoxLCJieXRlT2Zmc2V0IjowLCJjb21wb25lbnRUeXBlIjo1MTI2LCJjb3VudCI6MjQsInR5cGUiOiJWRUMzIn0seyJidWZmZXJWaWV3IjoxLCJieXRlT2Zmc2V0IjoyODgsImNvbXBvbmVudFR5cGUiOjUxMjYsImNvdW50IjoyNCwidHlwZSI6IlZFQzMifSx7ImJ1ZmZlclZpZXciOjIsImJ5dGVPZmZzZXQiOjAsImNvbXBvbmVudFR5cGUiOjUxMjMsImNvdW50IjozNiwidHlwZSI6IlNDQUxBUiJ9LHsiYnVmZmVyVmlldyI6MiwiYnl0ZU9mZnNldCI6NzIsImNvbXBvbmVudFR5cGUiOjUxMjMsImNvdW50IjozNiwidHlwZSI6IlNDQUxBUiJ9XSwiYXNzZXQiOnsiZ2VuZXJhdG9yIjoiT3BlbiBDQVNDQURFIFRlY2hub2xvZ3kgOC4wIFtkZXYub3BlbmNhc2NhZGUub3JnXSIsInZlcnNpb24iOiIyLjAifSwiYnVmZmVyVmlld3MiOlt7ImJ1ZmZlciI6MCwiYnl0ZUxlbmd0aCI6NTc2LCJieXRlT2Zmc2V0IjowLCJieXRlU3RyaWRlIjoxMiwidGFyZ2V0IjozNDk2Mn0seyJidWZmZXIiOjAsImJ5dGVMZW5ndGgiOjU3NiwiYnl0ZU9mZnNldCI6NTc2LCJieXRlU3RyaWRlIjoxMiwidGFyZ2V0IjozNDk2Mn0seyJidWZmZXIiOjAsImJ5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")

    private fun near(a: Double, b: Double, eps: Double = 0.05) = assertTrue(abs(a - b) < eps, "$a vs $b")

    @Test fun cascadioOutputComesOutUprightAtRealSizeWithScreenColours() {
        val raw = StepImport.readModel("board.glb", cascadioBoard)
        val c = StepImport.normalize(raw, StepImport.Options(), fromCascadio = true)
        // Width, depth, height in mm: the CAD Z (thickness plus block) becomes the height.
        near(c.sizeMm[0], 60.0); near(c.sizeMm[1], 30.0); near(c.sizeMm[2], 4.6)
        assertEquals(24, c.triangles)
        val back = Glb.read(c.glb)
        val (lo, hi) = back.bounds
        near((hi[1] - lo[1]) * 1000, 4.6); near((hi[2] - lo[2]) * 1000, 30.0)
        // The STEP file's green (0.05, 0.45, 0.2) survives the linear round trip.
        val green = back.materials.first { it.g > it.r && it.g > it.b }
        near(green.g.toDouble(), 0.45, 0.02); near(green.r.toDouble(), 0.05, 0.02)
        assertTrue(c.notes.isEmpty(), c.notes.toString())
    }

    @Test fun otherConvertersAreReadInMillimetresOrMetres() {
        val obj = "v 0 0 0\nv 60 0 0\nv 60 30 0\nv 0 30 0\nv 0 0 2\nf 1 2 3 4\nf 1/1 2/2 5/5\nf 1 2 99\nv bad\n"
        val m = StepImport.readObj(obj)
        assertEquals(3, m.triangles); assertEquals(2, m.warnings.single().split(" ").first().toInt())
        val auto = StepImport.normalize(m, StepImport.Options(), fromCascadio = false)
        near(auto.sizeMm[0], 60.0); near(auto.sizeMm[1], 30.0); near(auto.sizeMm[2], 2.0)
        assertTrue(auto.notes.any { it.startsWith("Read as millimetres") }); assertTrue(auto.notes.any { it.contains("plain grey") })
        val asMetres = StepImport.normalize(m, StepImport.Options(units = StepImport.Units.M), fromCascadio = false)
        assertTrue(asMetres.notes.any { it.contains("over 3 m") })
        val yUp = StepImport.normalize(m, StepImport.Options(zUp = false), fromCascadio = false)
        near(yUp.sizeMm[1], 2.0); near(yUp.sizeMm[2], 30.0)
    }

    @Test fun stlTextAndBinaryAreRead() {
        val text = "solid t\nfacet normal 0 0 1\nouter loop\nvertex 0 0 0\nvertex 10 0 0\nvertex 0 10 0\nendloop\nendfacet\nendsolid t\n"
        assertEquals(1, StepImport.readStl(text.encodeToByteArray()).triangles)
        val bin = ByteArray(84 + 50)
        bin[80] = 1
        val xs = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)
        xs.forEachIndexed { k, f -> val b = f.toBits(); for (j in 0..3) bin[84 + 12 + k * 4 + j] = (b ushr (8 * j)).toByte() }
        val m = StepImport.readStl(bin)
        assertEquals(1, m.triangles); assertEquals(1.0, m.bounds.second[0])
        assertFailsWith<GlbException> { StepImport.readStl(ByteArray(90).also { it[80] = 5 }) }
        assertFailsWith<GlbException> { StepImport.readModel("x.step", ByteArray(4)) }
    }

    @Test fun commandsKeepFileNamesOutOfTheCode() {
        val c = StepImport.cascadioCommand(listOf("py", "-3"), "C:\\in dir\\a'b.step", "out.glb", 0.1)
        assertEquals(listOf("py", "-3", "-I", "-c", StepImport.CASCADIO_SCRIPT, "C:\\in dir\\a'b.step", "out.glb", "0.1"), c)
        assertTrue("a'b" !in StepImport.CASCADIO_SCRIPT)
        val custom = StepImport.customCommand("\"C:/Program Files/conv.exe\" --in {in} -o {out}.obj; rm -rf /", "a b.step", "o")
        assertEquals(listOf("C:/Program Files/conv.exe", "--in", "a b.step", "-o", "o.obj;", "rm", "-rf", "/"), custom)
        assertEquals(".glb", StepImport.customOutputExtension("conv {in} {out}"))
        assertEquals(".stl", StepImport.customOutputExtension("conv {in} {out}.stl"))
        assertNull(StepImport.customCommand("conv {in}", "a", "b"))
        assertNull(StepImport.customCommand("   ", "a", "b"))
        assertEquals(listOf("a", "", "b c"), StepImport.splitWords("a '' \"b c\""))
    }

    @Test fun packIsDeviceOnlyAndPassesItsOwnChecks() {
        val c = StepImport.normalize(StepImport.readModel("board.glb", cascadioBoard), StepImport.Options(), true)
        val id = StepImport.packId("My RAK parts!")
        assertEquals("step-my-rak-parts", id)
        val item = StepImport.entry("C:\\cad\\RAK 19007 v2.step", id, HwCategory.BASEBOARD, "RAKwireless", c, "cascadio", "Dec 22, 2026")
        assertEquals("step-my-rak-parts.RAK-19007-v2", item.id)
        val files = StepImport.packFiles(id, "My RAK parts", listOf(item), mapOf("RAK-19007-v2.glb" to c.glb))
        val staged = HardwarePacks.stage(files)
        assertTrue(staged.deviceOnly); assertTrue(staged.checked)
        assertEquals(listOf(60.0, 30.0, 4.6), staged.items.single().sizeMm)
        assertEquals("RAK-19007-v2.glb", staged.items.single().assets[VisualLevel.POPULATED]?.path)
        assertTrue(staged.notes.isEmpty(), staged.notes.toString())
        assertEquals("part", StepImport.slug("..."))
    }

    @Test fun longPackAndFileNamesStillMakeAValidId() {
        val c = StepImport.normalize(StepImport.readModel("board.glb", cascadioBoard), StepImport.Options(), true)
        val id = StepImport.packId("WisBlock parts from RAK website December")
        val name = "RAK19007_WisBlock_Base_Board_2nd_Gen_Rev_B.step"
        val item = StepImport.entry(name, id, HwCategory.BASEBOARD, "RAKwireless", c, "cascadio", "Dec 22, 2026")
        assertTrue(item.id.length <= 64, item.id)
        assertTrue(item.id.endsWith("." + StepImport.slug(name)), item.id)
        val files = StepImport.packFiles(id, "WisBlock parts", listOf(item), mapOf(StepImport.slug(name) + ".glb" to c.glb))
        assertEquals(listOf(item.id), HardwarePacks.stage(files).items.map { it.id })
    }
}
