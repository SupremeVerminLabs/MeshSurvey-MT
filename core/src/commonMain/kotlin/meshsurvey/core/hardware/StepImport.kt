package meshsurvey.core.hardware

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import meshsurvey.core.util.Sha256
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Turning manufacturers' STEP (CAD) files into a hardware pack on a computer.
 *
 * STEP files hold exact surfaces, not triangles, so an outside converter does the meshing: by default Python with the free
 * `cascadio` package (Open CASCADE), which keeps the colours stored in the STEP file; or any command the user gives that
 * writes a .glb, .obj or .stl. This file holds the parts that don't run anything: the command lines, reading the
 * converter's output, putting it upright at real size, and writing the pack. The pack is marked device-only, because a
 * maker's STEP files usually come with terms about sharing; nothing made here is bundled with the app or uploaded.
 */
object StepImport {
    enum class Units(val label: String) { AUTO("Work it out"), MM("Millimetres"), M("Metres") }

    /** How the converter's output is read. */
    data class Options(
        val units: Units = Units.AUTO,
        /** CAD files keep +Z up; glTF and the builder use +Y up. */
        val zUp: Boolean = true,
        /** cascadio writes glTF's linear colours; the builder's pictures use screen (sRGB) colours. */
        val linearColours: Boolean = true,
    )

    /** The default converter: a fixed script given to Python, with the file names passed as arguments, never inside the code. */
    const val CASCADIO_SCRIPT =
        "import sys, cascadio; sys.exit(0 if cascadio.step_to_glb(sys.argv[1], sys.argv[2], float(sys.argv[3]), 0.5) == 0 else 3)"
    const val CASCADIO_CHECK = "import cascadio; print('ok')"

    /** Python programs to try, in order. */
    fun pythonCandidates(windows: Boolean): List<List<String>> =
        if (windows) listOf(listOf("py", "-3"), listOf("python"), listOf("python3")) else listOf(listOf("python3"), listOf("python"))

    fun cascadioCommand(python: List<String>, input: String, output: String, toleranceMm: Double): List<String> =
        python + listOf("-I", "-c", CASCADIO_SCRIPT, input, output, num(toleranceMm))

    /** Meshing tolerances tried in turn when a model comes out too big for a pack file: fine first, then coarser. */
    val TOLERANCES_MM = listOf(0.1, 0.3, 1.0)

    /**
     * A user's own converter command, split into arguments the way a shell would split words (quotes keep spaces), with
     * `{in}` and `{out}` replaced by the file paths. It is run directly, never through a shell, so a file name can't add
     * commands. Returns null when the template is empty or lacks `{in}` or `{out}`.
     */
    fun customCommand(template: String, input: String, output: String): List<String>? {
        val words = splitWords(template)
        if (words.isEmpty() || words.none { "{in}" in it } || words.none { "{out}" in it }) return null
        return words.map { it.replace("{in}", input).replace("{out}", output) }
    }

    /** The output file type a custom command is expected to write, from its `{out}` word: .glb, .obj or .stl. */
    fun customOutputExtension(template: String): String =
        splitWords(template).firstOrNull { "{out}" in it }?.substringAfter("{out}")?.lowercase()?.takeIf { it in setOf(".glb", ".obj", ".stl") } ?: ".glb"

    fun splitWords(s: String): List<String> {
        val out = mutableListOf<String>(); val cur = StringBuilder(); var quote: Char? = null; var any = false
        for (c in s) {
            when {
                quote != null -> if (c == quote) quote = null else cur.append(c)
                c == '"' || c == '\'' -> { quote = c; any = true }
                c.isWhitespace() -> { if (cur.isNotEmpty() || any) { out += cur.toString(); cur.clear(); any = false } }
                else -> cur.append(c)
            }
        }
        if (cur.isNotEmpty() || any) out += cur.toString()
        return out
    }

    // ---- Reading converter output ----

    /** Reads a .glb, .obj or .stl model, by file name. */
    fun readModel(name: String, bytes: ByteArray): GlbModel = when (name.substringAfterLast('.', "").lowercase()) {
        "glb" -> Glb.read(bytes)
        "obj" -> readObj(bytes.decodeToString())
        "stl" -> readStl(bytes)
        else -> throw GlbException("$name isn't a .glb, .obj or .stl model.")
    }

    /** Wavefront OBJ: vertices and faces (polygons are fanned into triangles); one grey colour, as OBJ colours live in another file. */
    fun readObj(text: String): GlbModel {
        val pos = ArrayList<Float>(); val idx = ArrayList<Int>()
        var bad = 0
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("v ")) {
                val p = line.substring(2).trim().split(Regex("\\s+"))
                if (p.size < 3) { bad++; continue }
                val xyz = p.take(3).map { it.toFloatOrNull() }
                if (xyz.any { it == null || it.isNaN() }) { bad++; continue }
                xyz.forEach { pos += it!! }
            } else if (line.startsWith("f ")) {
                val count = pos.size / 3
                val corners = line.substring(2).trim().split(Regex("\\s+")).map { w ->
                    val i = w.substringBefore('/').toIntOrNull() ?: 0
                    if (i < 0) count + i else i - 1
                }
                if (corners.size < 3 || corners.any { it !in 0 until count }) { bad++; continue }
                for (k in 1 until corners.size - 1) { idx += corners[0]; idx += corners[k]; idx += corners[k + 1] }
            }
        }
        if (idx.isEmpty()) throw GlbException("The converted .obj file has no faces.")
        val warnings = if (bad > 0) listOf("$bad lines of the .obj file couldn't be read and were skipped.") else emptyList()
        return GlbModel(listOf(GlbPrimitive(pos.toFloatArray(), idx.toIntArray(), 0)), listOf(GREY), warnings, "obj")
    }

    /** STL, binary or text. One grey colour. */
    fun readStl(bytes: ByteArray): GlbModel {
        val asText = bytes.size >= 5 && bytes.decodeToString(0, 5).equals("solid", ignoreCase = true) &&
            bytes.decodeToString(0, minOf(bytes.size, 512)).contains("facet")
        val pos = ArrayList<Float>()
        if (asText) {
            for (line in bytes.decodeToString().lineSequence()) {
                val t = line.trim()
                if (t.startsWith("vertex")) t.substring(6).trim().split(Regex("\\s+")).take(3).forEach { pos += (it.toFloatOrNull() ?: 0f) }
            }
        } else {
            if (bytes.size < 84) throw GlbException("The converted .stl file is too short.")
            val n = Glb.u32(bytes, 80)
            if (n < 0 || 84L + n.toLong() * 50 > bytes.size) throw GlbException("The converted .stl file is cut short.")
            if (n == 0) throw GlbException("The converted .stl file has no triangles.")
            // Triangle count is known: fill a plain FloatArray (no boxed floats).
            val flat = FloatArray(n * 9)
            for (t in 0 until n) {
                val o = 84 + t * 50 + 12
                for (k in 0 until 9) flat[t * 9 + k] = Float.fromBits(Glb.u32(bytes, o + k * 4))
            }
            return GlbModel(listOf(GlbPrimitive(flat, IntArray(n * 3) { it }, 0)), listOf(GREY), emptyList(), "stl")
        }
        val tris = pos.size / 9
        if (tris == 0) throw GlbException("The converted .stl file has no triangles.")
        return GlbModel(listOf(GlbPrimitive(pos.subList(0, tris * 9).toFloatArray(), IntArray(tris * 3) { it }, 0)), listOf(GREY), emptyList(), "stl")
    }

    private val GREY = GlbMaterial("converted", 0.62f, 0.64f, 0.66f, 1f, 0.2f, 0.6f)

    // ---- Upright, real size ----

    class Converted(val glb: ByteArray, val sizeMm: List<Double>, val triangles: Int, val notes: List<String>)

    /**
     * Puts the converter's [model] upright (+Y up) at real size in metres and writes it as the pack's .glb. [fromCascadio]
     * says the file is cascadio's, which is always in metres; other converters' files are read in [Options.units].
     */
    fun normalize(model: GlbModel, options: Options, fromCascadio: Boolean): Converted {
        val notes = model.warnings.toMutableList()
        val (lo, hi) = model.bounds
        val largest = (0..2).maxOf { hi[it] - lo[it] }
        val scale = when {
            fromCascadio -> 1.0
            options.units == Units.MM -> 0.001
            options.units == Units.M -> 1.0
            largest >= 2.0 -> { notes += "Read as millimetres (the model is ${num(largest)} units across); change Units if that's wrong."; 0.001 }
            else -> { notes += "Read as metres (the model is ${num(largest)} units across); change Units if that's wrong."; 1.0 }
        }
        val colours = if (options.linearColours && fromCascadio) model.materials.map { m ->
            GlbMaterial(m.name, toScreen(m.r), toScreen(m.g), toScreen(m.b), m.a, m.metallic, m.roughness)
        } else model.materials
        if (!fromCascadio) notes += "Colours aren't carried by this converter, so the model is plain grey."
        val fixed = GlbModel(model.primitives, colours, model.warnings, model.generator)
        val scene = PartScene()
        // Row by row, multiplying column vectors: (x, y, z) -> (x, z, -y) turns a Z-up CAD model upright.
        val m = if (options.zUp) doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, -1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0)
        else doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0)
        scene.addTransformed(fixed, scale, m)
        val sx = (hi[0] - lo[0]) * scale * 1000; val sy = (hi[1] - lo[1]) * scale * 1000; val sz = (hi[2] - lo[2]) * scale * 1000
        // Width (X), depth and height, matching HwItem.sizeMm: after turning a Z-up model, CAD's Y becomes the depth.
        val size = if (options.zUp) listOf(sx, sy, sz) else listOf(sx, sz, sy)
        if (max(size[0], max(size[1], size[2])) > 3000) notes += "The model is over 3 m across, so the units may be wrong."
        return Converted(GlbWriter.write(scene, "Converted from STEP"), size.map { (it * 10).roundToInt() / 10.0 }, scene.triangleCount, notes)
    }

    /** glTF linear colour to screen (sRGB) colour. */
    fun toScreen(c: Float): Float {
        val v = c.toDouble().coerceIn(0.0, 1.0)
        return (if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - 0.055).toFloat()
    }

    // ---- The pack ----

    /** A part file name made safe for a pack: letters, digits, dot, dash and underscore. */
    fun slug(fileName: String): String {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
        val s = base.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-', '.').take(48)
        return s.ifBlank { "part" }
    }

    fun entry(fileName: String, packId: String, category: HwCategory, manufacturer: String, converted: Converted, converter: String, dateText: String): HwItem {
        // Catalog ids are at most 64 characters: keep the whole part name (at most 48) and shorten the pack id to fit.
        val part = slug(fileName)
        val id = packId.take(64 - 1 - part.length).trimEnd('.', '-') + "." + part
        return HwItem(
            id = id, category = category, manufacturer = manufacturer.ifBlank { "Unknown maker" }, model = slug(fileName),
            summary = "Made from ${fileName.substringAfterLast('/').substringAfterLast('\\')} on this computer.",
            sizeMm = converted.sizeMm, tags = listOf("from-step"),
            assets = mapOf(VisualLevel.POPULATED to HwAsset("${slug(fileName)}.glb", pack = packId)),
            notes = "Converted with $converter on $dateText. Sizes come from the model; check them against the maker's drawing.",
            source = "STEP file on this computer",
        )
    }

    /**
     * The pack's files, ready to install: each model plus `pack.json` with every file's SHA-256 and `"distribution":
     * "device-only"`. Returns file name to bytes.
     */
    fun packFiles(id: String, name: String, items: List<HwItem>, models: Map<String, ByteArray>): Map<String, ByteArray> {
        val files = LinkedHashMap<String, ByteArray>()
        for ((n, b) in models) files[n] = b
        val manifest = buildJsonObject {
            put("format", HardwarePacks.FORMAT); put("id", id); put("name", name); put("version", 1)
            put("distribution", "device-only")
            put("note", JsonPrimitive("Made on this computer from STEP files. Check the makers' terms before sharing these models."))
            put("items", JsonArray(items.map { HwJson.toJson(it) }))
            put("files", buildJsonObject { for ((n, b) in models) put(n, Sha256.hex(b)) })
        }
        files["pack.json"] = manifest.toString().encodeToByteArray()
        return files
    }

    fun packId(name: String): String = "step-" + slug(name).lowercase().take(40)

    private fun num(d: Double): String = if (d == d.toLong().toDouble()) d.toLong().toString() else ((d * 1000).roundToInt() / 1000.0).toString()
}
