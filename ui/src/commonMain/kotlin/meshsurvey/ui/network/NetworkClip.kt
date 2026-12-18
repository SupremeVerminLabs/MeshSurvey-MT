package meshsurvey.ui.network

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.TextMeasurer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** How long a clip runs: a fixed block, or Free (records what happens on screen until Stop, up to [NetworkClip.FREE_LIMIT] s). */
enum class ClipLength(val seconds: Int?, val label: String) { FIVE(5, "5 s"), TEN(10, "10 s"), THIRTY(30, "30 s"), FREE(null, "Free") }

/** How the camera moves in a fixed-length clip. */
/** What the clip is saved as: a GIF loops everywhere, an MP4 is smaller and plays in phone galleries and on social media. */
enum class ClipFormat(val label: String, val ext: String, val mime: String) {
    GIF("GIF", "gif", "image/gif"), MP4("MP4", "mp4", "video/mp4")
}

enum class ClipMotion(val label: String) { NOW("As it moves now"), FLIGHT("Flight path") }

/** One frame of a clip: the graph and screen state to draw, and the render time (which moves the flow lights). */
data class ClipFrame(val data: NetData, val ui: NetUi, val seconds: Float)

/**
 * Moving clips of the web, saved as GIF. Every frame is drawn offscreen through [NetworkExport.render], the same painter as the
 * saved picture, at a steady frame rate, so a clip is smooth even when the screen itself stutters. Fixed-length clips are planned
 * here from the current view; Free clips replay the states [ClipRecorder] sampled from the screen while it recorded.
 */
object NetworkClip {
    const val FREE_LIMIT = 60
    /** Galaxy orbit speed on screen, radians per second (NetworkView's loop). */
    const val ORBIT_SPEED = .21f
    /** Widest clip in pixels; keeps files and the time to make them reasonable on a phone. */
    const val MAX_WIDTH = 720

    fun fps(length: ClipLength) = if (length == ClipLength.FIVE || length == ClipLength.TEN) 20 else 15

    fun fileName(view: View, format: ClipFormat = ClipFormat.GIF) = NetworkExport.fileName(view).removeSuffix(".png") + "." + format.ext

    /** Pads a [w] x [h] frame to [pw] x [ph] by repeating its last column and row (MP4 needs sizes in steps of 16). */
    fun pad(px: IntArray, w: Int, h: Int, pw: Int, ph: Int): IntArray {
        if (w == pw && h == ph) return px
        val out = IntArray(pw * ph)
        for (y in 0 until ph) {
            val src = minOf(y, h - 1) * w
            val row = y * pw
            px.copyInto(out, row, src, src + w)
            val edge = px[src + w - 1]
            for (x in w until pw) out[row + x] = edge
        }
        return out
    }

    /** Whether "As it moves now" would move at all: the orbit (Galaxy) or the flow lights are running. */
    fun moving(ui: NetUi) = (ui.orbit && ui.galaxy) || ui.flow

    /**
     * The flight path at progress [p] (0 to 1) from [start]: in Galaxy one full turn while tilting up and zooming in and back; in
     * Web and Terrain a slow zoom in and back with a small drift. p = 0 and p = 1 give the same picture and the motion eases at both
     * ends, so the GIF loops without a jump.
     */
    fun flight(start: Camera, view: View, p: Float): Camera {
        val swell = ((1 - cos(2 * PI * p)) / 2).toFloat()
        return if (view == View.GALAXY)
            start.copy(yaw = start.yaw + (2 * PI * p).toFloat(), pitch = (start.pitch + .42f * swell).coerceIn(-1.5f, 1.5f),
                zoom = start.zoom * (1 + .38f * swell))
        else start.copy(zoom = start.zoom * (1 + .32f * swell),
            dx = start.dx + 26f * sin(2 * PI * p).toFloat(), dy = start.dy - 14f * swell)
    }

    /** The frames of a fixed-length clip starting from what's on screen ([ui] at render time [seconds]). */
    fun plan(data: NetData, ui: NetUi, seconds: Float, length: ClipLength, motion: ClipMotion): List<ClipFrame> {
        val total = requireNotNull(length.seconds) { "Free clips are recorded, not planned" }
        val fps = fps(length)
        val n = total * fps
        // The clip shows the graph as drawn, without the hover highlight or an open phone sheet.
        val base = ui.copy(hover = null, sheet = null, notice = null)
        return List(n) { i ->
            val t = i.toFloat() / fps
            val time = if (ui.flow) seconds + t else seconds
            val camera = when (motion) {
                ClipMotion.FLIGHT -> flight(base.camera, ui.settings.view, i.toFloat() / n)
                ClipMotion.NOW -> if (ui.orbit && ui.galaxy) base.camera.copy(yaw = base.camera.yaw + ORBIT_SPEED * t) else base.camera
            }
            ClipFrame(data, base.copy(camera = camera), time)
        }
    }

    /** Pixels per dp for a viewport [width] dp wide: up to 1.5, and no wider than [MAX_WIDTH] pixels. */
    fun scaleFor(width: Int) = min(1.5f, MAX_WIDTH.toFloat() / width.coerceAtLeast(1)).coerceAtLeast(.4f)

    /**
     * Draws [frames] and encodes them as a looping GIF, or an MP4 when [format] says so, at [fps]. Drawing happens on the caller's thread (the UI thread, where the
     * painter and fonts live), one frame at a time; colour matching and compression run on a background thread in between, so the
     * screen keeps responding. [progress] gets 0 to 1. Cancelling the calling coroutine stops it.
     */
    suspend fun make(
        frames: List<ClipFrame>, fps: Int, width: Int, height: Int, phone: Boolean, measurer: TextMeasurer, savedAt: String,
        relief: ImageBitmap?, progress: (Float) -> Unit = {}, format: ClipFormat = ClipFormat.GIF,
    ): ByteArray {
        require(frames.isNotEmpty()) { "no frames" }
        val scale = scaleFor(width)
        fun shot(f: ClipFrame): Pair<ImageBitmap, IntArray> {
            val img = NetworkExport.render(f.data, f.ui, width, height, phone, measurer, savedAt, f.seconds,
                relief.takeIf { f.ui.settings.view == View.TERRAIN }, scale)
            val px = IntArray(img.width * img.height)
            img.readPixels(px)
            return img to px
        }
        if (format == ClipFormat.MP4) {
            val first = shot(frames[0])
            val w = first.first.width; val h = first.first.height
            val pw = (w + 15) / 16 * 16; val ph = (h + 15) / 16 * 16
            val writer = mp4Writer(pw, ph, fps) ?: error("MP4 isn't available here")
            try {
                for ((i, f) in frames.withIndex()) {
                    coroutineContext.ensureActive()
                    val px = if (i == 0) first.second else shot(f).second
                    withContext(Dispatchers.Default) { writer.frame(pad(px, w, h, pw, ph)) }
                    progress((i + 1f) / frames.size)
                }
                return withContext(Dispatchers.Default) { writer.finish() }
            } catch (e: Throwable) { writer.cancel(); throw e }
        }
        // One palette for the whole clip, from its start, a third in and two thirds in, so colours don't flicker.
        val samples = listOf(0, frames.size / 3, frames.size * 2 / 3).distinct().map { shot(frames[it]) }
        val w = samples[0].first.width; val h = samples[0].first.height
        val writer = withContext(Dispatchers.Default) { GifWriter(w, h, Gif.palette(samples.map { it.second })) }
        val delays = Gif.delays(frames.size, fps)
        for ((i, f) in frames.withIndex()) {
            coroutineContext.ensureActive()
            val px = if (i == 0) samples[0].second else shot(f).second
            withContext(Dispatchers.Default) { writer.frame(px, delays[i]) }
            progress((i + 1f) / frames.size)
        }
        return withContext(Dispatchers.Default) { writer.finish() }
    }
}

/**
 * Free recording: samples what the screen shows at a steady [fps] while the user moves around, selects nodes or changes
 * settings, up to [limitSeconds]. [tick] is called once per displayed frame with the time since the last one.
 */
class ClipRecorder(val fps: Int = NetworkClip.fps(ClipLength.FREE), val limitSeconds: Int = NetworkClip.FREE_LIMIT) {
    private val taken = ArrayList<ClipFrame>()
    private var elapsed = 0f
    val frames: List<ClipFrame> get() = taken
    val full get() = taken.size >= fps * limitSeconds
    /** Seconds recorded so far. */
    val seconds get() = taken.size / fps

    /** Adds the frames due by now (the first at once); returns true once the limit is reached. */
    fun tick(dt: Float, take: () -> ClipFrame): Boolean {
        if (taken.isEmpty()) taken += take()
        elapsed += dt.coerceAtLeast(0f)
        while (!full && taken.size <= elapsed * fps) taken += take()
        return full
    }
}
