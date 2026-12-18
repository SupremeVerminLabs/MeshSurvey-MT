package meshsurvey.ui.instruments

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.fleet.FeedLine
import meshsurvey.core.plan.RfCalc
import meshsurvey.ui.Dimens
import meshsurvey.ui.MonoFamily
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt

/** The four parts of a solar install that the exploded drawing shows, top to bottom. */
enum class Part(val label: String) { PANEL("Panel"), COAX("Coax"), RADIO("Radio"), BATTERY("Battery") }

private val hwGreen = Color(0xffc6f080)
private val hwGold = Color(0xffffc16a)
private val hwCyan = Color(0xff59ecdc)
private val hwInk = Color(0xff0b1512)
private val hwFog = Color(0xffb6c7bd)
private val hwBlue = Color(0xff64b9ff)

/** Where each part's callout attaches on the 412 x 338 drawing. */
private val anchors = mapOf(Part.PANEL to Offset(146f, 63f), Part.COAX to Offset(329f, 147f), Part.RADIO to Offset(157f, 164f),
    Part.BATTERY to Offset(150f, 249f))

/**
 * An exploded view of a typical solar node, as separate vector layers: panel on top, the radio board, the battery pack, and the
 * coax running out to the antenna. It is a generic drawing, the same for every install; the selected part is lit.
 */
fun DrawScope.drawInstall(part: Part?) {
    drawRect(Brush.verticalGradient(listOf(Color(0xff16281f), hwInk)))
    val k = min(size.width / 412f, size.height / 338f)
    if (k <= 0) return
    translate(center.x - 206 * k, center.y - 169 * k) {
        scale(k, k, Offset.Zero) {
            for (i in -10..10) for (sign in listOf(1, -1))
                drawLine(hwGreen.copy(.07f), Offset(0f, 169f + i * 21), Offset(412f, 169f + i * 21 + sign * 154))
            fun p(x: Int, y: Int, z: Int) = Offset(199f + x - .72f * y, 276f + .31f * x + .43f * y - z)
            fun face(c: Color, o: Offset, q: Offset, r: Offset, s: Offset) {
                val path = Path()
                listOf(o, q, r, s).forEachIndexed { i, t -> if (i == 0) path.moveTo(t.x, t.y) else path.lineTo(t.x, t.y) }
                path.close()
                drawPath(path, c)
                drawPath(path, Color.White.copy(.22f), style = Stroke(.6f))
            }
            fun box(x: Int, y: Int, z: Int, w: Int, d: Int, h: Int, c: Color) {
                val a = x + w; val b = y + d; val t = z + h
                fun dim(f: Float) = Color(c.red * f, c.green * f, c.blue * f, 1f)
                face(dim(.55f), p(x, b, z), p(a, b, z), p(a, b, t), p(x, b, t))
                face(dim(.35f), p(a, b, z), p(a, y, z), p(a, y, t), p(a, b, t))
                face(c, p(x, y, t), p(a, y, t), p(a, b, t), p(x, b, t))
            }
            for (x in listOf(-58, 58)) for (y in listOf(-46, 46))
                drawLine(hwFog.copy(.45f), p(x, y, 0), p(x, y, 210), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 5f)))
            box(-67, -51, -6, 134, 102, 14, Color(0xff526359))
            box(-61, -45, 8, 122, 90, 2, Color(0xff203630))
            repeat(4) {
                val x = -50 + it * 29
                box(x, -34, 10, 24, 68, 18, if (part == Part.BATTERY) hwGreen else Color(0xff6fa78a))
                box(x, -10, 28, 24, 5, 1, hwInk)
                box(x + 5, -38, 15, 14, 4, 7, hwFog)
                drawLine(Color.White, p(x + 4, 25, 29), p(x + 21, 25, 29), 2f)
            }
            box(-60, -48, 100, 120, 96, 5, if (part == Part.RADIO) Color(0xff178463) else Color(0xff155a49))
            repeat(22) {
                val x = it * 4 - 51
                drawLine(hwGold, p(x, 44, 106), p(x, 35, 106), 2f)
                drawLine(hwCyan.copy(.5f), p(x, 34, 106), p(it * 3 - 51, 14, 106), .7f)
            }
            repeat(8) { box(-55, -40 + it * 8, 105, 12, 5, 3, hwInk) }
            box(-33, -21, 105, 60, 49, 8, hwFog)
            box(43, 15, 105, 17, 20, 10, hwFog)
            drawCircle(hwGreen, 3f, p(32, 27, 107))
            box(-69, -52, 207, 138, 104, 7, hwFog)
            repeat(5) { i -> repeat(4) { j ->
                val x = -65 + i * 26; val y = -48 + j * 24
                box(x, y, 214, 25, 23, 1, if (part == Part.PANEL) Color(0xff3479a6) else Color(0xff235177))
                for (t in 1..5) drawLine(hwBlue.copy(.5f), p(x + t * 4, y, 216), p(x + t * 4, y + 23, 216), .6f)
                drawLine(hwFog, p(x, y + 12, 216), p(x + 25, y + 12, 216), .7f)
            } }
            val lead = Path().apply { val s = p(53, -21, 108); moveTo(s.x, s.y); cubicTo(325f, 184f, 325f, 224f, 329f, 156f) }
            drawPath(lead, Color.Black, style = Stroke(8f))
            drawPath(lead, if (part == Part.COAX) hwGold else hwFog, style = Stroke(2.2f))
            drawRect(hwGold, Offset(323f, 128f), Size(12f, 28f))
            drawRoundRect(hwInk, Offset(322f, 29f), Size(14f, 104f), CornerRadius(5f))
            drawLine(hwFog, Offset(326f, 36f), Offset(326f, 128f), 1.5f)
            repeat(7) { val y = 107f + 3 * it; drawLine(hwFog, Offset(322f, y), Offset(336f, y)) }
        }
    }
}

/** What the record says about one part, word for word, never read into numbers. Null means it says nothing. */
data class PartNote(val text: String?, val heading: String)

/** The radio output choices, in dBm, offered when the line has none saved. */
private val powersDbm = listOf(20, 22, 27, 30)
private fun dbmOf(mw: Double) = 10 * log10(mw)
private fun mwOf(dbm: Int) = 10.0.pow(dbm / 10.0)
private fun Double.r(places: Int): String {
    val f = 10.0.pow(places)
    val v = round(this * f) / f
    return if (places == 0) v.roundToInt().toString() else v.toString()
}
private fun mhzText(v: Double) = if (v == kotlin.math.floor(v)) v.toLong().toString() else v.toString()

/**
 * The install's hardware: the exploded drawing with a numbered callout on each part, what the record says about the part you
 * pick, and for the coax a feed-line calculator. Calculator changes stay a draft until Save, and Save only writes the line
 * beside this record on this device. Unknown values stay unknown; one power figure never says whether a link will work.
 */
@Composable
fun HardwareCard(
    title: String,
    notes: Map<Part, PartNote>,
    saved: FeedLine?,
    radioMhz: Double?,
    save: (FeedLine) -> Unit,
) {
    var part by remember(title) { mutableStateOf(Part.COAX) }
    val start = saved ?: FeedLine(connectors = 2, mhz = radioMhz)
    var draft by remember(title, saved) { mutableStateOf(start) }
    val light = MaterialTheme.colorScheme.background.luminance() > .5f
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().testTag("hardware"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("HARDWARE · $title", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(412f / 338f)) {
            val wPx = constraints.maxWidth.toFloat(); val hPx = constraints.maxHeight.toFloat()
            val k = min(wPx / 412f, hPx / 338f)
            val ox = wPx / 2 - 206 * k; val oy = hPx / 2 - 169 * k
            Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Exploded drawing of a solar node. Selected part: ${part.label}" }) {
                drawInstall(part)
            }
            val density = LocalDensity.current
            Part.entries.forEachIndexed { i, p ->
                val a = anchors.getValue(p)
                val half = with(density) { (Dimens.touch / 2).toPx() }
                val x = with(density) { (ox + a.x * k - half).toDp() }
                val y = with(density) { (oy + a.y * k - half).toDp() }
                Box(Modifier.offset(x, y).size(Dimens.touch).testTag("hw.callout.${p.name}")
                    .semantics { contentDescription = "${i + 1} ${p.label}" }
                    .clickable(onClickLabel = "Show ${p.label}") { part = p }, contentAlignment = Alignment.Center) {
                    Box(Modifier.size(22.dp).background(if (p == part) hwGold else hwInk.copy(alpha = .85f), CircleShape)
                        .border(1.5.dp, if (p == part) Color.White else hwFog, CircleShape), contentAlignment = Alignment.Center) {
                        Text("${i + 1}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (p == part) hwInk else hwFog)
                    }
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Part.entries.forEachIndexed { i, p ->
                FilterChip(part == p, { part = p }, { Text("${i + 1} ${p.label}") }, Modifier.heightIn(min = Dimens.touch).testTag("hw.part.${p.name}"))
            }
        }
        val note = notes[part]
        if (note?.text.isNullOrBlank()) Text("${note?.heading ?: part.label}: nothing recorded", fontSize = 13.sp, color = muted)
        else Text("${note!!.heading}: ${note.text}", fontSize = 13.sp)

        if (part == Part.COAX) {
            Text("FEED LINE", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = muted)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RfCalc.Coax.entries.forEach { c ->
                    FilterChip(draft.coax == c, { draft = draft.copy(coax = c) }, { Text(c.label) },
                        Modifier.heightIn(min = Dimens.touch).testTag("hw.cable.${c.name}"))
                }
            }
            val m = draft.metres
            Text("Length " + (m?.let { "${it.r(1)} m" } ?: "not set"), fontSize = 13.sp)
            Slider((m ?: 0.0).toFloat(), { draft = draft.copy(metres = round(it * 2.0) / 2.0) },
                valueRange = 0f..maxOf(30f, (m ?: 0.0).toFloat()),
                modifier = Modifier.fillMaxWidth().testTag("hw.metres").semantics { contentDescription = "Cable length in metres" })
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Connectors and adapters ${draft.connectors ?: 0}", fontSize = 13.sp, modifier = Modifier.weight(1f))
                OutlinedButton({ draft = draft.copy(connectors = ((draft.connectors ?: 0) - 1).coerceAtLeast(0)) },
                    Modifier.heightIn(min = Dimens.touch).testTag("hw.conn.minus")) { Text("−") }
                OutlinedButton({ draft = draft.copy(connectors = ((draft.connectors ?: 0) + 1).coerceAtMost(20)) },
                    Modifier.heightIn(min = Dimens.touch).testTag("hw.conn.plus")) { Text("+") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Frequency", fontSize = 13.sp)
                (listOfNotNull(radioMhz) + listOf(915.0, 868.0, 433.0)).distinct().forEach { f ->
                    FilterChip(draft.mhz == f, { draft = draft.copy(mhz = f) },
                        { Text(if (f == radioMhz) "${mhzText(f)} (your radio)" else mhzText(f)) },
                        Modifier.heightIn(min = Dimens.touch).testTag("hw.mhz.${mhzText(f)}"))
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Radio output", fontSize = 13.sp)
                val shownDbm = draft.inputMw?.let { dbmOf(it).roundToInt() }
                (powersDbm + listOfNotNull(shownDbm)).distinct().sorted().forEach { d ->
                    FilterChip(shownDbm == d, { draft = draft.copy(inputMw = mwOf(d)) },
                        { Text("$d dBm · ${if (d >= 30) "${(mwOf(d) / 1000).r(1)} W" else "${mwOf(d).r(0)} mW"}") },
                        Modifier.heightIn(min = Dimens.touch).testTag("hw.power.$d"))
                }
            }
            val loss = draft.lossDb; val out = draft.outputMw
            if (loss == null || out == null) {
                val missing = listOfNotNull("the cable".takeIf { draft.coax == null }, "the length".takeIf { draft.metres == null },
                    "the frequency".takeIf { draft.mhz == null }, "the radio's output".takeIf { draft.inputMw == null })
                Text("Pick ${missing.joinToString(", ")} to see the loss.", fontSize = 13.sp, color = muted, modifier = Modifier.testTag("hw.result"))
            } else {
                Text("Modelled loss ${loss.r(2)} dB · ${(100 * 10.0.pow(-loss / 10)).r(0)} % reaches the antenna",
                    fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = MonoFamily, modifier = Modifier.testTag("hw.result"))
                Text("${draft.inputMw!!.r(0)} mW from the radio · ${out.r(0)} mW at the antenna", fontSize = 13.sp, fontFamily = MonoFamily)
                Text("Typical maker figures for the cable plus ${RfCalc.CONNECTOR_DB} dB a connector. Real parts vary, and power alone " +
                    "doesn't say whether a link will work.", fontSize = 11.sp, color = muted)
            }
            val changed = draft != start
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(when {
                    saved == null && !changed -> "No feed line saved for this install."
                    changed -> "Calculator only, not saved to this install yet."
                    else -> "Saved with this install."
                }, fontSize = 12.sp, color = if (changed) (if (light) Color(0xFF8A5A00) else hwGold) else muted,
                    modifier = Modifier.weight(1f).testTag("hw.state"))
                if (changed) OutlinedButton({ draft = start }, Modifier.heightIn(min = Dimens.touch)) { Text("Undo") }
                Button({ save(draft) }, Modifier.heightIn(min = Dimens.touch).testTag("hw.save"), enabled = changed) { Text("Save feed line") }
            }
        }
    }
}
