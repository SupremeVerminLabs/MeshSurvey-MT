package meshsurvey.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

/** A coloured band on a gauge's scale, from [from] to [to] in the gauge's own units. */
class GaugeZone(val from: Float, val to: Float, val color: Color)

/**
 * A round instrument in the style of panel meters: a recessed dial, a 270° scale with major and minor ticks and coloured
 * zones, a needle that swings to the value, and the value itself in mono figures at the centre. A null value parks the
 * needle at the bottom of the scale and shows "--".
 */
@Composable
fun InstrumentGauge(
    label: String, value: Float?, min: Float, max: Float, text: String?, unit: String,
    zones: List<GaugeZone> = emptyList(), modifier: Modifier = Modifier, majors: Int = 5,
) {
    val accent = Field.style?.rx ?: MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outline
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = Pal.muted
    val inset = Field.style?.inset ?: Color.Black.copy(alpha = 0.3f)
    val frac = value?.let { ((it - min) / (max - min)).coerceIn(0f, 1f) } ?: 0f
    val needle by animateFloatAsState(frac, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessVeryLow))
    val zoneColor = value?.let { v -> zones.firstOrNull { v >= it.from && v <= it.to }?.color } ?: accent
    Column(modifier.semantics { contentDescription = "$label: " + (text?.let { "$it $unit" } ?: "no reading") },
        horizontalAlignment = Alignment.CenterHorizontally) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                drawDial(needle, min, max, zones, majors, accent, if (value == null) muted else zoneColor, outline, inset, value != null)
            }
            val dialW = maxWidth
            // the reading sits in the open part of the dial below the hub, so the needle never crosses it
            Column(horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.align(Alignment.Center).offset(y = dialW * 0.27f)) {
                Text(text ?: "--", fontFamily = MonoFamily, fontWeight = FontWeight.SemiBold, fontSize = (dialW.value * 0.115f).coerceIn(14f, 24f).sp,
                    color = if (value == null) muted else ink, maxLines = 1)
                Text(unit, fontFamily = MonoFamily, fontSize = 10.sp, color = muted, maxLines = 1)
            }
        }
        Text(label.uppercase(), style = Condensed, fontSize = 13.sp, letterSpacing = 1.2.sp, color = muted, maxLines = 1)
    }
}

private fun DrawScope.drawDial(
    t: Float, min: Float, max: Float, zones: List<GaugeZone>, majors: Int,
    accent: Color, needleColor: Color, outline: Color, inset: Color, live: Boolean,
) {
    val r = size.minDimension / 2
    val c = center
    // bezel and recessed face
    drawCircle(Brush.verticalGradient(listOf(outline.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.6f))), r, c)
    drawCircle(Brush.radialGradient(listOf(inset, lerpBlack(inset, 0.55f)), c, r * 0.95f), r * 0.93f, c)
    drawCircle(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent), startY = c.y - r, endY = c.y - r * 0.6f), r * 0.93f, c)
    val start = 135f; val sweep = 270f
    val scaleR = r * 0.78f
    val tl = Offset(c.x - scaleR, c.y - scaleR); val s = Size(scaleR * 2, scaleR * 2)
    val bandW = r * 0.07f
    // the track, then each zone on it
    drawArc(Color.White.copy(alpha = 0.07f), start, sweep, false, tl, s, style = Stroke(bandW))
    for (z in zones) {
        val a = ((z.from.coerceIn(min, max) - min) / (max - min)); val b = ((z.to.coerceIn(min, max) - min) / (max - min))
        if (b > a) drawArc(z.color.copy(alpha = 0.55f), start + sweep * a, sweep * (b - a), false, tl, s, style = Stroke(bandW))
    }
    // lit part of the scale up to the needle
    if (live) drawArc(needleColor.copy(alpha = 0.85f), start, sweep * t, false, Offset(c.x - scaleR * 0.9f, c.y - scaleR * 0.9f),
        Size(scaleR * 1.8f, scaleR * 1.8f), style = Stroke(r * 0.025f, cap = StrokeCap.Butt))
    // ticks
    val minors = majors * 5
    for (i in 0..minors) {
        val f = i / minors.toFloat()
        val ang = Math.toRadians((start + sweep * f).toDouble())
        val major = i % 5 == 0
        val r0 = r * (if (major) 0.84f else 0.86f); val r1 = r * 0.92f
        drawLine(Color.White.copy(alpha = if (major) 0.75f else 0.3f),
            Offset(c.x + r0 * cos(ang).toFloat(), c.y + r0 * sin(ang).toFloat()),
            Offset(c.x + r1 * cos(ang).toFloat(), c.y + r1 * sin(ang).toFloat()), strokeWidth = if (major) 2f else 1f)
    }
    // needle: a tapered blade from the hub, with a faint glow
    val ang = Math.toRadians((start + sweep * t).toDouble())
    val dir = Offset(cos(ang).toFloat(), sin(ang).toFloat()); val nrm = Offset(-dir.y, dir.x)
    val tip = c + dir * (r * 0.8f); val back = c - dir * (r * 0.12f)
    val blade = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(c.x + nrm.x * r * 0.035f, c.y + nrm.y * r * 0.035f)
        lineTo(back.x, back.y)
        lineTo(c.x - nrm.x * r * 0.035f, c.y - nrm.y * r * 0.035f)
        close()
    }
    if (live) drawLine(needleColor.copy(alpha = 0.25f), c, tip, strokeWidth = r * 0.08f, cap = StrokeCap.Round)
    drawPath(blade, if (live) needleColor else needleColor.copy(alpha = 0.5f))
    drawCircle(Color.Black.copy(alpha = 0.8f), r * 0.075f, c)
    drawCircle(accent.copy(alpha = 0.9f), r * 0.045f, c)
}

private fun lerpBlack(c: Color, f: Float) = Color(c.red * (1 - f), c.green * (1 - f), c.blue * (1 - f), c.alpha)

/**
 * A strip of bars: packets heard in each slice of time, newest on the right. [counts] oldest first.
 */
@Composable
fun ActivityBars(counts: List<Int>, color: Color, modifier: Modifier = Modifier) {
    val inset = Field.style?.inset ?: Color.Black.copy(alpha = 0.3f)
    val top = (counts.maxOrNull() ?: 0).coerceAtLeast(1)
    Canvas(modifier) {
        drawRect(inset)
        if (counts.isEmpty()) return@Canvas
        val w = size.width / counts.size
        for (y in 1..3) drawLine(color.copy(alpha = 0.08f), Offset(0f, size.height * y / 4), Offset(size.width, size.height * y / 4), strokeWidth = 1f)
        counts.forEachIndexed { i, n ->
            if (n == 0) return@forEachIndexed
            val h = (size.height - 4f) * n / top
            val newest = i == counts.lastIndex
            drawRect(color.copy(alpha = if (newest) 1f else 0.7f), Offset(i * w + 1f, size.height - h), Size(w - 2f, h))
        }
    }
}
