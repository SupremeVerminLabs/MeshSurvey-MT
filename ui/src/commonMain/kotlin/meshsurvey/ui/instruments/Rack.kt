@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui.instruments

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.ui.Condensed
import meshsurvey.ui.Field
import meshsurvey.ui.Led
import meshsurvey.ui.MonoFamily
import meshsurvey.ui.Pal
import meshsurvey.ui.StageInk
import meshsurvey.ui.cornerTicks
import kotlin.math.roundToInt

/*
 * Spec item 16, the virtual radio rack: each connected radio drawn as an angular rack unit with status lights, its battery and the
 * last packet this app heard on it. It only reads and displays. Nothing here sends anything to a radio or changes a recording.
 */

/** The connection lamp. */
enum class LinkLamp(val word: String) { READY("ready"), CONNECTING("connecting"), LOST("connection lost"), OFF("off") }

/** One radio, ready to draw. Built by [RackUnits.of] from plain values, so it can be checked without a radio. */
data class RackUnit(
    /** Short id used in test tags and accessibility labels ("1" to "4"). */
    val id: String,
    val name: String,
    /** The hardware model the radio reports, or null while unknown. */
    val model: String?,
    /** "MESHTASTIC" or "MESHCORE". */
    val protocol: String,
    /** USB serial, Bluetooth LE, TCP. */
    val transport: String?,
    val link: LinkLamp,
    /** This app is transmitting on this radio right now (a test, pings). */
    val sending: Boolean,
    /** Packets this app has logged from this radio; a change flashes the RX light. */
    val rxCount: Int,
    val lastRxMs: Long?,
    val lastRssi: Int?,
    val readings: List<Reading>,
    /** Why it failed, in the radio link's own words. */
    val note: String? = null,
) {
    fun reading(key: String) = readings.firstOrNull { it.key == key }

    /** What a screen reader says for the whole unit. */
    fun description(): String = buildString {
        append("Radio $id, $name, ${link.word}")
        if (sending) append(", sending")
        for (r in readings.filter { it.key in setOf("batt", "rssi", "heard") })
            append(", ${r.label.lowercase()} ${if (r.origin == Origin.UNKNOWN) "unknown" else "${r.value}, ${r.origin.word}"}")
    }
}

object RackUnits {
    /** Battery figures older than this are marked as old. Radios report device metrics every 15 to 30 minutes. */
    const val METRICS_FRESH_MS = 30 * 60_000L

    @Suppress("LongParameterList")
    fun of(
        id: String, name: String, model: String?, protocol: String, transport: String?, link: LinkLamp, sending: Boolean,
        rxCount: Int, lastRxMs: Long?, lastRssi: Int?, lastSnr: Double?,
        batteryLevel: Int?, voltage: Double?, channelUtilPct: Double?, airUtilTxPct: Double?, metricsAtMs: Long?,
        firmware: String?, preset: String?, drops: Int, stalls: Int, nowMs: Long, more: Boolean, note: String? = null,
    ): RackUnit {
        val old = metricsAtMs != null && nowMs - metricsAtMs > METRICS_FRESH_MS
        val stale = if (old) " (old)" else ""
        val batt = when {
            batteryLevel != null && batteryLevel > 100 -> Reading("batt", "Battery", "External$stale", Origin.REPORTED)
            batteryLevel != null -> Reading("batt", "Battery", "$batteryLevel %$stale", Origin.REPORTED)
            voltage != null && voltage > 0 -> Reading("batt", "Battery", "${fmt(voltage, 2)} V$stale", Origin.REPORTED)
            else -> Reading.unknown("batt", "Battery")
        }
        val heard = lastRxMs?.let { Reading("heard", "Last packet", ago(nowMs - it), Origin.MEASURED) } ?: Reading.unknown("heard", "Last packet")
        val list = mutableListOf(
            batt,
            lastRssi?.let { Reading("rssi", "RSSI", "$it dBm", Origin.MEASURED) } ?: Reading.unknown("rssi", "RSSI"),
            lastSnr?.let { Reading("snr", "SNR", "${fmt(it, 1)} dB", Origin.MEASURED) } ?: Reading.unknown("snr", "SNR"),
            heard,
            Reading("logged", "Logged", "$rxCount", Origin.MEASURED),
        )
        if (more) {
            list += channelUtilPct?.let { Reading("chutil", "Channel use", "${fmt(it, 1)} %$stale", Origin.REPORTED) } ?: Reading.unknown("chutil", "Channel use")
            list += airUtilTxPct?.let { Reading("airtx", "Own airtime", "${fmt(it, 2)} %$stale", Origin.REPORTED) } ?: Reading.unknown("airtx", "Own airtime")
            list += preset?.takeIf { it.isNotBlank() }?.let { Reading("preset", "Preset", it, Origin.REPORTED) } ?: Reading.unknown("preset", "Preset")
            list += firmware?.takeIf { it.isNotBlank() }?.let { Reading("fw", "Firmware", it, Origin.REPORTED) } ?: Reading.unknown("fw", "Firmware")
            list += Reading("drops", "Link drops", if (stalls > 0) "$drops · $stalls stalls" else "$drops", Origin.MEASURED)
        }
        return RackUnit(id, name, model, protocol, transport, link, sending, rxCount, lastRxMs, lastRssi, list, note)
    }

    /** "now", "12 s", "4 min", "2 h", "3 d" ago. */
    fun ago(ms: Long): String {
        val s = (ms.coerceAtLeast(0) / 1000)
        return when {
            s < 2 -> "now"
            s < 60 -> "$s s ago"
            s < 3600 -> "${s / 60} min ago"
            s < 86_400 -> "${s / 3600} h ago"
            else -> "${s / 86_400} d ago"
        }
    }

    /** Segments lit on a 10-segment meter for an RSSI: -130 dBm or weaker lights none, -50 dBm or stronger lights all. */
    fun bars(rssi: Int?, segments: Int = 10): Int =
        if (rssi == null) 0 else (((rssi + 130) / 80.0) * segments).roundToInt().coerceIn(0, segments)

    private fun fmt(v: Double, places: Int): String {
        var f = 1.0; repeat(places) { f *= 10 }
        val r = kotlin.math.round(v * f) / f
        return if (places == 0) r.toLong().toString() else r.toString()
    }
}

private val earW = 16.dp

/** Colours of one rack unit, taken from the current theme (Field Edition themes or Classic). */
private data class RackInk(val face: Color, val faceDark: Color, val well: Color, val line: Color, val text: Color, val muted: Color,
                           val rx: Color, val tx: Color, val ok: Color, val warn: Color, val bad: Color)

@Composable
private fun rackInk(): RackInk {
    val s = Field.style
    val c = Field.colors
    val face = s?.raised ?: lerp(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.surface, 0.2f)
    return RackInk(face = face, faceDark = lerp(face, Color.Black, 0.35f), well = s?.inset ?: lerp(face, Color.Black, 0.55f),
        line = (c?.outline ?: MaterialTheme.colorScheme.outline).copy(alpha = 0.6f), text = MaterialTheme.colorScheme.onSurface,
        muted = Pal.muted, rx = StageInk.rx, tx = StageInk.tx, ok = Pal.ok, warn = Pal.warn, bad = Pal.bad)
}

/**
 * The unit's housing: a front plate with chamfered corners and rack ears with two screws each, and (with depth on) a top face with
 * vent slots and a side face, as if seen from a little above and to the left. The selected unit gets a lit rail along its foot.
 */
private fun DrawScope.drawUnitShell(ink: RackInk, depth: Float, selected: Boolean, accent: Color, gradients: Boolean) {
    val w = size.width; val h = size.height; val d = depth
    val ear = earW.toPx(); val cut = 6.dp.toPx()
    if (d > 0) {
        val top = Path().apply { moveTo(0f, d); lineTo(d, 0f); lineTo(w, 0f); lineTo(w - d, d); close() }
        drawPath(top, lerp(ink.face, Color.White, 0.10f))
        val vents = ((w - 2 * ear - 2 * d) / 9.dp.toPx()).toInt().coerceAtMost(40)
        repeat(vents) { i ->
            val x = ear + d + 12.dp.toPx() + i * 9.dp.toPx()
            if (x < w - ear - d) drawLine(ink.faceDark, Offset(x, d * 0.75f), Offset(x + d * 0.5f, d * 0.25f), 1.5.dp.toPx())
        }
        val side = Path().apply { moveTo(w - d, d); lineTo(w, 0f); lineTo(w, h - d); lineTo(w - d, h); close() }
        drawPath(side, ink.faceDark)
    }
    val fw = w - d
    val front = Path().apply {
        moveTo(cut, d); lineTo(fw - cut, d); lineTo(fw, d + cut); lineTo(fw, h - cut); lineTo(fw - cut, h)
        lineTo(cut, h); lineTo(0f, h - cut); lineTo(0f, d + cut); close()
    }
    if (gradients) drawPath(front, Brush.verticalGradient(listOf(lerp(ink.face, Color.White, 0.06f), ink.face, lerp(ink.face, Color.Black, 0.18f)), d, h))
    else drawPath(front, ink.face)
    // rack ears, slightly darker, two screws each
    for (x0 in listOf(0f, fw - ear)) {
        drawRect(Color.Black.copy(alpha = 0.16f), Offset(x0, d + cut), Size(ear, h - d - 2 * cut))
        for (fy in listOf(0.28f, 0.72f)) {
            val c = Offset(x0 + ear / 2, d + (h - d) * fy)
            val r = 3.2.dp.toPx()
            drawCircle(ink.well, r, c)
            drawCircle(ink.line, r, c, style = Stroke(1.dp.toPx()))
            drawLine(ink.line, c + Offset(-r * 0.6f, 0f), c + Offset(r * 0.6f, 0f), 1.dp.toPx())
        }
    }
    drawPath(front, ink.line, style = Stroke(1.dp.toPx()))
    if (selected) drawRect(accent, Offset(ear, h - 3.dp.toPx()), Size(fw - 2 * ear, 3.dp.toPx()))
}

/** A 10-segment angular bar meter, lit up to [lit]. */
@Composable
private fun SegmentMeter(lit: Int, ink: RackInk, modifier: Modifier = Modifier, segments: Int = 10) {
    Canvas(modifier) {
        val gap = 2.dp.toPx(); val slant = size.height * 0.45f
        val sw = (size.width - slant - gap * (segments - 1)) / segments
        for (i in 0 until segments) {
            val x = i * (sw + gap)
            val p = Path().apply { moveTo(x + slant, 0f); lineTo(x + slant + sw, 0f); lineTo(x + sw, size.height); lineTo(x, size.height); close() }
            val on = i < lit
            val c = when { i < 4 -> ink.bad; i < 7 -> ink.warn; else -> ink.ok }
            drawPath(p, if (on) c else ink.well)
            drawPath(p, ink.line.copy(alpha = 0.5f), style = Stroke(0.6.dp.toPx()))
        }
    }
}

@Composable
private fun Lamp(label: String, color: Color, lit: Float, ink: RackInk) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Led(color, 9.dp, lit)
        Text(label, fontFamily = MonoFamily, fontSize = 10.sp, color = if (lit > 0.5f) ink.text else ink.muted, maxLines = 1)
    }
}

/** One value in the unit's display window: a small label over the value, with its origin mark in front. */
@Composable
private fun RackReadout(unitId: String, r: Reading, ink: RackInk, width: Dp) {
    Column(Modifier.width(width).semantics { contentDescription = "${r.label} ${r.value}, ${r.origin.word}" }) {
        Text(r.label.uppercase(), style = Condensed, fontSize = 11.sp, letterSpacing = 1.sp, color = ink.muted, maxLines = 1)
        Text("${r.origin.mark} ${r.value}", fontFamily = MonoFamily, fontWeight = FontWeight.Medium, fontSize = 15.sp,
            color = if (r.origin == Origin.UNKNOWN) ink.muted else ink.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("rack.$unitId.${r.key}"))
    }
}

/**
 * One rack unit. [flashOn] lets the RX light flash when a packet arrives; without it the light stays lit for a few seconds after
 * the last packet. [actions] shows under the selected unit (choose, details, disconnect).
 */
@Composable
fun RackUnitView(
    u: RackUnit, selected: Boolean, prefs: InstrumentPrefs, motion: Boolean, nowMs: Long, onSelect: () -> Unit,
    modifier: Modifier = Modifier, actions: (@Composable () -> Unit)? = null,
) {
    val ink = rackInk()
    val depth = if (prefs.depth) 9.dp else 0.dp
    val animate = prefs.animate(motion)
    val lampColor = when (u.link) { LinkLamp.READY -> ink.ok; LinkLamp.CONNECTING -> ink.warn; LinkLamp.LOST -> ink.bad; LinkLamp.OFF -> ink.muted }
    val blink = if (animate && u.link == LinkLamp.CONNECTING) {
        val t = rememberInfiniteTransition(label = "link")
        t.animateFloat(0.25f, 1f, infiniteRepeatable(tween(520, easing = LinearEasing), RepeatMode.Reverse), label = "blink").value
    } else 1f
    val flash = remember(u.id) { Animatable(0f) }
    LaunchedEffect(u.rxCount, animate) {
        if (animate && u.rxCount > 0) { flash.snapTo(1f); flash.animateTo(0f, tween(650)) }
    }
    val rxLit = if (animate) flash.value else if (u.lastRxMs != null && nowMs - u.lastRxMs < 3_000) 1f else 0f
    val accent = ink.rx
    Box(modifier.fillMaxWidth().heightIn(min = 96.dp)
        .drawBehind { drawUnitShell(ink, depth.toPx(), selected, accent, prefs.shading) }
        .semantics { contentDescription = u.description() }
        .clickable(onClickLabel = "Use ${u.name}", onClick = onSelect)
        .testTag("rack.unit.${u.id}")) {
        Column(Modifier.padding(start = earW + 8.dp, end = earW + depth + 8.dp, top = depth + 8.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Lamp("PWR", ink.ok, if (u.link != LinkLamp.OFF) 1f else 0f, ink)
                    Lamp("LINK", lampColor, if (u.link == LinkLamp.OFF) 0f else blink, ink)
                    Lamp("RX", ink.rx, rxLit, ink)
                    Lamp("TX", ink.tx, if (u.sending) 1f else 0f, ink)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(u.name.uppercase(), style = Condensed, fontSize = 19.sp, letterSpacing = 1.sp, color = ink.text, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).testTag("rack.${u.id}.name"))
                        Text(if (u.protocol == "MESHCORE") "MC" else "MT", fontFamily = MonoFamily, fontSize = 11.sp, color = ink.rx,
                            modifier = Modifier.drawBehind { drawRect(ink.rx.copy(alpha = 0.6f), style = Stroke(1.dp.toPx())) }
                                .padding(horizontal = 4.dp, vertical = 1.dp))
                    }
                    Text(listOfNotNull(u.model, u.transport, "U${u.id}").joinToString(" · "), fontFamily = MonoFamily, fontSize = 11.sp,
                        color = ink.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(u.link.word.uppercase() + if (u.sending) " · SENDING" else "", style = Condensed, fontSize = 12.sp,
                        letterSpacing = 1.sp, color = if (u.sending) ink.tx else lampColor, modifier = Modifier.testTag("rack.${u.id}.state"))
                    SegmentMeter(RackUnits.bars(u.lastRssi), ink, Modifier.fillMaxWidth().height(10.dp).padding(top = 2.dp)
                        .semantics { contentDescription = "Signal of the last packet: ${u.lastRssi?.let { "$it dBm, measured by this app" } ?: "unknown"}" })
                }
            }
            // the unit's display window
            FlowRow(Modifier.fillMaxWidth().drawBehind {
                drawRect(ink.well)
                drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.4f), Color.Transparent), endY = 5.dp.toPx()))
                drawRect(ink.line.copy(alpha = 0.45f), style = Stroke(1.dp.toPx()))
                cornerTicks(ink.line, len = 5.dp.toPx())
            }.padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                u.readings.forEach { RackReadout(u.id, it, ink, if (it.key == "fw" || it.key == "preset") 132.dp else 92.dp) }
            }
            u.note?.takeIf { it.isNotBlank() && u.link == LinkLamp.LOST }?.let {
                Text(it, fontSize = 12.sp, color = ink.bad, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (selected && actions != null) actions()
        }
    }
}

/** A free bay: a blank plate with a hatch, which connects a radio when tapped. */
@Composable
fun EmptyBay(n: Int, prefs: InstrumentPrefs, onConnect: (() -> Unit)?) {
    val ink = rackInk()
    val depth = if (prefs.depth) 9.dp else 0.dp
    Box(Modifier.fillMaxWidth().heightIn(min = 56.dp)
        .drawBehind {
            drawUnitShell(ink.copy(face = lerp(ink.face, ink.well, 0.5f)), depth.toPx(), false, ink.rx, prefs.shading)
            val l = earW.toPx() + 6.dp.toPx(); val t = depth.toPx() + 6.dp.toPx()
            val r = size.width - depth.toPx() - earW.toPx() - 6.dp.toPx(); val b = size.height - 6.dp.toPx()
            drawRect(ink.line.copy(alpha = 0.5f), Offset(l, t), Size(r - l, b - t),
                style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
        }
        .then(if (onConnect != null) Modifier.clickable(onClickLabel = "Connect a radio", onClick = onConnect) else Modifier)
        .testTag("rack.bay.$n"), contentAlignment = Alignment.CenterStart) {
        Row(Modifier.padding(start = earW + 16.dp, end = earW + depth + 16.dp, top = depth), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("BAY $n · EMPTY", style = Condensed, fontSize = 14.sp, letterSpacing = 1.2.sp, color = ink.muted, modifier = Modifier.weight(1f))
            if (onConnect != null) Text("Connect a radio", fontSize = 13.sp, color = ink.rx)
        }
    }
}

/**
 * The rack: a frame with two rails, one unit per connected radio (up to [bays]), free bays below, and the key to the origin marks.
 * [selectedId] is the radio the other screens use; a tap on a unit chooses it.
 */
@Composable
fun RadioRack(
    units: List<RackUnit>, selectedId: String?, prefs: InstrumentPrefs, motion: Boolean, nowMs: Long,
    onSelect: (RackUnit) -> Unit, onConnect: (() -> Unit)?, modifier: Modifier = Modifier, bays: Int = 4,
    actions: (@Composable (RackUnit) -> Unit)? = null,
) {
    val ink = rackInk()
    Column(modifier.fillMaxWidth().testTag("rack").drawBehind {
        val rail = 7.dp.toPx()
        for (x0 in listOf(0f, size.width - rail)) {
            drawRect(ink.faceDark, Offset(x0, 0f), Size(rail, size.height))
            var y = 6.dp.toPx()
            while (y < size.height - 6.dp.toPx()) {
                drawRect(ink.well, Offset(x0 + rail * 0.28f, y), Size(rail * 0.44f, rail * 0.44f)); y += 14.dp.toPx()
            }
        }
    }.padding(horizontal = 10.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("RACK · ${units.size} OF $bays", style = Condensed, fontSize = 13.sp, letterSpacing = 1.4.sp, color = ink.muted,
            modifier = Modifier.testTag("rack.title"))
        units.forEach { u ->
            androidx.compose.runtime.key(u.id) {
                RackUnitView(u, u.id == selectedId, prefs, motion, nowMs, { onSelect(u) }, actions = actions?.let { a -> { a(u) } })
            }
        }
        for (n in units.size + 1..bays) EmptyBay(n, prefs, if (n == units.size + 1) onConnect else null)
        Text(listOf(Origin.MEASURED, Origin.REPORTED, Origin.UNKNOWN).joinToString("   ") { "${it.mark} ${it.word}" },
            fontSize = 11.sp, color = ink.muted, modifier = Modifier.testTag("rack.key"))
    }
}
