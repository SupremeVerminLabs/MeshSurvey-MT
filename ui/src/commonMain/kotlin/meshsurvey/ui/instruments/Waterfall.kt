package meshsurvey.ui.instruments

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.analysis.PairCompare
import meshsurvey.core.model.Observation
import meshsurvey.core.toolkit.PacketInspect
import meshsurvey.ui.Condensed
import meshsurvey.ui.Dimens
import meshsurvey.ui.Field
import meshsurvey.ui.MonoFamily
import meshsurvey.ui.Pal
import meshsurvey.ui.StageInk
import meshsurvey.ui.cornerTicks
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * Spec item 17, the signal waterfall. It looks like a radio's spectrum waterfall, but it is built only from packets the radios
 * received: across is the RSSI of each packet, colour is its SNR, each row is one time slice (newest on top), and the two columns
 * on the right are packets and estimated airtime per slice. MeshSurvey has no spectrum data, and the view says so.
 */

object PacketWaterfall {
    const val MIN_RSSI = -135
    const val MAX_RSSI = -40
    const val MIN_SNR = -20.0
    const val MAX_SNR = 12.0

    /** The two spans offered: 5 minutes in 5 s rows, or 15 minutes in 15 s rows. Both give 60 rows. */
    enum class Span(val label: String, val windowMs: Long, val sliceMs: Long) {
        SHORT("5 min", 5 * 60_000L, 5_000L), LONG("15 min", 15 * 60_000L, 15_000L)
    }

    /** One packet in a row. [direct] is false for relayed copies and copies with no path information. */
    data class Mark(val rssi: Int, val snr: Double?, val direct: Boolean, val radio: Int)

    data class Row(val marks: List<Mark>, val packets: Int, val airtimeMs: Double, val airtimeUnknown: Int)

    class Result(
        val nowMs: Long, val span: Span,
        /** rows[0] is the newest slice (ending now). */
        val rows: List<Row>,
        /** Distinct packets (sender and packet id) per row; every copy still gets its own mark. */
        val packets: Int,
        /** Copies without an RSSI: counted, not drawn. */
        val noRssi: Int,
    ) {
        val peakPackets get() = rows.maxOfOrNull { it.packets } ?: 0
        val peakAirtimeMs get() = rows.maxOfOrNull { it.airtimeMs } ?: 0.0
        val airtimeMs get() = rows.sumOf { it.airtimeMs }
        val airtimeUnknown get() = rows.sumOf { it.airtimeUnknown }
        /** Estimated share of the window spent receiving, in percent (0 to 100). */
        val busyPct get() = 100.0 * airtimeMs / span.windowMs
    }

    /**
     * [obs] holds (radio index, observation) from any number of radios, in any order. Packets outside the span are skipped;
     * a copy without an RSSI is counted in [Result.noRssi] but has no mark.
     */
    fun build(obs: List<Pair<Int, Observation>>, nowMs: Long, span: Span = Span.SHORT,
              airtime: (Observation) -> Double? = PacketInspect::airtimeMs): Result {
        val n = (span.windowMs / span.sliceMs).toInt()
        val marks = List(n) { ArrayList<Mark>() }
        val packets = IntArray(n); val air = DoubleArray(n); val airUnknown = IntArray(n)
        var total = 0; var noRssi = 0
        // a packet heard by two radios, or twice through repeaters, is one packet on the air: counted and timed once per row
        val seen = List(n) { HashSet<Pair<Long, Long>>() }
        for ((radio, o) in obs) {
            val age = nowMs - o.rxMs
            if (age < 0 || age >= span.windowMs) continue
            val r = (age / span.sliceMs).toInt()
            if (seen[r].add(o.fromNode to o.packetId)) {
                total++; packets[r]++
                val a = airtime(o)
                if (a == null) airUnknown[r]++ else air[r] += a
            }
            val rssi = o.rssi
            if (rssi == null) { noRssi++; continue }
            marks[r] += Mark(rssi, o.snr?.takeIf { it.isFinite() }, PairCompare.knownDirect(o), radio)
        }
        return Result(nowMs, span, List(n) { Row(marks[it], packets[it], air[it], airUnknown[it]) }, total, noRssi)
    }

    /** 0 at [MIN_RSSI], 1 at [MAX_RSSI], clamped. */
    fun x(rssi: Int) = ((rssi - MIN_RSSI).toFloat() / (MAX_RSSI - MIN_RSSI)).coerceIn(0f, 1f)

    /** SNR colour: deep blue (weak) through teal and green to amber (strong); grey when unknown. */
    fun snrColor(snr: Double?): Color {
        if (snr == null) return Color(0xFF8A9A92)
        val t = ((snr - MIN_SNR) / (MAX_SNR - MIN_SNR)).toFloat().coerceIn(0f, 1f)
        return Color.hsl(230f - 190f * t, 0.85f, 0.42f + 0.18f * t)
    }
}

/**
 * The packet waterfall card. [still] draws no fading of older rows (Low quality); the view only redraws when the caller hands it a
 * new [w], so there is no animation loop of its own.
 */
@Composable
fun PacketWaterfallView(w: PacketWaterfall.Result, prefs: InstrumentPrefs, onSpan: (PacketWaterfall.Span) -> Unit, modifier: Modifier = Modifier) {
    val muted = Pal.muted
    val text = MaterialTheme.colorScheme.onSurface
    val well = Field.style?.inset ?: lerp(MaterialTheme.colorScheme.surface, Color.Black, 0.45f)
    val line = (Field.colors?.outline ?: MaterialTheme.colorScheme.outline).copy(alpha = 0.45f)
    val rx = StageInk.rx; val tx = StageInk.tx
    Column(modifier.fillMaxWidth().testTag("waterfall"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("PACKET WATERFALL", style = Condensed, fontSize = 16.sp, letterSpacing = 1.2.sp, color = text)
                Text("Built from received packets, not a spectrum scan.", fontSize = 12.sp, color = muted,
                    modifier = Modifier.testTag("waterfall.source"))
            }
            PacketWaterfall.Span.entries.forEach { s ->
                FilterChip(w.span == s, { onSpan(s) }, { Text(s.label) }, Modifier.heightIn(min = Dimens.touch).testTag("waterfall.span.${s.name}"))
            }
        }
        Canvas(Modifier.fillMaxWidth().height(220.dp).semantics {
            contentDescription = "Packet waterfall, last ${w.span.label}: ${w.packets} packets, about ${fmt1(w.busyPct)} % of the time receiving, " +
                "built from received packets, not a spectrum scan"
        }) {
            val gutter = 64.dp.toPx(); val axis = 14.dp.toPx()
            val plotW = size.width - gutter; val plotH = size.height - axis
            drawRect(well, Offset.Zero, Size(plotW, plotH))
            // RSSI grid every 10 dB
            for (db in -130..-40 step 10) {
                val x = PacketWaterfall.x(db) * plotW
                drawLine(line.copy(alpha = if (db % 30 == 0) 0.5f else 0.2f), Offset(x, 0f), Offset(x, plotH), 1f)
            }
            val n = w.rows.size
            val rowH = plotH / max(1, n)
            val cell = max(3.dp.toPx(), plotW / 95f)
            w.rows.forEachIndexed { i, r ->
                val y = i * rowH
                val fade = if (prefs.shading) 1f - 0.55f * i / max(1, n - 1) else 1f
                r.marks.forEach { m ->
                    val x = PacketWaterfall.x(m.rssi) * plotW
                    val c = PacketWaterfall.snrColor(m.snr).copy(alpha = fade)
                    if (m.direct) drawRect(c, Offset(x - cell / 2, y), Size(cell, max(1f, rowH - 1f)))
                    else drawRect(c, Offset(x - cell / 2, y), Size(cell, max(1f, rowH - 1f)), style = Stroke(1.dp.toPx()))
                }
            }
            // right gutter: packets and estimated airtime per row
            val half = (gutter - 8.dp.toPx()) / 2
            val px = plotW + 4.dp.toPx(); val ax = px + half + 2.dp.toPx()
            drawRect(well, Offset(px, 0f), Size(half, plotH)); drawRect(well, Offset(ax, 0f), Size(half - 2.dp.toPx(), plotH))
            val pk = max(1, w.peakPackets).toFloat(); val pa = max(1.0, w.peakAirtimeMs)
            w.rows.forEachIndexed { i, r ->
                val y = i * rowH
                if (r.packets > 0) drawRect(rx, Offset(px, y), Size(half * r.packets / pk, max(1f, rowH - 1f)))
                if (r.airtimeMs > 0) drawRect(tx.copy(alpha = 0.85f), Offset(ax, y), Size((half - 2.dp.toPx()) * (r.airtimeMs / pa).toFloat(), max(1f, rowH - 1f)))
            }
            drawRect(line, Offset.Zero, Size(plotW, plotH), style = Stroke(1f))
            if (prefs.depth) cornerTicks(line, len = 6.dp.toPx())
            // the "now" edge
            drawLine(rx, Offset(0f, 0f), Offset(plotW, 0f), 2.dp.toPx())
        }
        Row(Modifier.fillMaxWidth().padding(end = 64.dp)) {
            listOf("-130", "-100", "-70", "-40 dBm").forEachIndexed { i, s ->
                Text(s, fontFamily = MonoFamily, fontSize = 10.sp, color = muted, modifier = Modifier.weight(1f))
            }
        }
        Text("Across: RSSI at your radio. Colour: SNR, blue weak to amber strong. Filled: direct copy; outline: relayed or path unknown. " +
            "Right: packets (teal) and estimated airtime (amber) per ${w.span.sliceMs / 1000} s row. Newest row on top.",
            fontSize = 11.sp, color = muted)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("● ${w.packets} packets", fontFamily = MonoFamily, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = text,
                modifier = Modifier.testTag("waterfall.packets"))
            Text("△ ${fmt1(w.busyPct)} % airtime" + if (w.airtimeUnknown > 0) " (${w.airtimeUnknown} unsized)" else "",
                fontFamily = MonoFamily, fontSize = 13.sp, color = text, modifier = Modifier.testTag("waterfall.airtime"))
            if (w.noRssi > 0) Text("${w.noRssi} without RSSI", fontFamily = MonoFamily, fontSize = 13.sp, color = muted)
        }
        Text("● measured by this app   △ estimated from packet size and preset", fontSize = 11.sp, color = muted)
    }
}

private fun fmt1(v: Double) = ((v * 10).roundToInt() / 10.0).toString()
