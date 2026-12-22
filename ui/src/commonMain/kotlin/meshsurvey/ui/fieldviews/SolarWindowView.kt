package meshsurvey.ui.fieldviews

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import meshsurvey.core.projects.CoverageReplay
import meshsurvey.core.sky.Skyline
import meshsurvey.core.sky.SolarWindow
import meshsurvey.core.sky.SunArc
import meshsurvey.ui.UiModel
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Where the Solar Window looks from: a saved site or the user's own position. */
class SolarPlace(val name: String, val lat: Double, val lon: Double)

/** One day's Sun path at the place, with its local midnights. */
class SolarDay(val label: String, val dayStartMs: Long, val nextStartMs: Long, val samples: List<SunArc.Sample>)

private const val DAY = 86_400_000L

/** The Solar Window for a place: winter and summer paths, the year view, and the place's saved skyline (shared with Sun arc). */
@Composable
fun SolarWindowDialog(model: UiModel, place: SolarPlace, onClose: () -> Unit) {
    val platform = model.platform
    val store = model.station.store
    val nowMs = model.station.clock.wallMs()
    val year = SunArc.yearOf(nowMs)
    fun dayAt(md: String): Long? = CoverageReplay.dayIndex("$year-$md")?.let { platform.localDayStart(it * DAY + 12 * 3_600_000L, 0) }
    fun solarDay(label: String, start: Long): SolarDay {
        val next = platform.localDayStart(start + 30 * 3_600_000L, 0)
        return SolarDay(label, start, next, SunArc.day(start, next, place.lat, place.lon))
    }
    val winter = remember(place) { dayAt(SolarWindow.winterDate(place.lat))?.let { solarDay(platform.formatDay(it), it) } }
    val summer = remember(place) { dayAt(SolarWindow.summerDate(place.lat))?.let { solarDay(platform.formatDay(it), it) } }
    var weeks by remember(place) { mutableStateOf<List<Pair<Long, Long>>?>(null) }
    var saved by remember { mutableStateOf(Skyline.decode(store.getMeta(Skyline.META_KEY))) }
    val here = Skyline.nearest(saved, place.lat, place.lon)
    var trace by remember(here?.savedMs) { mutableStateOf(here) }
    var yearView by remember { mutableStateOf<List<SolarWindow.Day>?>(null) }
    LaunchedEffect(place) {
        val jan = CoverageReplay.dayIndex("$year-01-01") ?: return@LaunchedEffect
        weeks = (0 until 52).map { w -> val s = platform.localDayStart((jan + w * 7) * DAY + 12 * 3_600_000L, 0); s to platform.localDayStart(s + 30 * 3_600_000L, 0) }
    }
    LaunchedEffect(weeks, trace) {
        val w = weeks ?: return@LaunchedEffect
        val t = trace
        yearView = withContext(Dispatchers.Default) { SolarWindow.year(w, place.lat, place.lon, t) }
    }
    val undo = remember { mutableStateListOf<Skyline?>() }
    var msg by remember { mutableStateOf<String?>(null) }
    fun change(t: Skyline?) { undo.add(trace); if (undo.size > 50) undo.removeAt(0); trace = t; msg = null }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = FvInk.bg) {
            if (winter == null || summer == null) { Text("Couldn't work out this year's dates.", color = FvInk.text); return@Surface }
            SolarWindowContent(place, winter, summer, trace, yearView, { solarDay(platform.formatDay(it), it) }, platform::formatTime, platform::formatDay,
                reducedMotion = model.reducedMotion,
                onMark = { az, el -> change((trace ?: Skyline(place.lat, place.lon, 0)).with(az, el)) },
                onClear = { az -> trace?.let { change(it.without(az)) } },
                onUndo = if (undo.isNotEmpty()) ({ trace = undo.removeAt(undo.size - 1) }) else null,
                onSave = if (trace != null && trace != here) ({
                    val t = trace!!.copy(savedMs = model.station.clock.wallMs(), label = trace!!.label.ifBlank { place.name })
                    saved = saved.filterNot { it.validAt(t.lat, t.lon) } + t
                    store.setMeta(Skyline.META_KEY, Skyline.encode(saved)); trace = t; undo.clear(); msg = "Skyline saved for ${place.name}."
                }) else null,
                message = msg, onClose = onClose, modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing))
        }
    }
}

/**
 * Astra 08 view 12 plus the seasonal solar simulator (spec item 23): the day's Sun arc over the place's recorded skyline (gold
 * where it clears, dotted where blocked, grey where nobody scanned), a local-time strip of the clear intervals, winter and
 * summer side by side, and a year view that can play through the seasons. Calculated geometry; never a charge or uptime figure.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SolarWindowContent(
    place: SolarPlace, winter: SolarDay, summer: SolarDay, trace: Skyline?, yearView: List<SolarWindow.Day>?,
    dayFor: (Long) -> SolarDay, formatTime: (Long) -> String, formatDay: (Long) -> String, reducedMotion: Boolean,
    onMark: (Double, Double) -> Unit, onClear: (Double) -> Unit, onUndo: (() -> Unit)?, onSave: (() -> Unit)?, message: String?,
    onClose: (() -> Unit)?, modifier: Modifier = Modifier,
) {
    var mode by remember { mutableStateOf("winter") }      // winter, summer, or a week of the year
    var week by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var compare by remember { mutableStateOf(true) }
    var editing by remember { mutableStateOf(false) }
    val weekDay = remember(mode, week, yearView) { if (mode == "year") yearView?.getOrNull(week)?.let { dayFor(it.dayStartMs) } else null }
    val day = when (mode) { "summer" -> summer; "year" -> weekDay ?: winter; else -> winter }
    val other = if (day === summer) winter else summer
    val iv = remember(day, trace) { SolarWindow.intervals(day.samples, trace) }
    val clearMin = SolarWindow.minutes(iv, SunArc.Sky.CLEAR)
    val blockedMin = SolarWindow.minutes(iv, SunArc.Sky.BLOCKED)
    val unknownMin = SolarWindow.minutes(iv, SunArc.Sky.UNSURVEYED)
    var minute by remember(day) { mutableIntStateOf(iv.firstOrNull { it.state == SunArc.Sky.CLEAR }?.let { ((it.startMs + it.endMs) / 2 - day.dayStartMs) / 60_000 }?.toInt() ?: 720) }
    LaunchedEffect(playing, yearView) {
        if (!playing || yearView == null) return@LaunchedEffect
        mode = "year"
        while (playing) { delay(if (reducedMotion) 900 else 220); week = (week + 1) % yearView.size }
    }
    val season = when (mode) { "summer" -> "summer"; "winter" -> "winter"; else -> formatDay(day.dayStartMs) }

    Column(modifier.background(FvInk.bg).verticalScroll(rememberScrollState()).padding(12.dp).testTag("sw"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FvHeader("Sites · Solar planning", "Solar Window", "sw", onClose)
        Text("${place.name} · ${(place.lat * 1e4).roundToInt() / 1e4}, ${(place.lon * 1e4).roundToInt() / 1e4}. Where the Sun goes on a day and " +
            "how much of it clears the recorded skyline. Calculated geometry: clouds, panel angle and battery are not in it.", color = FvInk.dim, fontSize = 13.sp)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 840.dp
            val view: @Composable (Modifier) -> Unit = { m ->
                Column(m, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SunPanorama(place, day, if (compare && mode != "year") other else null, trace, day.dayStartMs + minute * 60_000L, editing, onMark, onClear,
                        Modifier.fillMaxWidth().aspectRatio(1.65f))
                    TimeStrip(day, iv, minute, formatTime) { minute = it }
                }
            }
            val panel: @Composable (Modifier) -> Unit = { m ->
                Column(m, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val label = "Potential direct sun · $season"
                    val body = when {
                        trace == null -> "No skyline recorded here yet, so a flat horizon is assumed and every daylight minute counts. Trace the skyline to refine it."
                        unknownMin > 0 -> "${SolarWindow.hm(unknownMin)} of the path crosses directions nobody scanned; those minutes are left out, not counted as sun."
                        clearMin == 0 -> "The recorded skyline blocks the Sun all day."
                        blockedMin > 0 -> "The arc clears the recorded skyline for part of the day; the rest is behind trees or ridges (${SolarWindow.hm(blockedMin)})."
                        else -> "The whole daylight arc clears the recorded skyline."
                    }
                    FvReadout("Sunlight model", SolarWindow.hm(clearMin), label, body + " Not a charge or uptime estimate.", "sw.readout",
                        if (clearMin > 0) FvInk.sel else FvInk.review)
                    FvOption("Winter path · ${winter.label}", mode == "winter", "sw.opt.winter") { playing = false; mode = "winter" }
                    FvOption("Summer path · ${summer.label}", mode == "summer", "sw.opt.summer") { playing = false; mode = "summer" }
                    FvOption("Through the year" + (if (mode == "year") " · ${formatDay(day.dayStartMs)}" else ""), mode == "year", "sw.opt.year") { mode = "year" }
                }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { view(Modifier.weight(1.7f)); panel(Modifier.weight(1f)) }
            else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { view(Modifier.fillMaxWidth()); panel(Modifier.fillMaxWidth()) }
        }
        FvLegend(buildList {
            add(Triple(FvInk.sun, Swatch.LINE, "Visible interval"))
            add(Triple(FvInk.sun, Swatch.DOT, "Dotted arc = blocked"))
            add(Triple(FvInk.dim, Swatch.DOT, "Not scanned"))
            add(Triple(FvInk.text, Swatch.DASH, "Saved skyline"))
            if (compare && mode != "year") add(Triple(FvInk.alt, Swatch.DASH, "Other season, for comparison"))
        }, "sw.legend")
        YearView(yearView, if (mode == "year") week else null, playing, formatDay, { mode = "year"; playing = false; week = it }) { playing = !playing }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FvPill(if (editing) "STOP TRACING" else "TRACE THE SKYLINE", editing, "sw.trace") { editing = !editing }
            FvPill("COMPARE SEASONS", compare, "sw.compare") { compare = !compare }
            if (onUndo != null) FvPill("UNDO", false, "sw.undo", onUndo)
            if (onSave != null) FvPill("SAVE FOR THIS SITE", false, "sw.save", onSave)
        }
        if (editing) Text("Tap or drag on the panorama to set the top of the trees or ridge at each direction. Long-press to clear one. " +
            "For a camera trace, stand at the site and use Solar > Sun arc and skyline > Point the camera; the trace is shared.", color = FvInk.dim, fontSize = 12.sp)
        message?.let { Text(it, color = FvInk.sel, fontSize = 13.sp) }
        Text("Skyline: " + (trace?.let { "${it.surveyedDeg}° of 360° recorded" + (if (it.label.isNotBlank()) " · ${it.label}" else "") } ?: "none recorded at this site") +
            ". Each trace belongs to the spot it was taken at (within ${Skyline.MAX_MOVE_M.roundToInt()} m).", color = FvInk.dim, fontSize = 12.sp, modifier = Modifier.testTag("sw.skyline"))
    }
}

/** Azimuth across, centred on the equator side; elevation up. */
@Composable
private fun SunPanorama(place: SolarPlace, day: SolarDay, other: SolarDay?, trace: Skyline?, selMs: Long, editing: Boolean,
                        onMark: (Double, Double) -> Unit, onClear: (Double) -> Unit, modifier: Modifier) {
    val tm = rememberTextMeasurer()
    val centre = if (place.lat >= 0) 180.0 else 0.0
    val half = 125.0
    val peak = listOfNotNull(day, other).flatMap { it.samples }.maxOf { it.elevationDeg }
    val top = max(30.0, peak + 8)
    val mark by rememberUpdatedState(onMark); val clear by rememberUpdatedState(onClear)
    fun azOf(x: Float, w: Float) = centre + (x / w - .5) * 2 * half
    fun elOf(y: Float, h: Float) = (top + 5) * (1 - y / h) - 5
    Canvas(modifier.clip(RoundedCornerShape(10.dp)).testTag("sw.pano")
        .semantics { contentDescription = "Sun path over the recorded skyline: direction across, height up." }
        .pointerInput(editing, top) { if (editing) detectTapGestures(onLongPress = { o -> clear(azOf(o.x, size.width.toFloat())) }) { o ->
            mark(azOf(o.x, size.width.toFloat()), elOf(o.y, size.height.toFloat()).coerceIn(0.0, 89.0)) } }
        .pointerInput(editing, top) { if (editing) detectDragGestures { ch, _ ->
            mark(azOf(ch.position.x, size.width.toFloat()), elOf(ch.position.y, size.height.toFloat()).coerceIn(0.0, 89.0)) } }) {
        val w = size.width; val h = size.height
        fun x(az: Double) = (((az - centre + 540) % 360 - 180) / (2 * half) + .5) * w
        fun y(el: Double) = h * (1 - (el + 5) / (top + 5))
        drawRect(Brush.verticalGradient(listOf(Color(0xFF214A6B), Color(0xFF0E1D29))), Offset.Zero, size)
        drawLine(FvInk.dim.copy(alpha = .6f), Offset(0f, y(0.0).toFloat()), Offset(w, y(0.0).toFloat()), 1f)
        // Recorded skyline: filled below, dashed white top; unscanned directions get a grey band at the horizon.
        val bins = (0 until 180)
        for (b in bins) {
            val az = Skyline.binCentre(b)
            if (abs(((az - centre + 540) % 360) - 180) > half) continue
            val x0 = x(b * Skyline.BIN_DEG).toFloat(); val bw = (Skyline.BIN_DEG / (2 * half) * w).toFloat()
            val el = trace?.bins?.get(b)
            if (el != null) drawRect(FvInk.terrain.copy(alpha = .7f), Offset(x0, y(el).toFloat()), Size(bw + .6f, h - y(el).toFloat()))
            else if (trace != null) drawRect(FvInk.dim.copy(alpha = .18f), Offset(x0, y(0.0).toFloat()), Size(bw + .6f, h - y(0.0).toFloat()))
        }
        if (trace != null) {
            val keys = trace.bins.keys.sorted()
            for (i in 0 until keys.size - 1) if (keys[i + 1] - keys[i] == 1) {
                val a = keys[i]; val b = keys[i + 1]
                val xa = x(Skyline.binCentre(a)).toFloat(); val xb = x(Skyline.binCentre(b)).toFloat()
                if (abs(xa - xb) > w / 2) continue
                drawLine(FvInk.text, Offset(xa, y(trace.bins.getValue(a)).toFloat()), Offset(xb, y(trace.bins.getValue(b)).toFloat()), 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
            }
        } else drawLine(FvInk.text.copy(alpha = .6f), Offset(0f, y(0.0).toFloat()), Offset(w, y(0.0).toFloat()), 2.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        // The other season, faint, for comparison.
        other?.samples?.let { s -> for (i in 0 until s.size - 1) {
            val a = s[i]; val b = s[i + 1]
            if (a.elevationDeg < 0 || b.elevationDeg < 0) continue
            val xa = x(a.azimuthDeg).toFloat(); val xb = x(b.azimuthDeg).toFloat()
            if (abs(xa - xb) > w / 2) continue
            drawLine(FvInk.alt.copy(alpha = .7f), Offset(xa, y(a.elevationDeg).toFloat()), Offset(xb, y(b.elevationDeg).toFloat()), 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
        } }
        // The day's arc by state.
        val solid = 4.dp.toPx()
        for (i in 0 until day.samples.size - 1) {
            val a = day.samples[i]; val b = day.samples[i + 1]
            if (a.elevationDeg < -4 && b.elevationDeg < -4) continue
            val xa = x(a.azimuthDeg).toFloat(); val xb = x(b.azimuthDeg).toFloat()
            if (abs(xa - xb) > w / 2) continue
            val pa = Offset(xa, y(a.elevationDeg).toFloat()); val pb = Offset(xb, y(b.elevationDeg).toFloat())
            when (SunArc.state(a, trace)) {
                SunArc.Sky.CLEAR -> drawLine(FvInk.sun, pa, pb, solid)
                SunArc.Sky.BLOCKED -> drawLine(FvInk.sun, pa, pb, 2.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 5.dp.toPx())))
                SunArc.Sky.UNSURVEYED -> drawLine(FvInk.dim, pa, pb, 2.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 5.dp.toPx())))
                SunArc.Sky.BELOW_HORIZON -> {}
            }
        }
        // Hour dots, then the chosen time.
        day.samples.forEach { s -> if ((s.ms - day.dayStartMs) % 3_600_000L == 0L && s.elevationDeg > 0) {
            val p = Offset(x(s.azimuthDeg).toFloat(), y(s.elevationDeg).toFloat())
            drawCircle(FvInk.bg, 4.dp.toPx(), p); drawCircle(FvInk.text, 4.dp.toPx(), p, style = Stroke(1.5.dp.toPx()))
        } }
        day.samples.minByOrNull { abs(it.ms - selMs) }?.takeIf { it.elevationDeg > -4 }?.let { s ->
            val p = Offset(x(s.azimuthDeg).toFloat(), y(s.elevationDeg).toFloat())
            drawCircle(FvInk.sun.copy(alpha = .25f), 18.dp.toPx(), p)
            drawCircle(FvInk.sun, 9.dp.toPx(), p); drawCircle(FvInk.text, 9.dp.toPx(), p, style = Stroke(2.dp.toPx()))
        }
        // Compass labels and the tags.
        listOf(0.0 to "N", 90.0 to "E", 180.0 to "S", 270.0 to "W").forEach { (az, l) ->
            val xx = x(az).toFloat()
            if (xx in 0f..w) drawText(tm.measure(l, TextStyle(color = FvInk.dim, fontSize = 11.sp)), topLeft = Offset(xx - 4.dp.toPx(), h - 18.dp.toPx()))
        }
        fvTag(tm, "${day.label} / ${if (place.lat >= 0) "SOUTH" else "NORTH"}", Offset(110.dp.toPx(), 22.dp.toPx()), FvInk.text)
        fvTag(tm, if (trace != null) "HORIZON MASK" else "FLAT HORIZON ASSUMED", Offset(w - 100.dp.toPx(), 22.dp.toPx()), if (trace != null) FvInk.text else FvInk.review)
    }
}

/** Local time across the daylight hours, clear intervals in gold, unscanned in grey, entry and exit labelled. Tap or drag to move the Sun. */
@Composable
private fun TimeStrip(day: SolarDay, iv: List<SolarWindow.Interval>, minute: Int, formatTime: (Long) -> String, onMinute: (Int) -> Unit) {
    val tm = rememberTextMeasurer()
    val firstHour = 4; val lastHour = 20
    val set by rememberUpdatedState(onMinute)
    fun minuteAt(x: Float, w: Float) = ((firstHour * 60) + (x / w).coerceIn(0f, 1f) * (lastHour - firstHour) * 60).roundToInt()
    Canvas(Modifier.fillMaxWidth().height(86.dp).clip(RoundedCornerShape(10.dp)).background(FvInk.panel).testTag("sw.strip")
        .semantics { contentDescription = "Clear intervals through the day: " + iv.filter { it.state == SunArc.Sky.CLEAR }.joinToString { "${formatTime(it.startMs)} to ${formatTime(it.endMs)}" } }
        .pointerInput(day) { detectTapGestures { o -> set(minuteAt(o.x - 16.dp.toPx(), size.width - 32.dp.toPx())) } }
        .pointerInput(day) { detectHorizontalDragGestures { ch, _ -> set(minuteAt(ch.position.x - 16.dp.toPx(), size.width - 32.dp.toPx())) } }) {
        val l = 16.dp.toPx(); val r = size.width - 16.dp.toPx(); val barY = 40.dp.toPx(); val barH = 10.dp.toPx()
        fun x(ms: Long) = (l + ((ms - day.dayStartMs) / 60_000.0 - firstHour * 60) / ((lastHour - firstHour) * 60) * (r - l)).toFloat().coerceIn(l, r)
        drawRoundRect(FvInk.line, Offset(l, barY), Size(r - l, barH), CornerRadius(barH / 2))
        iv.forEach { i ->
            val c = when (i.state) { SunArc.Sky.CLEAR -> FvInk.sun; SunArc.Sky.UNSURVEYED -> FvInk.dim.copy(alpha = .6f); else -> null } ?: return@forEach
            drawRoundRect(c, Offset(x(i.startMs), barY), Size(x(i.endMs) - x(i.startMs), barH), CornerRadius(barH / 2))
        }
        val clear = iv.filter { it.state == SunArc.Sky.CLEAR }
        val labelled = if (clear.size <= 2) clear.flatMap { listOf(it.startMs, it.endMs) } else listOf(clear.first().startMs, clear.last().endMs)
        labelled.forEach { ms ->
            val t = tm.measure(formatTime(ms).take(5), TextStyle(color = FvInk.sun, fontSize = 13.sp))
            drawText(t, topLeft = Offset((x(ms) - t.size.width / 2f).coerceIn(0f, size.width - t.size.width), 12.dp.toPx()))
        }
        for (hr in firstHour..lastHour step 4) {
            val ms = day.dayStartMs + hr * 3_600_000L
            val t = tm.measure(formatTime(ms).take(5), TextStyle(color = FvInk.dim, fontSize = 11.sp))
            drawText(t, topLeft = Offset((x(ms) - t.size.width / 2f).coerceIn(0f, size.width - t.size.width), barY + barH + 8.dp.toPx()))
        }
        val cx = x(day.dayStartMs + minute * 60_000L)
        drawLine(FvInk.text, Offset(cx, barY - 6.dp.toPx()), Offset(cx, barY + barH + 6.dp.toPx()), 2.dp.toPx())
    }
}

/** Spec item 23: clear, blocked and unscanned minutes week by week through the year; tap a week or play through the seasons. */
@Composable
private fun YearView(year: List<SolarWindow.Day>?, selected: Int?, playing: Boolean, formatDay: (Long) -> String, onWeek: (Int) -> Unit, onPlay: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(FvInk.panel).padding(14.dp).testTag("sw.year"),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row {
            Text("SEASONAL SOLAR SIMULATOR", color = FvInk.review, fontSize = 11.sp, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
            FvPill(if (playing) "PAUSE" else "PLAY THE YEAR", playing, "sw.play", onPlay)
        }
        if (year == null) { Text("Working out the year…", color = FvInk.dim, fontSize = 13.sp); return@Column }
        val maxMin = year.maxOf { it.aboveMin }.coerceAtLeast(1)
        val pick by rememberUpdatedState(onWeek)
        Canvas(Modifier.fillMaxWidth().height(110.dp)
            .semantics { contentDescription = "Potential direct sun by week, through the year" }
            .pointerInput(year) { detectTapGestures { o -> pick((o.x / size.width * year.size).toInt().coerceIn(0, year.size - 1)) } }
            .pointerInput(year) { detectHorizontalDragGestures { ch, _ -> pick((ch.position.x / size.width * year.size).toInt().coerceIn(0, year.size - 1)) } }) {
            val bw = size.width / year.size
            year.forEachIndexed { i, d ->
                val x0 = i * bw + 1
                fun hgt(m: Int) = m.toFloat() / maxMin * size.height
                val hc = hgt(d.clearMin); val hb = hgt(d.blockedMin); val hu = hgt(d.unsurveyedMin)
                drawRect(FvInk.sun, Offset(x0, size.height - hc), Size(bw - 2, hc))
                drawRect(FvInk.bad.copy(alpha = .45f), Offset(x0, size.height - hc - hb), Size(bw - 2, hb))
                drawRect(FvInk.dim.copy(alpha = .4f), Offset(x0, size.height - hc - hb - hu), Size(bw - 2, hu))
            }
            selected?.let { s -> drawRect(FvInk.text, Offset(s * bw, 0f), Size(bw, size.height), style = Stroke(2.dp.toPx())) }
        }
        val (best, worst) = SolarWindow.range(year)!!
        Text("Best week ${formatDay(best.dayStartMs)}: ${SolarWindow.hm(best.clearMin)} a day. Worst ${formatDay(worst.dayStartMs)}: ${SolarWindow.hm(worst.clearMin)}. " +
            "Gold is potential direct sun, red is behind the skyline, grey is unscanned.", color = FvInk.dim, fontSize = 12.sp, modifier = Modifier.testTag("sw.yeartext"))
        selected?.let { s -> year.getOrNull(s)?.let { d -> Text("${formatDay(d.dayStartMs)}: ${SolarWindow.hm(d.clearMin)} potential direct sun", color = FvInk.text, fontSize = 13.sp) } }
    }
}
