package meshsurvey.ui.builder

import meshsurvey.core.hardware.HardwarePacks
import meshsurvey.core.hardware.HwCategory
import meshsurvey.core.hardware.HwItem
import meshsurvey.core.hardware.StepImport
import meshsurvey.ui.PickedFile

/**
 * Runs an outside STEP converter on this computer (desktop only; null elsewhere). The converter is Python with the free
 * `cascadio` package, or a command the user gives. It is run directly with the file paths as arguments, never through a
 * shell, on copies in a temporary folder that is deleted afterwards.
 */
interface StepImportSupport {
    /** Finds the converter: the user's own command when given, otherwise Python with cascadio. */
    suspend fun check(custom: String?): Check
    /** Converts one STEP file at the given meshing tolerance (cascadio only; a custom command ignores it). */
    suspend fun convert(file: PickedFile, custom: String?, toleranceMm: Double): Output

    class Check(val ready: Boolean, val description: String)
    class Output(val fileName: String, val bytes: ByteArray, val fromCascadio: Boolean)
    /** [tooBig]: the output was over the size limit, so a coarser setting may still work. */
    class Failed(message: String, val tooBig: Boolean = false) : Exception(message)
}

/** Turns picked STEP files into a device-only hardware pack, file by file, saying what happened to each. */
object StepPackMaker {
    const val MAX_STEP_BYTES = 150L * 1024 * 1024

    class Result(val files: Map<String, ByteArray>?, val report: List<String>, val parts: Int)

    suspend fun make(
        support: StepImportSupport, picked: List<PickedFile>, packName: String, manufacturer: String, category: HwCategory,
        options: StepImport.Options, custom: String?, dateText: String, progress: (String) -> Unit,
    ): Result {
        val report = mutableListOf<String>()
        val steps = picked.filter { it.name.substringAfterLast('.').lowercase() in setOf("step", "stp") }
        (picked - steps.toSet()).forEach { report += "${it.name}: skipped, not a .step or .stp file." }
        if (steps.isEmpty()) return Result(null, report + "No STEP files were picked.", 0)
        val id = StepImport.packId(packName.ifBlank { "STEP parts" })
        val items = mutableListOf<HwItem>(); val models = LinkedHashMap<String, ByteArray>()
        val converterName = if (custom.isNullOrBlank()) "cascadio" else "your converter command"
        steps.forEachIndexed { i, f ->
            progress("Converting ${i + 1} of ${steps.size}: ${f.name}")
            val slug = StepImport.slug(f.name)
            if ("$slug.glb" in models) { report += "${f.name}: skipped, another file has the same name."; return@forEachIndexed }
            val tolerances = if (custom.isNullOrBlank()) StepImport.TOLERANCES_MM else listOf(StepImport.TOLERANCES_MM.first())
            var done = false
            for (tol in tolerances) {
                // Throwable, not Exception: a huge converter output can run out of memory, and that must not close the app.
                val out = try { support.convert(f, custom, tol) } catch (e: Throwable) {
                    if (e is StepImportSupport.Failed && e.tooBig && tol != tolerances.last()) continue
                    report += "${f.name}: not converted. ${e.message ?: e}"; done = true; break
                }
                val c = try { StepImport.normalize(StepImport.readModel(out.fileName, out.bytes), options, out.fromCascadio) } catch (e: Throwable) {
                    report += "${f.name}: the converter's file couldn't be read. ${e.message ?: e}"; done = true; break
                }
                if (c.glb.size > HardwarePacks.MAX_FILE_BYTES) {
                    if (tol != tolerances.last()) continue
                    report += "${f.name}: too detailed for a pack (${c.glb.size / (1024 * 1024)} MB even at a coarse setting), so it was left out."
                    done = true; break
                }
                items += StepImport.entry(f.name, id, category, manufacturer, c, converterName, dateText)
                models["$slug.glb"] = c.glb
                val sz = c.sizeMm.joinToString(" × ") { if (it >= 20) it.toInt().toString() else it.toString() }
                report += "${f.name}: $sz mm, ${c.triangles} triangles" + (if (tol != tolerances.first()) " (coarser, to fit)" else "") +
                    c.notes.joinToString("") { " $it" }
                done = true; break
            }
            if (!done) report += "${f.name}: not converted."
        }
        if (items.isEmpty()) return Result(null, report, 0)
        return Result(StepImport.packFiles(id, packName.ifBlank { "STEP parts" }, items, models), report, items.size)
    }
}
