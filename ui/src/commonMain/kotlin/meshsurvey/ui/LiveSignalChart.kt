@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import meshsurvey.core.model.Observation
import meshsurvey.core.toolkit.LiveSignal
import meshsurvey.core.toolkit.LiveSignal.Measure

/** Colours for up to four receiving radios, in the order they first appear on the chart. */
private val radioColors = listOf(Color(0xFF3CC47C), Color(0xFF4E9AF1), Color(0xFFE0559A), Color(0xFFE8A33C))

/**
 * Live packets: the last 15 minutes as a chart. One dot per packet (SNR or RSSI against time, filled when heard directly,
 * hollow when relayed), packets per minute as bars under it, and Save as picture or data. Reads only what was logged.
 */
@Composable
fun LiveSignalChart(model: UiModel, rows: List<Pair<String, Observation>>) {
    var measure by remember { mutableStateOf(Measure.SNR) }
    var now by remember { mutableStateOf(model.engine.clock.wallMs()) }
    LaunchedEffect(Unit) { while (true) { delay(5_000); now = model.engine.clock.wallMs() } }   // the time axis keeps moving
    val points = remember(rows, now) { LiveSignal.points(rows, now) }
    val radios = remember(points) { LiveSignal.radios(points) }
    val sum = LiveSignal.summary(points, measure)
    val ink = MaterialTheme.colorScheme.onSurface
    val measurer = rememberTextMeasurer()
    var msg by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Measure.entries.forEach { m -> GearPill(m.label, m == measure) { measure = m } }
            Text(buildString {
                append("${sum.count} packet${if (sum.count == 1) "" else "s"}")
                sum.median?.let { append(" · median ${sigFmt(it)} ${measure.unit}") }
                sum.best?.let { append(" · best ${sigFmt(it)}") }
            }, fontFamily = MonoFamily, fontSize = 12.sp, color = Pal.muted, modifier = Modifier.align(Alignment.CenterVertically))
        }
        Box(Modifier.fillMaxWidth().height(150.dp).fieldWell()) {
            Canvas(Modifier.fillMaxWidth().height(150.dp)) {
                drawSignal(points, radios, measure, now, Rect(0f, 0f, size.width, size.height * 0.74f),
                    Rect(0f, size.height * 0.80f, size.width, size.height), ink, 3.dp.toPx())
            }
            val (lo, hi) = LiveSignal.range(points, measure)
            Text("${hi.toInt()}", fontFamily = MonoFamily, fontSize = 10.sp, color = Pal.muted,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp))
            // the low end sits just above the bars; the reference line is named at its right end
            Text("${lo.toInt()}", fontFamily = MonoFamily, fontSize = 10.sp, color = Pal.muted,
                modifier = Modifier.align(Alignment.TopStart).padding(start = 4.dp, top = 96.dp))
            val ref = if (measure == Measure.SNR) 0.0 else -120.0
            if (ref in lo..hi) Text(if (measure == Measure.SNR) "0 dB" else "-120 dBm", fontFamily = MonoFamily, fontSize = 10.sp, color = Pal.muted,
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 4.dp,
                    top = (111f * (1f - ((ref - lo) / (hi - lo)).toFloat())).coerceIn(16f, 96f).dp))
            Text("now", fontFamily = MonoFamily, fontSize = 10.sp, color = Pal.muted, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (radios.size > 1) radios.forEachIndexed { i, r ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(8.dp).background(radioColors[i % radioColors.size], CircleShape))
                    Text(r, fontSize = 12.sp)
                }
            }
            Text(if (points.isEmpty()) "Packets show here as your radio hears them." else "Solid dot: heard directly. Ring: relayed. Dashed line: " + (if (measure == Measure.SNR) "signal as strong as the noise" else "a weak signal") + ". Bars: packets per minute.",
                fontSize = 11.sp, color = Pal.muted)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = {
                val png = encodePng(renderLiveSignalPng(measurer, points, radios, measure, now,
                    "Live signal · last 15 minutes · " + model.platform.formatDateTime(now)))
                if (png == null) msg = "Could not draw the chart"
                else model.platform.saveBytes("meshsurvey-live-signal.png", "image/png", png) { p -> msg = p?.let { "Saved $it" } ?: "Not saved" }
            }, enabled = points.isNotEmpty()) { Text("Chart (PNG)") }
            OutlinedButton(onClick = {
                model.platform.saveText("meshsurvey-live-signal.csv", "text/csv", LiveSignal.csv(points)) { p -> msg = p?.let { "Saved $it" } ?: "Not saved" }
            }, enabled = points.isNotEmpty()) { Text("Data (CSV)") }
            OutlinedButton(onClick = { model.aiLookOver = AiAsk() }, enabled = points.isNotEmpty()) { Text("Ask AI to explain") }
        }
        msg?.let { Text(it, fontSize = 12.sp, color = Pal.muted) }
    }
}

private fun sigFmt(v: Double) = if (kotlin.math.abs(v) >= 20) "${kotlin.math.round(v).toInt()}" else "${kotlin.math.round(v * 10) / 10}"

/** The dots in [plot] and the packets-per-minute bars in [bars]; shared by the screen and the saved picture. */
private fun DrawScope.drawSignal(points: List<LiveSignal.Point>, radios: List<String>, m: Measure, nowMs: Long,
                                 plot: Rect, bars: Rect, ink: Color, dot: Float) {
    val windowMs = 15 * 60_000f
    val (lo, hi) = LiveSignal.range(points, m)
    fun x(t: Long) = plot.left + (1f - (nowMs - t) / windowMs).coerceIn(0f, 1f) * plot.width
    fun y(v: Double) = plot.top + (1f - ((v - lo) / (hi - lo)).toFloat()) * plot.height
    val grid = ink.copy(alpha = 0.10f)
    for (i in 1..4) drawLine(grid, Offset(plot.left + plot.width * i / 5, plot.top), Offset(plot.left + plot.width * i / 5, plot.bottom), 1f,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))
    // the 0 dB line (SNR: signal as strong as the noise; LoRa still decodes well below it) or -120 dBm (RSSI: a weak signal)
    val ref = if (m == Measure.SNR) 0.0 else -120.0
    if (ref in lo..hi) drawLine(ink.copy(alpha = 0.35f), Offset(plot.left, y(ref)), Offset(plot.right, y(ref)), 1f,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)))
    for (p in points) {
        val v = p.value(m) ?: continue
        val c = radioColors[radios.indexOf(p.radio).coerceAtLeast(0) % radioColors.size]
        val at = Offset(x(p.tMs), y(v))
        if (p.direct) drawCircle(c, dot, at) else drawCircle(c, dot, at, style = Stroke(dot * 0.55f))
    }
    val perMin = LiveSignal.perMinute(points, nowMs)
    val top = (perMin.maxOrNull() ?: 0).coerceAtLeast(1)
    val w = bars.width / perMin.size
    perMin.forEachIndexed { i, n ->
        if (n == 0) return@forEachIndexed
        val h = bars.height * n / top
        drawRect(ink.copy(alpha = 0.35f), Offset(bars.left + i * w + w * 0.15f, bars.bottom - h), Size(w * 0.7f, h))
    }
}

/** The chart as a 1600×900 picture with a title, scale and legend, for sharing. */
fun renderLiveSignalPng(tm: TextMeasurer, points: List<LiveSignal.Point>, radios: List<String>, m: Measure, nowMs: Long, subtitle: String): ImageBitmap {
    val w = 1600f; val h = 900f
    val img = ImageBitmap(w.toInt(), h.toInt())
    val bg = Color(0xFF15181C); val fg = Color(0xFFECE6DA); val muted = Color(0xFF9A948A)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), Size(w, h)) {
        drawRect(bg)
        fun text(t: String, x: Float, y: Float, size: Int, c: Color = fg, bold: Boolean = false) =
            drawText(tm, t, Offset(x, y), TextStyle(color = c, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal))
        val sum = LiveSignal.summary(points, m)
        text("${m.label} of each packet (${m.unit})", 60f, 36f, 40, bold = true)
        text(subtitle, 60f, 92f, 22, muted)
        text("${sum.count} packets" + (sum.median?.let { " · median ${sigFmt(it)} ${m.unit}" } ?: "") +
            (sum.best?.let { " · best ${sigFmt(it)}" } ?: "") + (sum.worst?.let { " · weakest ${sigFmt(it)}" } ?: ""), 60f, 130f, 22, fg)
        val plot = Rect(110f, 190f, w - 60f, 690f); val bars = Rect(110f, 720f, w - 60f, 800f)
        drawRect(muted.copy(alpha = 0.4f), plot.topLeft, plot.size, style = Stroke(2f))
        drawSignal(points, radios, m, nowMs, plot, bars, fg, 7f)
        val (lo, hi) = LiveSignal.range(points, m)
        text("${hi.toInt()}", 40f, plot.top - 10f, 18, muted); text("${lo.toInt()}", 40f, plot.bottom - 20f, 18, muted)
        text("15 min ago", plot.left, 812f, 18, muted); text("now", plot.right - 40f, 812f, 18, muted)
        text("packets per minute", plot.left + plot.width / 2 - 90f, 812f, 18, muted)
        var lx = 60f
        radios.forEachIndexed { i, r ->
            drawCircle(radioColors[i % radioColors.size], 9f, Offset(lx + 9f, 862f)); text(r, lx + 26f, 848f, 20); lx += 60f + r.length * 12f
        }
        text("Solid: heard directly · Ring: relayed · Made with MeshSurvey", w - 640f, 848f, 18, muted)
    }
    return img
}
