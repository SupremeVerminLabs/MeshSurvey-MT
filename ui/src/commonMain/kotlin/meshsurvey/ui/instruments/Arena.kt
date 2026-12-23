package meshsurvey.ui.instruments

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.model.Observation
import meshsurvey.ui.Condensed
import meshsurvey.ui.Field
import meshsurvey.ui.MonoFamily
import meshsurvey.ui.Pal
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * Spec item 18, the four-radio comparison arena: up to four receivers side by side on one time line. Receivers are compared only
 * within one protocol, and only over the matched window, the time since every receiver in the group was last connected, so a
 * radio that was not listening is never counted as missing a packet. A packet nobody here heard cannot show at all.
 */

object Arena {
    const val WINDOW_MS = 10 * 60_000L
    const val TREND_BIN_MS = 60_000L

    data class Lane(val id: String, val label: String, val protocol: String, val readySinceMs: Long, val obs: List<Observation>)

    enum class Cell { HEARD, MISSED }

    /** One packet heard by at least one receiver in the group: when it was first heard and what each lane did with it. */
    data class Packet(val firstMs: Long, val cells: List<Cell>, val snr: List<Double?>)

    data class LaneStat(val heard: Int, val missed: Int, val medianSharedSnr: Double?) {
        /** Share of the group's packets this receiver logged, 0 to 1; null with no packets. */
        val share: Double? get() = (heard + missed).takeIf { it > 0 }?.let { heard.toDouble() / it }
    }

    data class Group(
        val protocol: String, val lanes: List<Lane>, val windowStartMs: Long, val nowMs: Long,
        val packets: List<Packet>, val stats: List<LaneStat>,
        /** trend[lane][minute]: share heard in that minute (null with no packets), oldest minute first. */
        val trend: List<List<Double?>>,
    ) {
        val comparable get() = lanes.size >= 2
    }

    /**
     * Groups by protocol, each over its own matched window inside the last [windowMs]. Lanes keep their order. A lane fed from a
     * buffer that holds only the newest [cap] observations has lost its older ones once full, so the window never starts before
     * the oldest packet such a lane still holds: a packet that only scrolled out of one buffer is never counted as missed.
     */
    fun build(lanes: List<Lane>, nowMs: Long, windowMs: Long = WINDOW_MS, cap: Int = meshsurvey.core.engine.RECENT_OBS_MAX): List<Group> =
        lanes.groupBy { it.protocol }.map { (protocol, ls) ->
            val full = ls.filter { it.obs.size >= cap }.maxOfOrNull { l -> l.obs.minOf { it.rxMs } }
            val start = maxOf(nowMs - windowMs, ls.maxOf { it.readySinceMs }, full ?: Long.MIN_VALUE)
            val firsts = HashMap<Pair<Long, Long>, Long>()
            val heard = ls.map { l ->
                val m = HashMap<Pair<Long, Long>, Double?>()
                l.obs.filter { it.rxMs in start..nowMs }.forEach { o ->
                    val k = o.fromNode to o.packetId
                    val prev = m[k]; val snr = o.snr
                    if (!m.containsKey(k) || (snr != null && (prev == null || snr > prev))) m[k] = snr
                    firsts[k] = minOf(firsts[k] ?: Long.MAX_VALUE, o.rxMs)
                }
                m
            }
            val packets = firsts.entries.sortedBy { it.value }.map { (k, t) ->
                Packet(t, heard.map { if (it.containsKey(k)) Cell.HEARD else Cell.MISSED }, heard.map { it[k] })
            }
            val stats = ls.indices.map { i ->
                val h = packets.count { it.cells[i] == Cell.HEARD }
                val shared = packets.filter { p -> p.cells.all { it == Cell.HEARD } }.mapNotNull { it.snr[i] }.sorted()
                LaneStat(h, packets.size - h, if (ls.size >= 2 && shared.isNotEmpty()) median(shared) else null)
            }
            val bins = max(1, ((nowMs - start + TREND_BIN_MS - 1) / TREND_BIN_MS).toInt())
            val trend = ls.indices.map { i ->
                (0 until bins).map { b ->
                    val from = start + b * TREND_BIN_MS; val to = from + TREND_BIN_MS
                    val inBin = packets.filter { it.firstMs in from until to }
                    if (inBin.isEmpty()) null else inBin.count { it.cells[i] == Cell.HEARD }.toDouble() / inBin.size
                }
            }
            Group(protocol, ls, start, nowMs, packets, stats, trend)
        }

    private fun median(s: List<Double>) = if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
}

/** Lane colours, one per receiver. */
val laneColors = listOf(Color(0xFF5FD3B0), Color(0xFF64B9FF), Color(0xFFFFB347), Color(0xFFC995F0))

private val laneH = 30.dp

/** One protocol group: lanes on a shared time line, heard ticks and missed crosses, totals on the right, a share trend below. */
@Composable
fun ArenaGroupView(g: Arena.Group, prefs: InstrumentPrefs, minutesLabel: String, modifier: Modifier = Modifier) {
    val muted = Pal.muted
    val text = MaterialTheme.colorScheme.onSurface
    val bad = Pal.bad
    val well = Field.style?.inset ?: lerp(MaterialTheme.colorScheme.surface, Color.Black, 0.4f)
    val line = (Field.colors?.outline ?: MaterialTheme.colorScheme.outline).copy(alpha = 0.4f)
    Column(modifier.fillMaxWidth().testTag("arena.${g.protocol}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("${g.protocol} · ${g.lanes.size} RECEIVER${if (g.lanes.size == 1) "" else "S"} · MATCHED $minutesLabel", style = Condensed,
            fontSize = 14.sp, letterSpacing = 1.2.sp, color = text)
        if (!g.comparable) Text("Connect another ${g.protocol.lowercase()} radio to compare: receivers of different protocols never hear the same packets.",
            fontSize = 12.sp, color = Pal.warn)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.width(92.dp)) {
                g.lanes.forEachIndexed { i, l ->
                    Box(Modifier.height(laneH), contentAlignment = Alignment.CenterStart) {
                        Text(l.label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = laneColors[i % laneColors.size], maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Canvas(Modifier.weight(1f).height(laneH * g.lanes.size).semantics {
                contentDescription = "Receiver lanes for ${g.protocol}: ${g.packets.size} packets in the matched window"
            }) {
                val span = max(1L, g.nowMs - g.windowStartMs).toFloat()
                val lh = size.height / max(1, g.lanes.size)
                g.lanes.indices.forEach { i ->
                    drawRect(if (i % 2 == 0) well else lerp(well, Color.White, 0.04f), Offset(0f, i * lh), Size(size.width, lh))
                }
                for (m in 1 until (span / Arena.TREND_BIN_MS).toInt() + 1) {
                    val x = size.width - m * Arena.TREND_BIN_MS / span * size.width
                    if (x > 0) drawLine(line.copy(alpha = 0.25f), Offset(x, 0f), Offset(x, size.height), 1f)
                }
                g.packets.forEach { p ->
                    val x = (p.firstMs - g.windowStartMs) / span * size.width
                    p.cells.forEachIndexed { i, c ->
                        val cy = i * lh + lh / 2
                        if (c == Arena.Cell.HEARD) {
                            val s = p.snr[i]
                            val h = lh * (0.3f + 0.6f * (((s ?: -20.0) + 20) / 32).toFloat().coerceIn(0f, 1f))
                            drawLine(laneColors[i % laneColors.size], Offset(x, cy + h / 2), Offset(x, cy - h / 2), 2.dp.toPx())
                        } else if (g.comparable) {
                            val r = 3.dp.toPx()
                            drawLine(bad, Offset(x - r, cy - r), Offset(x + r, cy + r), 1.6.dp.toPx())
                            drawLine(bad, Offset(x - r, cy + r), Offset(x + r, cy - r), 1.6.dp.toPx())
                        }
                    }
                }
                drawRect(line, style = Stroke(1f))
            }
            Column(Modifier.width(112.dp)) {
                g.stats.forEachIndexed { i, s ->
                    Box(Modifier.height(laneH), contentAlignment = Alignment.CenterStart) {
                        Text(if (g.comparable) "${s.heard} · −${s.missed} · ${s.share?.let { "${(it * 100).roundToInt()} %" } ?: "--"}" else "${s.heard} heard",
                            fontFamily = MonoFamily, fontSize = 12.sp, color = text, maxLines = 1, modifier = Modifier.testTag("arena.${g.protocol}.$i"))
                    }
                }
            }
        }
        if (g.comparable) {
            // share-heard trend per receiver, one point per minute
            Canvas(Modifier.fillMaxWidth().height(54.dp).padding(start = 98.dp, end = 118.dp).semantics { contentDescription = "Share heard per minute" }) {
                drawRect(well)
                g.trend.forEachIndexed { i, t ->
                    if (t.isEmpty()) return@forEachIndexed
                    val step = size.width / max(1, t.size - 1)
                    var path: Path? = null
                    t.forEachIndexed { b, v ->
                        if (v == null) { path?.let { drawPath(it, laneColors[i % laneColors.size], style = Stroke(2.dp.toPx())) }; path = null; return@forEachIndexed }
                        val o = Offset(if (t.size == 1) size.width / 2 else b * step, size.height * (1 - v.toFloat()))
                        if (path == null) path = Path().apply { moveTo(o.x, o.y) } else path!!.lineTo(o.x, o.y)
                        drawCircle(laneColors[i % laneColors.size], 2.dp.toPx(), o)
                    }
                    path?.let { drawPath(it, laneColors[i % laneColors.size], style = Stroke(2.dp.toPx())) }
                }
                drawRect(line, style = Stroke(1f))
            }
        }
        g.stats.withIndex().filter { it.value.medianSharedSnr != null }.takeIf { it.isNotEmpty() }?.let { list ->
            Text("Median SNR on packets every receiver heard: " + list.joinToString(" · ") { (i, s) ->
                "${g.lanes[i].label} ${((s.medianSharedSnr!! * 10).roundToInt() / 10.0)} dB" }, fontSize = 12.sp, color = text)
        }
    }
}

/** The key under the arena. */
@Composable
fun ArenaKey() {
    Text("● Bars: packets a receiver logged (taller is higher SNR). Red ×: another receiver of the same kind logged it and this one didn't. " +
        "Right: heard · missed · share. Only the time since every receiver in the group connected (or since this screen opened) is compared; " +
        "a packet no receiver heard can't show.",
        fontSize = 11.sp, color = Pal.muted, modifier = Modifier.padding(top = 2.dp))
}
