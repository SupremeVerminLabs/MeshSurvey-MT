package meshsurvey.ui.builder

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.hardware.StepImport
import meshsurvey.ui.PickedFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * The computer's STEP converter: Python with `cascadio` (found as `py -3`, `python` or `python3`), or the user's own command.
 * Each file is copied into a fresh temporary folder, converted there and the folder deleted. Programs are started directly
 * with arguments, never through a shell, and stopped if they run past [timeoutSeconds].
 */
class DesktopStepImport(
    private val windows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true),
    private val timeoutSeconds: Long = 600,
) : StepImportSupport {
    @Volatile private var python: List<String>? = null

    override suspend fun check(custom: String?): StepImportSupport.Check = withContext(Dispatchers.IO) {
        if (!custom.isNullOrBlank()) {
            val cmd = StepImport.customCommand(custom, "input.step", "output")
                ?: return@withContext StepImportSupport.Check(false, "Your command needs {in} where the STEP file goes and {out} where the model goes.")
            return@withContext StepImportSupport.Check(true, "Your command (${File(cmd.first()).name}), writing ${StepImport.customOutputExtension(custom)}")
        }
        for (cand in StepImport.pythonCandidates(windows)) {
            val r = exec(cand + listOf("-I", "-c", StepImport.CASCADIO_CHECK), 60) ?: continue
            if (r.first == 0 && r.second.contains("ok")) {
                python = cand
                return@withContext StepImportSupport.Check(true, "Python with cascadio (${cand.joinToString(" ")})")
            }
        }
        python = null
        StepImportSupport.Check(false, "No converter found. Install Python 3 from python.org, then run \"pip install cascadio\" " +
            "in a command prompt, and press Check again. Or give your own converter command below.")
    }

    override suspend fun convert(file: PickedFile, custom: String?, toleranceMm: Double): StepImportSupport.Output = withContext(Dispatchers.IO) {
        val dir = Files.createTempDirectory("meshsurvey-step").toFile()
        try {
            val bytes = file.read()
            if (bytes.size > StepPackMaker.MAX_STEP_BYTES) throw StepImportSupport.Failed("The file is over ${StepPackMaker.MAX_STEP_BYTES / (1024 * 1024)} MB.")
            val ext = file.name.substringAfterLast('.').lowercase().takeIf { it == "stp" } ?: "step"
            val input = File(dir, "input.$ext").apply { writeBytes(bytes) }
            val (cmd, out, fromCascadio) = if (custom.isNullOrBlank()) {
                val py = python ?: run { check(null); python } ?: throw StepImportSupport.Failed("Python with cascadio wasn't found.")
                val out = File(dir, "output.glb")
                Triple(StepImport.cascadioCommand(py, input.path, out.path, toleranceMm), out, true)
            } else {
                val suffix = StepImport.splitWords(custom).firstOrNull { "{out}" in it }?.substringAfter("{out}")?.lowercase().orEmpty()
                val hasExt = suffix in setOf(".glb", ".obj", ".stl")
                val base = File(dir, "output")
                val out = if (hasExt) File(dir, "output$suffix") else File(dir, "output.glb")
                val cmd = StepImport.customCommand(custom, input.path, if (hasExt) base.path else out.path)
                    ?: throw StepImportSupport.Failed("Your command needs {in} and {out}.")
                Triple(cmd, out, false)
            }
            val r = exec(cmd, timeoutSeconds) ?: throw StepImportSupport.Failed("The converter couldn't be started (${cmd.first()}).")
            if (r.first == TIMED_OUT) throw StepImportSupport.Failed("The converter took longer than " +
                (if (timeoutSeconds >= 120) "${timeoutSeconds / 60} minutes" else "$timeoutSeconds seconds") + " and was stopped.")
            if (r.first != 0 || !out.isFile || out.length() == 0L) {
                val tail = r.second.lines().map { it.trim() }.filter { it.isNotEmpty() }.takeLast(3).joinToString(" / ").take(400)
                throw StepImportSupport.Failed("The converter stopped with code ${r.first}" + (if (tail.isNotEmpty()) ": $tail" else "."))
            }
            if (out.length() > MAX_OUTPUT_BYTES) throw StepImportSupport.Failed("The converter's model is over ${MAX_OUTPUT_BYTES / (1024 * 1024)} MB.", tooBig = true)
            StepImportSupport.Output(out.name, out.readBytes(), fromCascadio)
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Runs [cmd]; returns its exit code (or [TIMED_OUT]) and up to 64 KB of its output, or null if it couldn't start. */
    private fun exec(cmd: List<String>, seconds: Long): Pair<Int, String>? {
        val p = try { ProcessBuilder(cmd).redirectErrorStream(true).start() } catch (e: Exception) { return null }
        p.outputStream.close()
        val buf = ByteArrayOutputStream()
        val reader = Thread {
            runCatching {
                val chunk = ByteArray(8192)
                p.inputStream.use { s -> while (true) { val n = s.read(chunk); if (n < 0) break; if (buf.size() < 65536) synchronized(buf) { buf.write(chunk, 0, n) } } }
            }
        }.apply { isDaemon = true; start() }
        val finished = p.waitFor(seconds, TimeUnit.SECONDS)
        if (!finished) { p.destroyForcibly(); reader.join(2000); return TIMED_OUT to synchronized(buf) { buf.toString(Charsets.UTF_8) } }
        reader.join(5000)
        return p.exitValue() to synchronized(buf) { buf.toString(Charsets.UTF_8) }
    }

    companion object {
        const val TIMED_OUT = -999
        /** A pack file holds at most 12 MB, so a converter output much bigger than this could never fit anyway. */
        const val MAX_OUTPUT_BYTES = 64L * 1024 * 1024
    }
}
