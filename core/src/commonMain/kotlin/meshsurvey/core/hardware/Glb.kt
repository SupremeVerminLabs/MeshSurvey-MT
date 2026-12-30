package meshsurvey.core.hardware

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.max
import kotlin.math.min

/**
 * A small reader for binary glTF 2.0 (.glb) part models: the triangles, their colours and the scene's node transforms, in the
 * file's own units (metres for the hardware pack). No textures, no animation, no decoders: anything the file uses that this
 * reader skips becomes a plain-language [GlbModel.warnings] line instead of being dropped silently.
 */
class GlbMaterial(val name: String, val r: Float, val g: Float, val b: Float, val a: Float, val metallic: Float, val roughness: Float)

/** One drawable piece: world-space vertex positions (x,y,z per vertex) and triangle corners as vertex indices. */
class GlbPrimitive(val positions: FloatArray, val indices: IntArray, val material: Int) {
    val triangles get() = indices.size / 3
}

class GlbModel(val primitives: List<GlbPrimitive>, val materials: List<GlbMaterial>, val warnings: List<String>, val generator: String?) {
    val triangles get() = primitives.sumOf { it.triangles }
    val vertices get() = primitives.sumOf { it.positions.size / 3 }

    /** Axis-aligned bounds of every vertex, in file units: (minX, minY, minZ) to (maxX, maxY, maxZ). */
    val bounds: Pair<DoubleArray, DoubleArray> by lazy {
        val lo = DoubleArray(3) { Double.MAX_VALUE }; val hi = DoubleArray(3) { -Double.MAX_VALUE }
        for (p in primitives) {
            var i = 0
            while (i < p.positions.size) {
                for (k in 0..2) { val v = p.positions[i + k].toDouble(); lo[k] = min(lo[k], v); hi[k] = max(hi[k], v) }
                i += 3
            }
        }
        lo to hi
    }
}

class GlbException(message: String) : Exception(message)

object Glb {
    private const val MAGIC = 0x46546C67 // "glTF"
    private const val JSON_CHUNK = 0x4E4F534A
    private const val BIN_CHUNK = 0x004E4942

    fun read(bytes: ByteArray): GlbModel {
        if (bytes.size < 20) throw GlbException("The file is too short to be a .glb model.")
        if (u32(bytes, 0) != MAGIC) throw GlbException("This is not a binary glTF (.glb) file.")
        val version = u32(bytes, 4)
        if (version != 2) throw GlbException("glTF version $version is not supported; the pack needs glTF 2.")
        val warnings = mutableListOf<String>()
        val declared = u32(bytes, 8)
        if (declared != bytes.size) warnings += "The header says ${declared} bytes but the file has ${bytes.size}."
        var off = 12
        var json: String? = null
        var bin: ByteArray? = null
        while (off + 8 <= bytes.size) {
            val len = u32(bytes, off); val type = u32(bytes, off + 4)
            if (len < 0 || off + 8 + len > bytes.size) throw GlbException("A chunk runs past the end of the file.")
            when (type) {
                JSON_CHUNK -> json = bytes.decodeToString(off + 8, off + 8 + len)
                BIN_CHUNK -> if (bin == null) bin = bytes.copyOfRange(off + 8, off + 8 + len)
            }
            off += 8 + len
        }
        val root = Json.parseToJsonElement(json ?: throw GlbException("The file has no glTF description (JSON chunk).")).jsonObject
        return Reader(root, bin ?: ByteArray(0), warnings).model()
    }

    private class Reader(val root: JsonObject, val bin: ByteArray, val warnings: MutableList<String>) {
        val accessors = root.arr("accessors"); val views = root.arr("bufferViews"); val meshes = root.arr("meshes")
        val nodes = root.arr("nodes")
        /** Whole-number positions are expected (and scaled by their nodes) when the file says it is quantized. */
        val quantized = root.arr("extensionsUsed").any { it.jsonPrimitive.content == QUANTIZATION }

        fun model(): GlbModel {
            root.arr("extensionsRequired").map { it.jsonPrimitive.content }.filter { it !in READ_EXTENSIONS }.takeIf { it.isNotEmpty() }?.let {
                throw GlbException("The model needs extensions this reader does not have: ${it.joinToString()}.")
            }
            root.arr("extensionsUsed").map { it.jsonPrimitive.content }.filter { it !in READ_EXTENSIONS }.takeIf { it.isNotEmpty() }?.let {
                warnings += "Extensions ignored: ${it.joinToString()}."
            }
            root.arr("buffers").forEachIndexed { i, b ->
                val fallback = (b.jsonObject["extensions"] as? JsonObject)?.get(MESHOPT) != null
                if (b.jsonObject["uri"] != null && !fallback) warnings += "Buffer $i points to an outside file; only data inside the .glb is read."
            }
            if (root.arr("textures").isNotEmpty() || root.arr("images").isNotEmpty()) warnings += "Textures and images are not drawn yet; only material colours are used."
            if (root.arr("animations").isNotEmpty()) warnings += "Animations are ignored."
            if (root.arr("skins").isNotEmpty()) warnings += "Skins are ignored."
            val scenes = root.arr("scenes")
            if (scenes.size > 1) warnings += "The file has ${scenes.size} scenes; only the default one is shown."
            val sceneIndex = root["scene"]?.jsonPrimitive?.int ?: 0
            val rootNodes = scenes.getOrNull(sceneIndex)?.jsonObject?.arr("nodes")?.map { it.jsonPrimitive.int }
                ?: nodes.indices.toList().also { if (nodes.isNotEmpty()) warnings += "No scene list; every node is drawn." }
            val prims = mutableListOf<GlbPrimitive>()
            val seen = HashSet<Int>()
            fun walk(n: Int, parent: DoubleArray) {
                if (!seen.add(n)) { warnings += "Node $n appears twice in the scene tree; drawn once."; return }
                val node = nodes.getOrNull(n)?.jsonObject ?: return
                val m = mul(parent, local(node))
                node["mesh"]?.jsonPrimitive?.int?.let { mi -> meshes.getOrNull(mi)?.jsonObject?.let { prims += primitives(it, m) } }
                node.arr("children").forEach { walk(it.jsonPrimitive.int, m) }
            }
            rootNodes.forEach { walk(it, IDENTITY) }
            if (prims.isEmpty()) throw GlbException("The model has no triangles to draw.")
            return GlbModel(prims, materials(), warnings.distinct(), root["asset"]?.jsonObject?.get("generator")?.jsonPrimitive?.contentOrNull)
        }

        fun materials(): List<GlbMaterial> = root.arr("materials").mapIndexed { i, el ->
            val m = el.jsonObject
            val pbr = m["pbrMetallicRoughness"]?.jsonObject
            val c = pbr?.arr("baseColorFactor")?.map { it.jsonPrimitive.double.toFloat() } ?: listOf(1f, 1f, 1f, 1f)
            if (pbr?.get("baseColorTexture") != null) warnings += "Material ${m.str("name") ?: i} has a colour texture; its flat colour is used."
            GlbMaterial(m.str("name") ?: "material $i", c[0], c[1], c[2], c.getOrElse(3) { 1f },
                pbr?.get("metallicFactor")?.jsonPrimitive?.double?.toFloat() ?: 1f,
                pbr?.get("roughnessFactor")?.jsonPrimitive?.double?.toFloat() ?: 1f)
        }

        fun primitives(mesh: JsonObject, m: DoubleArray): List<GlbPrimitive> = mesh.arr("primitives").mapNotNull { el ->
            val p = el.jsonObject
            val mode = p["mode"]?.jsonPrimitive?.int ?: 4
            if (mode != 4) { warnings += "A piece drawn as ${MODES[mode] ?: "mode $mode"} was skipped; only triangles are drawn."; return@mapNotNull null }
            if (p["extensions"] != null) warnings += "A piece uses extensions (for example Draco compression) that are not read."
            val posIndex = p["attributes"]?.jsonObject?.get("POSITION")?.jsonPrimitive?.int
                ?: run { warnings += "A piece without positions was skipped."; return@mapNotNull null }
            val raw = floats(posIndex, "VEC3")
            val out = FloatArray(raw.size)
            var i = 0
            while (i < raw.size) {
                val x = raw[i].toDouble(); val y = raw[i + 1].toDouble(); val z = raw[i + 2].toDouble()
                out[i] = (m[0] * x + m[1] * y + m[2] * z + m[3]).toFloat()
                out[i + 1] = (m[4] * x + m[5] * y + m[6] * z + m[7]).toFloat()
                out[i + 2] = (m[8] * x + m[9] * y + m[10] * z + m[11]).toFloat()
                i += 3
            }
            val count = out.size / 3
            val idx = p["indices"]?.jsonPrimitive?.int?.let { ints(it) } ?: IntArray(count) { it }
            if (idx.any { it < 0 || it >= count }) throw GlbException("A triangle points to a vertex that does not exist.")
            if (idx.size % 3 != 0) warnings += "A piece has a triangle list that does not divide by three; the extra corners are ignored."
            if (det3(m) < 0) warnings += "A node is mirrored (negative scale); faces are drawn from both sides so it still shows."
            GlbPrimitive(out, if (idx.size % 3 == 0) idx else idx.copyOf(idx.size - idx.size % 3), p["material"]?.jsonPrimitive?.int ?: -1)
        }

        private fun accessor(i: Int): JsonObject = accessors.getOrNull(i)?.jsonObject ?: throw GlbException("Accessor $i is missing.")

        /** Decoded EXT_meshopt_compression buffer views, by view index, decoded once each. */
        private val unpacked = HashMap<Int, ByteArray>()

        /** The bytes behind buffer view [viewIndex] and where the view starts in them, and its stride (0 when packed). */
        private fun view(viewIndex: Int): Triple<ByteArray, Int, Int> {
            val v = views.getOrNull(viewIndex)?.jsonObject ?: throw GlbException("Buffer view $viewIndex is missing.")
            val mo = (v["extensions"] as? JsonObject)?.get(MESHOPT) as? JsonObject
            if (mo != null) {
                if ((mo["buffer"]?.jsonPrimitive?.int ?: 0) != 0) throw GlbException("Only the .glb's own buffer is read.")
                val stride = mo["byteStride"]!!.jsonPrimitive.int
                val data = unpacked.getOrPut(viewIndex) {
                    Meshopt.decode(bin, mo["byteOffset"]?.jsonPrimitive?.int ?: 0, mo["byteLength"]!!.jsonPrimitive.int, mo["count"]!!.jsonPrimitive.int,
                        stride, mo.str("mode") ?: "", mo.str("filter"))
                }
                return Triple(data, 0, stride)
            }
            if ((v["buffer"]?.jsonPrimitive?.int ?: 0) != 0) throw GlbException("Only the .glb's own buffer is read.")
            return Triple(bin, v["byteOffset"]?.jsonPrimitive?.int ?: 0, v["byteStride"]?.jsonPrimitive?.int ?: 0)
        }

        /** The data for accessor [i] and, in it, the start offset, element count, components per element, component type and stride. */
        private fun layout(i: Int, a: JsonObject): Pair<ByteArray, IntArray> {
            if (a["sparse"] != null) warnings += "Sparse accessor $i: its replacement values are not applied."
            val viewIndex = a["bufferView"]?.jsonPrimitive?.int ?: throw GlbException("Accessor $i has no data (no buffer view).")
            val (data, viewStart, viewStride) = view(viewIndex)
            val comps = COMPONENTS[a.str("type")] ?: throw GlbException("Accessor $i has an unknown type.")
            val type = a["componentType"]!!.jsonPrimitive.int
            val size = SIZES[type] ?: throw GlbException("Accessor $i has an unknown component type $type.")
            val start = viewStart + (a["byteOffset"]?.jsonPrimitive?.int ?: 0)
            // A missing or zero stride means tightly packed; any other stride must at least hold one element.
            val stride = viewStride.let { if (it == 0) comps * size else it }
            val count = a["count"]!!.jsonPrimitive.int
            if (start < 0 || count < 0 || stride < comps * size) throw GlbException("Accessor $i has a bad offset, count or stride.")
            // In Long, so a huge count or stride can't wrap around and pass.
            if (count > 0 && start.toLong() + (count - 1).toLong() * stride + comps * size > data.size) throw GlbException("Accessor $i runs past the end of the data.")
            return data to intArrayOf(start, count, comps, type, stride)
        }

        fun floats(i: Int, expectType: String): FloatArray {
            val a = accessor(i)
            if (a.str("type") != expectType) throw GlbException("Accessor $i is ${a.str("type")}, expected $expectType.")
            val (bin, l) = layout(i, a)
            val (start, count, comps, type, stride) = l
            val norm = a["normalized"]?.jsonPrimitive?.contentOrNull == "true"
            if (type != FLOAT && !quantized) warnings += "Positions are stored as whole numbers${if (norm) " (normalized)" else ""}; check the scale."
            val out = FloatArray(count * comps)
            for (e in 0 until count) for (c in 0 until comps) {
                val o = start + e * stride + c * SIZES[type]!!
                out[e * comps + c] = when (type) {
                    FLOAT -> Float.fromBits(u32(bin, o))
                    5121 -> (bin[o].toInt() and 0xFF).let { if (norm) it / 255f else it.toFloat() }
                    5123 -> u16(bin, o).let { if (norm) it / 65535f else it.toFloat() }
                    5120 -> bin[o].toFloat().let { if (norm) max(it / 127f, -1f) else it }
                    5122 -> u16(bin, o).toShort().toFloat().let { if (norm) max(it / 32767f, -1f) else it }
                    else -> throw GlbException("Accessor $i uses a component type that positions cannot have.")
                }
            }
            return out
        }

        fun ints(i: Int): IntArray {
            val a = accessor(i)
            val (bin, l) = layout(i, a)
            val (start, count, _, type, stride) = l
            return IntArray(count) { e ->
                val o = start + e * stride
                when (type) { 5121 -> bin[o].toInt() and 0xFF; 5123 -> u16(bin, o); 5125 -> u32(bin, o); else -> throw GlbException("Indices of type $type are not allowed.") }
            }
        }
    }

    // ---- small helpers ----
    private const val FLOAT = 5126
    private const val MESHOPT = "EXT_meshopt_compression"
    private const val QUANTIZATION = "KHR_mesh_quantization"
    /** Extensions this reader handles: compressed buffer views and whole-number positions. */
    private val READ_EXTENSIONS = setOf(MESHOPT, QUANTIZATION)
    private val SIZES = mapOf(5120 to 1, 5121 to 1, 5122 to 2, 5123 to 2, 5125 to 4, FLOAT to 4)
    private val COMPONENTS = mapOf("SCALAR" to 1, "VEC2" to 2, "VEC3" to 3, "VEC4" to 4, "MAT2" to 4, "MAT3" to 9, "MAT4" to 16)
    private val MODES = mapOf(0 to "points", 1 to "lines", 2 to "a line loop", 3 to "a line strip", 5 to "a triangle strip", 6 to "a triangle fan")
    private val IDENTITY = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0)

    internal fun u32(b: ByteArray, o: Int) =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)
    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    private fun JsonObject.arr(key: String): JsonArray = (this[key] as? JsonArray) ?: JsonArray(emptyList())
    private fun JsonObject.str(key: String) = this[key]?.jsonPrimitive?.contentOrNull

    /** Row-major 4x4 matrix of a node: its matrix, or translation * rotation * scale. */
    private fun local(n: JsonObject): DoubleArray {
        n.arr("matrix").takeIf { it.size == 16 }?.let { col -> val c = col.map { it.jsonPrimitive.double }; return DoubleArray(16) { c[(it % 4) * 4 + it / 4] } }
        val t = n.arr("translation").map { it.jsonPrimitive.double }.takeIf { it.size == 3 } ?: listOf(0.0, 0.0, 0.0)
        val q = n.arr("rotation").map { it.jsonPrimitive.double }.takeIf { it.size == 4 } ?: listOf(0.0, 0.0, 0.0, 1.0)
        val s = n.arr("scale").map { it.jsonPrimitive.double }.takeIf { it.size == 3 } ?: listOf(1.0, 1.0, 1.0)
        val (x, y, z, w) = q
        val r = doubleArrayOf(1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w),
            2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w),
            2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y))
        return doubleArrayOf(r[0] * s[0], r[1] * s[1], r[2] * s[2], t[0], r[3] * s[0], r[4] * s[1], r[5] * s[2], t[1],
            r[6] * s[0], r[7] * s[1], r[8] * s[2], t[2], 0.0, 0.0, 0.0, 1.0)
    }

    private fun mul(a: DoubleArray, b: DoubleArray) = DoubleArray(16) { i -> val r = i / 4; val c = i % 4; (0..3).sumOf { a[r * 4 + it] * b[it * 4 + c] } }
    private fun det3(m: DoubleArray) = m[0] * (m[5] * m[10] - m[6] * m[9]) - m[1] * (m[4] * m[10] - m[6] * m[8]) + m[2] * (m[4] * m[9] - m[5] * m[8])
}
