package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.toolkit.Diagnostics
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** One line on the diagnostics graph: values over time, with the range the graph shows and what a good value looks like. */
internal class DiagSeries(
    val code: String, val name: String, val unit: String, val points: List<Pair<Long, Float>>,
    val min: Float, val max: Float, val color: Color, val goodAbove: Float? = null, val badAbove: Float? = null, val explain: String,
)

internal object DiagDemo {
    /** Made-up but believable readings for the demo: a ridge walk with a dip behind a hill. */
    @Composable
    fun series(nowMs: Long): List<DiagSeries> {
        val n = 90
        fun t(i: Int) = nowMs - (n - 1 - i) * 20_000L
        val snr = (0 until n).map { i -> t(i) to (4f + 5f * sin(i / 9f) - if (i in 38..52) 11f * sin((i - 38) / 14f * PI.toFloat()) else 0f + (i * 7 % 5 - 2) * 0.6f) }
        val rssi = (0 until n).map { i -> t(i) to (-104f + 9f * sin(i / 9f) - if (i in 38..52) 14f * sin((i - 38) / 14f * PI.toFloat()) else 0f + (i * 11 % 7 - 3) * 0.8f) }
        val noise = (0 until n).map { i -> t(i) to (-113f + 2.5f * cos(i / 5f) + if (i in 60..66) 14f else 0f) }
        return build(snr, rssi, noise)
    }

    @Composable
    fun build(snr: List<Pair<Long, Float>>, rssi: List<Pair<Long, Float>>, noise: List<Pair<Long, Float>>) = listOf(
        DiagSeries("SNR", "Signal over noise", "dB", snr, -20f, 12f, StageInk.rx, goodAbove = 0f,
            explain = "How far each packet stood above the background. Above 0 dB is comfortable; below about -15 dB most presets start losing packets."),
        DiagSeries("RSSI", "Signal strength", "dBm", rssi, -135f, -60f, StageInk.tx,
            explain = "How loud each packet was. It falls with distance and obstacles; on its own it says less than SNR."),
        DiagSeries("NOISE", "Noise floor", "dBm", noise, -125f, -85f, Pal.warn, badAbove = -95f,
            explain = "The background the radio hears between packets. A jump means something nearby is making radio noise."),
    )
}

/** Problems, things to check and fine checks as one segmented ring, with the count of fine checks in the middle. */
@Composable
internal fun HealthRing(bad: Int, warn: Int, ok: Int, modifier: Modifier = Modifier) {
    val total = (bad + warn + ok).coerceAtLeast(1)
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val badC = Pal.bad; val warnC = Pal.warn; val okC = Pal.ok
    Box(modifier.size(132.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(132.dp)) {
            val w = 12.dp.toPx(); val r = size.minDimension / 2 - w
            val tl = Offset(center.x - r, center.y - r); val sz = Size(r * 2, r * 2)
            drawArc(track, 0f, 360f, false, tl, sz, style = Stroke(w))
            var a = -90f
            val gap = 3f
            listOf(bad to badC, warn to warnC, ok to okC).forEach { (n, c) ->
                repeat(n) {
                    val sweep = 360f / total
                    drawArc(c, a + gap / 2, sweep - gap, false, tl, sz, style = Stroke(w))
                    a += sweep
                }
            }
            // fine outer scale
            for (i in 0 until 60) {
                val ang = (i * 6 - 90) * PI / 180
                val r1 = r + w * 0.9f; val r2 = r1 + if (i % 5 == 0) 5.dp.toPx() else 2.5.dp.toPx()
                drawLine(track.copy(alpha = 0.5f), Offset(center.x + (r1 * cos(ang)).toFloat(), center.y + (r1 * sin(ang)).toFloat()),
                    Offset(center.x + (r2 * cos(ang)).toFloat(), center.y + (r2 * sin(ang)).toFloat()), 1.dp.toPx())
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$ok/$total", fontFamily = MonoFamily, fontSize = 24.sp)
            Text(if (bad > 0) "NEEDS ATTENTION" else if (warn > 0) "MOSTLY FINE" else "ALL FINE", style = Condensed, fontSize = 11.sp,
                color = if (bad > 0) Pal.bad else if (warn > 0) Pal.warn else Pal.ok, textAlign = TextAlign.Center)
        }
    }
}

/**
 * A graph you can explore: pick a line with its tab, then touch, drag or (on a computer) move the pointer across it to read the
 * exact value and how long ago it was. Shaded bands show the good or worrying range.
 */
@Composable
internal fun ScrubGraph(series: List<DiagSeries>, nowMs: Long, formatAgo: (Long) -> String) {
    var pick by remember { mutableStateOf(0) }
    var cursor by remember { mutableStateOf<Float?>(null) }
    val s = series.getOrNull(pick) ?: return
    val ink = MaterialTheme.colorScheme.onSurface
    val inset = Field.style?.inset ?: ink.copy(alpha = 0.06f)
    val okC = Pal.ok; val badC = Pal.bad
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            series.forEachIndexed { i, x -> GearPill("${x.code} · ${x.points.size}", i == pick) { pick = i; cursor = null } }
        }
        val pts = s.points
        // the reading under the cursor (or the newest one)
        var width by remember { mutableStateOf(1f) }
        val t0 = pts.firstOrNull()?.first ?: nowMs; val t1 = pts.lastOrNull()?.first ?: nowMs
        val span = (t1 - t0).coerceAtLeast(1)
        val under = if (pts.isEmpty()) null else cursor?.let { cx ->
            val tm = t0 + (cx / width * span).toLong()
            pts.minByOrNull { abs(it.first - tm) }
        } ?: pts.last()
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(under?.second?.let { fmt(it) } ?: "--", fontFamily = MonoFamily, fontSize = 30.sp, color = s.color)
            Text(s.unit, fontFamily = MonoFamily, fontSize = 13.sp, color = Pal.muted, modifier = Modifier)
            Column(Modifier.weight(1f)) {
                Text(s.name.uppercase(), style = Condensed, fontSize = 14.sp)
                Text(under?.let { if (cursor == null) "newest · " + formatAgo(nowMs - it.first) else formatAgo(nowMs - it.first) } ?: "no readings yet",
                    fontFamily = MonoFamily, fontSize = 11.sp, color = Pal.muted)
            }
        }
        Box(Modifier.fillMaxWidth().height(170.dp).fieldWell()) {
            Canvas(Modifier.fillMaxWidth().height(170.dp).pointerInput(s) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull() ?: continue
                        when (ev.type) {
                            PointerEventType.Exit -> cursor = null
                            else -> cursor = c.position.x.coerceIn(0f, size.width.toFloat())
                        }
                    }
                }
            }) {
                width = size.width
                drawRect(inset)
                fun y(v: Float) = size.height * (1 - (v - s.min) / (s.max - s.min))
                s.goodAbove?.let { g -> drawRect(okC.copy(alpha = 0.07f), Offset(0f, 0f), Size(size.width, y(g))) }
                s.badAbove?.let { b -> drawRect(badC.copy(alpha = 0.08f), Offset(0f, 0f), Size(size.width, y(b))) }
                val grid = ink.copy(alpha = 0.08f)
                for (i in 1..3) drawLine(grid, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4), 1f)
                for (i in 1..5) drawLine(grid, Offset(size.width * i / 6, 0f), Offset(size.width * i / 6, size.height), 1f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))
                if (pts.size >= 2) {
                    val line = Path(); val fill = Path()
                    pts.forEachIndexed { i, (tm, v) ->
                        val x = (tm - t0).toFloat() / span * size.width; val yy = y(v.coerceIn(s.min, s.max))
                        if (i == 0) { line.moveTo(x, yy); fill.moveTo(x, size.height); fill.lineTo(x, yy) } else { line.lineTo(x, yy); fill.lineTo(x, yy) }
                    }
                    fill.lineTo(size.width, size.height); fill.close()
                    drawPath(fill, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(s.color.copy(alpha = 0.28f), Color.Transparent)))
                    drawPath(line, s.color, style = Stroke(2.dp.toPx()))
                }
                under?.let { (tm, v) ->
                    val x = (tm - t0).toFloat() / span * size.width; val yy = y(v.coerceIn(s.min, s.max))
                    drawLine(ink.copy(alpha = 0.5f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    drawCircle(s.color, 5.dp.toPx(), Offset(x, yy)); drawCircle(inset, 2.dp.toPx(), Offset(x, yy))
                }
                cornerTicks(s.color.copy(alpha = 0.5f), 8.dp.toPx())
            }
            Text(fmt(s.max), fontFamily = MonoFamily, fontSize = 10.sp, color = Pal.muted, modifier = Modifier.align(Alignment.TopStart).padding(6.dp).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 3.dp))
            Text(fmt(s.min), fontFamily = MonoFamily, fontSize = 10.sp, color = Pal.muted, modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 3.dp))
        }
        Text(s.explain + " Touch or drag across the graph to read any point.", fontSize = 12.sp, color = Pal.muted)
    }
}

private fun fmt(v: Float) = if (abs(v) >= 20) "${v.roundToInt()}" else "${(v * 10).roundToInt() / 10f}"

/**
 * A small picture that explains what a check means, for the checks where one helps: noise against a signal on a dBm scale,
 * a hop limit as a chain of repeats, a missing position as a reading that cannot go on the map.
 */
@Composable
internal fun ExplainDiagram(c: Diagnostics.Check, noiseDbm: Int?) {
    val ink = MaterialTheme.colorScheme.onSurface
    val warnC = Pal.warn; val rxC = StageInk.rx; val txC = StageInk.tx
    val t = c.title
    when {
        t.startsWith("Noise floor") || t.startsWith("Noisy") -> {
            val n = (noiseDbm ?: -110).toFloat()
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Canvas(Modifier.fillMaxWidth().height(54.dp)) {
                    fun x(dbm: Float) = size.width * (dbm + 135f) / 60f
                    val bar = size.height * 0.36f
                    drawRect(ink.copy(alpha = 0.08f), Offset(0f, bar), Size(size.width, 10.dp.toPx()))
                    drawRect(warnC.copy(alpha = 0.55f), Offset(0f, bar), Size(x(n), 10.dp.toPx()))
                    val sig = -100f
                    drawLine(rxC, Offset(x(sig), 0f), Offset(x(sig), bar + 10.dp.toPx()), 2.dp.toPx())
                    drawLine(warnC, Offset(x(n), bar - 6.dp.toPx()), Offset(x(n), bar + 16.dp.toPx()), 2.dp.toPx())
                    for (d in -130..-80 step 10) drawLine(ink.copy(alpha = 0.3f), Offset(x(d.toFloat()), size.height - 8.dp.toPx()), Offset(x(d.toFloat()), size.height), 1f)
                }
                Text("Orange is the background ($noiseDbm dBm). The teal line is a typical packet at -100 dBm. The gap between them is " +
                    "the packet's SNR: the higher the background, the smaller the gap, and weak packets disappear under it.", fontSize = 12.sp, color = Pal.muted)
            }
        }
        t.startsWith("Hop limit") -> {
            val hops = t.removePrefix("Hop limit ").trim().toIntOrNull() ?: 5
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Canvas(Modifier.fillMaxWidth().height(36.dp)) {
                    val n = hops + 1; val step = size.width / n
                    for (i in 0 until n) {
                        val x = step * (i + 0.5f)
                        if (i > 0) drawLine(if (i > 3) warnC else rxC, Offset(x - step + 8.dp.toPx(), size.height / 2), Offset(x - 8.dp.toPx(), size.height / 2), 2.dp.toPx())
                        drawCircle(if (i == 0) txC else if (i > 3) warnC else rxC, 6.dp.toPx(), Offset(x, size.height / 2))
                    }
                }
                Text("Your message (orange dot) can be repeated $hops times. Every repeat uses airtime for everyone nearby; " +
                    "repeats past the third (yellow) rarely reach anyone new.", fontSize = 12.sp, color = Pal.muted)
            }
        }
        t.startsWith("No position") || t.startsWith("Many receptions without") -> {
            Text("Each reception is stamped with where you were when it arrived. Without a position it still counts in the " +
                "totals, but it can't be drawn on the coverage map.", fontSize = 12.sp, color = Pal.muted)
        }
        t.startsWith("Region") || t.startsWith("Frequency") || t.startsWith("Preset") -> {
            Text("Radios only hear each other on the same region, preset and frequency slot. If one of these differs from your " +
                "mesh, everything else can look fine and you will still hear nobody.", fontSize = 12.sp, color = Pal.muted)
        }
        else -> {}
    }
}
