package meshsurvey.ui.instruments

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.analysis.PositionScatter
import meshsurvey.ui.Dimens
import kotlin.math.min
import kotlin.math.round

/** One position source to compare: its recent fixes, whether it can give any, and why not when it can't. */
data class PositionSeries(val label: String, val samples: List<PositionScatter.Sample>, val available: Boolean, val note: String? = null)

private val seriesColours = listOf(Color(0xff59ecdc), Color(0xffffc16a), Color(0xffc6f080))
private val plotBg = Color(0xff0b1512)
private val ringInk = Color(0xffb6c7bd)
private fun Double.m1() = (round(this * 10) / 10).toString()

/** Fixes older than this mean the source has gone quiet; they are left out of the window anyway. */
const val STALE_MS = 10_000L

private fun DrawScope.drawScatter(traces: List<PositionScatter.Trace>, selected: Int, stepM: Double) {
    drawRect(plotBg)
    val radius = min(size.width, size.height) * .45f
    val px = (radius / (stepM * 4)).toFloat()
    fun pt(v: PositionScatter.Local) = center + Offset(v.east.toFloat(), -v.north.toFloat()) * px
    clipRect {
        for (i in 1..4) drawCircle(ringInk.copy(.32f), radius * i / 4, center, style = Stroke(density))
        drawLine(ringInk.copy(.35f), Offset(0f, center.y), Offset(size.width, center.y))
        drawLine(ringInk.copy(.35f), Offset(center.x, 0f), Offset(center.x, size.height))
        traces.forEachIndexed { i, t ->
            val c = seriesColours[i % seriesColours.size]
            val alpha = if (i == selected) 1f else .4f
            t.fixes.zipWithNext { a, b -> drawLine(c.copy(.45f * alpha), pt(a), pt(b), density) }
            t.fixes.forEach { drawCircle(c.copy(alpha), 2 * density, pt(it)) }
            val last = t.fixes.lastOrNull() ?: return@forEachIndexed
            if (i == selected) t.accuracyM?.let { acc ->
                val r = acc.toFloat() * px
                if (r > 0 && r <= size.maxDimension * 2) {
                    drawCircle(c.copy(.12f), r, pt(last)); drawCircle(c, r, pt(last), style = Stroke(1.5f * density))
                }
            }
            drawCircle(c, 4 * density, pt(last))
        }
        drawCircle(Color.White, 5 * density, center, style = Stroke(1.5f * density))
    }
}

/**
 * Recent fixes from each position source, drawn north up in metres around one reference point, with their scatter. It
 * only reads fixes the app already has: it asks for no permission and restarts nothing. Scatter says how steady a source
 * is while you stand still, not which source is right, and the reference is the point you chose, not the truth.
 */
@Composable
fun PositionCheck(reference: PositionScatter.Point?, referenceLabel: String, series: List<PositionSeries>, nowMs: Long) {
    var selected by remember { mutableStateOf(0) }
    var window by remember { mutableStateOf(1) }
    val windows = listOf(10, 30, 60)
    val light = MaterialTheme.colorScheme.background.luminance() > .5f
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val warn = if (light) Color(0xFF8A5A00) else Color(0xffffc16a)
    Column(Modifier.fillMaxWidth().testTag("position"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("POSITION CHECK", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = muted)
        if (reference == null) {
            Text("Waiting for a first fix to use as the reference. Nothing is turned on or asked for here; pick a source above.",
                fontSize = 13.sp, color = muted, modifier = Modifier.testTag("pos.waiting"))
            return@Column
        }
        val traces = remember(reference, series, nowMs, window) {
            series.map { PositionScatter.scatter(reference, it.samples, nowMs, windows[window]) }
        }
        val extent = traces.flatMap { it.fixes }.maxOfOrNull { it.radius } ?: 0.0
        val step = PositionScatter.ringStep(maxOf(extent, traces.getOrNull(selected)?.accuracyM ?: 0.0).coerceAtMost(5_000.0))
        Canvas(Modifier.fillMaxWidth().aspectRatio(1.3f).testTag("pos.plot").semantics {
            contentDescription = "Recent fixes around the reference, north up, rings every ${step.m1()} metres"
        }) { drawScatter(traces, selected, step) }
        Text("North up · rings every ${step.m1()} m · centre: $referenceLabel", fontSize = 11.sp, color = muted, modifier = Modifier.testTag("pos.rings"))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            series.forEachIndexed { i, s ->
                FilterChip(selected == i, { selected = i }, { Text(s.label) }, Modifier.heightIn(min = Dimens.touch).testTag("pos.source.$i"),
                    enabled = s.available)
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            windows.forEachIndexed { i, w ->
                FilterChip(window == i, { window = i }, { Text("Last $w s") }, Modifier.heightIn(min = Dimens.touch).testTag("pos.window.$w"))
            }
        }
        val s = series.getOrNull(selected); val t = traces.getOrNull(selected)
        val lines = buildList {
            when {
                s == null || t == null -> add("No source to show.")
                !s.available -> add("${s.label}: ${s.note ?: "not available"}")
                t.ageMs == null -> add("${s.label}: no fix in the last ${windows[window]} s" + (s.note?.let { " · $it" } ?: ""))
                else -> {
                    add("${s.label}: newest fix ${t.ageMs / 1000} s old · ${t.offsetM!!.m1()} m from the centre")
                    add("Reported accuracy " + (t.accuracyM?.let { "±${it.m1()} m" } ?: "unknown (the source didn't say)"))
                }
            }
        }
        lines.forEach { Text(it, fontSize = 13.sp, modifier = Modifier.testTag("pos.selected")) }
        if (s != null && t != null && t.ageMs != null && t.ageMs > STALE_MS)
            Text("The newest fix is over ${STALE_MS / 1000} s old, so this source may have gone quiet.", fontSize = 12.sp, color = warn,
                modifier = Modifier.testTag("pos.stale"))
        if (t?.looksLikeMovement == true)
            Text("These fixes are spread over ${t.spreadM!!.m1()} m, which looks like movement. Scatter only means something standing still.",
                fontSize = 12.sp, color = warn, modifier = Modifier.testTag("pos.moving"))
        series.forEachIndexed { i, ss ->
            val tt = traces[i]
            Text("${ss.label} · ${tt.fixes.size} fix${if (tt.fixes.size == 1) "" else "es"} · scatter " +
                (tt.rms?.let { "${it.m1()} m RMS" } ?: "needs two or more fixes"),
                fontSize = 12.sp, color = if (ss.available) Color.Unspecified else muted, modifier = Modifier.testTag("pos.row.$i"))
        }
        Text("Scatter shows how steady a source is while you stand still, measured from its own centre. It doesn't say which " +
            "source is right. Check the reference before you change position source.", fontSize = 11.sp, color = muted)
    }
}
