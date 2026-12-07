package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.map.Scales
import meshsurvey.core.model.RxStatus
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.radio.FreqSource
import meshsurvey.core.radio.FrequencyCalc

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MonitorScreen(model: UiModel) {
    val engine = model.engine
    val radio by engine.radioStatus.collectAsState()
    val stats by engine.stats.collectAsState()
    val recent by engine.recent.collectAsState()
    val fix by engine.fix.collectAsState()
    val nodes by engine.nodes.collectAsState()
    val events by engine.events.collectAsState()
    var showEvents by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    val receivers by model.station.receivers.collectAsState()
    var allRadios by remember { mutableStateOf(true) }
    // With several radios, show every radio's receptions merged (newest first), each row tagged with radio and preset.
    // (keyed per radio: the radio list changes while radios connect)
    val lists = ArrayList<Pair<meshsurvey.core.engine.SurveyEngine, List<meshsurvey.core.model.Observation>>>()
    receivers.forEach { e -> androidx.compose.runtime.key(e) { lists += e to e.recent.collectAsState().value } }
    val merged = if (receivers.size > 1 && allRadios) {
        lists.flatMap { (e, l) -> l.map { e to it } }.sortedByDescending { it.second.rxMs }.take(300)
    } else recent.map { engine to it }
    val phone = LocalUiVariant.current == UiVariant.ANDROID
    var opened by remember { mutableStateOf<Pair<meshsurvey.core.engine.SurveyEngine, meshsurvey.core.model.Observation>?>(null) }
    val info = radio.info

    val tight = LocalCompact.current
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    // Short phone screens (landscape): the status card folds away behind a Status chip so packet rows keep the space.
    val short = phone && maxHeight < 420.dp
    var statusOpen by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(if (phone) 12.dp else if (tight) 4.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(if (phone) 8.dp else if (tight) 2.dp else 6.dp)) {
        val compactCard = LocalCompact.current
        if (!short || statusOpen) Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = if (compactCard) 4.dp else 10.dp)) {
                // Always shown: one status line and one summary line. Everything else behind "Details".
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${radioLabel(radio.state)} · ${radio.detail}", fontWeight = FontWeight.Bold, maxLines = if (compactCard) 1 else 2,
                        fontSize = if (compactCard) 13.sp else 15.sp, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = { details = !details }) { Text(if (details) "Less" else "Details") }
                }
                val m0 by engine.radioMetrics.collectAsState()
                Text(listOfNotNull(info.preset, info.myNodeNum?.let { MeshEnums.nodeId(it) }, "logged ${stats.logged}",
                    "with position ${stats.withPosition}", m0?.batteryText?.let { "power $it" }).joinToString(" · "), fontSize = if (compactCard) 11.sp else 13.sp,
                    maxLines = if (compactCard && !details) 1 else 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (details) {
                val fq = remember(info) { FrequencyCalc.from(info) }
                val m by engine.radioMetrics.collectAsState()
                val timing by engine.timing.collectAsState()
                Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Info("Radio", listOfNotNull(info.myNodeNum?.let { MeshEnums.nodeId(it) }, info.linkKind?.label, info.firmware?.let { "firmware $it" },
                        if (info.protocol == meshsurvey.core.radio.MeshProtocol.MESHCORE) "MeshCore (listen-only)" else null).joinToString(" · ").ifEmpty { "not connected" })
                    Info("Channel", listOfNotNull(info.preset, info.region, fq.params?.label).joinToString(" · ").ifEmpty { "unknown" })
                    Info("Frequency", fq.label + if (fq.source == FreqSource.CALCULATED) " (calculated from region, preset and channel name; the radio doesn't report it)" else "")
                    Info("Position", fix?.let { "${gpsLabel(it, engine, model)} · ${fmt(it.lat, 5)}, ${fmt(it.lon, 5)}" } ?: "none yet: receptions are logged without position")
                    if (model.gpsStatus.isNotBlank()) Info("", model.gpsStatus, muted = true)
                    Info("Logged", "${stats.logged} receptions · ${stats.withPosition} with position · ${stats.encrypted} encrypted · ${stats.queuedLate} queued/late" +
                        (if (stats.skippedOwn + stats.skippedMqtt > 0) " · skipped ${stats.skippedOwn} own, ${stats.skippedMqtt} MQTT" else "") +
                        (if (stats.rejectedFixes > 0) " · ${stats.rejectedFixes} GPS fixes rejected" else ""))
                    Info("Airtime", m?.let { "radio transmitting ${it.airUtilTxPct?.let { v -> fmt(v, 1) } ?: "?"} %, channel busy ${it.channelUtilPct?.let { v -> fmt(v, 1) } ?: "?"} %" }
                        ?: "not reported yet")
                    Info("Power", m?.batteryText?.let { "$it (as of ${model.platform.formatTime(m!!.wallMs)})" }
                        ?: "not reported yet (comes with the radio's telemetry, about every 30–60 min)")
                    if (timing.tickGaps > 0 || timing.clockJumps > 0) Info("Timing", "app suspended ${timing.tickGaps}× (longest ${timing.longestGapMs / 1000} s), " +
                        "clock changed ${timing.clockJumps}×; recorded with the data", warn = true)
                    Text("Each row below is the first copy your radio received; firmware drops duplicates before the app sees them.",
                        fontSize = 11.sp, color = Pal.muted)
                }
                }
            }
        }
        // Phone: Packets / Events and the receiving-radio choice as chips, always on screen.
        if (phone) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            androidx.compose.material3.FilterChip(!showEvents, { showEvents = false }, { Text("Packets (${merged.size})") })
            androidx.compose.material3.FilterChip(showEvents, { showEvents = true }, { Text("Events (${events.size})") })
            if (short) androidx.compose.material3.FilterChip(statusOpen, { statusOpen = !statusOpen }, { Text("Status") })
            if (activeReceivers(model).size > 1) {
                androidx.compose.material3.FilterChip(allRadios, { allRadios = true }, { Text("All radios") })
                androidx.compose.material3.FilterChip(!allRadios, { allRadios = false }, { Text("Only ${engine.radioLabel()}") })
            }
        }
        else FlowRow(verticalArrangement = Arrangement.Center, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text((if (LocalCompact.current) "Live" else "Live receptions") + " (${merged.size})", fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 8.dp))
            if (activeReceivers(model).size > 1) TextButton(onClick = { allRadios = !allRadios }) {
                Text(if (allRadios) "Only ${engine.radioLabel()}" else "All radios")
            }
            TextButton(onClick = { showEvents = !showEvents }) { Text(if (showEvents) "Packets" else "Event log (${events.size})") }
        }
        if (showEvents) {
            LazyColumn(Modifier.weight(1f)) { items(events) { Text(it, fontSize = if (phone) 13.sp else 12.sp, fontFamily = FontFamily.Monospace,
                modifier = if (phone) Modifier.padding(vertical = 4.dp) else Modifier) } }
        } else if (phone) {
            // Phone: one packet per row, scrolling vertically; tap for every field.
            val multi = activeReceivers(model).size > 1
            if (merged.isEmpty()) Text("Nothing received yet. Receptions appear here as your radio hears them.", color = Pal.muted)
            LazyColumn(Modifier.weight(1f)) {
                items(merged) { (rxEngine, o) ->
                    PacketRow(model, rxEngine, o, nodes[o.fromNode] ?: rxEngine.nodes.value[o.fromNode], multi) { opened = rxEngine to o }
                    HorizontalDivider(color = Pal.divider)
                }
            }
        } else {
          // The table keeps its column widths and scrolls sideways in narrow windows instead of squeezing or overflowing.
          val multi = activeReceivers(model).size > 1
          val compact = LocalCompact.current
          // Phone width: the columns that matter (who, what, how strong) fit without scrolling; preset/relay/position move to Details.
          val cols = if (compact) listOfNotNull("time" to 68, if (multi) "radio" to 50 else null, "from" to 74, "type" to 80, "RSSI" to 40, "SNR" to 52, "hops" to 34)
              else listOfNotNull("time" to 72, if (multi) "radio" to 70 else null, "preset" to 100, "from" to 120, "type" to 104, "RSSI" to 48,
              "SNR" to 52, "hops" to 44, "relay" to 46, "pos" to 34)
          Box(Modifier.weight(1f).fillMaxWidth().horizontalScroll(rememberScrollState())) {
           Column(Modifier.width((cols.sumOf { it.second } + 8).dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                cols.forEach { (h, w) -> Text(h, fontSize = 11.sp, color = Pal.muted, modifier = Modifier.width(w.dp)) }
            }
            LazyColumn(Modifier.weight(1f)) {
                items(merged) { (rxEngine, o) ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        val name = nodes[o.fromNode]?.shortName ?: rxEngine.nodes.value[o.fromNode]?.shortName ?: MeshEnums.nodeId(o.fromNode)
                        Cell(model.platform.formatTime(o.rxMs), if (compact) 68 else 72)
                        if (multi) Cell(rxEngine.radioLabel(), if (compact) 50 else 70)
                        if (!compact) Cell(o.preset ?: "?", 100)
                        Cell(name, if (compact) 74 else 120)
                        Cell(o.type.name.lowercase().let { if (compact) it.take(9) else it } + if (o.status == RxStatus.QUEUED_LATE) if (compact) "*" else " (late)" else "", if (compact) 80 else 104)
                        Cell(o.rssi?.toString() ?: "?", if (compact) 40 else 48)
                        val snrBg = o.snr?.let { argb(Scales.snr(it)) } ?: Color.Gray
                        Text(o.snr?.let { fmt(it, 1) } ?: "?", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = readableOn(snrBg),
                            modifier = Modifier.width(48.dp).background(snrBg, RoundedCornerShape(3.dp)).padding(horizontal = 3.dp))
                        Box(Modifier.width(4.dp))
                        Cell(o.hopsAway?.toString() ?: "?", if (compact) 34 else 44)
                        if (!compact) {
                            Cell(o.relayByte?.let { it.toString(16).padStart(2, '0') } ?: "–", 46)
                            Cell(if (o.lat != null) "✓" else "–", 34)
                        }
                    }
                    HorizontalDivider(color = Pal.divider)
                }
            }
           }
          }
        }
    }
    opened?.let { (rx, o) -> PacketDetails(model, rx, o, nodes[o.fromNode] ?: rx.nodes.value[o.fromNode]) { opened = null } }
    }
}

/** Phone packet row: who and how strong on the first line; what, when, hops and hardware on the second. */
@Composable
private fun PacketRow(model: UiModel, rx: meshsurvey.core.engine.SurveyEngine, o: meshsurvey.core.model.Observation,
                      n: meshsurvey.core.proto.NodeRecord?, multi: Boolean, onOpen: () -> Unit) {
    val name = n?.longName?.takeIf { it.isNotBlank() } ?: n?.shortName ?: MeshEnums.nodeId(o.fromNode)
    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen).heightIn(min = 56.dp).padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))
            Text(o.rssi?.let { "${minus(it.toString())} dBm" } ?: "RSSI ?", fontSize = 14.sp, fontFamily = FontFamily.Monospace)
            Text(" · ", fontSize = 14.sp, color = Pal.muted)
            val snrBg = o.snr?.let { argb(Scales.snr(it)) } ?: Color.Gray
            Text(o.snr?.let { snrSigned(it) + " dB" } ?: "SNR ?", fontSize = 14.sp, fontFamily = FontFamily.Monospace, color = readableOn(snrBg),
                modifier = Modifier.background(snrBg, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp))
        }
        Text(listOfNotNull(packetTypeLabel(o.type) + if (o.status == RxStatus.QUEUED_LATE) " (late)" else "", model.platform.formatTime(o.rxMs),
            o.hopsAway?.let { if (it == 0) "direct" else if (it == 1) "1 hop" else "$it hops" }, if (multi) "via ${rx.radioLabel()}" else null,
            n?.hwModel?.let { MeshEnums.hwModelName(it).replace('_', ' ') }).joinToString(" · "),
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = Pal.muted, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

private fun minus(s: String) = s.replace('-', '−')
private fun snrSigned(v: Double) = minus((if (v > 0) "+" else "") + fmt(v, 1))

/** "Node info", "Position", "Store & forward": readable packet types for the phone rows and details. */
fun packetTypeLabel(t: meshsurvey.core.model.PacketType): String = when (t) {
    meshsurvey.core.model.PacketType.NODEINFO -> "Node info"
    meshsurvey.core.model.PacketType.NEIGHBORINFO -> "Neighbor info"
    meshsurvey.core.model.PacketType.MAP_REPORT -> "Map report"
    meshsurvey.core.model.PacketType.RANGE_TEST -> "Range test"
    meshsurvey.core.model.PacketType.STORE_FORWARD -> "Store & forward"
    meshsurvey.core.model.PacketType.DETECTION_SENSOR -> "Detection sensor"
    meshsurvey.core.model.PacketType.SURVEY_TEST -> "Survey test"
    else -> t.name.lowercase().replaceFirstChar { it.uppercase() }
}

/** Phone packet details: every stored field of the reception (message text is never stored). Back or Done closes it. */
@Composable
private fun PacketDetails(model: UiModel, rx: meshsurvey.core.engine.SurveyEngine, o: meshsurvey.core.model.Observation,
                          n: meshsurvey.core.proto.NodeRecord?, onClose: () -> Unit) {
    PlatformBackHandler(enabled = true, onBack = onClose)
    Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(onClick = onClose)) {
        androidx.compose.material3.Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = 560.dp).clickable(enabled = false) {},
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
            Column(Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(n?.longName?.takeIf { it.isNotBlank() } ?: n?.shortName ?: MeshEnums.nodeId(o.fromNode),
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 2)
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Info("From", listOfNotNull(n?.shortName, MeshEnums.nodeId(o.fromNode), n?.hwModel?.let { MeshEnums.hwModelName(it).replace('_', ' ') }).joinToString(" · "))
                    Info("Type", packetTypeLabel(o.type) + (o.portnum?.let { " (port $it)" } ?: "") + if (o.status == RxStatus.QUEUED_LATE) " · queued/late" else "")
                    Info("Received", model.platform.formatDateTime(o.rxMs))
                    Info("Radio", listOfNotNull(rx.radioLabel(), o.preset, o.region).joinToString(" · "))
                    Info("Signal", listOfNotNull(o.rssi?.let { "RSSI ${minus(it.toString())} dBm" }, o.snr?.let { "SNR ${snrSigned(it)} dB" }).joinToString(" · ").ifEmpty { "not reported" })
                    Info("Hops", listOfNotNull(o.hopsAway?.let { if (it == 0) "heard directly" else "$it away" },
                        if (o.hopStart != null && o.hopLimit != null) "start ${o.hopStart}, left ${o.hopLimit}" else null).joinToString(" · ").ifEmpty { "unknown" })
                    Info("Relay byte", o.relayByte?.let { it.toString(16).padStart(2, '0') + " (last byte of the relaying node, not resolved)" } ?: "–")
                    o.heardId?.let { Info("Heard from", it) }
                    Info("Position", if (o.lat != null) "${fmt(o.lat!!, 5)}, ${fmt(o.lon!!, 5)}" + (o.accuracyM?.let { " ±${it.toInt()} m" } ?: "") +
                        (o.fixSource?.let { " · $it" } ?: "") else "none at reception")
                    Info("Packet", listOfNotNull("id " + o.packetId.toString(16), o.channel?.let { "channel $it" }, o.payloadLen?.let { "$it bytes" }).joinToString(" · "))
                    o.summary?.let { Info("Summary", it) }
                }
            }
        }
    }
}

@Composable
private fun Cell(s: String, w: Int) = Text(s, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1, modifier = Modifier.width(w.dp))

/** One label/value line of the status details. */
@Composable
private fun Info(label: String, value: String, muted: Boolean = false, warn: Boolean = false) {
    Row {
        Text(label, fontSize = 12.sp, color = Pal.muted, modifier = Modifier.width(76.dp))
        Text(value, fontSize = if (muted) 11.sp else 13.sp, color = when { warn -> Pal.warn; muted -> Pal.muted; else -> androidx.compose.ui.graphics.Color.Unspecified },
            modifier = Modifier.weight(1f))
    }
}
