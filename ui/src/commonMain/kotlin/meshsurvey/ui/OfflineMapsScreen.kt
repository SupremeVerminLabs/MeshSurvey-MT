package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import meshsurvey.core.map.OfflineAreas
import meshsurvey.core.map.OfflineAreas.Area
import meshsurvey.core.map.OfflineAreas.Bounds
import meshsurvey.core.map.OfflineAreas.Layer
import meshsurvey.core.map.OfflineAreas.State
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow

private const val META_KEY = "offline_areas"

fun Layer.url(): String = when (this) {
    Layer.TOPO -> BaseMap.TOPO.url
    Layer.SATELLITE -> BaseMap.SATELLITE.url
    Layer.SATELLITE_ROADS -> BaseMap.SATELLITE_ROADS.url
    Layer.RELIEF -> RELIEF_URL
}

/**
 * Keeps the saved offline areas and runs one download at a time. Tiles go into a folder per area that the map reads before
 * anything else, so a saved area works with no signal and whatever background map is picked among the saved layers.
 */
class OfflineMapManager(private val platform: PlatformServices, private val getMeta: (String) -> String?,
                        private val setMeta: (String, String) -> Unit, private val scope: CoroutineScope) {
    var areas by mutableStateOf(OfflineAreas.afterRestart(OfflineAreas.decode(getMeta(META_KEY))))
        private set
    /** Screenshots and the demo: made-up areas shown instead of the saved ones, never written. */
    var demo by mutableStateOf<List<Area>?>(null)
    val shown: List<Area> get() = demo ?: areas
    private var job: Job? = null
    val busyId: Long? get() = areas.firstOrNull { it.state == State.DOWNLOADING }?.id

    private fun persist() = setMeta(META_KEY, OfflineAreas.encode(areas))
    private fun put(a: Area) { areas = OfflineAreas.upsert(areas, a) }

    fun add(name: String, b: Bounds, minZoom: Int, maxZoom: Int, layers: List<Layer>, nowMs: Long) {
        val a = Area(OfflineAreas.nextId(areas), name.trim().ifBlank { "Area ${areas.size + 1}" }, b.west, b.south, b.east, b.north,
            minZoom, maxZoom, layers, nowMs, OfflineAreas.totalTiles(b, minZoom, maxZoom, layers).toInt())
        put(a); persist(); start(a.id)
    }

    /** Starts (or carries on) a download; tiles already saved are skipped quickly, so carrying on starts from the top. */
    fun start(id: Long) {
        if (job?.isActive == true) pause()
        val a0 = areas.firstOrNull { it.id == id } ?: return
        put(a0.copy(state = State.DOWNLOADING, saved = 0, failed = 0, bytes = 0)); persist()
        job = scope.launch {
            val b = Bounds(a0.west, a0.south, a0.east, a0.north)
            var saved = 0; var failed = 0; var bytes = 0L; var n = 0
            fun flush(state: State) {
                val cur = areas.firstOrNull { it.id == id } ?: return
                put(cur.copy(saved = saved, failed = failed, bytes = bytes, state = state))
            }
            for ((z, x, y) in OfflineAreas.tiles(b, a0.minZoom, a0.maxZoom)) {
                for (layer in a0.layers) {
                    if (!isActive) return@launch
                    val url = layer.url().replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")
                    val size = platform.saveOfflineTile(id, url)
                    if (size >= 0) { saved++; bytes += size } else failed++
                    if (++n % 12 == 0) flush(State.DOWNLOADING)
                    if (n % 240 == 0) persist()
                    delay(15)   // a gentle pace for a free public service
                }
            }
            flush(if (failed == 0) State.READY else State.PARTIAL); persist()
        }
    }

    fun pause() {
        job?.cancel(); job = null
        areas = areas.map { if (it.state == State.DOWNLOADING) it.copy(state = State.PAUSED) else it }; persist()
    }

    fun delete(id: Long) {
        if (busyId == id) pause()
        scope.launch { platform.deleteOfflineArea(id) }
        areas = areas.filterNot { it.id == id }; persist()
    }
}

/** The part of the world the main map shows now (north up; a turned map uses the box around what is on screen). */
internal fun viewBounds(model: UiModel): Bounds? {
    val (w, h) = model.mapViewPx ?: return null
    val s = model.map
    val half = maxOf(w, h) * (if (s.bearing != 0.0) 0.71 else 0.5)
    val hw = (if (s.bearing != 0.0) half else w / 2.0) / s.worldPx
    val hh = (if (s.bearing != 0.0) half else h / 2.0) / s.worldPx
    val west = Mercator.lon(s.cx - hw); val east = Mercator.lon(s.cx + hw)
    if (s.cx - hw < 0 || s.cx + hw > 1) return null   // across the date line or wider than the world
    return Bounds(west, Mercator.lat((s.cy + hh).coerceAtMost(1.0)), east, Mercator.lat((s.cy - hh).coerceAtLeast(0.0)))
}

/** Zoom that fits [b] into a view of [w] × [h] pixels. */
internal fun fitZoom(b: Bounds, w: Float, h: Float): Double {
    val dx = Mercator.x(b.east) - Mercator.x(b.west); val dy = Mercator.y(b.south) - Mercator.y(b.north)
    val zx = ln(w / (256.0 * dx.coerceAtLeast(1e-9))) / ln(2.0); val zy = ln(h / (256.0 * dy.coerceAtLeast(1e-9))) / ln(2.0)
    return (minOf(zx, zy) - 0.15).coerceIn(2.0, 18.0)
}

/** Made-up areas for the demo and screenshots, around [lat], [lon]; nothing is downloaded or saved. */
fun demoOfflineAreas(lat: Double, lon: Double, nowMs: Long): List<Area> {
    fun box(dLat: Double, dLon: Double, w: Double, h: Double) = Bounds(lon + dLon - w, lat + dLat - h, lon + dLon + w, lat + dLat + h)
    val a = box(0.0, 0.0, 0.05, 0.035); val b = box(0.09, -0.14, 0.12, 0.08); val c = box(-0.05, 0.11, 0.03, 0.02)
    fun t(x: Bounds, z0: Int, z1: Int, l: List<Layer>) = OfflineAreas.totalTiles(x, z0, z1, l).toInt()
    val la = listOf(Layer.TOPO, Layer.RELIEF); val lb = listOf(Layer.SATELLITE_ROADS); val lc = listOf(Layer.TOPO, Layer.SATELLITE, Layer.RELIEF)
    val ta = t(a, 6, 15, la); val tb = t(b, 6, 13, lb); val tc = t(c, 6, 16, lc)
    return listOf(
        Area(1, "Ridge repeater site", a.west, a.south, a.east, a.north, 6, 15, la, nowMs - 3 * 86_400_000L, ta, ta, 0, ta * 17_000L, State.READY),
        Area(2, "Valley drive", b.west, b.south, b.east, b.north, 6, 13, lb, nowMs - 3_600_000L, tb, (tb * 0.46).toInt(), 0, (tb * 0.46 * 36_000).toLong(), State.DOWNLOADING),
        Area(3, "Old mine road", c.west, c.south, c.east, c.north, 6, 16, lc, nowMs - 9 * 86_400_000L, tc, tc - 14, 14, (tc - 14) * 21_000L, State.PARTIAL),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OfflineMapsScreen(model: UiModel) {
    // Astra frame 18 on a phone in the Standard and Bright sun themes; other themes and desktop keep this page
    if (Ax.on && LocalUiVariant.current == UiVariant.ANDROID) { AxOfflineMaps(model); return }
    val mgr = model.offlineMaps
    val bounds = viewBounds(model)
    var layers by remember { mutableStateOf(listOf(Layer.TOPO, Layer.RELIEF)) }
    var depth by remember { mutableStateOf(14) }
    var name by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf<Area?>(null) }
    val minZoom = OfflineAreas.MIN_ZOOM

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            if (!LocalCompact.current) Text("15 / FOR PLACES WITH NO SIGNAL", fontFamily = MonoFamily, fontSize = 12.sp, color = Pal.muted)
            Text("OFFLINE MAPS", style = Condensed, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface)
        }
        Text("Save the part of the map you're looking at, so the map still works out where there's no phone signal. " +
            "Saved areas are used automatically.", fontSize = 14.sp)

        val list = mgr.shown
        // Once something is saved, the new-area form folds away so the saved areas are what you see first.
        GearPanel("M1", "SAVE THE AREA ON THE MAP", foldedSummary = if (list.isNotEmpty()) "Pick layers and detail for what the map shows now, then save it for offline use." else null) {
            if (bounds == null) {
                Text("Open the map first and move it to the place you want to save. This screen saves what the map shows.",
                    fontSize = 13.sp, color = Pal.muted)
                OutlinedButton(onClick = { model.tabRequest = Tab.MAP }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Go to the map") }
                return@GearPanel
            }
            AreaPreview(model, bounds, Modifier.fillMaxWidth().height(190.dp), live = true)
            Text("LAYERS", style = Condensed, fontSize = 13.sp, letterSpacing = 1.2.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Layer.entries.forEach { l ->
                    GearPill(l.label, l in layers) { layers = if (l in layers) layers - l else (layers + l).sortedBy { it.ordinal } }
                }
            }
            Text("HOW CLOSE IN", style = Condensed, fontSize = 13.sp, letterSpacing = 1.2.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(12 to "Overview", 14 to "Roads and tracks", 16 to "Most detail").forEach { (z, label) ->
                    GearPill("$label · z$z", depth == z) { depth = z }
                }
            }
            val total = OfflineAreas.totalTiles(bounds, minZoom, depth, layers)
            val tooBig = total > OfflineAreas.MAX_TILES
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GearReadout("Area", OfflineAreas.extent(bounds), width = 150.dp)
                GearReadout("Tiles", "%,d".format(total), if (tooBig) Pal.bad else MaterialTheme.colorScheme.onSurface, width = 110.dp)
                GearReadout("About", OfflineAreas.sizeText(OfflineAreas.estimateBytes(bounds, minZoom, depth, layers)), width = 110.dp)
            }
            when {
                layers.isEmpty() -> Text("Pick at least one layer.", fontSize = 13.sp, color = Pal.warn)
                tooBig -> {
                    val best = OfflineAreas.deepestAllowed(bounds, minZoom, layers)
                    Text("That's more than ${"%,d".format(OfflineAreas.MAX_TILES)} tiles. Zoom the map in to a smaller area, pick fewer layers" +
                        (if (best != null) ", or go to z$best." else "."), fontSize = 13.sp, color = Pal.warn)
                }
            }
            OutlinedTextField(name, { name = it.take(40) }, label = { Text("Name (optional)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            val busy = mgr.busyId != null
            OutlinedButton(enabled = !tooBig && layers.isNotEmpty() && !busy && mgr.demo == null && !model.offlineMode,
                onClick = { mgr.add(name, bounds, minZoom, depth, layers, model.station.clock.wallMs()); name = "" },
                modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Save for offline use") }
            if (model.offlineMode) Text("Offline mode is on in Settings, so nothing can be downloaded. Turn it off to save an area.",
                fontSize = 12.sp, color = Pal.muted)
            else if (busy) Text("Another area is downloading. Pause it or wait for it to finish.", fontSize = 12.sp, color = Pal.muted)
        }

        GearPanel("M2", "SAVED AREAS · ${list.size}", right = {
            val total = list.sumOf { it.bytes }
            if (total > 0) Text(OfflineAreas.sizeText(total), fontFamily = MonoFamily, fontSize = 12.sp, color = Pal.muted)
        }) {
            if (list.isEmpty()) Text("Nothing saved yet.", fontSize = 13.sp, color = Pal.muted)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val narrow = maxWidth < 640.dp
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    list.forEach { a ->
                        AreaCard(model, a, if (narrow) Modifier.fillMaxWidth() else Modifier.width(420.dp),
                            onDelete = { confirmDelete = a })
                    }
                }
            }
        }
        GearPanel("M3", "CHECK A ROUTE FOR GAPS", foldedSummary = "See which stretches of a saved route have no offline map yet.") {
            val routes = remember(model.routesCache) { model.routes() }
            var pick by remember { mutableStateOf<Long?>(null) }
            if (routes.isEmpty()) {
                Text("Import a GPX or KML route under Routes and spots, then check here which stretches of it have maps saved.",
                    fontSize = 13.sp, color = Pal.muted, modifier = Modifier.testTag("om.noroutes"))
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    routes.forEach { r ->
                        androidx.compose.material3.FilterChip(pick == r.id, { pick = if (pick == r.id) null else r.id }, { Text(r.name, maxLines = 1) },
                            Modifier.heightIn(min = Dimens.touch).testTag("om.route.${r.id}"))
                    }
                }
                routes.firstOrNull { it.id == pick }?.let { r ->
                    RouteCheckCard(r, false, model.platform::offlineTileSaved) { lat, lon, z ->
                        model.shownRoute = r; model.map.centerOn(lat, lon, z.toDouble()); model.tabRequest = Tab.MAP }
                }
            }
        }
        GearPanel("M4", "HOW IT WORKS", foldedSummary = "Saved areas are used first. Maps come from the USGS National Map; OpenStreetMap streets can't be saved ahead of time.") {
            Text("The map looks in your saved areas before anything else, signal or not, and only downloads what isn't saved. " +
                "Turn on Offline mode in Settings to stop it downloading anything at all. A download carries on from where it " +
                "stopped after you pause it or close the app.", fontSize = 13.sp, color = Pal.muted)
            Text("These maps come from the USGS National Map (public domain, best in the United States). Street maps from OpenStreetMap " +
                "can't be saved here: their rules don't allow downloading areas ahead of time. For streets with no signal, pick an " +
                "MBTiles file under Settings > Map.", fontSize = 12.sp, color = Pal.muted)
        }
    }

    confirmDelete?.let { a ->
        AlertDialog(onDismissRequest = { confirmDelete = null },
            title = { Text("Delete \"${a.name}\"?") },
            text = { Text("Its saved map tiles (${OfflineAreas.sizeText(a.bytes)}) are removed from this device. You can save the area again later.") },
            confirmButton = { TextButton(onClick = { if (mgr.demo == null) mgr.delete(a.id); confirmDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Keep") } })
    }
}

/** A small map of an area with its outline and corner marks; [live] follows the main map instead. */
@Composable
private fun AreaPreview(model: UiModel, b: Bounds, modifier: Modifier, live: Boolean = false) {
    val accent = StageInk.rx
    val st = remember(b.west, b.south, b.east, b.north) { MapState() }
    BoxWithConstraints(modifier.fieldWell()) {
        val wPx = constraints.maxWidth.toFloat(); val hPx = constraints.maxHeight.toFloat()
        val z = fitZoom(b, wPx, hPx)
        if (st.zoom != z) st.centerOn((b.north + b.south) / 2, (b.west + b.east) / 2, z)
        SlippyMap(st, model.tiles, Modifier.fillMaxSize(), locked = true, overlay = { p ->
            val tl = p.toOffset(b.north, b.west); val br = p.toOffset(b.south, b.east)
            val sz = Size(br.x - tl.x, br.y - tl.y)
            // shade outside the area, then a lit outline with corner brackets
            val dim = Color.Black.copy(alpha = 0.45f)
            drawRect(dim, Offset.Zero, Size(size.width, tl.y)); drawRect(dim, Offset(0f, br.y), Size(size.width, size.height - br.y))
            drawRect(dim, Offset(0f, tl.y), Size(tl.x, sz.height)); drawRect(dim, Offset(br.x, tl.y), Size(size.width - br.x, sz.height))
            drawRect(accent.copy(alpha = 0.9f), tl, sz, style = Stroke(1.5.dp.toPx(), pathEffect = if (live) PathEffect.dashPathEffect(floatArrayOf(10f, 6f)) else null))
            val k = 14.dp.toPx(); val sw = 3.dp.toPx()
            listOf(tl to Offset(1f, 1f), Offset(br.x, tl.y) to Offset(-1f, 1f), Offset(tl.x, br.y) to Offset(1f, -1f), br to Offset(-1f, -1f)).forEach { (c, d) ->
                drawLine(accent, c, c + Offset(k * d.x, 0f), sw); drawLine(accent, c, c + Offset(0f, k * d.y), sw)
            }
        })
        if (live) Text("WHAT THE MAP SHOWS NOW", fontFamily = MonoFamily, fontSize = 10.sp, color = Color.White,
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 4.dp, vertical = 1.dp))
    }
}

@Composable
private fun AreaCard(model: UiModel, a: Area, modifier: Modifier, onDelete: () -> Unit) {
    val mgr = model.offlineMaps
    val (word, tone) = when (a.state) {
        State.READY -> "READY" to Pal.ok
        State.DOWNLOADING -> "SAVING" to StageInk.rx
        State.PAUSED -> "PAUSED" to Pal.warn
        State.PARTIAL -> "MOSTLY SAVED" to Pal.warn
    }
    Column(modifier.fieldPanel(tone).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Led(tone, 9.dp)
            Text(a.name.uppercase(), style = Condensed, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(word, style = Condensed, fontSize = 13.sp, letterSpacing = 1.sp, color = tone)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AreaPreview(model, Bounds(a.west, a.south, a.east, a.north), Modifier.width(132.dp).height(104.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val b = Bounds(a.west, a.south, a.east, a.north)
                Line("AREA", OfflineAreas.extent(b))
                Line("LAYERS", a.layers.joinToString(", ") { it.label })
                Line("DETAIL", "to z${a.maxZoom}")
                Line("SIZE", OfflineAreas.sizeText(a.bytes))
                Line("SAVED", model.platform.formatDay(a.createdMs))
            }
        }
        SegmentBar(a.fraction, tone, failedFrac = if (a.tiles == 0) 0f else a.failed.toFloat() / a.tiles)
        Text("%,d of %,d tiles".format(a.saved, a.tiles) + (if (a.failed > 0) " · ${a.failed} couldn't be fetched" else ""),
            fontFamily = MonoFamily, fontSize = 11.sp, color = Pal.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            val demo = mgr.demo != null
            when (a.state) {
                State.DOWNLOADING -> TextButton(onClick = { if (!demo) mgr.pause() }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Pause") }
                State.PAUSED -> TextButton(enabled = mgr.busyId == null && !model.offlineMode, onClick = { if (!demo) mgr.start(a.id) },
                    modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Carry on") }
                State.PARTIAL -> TextButton(enabled = mgr.busyId == null && !model.offlineMode, onClick = { if (!demo) mgr.start(a.id) },
                    modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Try the rest") }
                State.READY -> {}
            }
            TextButton(onClick = {
                val (w, h) = model.mapViewPx ?: (1000f to 800f)
                model.map.bearing = 0.0
                model.map.centerOn((a.north + a.south) / 2, (a.west + a.east) / 2, fitZoom(Bounds(a.west, a.south, a.east, a.north), w, h))
                model.mapFollow = false
                model.tabRequest = Tab.MAP
            }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Show on map") }
            TextButton(onClick = onDelete, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Delete") }
        }
    }
}

@Composable
private fun Line(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = Condensed, fontSize = 11.sp, letterSpacing = 1.sp, color = Pal.muted, modifier = Modifier.width(52.dp))
        Text(value, fontFamily = MonoFamily, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** A segmented progress bar, like a load meter: lit segments for what's done, red ones for what failed. */
@Composable
private fun SegmentBar(frac: Float, color: Color, failedFrac: Float = 0f, segments: Int = 32) {
    val off = MaterialTheme.colorScheme.outline.copy(alpha = 0.22f); val bad = Pal.bad
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(12.dp)) {
        val gap = 2.dp.toPx(); val w = (size.width - gap * (segments - 1)) / segments
        val lit = floor(frac.coerceIn(0f, 1f) * segments).toInt(); val red = (failedFrac * segments).let { if (it > 0f && it < 1f) 1 else it.toInt() }
        for (i in 0 until segments) {
            val c = when { i >= lit -> off; i >= lit - red -> bad; else -> color }
            drawRect(c, Offset(i * (w + gap), 0f), Size(w, size.height))
        }
    }
}

// ------------------------------------------------------------------ Astra frame 18

/**
 * Frame 18: what the map shows now, Offline mode and where tiles come from, saving the area for use with no signal, and the saved
 * areas. Same actions as the older page; downloads stay one at a time and stop in Offline mode.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AxOfflineMaps(model: UiModel) {
    val t = Ax.tk
    val mgr = model.offlineMaps
    val bounds = viewBounds(model)
    var layers by remember { mutableStateOf(listOf(Layer.TOPO, Layer.RELIEF)) }
    var depth by remember { mutableStateOf(14) }
    var name by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf<Area?>(null) }
    val minZoom = OfflineAreas.MIN_ZOOM
    val list = mgr.shown
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.fillMaxWidth().height(200.dp).clip(shape).background(t.raised).border(t.outlineWidth.dp, t.stroke, shape)) {
            if (bounds != null) AreaPreview(model, bounds, Modifier.fillMaxSize(), live = true)
            else Column(Modifier.align(Alignment.Center).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Open the map and move it to the place you want to save. This page saves what the map shows.",
                    fontSize = 14.sp, color = t.secondary)
                AxSecondaryButton("Go to the map", icon = "map") { model.tabRequest = Tab.MAP }
            }
        }
        val tpl = model.tiles.urlTemplate
        val source = when {
            tpl.startsWith("mbtiles:") -> tpl.removePrefix("mbtiles:").substringBefore('#').substringAfterLast('/').substringAfterLast('\\')
            tpl.startsWith("file:") -> "Local tile folder"
            else -> model.tiles.baseMap?.label ?: "Custom tiles"
        }
        AxPanel {
            AxSwitchRow("Offline mode", model.offlineMode, sub = "No downloads and no community requests") { model.updateOfflineMode(!model.offlineMode) }
            AxValueRow("Map source", source)
            AxValueRow("Saved areas", if (list.isEmpty()) "None" else "${list.size} · ${OfflineAreas.sizeText(list.sumOf { it.bytes })}")
            AxValueRow("Shared coverage", when { !model.mapFilter.showCommunity -> "Off"; model.offlineMode -> "Saved squares only"; else -> "On" })
            AxValueRow("Outside saved areas", if (model.offlineMode) "Cache only, else blank" else "Downloads as you look", divider = false)
        }
        if (model.offlineMode) AxPanel(highlight = true) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AxIcon("offline", size = 24.dp, tint = t.accent)
                Column(Modifier.weight(1f)) {
                    Text("No online tiles", fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = t.accent)
                    Text("Your own track and cells stay visible.", fontSize = 14.sp, color = t.text)
                }
            }
        }
        AxSecondaryButton("Choose MBTiles file", Modifier.fillMaxWidth(), icon = "folder") { model.settingsFold = "Map tiles"; model.settingsOpen = true }

        AxSection("Save this area")
        if (bounds == null) Text("Nothing to save yet: open the map first.", fontSize = 14.sp, color = t.secondary)
        else {
            AxPanel {
                Layer.entries.forEachIndexed { i, l ->
                    AxSwitchRow(l.label, l in layers, divider = i < Layer.entries.size - 1) {
                        layers = if (l in layers) layers - l else (layers + l).sortedBy { it.ordinal } }
                }
            }
            val depths = listOf(12 to "Overview", 14 to "Roads and tracks", 16 to "Most detail")
            AxPills(depths.map { (z, label) -> "$label · z$z" }, depths.indexOfFirst { it.first == depth }) { depth = depths[it].first }
            val total = OfflineAreas.totalTiles(bounds, minZoom, depth, layers)
            val tooBig = total > OfflineAreas.MAX_TILES
            AxPanel {
                AxValueRow("Area", OfflineAreas.extent(bounds))
                AxValueRow("Tiles", "%,d".format(total), valueColor = if (tooBig) t.alertText else t.text, mono = true)
                AxValueRow("About", OfflineAreas.sizeText(OfflineAreas.estimateBytes(bounds, minZoom, depth, layers)), divider = false)
            }
            when {
                layers.isEmpty() -> Text("Pick at least one layer.", fontSize = 14.sp, color = t.warning)
                tooBig -> {
                    val best = OfflineAreas.deepestAllowed(bounds, minZoom, layers)
                    Text("That's more than ${"%,d".format(OfflineAreas.MAX_TILES)} tiles. Zoom the map in to a smaller area, pick fewer layers" +
                        (if (best != null) ", or go to z$best." else "."), fontSize = 14.sp, color = t.warning)
                }
            }
            OutlinedTextField(name, { name = it.take(40) }, label = { Text("Name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            val busy = mgr.busyId != null
            AxPrimaryButton("Save for offline use", Modifier.fillMaxWidth(), icon = "save",
                enabled = !tooBig && layers.isNotEmpty() && !busy && mgr.demo == null && !model.offlineMode) {
                mgr.add(name, bounds, minZoom, depth, layers, model.station.clock.wallMs()); name = ""
            }
            if (model.offlineMode) Text("Offline mode is on, so nothing can be downloaded. Turn it off to save an area.", fontSize = 13.sp, color = t.secondary)
            else if (busy) Text("Another area is downloading. Pause it or wait for it to finish.", fontSize = 13.sp, color = t.secondary)
        }

        AxSection("Saved areas · ${list.size}")
        if (list.isEmpty()) Text("Nothing saved yet.", fontSize = 14.sp, color = t.secondary)
        list.forEach { a -> AxAreaCard(model, a) { confirmDelete = a } }

        AxSection("Check a route for gaps")
        val routes = remember(model.routesCache) { model.routes() }
        var pick by remember { mutableStateOf<Long?>(null) }
        if (routes.isEmpty()) Text("Import a GPX or KML route under Routes and spots, then check here which stretches of it have maps saved.",
            fontSize = 14.sp, color = t.secondary, modifier = Modifier.testTag("om.noroutes"))
        else {
            AxPills(routes.map { it.name }, routes.indexOfFirst { it.id == pick }) { i -> pick = routes[i].id.takeIf { it != pick } }
            routes.firstOrNull { it.id == pick }?.let { r ->
                RouteCheckCard(r, false, model.platform::offlineTileSaved) { lat, lon, z ->
                    model.shownRoute = r; model.map.centerOn(lat, lon, z.toDouble()); model.tabRequest = Tab.MAP }
            }
        }
        Text("Saved areas are used first, signal or not. Maps come from the USGS National Map (public domain, best in the United States). " +
            "OpenStreetMap streets can't be saved ahead of time; for streets with no signal, choose an MBTiles file.", fontSize = 13.sp, color = t.secondary)
    }

    confirmDelete?.let { a ->
        AlertDialog(onDismissRequest = { confirmDelete = null },
            title = { Text("Delete \"${a.name}\"?") },
            text = { Text("Its saved map tiles (${OfflineAreas.sizeText(a.bytes)}) are removed from this device. You can save the area again later.") },
            confirmButton = { TextButton(onClick = { if (mgr.demo == null) mgr.delete(a.id); confirmDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Keep") } })
    }
}

/** A saved area as an Astra panel: name and state, a small preview with its details, progress and the actions. */
@Composable
private fun AxAreaCard(model: UiModel, a: Area, onDelete: () -> Unit) {
    val t = Ax.tk
    val mgr = model.offlineMaps
    val (word, tone) = when (a.state) {
        State.READY -> "Ready" to t.accent
        State.DOWNLOADING -> "Saving" to t.information
        State.PAUSED -> "Paused" to t.warning
        State.PARTIAL -> "Mostly saved" to t.warning
    }
    val b = Bounds(a.west, a.south, a.east, a.north)
    AxPanel {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(a.name, fontSize = 17.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = t.text, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                AxTag(word, tone)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AreaPreview(model, b, Modifier.width(120.dp).height(96.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(OfflineAreas.extent(b), fontSize = 14.sp, color = t.text)
                    Text(a.layers.joinToString(", ") { it.label }, fontSize = 13.sp, color = t.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("To z${a.maxZoom} · ${OfflineAreas.sizeText(a.bytes)}", fontSize = 13.sp, color = t.secondary)
                    Text("Saved ${model.platform.formatDay(a.createdMs)}", fontSize = 13.sp, color = t.secondary)
                }
            }
            SegmentBar(a.fraction, tone, failedFrac = if (a.tiles == 0) 0f else a.failed.toFloat() / a.tiles)
            Text("%,d of %,d tiles".format(a.saved, a.tiles) + (if (a.failed > 0) " · ${a.failed} couldn't be fetched" else ""),
                fontFamily = MonoFamily, fontSize = 12.sp, color = t.secondary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val demo = mgr.demo != null
                when (a.state) {
                    State.DOWNLOADING -> AxSecondaryButton("Pause", Modifier.weight(1f), icon = "pause") { if (!demo) mgr.pause() }
                    State.PAUSED -> AxSecondaryButton("Carry on", Modifier.weight(1f), icon = "play", enabled = mgr.busyId == null && !model.offlineMode) {
                        if (!demo) mgr.start(a.id) }
                    State.PARTIAL -> AxSecondaryButton("Try the rest", Modifier.weight(1f), icon = "restore", enabled = mgr.busyId == null && !model.offlineMode) {
                        if (!demo) mgr.start(a.id) }
                    State.READY -> {}
                }
                AxSecondaryButton("Show", Modifier.weight(1f), icon = "map") {
                    val (w, h) = model.mapViewPx ?: (1000f to 800f)
                    model.map.bearing = 0.0
                    model.map.centerOn((a.north + a.south) / 2, (a.west + a.east) / 2, fitZoom(b, w, h))
                    model.mapFollow = false
                    model.tabRequest = Tab.MAP
                }
                AxSecondaryButton("Delete", Modifier.weight(1f), icon = "delete", onClick = onDelete)
            }
        }
    }
}
