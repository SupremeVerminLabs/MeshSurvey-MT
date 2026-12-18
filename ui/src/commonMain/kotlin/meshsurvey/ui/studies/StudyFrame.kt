package meshsurvey.ui.studies

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.ui.Dimens
import meshsurvey.ui.MonoFamily

/** The studies' own colours: they draw on a dark panel in every theme, so the meanings stay the same everywhere. */
object StudyInk {
    val ink = Color(0xFF0B1820)
    val panel = Color(0xFF10222C)
    val grid = Color(0x337EAFBE)
    val cream = Color(0xFFEAF2EE)
    val muted = Color(0xFF8FA6AE)
    val teal = Color(0xFF4FD1C5)
    val lime = Color(0xFFB8E986)
    val amber = Color(0xFFFFB454)
    val red = Color(0xFFFF6B5E)
    val blue = Color(0xFF64B9FF)
    val pink = Color(0xFFFF7EB6)
}

/** One figure under a study: a label, a value, an optional unit and colour. */
class StudyStat(val label: String, val value: String, val unit: String = "", val tone: Color? = null)

/** How long one loop of a study takes, and whether a study starts moving by itself. */
object StudyTiming {
    const val LOOP_MS = 9_000L
}

/**
 * The frame every moving study shares: a title, a dark drawing, Play / Pause, a slider to move through it by hand, the figures
 * and a note. With [still] (the system asks for less motion) it does not start by itself; the slider still works. The drawing
 * only reads [u], 0 to 1 through the loop; nothing here changes data.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StudyFrame(
    kicker: String, title: String, still: Boolean, stats: List<StudyStat>, tag: String, description: String,
    modifier: Modifier = Modifier, height: Dp = 220.dp, loopMs: Long = StudyTiming.LOOP_MS, note: String? = null,
    startAt: Float = 0f, scrub: Boolean = true,
    draw: DrawScope.(u: Float, tm: TextMeasurer) -> Unit,
) {
    var playing by remember(still) { mutableStateOf(!still) }
    var u by remember { mutableFloatStateOf(startAt) }
    LaunchedEffect(playing, loopMs) {
        if (!playing) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) withFrameNanos { n ->
            u = ((u + (n - last) / 1e6f / loopMs) % 1f + 1f) % 1f
            last = n
        }
    }
    val tm = rememberTextMeasurer()
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(StudyInk.ink).padding(10.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(kicker.uppercase(), fontSize = 11.sp, color = StudyInk.muted, fontFamily = MonoFamily, letterSpacing = 1.sp)
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = StudyInk.cream)
            }
            TextButton(onClick = { playing = !playing }, modifier = Modifier.heightIn(min = Dimens.touch).testTag("$tag.play")) {
                Text(if (playing) "Pause" else "Play", color = StudyInk.lime)
            }
        }
        Canvas(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(6.dp)).background(StudyInk.panel)
            .semantics { contentDescription = description }.testTag("$tag.canvas")) { draw(u, tm) }
        if (scrub) Slider(value = u, onValueChange = { playing = false; u = it }, modifier = Modifier.fillMaxWidth().testTag("$tag.scrub"),
            colors = SliderDefaults.colors(thumbColor = StudyInk.lime, activeTrackColor = StudyInk.teal, inactiveTrackColor = StudyInk.grid))
        if (stats.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            stats.forEach { s ->
                Column(Modifier.widthIn(min = 70.dp)) {
                    Text(s.label.uppercase(), fontSize = 10.sp, color = StudyInk.muted, fontFamily = MonoFamily)
                    Text(s.value + if (s.unit.isNotEmpty()) " ${s.unit}" else "", fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        color = s.tone ?: StudyInk.cream, fontFamily = MonoFamily)
                }
            }
        }
        note?.let { Text(it, fontSize = 12.sp, color = StudyInk.muted) }
    }
}

/** Text inside a study drawing. [align] -1 left, 0 centre, 1 right of [x]; [y] is the text's middle. */
fun DrawScope.studyText(tm: TextMeasurer, s: String, x: Float, y: Float, size: Float = 11f, color: Color = StudyInk.cream,
                        align: Int = -1, bold: Boolean = false, mono: Boolean = true, bg: Color? = null) {
    val style = TextStyle(fontSize = size.sp, color = color, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        fontFamily = if (mono) MonoFamily else null)
    val l = tm.measure(s, style)
    val w = l.size.width.toFloat(); val h = l.size.height.toFloat()
    val left = when (align) { 0 -> x - w / 2; 1 -> x - w; else -> x }
    if (bg != null) drawRect(bg, Offset(left - 4, y - h / 2 - 2), androidx.compose.ui.geometry.Size(w + 8, h + 4))
    drawText(l, topLeft = Offset(left, y - h / 2))
}

internal fun smooth(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
