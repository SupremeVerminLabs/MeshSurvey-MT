@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.RadioLink
import meshsurvey.core.radio.RadioState

private const val IN_RANGE = "In range now"
private const val NOT_SEEN = "Not seen in this search"

/** Radio connection chooser, used by the start panel and Settings. */
@Composable
fun ConnectionSection(model: UiModel, onConnected: () -> Unit = {}) {
    val engine = model.engine
    val platform = model.platform
    val scope = rememberCoroutineScope()
    val radio by engine.radioStatus.collectAsState()
    val wanted by engine.connectionWanted.collectAsState()
    var options by remember { mutableStateOf<List<ConnectionOption>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf("meshtastic.local") }
    // Empty by default: the app asks for the PIN when the radio wants one (a pre-filled 123456 broke random-PIN radios)
    var pin by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }

    fun scan() {
        scanning = true
        scope.launch {
            options = try { platform.discoverConnections() } catch (e: Exception) { msg = e.message; emptyList() }
            scanning = false
        }
    }
    LaunchedEffect(Unit) { scan() }
    val ticked = remember { androidx.compose.runtime.mutableStateListOf<String>() }

    /** Connects one radio; null when it started, otherwise the reason it could not. */
    fun connectOption(o: ConnectionOption): String? = connectRadioOption(model, o, host = host, pin = pin)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("${radioLabel(radio.state)} ${radio.detail}" + (engine.reconnectInS?.let { " · reconnecting in $it s" } ?: ""), fontSize = 13.sp)
        ConnectProgressView(radio.progress)
        val receivers by model.station.receivers.collectAsState()
        val max = meshsurvey.core.engine.Station.SUGGESTED_RADIOS
        val live = receivers.count { it.connectionWanted.value && !model.station.isSimulated(it) }
        RadioCountNote(live, max)
        if (wanted) Button(onClick = { model.disconnectSelected() }) {
            Text(if (receivers.size > 1) "Disconnect ${engine.radioLabel()}" else "Disconnect")
        }
        if (wanted) Text("Connecting another radio below adds it alongside this one; each radio logs separately " +
            "(it can be on a different preset). Tap a radio's chip in the top bar to view it.", fontSize = 11.sp, color = Pal.muted)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = { scan() }, enabled = !scanning) { Text(if (scanning) "Searching…" else "Search again") }
            if (options.any { it.needsHost }) OutlinedTextField(host, { host = it }, label = { Text("Network node host (TCP)") }, singleLine = true, keyboardOptions = DoneKeyboard, keyboardActions = doneActions(),
                modifier = Modifier.width(220.dp))
            if (options.any { it.needsPin }) OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(6) },
                label = { Text("Bluetooth PIN (optional)") }, singleLine = true, keyboardOptions = DigitsKeyboard, keyboardActions = doneActions(), modifier = Modifier.width(150.dp))
        }
        if (options.any { it.needsPin }) Text("Leave the PIN empty: if the radio asks for one while pairing, you will be asked for the PIN " +
            "on its screen. Only needed the first time Windows pairs with a radio; screenless radios such as the RAK4631 use 123456 unless changed.",
            fontSize = 11.sp, color = Pal.muted)
        if (options.any { it.needsPin } && pin == "123456") Text("123456 is the factory PIN: anyone nearby can pair with a radio that " +
            "still uses it. Consider changing it in the radio's own settings (Meshtastic: Bluetooth config; MeshCore: companion settings).",
            fontSize = 11.sp, color = Pal.warn)
        // Ready-to-use radios first, then the ones already connected, then everything else (the full list stays visible).
        fun inUse(o: ConnectionOption) = model.connectedOption.any { (e, id) -> id == o.id && e.connectionWanted.value && o.kind != LinkKind.SIMULATED }
        val ready = options.filter { it.foundNow && it.available && !inUse(it) }
        val connected = options.filter { inUse(it) }
        // Radios remembered from earlier (paired) but not heard in this search: usually switched off or out of range.
        val notSeen = options.filter { it.kind == LinkKind.BLE && it.available && !it.foundNow && !inUse(it) }
        val other = options - ready.toSet() - connected.toSet() - notSeen.toSet()
        // Radios ticked to connect together from this one search (Bluetooth and USB; a network node needs its own host).
        fun tickable(o: ConnectionOption) = o.available && o.foundNow && !inUse(o) && (o.kind == LinkKind.BLE || o.kind == LinkKind.SERIAL)
        val picked = ticked.filter { id -> options.any { it.id == id && tickable(it) } }
        if (options.count(::tickable) > 1) Text("Tick several radios to connect them all from this one search.",
            fontSize = 12.sp, color = Pal.muted)
        if (picked.isNotEmpty()) Button(onClick = {
            val chosen = options.filter { it.id in picked }
            val errors = chosen.mapNotNull { o -> connectOption(o)?.let { "${o.label}: $it" } }
            ticked.clear()
            msg = errors.joinToString("\n").ifEmpty { null }
            if (errors.size < chosen.size) onConnected()
        }) { Text(if (picked.size == 1) "Connect 1 ticked radio" else "Connect ${picked.size} ticked radios") }
        listOf(IN_RANGE to ready, "Connected" to connected, NOT_SEEN to notSeen, "Other ways to connect" to other).forEach { (title, group) ->
            if (group.isEmpty()) return@forEach
            Text(title, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 14.sp,
                color = if (title == IN_RANGE) Pal.ok else Pal.muted, modifier = Modifier.padding(top = 6.dp))
            if (title == NOT_SEEN) Text("Paired with this device before, but not heard in this search: most likely switched off, " +
                "out of range, or connected to another app.", fontSize = 11.sp, color = Pal.muted)
            group.forEach { o ->
            val stale = o in notSeen
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (tickable(o)) Checkbox(o.id in ticked, { on -> if (on) ticked.add(o.id) else ticked.remove(o.id) })
                Column(Modifier.weight(1f)) {
                    Text("${o.kind.label}: ${o.label}", color = if (o.available && !stale) Color.Unspecified else Color.Gray)
                    o.note?.let { Text(it, fontSize = 11.sp, color = Pal.muted) }
                }
                val used = inUse(o)
                Button(enabled = o.available && !used, onClick = {
                    ticked.remove(o.id)
                    msg = connectOption(o)
                    if (msg == null) onConnected()
                }) { Text(when { used -> "Connected"; wanted -> "Connect another"; else -> "Connect" }) }
            }
            }
        }
        if (!scanning && ready.isEmpty() && connected.isEmpty()) Text("No radio found ready right now: turn it on, bring it close, plug in the USB " +
            "cable, or close the radio's own app, then Search again.", fontSize = 12.sp, color = Pal.warn)
        if (radio.state == RadioState.DISCONNECTED && options.isEmpty() && !scanning) Text("No radios found.", fontSize = 12.sp)
        msg?.let { Text(it, color = Pal.bad, fontSize = 12.sp) }
    }
}

/**
 * Says plainly that several radios can work at once and be compared, with how many are connected now. Past
 * [meshsurvey.core.engine.Station.SUGGESTED_RADIOS] it warns rather than blocks: USB radios on Windows can go further.
 */
@Composable
fun RadioCountNote(live: Int, max: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Connect up to $max radios at once" + if (live > 0) " · $live of $max connected" else "",
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 14.sp)
        Text("Mix MeshCore and Meshtastic, or use two radios of the same kind on different presets or antennas. " +
            "Each radio logs on its own. Tools > Compare radios puts two radios of the same kind side by side: one MeshCore " +
            "pair and one Meshtastic pair can run at the same time.",
            fontSize = 12.sp, color = Pal.muted)
        if (live >= max) Text(if (live > max) "$live radios are connected. Past $max, Bluetooth links on most phones start to drop; USB radios on Windows hold up better."
            else "$max radios are connected. A further Bluetooth radio may drop out on most phones; a USB radio on Windows is fine.",
            fontSize = 12.sp, color = Pal.warn)
    }
}

@Composable
fun ConnectDialog(model: UiModel, onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text("Connect a radio") },
        text = { Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) { ConnectionSection(model, onConnected = onClose) } })
}

/**
 * Connects one radio from a search result; null when it started, otherwise the reason it could not. The first radio uses the
 * empty slot; any further radio gets its own engine and becomes the selected one. Simulated radios always get their own engine
 * on the separate simulation database. [host] is the TCP host and [pin] the Windows Bluetooth PIN.
 */
internal fun connectRadioOption(model: UiModel, o: ConnectionOption, host: String, pin: String): String? = try {
    val current = model.engine
    val platform = model.platform
    // First radio uses the empty slot; any further radio gets its own engine and becomes the selected one.
    // Simulated radios always get their own engine on the separate simulation database.
    val target = when {
        o.kind == LinkKind.SIMULATED -> model.station.addSimulatedReceiver()
        !current.connectionWanted.value && !model.station.isSimulated(current) -> current
        else -> model.station.receivers.value.firstOrNull { !it.connectionWanted.value && !model.station.isSimulated(it) }
            ?: model.station.addReceiver()
    }
    val engine = target
    val h = if (o.needsPin) pin else host
    val peer = model.peerSendsTests
    val simFactory: () -> RadioLink = {
        SimSupport.link(engine.clock, { engine.fix.value }, peer, { engine.referenceState.value.session?.refCode })
    }
    val realFactory: () -> RadioLink = { platform.openLink(o, h) }
    if (o.kind != LinkKind.SIMULATED) realFactory() // validate now so errors show immediately
    engine.connect(if (o.kind == LinkKind.SIMULATED) simFactory else realFactory)
    model.connectedOption[engine] = o.id
    // the always-on observer reconnects this USB radio when the computer starts it
    if (o.kind == LinkKind.SERIAL && meshsurvey.core.toolkit.BuildVariant.fieldEdition)
        runCatching { model.station.store.setMeta(OBSERVER_LAST_LINK, o.id) }
    model.engine = engine
    if (model.gpsOption == null || model.gpsStatus.startsWith("Location permission")) {
        if (o.kind == LinkKind.SIMULATED) model.gpsOptionsSim() else platform.defaultGps()?.let { model.startGps(it) }
    }
    null
} catch (e: Exception) { e.message ?: e.toString() }
