package meshsurvey.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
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
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import meshsurvey.core.analysis.DualPoint
import meshsurvey.core.analysis.PairClass
import meshsurvey.core.toolkit.CompareDemo
import meshsurvey.core.toolkit.CompareFeed
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/**
 * Field Edition Compare console: two rugged radios with three antennas each, incoming waves when a radio hears a packet,
 * outgoing waves when this app sends from it, a reception meter per radio, and a live comparison panel (lead gauge, signal
 * edge, a scope of both radios' SNR and a strip of the latest packets). The equipment stays dark in every theme.
 */
object Rugged {
    val frame = Color(0xFF12161A)
    val panel = Color(0xFF1B2025)
    val edge = Color(0xFF3A434C)
    val stencil = Color(0xFFC9D2C2)
    val dim = Color(0xFF8A959E)
    val lcd = Color(0xFF0B190D)
    val lcdText = Color(0xFF9CFF6E)
    val bodyTop = Color(0xFF3D454D)
    val bodyBottom = Color(0xFF22282D)
    val rubber = Color(0xFF0E1114)
    val metal = Color(0xFF5B656E)
    val segOff = Color(0xFF262C31)
    val red = Color(0xFFE5533D)
    val amber = Color(0xFFFFB020)
    val green = Color(0xFF3CC47C)
    val mono = FontFamily.Monospace
}

/** What one radio shows on the console. */
class RadioFace(
    val tag: String, val name: String, val model: String?, val color: Color,
    /** Latest packet this radio heard (any packet, not only counted ones). */
    val snr: Double?, val rssi: Int?,
    /** Reception bars 0..10. */
    val level: Int,
    val linkOk: Boolean,
    val score: Int?, val alone: Int?, val missed: Int?, val heard: Int?, val sent: Int,
    val lastMs: Long?,
)

@Composable
private fun Stencil(text: String, color: Color = Rugged.stencil, size: Int = 11, bold: Boolean = true, modifier: Modifier = Modifier) =
    Text(text, color = color, fontSize = size.sp, fontFamily = Rugged.mono, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        letterSpacing = 1.2.sp, maxLines = 1, modifier = modifier)

/**
 * The whole console. [rxKeyA]/[rxKeyB] change when a radio hears a packet (a wave comes in), [txKeyA]/[txKeyB] when this
 * app sends from it (a wave goes out). [nowMs] and [startMs] are on the same clock as the feed's packet times.
 */
@Composable
fun CompareConsole(
    a: RadioFace, b: RadioFace, live: CompareFeed.Live?, nowMs: Long, startMs: Long,
    rxKeyA: Any?, rxKeyB: Any?, txKeyA: Any?, txKeyB: Any?,
    running: Boolean, demo: Boolean, modifier: Modifier = Modifier,
) {
    val idle = rememberInfiniteTransition()
    val blink by idle.animateFloat(0.25f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse))
    Column(modifier.fillMaxWidth().background(Rugged.frame, RoundedCornerShape(8.dp)).border(1.dp, Rugged.edge, RoundedCornerShape(8.dp))
        .padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // header bar: recording lamp, title, run clock, demo badge
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Canvas(Modifier.size(10.dp)) {
                val c = if (running) Rugged.red else Rugged.dim
                drawCircle(c.copy(alpha = if (running) 0.35f * blink else 0.2f), size.minDimension)
                drawCircle(c.copy(alpha = if (running) blink else 0.6f), size.minDimension / 2)
            }
            Stencil(if (running) "LINK COMPARE · LIVE" else "LINK COMPARE · STOPPED", size = 12)
            Spacer(Modifier.weight(1f))
            if (demo) Box(Modifier.background(Rugged.amber, RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 1.dp)) {
                Stencil("DEMO", color = Color.Black, size = 10)
            }
            Stencil("T+" + clock(nowMs - startMs), color = Rugged.lcdText, size = 12)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 760.dp
            if (wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RadioUnit(a, rxKeyA, txKeyA, nowMs, Modifier.width(250.dp))
                ComparePanel(live, a, b, Modifier.weight(1f))
                RadioUnit(b, rxKeyB, txKeyB, nowMs, Modifier.width(250.dp))
            } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RadioUnit(a, rxKeyA, txKeyA, nowMs, Modifier.weight(1f).widthIn(max = 280.dp))
                    RadioUnit(b, rxKeyB, txKeyB, nowMs, Modifier.weight(1f).widthIn(max = 280.dp))
                }
                ComparePanel(live, a, b, Modifier.fillMaxWidth())
            }
        }
    }
}

private fun clock(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000)
    val h = s / 3600; val m = (s / 60) % 60; val sec = s % 60
    fun two(v: Long) = v.toString().padStart(2, '0')
    return if (h > 0) "$h:${two(m)}:${two(sec)}" else "${two(m)}:${two(sec)}"
}

private fun signedDb(v: Double): String {
    val r = (v * 10).roundToInt() / 10.0
    return (if (r > 0) "+" else "") + r.toString()
}

/** One radio: the drawing with its waves and meter, and its numbers underneath. */
@Composable
private fun RadioUnit(f: RadioFace, rxKey: Any?, txKey: Any?, nowMs: Long, modifier: Modifier) {
    val rx = remember { Animatable(1f) }
    val tx = remember { Animatable(1f) }
    val firstRx = remember { mutableStateOf(rxKey) }
    val firstTx = remember { mutableStateOf(txKey) }
    LaunchedEffect(rxKey) { if (rxKey != firstRx.value) { rx.snapTo(0f); rx.animateTo(1f, tween(1300, easing = LinearEasing)) } }
    LaunchedEffect(txKey) { if (txKey != firstTx.value) { tx.snapTo(0f); tx.animateTo(1f, tween(1500, easing = LinearEasing)) } }
    val idle = rememberInfiniteTransition()
    val sweep by idle.animateFloat(0f, 1f, infiniteRepeatable(tween(2800, easing = LinearEasing)))
    val blink by idle.animateFloat(0f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse))
    val tm = rememberTextMeasurer()
    val desc = "Radio ${f.tag}, ${f.name}: reception ${f.level} of 10" + (f.snr?.let { ", last SNR ${signedDb(it)} dB" } ?: "") +
        (f.score?.let { ", score $it" } ?: "")
    Column(modifier.background(Rugged.panel, RoundedCornerShape(6.dp)).border(1.dp, Rugged.edge, RoundedCornerShape(6.dp)).padding(6.dp)
        .semantics { contentDescription = desc }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.background(f.color, RoundedCornerShape(3.dp)).padding(horizontal = 5.dp)) { Stencil(f.tag, color = Color.Black, size = 12) }
            Stencil(f.name.uppercase(), size = 11, modifier = Modifier.weight(1f))
        }
        Stencil(f.model ?: "MODEL UNKNOWN", color = Rugged.dim, size = 9, bold = false)
        Canvas(Modifier.fillMaxWidth().aspectRatio(0.86f)) { drawRadio(f, rx.value, tx.value, sweep, blink, tm) }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val s = f.score
            Text(s?.let { if (it > 0) "+$it" else "$it" } ?: "–", fontSize = 28.sp, fontWeight = FontWeight.Bold, fontFamily = Rugged.mono,
                color = when { s == null || s == 0 -> Rugged.stencil; s > 0 -> Rugged.green; else -> Rugged.red })
            Stencil("SCORE", color = Rugged.dim, size = 9, modifier = Modifier.padding(bottom = 6.dp))
        }
        Stencil("ALONE ${f.alone ?: "–"} · MISSED ${f.missed ?: "–"}", color = Rugged.stencil, size = 10, bold = false)
        Stencil("HEARD ${f.heard ?: "–"} · SENT ${f.sent}", color = Rugged.dim, size = 10, bold = false)
        val ago = f.lastMs?.let { ((nowMs - it) / 1000).coerceAtLeast(0) }
        Stencil(when { !f.linkOk -> "LINK SILENT"; ago == null -> "LAST —"; else -> "LAST ${ago}s AGO" },
            color = if (!f.linkOk) Rugged.red else Rugged.dim, size = 10, bold = !f.linkOk)
    }
}

/**
 * The radio drawing. Left 84% is the radio (body, three antennas, LCD, LEDs, grille); the right strip is a ten-segment
 * reception meter. [rx] and [tx] run 0→1 after a packet is heard or sent (1 = nothing happening).
 */
private fun DrawScope.drawRadio(f: RadioFace, rx: Float, tx: Float, sweep: Float, blink: Float, tm: TextMeasurer) {
    val w = size.width; val h = size.height
    val rw = w * 0.84f
    val strength = (f.level / 10f).coerceIn(0.35f, 1f)
    val left = rw * 0.13f; val right = rw * 0.87f; val top = h * 0.44f; val bottom = h * 0.97f
    val bodyW = right - left

    // three antennas: rubber duck (left), tall whip (centre), banded blade (right)
    val duckBase = Offset(rw * 0.30f, top); val duckTip = Offset(rw * 0.24f, h * 0.22f)
    val whipBase = Offset(rw * 0.50f, top); val whipMid = Offset(rw * 0.50f, h * 0.33f); val whipTip = Offset(rw * 0.50f, h * 0.05f)
    val bladeBase = Offset(rw * 0.70f, top); val bladeTip = Offset(rw * 0.77f, h * 0.17f)
    val tips = listOf(duckTip, whipTip, bladeTip)

    // listening rings drift up from the whip while the link is up
    if (f.linkOk) for (k in 0..2) {
        val t = (sweep + k / 3f) % 1f
        val r = rw * (0.07f + 0.40f * t)
        drawArc(f.color.copy(alpha = 0.22f * (1f - t)), 200f, 140f, false, whipTip - Offset(r, r), Size(2 * r, 2 * r), style = Stroke(rw * 0.012f))
    }
    // a packet heard: arcs close in on the antennas, brighter for a stronger signal
    if (rx < 1f) for (k in 0..2) {
        val t = (rx + k * 0.17f).coerceAtMost(1f)
        if (t >= 1f) continue
        val r = rw * (0.56f * (1f - t) + 0.05f)
        val a = (strength * 3.2f * t * (1f - t)).coerceIn(0f, 1f)
        drawArc(Rugged.green.copy(alpha = a), 195f, 150f, false, whipTip - Offset(r, r), Size(2 * r, 2 * r), style = Stroke(rw * 0.03f, cap = StrokeCap.Round))
    }

    fun mast(base: Offset, tip: Offset, width: Float) {
        drawLine(Rugged.rubber, base, tip, strokeWidth = width, cap = StrokeCap.Round)
        drawLine(Color.White.copy(alpha = 0.10f), base + Offset(-width * 0.22f, 0f), tip + Offset(-width * 0.22f, 0f), strokeWidth = width * 0.18f, cap = StrokeCap.Round)
    }
    fun ferrule(at: Offset) = drawRoundRect(Rugged.metal, Offset(at.x - rw * 0.045f, at.y - h * 0.04f), Size(rw * 0.09f, h * 0.045f), CornerRadius(rw * 0.012f))
    mast(duckBase, duckTip, rw * 0.075f)
    mast(whipBase, whipMid, rw * 0.06f)
    drawLine(Color(0xFF2A3036), whipMid, whipTip, strokeWidth = rw * 0.022f, cap = StrokeCap.Round)
    drawCircle(f.color, rw * 0.026f, whipTip)
    mast(bladeBase, bladeTip, rw * 0.065f)
    for (q in listOf(0.55f, 0.68f)) {     // colour bands on the blade: which radio is which, as on real kit
        val p = bladeBase + (bladeTip - bladeBase) * q
        drawLine(f.color, p - Offset(rw * 0.035f, 0f), p + Offset(rw * 0.035f, 0f), strokeWidth = h * 0.012f)
    }
    ferrule(duckBase); ferrule(whipBase); ferrule(bladeBase)
    // knobs between the antennas
    for ((x, r) in listOf(rw * 0.40f to rw * 0.035f, rw * 0.60f to rw * 0.028f)) {
        val c = Offset(x, top - h * 0.02f)
        drawCircle(Color(0xFF2B3136), r, c); drawCircle(Rugged.metal, r, c, style = Stroke(rw * 0.008f))
        drawLine(Rugged.stencil, c, c + Offset(r * 0.5f, -r * 0.7f), strokeWidth = rw * 0.008f)
    }

    // body: rubber shell, metal face, corner bumpers, grip ribs, screws
    val corner = CornerRadius(rw * 0.05f)
    drawRoundRect(Rugged.rubber, Offset(left - rw * 0.018f, top - rw * 0.012f), Size(bodyW + rw * 0.036f, bottom - top + rw * 0.02f), corner)
    drawRoundRect(Brush.verticalGradient(listOf(Rugged.bodyTop, Rugged.bodyBottom), top, bottom), Offset(left, top), Size(bodyW, bottom - top), corner)
    val bump = Size(rw * 0.085f, h * 0.06f)
    for (p in listOf(Offset(left - rw * 0.02f, top - rw * 0.012f), Offset(right - bump.width + rw * 0.02f, top - rw * 0.012f),
        Offset(left - rw * 0.02f, bottom - bump.height + rw * 0.01f), Offset(right - bump.width + rw * 0.02f, bottom - bump.height + rw * 0.01f)))
        drawRoundRect(Rugged.rubber, p, bump, CornerRadius(rw * 0.02f))
    for (i in 0..6) {
        val y = top + (bottom - top) * (0.22f + i * 0.085f)
        drawLine(Color.Black.copy(alpha = 0.45f), Offset(left + rw * 0.012f, y), Offset(left + rw * 0.04f, y), strokeWidth = rw * 0.009f)
        drawLine(Color.Black.copy(alpha = 0.45f), Offset(right - rw * 0.04f, y), Offset(right - rw * 0.012f, y), strokeWidth = rw * 0.009f)
    }
    for (p in listOf(Offset(left + rw * 0.07f, top + h * 0.03f), Offset(right - rw * 0.07f, bottom - h * 0.03f), Offset(left + rw * 0.07f, bottom - h * 0.03f))) {
        drawCircle(Rugged.metal, rw * 0.013f, p)
        drawLine(Color.Black.copy(alpha = 0.6f), p - Offset(rw * 0.008f, 0f), p + Offset(rw * 0.008f, 0f), strokeWidth = rw * 0.004f)
    }
    // ID tag in the top-right corner of the face
    val tagTl = Offset(right - rw * 0.15f, top + h * 0.012f)
    drawRoundRect(f.color, tagTl, Size(rw * 0.1f, h * 0.045f), CornerRadius(rw * 0.01f))
    val tagStyle = TextStyle(color = Color.Black, fontFamily = Rugged.mono, fontWeight = FontWeight.Bold, fontSize = (h * 0.034f).toSp())
    val tagText = tm.measure(f.tag, tagStyle)
    drawText(tagText, topLeft = Offset(tagTl.x + (rw * 0.1f - tagText.size.width) / 2, tagTl.y + (h * 0.045f - tagText.size.height) / 2))

    // LCD with the last reading
    val lcdTl = Offset(left + rw * 0.07f, h * 0.50f); val lcdSize = Size(bodyW - rw * 0.14f, h * 0.18f)
    drawRoundRect(Color.Black, lcdTl - Offset(rw * 0.012f, rw * 0.012f), Size(lcdSize.width + rw * 0.024f, lcdSize.height + rw * 0.024f), CornerRadius(rw * 0.02f))
    drawRoundRect(Rugged.lcd, lcdTl, lcdSize, CornerRadius(rw * 0.012f))
    var y = lcdTl.y + 2f
    while (y < lcdTl.y + lcdSize.height) { drawLine(Color.Black.copy(alpha = 0.18f), Offset(lcdTl.x, y), Offset(lcdTl.x + lcdSize.width, y), strokeWidth = 1f); y += 3f }
    val glow = if (rx < 1f) 1f else 0.85f
    val lcdStyle = TextStyle(color = Rugged.lcdText.copy(alpha = glow), fontFamily = Rugged.mono, fontWeight = FontWeight.Bold, fontSize = (lcdSize.height * 0.33f).toSp())
    val l1 = tm.measure("SNR " + (f.snr?.let { signedDb(it).padStart(5) } ?: " --.-"), lcdStyle)
    val l2 = tm.measure("RSSI " + (f.rssi?.toString()?.padStart(4) ?: " ---"), lcdStyle.copy(fontSize = (lcdSize.height * 0.27f).toSp(), color = Rugged.lcdText.copy(alpha = 0.7f)))
    drawText(l1, topLeft = Offset(lcdTl.x + rw * 0.03f, lcdTl.y + lcdSize.height * 0.06f))
    drawText(l2, topLeft = Offset(lcdTl.x + rw * 0.03f, lcdTl.y + lcdSize.height * 0.54f))

    // LEDs: RX lights on a packet heard, TX on a packet sent, LNK steady (or blinking red when the link is silent)
    val ledY = h * 0.755f; val ledR = rw * 0.022f
    val labelStyle = TextStyle(color = Rugged.dim, fontFamily = Rugged.mono, fontSize = (h * 0.03f).toSp())
    listOf(
        Triple("RX", Rugged.green, if (rx < 1f) 1f - rx * 0.7f else 0.15f),
        Triple("TX", Rugged.amber, if (tx < 1f) 1f - tx * 0.7f else 0.15f),
        Triple("LNK", if (f.linkOk) f.color else Rugged.red, if (f.linkOk) 0.9f else blink),
    ).forEachIndexed { i, (label, c, on) ->
        val p = Offset(left + bodyW * (0.22f + i * 0.28f), ledY)
        drawCircle(c.copy(alpha = 0.3f * on), ledR * 2.4f, p)
        drawCircle(Color.Black, ledR * 1.25f, p)
        drawCircle(c.copy(alpha = 0.25f + 0.75f * on), ledR, p)
        val t = tm.measure(label, labelStyle)
        drawText(t, topLeft = Offset(p.x - t.size.width / 2, p.y + ledR * 1.6f))
    }
    // speaker grille
    for (row in 0..2) for (col in 0..8) {
        drawCircle(Color.Black.copy(alpha = 0.55f), rw * 0.009f, Offset(left + bodyW * (0.22f + col * 0.07f), h * (0.86f + row * 0.032f)))
    }

    // a packet sent: rings leave all three antenna tips
    if (tx < 1f) for (tip in tips) for (k in 0..1) {
        val t = tx - k * 0.25f
        if (t <= 0f) continue
        val r = rw * (0.04f + 0.38f * t)
        drawCircle(Rugged.amber.copy(alpha = (1f - t) * 0.85f), r, tip, style = Stroke(rw * 0.018f))
    }
    if (rx in 0.55f..0.999f) for (tip in tips) drawCircle(Rugged.green.copy(alpha = (1f - rx) * 2f), rw * 0.03f, tip)

    // reception meter on the right
    val mx = w * 0.88f; val mw = w * 0.1f; val mTop = h * 0.16f; val mBot = h * 0.97f
    val segH = (mBot - mTop) / 10f
    val meterLabel = tm.measure("RX", labelStyle.copy(color = Rugged.stencil))
    drawText(meterLabel, topLeft = Offset(mx + (mw - meterLabel.size.width) / 2, mTop - meterLabel.size.height - 2f))
    drawRoundRect(Color.Black, Offset(mx - 2f, mTop - 2f), Size(mw + 4f, mBot - mTop + 4f), CornerRadius(3f))
    for (i in 0 until 10) {
        val segTop = mBot - (i + 1) * segH + 1.5f
        val lit = i < f.level
        val c = when { i < 3 -> Rugged.red; i < 6 -> Rugged.amber; else -> Rugged.green }
        val alpha = if (!lit) 1f else if (rx < 1f) 1f else 0.85f
        drawRoundRect(if (lit) c.copy(alpha = alpha) else Rugged.segOff, Offset(mx, segTop), Size(mw, segH - 3f), CornerRadius(2f))
    }
}

/** Lead gauge, signal edge, SNR scope and the strip of latest packets. */
@Composable
private fun ComparePanel(live: CompareFeed.Live?, a: RadioFace, b: RadioFace, modifier: Modifier) {
    val needle = remember { Animatable(0f) }
    val target = live?.let { CompareFeed.needle(it.scoreA) } ?: 0f
    LaunchedEffect(target) { needle.animateTo(target, spring(dampingRatio = 0.45f, stiffness = 60f)) }
    val slide = remember { Animatable(0f) }
    val count = live?.total ?: 0
    LaunchedEffect(count) { slide.snapTo(1f); slide.animateTo(0f, tween(450, easing = FastOutSlowInEasing)) }
    val tm = rememberTextMeasurer()
    Column(modifier.background(Rugged.panel, RoundedCornerShape(6.dp)).border(1.dp, Rugged.edge, RoundedCornerShape(6.dp)).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Stencil("LIVE COMPARISON", size = 11)
        val lead = live?.scoreA ?: 0
        Stencil(when {
            live == null || live.total == 0 -> "WAITING FOR PACKETS"
            lead > 0 -> "${a.tag} AHEAD BY $lead"
            lead < 0 -> "${b.tag} AHEAD BY ${-lead}"
            else -> "EVEN"
        }, color = when { lead > 0 -> a.color; lead < 0 -> b.color; else -> Rugged.stencil }, size = 14)
        Canvas(Modifier.fillMaxWidth().height(44.dp).semantics { contentDescription = "Lead gauge: score of ${a.tag} is $lead" }) {
            drawGauge(needle.value, a.color, b.color, a.tag, b.tag, tm)
        }
        val edge = live?.snrEdgeDb
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stencil("SNR EDGE", color = Rugged.dim, size = 10)
            if (edge == null) Stencil("needs ${CompareFeed.MIN_MATCHED} packets heard by both", color = Rugged.dim, size = 10, bold = false)
            else {
                val who = if (edge >= 0) a else b
                Stencil("${who.tag} ${signedDb(abs(edge))} dB", color = who.color, size = 13)
                Stencil("on ${live.matched} shared", color = Rugged.dim, size = 10, bold = false)
            }
        }
        Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = "Signal scope: SNR of both radios on the latest packets" }) {
            drawScope(live?.events.orEmpty(), a.color, b.color, slide.value, tm)
        }
        Canvas(Modifier.fillMaxWidth().height(30.dp).semantics { contentDescription = "Latest packets: who heard each one" }) {
            drawTicker(live?.events.orEmpty(), a.color, b.color, slide.value)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            LegendKey(Rugged.stencil, "BOTH ${live?.both ?: 0}")
            LegendKey(a.color, "ONLY ${a.tag} ${live?.aOnly ?: 0}")
            LegendKey(b.color, "ONLY ${b.tag} ${live?.bOnly ?: 0}")
        }
    }
}

@Composable
private fun LegendKey(c: Color, text: String) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    Box(Modifier.size(8.dp).background(c, RoundedCornerShape(1.dp)))
    Stencil(text, color = Rugged.dim, size = 9, bold = false)
}

private fun DrawScope.drawGauge(v: Float, ca: Color, cb: Color, ta: String, tb: String, tm: TextMeasurer) {
    val w = size.width; val h = size.height
    val pad = w * 0.06f
    val y = h * 0.55f; val x0 = pad; val x1 = w - pad; val cx = w / 2
    drawRoundRect(Color.Black, Offset(x0, y - h * 0.16f), Size(x1 - x0, h * 0.32f), CornerRadius(h * 0.16f))
    for (i in 0..20) {
        val x = x0 + (x1 - x0) * i / 20f
        val major = i % 5 == 0
        drawLine(Rugged.dim.copy(alpha = if (major) 0.9f else 0.45f), Offset(x, y - h * (if (major) 0.42f else 0.3f)), Offset(x, y - h * 0.2f), strokeWidth = 1.5f)
    }
    val nx = cx + v * (x1 - x0) / 2
    val c = if (v >= 0) ca else cb
    drawRoundRect(c.copy(alpha = 0.85f), Offset(minOf(cx, nx), y - h * 0.11f), Size(abs(nx - cx), h * 0.22f), CornerRadius(h * 0.1f))
    drawLine(Rugged.stencil, Offset(cx, y - h * 0.24f), Offset(cx, y + h * 0.24f), strokeWidth = 2f)
    // needle
    val p = Path().apply { moveTo(nx, y - h * 0.3f); lineTo(nx - h * 0.14f, y - h * 0.5f); lineTo(nx + h * 0.14f, y - h * 0.5f); close() }
    drawPath(p, Color.White)
    drawLine(Color.White, Offset(nx, y - h * 0.3f), Offset(nx, y + h * 0.22f), strokeWidth = 2.5f)
    val st = TextStyle(fontFamily = Rugged.mono, fontWeight = FontWeight.Bold, fontSize = (h * 0.3f).toSp())
    val la = tm.measure(ta, st.copy(color = ca)); val lb = tm.measure(tb, st.copy(color = cb))
    drawText(la, topLeft = Offset((pad - la.size.width) / 2, y - la.size.height / 2))
    drawText(lb, topLeft = Offset(w - pad + (pad - lb.size.width) / 2, y - lb.size.height / 2))
}

/** Phosphor-style scope: SNR of each radio on the latest packets; a packet one radio missed drops to the floor rail. */
private fun DrawScope.drawScope(ev: List<CompareFeed.Event>, ca: Color, cb: Color, slide: Float, tm: TextMeasurer) {
    val w = size.width; val h = size.height
    drawRoundRect(Color(0xFF06100A), Offset.Zero, size, CornerRadius(6f))
    val lo = -20.0; val hi = 12.0
    fun yOf(s: Double) = (h - 6f) - ((s.coerceIn(lo, hi) - lo) / (hi - lo)).toFloat() * (h - 14f)
    val label = TextStyle(color = Rugged.dim, fontFamily = Rugged.mono, fontSize = 8.sp)
    for (db in listOf(-15, -10, -5, 0, 5, 10)) {
        val y = yOf(db.toDouble())
        drawLine(Rugged.green.copy(alpha = if (db == 0) 0.25f else 0.1f), Offset(0f, y), Offset(w, y), strokeWidth = 1f)
        if (db % 10 == 0 || db == -15) drawText(tm.measure("${if (db > 0) "+" else ""}$db", label), topLeft = Offset(3f, y - 10f))
    }
    for (i in 1..9) { val x = w * i / 10f; drawLine(Rugged.green.copy(alpha = 0.07f), Offset(x, 0f), Offset(x, h), strokeWidth = 1f) }
    if (ev.isEmpty()) return
    val n = 40
    val step = w / n
    val shift = slide * step
    fun xOf(i: Int) = w - (ev.size - 1 - i) * step - step / 2 + shift
    fun trace(c: Color, pick: (CompareFeed.Event) -> Double?) {
        val path = Path(); var started = false
        ev.forEachIndexed { i, e ->
            val s = pick(e)
            if (s == null) { started = false; return@forEachIndexed }
            val p = Offset(xOf(i), yOf(s))
            if (!started) { path.moveTo(p.x, p.y); started = true } else path.lineTo(p.x, p.y)
        }
        drawPath(path, c.copy(alpha = 0.25f), style = Stroke(6f, cap = StrokeCap.Round))
        drawPath(path, c, style = Stroke(2f, cap = StrokeCap.Round))
        ev.forEachIndexed { i, e -> pick(e)?.let { drawCircle(c, 2.6f, Offset(xOf(i), yOf(it))) } }
    }
    trace(cb) { it.snrB }
    trace(ca) { it.snrA }
    // misses: a tick on the floor rail in the colour of the radio that missed it
    ev.forEachIndexed { i, e ->
        val x = xOf(i)
        if (!e.a) drawLine(ca.copy(alpha = 0.8f), Offset(x, h - 2f), Offset(x, h - 9f), strokeWidth = 2f)
        if (!e.b) drawLine(cb.copy(alpha = 0.8f), Offset(x, h - 2f), Offset(x, h - 9f), strokeWidth = 2f)
    }
    // the newest packet glows
    val last = ev.last(); val lx = xOf(ev.size - 1)
    last.snrA?.let { drawCircle(ca.copy(alpha = 0.35f), 7f, Offset(lx, yOf(it))) }
    last.snrB?.let { drawCircle(cb.copy(alpha = 0.35f), 7f, Offset(lx, yOf(it))) }
}

/** One block per packet, newest on the right: top half lit if A heard it, bottom half if B did. */
private fun DrawScope.drawTicker(ev: List<CompareFeed.Event>, ca: Color, cb: Color, slide: Float) {
    val w = size.width; val h = size.height
    drawRoundRect(Color.Black, Offset.Zero, size, CornerRadius(4f))
    val n = 40; val step = w / n; val gap = step * 0.18f
    val shift = slide * step
    ev.forEachIndexed { i, e ->
        val x = w - (ev.size - i) * step + gap / 2 + shift
        if (x < 0) return@forEachIndexed
        val bw = step - gap; val half = (h - 6f) / 2
        drawRoundRect(if (e.a) ca else Rugged.segOff, Offset(x, 3f), Size(bw, half - 1f), CornerRadius(2f))
        drawRoundRect(if (e.b) cb else Rugged.segOff, Offset(x, 3f + half + 1f), Size(bw, half - 1f), CornerRadius(2f))
    }
}

/**
 * Compare demo: two made-up radios side by side, A on the better antenna. Nothing is sent or received. Shows what the
 * console does before a second radio is at hand.
 */
@Composable
fun CompareDemoConsole(modifier: Modifier = Modifier) {
    val demo = remember { CompareDemo(seed = 7) }
    val mark = remember { TimeSource.Monotonic.markNow() }
    val points = remember { mutableStateListOf<DualPoint>() }
    var now by remember { mutableStateOf(0L) }
    var rxA by remember { mutableStateOf(0) }; var rxB by remember { mutableStateOf(0) }
    var txA by remember { mutableStateOf(0) }; var txB by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        // open part way through a run, so there is something to read straight away
        var t = -48_000L
        while (t < 0) { points += demo.next(t); t += demo.gapMs() }
        while (true) {
            delay(250)
            now = mark.elapsedNow().inWholeMilliseconds
            if (now >= t) {
                val p = demo.next(now); points += p
                if (points.size > 5_000) points.removeAt(0)
                if (p.cls != PairClass.MOBILE_ONLY) rxA++
                if (p.cls != PairClass.REFERENCE_ONLY) rxB++
                if (demo.sendsProbe()) { if (points.size % 2 == 0) txA++ else txB++ }
                t = now + demo.gapMs()
            }
        }
    }
    val live = remember(points.size) { CompareFeed.from(points) }
    val lastA = points.lastOrNull { it.cls != PairClass.MOBILE_ONLY }
    val lastB = points.lastOrNull { it.cls != PairClass.REFERENCE_ONLY }
    val faceA = RadioFace("A", "Demo radio A", "DEMO · 5.8 dBi omni on a mast", DualColors.a, lastA?.snrA, lastA?.rssiA, live.levelA, true,
        live.scoreA, live.aOnly, live.bOnly, live.both + live.aOnly, txA, live.lastA)
    val faceB = RadioFace("B", "Demo radio B", "DEMO · stock whip", DualColors.b, lastB?.snrB, lastB?.rssiB, live.levelB, true,
        -live.scoreA, live.bOnly, live.aOnly, live.both + live.bOnly, txB, live.lastB)
    CompareConsole(faceA, faceB, live, now, -48_000L, rxA, rxB, txA, txB, running = true, demo = true, modifier = modifier)
}
