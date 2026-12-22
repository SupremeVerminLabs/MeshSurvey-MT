package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.toolkit.BearingSweep
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * The bearing sweep rose (Astra 08, concept 05): 24 spokes of 15°, north up. Each sampled bin is a wedge out to its median SNR
 * (−20 dB at the centre, +10 dB at the rim); unsampled bins stay empty. [first] draws a kept first pass as an outline. Tap a
 * spoke to point the next noting at that heading.
 */
@Composable
fun BearingSweepRose(bins: List<BearingSweep.Bin>, first: List<BearingSweep.Bin>?, picked: Int?, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val tm = rememberTextMeasurer()
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = Color(0xFF2E9E7E)
    val pass1 = Color(0xFF3B7BD1)
    val pick by rememberUpdatedState(onPick)
    val peak = BearingSweep.peak(bins)
    Canvas(modifier.fillMaxWidth().widthIn(max = 420.dp).aspectRatio(1f).testTag("aim.rose").pointerInput(Unit) {
        detectTapGestures { o ->
            val dx = o.x - size.width / 2f; val dy = o.y - size.height / 2f
            val deg = (atan2(dx.toDouble(), -dy.toDouble()) * 180 / PI + 360) % 360
            pick(BearingSweep.binOf(deg))
        }
    }) {
        val c = Offset(size.width / 2, size.height / 2); val r = size.minDimension * .40f
        fun radius(snr: Double) = (r * ((snr + 20) / 30).coerceIn(.06, 1.0)).toFloat()
        fun at(deg: Double, rr: Float) = c + Offset((rr * sin(deg * PI / 180)).toFloat(), (-rr * cos(deg * PI / 180)).toFloat())
        fun wedge(i: Int, rr: Float) = Path().apply {
            val a0 = i * 15.0 - 7.5; val a1 = i * 15.0 + 7.5
            moveTo(c.x, c.y); for (k in 0..6) { val p = at(a0 + (a1 - a0) * k / 6, rr); lineTo(p.x, p.y) }; close()
        }
        listOf(-10.0, 0.0, 10.0).forEach { s -> drawCircle(muted.copy(alpha = .35f), radius(s), c, style = Stroke(1f)) }
        for (i in 0 until BearingSweep.BINS) drawLine(muted.copy(alpha = .25f), c, at(i * 15.0, r), 1f)
        for (b in bins) {
            val v = b.medianSnr ?: continue
            val enough = b.count >= meshsurvey.core.toolkit.AntennaAim.MIN_SURE
            drawPath(wedge(b.index, radius(v)), (if (b == peak) accent else accent.copy(alpha = if (enough) .55f else .25f)))
        }
        first?.forEach { b -> b.medianSnr?.let { drawPath(wedge(b.index, radius(it)), pass1, style = Stroke(2.5f)) } }
        picked?.let { drawPath(wedge(it, r), ink, style = Stroke(2f)) }
        for (d in 0 until 360 step 90) {
            val l = tm.measure(listOf("N", "E", "S", "W")[d / 90], TextStyle(color = if (d == 0) accent else muted, fontSize = 13.sp, fontWeight = FontWeight.Bold))
            val p = at(d.toDouble(), r + 16.dp.toPx())
            drawText(l, topLeft = p - Offset(l.size.width / 2f, l.size.height / 2f))
        }
    }
}
