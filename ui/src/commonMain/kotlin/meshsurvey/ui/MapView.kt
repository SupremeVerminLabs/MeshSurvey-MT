package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import meshsurvey.core.map.MapTurn
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tan

/** Web Mercator in normalised world units (0..1). */
object Mercator {
    fun x(lon: Double) = (lon + 180.0) / 360.0
    fun y(lat: Double): Double {
        val r = lat.coerceIn(-85.05, 85.05) * PI / 180
        return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2
    }
    fun lon(x: Double) = x * 360.0 - 180.0
    fun lat(y: Double) = atan(sinh(PI * (1 - 2 * y))) * 180 / PI
    private fun sinh(v: Double) = (exp(v) - exp(-v)) / 2
}

class MapState(lat: Double = 20.0, lon: Double = 0.0, zoom: Double = 2.0) {
    var cx by mutableStateOf(Mercator.x(lon))
    var cy by mutableStateOf(Mercator.y(lat))
    var zoom by mutableStateOf(zoom)
    /** Heading-up: the compass direction shown at the top of the screen (0 = north up). The map turns by -bearing. */
    var bearing by mutableStateOf(0.0)
    val worldPx get() = 256.0 * 2.0.pow(zoom)

    fun centerOn(lat: Double, lon: Double, z: Double? = null) { cx = Mercator.x(lon); cy = Mercator.y(lat); z?.let { zoom = it } }
    /** Drags by a screen vector (turned back into map directions when the map is heading-up). */
    fun pan(dx: Float, dy: Float) {
        val (mx, my) = MapTurn.toFrame(dx.toDouble(), dy.toDouble(), bearing)
        cx = (cx - mx / worldPx).let { it - floor(it) }
        cy = (cy - my / worldPx).coerceIn(0.0, 1.0)
    }
    /** Zooms by [f] keeping the map point under the screen point [focus] where it is. */
    fun zoomBy(f: Float, focus: Offset, size: Size) {
        val (rx, ry) = MapTurn.toFrame((focus.x - size.width / 2).toDouble(), (focus.y - size.height / 2).toDouble(), bearing)
        val fx = cx + rx / worldPx
        val fy = cy + ry / worldPx
        zoom = (zoom + ln(f.toDouble()) / ln(2.0)).coerceIn(2.0, 19.0)
        cx = fx - rx / worldPx
        cy = (fy - ry / worldPx).coerceIn(0.0, 1.0)
    }
}

/**
 * Converts between lat/lon and pixels of the north-up drawing frame of [size]. North up, the frame is the screen; heading-up,
 * it is a larger square drawn turned about the screen centre (see [MapTurn]), so overlays still draw plain north-up shapes.
 */
class Projector(private val s: MapState, val size: Size) {
    private val w = s.worldPx
    fun toOffset(lat: Double, lon: Double): Offset {
        var dx = Mercator.x(lon) - s.cx
        if (dx > 0.5) dx -= 1.0 else if (dx < -0.5) dx += 1.0
        return Offset((size.width / 2 + dx * w).toFloat(), (size.height / 2 + (Mercator.y(lat) - s.cy) * w).toFloat())
    }
    fun toLatLon(o: Offset): Pair<Double, Double> {
        val x = s.cx + (o.x - size.width / 2) / w
        val y = s.cy + (o.y - size.height / 2) / w
        return Mercator.lat(y) to Mercator.lon(x - floor(x))
    }
    /** Ground metres represented by one screen pixel at latitude [lat]. */
    fun metersPerPx(lat: Double) = 40_075_016.686 * cos(lat * PI / 180) / w
}

private const val USGS = "https://basemap.nationalmap.gov/arcgis/rest/services"

/**
 * Built-in background maps. The USGS National Map services are US Government work (public domain, free, no key); USGS asks
 * for the credit shown. Their imagery is NAIP aerial photography (about 1 m) over the lower 48 states, coarser satellite
 * imagery elsewhere; the services draw to zoom 16, and closer than that the zoom-16 picture is enlarged.
 */
enum class BaseMap(val label: String, val url: String, val attribution: String, val maxZoom: Int, val dimInDark: Boolean) {
    STREETS("Streets", "https://tile.openstreetmap.org/{z}/{x}/{y}.png", "© OpenStreetMap contributors", 19, true),
    SATELLITE("Satellite", "$USGS/USGSImageryOnly/MapServer/tile/{z}/{y}/{x}",
        "Imagery: USDA, USGS The National Map", 16, false),
    SATELLITE_ROADS("Satellite + roads", "$USGS/USGSImageryTopo/MapServer/tile/{z}/{y}/{x}",
        "Imagery and roads: USGS The National Map", 16, false),
    TOPO("Topo", "$USGS/USGSTopo/MapServer/tile/{z}/{y}/{x}", "Topo: USGS The National Map", 16, true),
}

/** Hill shading laid over any background map (USGS shaded relief, lower 48 US states and more), darker on slopes facing away from the light. */
const val RELIEF_URL = "$USGS/USGSShadedReliefOnly/MapServer/tile/{z}/{y}/{x}"
const val RELIEF_MAX_ZOOM = 16

/**
 * Tile loader with the OpenStreetMap tile usage policy in mind: at most 2 concurrent
 * downloads, disk caching (platform side), no bulk/prefetch downloading.
 */
class TileLoader(private val platform: PlatformServices, private val scope: CoroutineScope) {
    var urlTemplate by mutableStateOf("https://tile.openstreetmap.org/{z}/{x}/{y}.png")
    var offlineOnly by mutableStateOf(false)
    var attribution by mutableStateOf("© OpenStreetMap contributors")
    /** The built-in map in use, or null for a custom URL or a local MBTiles file. */
    val baseMap: BaseMap? get() = BaseMap.entries.firstOrNull { it.url == urlTemplate }
    /** Deepest zoom the source has tiles for; closer in, its deepest tiles are drawn enlarged. */
    val maxZoom: Int get() = baseMap?.maxZoom ?: 19
    /** Bright street maps are dimmed in the dark theme; photos are not (they are dark already). */
    val dimInDark: Boolean get() = baseMap?.dimInDark ?: true
    fun use(b: BaseMap) {
        if (urlTemplate == b.url) return
        urlTemplate = b.url; attribution = b.attribution; clearMemory()
    }
    private val images = mutableStateMapOf<String, ImageBitmap>()
    private val order = ArrayDeque<String>()
    private val inflight = HashSet<String>()
    private val missing = HashMap<String, Int>()

    fun clearMemory() { images.clear(); order.clear(); missing.clear() }

    fun get(z: Int, x: Int, y: Int): ImageBitmap? {
        val url = urlTemplate.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")
        val key = (if (offlineOnly) "o:" else "n:") + url
        images[key]?.let { return it }
        if (key in inflight || (missing[key] ?: 0) >= 2 || inflight.size >= 2) return null
        inflight += key
        scope.launch {
            val img = try { platform.tileBytes(url, offlineOnly)?.let { decodeImage(it) } } catch (_: Exception) { null }
            inflight -= key
            if (img != null) {
                images[key] = img; order.addLast(key)
                while (order.size > 400) images.remove(order.removeFirst())
            } else missing[key] = (missing[key] ?: 0) + 1
        }
        return null
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SlippyMap(
    state: MapState,
    tiles: TileLoader,
    modifier: Modifier = Modifier,
    onTap: (Projector, Offset) -> Unit = { _, _ -> },
    overlay: DrawScope.(Projector) -> Unit = {},
    /** A failing overlay layer is reported here and skipped for that frame instead of closing the app. */
    onDrawError: (Throwable) -> Unit = {},
    /** Hold: touches and the wheel no longer move or zoom the map (taps still work). */
    locked: Boolean = false,
    /** Hill shading drawn over the background map (multiplied, so valleys and slopes darken without hiding the map). */
    relief: TileLoader? = null,
    reliefStrength: Float = 0.55f,
    /** The user dragged the map by hand (Follow switches itself off). */
    onUserPan: () -> Unit = {},
) {
    val isLocked by rememberUpdatedState(locked)
    val userPan by rememberUpdatedState(onUserPan)
    // plain holder (not snapshot state): written during draw, read by gesture handlers
    val sizeRef = remember { arrayOf(Size(1f, 1f)) }
    val tapHandler by rememberUpdatedState(onTap)
    // Dark theme: the street tiles are bright, so they are dimmed under the survey layers (which keep full colour).
    val dimTiles = Pal.dark && tiles.dimInDark
    Box(modifier.clipToBounds()) {  // tiles and overlays must not draw over the filter bar or panels
        Canvas(
            Modifier.matchParentSize()
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        if (isLocked) return@detectTransformGestures
                        if (zoom == 1f && (pan.x != 0f || pan.y != 0f)) userPan()
                        state.pan(pan.x, pan.y)
                        if (zoom != 1f) state.zoomBy(zoom, centroid, sizeRef[0])
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { off ->
                        // the tap in the north-up frame's pixels (the same as the screen when the map is north up)
                        val scr = sizeRef[0]
                        val (fw, fh) = MapTurn.frameSize(scr.width, scr.height, state.bearing)
                        val (rx, ry) = MapTurn.toFrame((off.x - scr.width / 2).toDouble(), (off.y - scr.height / 2).toDouble(), state.bearing)
                        tapHandler(Projector(state, Size(fw, fh)), Offset(fw / 2 + rx.toFloat(), fh / 2 + ry.toFloat()))
                    }
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent()
                            if (e.type == PointerEventType.Scroll) {
                                val ch = e.changes.firstOrNull() ?: continue
                                val d = ch.scrollDelta.y
                                if (d != 0f && !isLocked) state.zoomBy(if (d > 0) 0.8f else 1.25f, ch.position, sizeRef[0])
                                ch.consume()
                            }
                        }
                    }
                }
        ) {
            sizeRef[0] = size
            drawRect(Color(if (tiles.dimInDark) 0xFFE8E4DC else 0xFF2B2F33))   // behind tiles: land colour for street maps, dark for photos
            val bearing = state.bearing
            val (fw, fh) = MapTurn.frameSize(size.width, size.height, bearing)
            // Heading-up: draw the north-up picture in a frame big enough to cover the screen, turned about the screen centre.
            withTransform({
                if (bearing != 0.0) { rotate(-bearing.toFloat(), center); translate((size.width - fw) / 2, (size.height - fh) / 2) }
            }) {
                // past the source's deepest zoom its deepest tiles are drawn enlarged (no blank map when zoomed right in)
                val z = floor(state.zoom).toInt().coerceIn(0, tiles.maxZoom)
                val n = 1 shl z
                val tilePx = 256.0 * 2.0.pow(state.zoom - z)
                val left = state.cx * state.worldPx - fw / 2
                val top = state.cy * state.worldPx - fh / 2
                val x0 = floor(left / tilePx).toInt(); val x1 = floor((left + fw) / tilePx).toInt()
                val y0 = floor(top / tilePx).toInt().coerceAtLeast(0); val y1 = floor((top + fh) / tilePx).toInt().coerceAtMost(n - 1)
                val sz = tilePx.roundToInt() + 1
                for (ty in y0..y1) for (tx in x0..x1) {
                    val wx = ((tx % n) + n) % n
                    val img = tiles.get(z, wx, ty) ?: continue
                    drawImage(img, srcOffset = IntOffset.Zero, srcSize = IntSize(img.width, img.height),
                        dstOffset = IntOffset((tx * tilePx - left).roundToInt(), (ty * tilePx - top).roundToInt()), dstSize = IntSize(sz, sz))
                }
                if (relief != null) {
                    val rz = floor(state.zoom).toInt().coerceIn(0, RELIEF_MAX_ZOOM)
                    val rn = 1 shl rz
                    val rPx = 256.0 * 2.0.pow(state.zoom - rz)
                    val rx0 = floor(left / rPx).toInt(); val rx1 = floor((left + fw) / rPx).toInt()
                    val ry0 = floor(top / rPx).toInt().coerceAtLeast(0); val ry1 = floor((top + fh) / rPx).toInt().coerceAtMost(rn - 1)
                    val rsz = rPx.roundToInt() + 1
                    for (ty in ry0..ry1) for (tx in rx0..rx1) {
                        val img = relief.get(rz, ((tx % rn) + rn) % rn, ty) ?: continue
                        drawImage(img, srcOffset = IntOffset.Zero, srcSize = IntSize(img.width, img.height),
                            dstOffset = IntOffset((tx * rPx - left).roundToInt(), (ty * rPx - top).roundToInt()), dstSize = IntSize(rsz, rsz),
                            alpha = reliefStrength, blendMode = androidx.compose.ui.graphics.BlendMode.Multiply)
                    }
                }
                if (dimTiles) drawRect(Color.Black.copy(alpha = 0.4f), Offset.Zero, Size(fw, fh))
                try { overlay(Projector(state, Size(fw, fh))) } catch (e: Exception) { onDrawError(e) }
            }
        }
    }
}

