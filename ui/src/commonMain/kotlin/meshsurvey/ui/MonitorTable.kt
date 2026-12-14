package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.log.LoggerStats
import meshsurvey.core.map.Scales
import meshsurvey.core.model.Observation
import meshsurvey.core.model.RxStatus
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.proto.NodeRecord
import meshsurvey.core.status.LiveStats
import meshsurvey.core.status.TableLayout

/** Below this width the details of a selected packet open in a dialog instead of a panel beside the table. */
private val PANEL_MIN_WIDTH = 900.dp
private val PANEL_WIDTH = 340.dp

/** The Windows packet table's columns: lower priority stays longer as the window narrows; weighted columns take the spare width. */
private fun monitorColumns(multi: Boolean) = listOfNotNull(
    TableLayout.Col("time", 72, priority = 0),
    TableLayout.Col("from", 96, 2.2f, priority = 1),
    TableLayout.Col("type", 92, 1f, priority = 2),
    TableLayout.Col("SNR", 58, priority = 3),
    TableLayout.Col("RSSI", 50, priority = 4),
    TableLayout.Col("hops", 44, priority = 5),
    if (multi) TableLayout.Col("radio", 64, 0.4f, priority = 6) else null,
    TableLayout.Col("preset", 92, 0.5f, priority = 7),
    TableLayout.Col("pos", 36, priority = 8),
    TableLayout.Col("relay", 46, priority = 9),
)

/**
 * Windows packet table: the columns fill the window (the least important drop out as it narrows, no sideways scrolling),
 * rows can be selected, and the selected packet's every field shows in a panel beside the table on wide windows or in a
 * dialog otherwise. The text there can be selected and copied.
 */
@Composable
fun DesktopPacketTable(model: UiModel, merged: List<Pair<SurveyEngine, Observation>>, nodes: Map<Long, NodeRecord>, multi: Boolean, modifier: Modifier) {
    var picked by remember { mutableStateOf<Pair<SurveyEngine, Observation>?>(null) }
    // screen renders open one row to show the panel
    LaunchedEffect(merged.isNotEmpty()) { model.monitorSelectRow?.let { i -> merged.getOrNull(i)?.let { picked = it; model.monitorSelectRow = null } } }
    val cs = MaterialTheme.colorScheme
    BoxWithConstraints(modifier) {
        val showPanel = picked != null && maxWidth >= PANEL_MIN_WIDTH
        Row(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                // minimum widths grow with the system text size, so large text drops columns instead of cutting values off
                val fs = androidx.compose.ui.platform.LocalDensity.current.fontScale
                val placed = remember(maxWidth, multi, fs) {
                    TableLayout.fit(monitorColumns(multi).map { it.copy(minDp = (it.minDp * fs).toInt()) }, maxWidth.value.toInt() - 8)
                }
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp)) {
                        placed.forEach { p -> Text(p.key, fontSize = 11.sp, color = Pal.muted, maxLines = 1, modifier = Modifier.width(p.widthDp.dp)) }
                    }
                    HorizontalDivider(color = Pal.divider)
                    if (merged.isEmpty()) Text("Nothing received yet. Receptions appear here as your radio hears them.", color = Pal.muted,
                        fontSize = 13.sp, modifier = Modifier.padding(8.dp))
                    LazyColumn(Modifier.weight(1f)) {
                        itemsIndexed(merged) { _, (rxEngine, o) ->
                            val sel = picked?.let { it.first === rxEngine && it.second == o } == true
                            Row(Modifier.fillMaxWidth().background(if (sel) cs.secondaryContainer else Color.Transparent)
                                .clickable { picked = if (sel) null else rxEngine to o }.heightIn(min = 26.dp).padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                val n = nodes[o.fromNode] ?: rxEngine.nodes.value[o.fromNode]
                                placed.forEach { p -> PacketCell(model, p, rxEngine, o, n, if (sel) cs.onSecondaryContainer else Color.Unspecified) }
                            }
                            HorizontalDivider(color = Pal.divider)
                        }
                    }
                }
            }
            val pk = picked
            if (showPanel && pk != null) {
                VerticalDivider(color = Pal.divider)
                PacketPanel(model, pk.first, pk.second, nodes[pk.second.fromNode] ?: pk.first.nodes.value[pk.second.fromNode],
                    Modifier.width(PANEL_WIDTH).fillMaxHeight()) { picked = null }
            }
        }
        val pk = picked
        if (pk != null && !showPanel) PacketDialog(model, pk.first, pk.second, nodes[pk.second.fromNode] ?: pk.first.nodes.value[pk.second.fromNode]) { picked = null }
    }
}

@Composable
private fun PacketCell(model: UiModel, p: TableLayout.Placed, rx: SurveyEngine, o: Observation, n: NodeRecord?, color: Color) {
    val w = Modifier.width(p.widthDp.dp)
    @Composable fun cell(s: String) = Text(s, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis,
        color = color, modifier = w.padding(end = 4.dp))
    when (p.key) {
        "time" -> cell(model.platform.formatTime(o.rxMs))
        "radio" -> cell(rx.radioLabel())
        "preset" -> cell(o.preset ?: "?")
        // a wide column shows the long name too
        "from" -> cell((n?.shortName ?: MeshEnums.nodeId(o.fromNode)) +
            (n?.longName?.takeIf { it.isNotBlank() && p.widthDp >= 150 }?.let { " · $it" } ?: ""))
        "type" -> cell(packetTypeLabel(o.type) + if (o.status == RxStatus.QUEUED_LATE) " (late)" else "")
        "RSSI" -> cell(o.rssi?.toString() ?: "?")
        "SNR" -> Box(w) {
            val snrBg = o.snr?.let { argb(Scales.snr(it)) } ?: Color.Gray
            Text(o.snr?.let { fmt(it, 1) } ?: "?", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = readableOn(snrBg), maxLines = 1,
                modifier = Modifier.width((p.widthDp - 8).dp).background(snrBg, RoundedCornerShape(3.dp)).padding(horizontal = 3.dp))
        }
        "hops" -> cell(o.hopsAway?.toString() ?: "?")
        "relay" -> cell(o.relayByte?.let { it.toString(16).padStart(2, '0') } ?: "–")
        "pos" -> cell(if (o.lat != null) "✓" else "–")
        else -> cell("")
    }
}

/** All fields of one reception as plain lines, for the clipboard. */
private fun fieldsText(fields: List<Pair<String, String>>) = fields.joinToString("\n") { (l, v) -> "$l: $v" }

/** Field Edition linked selection: jump from a packet to the map square where it was heard (the map's own selection). */
private fun showOnMap(model: UiModel, o: Observation) {
    val lat = o.lat ?: return; val lon = o.lon ?: return
    model.map.centerOn(lat, lon, model.map.zoom.coerceAtLeast(14.0))
    model.mapSelectAt = lat to lon
    if (!model.splitView) model.tabRequest = Tab.MAP
}

private fun canShowOnMap(o: Observation) = meshsurvey.core.toolkit.BuildVariant.toolkitPrealpha && o.lat != null && o.lon != null

/** Windows: the selected packet beside the table. The text can be selected; Copy puts every field on the clipboard. */
@Composable
private fun PacketPanel(model: UiModel, rx: SurveyEngine, o: Observation, n: NodeRecord?, modifier: Modifier, onClose: () -> Unit) {
    val fields = packetFields(model, rx, o, n)
    val clip = LocalClipboardManager.current
    Column(modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(n?.longName?.takeIf { it.isNotBlank() } ?: n?.shortName ?: MeshEnums.nodeId(o.fromNode), fontWeight = FontWeight.Bold,
                fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (canShowOnMap(o)) TextButton(onClick = { showOnMap(model, o) }) { Text("On map") }
            TextButton(onClick = { clip.setText(AnnotatedString(fieldsText(fields))) }) { Text("Copy") }
            TextButton(onClick = onClose) { Text("Close") }
        }
        SelectionContainer(Modifier.weight(1f)) { FieldList(fields, Modifier.verticalScroll(rememberScrollState())) }
    }
}

/** Narrow windows (and the split view): the selected packet in a dialog, selectable and copyable like the panel. */
@Composable
private fun PacketDialog(model: UiModel, rx: SurveyEngine, o: Observation, n: NodeRecord?, onClose: () -> Unit) {
    val fields = packetFields(model, rx, o, n)
    val clip = LocalClipboardManager.current
    AlertDialog(onDismissRequest = onClose,
        title = { Text(n?.longName?.takeIf { it.isNotBlank() } ?: n?.shortName ?: MeshEnums.nodeId(o.fromNode), maxLines = 2) },
        text = { SelectionContainer { FieldList(fields, Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) } },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        dismissButton = { Row {
            if (canShowOnMap(o)) TextButton(onClick = { onClose(); showOnMap(model, o) }) { Text("Show on map") }
            TextButton(onClick = { clip.setText(AnnotatedString(fieldsText(fields))) }) { Text("Copy all") } } })
}

@Composable
private fun FieldList(fields: List<Pair<String, String>>, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        fields.forEach { (l, v) ->
            Column {
                Text(l, fontSize = 11.sp, color = Pal.muted)
                Text(v, fontSize = 13.sp)
            }
        }
    }
}

/**
 * Windows: compact live statistics under the radio's status line: totals from the logger, and direct share, median SNR and
 * packets per minute from the receptions on screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveStatsStrip(model: UiModel, recent: List<Observation>, stats: LoggerStats, lead: String) {
    // the per-minute rate counts back from now, so refresh it while nothing new arrives
    var now by remember { mutableStateOf(model.station.clock.wallMs()) }
    LaunchedEffect(Unit) { while (true) { delay(5_000); now = model.station.clock.wallMs() } }
    val s = remember(recent, now) { LiveStats.summarize(recent.map { LiveStats.Rx(it.rxMs, it.hopsAway, it.snr) }, maxOf(now, recent.firstOrNull()?.rxMs ?: 0L)) }
    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (lead.isNotBlank()) Text(lead, fontSize = 12.sp, color = Pal.muted, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 4.dp))
        StatTile("logged", stats.logged.toString())
        StatTile("with position", stats.withPosition.toString())
        StatTile("encrypted", stats.encrypted.toString())
        StatTile("direct", s.directPct?.let { "$it %" } ?: "–")
        StatTile("median SNR", s.medianSnr?.let { fmt(it, 1) + " dB" } ?: "–")
        StatTile("per min", fmt(s.perMinute, 1))
    }
}

@Composable
private fun StatTile(label: String, value: String) {
    Row(Modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, maxLines = 1)
        Text(" $label", fontSize = 11.sp, color = Pal.muted, maxLines = 1)
    }
}
