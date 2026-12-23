package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import meshsurvey.core.map.CoverageHistory
import meshsurvey.core.map.Grid
import meshsurvey.core.model.Source
import meshsurvey.core.store.ObsFilter
import kotlin.math.cos
import kotlin.math.max

/** Receptions read for the time machine at most, newest kept. */
const val TIME_MACHINE_LIMIT = 200_000

/** Coverage time machine from the Tools list: step through survey days and watch the measured squares grow and change. Reads stored data only. */
@Composable
fun TimeMachineDialog(model: UiModel, onClose: () -> Unit) {
    val store = model.engine.store
    val grid = remember(model.mapFilter.cellM) { Grid(model.mapFilter.cellM.toDouble()) }
    var history by remember { mutableStateOf<CoverageHistory.History?>(null) }
    LaunchedEffect(grid) {
        history = withContext(Dispatchers.Default) {
            val obs = store.observations(ObsFilter(withPositionOnly = true, sources = setOf(Source.LOCAL_RF, Source.IMPORTED), newestFirst = true,
                limit = TIME_MACHINE_LIMIT))
            CoverageHistory.build(obs.mapNotNull { o -> val la = o.lat ?: return@mapNotNull null; val lo = o.lon ?: return@mapNotNull null
                CoverageHistory.Sample(o.rxMs, la, lo, o.snr) }, grid) { ms -> model.platform.localDayStart(ms, 0) }
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Coverage time machine", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                TimeMachineBody(history, { model.platform.formatDay(it) }, Modifier.weight(1f).padding(horizontal = Dimens.gutter, vertical = 4.dp))
            }
        }
    }
}

private val TmBg = Color(0xFF0E1D29)
private fun band(snr: Double?) = Color(0xFF000000 or meshsurvey.core.view3d.snrBand(snr).toLong())

/** The body, given a history (tests pass their own). [date] formats a day's start. */
@Composable
fun TimeMachineBody(history: CoverageHistory.History?, date: (Long) -> String, modifier: Modifier = Modifier) {
    Column(modifier.testTag("tm"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (history == null) { Text("Reading your surveys…"); return@Column }
        if (history.days.isEmpty()) {
            Text("No measured squares yet. Squares appear as your radio hears other radios while you move.", modifier = Modifier.testTag("tm.empty"))
            return@Column
        }
        val last = history.days.lastIndex
        var k by remember(history) { mutableStateOf(last) }
        var playing by remember { mutableStateOf(false) }
        LaunchedEffect(playing) {
            if (playing && k >= last) k = 0
            while (playing) { delay(900); if (k >= last) playing = false else k++ }
        }
        val st = remember(history, k) { history.after(k) }
        // the map's extent comes from the last day, which holds every square ever measured, so it stays put while PLAY runs
        val extent = remember(history) {
            history.after(last).latest.keys.map { history.grid.bounds(it) }.takeIf { it.isNotEmpty() }
                ?.let { b -> doubleArrayOf(b.minOf { it.lat0 }, b.maxOf { it.lat1 }, b.minOf { it.lon0 }, b.maxOf { it.lon1 }) }
        }
        val d = history.days[k]
        Text("Day ${k + 1} of ${history.days.size} · ${date(d.startMs)}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("tm.day"))
        Text("${st.new.size} new square${if (st.new.size == 1) "" else "s"} · ${st.latest.size} measured so far · " +
            "${st.stronger.size} stronger · ${st.weaker.size} weaker (of ${st.revisited} surveyed again)",
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("tm.summary"))
        Box(Modifier.fillMaxWidth().weight(1f).background(TmBg, RoundedCornerShape(8.dp))) { Squares(history.grid, st, extent, Modifier.fillMaxSize().testTag("tm.map")) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { playing = !playing }, modifier = Modifier.heightIn(min = Dimens.touch).testTag("tm.play")) {
                Text(if (playing) "Pause" else "Play")
            }
            Slider(k.toFloat(), { playing = false; k = it.toInt().coerceIn(0, last) }, valueRange = 0f..max(1, last).toFloat(),
                steps = (last - 1).coerceAtLeast(0), enabled = last > 0, modifier = Modifier.weight(1f).testTag("tm.slider"))
        }
        Text("Bright outline: first measured this day. Green ring: stronger than its last visit; amber ring: weaker. " +
            "A square not surveyed again keeps its last value: no visit is not the same as no signal. Measured data only.",
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Squares(grid: Grid, st: CoverageHistory.State, extent: DoubleArray?, modifier: Modifier) {
    // The whole history's extent ([extent]: lat0, lat1, lon0, lon1) stays fixed so squares don't jump as days are added.
    Canvas(modifier) {
        if (st.latest.isEmpty() || extent == null) return@Canvas
        val lat0 = extent[0]; val lat1 = extent[1]; val lon0 = extent[2]; val lon1 = extent[3]
        val kx = cos((lat0 + lat1) / 2 * kotlin.math.PI / 180)
        val spanX = (lon1 - lon0) * kx; val spanY = lat1 - lat0
        val pad = 16.dp.toPx()
        val s = minOf((size.width - 2 * pad) / spanX.coerceAtLeast(1e-9), (size.height - 2 * pad) / spanY.coerceAtLeast(1e-9)).toFloat()
        val ox = (size.width - spanX.toFloat() * s) / 2; val oy = (size.height - spanY.toFloat() * s) / 2
        fun x(lon: Double) = ox + ((lon - lon0) * kx).toFloat() * s
        fun y(lat: Double) = oy + ((lat1 - lat)).toFloat() * s
        for ((key, snr) in st.latest) {
            val c = grid.bounds(key)
            val tl = Offset(x(c.lon0), y(c.lat1)); val sz = Size((x(c.lon1) - x(c.lon0)).coerceAtLeast(2f), (y(c.lat0) - y(c.lat1)).coerceAtLeast(2f))
            val fresh = key in st.new
            drawRect(band(snr).copy(alpha = if (fresh) 1f else .6f), tl, sz)
            if (fresh) drawRect(Color.White, tl, sz, style = Stroke(1.5f))
            val ring = when (key) { in st.stronger -> Color(0xFF71F3CD); in st.weaker -> Color(0xFFFFBC70); else -> null }
            if (ring != null) drawCircle(ring, max(sz.width, sz.height) * .9f, tl + Offset(sz.width / 2, sz.height / 2), style = Stroke(2f))
        }
    }
}
