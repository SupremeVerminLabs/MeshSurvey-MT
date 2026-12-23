package meshsurvey.ui.fieldviews

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.map.Grid
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.toolkit.SurveyDebrief
import meshsurvey.core.toolkit.TripReview
import meshsurvey.ui.Tab
import meshsurvey.ui.UiModel
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt

/** The meta key for "open the debrief after each recording"; anything but "off" means on. */
const val DEBRIEF_AUTO_KEY = "debrief_after_recording"

/** The meta key holding the last few session ids whose debrief opened by itself (comma-separated, newest last). */
const val DEBRIEF_SHOWN_KEY = "debrief.shown"

/** Whether the debrief opens by itself when a recording ends (on unless turned off). */
fun debriefAuto(model: UiModel): Boolean = model.station.store.getMeta(DEBRIEF_AUTO_KEY) != "off"

/** The debrief for one session (or the latest one when [sessionId] is null). */
@Composable
fun SurveyDebriefDialog(model: UiModel, sessionId: String?, onClose: () -> Unit) {
    val store = model.engine.store
    var debrief by remember { mutableStateOf<SurveyDebrief.Debrief?>(null) }
    var title by remember { mutableStateOf("") }
    var track by remember { mutableStateOf<List<TrackPoint>>(emptyList()) }
    var missing by remember { mutableStateOf(false) }
    var auto by remember { mutableStateOf(debriefAuto(model)) }
    val grid = remember(model.mapFilter.cellM) { Grid(model.mapFilter.cellM.toDouble()) }
    LaunchedEffect(sessionId, grid) {
        val r = withContext(Dispatchers.Default) {
            val s = store.sessions().let { all -> if (sessionId != null) all.firstOrNull { it.id == sessionId } else all.firstOrNull() } ?: return@withContext null
            val end = s.endedMs ?: model.engine.clock.wallMs()
            val l = TripReview.load(store, grid, s)
            val review = TripReview.review(grid, s.startedMs, end, l.track, l.obs, l.beforeTrack, l.beforeObs)
            Triple(model.platform.formatDateTime(s.startedMs) + (s.preset?.let { " · $it" } ?: ""), l.track,
                SurveyDebrief.build(grid, review, l.track, l.obs, l.beforeTrack, l.beforeObs, l.earlierNodes))
        }
        if (r == null) missing = true else { title = r.first; track = r.second; debrief = r.third }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = FvInk.bg) {
            SurveyDebriefContent(debrief, title, track, model.mapFilter.cellM, missing, auto,
                onAuto = { on -> auto = on; model.station.store.setMeta(DEBRIEF_AUTO_KEY, if (on) "on" else "off") },
                onShow = { la, lo -> model.mapFollow = false; model.map.centerOn(la, lo, maxOf(model.map.zoom, 15.0)); model.tabRequest = Tab.MAP; onClose() },
                onClose = onClose, modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing))
        }
    }
}

/**
 * Spec item 25: the debrief after a recording. A small map of the trip's squares (measured: strong, weak, thin; unknown: radio
 * gaps; never visited: beside the route), the headline, unusual events and what to measure next, each placeable on the map.
 */
@Composable
fun SurveyDebriefContent(
    d: SurveyDebrief.Debrief?, title: String, track: List<TrackPoint>, cellM: Int, missing: Boolean, auto: Boolean,
    onAuto: (Boolean) -> Unit, onShow: (Double, Double) -> Unit, onClose: (() -> Unit)?, modifier: Modifier = Modifier,
) {
    Column(modifier.background(FvInk.bg).verticalScroll(rememberScrollState()).padding(12.dp).testTag("db"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FvHeader("Survey · Debrief", "Survey debrief", "db", onClose)
        if (title.isNotEmpty()) Text(title, color = FvInk.dim, fontSize = 13.sp)
        if (missing) { Text("That recording is no longer on this device.", color = FvInk.review); return@Column }
        if (d == null) { Text("Working it out…", color = FvInk.dim); return@Column }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 840.dp
            val map: @Composable (Modifier) -> Unit = { m -> TripMap(d, track, m) }
            val panel: @Composable (Modifier) -> Unit = { m ->
                Column(m, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val mins = d.review.durationMs / 60_000
                    FvReadout("Measured · this recording", "${d.review.receptions}", "receptions from ${d.review.heardNodes} node IDs",
                        d.headline + " ${if (mins >= 60) "${mins / 60} h ${mins % 60} min" else "$mins min"}, ${(d.review.distanceM / 100).roundToInt() / 10.0} km, " +
                            "${d.review.squares} squares (${d.review.newSquares} new).", "db.readout")
                }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { map(Modifier.weight(1.4f)); panel(Modifier.weight(1f)) }
            else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { map(Modifier.fillMaxWidth()); panel(Modifier.fillMaxWidth()) }
        }
        FvLegend(listOf(Triple(FvInk.sel, Swatch.FILL, "Measured · strong"), Triple(FvInk.review, Swatch.FILL, "Measured · weak"),
            Triple(FvInk.text, Swatch.LINE, "Heard fewer than ${SurveyDebrief.MIN_SAMPLES} times"), Triple(FvInk.dim, Swatch.FILL, "Radio gap · unknown"),
            Triple(FvInk.cmp, Swatch.DOT, "Never surveyed"), Triple(FvInk.alt, Swatch.LINE, "Your track")), "db.legend")
        Section("Strongest reception", "db.strong", d.strongest.map { "${SurveyDebrief.fmtDb(it.medianSnr!!)} median · ${it.count} receptions" to (it.lat to it.lon) }, onShow)
        Section("Weakest squares", "db.weak", d.weakest.map { "${SurveyDebrief.fmtDb(it.medianSnr!!)} median · ${it.count} receptions" to (it.lat to it.lon) }, onShow)
        Section("Observer interruptions", "db.gaps", d.review.gaps.map { "Radio not ready for ${it.minutes.roundToInt()} min" to null } +
            (if (d.gapSquares.isNotEmpty()) listOf("${d.gapSquares.size} square${if (d.gapSquares.size == 1) "" else "s"} passed meanwhile: unknown, not quiet" to d.gapSquares.first()) else emptyList()), onShow,
            empty = "None of 2 minutes or more.")
        Section("Unusual events", "db.events", d.events.map { e -> e.text to e.lat?.let { la -> e.lon?.let { la to it } } }, onShow, empty = "Nothing stood out.")
        Section("Recommended follow-up", "db.follow", d.followUps.map { f -> f.text to f.lat?.let { la -> f.lon?.let { la to it } } }, onShow,
            empty = "Nothing urgent. Repeat the route after any change and compare it in Return pass.")
        d.review.lines.forEach { Text(it, color = FvInk.dim, fontSize = 12.sp) }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onAuto(!auto) }.testTag("db.auto"), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(auto, onAuto, colors = CheckboxDefaults.colors(checkedColor = FvInk.sel, uncheckedColor = FvInk.dim))
            Text("Open this debrief after each recording", color = FvInk.text, fontSize = 14.sp)
        }
        Text("Squares are $cellM m. Every figure here is measured by your own radio on this trip; nothing is predicted, and nothing leaves this device.",
            color = FvInk.dim, fontSize = 12.sp)
    }
}

@Composable
private fun Section(title: String, tag: String, rows: List<Pair<String, Pair<Double, Double>?>>, onShow: (Double, Double) -> Unit, empty: String? = null) {
    if (rows.isEmpty() && empty == null) return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(FvInk.panel).padding(12.dp).testTag(tag), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title.uppercase(), color = FvInk.review, fontSize = 11.sp, letterSpacing = 1.sp)
        if (rows.isEmpty()) Text(empty!!, color = FvInk.dim, fontSize = 13.sp)
        rows.forEach { (text, at) ->
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text, color = FvInk.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                if (at != null) Text("MAP", color = FvInk.sel, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
                    modifier = Modifier.clickable { onShow(at.first, at.second) }.padding(horizontal = 10.dp, vertical = 12.dp).width(36.dp))
            }
        }
    }
}

/** A small equirectangular sketch of the trip: no basemap, just the squares and the track. */
@Composable
private fun TripMap(d: SurveyDebrief.Debrief, track: List<TrackPoint>, modifier: Modifier) {
    val pts = d.cells.map { it.lat to it.lon } + d.gapSquares + d.unexplored + track.map { it.lat to it.lon }
    if (pts.isEmpty()) {
        Text("No positions on this trip, so there is no map to draw.", color = FvInk.dim, fontSize = 13.sp, modifier = modifier.testTag("db.map"))
        return
    }
    val lat0 = pts.minOf { it.first }; val lat1 = pts.maxOf { it.first }
    val lon0 = pts.minOf { it.second }; val lon1 = pts.maxOf { it.second }
    val k = cos((lat0 + lat1) / 2 * kotlin.math.PI / 180)
    val strong = d.strongest.map { it.key }.toSet(); val weak = d.weakest.map { it.key }.toSet()
    val snrs = d.cells.mapNotNull { c -> c.medianSnr?.takeIf { c.count >= SurveyDebrief.MIN_SAMPLES } }
    val lo = snrs.minOrNull() ?: 0.0; val hi = snrs.maxOrNull() ?: 1.0
    Canvas(modifier.aspectRatio(1.3f).clip(RoundedCornerShape(10.dp)).background(FvInk.panel).testTag("db.map")
        .semantics { contentDescription = "Sketch of the trip's squares: ${d.cells.size} measured, ${d.gapSquares.size} unknown, ${d.unexplored.size} never surveyed" }) {
        fvGrid(24.dp.toPx())
        val pad = 24.dp.toPx()
        val spanX = max((lon1 - lon0) * k, 1e-4); val spanY = max(lat1 - lat0, 1e-4)
        val scale = minOf((size.width - 2 * pad) / spanX, (size.height - 2 * pad) / spanY)
        val ox = (size.width - spanX * scale) / 2; val oy = (size.height - spanY * scale) / 2
        fun p(la: Double, lo2: Double) = Offset((ox + (lo2 - lon0) * k * scale).toFloat(), (size.height - oy - (la - lat0) * scale).toFloat())
        val cellPx = 10.dp.toPx()
        d.unexplored.forEach { (la, lo2) -> val c = p(la, lo2)
            drawRect(FvInk.cmp, c - Offset(cellPx / 2, cellPx / 2), Size(cellPx, cellPx), style = Stroke(1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)))) }
        d.gapSquares.forEach { (la, lo2) -> val c = p(la, lo2); drawRect(FvInk.dim.copy(alpha = .55f), c - Offset(cellPx / 2, cellPx / 2), Size(cellPx, cellPx)) }
        if (track.size > 1) {
            val path = Path(); track.sortedBy { it.ms }.forEachIndexed { i, t -> val q = p(t.lat, t.lon); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
            drawPath(path, FvInk.alt.copy(alpha = .8f), style = Stroke(1.5.dp.toPx()))
        }
        d.cells.forEach { c ->
            val q = p(c.lat, c.lon); val tl = q - Offset(cellPx / 2, cellPx / 2)
            val snr = c.medianSnr
            if (c.count < SurveyDebrief.MIN_SAMPLES || snr == null) { drawRect(FvInk.text, tl, Size(cellPx, cellPx), style = Stroke(1.5f)); return@forEach }
            val t = if (hi > lo) ((snr - lo) / (hi - lo)).toFloat() else 1f
            val col = lerp(FvInk.review, FvInk.sel, t)
            drawRect(col, tl, Size(cellPx, cellPx))
            if (c.key in strong || c.key in weak) drawRect(FvInk.text, tl - Offset(2f, 2f), Size(cellPx + 4, cellPx + 4), style = Stroke(2f))
        }
    }
}

private fun lerp(a: Color, b: Color, t: Float): Color {
    val u = t.coerceIn(0f, 1f)
    return Color(a.red + (b.red - a.red) * u, a.green + (b.green - a.green) * u, a.blue + (b.blue - a.blue) * u, 1f)
}
