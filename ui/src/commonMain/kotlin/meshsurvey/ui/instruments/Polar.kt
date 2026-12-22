@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui.instruments

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.toolkit.AntennaAim
import meshsurvey.core.toolkit.AntennaPattern
import meshsurvey.core.toolkit.BearingSweep
import meshsurvey.ui.Dimens
import meshsurvey.ui.MonoFamily
import meshsurvey.ui.Pal
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Spec item 19, the antenna polar study: kept bearing sweeps drawn as polar outlines over each other, each in its own colour, either
 * as measured SNR or relative to each sweep's own peak. Gaps where a heading was not sampled are left open, never joined across.
 */

/** Colours for up to four overlaid patterns; the live sweep is drawn in the theme's own accent. */
val polarColors = listOf(Color(0xFF3B9BE8), Color(0xFFE8A23B), Color(0xFFC95BD6), Color(0xFF6FCF5A))

/** One outline to draw: its bins, colour, and whether it is the live sweep (thicker, filled lightly). */
data class PolarTrace(val label: String, val bins: List<BearingSweep.Bin>, val color: Color, val live: Boolean = false)

object PolarScale {
    /** Measured scale: -20 dB at the centre, +10 dB at the rim (the same as the sweep rose). Relative: -30 dB to 0 dB. */
    fun fraction(v: Double, relative: Boolean): Float =
        (if (relative) (v + 30) / 30 else (v + 20) / 30).coerceIn(0.04, 1.0).toFloat()
}

/** Runs of consecutive sampled bins, so the outline is only drawn where there are readings. A full circle comes back as one run. */
fun sampledRuns(values: List<Double?>): List<List<Int>> {
    val n = values.size
    if (values.all { it != null }) return listOf((0 until n).toList())
    val start = values.indices.firstOrNull { values[it] == null } ?: return emptyList()
    val runs = ArrayList<List<Int>>(); var cur = ArrayList<Int>()
    for (k in 1..n) {
        val i = (start + k) % n
        if (values[i] != null) cur.add(i) else if (cur.isNotEmpty()) { runs += cur; cur = ArrayList() }
    }
    if (cur.isNotEmpty()) runs += cur
    return runs
}

private fun DrawScope.drawTrace(t: PolarTrace, relative: Boolean, center: Offset, radius: Float, minCount: Int) {
    val values = if (relative) AntennaPattern.relative(t.bins) else t.bins.map { it.medianSnr }
    fun at(i: Int, v: Double): Offset {
        val a = i * BearingSweep.BIN_DEG * PI / 180
        val r = radius * PolarScale.fraction(v, relative)
        return center + Offset((r * sin(a)).toFloat(), (-r * cos(a)).toFloat())
    }
    val runs = sampledRuns(values)
    val closed = runs.size == 1 && runs[0].size == values.size
    runs.forEach { run ->
        val p = Path()
        run.forEachIndexed { k, i -> val o = at(i, values[i]!!); if (k == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y) }
        if (closed) p.close()
        if (t.live && closed) drawPath(p, t.color.copy(alpha = 0.18f))
        drawPath(p, t.color, style = Stroke(if (t.live) 3.dp.toPx() else 2.dp.toPx()))
        run.forEach { i ->
            val sure = t.bins[i].count >= minCount
            if (sure) drawCircle(t.color, 3.2.dp.toPx(), at(i, values[i]!!))
            else drawCircle(t.color, 3.2.dp.toPx(), at(i, values[i]!!), style = Stroke(1.2.dp.toPx()))
        }
    }
}

/**
 * The polar plot. Rings every 10 dB, spokes every 30°, north up. Filled dots are bins with enough packets; open dots have fewer
 * and can still move a lot.
 */
@Composable
fun PolarStudy(traces: List<PolarTrace>, relative: Boolean, modifier: Modifier = Modifier) {
    val tm = rememberTextMeasurer()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier.fillMaxWidth().widthIn(max = 440.dp).aspectRatio(1f).testTag("polar").semantics {
        contentDescription = "Antenna polar study, ${traces.size} pattern${if (traces.size == 1) "" else "s"}, " +
            (if (relative) "relative to each pattern's peak" else "median SNR as measured")
    }) {
        val c = Offset(size.width / 2, size.height / 2); val r = size.minDimension * 0.40f
        val rings = if (relative) listOf(-30.0, -20.0, -10.0, 0.0) else listOf(-20.0, -10.0, 0.0, 10.0)
        rings.forEach { v ->
            val rr = r * PolarScale.fraction(v, relative)
            drawCircle(muted.copy(alpha = 0.35f), rr, c, style = Stroke(1f, pathEffect = if (v == rings.last()) null else PathEffect.dashPathEffect(floatArrayOf(4f, 4f))))
            val l = tm.measure("${if (v > 0) "+" else ""}${v.roundToInt()}", TextStyle(color = muted, fontSize = 10.sp))
            drawText(l, topLeft = c + Offset(4f, -rr - l.size.height))
        }
        for (d in 0 until 360 step 30) {
            val a = d * PI / 180
            drawLine(muted.copy(alpha = 0.25f), c, c + Offset((r * sin(a)).toFloat(), (-r * cos(a)).toFloat()), 1f)
        }
        traces.forEach { drawTrace(it, relative, c, r, AntennaAim.MIN_SURE) }
        for (d in 0 until 360 step 90) {
            val a = d * PI / 180
            val l = tm.measure(listOf("N", "E", "S", "W")[d / 90], TextStyle(color = muted, fontSize = 13.sp, fontWeight = FontWeight.Bold))
            val p = c + Offset(((r + 16.dp.toPx()) * sin(a)).toFloat(), (-(r + 16.dp.toPx()) * cos(a)).toFloat())
            drawText(l, topLeft = p - Offset(l.size.width / 2f, l.size.height / 2f))
        }
    }
}

/** The key under the plot: one line per trace with its peak, front-to-back and main-lobe width where the readings allow. */
@Composable
fun PolarKey(traces: List<PolarTrace>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        traces.forEachIndexed { i, t ->
            val s = AntennaPattern.shape(t.bins)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Canvas(Modifier.size(14.dp)) { drawRect(t.color) }
                Column(Modifier.weight(1f)) {
                    Text(t.label, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(listOf(
                        s.peak?.let { "peak ${BearingSweep.label(it.index)} at ${fmt1(it.medianSnr!!)} dB" } ?: "no bin with ${AntennaAim.MIN_SURE} packets yet",
                        s.frontToBackDb?.let { "front-to-back ${fmt1(it)} dB" } ?: "front-to-back: behind not sampled",
                        s.halfPowerWidthDeg?.let { "3 dB width about $it°" } ?: "3 dB width: edges not sampled",
                    ).joinToString(" · "), fontFamily = MonoFamily, fontSize = 11.sp, color = Pal.muted, modifier = Modifier.testTag("polar.key.$i"))
                }
            }
        }
        Text("● measured median SNR per 15° heading. Filled dot: ${AntennaAim.MIN_SURE} or more packets; open dot: fewer. Gaps are headings not sampled. " +
            "These describe each antenna at that spot towards one transmitter, not a lab pattern.", fontSize = 11.sp, color = Pal.muted)
    }
}

/** Chips to pick which kept patterns to overlay (at most [AntennaPattern.MAX_SHOWN]). */
@Composable
fun PatternPicker(kept: List<AntennaPattern.Pattern>, shown: Set<String>, onToggle: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        kept.forEach { p ->
            val on = p.id in shown
            FilterChip(on, { onToggle(p.id) }, { Text(p.title) },
                Modifier.heightIn(min = Dimens.touch).testTag("polar.pick.${p.id}"),
                enabled = on || shown.size < AntennaPattern.MAX_SHOWN)
        }
    }
}

private fun fmt1(v: Double) = ((v * 10).roundToInt() / 10.0).toString()
