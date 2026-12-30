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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
fun MonitorScreen(model: UiModel, /** Windows split view: shown beside the map. */ embedded: Boolean = false) {
    val engine = model.engine
    val radio by engine.radioStatus.collectAsState()
    val stats by engine.stats.collectAsState()
    val recent by engine.recent.collectAsState()
    val fix by engine.fix.collectAsState()
    val nodes by engine.nodes.collectAsState()
    val events by engine.events.collectAsState()
    var showEvents by remember { mutableStateOf(false) }
    // phone: the Chart segment (Astra pack 14) shows the signal chart in place of the list
    var phoneChart by remember { mutableStateOf(false) }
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
    // Freeze list (phone): the rows as they were when frozen; arrivals newer than the newest frozen row are counted
    var frozen by remember { mutableStateOf<List<Pair<meshsurvey.core.engine.SurveyEngine, meshsurvey.core.model.Observation>>?>(null) }
    val waiting = frozen?.let { f -> val top = f.maxOfOrNull { it.second.rxMs } ?: Long.MIN_VALUE; merged.count { it.second.rxMs > top } } ?: 0
    val info = radio.info

    val tight = LocalCompact.current
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    // Short phone screens (landscape): the status card folds away behind a Status chip so packet rows keep the space.
    // (the Windows split view folds it away too: the receptions pane beside the map is narrow)
    val short = (phone && maxHeight < 420.dp) || embedded
    // Astra frames 19–21 on a phone held upright (the landscape and split views keep the classic layout)
    if (phone && Ax.on && !short) { AxLivePackets(model) { LiveWaterfall(model) }; return@BoxWithConstraints }
    // Phone redesign (Astra pack 14): the status card folds away on a phone too (the status bar shows logging and GPS);
    // More views → Status opens it
    val folded = short || phone
    var statusOpen by remember { mutableStateOf(false) }
    // the live signal chart: on unless switched off (remembered), and folded away in the narrow split view and short screens
    var chart by remember { mutableStateOf(model.station.store.getMeta("live.chart") != "0") }
    fun setChart(on: Boolean) { chart = on; model.station.store.setMeta("live.chart", if (on) "1" else "0") }
    val chartShown = chart && !short
    // the signal waterfall: direct copies of the last 15 minutes in 20 s slices, off until switched on (remembered)
    var waterfall by remember { mutableStateOf(model.station.store.getMeta("live.waterfall") == "1") }
    fun setWaterfall(on: Boolean) { waterfall = on; model.station.store.setMeta("live.waterfall", if (on) "1" else "0") }
    val waterfallShown = waterfall && !short
    Column(Modifier.fillMaxSize().padding(if (phone) 12.dp else if (tight) 4.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(if (phone) 8.dp else if (tight) 2.dp else 6.dp)) {
        val compactCard = LocalCompact.current
        if (!folded || statusOpen) Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = if (compactCard) 4.dp else 10.dp)) {
                // Always shown: one status line and one summary line. Everything else behind "Details".
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${radioLabel(radio.state)} · ${radio.detail}", fontWeight = FontWeight.Bold, maxLines = if (compactCard) 1 else 2,
                        fontSize = if (compactCard) 13.sp else 15.sp, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = { details = !details }) { Text(if (details) "Less" else "Details") }
                }
                ConnectProgressView(radio.progress, compact = compactCard)
                val m0 by engine.radioMetrics.collectAsState()
                if (phone) Text(listOfNotNull(info.preset, info.myNodeNum?.let { MeshEnums.nodeId(it) }, "logged ${stats.logged}",
                    "with position ${stats.withPosition}", m0?.batteryText?.let { "power $it" }).joinToString(" · "), fontSize = if (compactCard) 11.sp else 13.sp,
                    maxLines = if (compactCard && !details) 1 else 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                // Windows: the numbers as a compact strip of live statistics (the receptions shown below, newest 300)
                else LiveStatsStrip(model, merged.map { it.second }, stats, listOfNotNull(info.preset, info.myNodeNum?.let { MeshEnums.nodeId(it) },
                    m0?.batteryText?.let { "power $it" }).joinToString(" · "))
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
        // Phone: Packets / Events / Chart and the receiving-radio choice as chips, always on screen; then Freeze list and More views.
        if (phone) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // three views, one at a time (Astra pack 14): the list, the event log, or the signal chart
            androidx.compose.material3.FilterChip(!showEvents && !phoneChart, { showEvents = false; phoneChart = false }, { Text("Packets (${merged.size})") }, Modifier.heightIn(min = Dimens.touch))
            androidx.compose.material3.FilterChip(showEvents, { showEvents = true; phoneChart = false }, { Text("Events (${events.size})") }, Modifier.heightIn(min = Dimens.touch))
            if (!short) androidx.compose.material3.FilterChip(phoneChart, { phoneChart = true; showEvents = false }, { Text("Chart") }, Modifier.heightIn(min = Dimens.touch))
            if (activeReceivers(model).size > 1) {
                androidx.compose.material3.FilterChip(allRadios, { allRadios = true }, { Text("All radios") })
                androidx.compose.material3.FilterChip(!allRadios, { allRadios = false }, { Text("Only ${engine.radioLabel()}") })
            }
        }
        if (phone) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // Freeze list stops the list moving so a row can be read or tapped; recording goes on and new packets wait
            // above (counted on the key); Resume jumps back to the newest. It never stops a survey (that is Stop).
            if (!showEvents && !phoneChart) TextButton(onClick = { frozen = if (frozen == null) merged else null },
                modifier = Modifier.heightIn(min = Dimens.touch).testTag("live.freeze").semantics {
                    contentDescription = if (frozen == null) "Freeze list. Recording continues." else "Resume the live list, $waiting new packets" }) {
                Text(if (frozen == null) "❚❚  FREEZE LIST" else "▶  RESUME · $waiting NEW", style = Condensed, fontSize = 15.sp, letterSpacing = 1.sp)
            }
            Box(Modifier.weight(1f))
            // Phone redesign: the rarer views (Waterfall, HUD, the status panel) sit behind one key
            var moreViews by remember { mutableStateOf(false) }
            val hud = hudOffered(model)
            Box {
                OutlinedButton(onClick = { moreViews = true }, modifier = Modifier.heightIn(min = Dimens.touch).testTag("live.more")) {
                    Text((if (waterfall) "WATERFALL" else if (statusOpen) "STATUS" else "MORE VIEWS") + "  ▾", style = Condensed, fontSize = 15.sp, letterSpacing = 1.sp)
                }
                androidx.compose.material3.DropdownMenu(moreViews, onDismissRequest = { moreViews = false }) {
                    if (!short) androidx.compose.material3.DropdownMenuItem(text = { Text(if (waterfall) "Hide waterfall" else "Waterfall") },
                        onClick = { moreViews = false; setWaterfall(!waterfall) }, modifier = Modifier.heightIn(min = Dimens.touch))
                    androidx.compose.material3.DropdownMenuItem(text = { Text(if (statusOpen) "Hide status" else "Status (radio, logged, details)") },
                        onClick = { moreViews = false; statusOpen = !statusOpen }, modifier = Modifier.heightIn(min = Dimens.touch))
                    if (hud) androidx.compose.material3.DropdownMenuItem(text = { Text("HUD (heads-up display)") },
                        onClick = { moreViews = false; model.hudOpen = true }, modifier = Modifier.heightIn(min = Dimens.touch).testTag("live.hud"))
                }
            }
        }
        else FlowRow(verticalArrangement = Arrangement.Center, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text((if (LocalCompact.current) "Live" else "Live receptions") + " (${merged.size})", fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 8.dp))
            if (activeReceivers(model).size > 1) TextButton(onClick = { allRadios = !allRadios }) {
                Text(if (allRadios) "Only ${engine.radioLabel()}" else "All radios")
            }
            TextButton(onClick = { showEvents = !showEvents }) { Text(if (showEvents) "Packets" else "Event log (${events.size})") }
            if (!short) TextButton(onClick = { setChart(!chart) }) { Text(if (chart) "Hide signal chart" else "Signal chart") }
            if (!short) TextButton(onClick = { setWaterfall(!waterfall) }) { Text(if (waterfall) "Hide waterfall" else "Waterfall") }
            if (short) TextButton(onClick = { statusOpen = !statusOpen }) { Text(if (statusOpen) "Hide status" else "Status") }
            if (hudOffered(model)) TextButton(onClick = { model.hudOpen = true }, modifier = Modifier.testTag("live.hud")) { Text("HUD") }
        }
        if (if (phone) phoneChart && !short else chartShown && !showEvents) Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp)) { LiveSignalChart(model, merged.map { (e, o) -> e.radioLabel() to o }) }
        }
        if (waterfallShown && !showEvents && !(phone && phoneChart)) LiveWaterfall(model)
        if (showEvents) {
            LazyColumn(Modifier.weight(1f)) { items(events) { Text(it, fontSize = if (phone) 13.sp else 12.sp, fontFamily = MonoFamily,
                modifier = if (phone) Modifier.padding(vertical = 4.dp) else Modifier) } }
        } else if (phone && phoneChart && !short) {
            // Chart view: the chart above is the whole view
        } else if (phone) {
            // Phone: one packet per row, scrolling vertically; tap for every field.
            val multi = activeReceivers(model).size > 1
            val shown = frozen ?: merged
            if (shown.isEmpty()) Text("Nothing received yet. Receptions appear here as your radio hears them.", color = Pal.muted)
            LazyColumn(Modifier.weight(1f)) {
                items(shown) { (rxEngine, o) ->
                    PacketRow(model, rxEngine, o, nodes[o.fromNode] ?: rxEngine.nodes.value[o.fromNode], multi) { opened = rxEngine to o }
                    HorizontalDivider(color = Pal.divider)
                }
            }
        } else {
            DesktopPacketTable(model, merged, nodes, activeReceivers(model).size > 1, Modifier.weight(1f).fillMaxWidth())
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
            Text(o.rssi?.let { "${minus(it.toString())} dBm" } ?: "RSSI ?", fontSize = 14.sp, fontFamily = MonoFamily)
            Text(" · ", fontSize = 14.sp, color = Pal.muted)
            val snrBg = o.snr?.let { argb(Scales.snr(it)) } ?: Color.Gray
            Text(o.snr?.let { snrSigned(it) + " dB" } ?: "SNR ?", fontSize = 14.sp, fontFamily = MonoFamily, color = readableOn(snrBg),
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
                    packetFields(model, rx, o, n).forEach { (l, v) -> Info(l, v) }
                }
            }
        }
    }
}

@Composable
private fun Cell(s: String, w: Int) = Text(s, fontSize = 12.sp, fontFamily = MonoFamily, maxLines = 1, modifier = Modifier.width(w.dp))

/** One label/value line of the status details. */
@Composable
private fun Info(label: String, value: String, muted: Boolean = false, warn: Boolean = false) {
    Row {
        Text(label, fontSize = 12.sp, color = Pal.muted, modifier = Modifier.width(76.dp))
        Text(value, fontSize = if (muted) 11.sp else 13.sp, color = when { warn -> Pal.warn; muted -> Pal.muted; else -> androidx.compose.ui.graphics.Color.Unspecified },
            modifier = Modifier.weight(1f))
    }
}

/** Every stored field of a reception, label and value (message text is never stored). Phone sheet, Windows panel and copy. */
fun packetFields(model: UiModel, rx: meshsurvey.core.engine.SurveyEngine, o: meshsurvey.core.model.Observation,
                 n: meshsurvey.core.proto.NodeRecord?): List<Pair<String, String>> = listOfNotNull(
    "From" to listOfNotNull(n?.shortName, MeshEnums.nodeId(o.fromNode), n?.hwModel?.let { MeshEnums.hwModelName(it).replace('_', ' ') }).joinToString(" · "),
    n?.longName?.takeIf { it.isNotBlank() }?.let { "Name" to it },
    "Type" to packetTypeLabel(o.type) + (o.portnum?.let { " (port $it)" } ?: "") + if (o.status == RxStatus.QUEUED_LATE) " · queued/late" else "",
    "Received" to model.platform.formatDateTime(o.rxMs),
    "Radio" to listOfNotNull(rx.radioLabel(), o.preset, o.region).joinToString(" · "),
    "Signal" to listOfNotNull(o.rssi?.let { "RSSI ${minus(it.toString())} dBm" }, o.snr?.let { "SNR ${snrSigned(it)} dB" }).joinToString(" · ").ifEmpty { "not reported" },
    "Hops" to listOfNotNull(o.hopsAway?.let { if (it == 0) "heard directly" else "$it away" },
        if (o.hopStart != null && o.hopLimit != null) "start ${o.hopStart}, left ${o.hopLimit}" else null).joinToString(" · ").ifEmpty { "unknown" },
    "Relay byte" to (o.relayByte?.let { it.toString(16).padStart(2, '0') + " (last byte of the relaying node, not resolved)" } ?: "–"),
    o.heardId?.let { "Heard from" to it },
    "Position" to if (o.lat != null) "${fmt(o.lat!!, 5)}, ${fmt(o.lon!!, 5)}" + (o.accuracyM?.let { " ±${it.toInt()} m" } ?: "") +
        (o.fixSource?.let { " · $it" } ?: "") else "none at reception",
    "Packet" to listOfNotNull("id " + o.packetId.toString(16), o.channel?.let { "channel $it" }, o.payloadLen?.let { "$it bytes" }).joinToString(" · "),
    o.summary?.let { "Summary" to it },
) + if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) inspectFields(model, rx, o, n) else emptyList()

/**
 * Field Edition packet inspector lines: who it was for, hops used, which known nodes the relay byte could be, other copies of the
 * same packet heard here, time on the air and distance from the sender's last reported position. All from stored fields.
 */
private fun inspectFields(model: UiModel, rx: meshsurvey.core.engine.SurveyEngine, o: meshsurvey.core.model.Observation,
                          n: meshsurvey.core.proto.NodeRecord?): List<Pair<String, String>> {
    val nodes = rx.nodes.value
    val pi = meshsurvey.core.toolkit.PacketInspect
    val relays = pi.relayCandidates(o.relayByte, nodes.values, excluding = o.fromNode)
    val copies = pi.copies(o, rx.recent.value)
    return listOfNotNull(
        "To" to pi.destination(o, nodes, MeshEnums::nodeId),
        pi.hopsUsed(o)?.let { h -> "Hops used" to (if (h == 0) "none: heard straight from the sender" else "$h" +
            (o.hopLimit?.let { l -> ", could go $l more" } ?: "")) },
        o.relayByte?.let { "Relay could be" to (if (relays.isEmpty()) "no known node ends in ${it.toString(16).padStart(2, '0')}"
            else relays.take(4).joinToString(", ") { r -> r.longName ?: r.shortName ?: MeshEnums.nodeId(r.num) } +
                if (relays.size > 1) " (only the last byte is sent, so it can't say which)" else "") },
        if (copies.size > 1) "Copies heard" to "${copies.size}: " + copies.joinToString(", ") { c ->
            (if (c.afterMs == 0L) "first" else "+${c.afterMs} ms") + (c.o.snr?.let { " at ${snrSigned(it)} dB" } ?: "") } else null,
        pi.airtimeMs(o)?.let { "On the air" to "about ${it.toInt()} ms" },
        pi.distanceKm(o, n)?.let { "From the sender" to "${fmt(it, 1)} km in a straight line from its last reported position" },
    )
}

/** The signal waterfall card: reads the last 15 minutes from the log every 20 seconds (off the UI thread). */
@Composable
internal fun LiveWaterfall(model: UiModel) {
    val store = model.station.store
    var w by remember { mutableStateOf<meshsurvey.ui.studies.Waterfall.Result?>(null) }
    // Packet waterfall (instrument view): offered beside the SNR ridges while its switch in Settings > Appearance is on
    val offered = model.instruments.shown(meshsurvey.ui.instruments.Instrument.WATERFALL, model.visual.level)
    var packets by remember { mutableStateOf(store.getMeta("live.waterfall.mode") != "ridges") }
    fun setMode(p: Boolean) { packets = p; store.setMeta("live.waterfall.mode", if (p) "packets" else "ridges") }
    // the SNR ridges poll only while they are the mode shown (the packet waterfall polls for itself)
    val ridgesShown = !(offered && packets)
    androidx.compose.runtime.LaunchedEffect(store, ridgesShown) {
        while (ridgesShown) {
            val now = model.station.clock.wallMs()
            w = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                meshsurvey.ui.studies.Waterfall.build(store.observations(meshsurvey.core.store.ObsFilter(fromMs = now - meshsurvey.ui.studies.Waterfall.WINDOW_MS, toMs = now)), now)
            }
            kotlinx.coroutines.delay(meshsurvey.ui.studies.Waterfall.SLICE_MS)
        }
    }
    if (offered) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        androidx.compose.material3.FilterChip(packets, { setMode(true) }, { Text("Packets") }, Modifier.heightIn(min = Dimens.touch).testTag("waterfall.mode.packets"))
        androidx.compose.material3.FilterChip(!packets, { setMode(false) }, { Text("SNR ridges") }, Modifier.heightIn(min = Dimens.touch).testTag("waterfall.mode.ridges"))
    }
    if (offered && packets) PacketWaterfallLive(model)
    else w?.let { meshsurvey.ui.studies.WaterfallStudy(it, model.reducedMotion, Modifier.fillMaxWidth()) }
}

/** The packet waterfall, read from the log (every radio, the whole span) every 2 s off the UI thread. Reads only. */
@Composable
private fun PacketWaterfallLive(model: UiModel) {
    val store = model.station.store
    val receivers by model.station.receivers.collectAsState()
    var span by remember { mutableStateOf(meshsurvey.ui.instruments.PacketWaterfall.Span.entries.firstOrNull { it.name == store.getMeta("live.waterfall.span") }
        ?: meshsurvey.ui.instruments.PacketWaterfall.Span.SHORT) }
    var w by remember { mutableStateOf<meshsurvey.ui.instruments.PacketWaterfall.Result?>(null) }
    androidx.compose.runtime.LaunchedEffect(store, span, receivers) {
        while (true) {
            val now = model.station.clock.wallMs()
            val radios = receivers.mapNotNull { it.radioStatus.value.info.myNodeNum }
            w = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val obs = store.observations(meshsurvey.core.store.ObsFilter(fromMs = now - span.windowMs, toMs = now))
                meshsurvey.ui.instruments.PacketWaterfall.build(obs.map { o -> radios.indexOf(o.receiverNode).coerceAtLeast(0) to o }, now, span)
            }
            kotlinx.coroutines.delay(2_000)
        }
    }
    w?.let { meshsurvey.ui.instruments.PacketWaterfallView(it, model.instruments, { s -> span = s; store.setMeta("live.waterfall.span", s.name) }) }
}
