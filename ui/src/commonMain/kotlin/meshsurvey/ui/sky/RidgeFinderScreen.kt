package meshsurvey.ui.sky

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.produceState
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.sky.AimTrack
import meshsurvey.core.sky.ArLayer
import meshsurvey.core.sky.ArQuality
import meshsurvey.core.sky.ArSettings
import meshsurvey.core.sky.NodeSignal
import meshsurvey.core.sky.RidgeFinder
import meshsurvey.core.sky.ViewGeometry
import meshsurvey.ui.UiModel
import meshsurvey.ui.Mercator
import meshsurvey.ui.savedSites
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

private object RfInk {
    val bg = Color(0xFF0E1D29); val panel = Color(0xFF112434); val line = Color(0xFF29455A)
    val text = Color(0xFFF0FBFF); val dim = Color(0xFF9FB6C4); val sel = Color(0xFF71F3CD); val review = Color(0xFFFFBC70); val cmp = Color(0xFF72BDFF)
}

/**
 * Ridge Finder from the Tools list: saved sites and known nodes with a position, from your GPS fix (or the map centre), with the
 * AR layers (network horizon: heights, signal history, terrain in the way). Reads local data only.
 */
@Composable
fun RidgeFinderDialog(model: UiModel, onClose: () -> Unit) {
    val store = model.station.store
    val fix by model.engine.fix.collectAsState()
    val now = model.engine.clock.wallMs()
    val fromLat = fix?.lat ?: Mercator.lat(model.map.cy)
    val fromLon = fix?.lon ?: Mercator.lon(model.map.cx)
    // nothing stored yet: start from the app's Drawing quality (Settings), High mapped to Medium so the default doesn't get heavier
    val appQuality = meshsurvey.ui.LocalQuality.current
    var settings by remember {
        val start = when (appQuality) { meshsurvey.ui.instruments.Quality.LOW -> ArQuality.LOW; else -> ArQuality.MEDIUM }
        mutableStateOf(ArSettings.load(runCatching { store.getMeta(ArSettings.META_KEY) }.getOrNull(), start))
    }
    val known = remember(store) { runCatching { store.knownNodes() }.getOrDefault(emptyList()) }
    val targets = remember(known) {
        val nodes = known.mapNotNull { n ->
            val la = n.lat ?: return@mapNotNull null; val lo = n.lon ?: return@mapNotNull null
            RidgeFinder.Target("${n.protocol}:${n.nodeId}", n.name ?: n.nodeId, la, lo, null, n.updatedMs, null, n.kind ?: n.protocol)
        }
        val sites = model.savedSites().map { s ->
            RidgeFinder.Target("site:${s.id}", "Saved site ${s.id}", s.lat, s.lon, s.groundM + s.siteMastM, s.savedMs, null, "saved site")
        }
        sites + nodes
    }
    val placed = remember(targets, fromLat, fromLon, fix?.altitudeM) {
        RidgeFinder.place(fromLat, fromLon, fix?.altitudeM, targets, null, now).filter { it.distanceM in 20.0..150_000.0 }.take(40)
    }
    // ~50 m steps for the marks, so walking about doesn't redo everything every second
    val spotLat = (fromLat * 2000).roundToInt(); val spotLon = (fromLon * 2000).roundToInt()
    // terrain reloads only when the set of tiles in range changes; the old set is let go first, so two sets are never held at once
    val tileSet = remember(spotLat, spotLon, settings.quality) { arTilesFor(fromLat, fromLon, settings.quality.rangeM) }
    val terrain by produceState<TerrainSet?>(null, tileSet, settings.quality) {
        value = null
        value = loadArTerrain(model, fromLat, fromLon, settings.quality.rangeM, if (settings.quality == ArQuality.HIGH) 6 else 4)
    }
    val signals by produceState(emptyMap<String, NodeSignal.Summary>(), known) { value = loadSignals(model, known, now) }
    val crumbsOn = settings.has(ArLayer.CRUMBS); val terrainOn = settings.has(ArLayer.TERRAIN)
    val crumbObs by produceState(emptyList<meshsurvey.core.model.Observation>(), crumbsOn, spotLat / 4, spotLon / 4, settings.quality) {
        value = if (crumbsOn) loadCrumbObs(model, fromLat, fromLon, settings.quality.crumbRadiusM * 1.3) else emptyList()
    }
    // GPS height only matters where no tile covers you (terrain gives the eye height otherwise), and it wanders a few metres on
    // every fix: a 10 m step keeps that jitter from re-running the whole terrain scan about once a second
    val altStep = fix?.altitudeM?.let { (it / 10).roundToInt() }
    val ar by produceState<ArData?>(null, terrain, signals, spotLat, spotLon, altStep, settings.quality, targets, crumbObs, terrainOn, crumbsOn) {
        value = buildArData(settings, fromLat, fromLon, fix?.altitudeM, targets, terrain, signals, now, crumbObs)
    }
    val shown = ar?.marks?.values?.map { it.placed }?.sortedBy { it.distanceM } ?: placed
    val headings = remember { mutableListOf<AimTrack.Heading>() }
    val aim = rememberArAim(model, known, settings.has(ArLayer.ANTENNA), headings)
    val place = rememberArPlace(ar, targets, settings.has(ArLayer.PLACE), now)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        RidgeFinderContent(shown, fix == null, onClose, Modifier.fillMaxSize(), ar = ar, settings = settings,
            onSettings = { s -> settings = s; runCatching { store.setMeta(ArSettings.META_KEY, s.text()) } }, aim = aim, place = place,
            onFrame = { f ->
                // heading samples for the alignment sweep: settled compass only, at most ten a second, the last hour or so
                if (aim?.running == true && f.headingSettled) {
                    val t = model.engine.clock.wallMs()
                    if (headings.lastOrNull()?.let { t - it.ms >= 100 } != false) { headings += AimTrack.Heading(t, f.trueBearingDeg!!); if (headings.size > 36_000) headings.removeAt(0) }
                }
            }) { content ->
            if (arCameraSupported) ArCameraView(fix, Modifier.fillMaxWidth()) { f -> content(f) } else null
        }
    }
}

/**
 * The screen: a live camera with markers where the phone has one, otherwise a north-up bearing fan; then the selected target's
 * readout and the bearing list, which always works (camera refused, compass unsettled, desktop review).
 */
@Composable
fun RidgeFinderContent(
    placed: List<RidgeFinder.Placed>, fromMapCentre: Boolean, onClose: () -> Unit, modifier: Modifier = Modifier,
    ar: ArData? = null, settings: ArSettings? = null, onSettings: (ArSettings) -> Unit = {},
    aim: ArAim? = null, place: ArPlace? = null, onFrame: (ArFrame) -> Unit = {},
    camera: @Composable (overlay: @Composable BoxScope.(ArFrame?) -> Unit) -> Unit? = { null },
) {
    var selectedId by remember { mutableStateOf(placed.firstOrNull()?.target?.id) }
    var frozen by remember { mutableStateOf<ArFrame?>(null) }
    // The camera sends a frame on nearly every display frame. Only the canvas follows each one; the panels below read [live],
    // which changes only when what they show changes (warning, settled, usable, or the bearing by a whole degree), so the rest
    // of the screen isn't rebuilt 60 times a second. [latest] keeps the newest frame for FREEZE.
    var live by remember { mutableStateOf<ArFrame?>(null) }
    val latest = remember { arrayOfNulls<ArFrame>(1) }
    val liveKey = remember { arrayOfNulls<List<Any?>>(1) }
    val tm = rememberTextMeasurer()
    Column(modifier.background(RfInk.bg).verticalScroll(rememberScrollState()).padding(12.dp).testTag("rf"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("CAMERA  ·  AR NETWORK VIEWS", color = RfInk.sel, fontSize = 12.sp, letterSpacing = 1.sp)
                Text("Ridge Finder", color = RfInk.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
            Pill(if (frozen != null) "UNFREEZE" else "FREEZE", frozen != null, "rf.freeze") { frozen = if (frozen != null) null else latest[0] }
            Spacer(Modifier.width(8.dp))
            Pill("DONE", false, "rf.done") { onClose() }
        }
        if (settings != null) ArLayerChips(settings, AR_LAYERS, onSettings)
        val shown = camera { f ->
            SideEffect {
                latest[0] = f
                val k = listOf(f?.problem, f?.headingSettled, f?.usable, f?.trueBearingDeg?.roundToInt())
                if (k != liveKey[0]) { liveKey[0] = k; live = f }
                if (f != null && f.usable) onFrame(f)
            }
            val frame = frozen ?: f
            val now by rememberUpdatedState(frame)
            val pins by rememberUpdatedState(placed)
            val placing by rememberUpdatedState(place)
            Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures { o ->
                    val fr = now?.takeIf { it.usable } ?: return@detectTapGestures
                    placing?.let { pl ->
                        val (b, e) = ViewGeometry.direction(fr.trueBearingDeg!!, fr.elevationDeg!!, fr.rollDeg!!, fr.hFovDeg, fr.vFovDeg,
                            (o.x / size.width * 2 - 1).toDouble(), (1 - o.y / size.height * 2).toDouble())
                        pl.onTap(b, e); return@detectTapGestures
                    }
                    val hit = pins.minByOrNull { p -> abs(x(fr, p.bearingDeg, size.width.toFloat()) - o.x) }
                    if (hit != null && abs(x(fr, hit.bearingDeg, size.width.toFloat()) - o.x) < 48.dp.toPx()) selectedId = hit.target.id
                }
            }) { if (frame != null && frame.usable) overlay(tm, frame, placed, selectedId, ar, settings, aim, place) }
        }
        if (shown == null) BearingFan(placed, selectedId, { selectedId = it }, Modifier.fillMaxWidth().aspectRatio(1.25f).testTag("rf.fan"))
        val frame = frozen ?: live
        frame?.problem?.let { Text(it, color = RfInk.review, fontSize = 13.sp) }
        if (fromMapCentre) Text("No GPS fix: bearings are from the map centre, not from where you stand.", color = RfInk.review, fontSize = 13.sp,
            modifier = Modifier.testTag("rf.nofix"))
        ar?.terrainNote?.let { Text(it, color = RfInk.dim, fontSize = 12.sp, modifier = Modifier.testTag("ar.terrainNote")) }
        if (ar != null && settings != null) {
            if (settings.has(ArLayer.TERRAIN)) terrainSummary(ar)?.let { Text(it, color = RfInk.dim, fontSize = 12.sp, modifier = Modifier.testTag("ar.terrain")) }
            if (settings.has(ArLayer.CRUMBS)) Text(crumbSummary(ar), color = RfInk.dim, fontSize = 12.sp, modifier = Modifier.testTag("ar.crumbs"))
        }
        if (ar != null && shown != null && settings?.has(ArLayer.HORIZON) != false) Text(AR_LEGEND, color = RfInk.dim, fontSize = 11.sp, modifier = Modifier.testTag("ar.legend"))
        placed.firstOrNull { it.target.id == selectedId }?.let { p -> Readout(p, frame, ar) }
        if (aim != null) ArAimPanel(aim, placed.firstOrNull { it.target.id == selectedId })
        if (place != null) ArPlacePanel(place)
        if (placed.isEmpty()) Text("No saved sites or nodes with a position yet. Nodes appear once your radio hears their position; sites appear when you save them in Site finder.",
            color = RfInk.dim, fontSize = 14.sp, modifier = Modifier.testTag("rf.empty"))
        placed.forEachIndexed { i, p ->
            val sel = p.target.id == selectedId
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(if (sel) RfInk.sel.copy(alpha = .14f) else RfInk.panel)
                .clickable { selectedId = p.target.id }.padding(horizontal = 12.dp, vertical = 8.dp).testTag("rf.row.$i"),
                verticalAlignment = Alignment.CenterVertically) {
                Text(RidgeFinder.bearing(p.bearingDeg), color = if (sel) RfInk.sel else RfInk.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(78.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.target.name, color = RfInk.text, fontSize = 15.sp, maxLines = 1)
                    Text("${RidgeFinder.distance(p.distanceM)} · ${p.target.kind}" + (p.positionAgeS?.let { " · position ${RidgeFinder.age(it)} old" } ?: ""),
                        color = RfInk.dim, fontSize = 12.sp, maxLines = 1)
                    val m = ar?.marks?.get(p.target.id)
                    val line = if (ar != null && m != null) horizonLine(m, ar.nowMs) else ""
                    if (line.isNotEmpty()) Text(line, color = if (m?.hidden == true) RfInk.review else RfInk.dim, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
        Text("Markers are stored positions, not where a signal came from. Check against a landmark you know before trusting the line-up.",
            color = RfInk.dim, fontSize = 11.sp)
    }
}

@Composable
private fun Readout(p: RidgeFinder.Placed, frame: ArFrame?, ar: ArData?) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(RfInk.panel).padding(14.dp).testTag("rf.readout")) {
        val unsettled = frame != null && frame.usable && !frame.headingSettled
        Text(if (unsettled) "±${RidgeFinder.UNSETTLED_HALF_WIDTH_DEG.roundToInt()}°" else RidgeFinder.bearing(p.bearingDeg),
            color = if (unsettled) RfInk.review else RfInk.sel, fontSize = 34.sp, fontWeight = FontWeight.Bold)
        Text("${p.target.name} · ${RidgeFinder.distance(p.distanceM)}", color = RfInk.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        val turn = frame?.takeIf { it.usable }?.let { RidgeFinder.turn(p.bearingDeg, it.trueBearingDeg!!) }
        val lines = buildList {
            if (unsettled) add("The compass hasn't settled, so a wide sector shows instead of a marker. Move the phone in a slow figure 8, away from metal.")
            else if (turn != null) add(when { abs(turn) < 1 -> "Straight ahead"; turn > 0 -> "${turn.roundToInt()}° right of the camera centre"; else -> "${(-turn).roundToInt()}° left of the camera centre" })
            p.positionAgeS?.let { add("Its position was last updated ${RidgeFinder.age(it)} ago.") }
            if (p.elevationDeg == null) add("Its height isn't known, so it sits on the bearing rail.") else add("Look ${(p.elevationDeg!! * 10).roundToInt() / 10.0}° ${if (p.elevationDeg!! >= 0) "up" else "down"}.")
            val m = ar?.marks?.get(p.target.id)
            if (ar != null && m != null) addAll(horizonReadout(m, ar.eyeBasis, ar.nowMs))
        }
        lines.forEach { Text(it, color = RfInk.dim, fontSize = 13.sp) }
    }
}

@Composable
private fun Pill(text: String, on: Boolean, tag: String, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, if (on) RfInk.sel else RfInk.text.copy(alpha = .7f), RoundedCornerShape(8.dp))
        .background(if (on) RfInk.sel.copy(alpha = .14f) else Color.Transparent).clickable(onClick = onClick).testTag(tag).padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center) { Text(text, color = RfInk.text, fontSize = 14.sp, letterSpacing = 1.sp) }
}

/** The AR layers this build draws, in chip order. */
internal val AR_LAYERS = ArLayer.entries.toList()

private const val AR_LEGEND = "Solid ring: position and height as reported or planned. Dashed ring: height from terrain tiles (predicted). " +
    "On the dashed rail: height unknown. Amber with a slash: terrain in the way (predicted). Heard and SNR figures are measured by your radios."

/** Screen x of a true bearing on the compass tape: linear across the horizontal field of view. */
private fun x(f: ArFrame, bearing: Double, w: Float): Float = (w / 2 + RidgeFinder.turn(bearing, f.trueBearingDeg!!) / f.hFovDeg * w).toFloat()

private fun DrawScope.overlay(tm: TextMeasurer, f: ArFrame, placed: List<RidgeFinder.Placed>, selectedId: String?, ar: ArData?, settings: ArSettings?,
                              aim: ArAim? = null, place: ArPlace? = null) {
    val showMarks = settings?.has(ArLayer.HORIZON) ?: true
    val w = size.width; val h = size.height
    // Compass tape.
    val tapeH = 34.dp.toPx()
    drawRect(Color(0xCC0E1D29), Offset.Zero, Size(w, tapeH))
    val head = f.trueBearingDeg!!
    val from = (head - f.hFovDeg / 2).toInt() - 5; val to = (head + f.hFovDeg / 2).toInt() + 5
    for (d in from..to) {
        if (d % 5 != 0) continue
        val px = x(f, d.toDouble(), w)
        val big = d % 30 == 0
        drawLine(RfInk.text.copy(alpha = if (big) .9f else .45f), Offset(px, tapeH), Offset(px, tapeH - if (big) 12.dp.toPx() else 6.dp.toPx()), 1.5f)
        val label = RidgeFinder.point(d) ?: if (big) "${((d % 360) + 360) % 360}" else null
        if (label != null) {
            val l = tm.measure(label, TextStyle(color = if (RidgeFinder.point(d) != null) RfInk.sel else RfInk.text, fontSize = 11.sp, fontWeight = FontWeight.Bold))
            drawText(l, topLeft = Offset(px - l.size.width / 2f, 2.dp.toPx()))
        }
    }
    drawPath(Path().apply { moveTo(w / 2, tapeH + 8.dp.toPx()); lineTo(w / 2 - 6.dp.toPx(), tapeH); lineTo(w / 2 + 6.dp.toPx(), tapeH); close() }, RfInk.sel)
    val rail = tapeH + 34.dp.toPx()
    if (ar != null && settings != null && f.headingSettled) {
        if (settings.has(ArLayer.TERRAIN)) drawTerrainLayer(tm, f, ar.ridges, tapeH)
        if (settings.has(ArLayer.CRUMBS)) drawCrumbLayer(tm, f, ar.crumbs, tapeH)
    }
    if (f.headingSettled) {
        if (place != null) drawPlaceLayer(tm, f, place, ar?.eyeAltM, tapeH)
        if (aim != null) drawAimLayer(tm, f, aim, placed.firstOrNull { it.target.id == selectedId }, tapeH)
    }
    if (!showMarks) return
    val used = ArrayList<Pair<Float, Float>>()
    var leftN = 0; var rightN = 0
    for (p in placed.sortedBy { it.target.id == selectedId }) {
        val sel = p.target.id == selectedId
        val turn = RidgeFinder.turn(p.bearingDeg, head)
        val mark = ar?.marks?.get(p.target.id)
        val c = when { sel -> RfInk.sel; mark?.hidden == true -> RfInk.review; else -> RfInk.text }
        if (!f.headingSettled) {
            if (!sel) continue
            val x0 = x(f, p.bearingDeg - RidgeFinder.UNSETTLED_HALF_WIDTH_DEG, w); val x1 = x(f, p.bearingDeg + RidgeFinder.UNSETTLED_HALF_WIDTH_DEG, w)
            drawRect(RfInk.review.copy(alpha = .18f), Offset(minOf(x0, x1), tapeH), Size(abs(x1 - x0), h - tapeH))
            pill(tm, "${p.target.name} · somewhere in this sector", Offset((x0 + x1) / 2, rail + 30.dp.toPx()), RfInk.review)
            continue
        }
        if (abs(turn) > f.hFovDeg / 2) {
            // Off screen: an edge arrow on the side to turn to.
            val right = turn > 0
            val y = rail + (if (right) rightN++ else leftN++) * 30.dp.toPx()
            val ex = if (right) w - 8.dp.toPx() else 8.dp.toPx()
            val dir = if (right) 1f else -1f
            drawPath(Path().apply { moveTo(ex, y); lineTo(ex - dir * 12.dp.toPx(), y - 8.dp.toPx()); lineTo(ex - dir * 12.dp.toPx(), y + 8.dp.toPx()); close() }, c)
            val l = tm.measure("${p.target.name} ${abs(turn).roundToInt()}°", TextStyle(color = c, fontSize = 12.sp, background = Color(0xAA0E1D29)))
            drawText(l, topLeft = Offset(if (right) ex - 16.dp.toPx() - l.size.width else ex + 16.dp.toPx(), y - l.size.height / 2f))
            continue
        }
        val o = p.elevationDeg?.let { el ->
            ViewGeometry.project(head, f.elevationDeg!!, f.rollDeg!!, f.hFovDeg, f.vFovDeg, p.bearingDeg, el)?.let { (u, v) -> Offset(((u + 1) / 2 * w).toFloat(), ((1 - v) / 2 * h).toFloat()) }
        } ?: Offset(x(f, p.bearingDeg, w), rail)
        if (p.elevationDeg == null) drawLine(c.copy(alpha = .5f), Offset(o.x, tapeH), Offset(o.x, h), if (sel) 2.5f else 1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        // ring style says where the height came from: solid reported or planned, dashed from terrain (predicted)
        val dashed = mark != null && mark.heightBasis == meshsurvey.core.sky.Basis.PREDICTED && mark.placed.target.kind != "saved site"
        drawCircle(c, if (sel) 9.dp.toPx() else 6.dp.toPx(), o, style = Stroke(if (sel) 3f else 2f, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(7f, 5f)) else null))
        if (mark?.hidden == true) drawLine(c, o + Offset(-5.dp.toPx(), 5.dp.toPx()), o + Offset(5.dp.toPx(), -5.dp.toPx()), 2f)
        val second = if (mark != null && ar != null && (sel || placed.size <= 8)) horizonLine(mark, ar.nowMs).takeIf { it.isNotEmpty() } else null
        val rowH = if (second != null) 40.dp.toPx() else 24.dp.toPx()
        var ly = o.y - 26.dp.toPx() - (if (second != null) 8.dp.toPx() else 0f)
        while (used.any { abs(it.first - o.x) < 130.dp.toPx() && abs(it.second - ly) < rowH }) ly += rowH + 2.dp.toPx()
        used += o.x to ly
        pill(tm, "${p.target.name.uppercase()} · ${RidgeFinder.distance(p.distanceM)}" + (second?.let { "\n$it" } ?: ""), Offset(o.x, ly), c)
    }
}

private fun DrawScope.pill(tm: TextMeasurer, text: String, centre: Offset, c: Color) {
    val l = tm.measure(text, TextStyle(color = RfInk.text, fontSize = 12.sp, letterSpacing = .8.sp))
    val pad = 7.dp.toPx()
    val tl = Offset(centre.x - l.size.width / 2f - pad, centre.y - l.size.height / 2f - pad * .7f)
    val sz = Size(l.size.width + 2 * pad, l.size.height + 1.4f * pad)
    drawRoundRect(Color(0xE60B1620), tl, sz, androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
    drawRoundRect(c, tl, sz, androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()), style = Stroke(1.5f))
    drawText(l, topLeft = tl + Offset(pad, pad * .7f))
}

/** North-up bearing fan for desktop review or when there is no camera: distance on a log scale, the selected target lit. */
@Composable
fun BearingFan(placed: List<RidgeFinder.Placed>, selectedId: String?, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val tm = rememberTextMeasurer()
    val maxD = (placed.maxOfOrNull { it.distanceM } ?: 1000.0).coerceAtLeast(1000.0)
    fun radius(d: Double, r: Float) = (r * (ln(1 + d / 200) / ln(1 + maxD / 200))).toFloat().coerceIn(r * .08f, r)
    val cur by rememberUpdatedState(placed)
    Canvas(modifier.clip(RoundedCornerShape(10.dp)).background(RfInk.panel).pointerInput(Unit) {
        detectTapGestures { o ->
            val c = Offset(size.width / 2f, size.height / 2f); val r = minOf(size.width, size.height) * .42f
            cur.minByOrNull { p -> val a = p.bearingDeg * kotlin.math.PI / 180; val rr = radius(p.distanceM, r); hypot(c.x + rr * sin(a).toFloat() - o.x, c.y - rr * cos(a).toFloat() - o.y) }
                ?.let { onSelect(it.target.id) }
        }
    }) {
        val c = Offset(size.width / 2, size.height / 2); val r = minOf(size.width, size.height) * .42f
        listOf(.25f, .5f, .75f, 1f).forEach { k -> drawCircle(RfInk.line, r * k, c, style = Stroke(1f)) }
        for (d in 0 until 360 step 45) {
            val a = d * kotlin.math.PI / 180
            drawLine(RfInk.line, c, c + Offset((r * sin(a)).toFloat(), (-r * cos(a)).toFloat()), 1f)
            val l = tm.measure(RidgeFinder.point(d)!!, TextStyle(color = if (d == 0) RfInk.sel else RfInk.dim, fontSize = 12.sp, fontWeight = FontWeight.Bold))
            val pos = c + Offset(((r + 14.dp.toPx()) * sin(a)).toFloat(), (-(r + 14.dp.toPx()) * cos(a)).toFloat())
            drawText(l, topLeft = pos - Offset(l.size.width / 2f, l.size.height / 2f))
        }
        drawCircle(RfInk.text, 4.dp.toPx(), c)
        for (p in placed.sortedBy { it.target.id == selectedId }) {
            val sel = p.target.id == selectedId
            val a = p.bearingDeg * kotlin.math.PI / 180; val rr = radius(p.distanceM, r)
            val o = c + Offset((rr * sin(a)).toFloat(), (-rr * cos(a)).toFloat())
            if (sel) drawLine(RfInk.sel, c, o, 2.5f)
            drawCircle(if (sel) RfInk.sel else RfInk.cmp, if (sel) 7.dp.toPx() else 4.5.dp.toPx(), o)
            if (sel || placed.size <= 12) pill(tm, if (sel) "${p.target.name} · ${RidgeFinder.bearing(p.bearingDeg)}" else p.target.name, o + Offset(0f, -18.dp.toPx()), if (sel) RfInk.sel else RfInk.line)
        }
    }
}
