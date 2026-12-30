package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.analysis.DualSetup
import meshsurvey.core.analysis.PairCompare
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.map.Heard
import meshsurvey.core.model.Observation
import meshsurvey.core.model.RxStatus
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.proto.NodeRecord
import kotlin.math.roundToInt

/*
 * Astra frames 19 (Paused packet list), 20 (Reception details) and 21 (Heard from, as far as the app records it) on phones in
 * the Standard and Bright sun themes. Same data as the classic Live packets screen: the radios' recent receptions (the first copy
 * each radio heard; firmware drops duplicates), every stored field of a reception, and the map's existing "heard from" filter.
 * Freeze list never stops recording.
 */

private enum class AxLiveView { PACKETS, EVENTS, CHART }

/** Live packets on a phone in the Astra themes. [waterfall] draws the classic waterfall card. */
@Composable
internal fun AxLivePackets(model: UiModel, compact: Boolean = false, waterfall: @Composable () -> Unit) {
    val t = Ax.tk
    val engine = model.engine
    val receivers by model.station.receivers.collectAsState()
    val events by engine.events.collectAsState()
    val nodes by engine.nodes.collectAsState()
    val own by engine.recent.collectAsState()
    // keyed per radio: the radio list changes while radios connect
    val lists = ArrayList<Pair<SurveyEngine, List<Observation>>>()
    receivers.forEach { e -> key(e) { lists += e to e.recent.collectAsState().value } }
    val active = activeReceivers(model)
    val multi = active.size > 1
    var picked by remember { mutableStateOf<SurveyEngine?>(null) }      // null: every radio in one list
    val only = picked?.takeIf { it in active }
    val merged = if (multi) lists.filter { (e, _) -> only == null || e === only }.flatMap { (e, l) -> l.map { e to it } }
        .sortedByDescending { it.second.rxMs }.take(300) else own.map { engine to it }
    var view by remember { mutableStateOf(AxLiveView.PACKETS) }
    var frozen by remember { mutableStateOf<List<Pair<SurveyEngine, Observation>>?>(null) }
    var frozenAt by remember { mutableStateOf<Long?>(null) }
    val waiting = frozen?.let { f -> val top = f.maxOfOrNull { it.second.rxMs } ?: Long.MIN_VALUE; merged.count { it.second.rxMs > top } } ?: 0
    var opened by remember { mutableStateOf<Pair<SurveyEngine, Observation>?>(null) }
    var statusOpen by remember { mutableStateOf(false) }
    var showWaterfall by remember { mutableStateOf(model.station.store.getMeta("live.waterfall") == "1") }
    fun letter(e: SurveyEngine): Char? = active.indexOf(e).takeIf { it >= 0 }?.let { 'A' + it }

    opened?.let { (rx, o) ->
        AxReception(model, rx, o, nodes[o.fromNode] ?: rx.nodes.value[o.fromNode], if (multi) letter(rx) else null) { opened = null }
        return
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (multi) {
            val counts = active.map { e -> lists.firstOrNull { it.first === e }?.second?.size ?: 0 }
            AxSegmented(listOf("All radios") + active.mapIndexed { i, _ -> "${'A' + i} · ${counts[i]}" },
                if (only == null) 0 else active.indexOf(only) + 1) { i -> picked = if (i == 0) null else active[i - 1]; frozen = null; frozenAt = null }
        }
        if (!compact) AxSegmented(listOf("Packets", "Events (${events.size})", "Chart"), view.ordinal) { i -> view = AxLiveView.entries[i] }
        if (view == AxLiveView.PACKETS) Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            val at = frozenAt
            Text(if (frozen != null && at != null) "PAUSED AT ${model.platform.formatTime(at)}" else "LIVE · NEWEST FIRST",
                style = axLabel(14.sp), color = if (frozen != null) t.warning else t.secondary, maxLines = 1, modifier = Modifier.weight(1f))
            var more by remember { mutableStateOf(false) }
            Box {
                Box(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "More views") { more = true }.padding(horizontal = 8.dp)
                    .testTag("live.more"), contentAlignment = Alignment.Center) {
                    Text("More ▾", style = Condensed.copy(fontSize = 15.sp), color = t.accent, maxLines = 1)
                }
                DropdownMenu(more, { more = false }) {
                    DropdownMenuItem(text = { Text(if (showWaterfall) "Hide waterfall" else "Waterfall") }, modifier = Modifier.heightIn(min = Dimens.touch),
                        onClick = { more = false; showWaterfall = !showWaterfall; model.station.store.setMeta("live.waterfall", if (showWaterfall) "1" else "0") })
                    DropdownMenuItem(text = { Text(if (statusOpen) "Hide status" else "Status (radio, logged, details)") }, modifier = Modifier.heightIn(min = Dimens.touch),
                        onClick = { more = false; statusOpen = !statusOpen })
                    if (hudOffered(model)) DropdownMenuItem(text = { Text("HUD (heads-up display)") }, modifier = Modifier.heightIn(min = Dimens.touch).testTag("live.hud"),
                        onClick = { more = false; model.hudOpen = true })
                }
            }
            // Freeze list stops the list moving so a row can be read or tapped; recording goes on and new packets are counted.
            Box(Modifier.heightIn(min = 48.dp).testTag("live.freeze").semantics {
                    contentDescription = if (frozen == null) "Freeze list. Recording continues." else "Resume the live list, $waiting new packets" }
                .clickable { if (frozen == null) { frozen = merged; frozenAt = model.station.clock.wallMs() } else { frozen = null; frozenAt = null } }
                .padding(start = 8.dp), contentAlignment = Alignment.CenterEnd) {
                Text(if (frozen == null) "Freeze list" else if (waiting > 0) "Resume · $waiting new" else "Resume list",
                    style = Condensed.copy(fontSize = 15.sp), color = t.accent, maxLines = 1)
            }
        }
        if (statusOpen) AxLiveStatus(model, engine)
        if (showWaterfall && view != AxLiveView.CHART) waterfall()
        when (view) {
            AxLiveView.EVENTS -> AxPanel(Modifier.weight(1f)) {
                if (events.isEmpty()) Text("No events yet.", fontSize = 14.sp, color = t.secondary, modifier = Modifier.padding(14.dp))
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    items(events) { Text(it, fontSize = 13.sp, fontFamily = MonoFamily, color = t.text, modifier = Modifier.padding(vertical = 4.dp)) }
                }
            }
            AxLiveView.CHART -> AxPanel {
                Column(Modifier.padding(10.dp)) { LiveSignalChart(model, merged.map { (e, o) -> e.radioLabel() to o }) }
            }
            AxLiveView.PACKETS -> {
                val shown = frozen ?: merged
                AxPanel(Modifier.weight(1f)) {
                    AxPacketHeader(multi)
                    Box(Modifier.fillMaxWidth().height(1.dp).background(t.divider))
                    if (shown.isEmpty()) Text("Nothing received yet. Receptions appear here as your radio hears them.", fontSize = 14.sp,
                        color = t.secondary, modifier = Modifier.padding(14.dp))
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(shown) { (rx, o) ->
                            AxPacketRow(model, o, nodes[o.fromNode] ?: rx.nodes.value[o.fromNode], if (multi) letter(rx) else null) { opened = rx to o }
                            Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(1.dp).background(t.divider))
                        }
                    }
                }
                if (!compact) {
                    Text("SNR in dB, rounded · RSSI in dBm · — unknown · tap a row for every field", fontSize = 13.sp, color = t.secondary)
                    AxSecondaryButton("Map and live view", Modifier.fillMaxWidth(), icon = "map") { model.tabRequest = Tab.MAP }
                }
            }
        }
    }
}

/** Column widths of the packet table (dp). */
private object AxCols { const val RX = 32; const val TYPE = 74; const val SNR = 38; const val RSSI = 46; const val HOPS = 36 }

@Composable
private fun AxPacketHeader(multi: Boolean) {
    val t = Ax.tk
    val s = axLabel(12.sp, 0.6.sp)
    Row(Modifier.fillMaxWidth().heightIn(min = 38.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (multi) Text("RX", style = s, color = t.secondary, modifier = Modifier.width(AxCols.RX.dp))
        Text("SENDER / TIME", style = s, color = t.secondary, modifier = Modifier.weight(1f), maxLines = 1)
        Text("TYPE", style = s, color = t.secondary, modifier = Modifier.width(AxCols.TYPE.dp))
        Text("SNR", style = s, color = t.secondary, modifier = Modifier.width(AxCols.SNR.dp), textAlign = TextAlign.End)
        Text("RSSI", style = s, color = t.secondary, modifier = Modifier.width(AxCols.RSSI.dp), textAlign = TextAlign.End)
        Text("HOPS", style = s, color = t.secondary, modifier = Modifier.width(AxCols.HOPS.dp), textAlign = TextAlign.End)
    }
}

/** The receiving radio's letter in a small box: A in the accent, B (and later radios) in the information colour. */
@Composable
internal fun AxRxLetter(c: Char, size: Int = 24) {
    val t = Ax.tk
    val ink = if (c == 'A') t.accent else t.information
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(5.dp)).background(if (c == 'A') t.selectedSurface else ink.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center) {
        Text("$c", style = Condensed.copy(fontSize = (size * 0.62f).sp), color = ink)
    }
}

private fun minus(s: String) = s.replace('-', '−')

/** Whole-dB SNR with a sign ("+3", "−8"); "—" when not reported. */
private fun snrWhole(v: Double?): String = v?.let { val r = it.roundToInt(); minus((if (r > 0) "+" else "") + r) } ?: "—"

@Composable
private fun snrColor(v: Double?): Color = when { v == null -> Ax.tk.secondary; v >= 0 -> Ax.tk.accent; else -> Ax.tk.warning }

private fun nodeName(o: Observation, n: NodeRecord?) = n?.longName?.takeIf { it.isNotBlank() } ?: n?.shortName ?: MeshEnums.nodeId(o.fromNode)

@Composable
private fun AxPacketRow(model: UiModel, o: Observation, n: NodeRecord?, rx: Char?, onOpen: () -> Unit) {
    val t = Ax.tk
    val name = nodeName(o, n)
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Open reception from $name", onClick = onOpen).heightIn(min = 58.dp)
        .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (rx != null) Box(Modifier.width(AxCols.RX.dp)) { AxRxLetter(rx) }
        Column(Modifier.weight(1f).padding(end = 4.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(name, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(model.platform.formatTime(o.rxMs), fontSize = 12.sp, fontFamily = MonoFamily, fontWeight = FontWeight.SemiBold, color = t.secondary, maxLines = 1)
        }
        Text(packetTypeLabel(o.type) + if (o.status == RxStatus.QUEUED_LATE) " (late)" else "", fontSize = 13.sp, color = t.text, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.width(AxCols.TYPE.dp))
        Text(snrWhole(o.snr), fontSize = 14.sp, fontFamily = MonoFamily, fontWeight = FontWeight.Bold, color = snrColor(o.snr), maxLines = 1,
            textAlign = TextAlign.End, modifier = Modifier.width(AxCols.SNR.dp))
        Text(o.rssi?.let { minus(it.toString()) } ?: "—", fontSize = 14.sp, fontFamily = MonoFamily, fontWeight = FontWeight.Bold,
            color = if (o.rssi == null) t.secondary else t.text, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.width(AxCols.RSSI.dp))
        Text(o.hopsAway?.toString() ?: "—", fontSize = 14.sp, fontFamily = MonoFamily, color = t.secondary, maxLines = 1,
            textAlign = TextAlign.End, modifier = Modifier.width(AxCols.HOPS.dp))
    }
}

/** The status the classic screen folds behind More views: radio, channel, logged counts and power. */
@Composable
private fun AxLiveStatus(model: UiModel, engine: SurveyEngine) {
    val radio by engine.radioStatus.collectAsState()
    val stats by engine.stats.collectAsState()
    val m by engine.radioMetrics.collectAsState()
    val info = radio.info
    AxPanel {
        AxValueRow("Radio", "${radioLabel(radio.state)} · ${radio.detail}")
        AxValueRow("Channel", listOfNotNull(info.preset, info.region).joinToString(" · ").ifEmpty { "—" })
        AxValueRow("Node", info.myNodeNum?.let { MeshEnums.nodeId(it) } ?: "—", mono = true)
        AxValueRow("Logged", "${stats.logged} · ${stats.withPosition} with position")
        AxValueRow("Power", m?.batteryText ?: "—", divider = false)
    }
}

/** Frame 20: one reception, every stored field (message text is never stored), and where to see it on the map. */
@Composable
private fun AxReception(model: UiModel, rx: SurveyEngine, o: Observation, n: NodeRecord?, letter: Char?, onBack: () -> Unit) {
    val t = Ax.tk
    PlatformBackHandler(enabled = true, onBack = onBack)
    val path = PairCompare.path(o)
    val by = "${letter ?: rx.radioLabel()}" + (DualSetup.modelName(rx.radio.info)?.let { " · $it" } ?: "")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AxPanel(highlight = true) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("${model.platform.formatTime(o.rxMs)}  /  ${packetTypeLabel(o.type).uppercase()}", style = axLabel(14.sp), color = t.accent, maxLines = 1)
                    Text(nodeName(o, n), style = Condensed.copy(fontSize = 30.sp), color = t.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(when (path) {
                        PairCompare.CopyPath.DIRECT -> "Received directly by $by"
                        PairCompare.CopyPath.RELAYED -> "Received through a repeater by $by"
                        PairCompare.CopyPath.UNKNOWN -> "Received by $by"
                    } + if (o.status == RxStatus.QUEUED_LATE) " · queued, reception time not known" else "", fontSize = 14.sp, color = t.secondary)
                }
                AxIcon("antenna", size = 24.dp, tint = t.accent)
            }
        }
        AxStats(listOf("SNR" to (o.snr?.let { minus((if (it > 0) "+" else "") + fmt(it, 1)) + " dB" } ?: "—"),
            "RSSI" to (o.rssi?.let { minus("$it") + " dBm" } ?: "—"), "Hops" to (o.hopsAway?.toString() ?: "—")))
        AxPanel {
            AxValueRow("Signal path", when (path) { PairCompare.CopyPath.DIRECT -> "Direct"; PairCompare.CopyPath.RELAYED -> "Relayed"
                PairCompare.CopyPath.UNKNOWN -> "Not reported" }, valueColor = if (path == PairCompare.CopyPath.DIRECT) t.accent else t.text)
            AxValueRow("Preset", o.preset ?: "—")
            AxValueRow("Position age", o.positionAgeMs?.let { ageText(it) } ?: "—")
            AxValueRow("Accuracy", o.accuracyM?.let { "±${it.roundToInt()} m" } ?: "—")
            AxValueRow("Position", if (o.lat != null && o.lon != null) "${fmt(o.lat!!, 5)}, ${fmt(o.lon!!, 5)}" else "None at reception", mono = o.lat != null,
                divider = false)
        }
        Text("Survey records omit message text.", fontSize = 14.sp, color = t.secondary)
        val lat = o.lat; val lon = o.lon
        AxPrimaryButton(if (lat != null) "Locate on map" else "No position to locate", Modifier.fillMaxWidth(), icon = "pin", enabled = lat != null && lon != null) {
            if (lat != null && lon != null) { model.mapFollow = false; model.map.centerOn(lat, lon, 16.0); model.tabRequest = Tab.MAP }
        }
        o.heardId?.let { id ->
            // the map's own "heard from" filter: Meshtastic names that node by its last ID byte only, so another node can share it
            val g = Heard.group(id)
            AxSecondaryButton("Map: heard from ${if (path == PairCompare.CopyPath.DIRECT) nodeName(o, n) else g}", Modifier.fillMaxWidth(), icon = "filter") {
                model.mapFilter = model.mapFilter.copy(heardGroups = setOf(g), showHeard = true)
                model.mapFollow = false
                if (lat != null && lon != null) model.map.centerOn(lat, lon)
                model.tabRequest = Tab.MAP
            }
            Text("Shows only receptions heard from $g on the map. A one-byte ID can match more than one node.", fontSize = 13.sp, color = t.secondary)
        }
        AxSection("Every stored field")
        AxPanel {
            val fields = packetFields(model, rx, o, n)
            fields.forEachIndexed { i, (l, v) -> AxFieldRow(l, v, divider = i < fields.lastIndex) }
        }
        AxSecondaryButton("Back to the list", Modifier.fillMaxWidth(), icon = "left", onClick = onBack)
    }
}

private fun ageText(ms: Long): String = when {
    ms < 0 -> "—"
    ms < 60_000 -> "${ms / 1000} s"
    ms < 3_600_000 -> "${ms / 60_000} min"
    else -> "${ms / 3_600_000} h"
}

/** A label and a value that may wrap (for the long stored fields). */
@Composable
private fun AxFieldRow(label: String, value: String, divider: Boolean) {
    val t = Ax.tk
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(label, fontSize = 14.sp, color = t.secondary, modifier = Modifier.width(112.dp))
            Text(value, fontSize = 14.sp, color = t.text, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        }
        if (divider) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(t.divider))
    }
}
