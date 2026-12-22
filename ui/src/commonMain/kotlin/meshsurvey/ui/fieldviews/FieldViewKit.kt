package meshsurvey.ui.fieldviews

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The shared look of the Astra 08 field views built here (Clearance Lab, Skyline Check, Solar Window): the Engineering
 * treatment's dark surface and accents, a header, the big readout, option rows and a legend that says in words what each
 * mark means (a dashed line alone never explains evidence).
 */
internal object FvInk {
    val bg = Color(0xFF0E1D29); val panel = Color(0xFF112434); val line = Color(0xFF29455A)
    val text = Color(0xFFF0FBFF); val dim = Color(0xFF9FB6C4)
    val sel = Color(0xFF71F3CD); val cmp = Color(0xFF72BDFF); val review = Color(0xFFFFBC70); val alt = Color(0xFFC0A5FF)
    val terrain = Color(0xFF2F6B66); val terrainTop = Color(0xFF8FC9BE); val sun = Color(0xFFFFBC70); val bad = Color(0xFFFF7A7A)
}

/** Title block: the screen path in small capitals, the view name, and a Done button. */
@Composable
internal fun FvHeader(kicker: String, title: String, tag: String, onClose: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(kicker.uppercase(), color = FvInk.sel, fontSize = 12.sp, letterSpacing = 1.sp)
            Text(title, color = FvInk.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        if (onClose != null) FvPill("DONE", false, "$tag.done", onClose)
    }
}

/** The right-hand readout: a kicker, the big figure, what it is, and one or two plain sentences. */
@Composable
internal fun FvReadout(kicker: String, value: String, label: String, body: String, tag: String, valueColor: Color = FvInk.sel) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(FvInk.panel).padding(16.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(kicker.uppercase(), color = FvInk.review, fontSize = 11.sp, letterSpacing = 1.sp)
        Text(value, color = valueColor, fontSize = 40.sp, fontWeight = FontWeight.Bold)
        Text(label, color = FvInk.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(body, color = FvInk.dim, fontSize = 14.sp)
    }
}

/** One selectable state row (a radio button in words). 48 dp tall at least. */
@Composable
internal fun FvOption(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape)
        .border(if (selected) 2.dp else 1.dp, if (selected) FvInk.sel else FvInk.line, shape)
        .background(if (selected) FvInk.sel.copy(alpha = .14f) else FvInk.panel)
        .semantics { role = Role.RadioButton; this.selected = selected }
        .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(14.dp)) {
            drawCircle(FvInk.text, size.minDimension / 2, style = Stroke(1.5.dp.toPx()))
            if (selected) drawCircle(FvInk.sel, size.minDimension / 4)
        }
        Spacer(Modifier.width(10.dp))
        Text(label, color = if (selected) FvInk.sel else FvInk.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun FvPill(text: String, on: Boolean, tag: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.heightIn(min = 44.dp).clip(shape).border(1.dp, if (on) FvInk.sel else FvInk.text.copy(alpha = .7f), shape)
        .background(if (on) FvInk.sel.copy(alpha = .14f) else Color.Transparent).clickable(onClick = onClick).testTag(tag)
        .padding(horizontal = 14.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, color = FvInk.text, fontSize = 14.sp, letterSpacing = 1.sp)
    }
}

/** How a legend swatch is drawn: a filled square, a solid line, a dashed line, or a dotted line. */
internal enum class Swatch { FILL, LINE, DASH, DOT }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FvLegend(items: List<Triple<Color, Swatch, String>>, tag: String) {
    FlowRow(Modifier.fillMaxWidth().testTag(tag), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { (c, s, label) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(width = 18.dp, height = 10.dp)) {
                    when (s) {
                        Swatch.FILL -> drawRect(c, Offset(4.dp.toPx(), 0f), Size(size.height, size.height))
                        Swatch.LINE -> drawLine(c, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.5f)
                        Swatch.DASH -> drawLine(c, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.5f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 3f)))
                        Swatch.DOT -> drawLine(c, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.5f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 3f)))
                    }
                }
                Spacer(Modifier.width(6.dp))
                Text(label, color = FvInk.dim, fontSize = 12.sp)
            }
        }
    }
}

/** A label in a dark rounded box, centred on [centre] and kept inside the canvas. */
internal fun DrawScope.fvTag(tm: TextMeasurer, text: String, centre: Offset, c: Color, fontSize: Int = 12) {
    val l = tm.measure(text, TextStyle(color = FvInk.text, fontSize = fontSize.sp, letterSpacing = .6.sp))
    val pad = 7.dp.toPx()
    val w = l.size.width + 2 * pad; val h = l.size.height + 1.4f * pad
    val x = (centre.x - w / 2).coerceIn(2f, (size.width - w - 2f).coerceAtLeast(2f))
    val y = (centre.y - h / 2).coerceIn(2f, (size.height - h - 2f).coerceAtLeast(2f))
    drawRoundRect(Color(0xE60B1620), Offset(x, y), Size(w, h), CornerRadius(6.dp.toPx()))
    drawRoundRect(c, Offset(x, y), Size(w, h), CornerRadius(6.dp.toPx()), style = Stroke(1.5f))
    drawText(l, topLeft = Offset(x + pad, y + pad * .7f))
}

/** A faint engineering grid behind a chart. */
internal fun DrawScope.fvGrid(step: Float) {
    var x = 0f
    while (x < size.width) { drawLine(FvInk.line.copy(alpha = .35f), Offset(x, 0f), Offset(x, size.height), 1f); x += step }
    var y = 0f
    while (y < size.height) { drawLine(FvInk.line.copy(alpha = .35f), Offset(0f, y), Offset(size.width, y), 1f); y += step }
}

/** "−2.0", "+0.7" with a true minus sign. */
internal fun fvSigned(v: Double, decimals: Int = 1): String {
    val scale = when (decimals) { 0 -> 1.0; 1 -> 10.0; else -> 100.0 }
    val r = kotlin.math.round(v * scale) / scale
    val body = if (decimals == 0) kotlin.math.abs(r).toLong().toString() else kotlin.math.abs(r).toString()
    return (if (r > 0) "+" else if (r < 0) "−" else "") + body
}
