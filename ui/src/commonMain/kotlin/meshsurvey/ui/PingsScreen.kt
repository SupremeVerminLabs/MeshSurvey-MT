package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.probe.ProbeOutcome
import meshsurvey.core.probe.ProbeResult
import meshsurvey.core.radio.MeshCoreTx
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.RadioClient
import meshsurvey.core.radio.RadioState

/**
 * Active probes for the radio selected in the top bar. MeshCore: #wardriving TX ping, discovery and trace (like MeshMapper).
 * Meshtastic: pings on the app's own private channel, and traceroute to a node. Nothing transmits until a button is pressed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PingsScreen(model: UiModel) {
    val engine = model.engine
    val radio by engine.radioStatus.collectAsState()
    val st by engine.probes.state.collectAsState()
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    val ready = radio.state == RadioState.READY
    val mc = radio.info.protocol == MeshProtocol.MESHCORE
    val phone = LocalCompact.current
    // Look the channel up whenever a radio becomes ready or the selection changes.
    LaunchedEffect(engine, ready, radio.info.protocol) { if (ready) engine.probes.checkChannel() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (phone) Text("Pings", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
        Text(if (mc) "MeshCore radio ${engine.radioLabel()}: a TX ping floods #wardriving and records which repeaters echo it; " +
            "discovery asks nearby repeaters directly (zero hops); trace tests one repeater. Modelled on MeshMapper."
            else "Meshtastic radio ${engine.radioLabel()}: a channel ping goes out on this app's own private channel, and the radio " +
            "reports whether a neighbour repeated it (not which one). Traceroute shows the route and SNR to a node you pick.",
            fontSize = 13.sp)
        if (meshsurvey.core.toolkit.BuildVariant.toolkitPrealpha) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Switch(model.showLastPing, { model.updateShowLastPing(it) })
            Column {
                Text("Show the last ping on the map")
                Text("The three strongest answers to your newest ping or discovery, how long ago, and your own names for nodes.",
                    fontSize = 12.sp, color = Pal.muted)
            }
        }
        if (!ready) { Text("Connect a radio (Radios tab) to send pings.", color = Pal.warn); return@Column }
        if (rxOnly) Text("RX-only is on: nothing is sent. Turn it off in Settings to use pings.", color = Pal.warn)
        // Big Stop while Active is sending: reachable with one thumb while driving (same Stop as the top bar)
        // (shown whenever this app is sending on any radio, not only this one's Active pings, matching the map's STOP)
        if (st.active || stationView(model).sending) StopButton("Stop sending", Modifier.fillMaxWidth().heightIn(min = 64.dp)) { model.station.stopAllTransmissions() }

        // ---- channel set-up
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (mc) "Channel: ${MeshCoreTx.WARDRIVING_NAME}" else "Channel: private \"${RadioClient.MESHSURVEY_CHANNEL}\"", fontWeight = FontWeight.Bold)
                Text(st.channelNote ?: "checking…", fontSize = 13.sp)
                st.freeSlot?.let { slot ->
                    Text(if (mc) "Adds the public ${MeshCoreTx.WARDRIVING_NAME} channel (the one MeshMapper uses) to the empty slot $slot " +
                        "on this radio. No other slot is changed."
                        else "Adds a private channel named \"${RadioClient.MESHSURVEY_CHANNEL}\" with a new random key to the free slot $slot. " +
                        "Only this radio has the key, so no one can read the pings; other nodes still repeat them. No other slot is changed.",
                        fontSize = 12.sp, color = Pal.muted)
                    Button(onClick = { engine.probes.addChannel() }, enabled = !rxOnly, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Add the channel to slot $slot")
                    }
                }
                if (mc) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Switch(st.autoChannel, { engine.probes.setAutoChannel(it) })
                    Column {
                        Text("Add it automatically when the radio connects")
                        Text("Into the first empty slot only, never over a used one; it stays on the radio. Not while RX-only is on.",
                            fontSize = 12.sp, color = Pal.muted)
                    }
                }
                OutlinedButton(onClick = { engine.probes.checkChannel() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Check again") }
            }
        }

        // ---- manual probes
        val canSend = !rxOnly && st.channelSlot != null
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { engine.probes.ping() }, enabled = canSend, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (mc) "TX ping" else "Channel ping")
            }
            if (mc) OutlinedButton(onClick = { engine.probes.discover() }, enabled = !rxOnly, modifier = Modifier.heightIn(min = 48.dp)) { Text("Discover repeaters") }
        }

        // ---- trace target
        TraceTarget(model, mc, st.traceTarget, enabled = !rxOnly)

        // ---- Active (MeshMapper's Hybrid: ping and discovery alternating)
        ActiveCard(engine, st, mc, canSend)

        if (mc) CarpeaterCard(model, st.rssiFilter, st.carpeater)

        if (mc) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Switch(st.shareCoordinates, { engine.probes.setShareCoordinates(it) })
            Column {
                Text("Include my coordinates in TX pings")
                Text("Off: pings carry only a random tag. On: anyone with the public #wardriving key can read your position. " +
                    "MeshCore also includes the radio's name in every channel message.", fontSize = 12.sp, color = Pal.muted)
            }
        }

        st.message?.let { Text(it, fontSize = 13.sp, color = Pal.muted) }
        HorizontalDivider()
        Text("Recent probes", fontWeight = FontWeight.Bold)
        if (st.recent.isEmpty()) Text("None yet. Results are also saved with the session.", fontSize = 12.sp, color = Pal.muted)
        var detail by remember { mutableStateOf<ProbeResult?>(null) }
        st.recent.forEach { p -> Box(Modifier.fillMaxWidth().clickable { detail = p }) { ProbeRow(p, model.platform::formatTime) } }
        detail?.let { d -> ProbeDetailDialog(model, st.recent.firstOrNull { it.id == d.id } ?: d) { detail = null } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TraceTarget(model: UiModel, mc: Boolean, current: String?, enabled: Boolean) {
    val engine = model.engine
    var text by remember(engine, current) { mutableStateOf(current ?: "") }
    val dataVersion by engine.dataVersion.collectAsState()
    val nodes by engine.nodes.collectAsState()
    // Search every known node by name or ID (toolkit M1): nothing is dropped for sharing a first byte, and no 12-item cut.
    var query by remember(engine, mc) { mutableStateOf("") }
    val known = remember(engine, mc, dataVersion, nodes) {
        if (mc) engine.store.knownNodes("meshcore").filter { meshsurvey.core.map.NodeIdentity.isRepeater(it) }
        else nodes.values.filter { it.num != engine.radio.info.myNodeNum && it.num in 1..0xfffffffeL }.map { n ->
            meshsurvey.core.model.KnownNode("meshtastic", "!" + n.num.toString(16).padStart(8, '0'), n.longName ?: n.shortName, null, null, null, 0, "nodedb")
        }
    }
    val found = remember(known, query) { meshsurvey.core.map.NodeIdentity.search(query, known) }
    // MeshCore: the trace sends one byte, so say when other repeaters share it
    val firstByteCount = remember(known) { known.groupingBy { meshsurvey.core.map.NodeIdentity.keyHex(it).take(2) }.eachCount() }
    fun idOf(n: meshsurvey.core.model.KnownNode) = if (mc) meshsurvey.core.map.NodeIdentity.keyHex(n).take(2) else n.nodeId
    val check = if (mc && text.isNotBlank()) meshsurvey.core.map.TraceInput.meshCore(text, known) else null
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (mc) "Trace one repeater" else "Traceroute to a node", fontWeight = FontWeight.Bold)
            if (known.size > 6) OutlinedTextField(query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text("Search ${known.size} by name or ID") })
            if (found.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                found.take(40).forEach { n ->
                    val id = idOf(n)
                    val shared = if (mc) (firstByteCount[id] ?: 1) - 1 else 0
                    val label = "${n.name ?: "?"} (${if (mc) id else n.nodeId})" + if (shared > 0) " · shares $id with $shared more" else ""
                    // Picking only stages the target; the Trace button sends.
                    FilterChip(current == id, { text = id; engine.probes.setTraceTarget(id) }, { Text(label) }, modifier = Modifier.heightIn(min = 48.dp))
                }
            } else if (known.isNotEmpty()) Text("Nothing matches \"$query\".", fontSize = 12.sp, color = Pal.muted)
            else Text(if (mc) "No repeaters known yet: they appear after the radio hears their adverts, or type the hex ID."
                else "No nodes known yet: type the node ID as !xxxxxxxx.", fontSize = 12.sp, color = Pal.muted)
            if (found.size > 40) Text("${found.size - 40} more: search to narrow the list.", fontSize = 12.sp, color = Pal.muted)
            when (check) {
                is meshsurvey.core.map.TraceInput.Check.Refused -> Text(check.reason, fontSize = 12.sp, color = Pal.bad)
                is meshsurvey.core.map.TraceInput.Check.Ok -> if (check.sharedBy.size > 1)
                    Text("${check.hashHex} is the first byte of ${check.sharedBy.size} known repeaters (" +
                        check.sharedBy.take(3).joinToString(", ") { it.name ?: "?" } + "). A reply can't say which one answered.",
                        fontSize = 12.sp, color = Pal.warn)
                null -> {}
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it; engine.probes.setTraceTarget(it) }, singleLine = true, modifier = Modifier.weight(1f),
                    label = { Text(if (mc) "Repeater hex ID (e.g. a3)" else "Node (!xxxxxxxx)") })
                Button(onClick = { engine.probes.trace(text) }, enabled = enabled && text.isNotBlank() && check !is meshsurvey.core.map.TraceInput.Check.Refused,
                    modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (mc) "Trace" else "Traceroute")
                }
            }
        }
    }
}

/** MeshMapper's CARpeater filtering: a repeater on your own vehicle says nothing about coverage, so it is not credited. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CarpeaterCard(model: UiModel, rssiFilter: Boolean, carpeater: String?) {
    val engine = model.engine
    val dataVersion by engine.dataVersion.collectAsState()
    val repeaters = remember(engine, dataVersion) {
        engine.store.knownNodes("meshcore").filter { it.kind == "repeater" || it.kind == "room server" }.distinctBy { it.nodeId }.take(12)
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Filter my own repeater (CARpeater)", fontWeight = FontWeight.Bold)
            Text("A repeater on your vehicle is not credited: an echo only through it is ignored; a longer path credits the repeater " +
                "before it (without signal values). Its discovery answers are ignored.", fontSize = 12.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(carpeater == null, { engine.probes.setCarpeater(null) }, { Text("None") }, modifier = Modifier.heightIn(min = 48.dp))
                repeaters.forEach { n ->
                    FilterChip(carpeater == n.nodeId.lowercase(), { engine.probes.setCarpeater(n.nodeId) },
                        { Text("${n.name ?: "?"} (${n.nodeId.take(2)})") }, modifier = Modifier.heightIn(min = 48.dp))
                }
                if (carpeater != null && repeaters.none { it.nodeId.lowercase() == carpeater })
                    FilterChip(true, {}, { Text("Saved: ${carpeater.take(6)}…") }, modifier = Modifier.heightIn(min = 48.dp))
            }
            if (repeaters.isEmpty()) Text("No repeaters known yet: yours appears here after the radio hears its advert.", fontSize = 12.sp, color = Pal.muted)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Switch(rssiFilter, { engine.probes.setRssiFilter(it) })
                Column {
                    Text("Ignore very strong signals")
                    Text("Echoes and discovery answers at ${meshsurvey.core.probe.ProbeMatch.STRONG_RSSI} dBm or stronger are dropped " +
                        "(almost always a repeater in or on the car).", fontSize = 12.sp, color = Pal.muted)
                }
            }
        }
    }
}

/** Active mode settings: Liberal / Conservative presets, or any mix (Custom). Also on the Map tab's mode bar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ActiveCard(engine: meshsurvey.core.engine.SurveyEngine, st: meshsurvey.core.probe.ProbeState, mc: Boolean, canSend: Boolean) {
    val pc = meshsurvey.core.probe.ProbeController
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Switch(st.active, { on -> if (on) engine.probes.startActive() else engine.probes.stopActive() }, enabled = canSend || st.active)
                Text("Active", fontWeight = FontWeight.Bold)
            }
            Text(if (mc) "Each interval: a TX ping on ${MeshCoreTx.WARDRIVING_NAME}, then a discovery, alternating (MeshMapper's Hybrid mode). " +
                "Passive logging continues."
                else "Each interval: a channel ping on the private channel; with a traceroute target set, a traceroute every other interval. " +
                "Never faster than every ${pc.MESHTASTIC_MIN_INTERVAL_S} s on Meshtastic.", fontSize = 12.sp, color = Pal.muted)
            Text("Stops after 2 h, after 30 min without moving 150 m, on Stop or RX-only.", fontSize = 12.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                meshsurvey.core.probe.ActiveProfile.entries.forEach { p ->
                    FilterChip(st.profile == p, { engine.probes.setActiveProfile(p) }, { Text(p.label) }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
            Text("Liberal: every 15 s, also while stopped, no square skipped. Conservative: every 30 s, after moving 25 m, squares " +
                "heard in the last ${pc.SMART_RECENT_MS / 3600_000} h skipped.", fontSize = 12.sp, color = Pal.muted)
            Text("Interval", fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pc.INTERVALS_S.forEach { s -> FilterChip(st.intervalS == s, { engine.probes.setInterval(s) }, { Text("$s s") }, modifier = Modifier.heightIn(min = 48.dp)) }
            }
            Text("Minimum distance between probes", fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pc.MIN_DISTANCES_M.forEach { m -> FilterChip(st.minDistanceM == m, { engine.probes.setMinDistance(m) },
                    { Text(if (m == 0) "None" else "$m m") }, modifier = Modifier.heightIn(min = 48.dp)) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Switch(st.smartPinging, { engine.probes.setSmartPinging(it) })
                Column {
                    Text("Skip squares already heard")
                    Text("Holds a ping in a ${pc.SQUARE_M.toInt()} m square where one of your pings was heard in the last " +
                        "${pc.SMART_RECENT_MS / 3600_000} h, until you reach a new one (MeshMapper's smart pinging). Manual pings always go.",
                        fontSize = 12.sp, color = Pal.muted)
                }
            }
            st.activeNote?.let { Text(it, fontSize = 13.sp) }
        }
    }
}

/** Everything one probe got back, strongest first, with repeater names from the radio's contact list where the prefix is unique. */
@Composable
internal fun ProbeDetailDialog(model: UiModel, p: ProbeResult, onClose: () -> Unit) {
    val known = remember(p.id) { model.engine.store.knownNodes(p.kind.protocol.tag) }
    val heard = remember(p) { meshsurvey.core.probe.ProbeMatch.strongest(listOf(p), Int.MAX_VALUE) }
    androidx.compose.material3.AlertDialog(onDismissRequest = onClose,
        confirmButton = { androidx.compose.material3.TextButton(onClick = onClose) { Text("Close") } },
        title = { Text("${p.kind.label} · ${model.platform.formatDateTime(p.sentMs)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(p.summary, fontWeight = FontWeight.Bold)
                p.detail?.let { Text(it, fontSize = 13.sp) }
                if (heard.isEmpty() && p.heard.any { it.repeated }) Text("A neighbour repeated it (Meshtastic does not say which).", fontSize = 13.sp)
                heard.forEachIndexed { i, h ->
                    Column {
                        Text("${i + 1}. " + meshsurvey.core.map.Heard.label(meshsurvey.core.map.Heard.group(h.id), known), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(listOfNotNull(h.snr?.let { "SNR ${fmt1(it)} dB" }, h.rssi?.let { "RSSI $it dBm" },
                            h.remoteSnr?.let { "they heard us at ${fmt1(it)} dB" }, h.hops?.let { if (it == 0) "direct" else "$it hop${if (it == 1) "" else "s"}" },
                            "id ${h.id.removePrefix("mc:").removePrefix("mt:")}").joinToString(" · "), fontSize = 12.sp, color = Pal.muted)
                    }
                }
                Text(if (p.lat != null) "On the map (GPS ±${p.accuracyM?.let { fmt1(it) } ?: "?"} m)" else "No GPS fix: not on the map",
                    fontSize = 11.sp, color = Pal.muted)
                Text("\"possibly A or B\" means two known repeaters share that key prefix.", fontSize = 11.sp, color = Pal.muted)
            }
        })
}

@Composable
private fun ProbeRow(p: ProbeResult, time: (Long) -> String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val color = when (p.outcome) {
            ProbeOutcome.HEARD -> Pal.ok; ProbeOutcome.NONE -> Pal.warn; ProbeOutcome.FAILED -> Pal.bad; ProbeOutcome.PENDING -> Pal.muted
        }
        Text("${p.kind.label} · ${time(p.sentMs)}" + (p.target?.let { " · $it" } ?: ""), fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Text(p.summary, color = color, fontSize = 13.sp)
        if (p.heard.isNotEmpty() && p.kind != meshsurvey.core.probe.ProbeKind.MT_CHANNEL) Text(p.heard.joinToString("  ") { h ->
            buildString {
                append(h.id.removePrefix("mc:").removePrefix("mt:"))
                h.snr?.let { append(" ${fmt1(it)} dB") }
                h.remoteSnr?.let { append(" (them ${fmt1(it)})") }
                h.hops?.takeIf { it > 1 }?.let { append(" ${it}h") }
            }
        }, fontSize = 12.sp, color = Pal.muted)
        if (p.lat == null) Text("no GPS fix: not placed on the map", fontSize = 11.sp, color = Pal.muted)
    }
}

private fun fmt1(v: Double): String {
    val t = kotlin.math.round(v * 10).toLong()
    return "${if (t < 0) "-" else ""}${kotlin.math.abs(t) / 10}.${kotlin.math.abs(t) % 10}"
}
