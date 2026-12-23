package meshsurvey.ui.planner

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import meshsurvey.core.planner.Propagation
import meshsurvey.core.planner.RepeaterLinks
import meshsurvey.ui.network.Gif
import meshsurvey.ui.network.GifWriter
import meshsurvey.ui.network.NetworkClip
import meshsurvey.ui.network.mp4Writer
import kotlin.coroutines.coroutineContext

/**
 * Cinematic playback export (spec 10): the radio travels the whole route with the camera following it, and each frame is drawn
 * off screen and encoded as an MP4 (where available) or a looping GIF. Every frame carries a PREDICTED caption, so a clip shared
 * on its own is never mistaken for measured coverage. Uses the same quick calculation as dragging, so it stays fast on phones.
 */
object PlannerCinema {
    enum class Format(val label: String, val ext: String, val mime: String) { MP4("MP4", "mp4", "video/mp4"), GIF("GIF", "gif", "image/gif") }

    suspend fun export(st: PlannerState, tm: TextMeasurer, format: Format, seconds: Int = 12, width: Int = if (st.android) 640 else 960,
                       height: Int = if (st.android) 360 else 540, progress: (Float) -> Unit = {}): ByteArray {
        val g = st.grid ?: error("no terrain yet")
        val route = st.route ?: error("no route")
        val fps = if (format == Format.MP4) 24 else 10
        val frames = (fps * seconds).coerceAtLeast(2)
        val keep = Triple(st.f, st.orbit, st.follow)
        st.exporting = true
        st.follow = true
        st.orbit = st.orbit.copy(distance = minOf(st.orbit.distance, 1.5), pitchDeg = 32.0, yawDeg = route.at(0.0).headingDeg)
        val pw = (width + 15) / 16 * 16; val ph = (height + 15) / 16 * 16
        val mp4 = if (format == Format.MP4) mp4Writer(pw, ph, fps) else null
        if (format == Format.MP4 && mp4 == null) { st.exporting = false; error("MP4 isn't available on this device; try GIF") }
        try {
            var gif: GifWriter? = null
            val delays = Gif.delays(frames, fps)
            for (k in 0 until frames) {
                coroutineContext.ensureActive()
                val f = k.toFloat() / (frames - 1)
                val pos = route.at(f.toDouble())
                val x = g.frame.x(pos.lon); val y = g.frame.y(pos.lat)
                val radio = st.radio; val elev = st.elevation()
                val (fp, links) = withContext(Dispatchers.Default) {
                    Propagation.fast(g, x, y, radio, 2, txGroundM = elev.at(pos.lat, pos.lon)) to st.locked.map { RepeaterLinks.evaluate(pos.lat, pos.lon, radio, it, elev, false) }
                }
                st.f = f; st.footprint = fp; st.links = links
                // turn smoothly toward the direction of travel
                val diff = ((pos.headingDeg - st.orbit.yawDeg + 540) % 360) - 180
                st.orbit = st.orbit.copy(yawDeg = (st.orbit.yawDeg + diff * 0.15 + 360) % 360)
                val px = frame(st, tm, width, height)
                if (mp4 != null) withContext(Dispatchers.Default) { mp4.frame(NetworkClip.pad(px, width, height, pw, ph)) }
                else {
                    val w0 = gif ?: withContext(Dispatchers.Default) { GifWriter(width, height, Gif.palette(listOf(px))) }.also { gif = it }
                    withContext(Dispatchers.Default) { w0.frame(px, delays[k]) }
                }
                progress((k + 1f) / frames)
            }
            return withContext(Dispatchers.Default) { mp4?.finish() ?: gif!!.finish() }
        } catch (e: Throwable) {
            mp4?.cancel(); throw e
        } finally {
            st.f = keep.first; st.orbit = keep.second; st.follow = keep.third
            st.exporting = false
        }
    }

    /** One frame off screen, as ARGB pixels. */
    fun frame(st: PlannerState, tm: TextMeasurer, width: Int, height: Int): IntArray {
        val img = ImageBitmap(width, height)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), Size(width.toFloat(), height.toFloat())) {
            drawRect(PInk.bg)
            paintPlanner(st, tm)
            val cap = tm.measure("PREDICTED  ·  model estimate from terrain, not measured  ·  MeshSurvey", TextStyle(color = PInk.predicted, fontSize = 13.sp))
            drawRect(Color(0xCC0B1620), Offset(0f, height - cap.size.height - 14f), Size(width.toFloat(), cap.size.height + 14f))
            drawText(cap, topLeft = Offset(12f, height - cap.size.height - 7f))
            val title = tm.measure(st.routeName.uppercase(), TextStyle(color = PInk.text, fontSize = 15.sp))
            drawText(title, topLeft = Offset(12f, 10f))
        }
        val px = IntArray(width * height)
        img.readPixels(px)
        return px
    }
}
