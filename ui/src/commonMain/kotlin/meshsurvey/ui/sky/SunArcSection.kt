package meshsurvey.ui.sky

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import meshsurvey.core.projects.CoverageReplay
import meshsurvey.core.sky.Skyline
import meshsurvey.core.sky.SunArc
import meshsurvey.core.sky.ViewGeometry
import meshsurvey.core.sky.norm180
import meshsurvey.ui.Button
import meshsurvey.ui.Condensed
import meshsurvey.ui.Dimens
import meshsurvey.ui.GearPanel
import meshsurvey.ui.GearPill
import meshsurvey.ui.MonoFamily
import meshsurvey.ui.OutlinedButton
import meshsurvey.ui.Pal
import meshsurvey.ui.StageInk
import meshsurvey.ui.TextButton
import meshsurvey.ui.UiModel
import kotlin.math.abs
import kotlin.math.roundToInt

private const val DAY = 86_400_000L

/**
 * Sun arc and skyline: where the Sun goes over a chosen day at this spot, and how much of it a traced skyline (trees, ridge)
 * blocks. Calculated geometry only. The camera view (Android) draws the same arc over the live preview and lets you trace
 * the skyline by tapping the treetops.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SunArcSection(model: UiModel) {
    val platform = model.platform
    val store = model.station.store
    val fix by model.engine.fix.collectAsState()
    val nowMs = model.station.clock.wallMs()
    var latText by remember { mutableStateOf("") }
    var lonText by remember { mutableStateOf("") }
    val lat = fix?.lat ?: latText.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
    val lon = fix?.lon ?: lonText.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
    var dayStart by remember { mutableStateOf(platform.localDayStart(nowMs, 0)) }
    val nextStart = remember(dayStart) { platform.localDayStart(dayStart + 30 * 3_600_000L, 0) }
    var minute by remember(dayStart) { mutableStateOf(((nowMs - dayStart) / 60_000).toInt().coerceIn(0, ((nextStart - dayStart) / 60_000).toInt())) }
    val samples = remember(dayStart, nextStart, lat?.let { (it * 1e4).roundToInt() }, lon?.let { (it * 1e4).roundToInt() }) {
        if (lat == null || lon == null) emptyList() else SunArc.day(dayStart, nextStart, lat, lon)
    }
    var saved by remember { mutableStateOf(Skyline.decode(store.getMeta(Skyline.META_KEY))) }
    val here = if (lat != null && lon != null) Skyline.nearest(saved, lat, lon) else null
    var trace by remember(here?.savedMs) { mutableStateOf(here) }
    val undo = remember { mutableStateListOf<Skyline?>() }
    var editing by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var window by remember { mutableStateOf(false) }
    fun change(t: Skyline?) { undo.add(trace); if (undo.size > 50) undo.removeAt(0); trace = t }
    fun mark(az: Double, el: Double) {
        if (lat == null || lon == null) return
        change((trace ?: Skyline(lat, lon, nowMs)).with(az, el))
    }

    GearPanel("S7", "SUN ARC AND SKYLINE") {
        Text("Where the Sun goes on one day at this spot, and how much of it trees or a ridge block. Calculated, not measured: clouds, " +
            "haze and panel output aren't in it.", fontSize = 13.sp)
        if (fix != null) Text("At your GPS fix ${f4(fix!!.lat)}, ${f4(fix!!.lon)}" + (fix!!.accuracyM?.let { " (±${it.roundToInt()} m)" } ?: ""), fontSize = 12.sp, color = Pal.muted)
        else {
            Text("No GPS fix: type the spot to plan for (the camera view needs a fix).", fontSize = 12.sp, color = Pal.warn)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(latText, { latText = it.take(11) }, label = { Text("Latitude") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.width(150.dp))
                OutlinedTextField(lonText, { lonText = it.take(11) }, label = { Text("Longitude") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.width(150.dp))
            }
        }
        val year = SunArc.yearOf(nowMs)
        fun dateStart(md: String) = CoverageReplay.dayIndex("$year-$md")?.let { platform.localDayStart(it * DAY + 12 * 3_600_000L, 0) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GearPill("Today", dayStart == platform.localDayStart(nowMs, 0)) { dayStart = platform.localDayStart(nowMs, 0) }
            listOf("Mar 20" to "03-20", "Jun 21" to "06-21", "Sep 22" to "09-22", "Dec 21" to "12-21").forEach { (l, md) ->
                val s = dateStart(md); if (s != null) GearPill(l, dayStart == s) { dayStart = s }
            }
            GearPill("− day", false) { dayStart = platform.localDayStart(dayStart - 6 * 3_600_000L, 0) }
            GearPill("+ day", false) { dayStart = nextStart }
        }
        if (samples.isEmpty()) { Text("Waiting for a place.", fontSize = 13.sp, color = Pal.muted); return@GearPanel }
        val selMs = dayStart + minute * 60_000L
        val sel = samples.minByOrNull { abs(it.ms - selMs) }!!
        Text(platform.formatDay(dayStart) + " · " + platform.formatTime(selMs) + " · Sun at ${sel.azimuthDeg.roundToInt()}° true, " +
            "${f1(sel.elevationDeg)}° up" + when (SunArc.state(sel, trace)) {
                SunArc.Sky.BELOW_HORIZON -> " (below the horizon)"; SunArc.Sky.BLOCKED -> " (behind the skyline)"
                SunArc.Sky.UNSURVEYED -> " (skyline not traced there)"; SunArc.Sky.CLEAR -> " (clear)" }, fontSize = 14.sp)
        Slider(minute.toFloat(), { minute = it.roundToInt() }, valueRange = 0f..((nextStart - dayStart) / 60_000).toFloat(), modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { dayStart = platform.localDayStart(nowMs, 0); minute = ((nowMs - dayStart) / 60_000).toInt() }) { Text("Now") }
        }
        SunChart(samples, trace, sel, lat!! >= 0, editing) { az, el -> mark(az, el) }
        val e = SunArc.exposure(samples, trace)
        Text("Above the horizon ${hm(e.aboveHorizonMin)}" + if (e.flatAssumed) " (flat horizon assumed: trace the skyline to refine)"
            else " · clear ${hm(e.clearMin)} · behind the skyline ${hm(e.blockedMin)}" + if (e.unsurveyedMin > 0) " · not traced ${hm(e.unsurveyedMin)}" else "",
            fontSize = 14.sp)
        Text("This is the Sun's direction moment by moment, not how to aim a fixed panel.", fontSize = 11.sp, color = Pal.muted)
        Text("SKYLINE", style = Condensed, fontSize = 11.sp, color = Pal.muted)
        Text(trace?.let { "Traced ${it.surveyedDeg}° of 360° at this spot" + if (it.savedMs > 0 && it == here) " (saved)" else " (not saved yet)" }
            ?: "No skyline traced here. Without one, a flat horizon is assumed.", fontSize = 13.sp)
        if (here == null && saved.any { lat != null && lon != null && !it.validAt(lat, lon) })
            Text("Saved traces from other spots don't apply here (each trace is for the spot it was taken at, within ${Skyline.MAX_MOVE_M.roundToInt()} m).", fontSize = 12.sp, color = Pal.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GearPill(if (editing) "Done editing" else "Edit on the chart", editing) { editing = !editing }
            if (arCameraSupported) Button(onClick = { camera = true }, enabled = fix != null, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Point the camera") }
            if (undo.isNotEmpty()) OutlinedButton(onClick = { trace = undo.removeAt(undo.size - 1) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Undo") }
            if (trace != null) OutlinedButton(onClick = { change(null) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Reset") }
            if (trace != null && trace != here) Button(onClick = {
                val t = trace!!.copy(savedMs = model.station.clock.wallMs())
                saved = saved.filterNot { it.validAt(t.lat, t.lon) } + t
                store.setMeta(Skyline.META_KEY, Skyline.encode(saved)); trace = t; undo.clear(); msg = "Skyline saved for this spot."
            }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Save for this spot") }
        }
        if (editing) Text("Tap or drag on the chart to set the top of the trees or ridge at each direction. Blank directions stay \"not traced\".", fontSize = 12.sp, color = Pal.muted)
        OutlinedButton(onClick = { window = true }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Open Solar Window: winter, summer and the year") }
        msg?.let { Text(it, fontSize = 12.sp, color = Pal.muted) }
    }
    if (window && lat != null && lon != null) meshsurvey.ui.fieldviews.SolarWindowDialog(model, meshsurvey.ui.fieldviews.SolarPlace(
        if (fix != null) "Your position" else "Typed spot", lat, lon)) { window = false; saved = Skyline.decode(store.getMeta(Skyline.META_KEY)) }
    if (camera) Dialog(onDismissRequest = { camera = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        SunCamera(model, samples, trace, sel = samples.minByOrNull { abs(it.ms - (dayStart + minute * 60_000L)) }, onMark = ::mark,
            onUndo = { if (undo.isNotEmpty()) trace = undo.removeAt(undo.size - 1) }, onClose = { camera = false })
    }
}

/** Azimuth across (centred on the equator side), elevation up. Sun path coloured clear / behind the skyline / not traced. */
@Composable
private fun SunChart(samples: List<SunArc.Sample>, trace: Skyline?, sel: SunArc.Sample, northern: Boolean, editing: Boolean, onMark: (Double, Double) -> Unit) {
    val tm = rememberTextMeasurer()
    val clear = StageInk.rx; val blocked = Pal.bad; val unknown = Pal.muted; val grid = Pal.divider; val ink = MaterialTheme.colorScheme.onSurface
    val sky = Pal.muted.copy(alpha = 0.35f)
    val mark by rememberUpdatedState(onMark)   // the gesture code outlives a save, so it must always reach the current trace
    val centre = if (northern) 180.0 else 0.0
    fun xOf(az: Double, w: Float) = (((az - centre + 540.0) % 360.0) / 360.0 * w).toFloat()
    fun yOf(el: Double, h: Float) = (h * (1 - (el + 10.0) / 100.0)).toFloat()
    fun azOf(x: Float, w: Float) = ((x / w) * 360.0 + centre + 180.0) % 360.0
    fun elOf(y: Float, h: Float) = (1 - y / h) * 100.0 - 10.0
    Canvas(Modifier.fillMaxWidth().height(220.dp).clipToBounds().background(Pal.overlay.copy(alpha = 0.3f))
        .semantics { contentDescription = "Sun path chart: direction across, height up" }
        .pointerInput(editing, northern) { if (editing) detectTapGestures { o -> mark(azOf(o.x, size.width.toFloat()), elOf(o.y, size.height.toFloat()).coerceIn(0.0, 89.0)) } }
        .pointerInput(editing, northern) { if (editing) detectDragGestures { c, _ -> mark(azOf(c.position.x, size.width.toFloat()), elOf(c.position.y, size.height.toFloat()).coerceIn(0.0, 89.0)) } }) {
        val w = size.width; val h = size.height
        for (el in listOf(0, 30, 60)) drawLine(if (el == 0) ink else grid, Offset(0f, yOf(el.toDouble(), h)), Offset(w, yOf(el.toDouble(), h)), if (el == 0) 2f else 1f)
        listOf(0.0 to "N", 90.0 to "E", 180.0 to "S", 270.0 to "W").forEach { (az, l) ->
            val x = xOf(az, w); drawLine(grid, Offset(x, 0f), Offset(x, h), 1f)
            drawText(tm, l, Offset(x + 4f, h - 22f), TextStyle(color = ink, fontSize = 11.sp))
        }
        // skyline: traced bins filled from the bottom; untraced bins left empty
        if (trace != null) for ((bin, el) in trace.bins) {
            val x0 = xOf(bin * Skyline.BIN_DEG, w); val bw = (Skyline.BIN_DEG / 360.0 * w).toFloat()
            val top = yOf(el, h); drawRect(sky, Offset(x0, top), Size(bw + 0.5f, h - top))
        } else drawLine(ink.copy(alpha = 0.5f), Offset(0f, yOf(0.0, h)), Offset(w, yOf(0.0, h)), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
        // the path, coloured by state, broken where it wraps across the chart edge
        for (i in 0 until samples.size - 1) {
            val a = samples[i]; val b = samples[i + 1]
            if (a.elevationDeg < -10 && b.elevationDeg < -10) continue
            val xa = xOf(a.azimuthDeg, w); val xb = xOf(b.azimuthDeg, w)
            if (abs(xa - xb) > w / 2) continue
            val c = when (SunArc.state(a, trace)) { SunArc.Sky.CLEAR -> clear; SunArc.Sky.BLOCKED -> blocked; SunArc.Sky.UNSURVEYED -> unknown; SunArc.Sky.BELOW_HORIZON -> unknown.copy(alpha = 0.3f) }
            drawLine(c, Offset(xa, yOf(a.elevationDeg, h)), Offset(xb, yOf(b.elevationDeg, h)), 4f)
        }
        // hour marks
        val first = samples.first().ms
        samples.forEachIndexed { i, s -> if (i > 0 && (s.ms - first) % 3_600_000L == 0L && s.elevationDeg > -8) {
            val x = xOf(s.azimuthDeg, w); val y = yOf(s.elevationDeg, h)
            drawCircle(ink, 3f, Offset(x, y))
            val hr = ((s.ms - first) / 3_600_000L).toInt()
            if (hr % 2 == 0) drawText(tm, "$hr", Offset(x + 4f, y - 18f), TextStyle(color = ink, fontSize = 10.sp))
        } }
        // the chosen time; below the chart (night) it sits hollow on the bottom edge
        val sx = xOf(sel.azimuthDeg, w); val below = sel.elevationDeg < -9.0
        val sy = if (below) h - 10f else yOf(sel.elevationDeg, h)
        if (!below) drawCircle(Color(0xFFFFC83D), 9f, Offset(sx, sy))
        drawCircle(if (below) Color(0xFFFFC83D) else ink, 9f, Offset(sx, sy), style = Stroke(2f))
    }
    Text("Hour marks count from local midnight. Grey: the traced skyline. Dashed: flat horizon assumed.", fontSize = 11.sp, color = Pal.muted)
}

/** The live camera with the day's arc, the selected time's Sun and the traced skyline; tap to mark the skyline. */
@Composable
private fun SunCamera(model: UiModel, samples: List<SunArc.Sample>, trace: Skyline?, sel: SunArc.Sample?, onMark: (Double, Double) -> Unit,
                      onUndo: () -> Unit, onClose: () -> Unit) {
    val fix by model.engine.fix.collectAsState()
    var tracing by remember { mutableStateOf(false) }
    var lastFrame by remember { mutableStateOf<ArFrame?>(null) }
    val tm = rememberTextMeasurer()
    Column(Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ArCameraView(fix, Modifier.fillMaxWidth()) { f ->
            lastFrame = f
            // not a pointerInput key: the frame changes with every small hand movement, and a new key cancels a tap in progress
            val now by rememberUpdatedState(f)
            val mark by rememberUpdatedState(onMark)
            Canvas(Modifier.fillMaxSize().pointerInput(tracing) {
                if (tracing) detectTapGestures { o ->
                    val f = now?.takeIf { it.usable } ?: return@detectTapGestures
                    val u = o.x / size.width * 2.0 - 1.0; val v = 1.0 - o.y / size.height * 2.0
                    val (b, e) = ViewGeometry.direction(f.trueBearingDeg!!, f.elevationDeg!!, f.rollDeg!!, f.hFovDeg, f.vFovDeg, u, v)
                    mark(b, e)
                }
            }) { if (f != null && f.usable) drawSky(f, samples, trace, sel, tm) }
        }
        val f = lastFrame
        f?.problem?.let { Text(it, color = Color(0xFFFFB020), fontSize = 13.sp) }
        if (f != null && f.usable && sel != null) {
            val p = ViewGeometry.project(f.trueBearingDeg!!, f.elevationDeg!!, f.rollDeg!!, f.hFovDeg, f.vFovDeg, sel.azimuthDeg, sel.elevationDeg)
            if (p == null || abs(p.first) > 1 || abs(p.second) > 1) {
                val turn = norm180(sel.azimuthDeg - f.trueBearingDeg!!)
                val tilt = sel.elevationDeg - f.elevationDeg!!
                Text("The Sun at the chosen time is off screen: turn ${if (turn > 0) "right" else "left"} ${abs(turn).roundToInt()}°" +
                    if (abs(tilt) > 5) ", tilt ${if (tilt > 0) "up" else "down"} ${abs(tilt).roundToInt()}°" else "", color = Color.White, fontSize = 13.sp)
            }
            Text("Pointing ${f.trueBearingDeg!!.roundToInt()}° true, ${f1(f.elevationDeg!!)}° up", color = Color.White, fontSize = 12.sp, fontFamily = MonoFamily)
        }
        Text(if (tracing) "Tracing: tap the top of the trees or ridge. Each tap sets that direction; blank directions stay not traced."
            else "Yellow: the day's Sun path (calculated). Grey line: your traced skyline.", color = Color.White, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            GearPill(if (tracing) "Stop tracing" else "Trace skyline", tracing) { tracing = !tracing }
            if (tracing && f != null && f.usable) TextButton(onClick = { onMark(f.trueBearingDeg!!, f.elevationDeg!!) }) { Text("Mark centre") }
            TextButton(onClick = onUndo) { Text("Undo") }
            TextButton(onClick = onClose) { Text("Done") }
        }
        Text("Save the trace on the Solar page afterwards. Line it up with a known landmark before trusting it in the field.", color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp)
    }
}

private fun DrawScope.drawSky(f: ArFrame, samples: List<SunArc.Sample>, trace: Skyline?, sel: SunArc.Sample?, tm: androidx.compose.ui.text.TextMeasurer) {
    val w = size.width; val h = size.height
    fun px(p: Pair<Double, Double>) = Offset(((p.first + 1) / 2 * w).toFloat(), ((1 - p.second) / 2 * h).toFloat())
    fun proj(az: Double, el: Double) = ViewGeometry.project(f.trueBearingDeg!!, f.elevationDeg!!, f.rollDeg!!, f.hFovDeg, f.vFovDeg, az, el)?.takeIf { abs(it.first) < 3 && abs(it.second) < 3 }
    // true horizon
    val hz = (-60..60 step 3).mapNotNull { d -> proj(f.trueBearingDeg!! + d, 0.0) }
    for (i in 0 until hz.size - 1) drawLine(Color.White.copy(alpha = 0.6f), px(hz[i]), px(hz[i + 1]), 2f)
    // skyline
    if (trace != null) {
        val pts = trace.bins.keys.sorted().mapNotNull { b -> proj(Skyline.binCentre(b), trace.bins.getValue(b))?.let { b to it } }
        for (i in 0 until pts.size - 1) if (pts[i + 1].first - pts[i].first == 1) drawLine(Color.LightGray, px(pts[i].second), px(pts[i + 1].second), 4f)
        pts.forEach { drawCircle(Color.LightGray, 4f, px(it.second)) }
    }
    // sun path with hour marks
    val first = samples.firstOrNull()?.ms ?: return
    var prev: Pair<Double, Double>? = null
    samples.forEach { s ->
        val p = if (s.elevationDeg > -5) proj(s.azimuthDeg, s.elevationDeg) else null
        if (p != null && prev != null) drawLine(Color(0xFFFFC83D), px(prev!!), px(p), 4f)
        if (p != null && (s.ms - first) % 3_600_000L == 0L) {
            drawCircle(Color.White, 5f, px(p))
            drawText(tm, "${(s.ms - first) / 3_600_000L}h", px(p) + Offset(6f, -20f), TextStyle(color = Color.White, fontSize = 11.sp))
        }
        prev = p
    }
    sel?.let { s -> proj(s.azimuthDeg, s.elevationDeg)?.let { p -> drawCircle(Color(0xFFFFC83D), 16f, px(p)); drawCircle(Color.Black, 16f, px(p), style = Stroke(3f)) } }
    // centre crosshair
    drawLine(Color.White, Offset(w / 2 - 14f, h / 2), Offset(w / 2 + 14f, h / 2), 2f)
    drawLine(Color.White, Offset(w / 2, h / 2 - 14f), Offset(w / 2, h / 2 + 14f), 2f)
}

private fun f1(v: Double) = ((v * 10).roundToInt() / 10.0).toString()
private fun f4(v: Double) = ((v * 1e4).roundToInt() / 1e4).toString()
private fun hm(min: Int) = "${min / 60} h ${(min % 60).toString().padStart(2, '0')} min"
