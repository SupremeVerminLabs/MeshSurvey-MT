package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
        if (!ready) { Text("Connect a radio (Radios tab) to send pings.", color = Pal.warn); return@Column }
        if (rxOnly) Text("RX-only is on: nothing is sent. Turn it off in Settings to use pings.", color = Pal.warn)
        // Big Stop while Hybrid is sending: reachable with one thumb while driving (same Stop as the top bar)
        if (st.hybrid) StopButton("Stop sending", Modifier.fillMaxWidth().heightIn(min = 64.dp)) { model.station.stopAllTransmissions() }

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

        // ---- Hybrid
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Switch(st.hybrid, { on -> if (on) engine.probes.startHybrid() else engine.probes.stopHybrid() }, enabled = canSend || st.hybrid)
                    Text("Hybrid", fontWeight = FontWeight.Bold)
                }
                Text(if (mc) "While moving: a TX ping in each new ${meshsurvey.core.probe.ProbeController.SQUARE_M.toInt()} m square (at least " +
                    "${meshsurvey.core.probe.ProbeController.HYBRID_FLOOD_GAP_MS / 1000} s apart), then a discovery. Passive logging continues."
                    else "While moving: a channel ping in each new ${meshsurvey.core.probe.ProbeController.SQUARE_M.toInt()} m square (at least " +
                    "${meshsurvey.core.probe.ProbeController.HYBRID_FLOOD_GAP_MS / 1000} s apart), plus a traceroute to the chosen node if one is set.",
                    fontSize = 12.sp, color = Pal.muted)
                Text("Stops after 2 h, after 30 min without a new square, on Stop or RX-only.", fontSize = 12.sp, color = Pal.muted)
                st.hybridNote?.let { Text(it, fontSize = 13.sp) }
            }
        }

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
        st.recent.forEach { ProbeRow(it, model.platform::formatTime) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TraceTarget(model: UiModel, mc: Boolean, current: String?, enabled: Boolean) {
    val engine = model.engine
    var text by remember(engine, current) { mutableStateOf(current ?: "") }
    val dataVersion by engine.dataVersion.collectAsState()
    val nodes by engine.nodes.collectAsState()
    val choices: List<Pair<String, String>> = remember(engine, mc, dataVersion, nodes) {
        if (mc) engine.store.knownNodes("meshcore").filter { it.kind == "repeater" || it.kind == "room server" }
            .map { it.nodeId.take(2) to "${it.name ?: "?"} (${it.nodeId.take(2)})" }.distinctBy { it.first }.take(12)
        else nodes.values.filter { it.num != engine.radio.info.myNodeNum && it.num in 1..0xfffffffeL }
            .sortedBy { it.longName ?: it.shortName ?: "" }
            .map { n -> val id = "!" + n.num.toString(16).padStart(8, '0'); id to "${n.longName ?: n.shortName ?: id} ($id)" }.take(12)
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (mc) "Trace one repeater" else "Traceroute to a node", fontWeight = FontWeight.Bold)
            if (choices.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                choices.forEach { (id, label) ->
                    FilterChip(current == id, { text = id; engine.probes.setTraceTarget(id) }, { Text(label) }, modifier = Modifier.heightIn(min = 48.dp))
                }
            } else Text(if (mc) "No repeaters known yet: they appear after the radio hears their adverts, or type the hex ID."
                else "No nodes known yet: type the node ID as !xxxxxxxx.", fontSize = 12.sp, color = Pal.muted)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it; engine.probes.setTraceTarget(it) }, singleLine = true, modifier = Modifier.weight(1f),
                    label = { Text(if (mc) "Repeater hex ID (e.g. a3)" else "Node (!xxxxxxxx)") })
                Button(onClick = { engine.probes.trace(text) }, enabled = enabled && text.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (mc) "Trace" else "Traceroute")
                }
            }
        }
    }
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
