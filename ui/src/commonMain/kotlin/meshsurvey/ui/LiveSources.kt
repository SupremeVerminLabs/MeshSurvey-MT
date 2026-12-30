package meshsurvey.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.radio.Capabilities
import meshsurvey.core.radio.LinkState
import meshsurvey.core.sources.SourceAdapter
import meshsurvey.core.sources.SourceRegistry
import meshsurvey.core.sources.SourceTransport
import meshsurvey.core.sources.TakCotAdapter

/** The transports this platform offers for [a], in a stable order. */
fun liveTransports(a: SourceAdapter, platform: Capabilities.Platform): List<SourceTransport> =
    listOf(SourceTransport.TCP, SourceTransport.UDP, SourceTransport.SERIAL, SourceTransport.BLE)
        .filter { it in a.transports && SourceRegistry.offered(platform, it).contains(a) }

/** The address a new source starts with. */
fun defaultSourceAddress(a: SourceAdapter, t: SourceTransport): String = when (t) {
    SourceTransport.TCP -> "127.0.0.1:${a.defaultPort ?: ""}"
    SourceTransport.UDP -> if (a === TakCotAdapter) "${TakCotAdapter.SA_MULTICAST}:${a.defaultPort}" else "${a.defaultPort ?: ""}"
    else -> ""
}

/**
 * Settings > Radios and sources > Other sources: start and stop passive sources (APRS TNCs, LoRaWAN gateways, TAK, RNodes in
 * TNC mode, SDRs, GPS, custom boards) and read their saved files. Basic controls only; every source only listens.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveSourcesSection(model: UiModel, showRunning: Boolean = true) {
    val hub = model.station.sources
    val platform = capabilityPlatform(model.platform.platformName)
    val statuses by hub.statuses.collectAsState()
    val spectrum by hub.spectrum.collectAsState()
    val adapters = remember(platform) { SourceRegistry.ADAPTERS.filter { liveTransports(it, platform).isNotEmpty() } }
    val fileAdapters = remember(platform) { SourceRegistry.offered(platform, SourceTransport.FILE) }
    var pick by remember { mutableStateOf(adapters.firstOrNull()) }
    var transport by remember { mutableStateOf(pick?.let { liveTransports(it, platform).firstOrNull() }) }
    var address by remember { mutableStateOf(pick?.let { a -> transport?.let { defaultSourceAddress(a, it) } } ?: "") }
    var baud by remember { mutableStateOf(pick?.defaultBaud?.toString() ?: "115200") }
    var msg by remember { mutableStateOf<String?>(null) }

    if (showRunning) Text("Other sources (listen only)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
    Text("Other radios and receivers MeshSurvey can listen to beside your Meshtastic and MeshCore radios. MeshSurvey has no way " +
        "to send through these: it never transmits, never sends a TNC or RNode a command and never changes a device. Nothing starts " +
        "until you press Start.", fontSize = 12.sp)

    if (showRunning) for (s in statuses) Column(Modifier.padding(top = 6.dp)) {
        Text(s.label, fontWeight = FontWeight.Medium, fontSize = 12.sp)
        val state = when (s.state) { LinkState.CONNECTED -> "Listening"; LinkState.CONNECTING -> "Connecting"; LinkState.DISCONNECTED -> "Disconnected"; LinkState.FAILED -> "Failed" }
        Text("$state · ${s.received} heard" + (s.lastMs?.let { " · last ${model.platform.formatTime(it)}" } ?: "") +
            (s.detail.takeIf { it.isNotBlank() && s.state != LinkState.CONNECTED }?.let { " · $it" } ?: ""), fontSize = 12.sp)
        Text(if (s.discovered.isEmpty()) "Delivers: nothing yet" else "Delivers: " + s.discovered.joinToString(", ") { it.label },
            fontSize = 12.sp, color = Pal.muted)
        s.lastFix?.let { f -> Text("Position ${fmt5(f.lat)}, ${fmt5(f.lon)}" + (f.satellites?.let { " · $it satellites" } ?: "") +
            (f.accuracyM?.let { " · ±${it.toInt()} m" } ?: ""), fontSize = 12.sp) }
        s.note?.let { Text(it, fontSize = 12.sp, color = Pal.warn) }
        TextButton(onClick = {
            // If this source was the position source, stop using it too, so the status doesn't keep saying a fix is coming in.
            if (model.gpsOption?.id == SOURCE_GPS_PREFIX + s.id) model.stopGps()
            hub.stop(s.id)
        }) { Text("Stop") }
    }
    if (spectrum.isNotEmpty()) {
        val top = spectrum.maxBy { it.db }
        Text("${spectrum.size} spectrum readings · strongest ${fmt1(top.db)} dB${if (top.calibrated) "m" else " (relative)"} at " +
            "${fmt3(top.hzLow / 1e6)} MHz", fontSize = 12.sp, color = Pal.muted)
    }

    if (adapters.isEmpty()) { Text("No live sources are available on ${platform.label}.", fontSize = 12.sp, color = Pal.muted); return }
    Text("Add a source", fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
    FlowRow {
        adapters.forEach { a ->
            TextButton(onClick = {
                pick = a; transport = liveTransports(a, platform).firstOrNull()
                address = transport?.let { defaultSourceAddress(a, it) } ?: ""; baud = a.defaultBaud.toString(); msg = null
            }) { Text(a.label, fontWeight = if (a === pick) FontWeight.Bold else FontWeight.Normal, fontSize = 12.sp) }
        }
    }
    val a = pick ?: return
    Text(a.setupNote, fontSize = 12.sp)
    Row {
        liveTransports(a, platform).forEach { t ->
            TextButton(onClick = { transport = t; address = defaultSourceAddress(a, t); msg = null }) {
                Text(t.label, fontWeight = if (t == transport) FontWeight.Bold else FontWeight.Normal, fontSize = 12.sp)
            }
        }
    }
    when (transport) {
        SourceTransport.SERIAL -> {
            val ports = remember(a, transport) { runCatching { model.platform.sourceSerialPorts() }.getOrDefault(emptyList()) }
            if (ports.isEmpty()) Text("No serial ports found. Plug the device in and choose this connection again.", fontSize = 12.sp, color = Pal.muted)
            FlowRow { ports.forEach { (id, label) -> TextButton(onClick = { address = id }) {
                Text(label, fontWeight = if (id == address) FontWeight.Bold else FontWeight.Normal, fontSize = 12.sp) } } }
            OutlinedTextField(baud, { baud = it.filter(Char::isDigit).take(7) }, label = { Text("Speed (baud)") }, singleLine = true)
        }
        SourceTransport.BLE -> {
            var devices by remember(a) { mutableStateOf<List<Pair<String, String>>?>(null) }
            var scan by remember { mutableStateOf(0) }
            LaunchedEffect(a, scan) { devices = null; devices = runCatching { model.platform.sourceBleDevices() }.getOrDefault(emptyList()) }
            when {
                devices == null -> Text("Looking for Bluetooth devices…", fontSize = 12.sp, color = Pal.muted)
                devices!!.isEmpty() -> Text("No Bluetooth devices found. Turn the device's Bluetooth on and search again.", fontSize = 12.sp, color = Pal.muted)
            }
            FlowRow { devices.orEmpty().forEach { (id, label) -> TextButton(onClick = { address = id }) {
                Text(label, fontWeight = if (id == address) FontWeight.Bold else FontWeight.Normal, fontSize = 12.sp) } } }
            TextButton(onClick = { scan++ }) { Text("Search again", fontSize = 12.sp) }
        }
        SourceTransport.TCP, SourceTransport.UDP -> OutlinedTextField(address, { address = it.trim() }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text(if (transport == SourceTransport.TCP) "Host:port" else "Port, or group:port for multicast") })
        else -> {}
    }
    OutlinedButton(onClick = {
        val t = transport ?: return@OutlinedButton
        val speed = baud.toIntOrNull() ?: a.defaultBaud
        if (t == SourceTransport.SERIAL) SourceTransport.serialBaudProblem(speed)?.let { msg = it; return@OutlinedButton }
        msg = try {
            val tr = model.platform.openSourceTransport(t, address, speed, a.defaultPort)
            hub.start(a, tr); null
        } catch (e: Exception) { e.message ?: "Could not start" }
    }, enabled = transport != null) { Text("Start") }
    msg?.let { Text(it, fontSize = 12.sp, color = Pal.warn) }

    if (fileAdapters.isNotEmpty()) {
        Text("Read a saved file", fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
        FlowRow {
            fileAdapters.forEach { fa ->
                TextButton(onClick = {
                    model.platform.openFiles { files ->
                        msg = if (files.isEmpty()) "No file chosen" else files.joinToString("\n") { f ->
                            runCatching { "${f.name}: " + hub.replay(fa, f.read(), f.name).message }.getOrElse { "${f.name}: could not read (${it.message})" }
                        }
                        model.bundleImportVersion++
                    }
                }) { Text(fa.label + "…", fontSize = 12.sp) }
            }
        }
    }
}

private fun fmt5(d: Double) = (kotlin.math.round(d * 100000) / 100000).toString()
private fun fmt3(d: Double) = (kotlin.math.round(d * 1000) / 1000).toString()
private fun fmt1(d: Double) = (kotlin.math.round(d * 10) / 10).toString()
