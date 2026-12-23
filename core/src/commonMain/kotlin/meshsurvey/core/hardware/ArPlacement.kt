package meshsurvey.core.hardware

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The parts of in-app AR placement that don't need a phone: the model turned into GPU-ready batches at real size, the
 * matrices, the gesture maths, the 3D-view camera and the saved-preview records. The Android screen only feeds these the
 * camera pose and the surface hit and draws what they return.
 */

/** One colour's triangles, interleaved x, y, z, nx, ny, nz per corner, in metres. */
class ArBatch(val data: FloatArray, val r: Float, val g: Float, val b: Float, val a: Float) {
    val vertices get() = data.size / 6
}

/**
 * A model ready to draw at real size, moved so it stands on its own footprint: the middle of its base is at (0, 0, 0) and
 * +Y is up, so it sits on whatever surface it is placed on. Opaque batches come first.
 */
class ArMesh(val batches: List<ArBatch>, val min: FloatArray, val max: FloatArray, val warnings: List<String>) {
    val sizeX get() = max[0] - min[0]
    val sizeY get() = max[1] - min[1]
    val sizeZ get() = max[2] - min[2]
    val triangles get() = batches.sumOf { it.vertices } / 3

    /** "60 × 30 × 12 mm" style size for the screen. */
    fun sizeText(): String {
        fun mm(m: Float) = (m * 1000).let { if (it >= 20) it.roundToInt().toString() else ((it * 10).roundToInt() / 10.0).toString() }
        return "${mm(sizeX)} × ${mm(sizeZ)} × ${mm(sizeY)} mm"
    }

    companion object {
        /** A phone draws a few hundred thousand flat triangles smoothly; past this the rest is left out and said so. */
        const val MAX_TRIANGLES = 400_000

        fun from(model: GlbModel, maxTriangles: Int = MAX_TRIANGLES): ArMesh {
            val warnings = model.warnings.toMutableList()
            if (model.triangles == 0) throw GlbException("The model has no triangles to place.")
            val (lo, hi) = model.bounds
            val cx = ((lo[0] + hi[0]) / 2).toFloat(); val by = lo[1].toFloat(); val cz = ((lo[2] + hi[2]) / 2).toFloat()
            // One growable float buffer per material (no boxed floats: a big build is millions of values).
            val groups = LinkedHashMap<Int, FloatBuf>()
            var used = 0; var skipped = 0
            for (p in model.primitives) {
                val out = groups.getOrPut(p.material) { FloatBuf() }
                var t = 0
                while (t + 2 < p.indices.size) {
                    if (used >= maxTriangles) { skipped += (p.indices.size - t) / 3; break }
                    val i0 = p.indices[t] * 3; val i1 = p.indices[t + 1] * 3; val i2 = p.indices[t + 2] * 3
                    t += 3
                    if (i0 < 0 || i1 < 0 || i2 < 0 || i0 + 2 >= p.positions.size || i1 + 2 >= p.positions.size || i2 + 2 >= p.positions.size) { skipped++; continue }
                    val ax = p.positions[i0] - cx; val ay = p.positions[i0 + 1] - by; val az = p.positions[i0 + 2] - cz
                    val bx = p.positions[i1] - cx; val byy = p.positions[i1 + 1] - by; val bz = p.positions[i1 + 2] - cz
                    val qx = p.positions[i2] - cx; val qy = p.positions[i2 + 1] - by; val qz = p.positions[i2 + 2] - cz
                    val ux = bx - ax; val uy = byy - ay; val uz = bz - az
                    val vx = qx - ax; val vy = qy - ay; val vz = qz - az
                    var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
                    val len = sqrt(nx * nx + ny * ny + nz * nz)
                    if (!(len > 0f) || len.isNaN()) { skipped++; continue }
                    nx /= len; ny /= len; nz /= len
                    out.add(ax, ay, az, nx, ny, nz); out.add(bx, byy, bz, nx, ny, nz); out.add(qx, qy, qz, nx, ny, nz)
                    used++
                }
            }
            if (skipped > 0) warnings += "$skipped triangles were left out (broken, flat or past the ${maxTriangles / 1000}k-triangle limit for AR)."
            val batches = groups.entries.filter { it.value.size > 0 }.map { (mi, buf) ->
                val m = model.materials.getOrNull(mi)
                ArBatch(buf.toArray(), m?.r ?: 0.72f, m?.g ?: 0.74f, m?.b ?: 0.76f, m?.a ?: 1f)
            }.sortedBy { if (it.a < 0.999f) 1 else 0 }
            if (batches.isEmpty()) throw GlbException("None of the model's triangles could be drawn.")
            val min = floatArrayOf((lo[0] - cx).toFloat(), 0f, (lo[2] - cz).toFloat())
            val max = floatArrayOf((hi[0] - cx).toFloat(), (hi[1] - by).toFloat(), (hi[2] - cz).toFloat())
            return ArMesh(batches, min, max, warnings)
        }
    }
}

/** A FloatArray that doubles when full; [toArray] copies out exactly what was added. */
private class FloatBuf {
    private var a = FloatArray(1024)
    var size = 0
        private set

    fun add(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float) {
        if (size + 6 > a.size) a = a.copyOf(maxOf(a.size * 2, size + 6))
        a[size] = x; a[size + 1] = y; a[size + 2] = z; a[size + 3] = nx; a[size + 4] = ny; a[size + 5] = nz
        size += 6
    }

    fun toArray(): FloatArray = a.copyOf(size)
}

/** 4 × 4 matrices stored column by column, as OpenGL and ARCore use them. */
object Mat4 {
    fun identity() = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }

    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val r = FloatArray(16)
        for (c in 0..3) for (row in 0..3) {
            var s = 0f
            for (k in 0..3) s += a[k * 4 + row] * b[c * 4 + k]
            r[c * 4 + row] = s
        }
        return r
    }

    fun translation(x: Float, y: Float, z: Float) = identity().also { it[12] = x; it[13] = y; it[14] = z }

    /** Turn about +Y; positive angles turn counter-clockwise seen from above. */
    fun rotationY(deg: Float) = identity().also {
        val a = deg * PI.toFloat() / 180f; val c = cos(a); val s = sin(a)
        it[0] = c; it[2] = -s; it[8] = s; it[10] = c
    }

    fun scale(s: Float) = identity().also { it[0] = s; it[5] = s; it[10] = s }

    fun perspective(fovYDeg: Float, aspect: Float, near: Float, far: Float): FloatArray {
        val f = 1f / tan(fovYDeg * PI.toFloat() / 360f)
        return FloatArray(16).also {
            it[0] = f / aspect; it[5] = f; it[10] = (far + near) / (near - far); it[11] = -1f; it[14] = 2f * far * near / (near - far)
        }
    }

    fun lookAt(ex: Float, ey: Float, ez: Float, tx: Float, ty: Float, tz: Float): FloatArray {
        var fx = tx - ex; var fy = ty - ey; var fz = tz - ez
        val fl = sqrt(fx * fx + fy * fy + fz * fz).takeIf { it > 0f } ?: 1f
        fx /= fl; fy /= fl; fz /= fl
        // side = forward × up (up = +Y)
        var sx = -fz; var sz = fx; val sy = 0f
        val sl = sqrt(sx * sx + sz * sz).takeIf { it > 1e-6f } ?: 1f
        sx /= sl; sz /= sl
        val ux = sy * fz - sz * fy; val uy = sz * fx - sx * fz; val uz = sx * fy - sy * fx
        return FloatArray(16).also {
            it[0] = sx; it[4] = sy; it[8] = sz
            it[1] = ux; it[5] = uy; it[9] = uz
            it[2] = -fx; it[6] = -fy; it[10] = -fz
            it[12] = -(sx * ex + sy * ey + sz * ez); it[13] = -(ux * ex + uy * ey + uz * ez); it[14] = fx * ex + fy * ey + fz * ez
            it[15] = 1f
        }
    }

    /** Where (x, y, z) ends up. */
    fun apply(m: FloatArray, x: Float, y: Float, z: Float): FloatArray = floatArrayOf(
        m[0] * x + m[4] * y + m[8] * z + m[12], m[1] * x + m[5] * y + m[9] * z + m[13], m[2] * x + m[6] * y + m[10] * z + m[14])
}

/**
 * How the placed model is turned and sized. [realSize] keeps it at 1:1, which is the point of AR placement; pinching only
 * resizes once the user turns real size off, and the screen always says when it isn't real size.
 */
data class ArPose(val yawDeg: Float = 0f, val scale: Float = 1f, val realSize: Boolean = true) {
    fun turned(byDeg: Float) = copy(yawDeg = normDeg(yawDeg + byDeg))
    fun pinched(ratio: Float) = if (realSize || !(ratio > 0f)) this else copy(scale = (scale * ratio).coerceIn(MIN_SCALE, MAX_SCALE))
    fun withRealSize(on: Boolean) = if (on) copy(realSize = true, scale = 1f) else copy(realSize = false)
    val effectiveScale get() = if (realSize) 1f else scale

    /** The model's matrix on a surface whose pose (from the AR hit or anchor) is [surface]. */
    fun modelMatrix(surface: FloatArray): FloatArray = Mat4.multiply(surface, Mat4.multiply(Mat4.rotationY(yawDeg), Mat4.scale(effectiveScale)))

    fun sizeLabel(): String = if (realSize) "Real size (1:1)" else "Not real size: ${(scale * 100).toInt()}%"

    companion object {
        const val MIN_SCALE = 0.1f
        const val MAX_SCALE = 10f
        fun normDeg(d: Float): Float { var a = d % 360f; if (a > 180f) a -= 360f; if (a <= -180f) a += 360f; return a }
    }
}

object ArGestures {
    /**
     * How far two fingers turned between two moments, as a turn of the model about its up axis. Screen y grows downwards,
     * so a clockwise twist on the screen turns the model clockwise seen from above, which is a negative yaw.
     */
    fun twistYawDeg(ax0: Float, ay0: Float, bx0: Float, by0: Float, ax1: Float, ay1: Float, bx1: Float, by1: Float): Float {
        val a0 = atan2(by0 - ay0, bx0 - ax0); val a1 = atan2(by1 - ay1, bx1 - ax1)
        return -ArPose.normDeg(((a1 - a0) * 180.0 / PI).toFloat())
    }

    fun pinchRatio(ax0: Float, ay0: Float, bx0: Float, by0: Float, ax1: Float, ay1: Float, bx1: Float, by1: Float): Float {
        val d0 = dist(ax0, ay0, bx0, by0); val d1 = dist(ax1, ay1, bx1, by1)
        return if (d0 < 1f) 1f else d1 / d0
    }

    private fun dist(ax: Float, ay: Float, bx: Float, by: Float) = sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay))
}

/** The plain 3D view used where AR isn't available: the camera circles the model. */
data class Orbit(val yawDeg: Float = 35f, val pitchDeg: Float = 25f, val distM: Float = 0.3f) {
    fun dragged(dxPx: Float, dyPx: Float) = copy(yawDeg = ArPose.normDeg(yawDeg - dxPx * 0.3f), pitchDeg = (pitchDeg + dyPx * 0.3f).coerceIn(-10f, 85f))
    fun zoomed(ratio: Float) = if (ratio > 0f) copy(distM = (distM / ratio).coerceIn(0.05f, 50f)) else this

    fun view(mesh: ArMesh): FloatArray {
        val ty = mesh.sizeY / 2f
        val y = (pitchDeg * PI / 180).toFloat(); val a = (yawDeg * PI / 180).toFloat()
        val ex = distM * cos(y) * sin(a); val ez = distM * cos(y) * cos(a); val ey = ty + distM * sin(y)
        return Mat4.lookAt(ex, ey, ez, 0f, ty, 0f)
    }

    companion object {
        fun fitting(mesh: ArMesh) = Orbit(distM = (max(mesh.sizeX, max(mesh.sizeY, mesh.sizeZ)) * 2.4f).coerceIn(0.08f, 40f))
    }
}

/** A saved AR (or 3D view) picture of a build, with how it was placed. The picture file sits next to the list. */
data class ArPreview(
    val id: String,
    val name: String,
    val savedMs: Long,
    val picture: String,
    val surface: String,
    val yawDeg: Float,
    val scale: Float,
    val realSize: Boolean,
    val distanceM: Float? = null,
    val size: String? = null,
)

object ArPreviews {
    private val json = Json { ignoreUnknownKeys = true }
    private val SAFE = Regex("^[A-Za-z0-9_-]{1,64}\\.png$")

    /** Only plain picture names in the previews folder are accepted, so a damaged list can't point anywhere else. */
    fun safePicture(name: String) = SAFE.matches(name)

    fun encode(list: List<ArPreview>): String = buildJsonArray {
        for (p in list) add(buildJsonObject {
            put("id", p.id); put("name", p.name); put("savedMs", p.savedMs); put("picture", p.picture); put("surface", p.surface)
            put("yawDeg", p.yawDeg); put("scale", p.scale); put("realSize", p.realSize)
            p.distanceM?.let { put("distanceM", it) }; p.size?.let { put("size", it) }
        })
    }.toString()

    fun decode(text: String?): List<ArPreview> {
        if (text.isNullOrBlank()) return emptyList()
        val arr = runCatching { json.parseToJsonElement(text) as? JsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull
            fun d(k: String) = o[k]?.jsonPrimitive?.doubleOrNull
            val id = s("id") ?: return@mapNotNull null
            val pic = s("picture")?.takeIf { safePicture(it) } ?: return@mapNotNull null
            ArPreview(id, s("name") ?: "Build", o["savedMs"]?.jsonPrimitive?.longOrNull ?: 0L, pic, s("surface") ?: "",
                (d("yawDeg") ?: 0.0).toFloat(), (d("scale") ?: 1.0).toFloat(), s("realSize") != "false",
                d("distanceM")?.toFloat(), s("size"))
        }
    }

    fun newId(nowMs: Long, salt: Int): String = "ar_${nowMs}_${(salt and 0x7fffffff) % 100000}"

    /** One line for the saved-previews list. */
    fun describe(p: ArPreview): String = buildString {
        append(p.surface.ifBlank { "Placed" })
        append(" · "); append(if (p.realSize) "real size" else "${(p.scale * 100).toInt()}% size")
        p.distanceM?.let { append(" · ${(it * 10).toInt() / 10.0} m away") }
        p.size?.let { append(" · $it") }
    }
}

/** glReadPixels gives RGBA rows bottom-up; Android bitmaps want ARGB ints top-down. */
fun rgbaBottomUpToArgb(bytes: ByteArray, w: Int, h: Int): IntArray {
    val out = IntArray(w * h)
    for (y in 0 until h) {
        val src = (h - 1 - y) * w * 4
        for (x in 0 until w) {
            val o = src + x * 4
            val r = bytes[o].toInt() and 0xFF; val g = bytes[o + 1].toInt() and 0xFF; val b = bytes[o + 2].toInt() and 0xFF
            out[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    return out
}
