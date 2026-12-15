package meshsurvey.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** How long the Field Edition start-up sequence runs before it fades into the app. */
private const val INTRO_MS = 2400

/**
 * Field Edition start-up: the SVL mark draws itself inside a radar sweep, the wordmark is scanned in, a few boot lines report
 * and a segmented bar fills, then it fades away. About two and a half seconds; a tap skips it. [frozenAt] (0..1) draws one
 * still frame for screen renders.
 */
@Composable
fun StartupIntro(version: String, frozenAt: Float? = null, onDone: () -> Unit) {
    val t = remember { Animatable(frozenAt ?: 0f) }
    LaunchedEffect(frozenAt) {
        if (frozenAt != null) return@LaunchedEffect
        t.animateTo(1f, tween(INTRO_MS, easing = LinearEasing))
        onDone()
    }
    val p = t.value
    val rx = Field.style?.rx ?: MaterialTheme.colorScheme.primary
    val tx = Field.style?.tx ?: MaterialTheme.colorScheme.secondary
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = Pal.muted
    // fade out over the last 12 %
    val fade = if (p > 0.88f) 1f - (p - 0.88f) / 0.12f else 1f
    Box(Modifier.fillMaxSize().alpha(fade).fieldBackdrop().background(Color.Black.copy(alpha = 0.55f))
        .clickable(remember { MutableInteractionSource() }, indication = null) { onDone() }, contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 420.dp).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Box(Modifier.size(176.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(176.dp)) {
                    val c = center; val r = size.minDimension / 2
                    // range rings and a sweeping beam
                    for (k in 1..3) drawCircle(rx.copy(alpha = 0.10f + 0.05f * k), r * k / 3f, c, style = Stroke(1.dp.toPx()))
                    for (i in 0 until 72) {
                        val a = Math.toRadians(i * 5.0)
                        val r1 = r - (if (i % 6 == 0) 9.dp.toPx() else 4.dp.toPx())
                        drawLine(rx.copy(alpha = 0.35f), Offset(c.x + r1 * kotlin.math.cos(a).toFloat(), c.y + r1 * kotlin.math.sin(a).toFloat()),
                            Offset(c.x + r * kotlin.math.cos(a).toFloat(), c.y + r * kotlin.math.sin(a).toFloat()), 1.dp.toPx())
                    }
                    val sweep = p * 540f - 90f
                    drawArc(Brush.sweepGradient(listOf(Color.Transparent, rx.copy(alpha = 0.0f), rx.copy(alpha = 0.35f)), c),
                        sweep - 60f, 60f, true, Offset(c.x - r, c.y - r), Size(r * 2, r * 2))
                    // a blip each time the beam passes the mark's peak
                    val pulse = ((p * 3f) % 1f)
                    drawCircle(tx.copy(alpha = (1f - pulse) * 0.5f), r * 0.35f + pulse * r * 0.6f, c, style = Stroke(1.5.dp.toPx()))
                }
                Canvas(Modifier.size(92.dp)) { drawSvlMark(ink, rx, ((p - 0.05f) / 0.40f).coerceIn(0f, 1f)) }
            }
            // wordmark, scanned in left to right
            val wp = ((p - 0.30f) / 0.25f).coerceIn(0f, 1f)
            Box {
                Text(buildAnnotatedString { append("MESH"); withStyle(SpanStyle(color = rx)) { append("SURVEY") } },
                    fontFamily = HeadingFamily, fontWeight = FontWeight.Bold, fontSize = 40.sp, letterSpacing = 3.sp, color = ink,
                    modifier = Modifier.alpha(wp))
            }
            Text("SUPREME VERMIN LABS", fontFamily = MonoFamily, fontSize = 11.sp, letterSpacing = 4.sp, color = muted,
                modifier = Modifier.alpha(((p - 0.45f) / 0.15f).coerceIn(0f, 1f)))
            Text("FIELD EDITION", style = Condensed, fontSize = 15.sp, letterSpacing = 3.sp, color = tx,
                modifier = Modifier.alpha(((p - 0.5f) / 0.15f).coerceIn(0f, 1f)))
            // boot lines
            val lines = listOf("RF CORE" to "OK", "MESH STACK" to "OK", "POSITION" to "STANDBY", "BUILD" to version.uppercase())
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                lines.forEachIndexed { i, (k, v) ->
                    val lp = ((p - 0.42f - i * 0.08f) / 0.06f).coerceIn(0f, 1f)
                    Row(Modifier.fillMaxWidth().alpha(lp)) {
                        Text(k, fontFamily = MonoFamily, fontSize = 11.sp, color = muted, modifier = Modifier.weight(1f))
                        Text(v, fontFamily = MonoFamily, fontSize = 11.sp, color = if (v == "OK") Pal.ok else if (v == "STANDBY") Pal.warn else ink, maxLines = 1)
                    }
                }
            }
            // segmented load bar
            Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                val n = 24; val gap = 3.dp.toPx(); val w = (size.width - gap * (n - 1)) / n
                val lit = (((p - 0.1f) / 0.75f).coerceIn(0f, 1f) * n)
                for (i in 0 until n) {
                    val on = i < lit
                    drawRect(if (on) rx else rx.copy(alpha = 0.12f), Offset(i * (w + gap), 0f), Size(w, size.height))
                }
            }
            Text("TAP TO SKIP", fontFamily = MonoFamily, fontSize = 9.sp, letterSpacing = 2.sp, color = muted.copy(alpha = 0.6f))
        }
    }
}
