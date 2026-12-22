package meshsurvey.core.hardware

import kotlin.math.sqrt

/**
 * Writes a [PartScene] as a glTF 2.0 binary file at real size (1 unit = 1 metre, +Y up), so a build can be opened in an AR
 * viewer or another 3D program. One mesh with one primitive per colour; flat normals; no textures. Readers keep the scale,
 * so a 60 mm board shows as 60 mm when placed in AR.
 */
object GlbWriter {
    fun write(scene: PartScene, name: String = "MeshSurvey build"): ByteArray {
        val n = scene.n
        // Group triangles by colour and finish.
        val groups = LinkedHashMap<List<Float>, MutableList<Int>>()
        for (t in 0 until n) groups.getOrPut(listOf(scene.col[t * 3], scene.col[t * 3 + 1], scene.col[t * 3 + 2], scene.metal[t], scene.rough[t])) { mutableListOf() }.add(t)
        val bin = Bytes()
        val views = StringBuilder(); val accessors = StringBuilder(); val prims = StringBuilder(); val mats = StringBuilder()
        var view = 0; var acc = 0
        groups.entries.forEachIndexed { gi, (key, tris) ->
            val posOff = bin.size
            val mn = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE); val mx = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
            for (t in tris) for (v in 0 until 3) for (c in 0 until 3) {
                val f = scene.pos[t * 9 + v * 3 + c]; bin.float(f); if (f < mn[c]) mn[c] = f; if (f > mx[c]) mx[c] = f
            }
            val posLen = bin.size - posOff
            val nOff = bin.size
            for (t in tris) {
                val o = t * 9; val p = scene.pos
                val ux = p[o + 3] - p[o]; val uy = p[o + 4] - p[o + 1]; val uz = p[o + 5] - p[o + 2]
                val vx = p[o + 6] - p[o]; val vy = p[o + 7] - p[o + 1]; val vz = p[o + 8] - p[o + 2]
                var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                if (len > 0f) { nx /= len; ny /= len; nz /= len } else { nx = 0f; ny = 1f; nz = 0f }
                repeat(3) { bin.float(nx); bin.float(ny); bin.float(nz) }
            }
            val nLen = bin.size - nOff
            fun sep(sb: StringBuilder) { if (sb.isNotEmpty()) sb.append(',') }
            sep(views); views.append("""{"buffer":0,"byteOffset":$posOff,"byteLength":$posLen,"target":34962},{"buffer":0,"byteOffset":$nOff,"byteLength":$nLen,"target":34962}""")
            sep(accessors); accessors.append("""{"bufferView":$view,"componentType":5126,"count":${tris.size * 3},"type":"VEC3","min":[${mn.joinToString(",") { num(it) }}],"max":[${mx.joinToString(",") { num(it) }}]},""")
            accessors.append("""{"bufferView":${view + 1},"componentType":5126,"count":${tris.size * 3},"type":"VEC3"}""")
            sep(prims); prims.append("""{"attributes":{"POSITION":$acc,"NORMAL":${acc + 1}},"material":$gi}""")
            sep(mats); mats.append("""{"pbrMetallicRoughness":{"baseColorFactor":[${num(key[0])},${num(key[1])},${num(key[2])},1],"metallicFactor":${num(key[3])},"roughnessFactor":${num(key[4])}},"doubleSided":true}""")
            view += 2; acc += 2
        }
        val safe = name.replace("\\", "").replace("\"", "'")
        val json = if (groups.isEmpty()) """{"asset":{"version":"2.0","generator":"MeshSurvey"},"scenes":[{"nodes":[]}],"scene":0}""" else
            """{"asset":{"version":"2.0","generator":"MeshSurvey"},"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"mesh":0,"name":"$safe"}],""" +
            """"meshes":[{"name":"$safe","primitives":[$prims]}],"materials":[$mats],"accessors":[$accessors],"bufferViews":[$views],""" +
            """"buffers":[{"byteLength":${bin.size}}]}"""
        val jsonBytes = json.encodeToByteArray().let { j -> j + ByteArray((4 - j.size % 4) % 4) { 0x20 } }
        val binBytes = bin.toByteArray().let { b -> b + ByteArray((4 - b.size % 4) % 4) }
        val total = 12 + 8 + jsonBytes.size + (if (binBytes.isNotEmpty()) 8 + binBytes.size else 0)
        val out = Bytes()
        out.int(0x46546C67); out.int(2); out.int(total)
        out.int(jsonBytes.size); out.int(0x4E4F534A); out.bytes(jsonBytes)
        if (binBytes.isNotEmpty()) { out.int(binBytes.size); out.int(0x004E4942); out.bytes(binBytes) }
        return out.toByteArray()
    }

    private fun num(f: Float): String = if (f.isFinite()) f.toString() else "0"

    private class Bytes {
        private var buf = ByteArray(1024); var size = 0; private set
        private fun ensure(k: Int) { if (size + k > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + k)) }
        fun int(v: Int) { ensure(4); buf[size] = v.toByte(); buf[size + 1] = (v shr 8).toByte(); buf[size + 2] = (v shr 16).toByte(); buf[size + 3] = (v shr 24).toByte(); size += 4 }
        fun float(f: Float) = int(f.toRawBits())
        fun bytes(b: ByteArray) { ensure(b.size); b.copyInto(buf, size); size += b.size }
        fun toByteArray() = buf.copyOf(size)
    }
}
