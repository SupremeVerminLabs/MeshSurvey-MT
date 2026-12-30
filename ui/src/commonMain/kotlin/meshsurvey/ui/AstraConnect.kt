package meshsurvey.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.MeshProtocol

/**
 * Frame 04 on phones in the Astra themes: Bluetooth / USB / TCP tabs, what this search found (in range first, then connected,
 * then paired but not heard), the slot each chosen radio will take, and one action to connect. Several Bluetooth or USB radios
 * from one search can be chosen together. Connecting uses [connectRadioOption], the same call as the older chooser; it does not
 * start a test and changes nothing on the radio.
 */
@Composable
internal fun AxConnectPage(model: UiModel, onDone: () -> Unit) {
    val t = Ax.tk
    val platform = model.platform
    val scope = rememberCoroutineScope()
    var options by remember { mutableStateOf<List<ConnectionOption>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf("meshtastic.local") }
    // Empty by default: the radio asks for its PIN when it wants one (a pre-filled 123456 broke random-PIN radios)
    var pin by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    val picked = remember { mutableStateListOf<String>() }
    fun scan() {
        scanning = true
        scope.launch {
            options = try { platform.discoverConnections() } catch (e: Exception) { msg = e.message; emptyList() }
            scanning = false
        }
    }
    LaunchedEffect(Unit) { scan() }
    val radios = activeReceivers(model)
    fun inUse(o: ConnectionOption) = model.connectedOption.any { (e, id) -> id == o.id && e.connectionWanted.value && o.kind != LinkKind.SIMULATED }
    fun tickable(o: ConnectionOption) = o.available && o.foundNow && !inUse(o) && (o.kind == LinkKind.BLE || o.kind == LinkKind.SERIAL)
    fun selectable(o: ConnectionOption) = o.available && !inUse(o)
    val kinds = listOf(LinkKind.BLE, LinkKind.SERIAL, LinkKind.TCP) + (if (options.any { it.kind == LinkKind.SIMULATED }) listOf(LinkKind.SIMULATED) else emptyList())
    var kindIdx by remember { mutableStateOf(0) }
    val kind = kinds.getOrElse(kindIdx) { kinds.first() }
    val shown = options.filter { it.kind == kind }
    val ready = shown.filter { it.foundNow && it.available && !inUse(it) }
    val connected = shown.filter { inUse(it) }
    val notSeen = shown.filter { it.kind == LinkKind.BLE && it.available && !it.foundNow && !inUse(it) }
    val other = shown - ready.toSet() - connected.toSet() - notSeen.toSet()
    val chosen = picked.mapNotNull { id -> options.firstOrNull { it.id == id && selectable(it) } }
    val base = axNextSlot(model, radios)
    AxPageBody(footer = {
        AxPrimaryButton(when (chosen.size) { 0 -> "Choose a radio"; 1 -> "Connect " + chosen[0].label; else -> "Connect ${chosen.size} radios" },
            Modifier.fillMaxWidth(), icon = axLinkIcon(chosen.firstOrNull()?.kind ?: kind), enabled = chosen.isNotEmpty()) {
            val errors = chosen.mapNotNull { o -> connectRadioOption(model, o, host = host, pin = pin)?.let { "${o.label}: $it" } }
            picked.clear()
            msg = errors.joinToString("\n").ifEmpty { null }
            if (errors.size < chosen.size) onDone()
        }
    }) {
        AxSegmented(kinds.map { axLinkName(it) }, kinds.indexOf(kind)) { kindIdx = it; picked.clear(); msg = null }
        AxSection(if (kind == LinkKind.BLE) "Bluetooth radios" else axLinkName(kind) + " radios", link = if (scanning) "Searching…" else "Refresh") {
            if (!scanning) scan()
        }
        (ready + connected + notSeen + other).forEach { o ->
            val sel = o.id in picked
            val engine = model.connectedOption.entries.firstOrNull { (e, id) -> id == o.id && e.connectionWanted.value }?.key
            val slot = when {
                sel -> "Will use slot ${base + picked.indexOf(o.id)}"
                engine != null && o.kind != LinkKind.SIMULATED -> radios.indexOf(engine).takeIf { it >= 0 }?.let { "Connected · slot ${'A' + it}" } ?: "Connected"
                else -> null
            }
            val state = when {
                inUse(o) -> null
                o in ready -> "In range"
                o in notSeen -> "Paired · not heard in this search"
                !o.available -> "Unavailable"
                else -> null
            }
            val proto = when (o.protocol) { MeshProtocol.MESHCORE -> "MeshCore"; MeshProtocol.MESHTASTIC -> "Meshtastic"; else -> null }
            AxPanel(if (selectable(o)) Modifier.clickable(onClickLabel = if (sel) "Unselect ${o.label}" else "Choose ${o.label}") {
                if (sel) picked.remove(o.id) else {
                    // several Bluetooth or USB radios found now can go together; anything else is chosen on its own
                    if (!tickable(o) || picked.any { id -> options.firstOrNull { it.id == id }?.let { !tickable(it) } ?: true }) picked.clear()
                    picked.add(o.id)
                }
            } else Modifier, highlight = sel) {
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AxIconTile(axLinkIcon(o.kind), tint = if (o.available && o !in notSeen) t.accent else t.secondary,
                        fill = if (sel) t.panel else t.raised)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(o.label, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (o.available && o !in notSeen) t.text else t.secondary)
                        val line = listOfNotNull(state, proto).joinToString(" · ")
                        if (line.isNotEmpty()) Text(line, fontSize = 13.sp, color = t.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (slot != null) Text(slot, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = t.accent)
                        if (!o.available || o in notSeen) o.note?.let { Text(it, fontSize = 12.sp, color = t.secondary, maxLines = 3) }
                    }
                    if (sel) AxIcon("check", size = 22.dp, tint = t.accent)
                }
            }
        }
        if (!scanning && shown.isEmpty()) Text(when (kind) {
            LinkKind.BLE -> "No Bluetooth radio found. Turn it on, bring it close, or close the radio's own app, then Refresh."
            LinkKind.SERIAL -> "No USB radio found. Plug in the cable, then Refresh."
            LinkKind.TCP -> "No network connection is offered on this device."
            LinkKind.SIMULATED -> "No simulated radio."
        }, fontSize = 14.sp, color = t.warning)
        if (scanning && shown.isEmpty()) Text("Searching…", fontSize = 14.sp, color = t.secondary)
        if (shown.any { it.needsHost }) OutlinedTextField(host, { host = it }, label = { Text("Network node host (TCP)") }, singleLine = true,
            keyboardOptions = DoneKeyboard, keyboardActions = doneActions(), modifier = Modifier.fillMaxWidth())
        if (shown.any { it.needsPin }) {
            OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(6) }, label = { Text("Bluetooth PIN (optional)") }, singleLine = true,
                keyboardOptions = DigitsKeyboard, keyboardActions = doneActions(), modifier = Modifier.fillMaxWidth())
            Text("Leave the PIN empty: if the radio asks for one while pairing, you will be asked for the PIN on its screen.",
                fontSize = 13.sp, color = t.secondary)
            if (pin == "123456") Text("123456 is the factory PIN: anyone nearby can pair with a radio that still uses it. Consider changing " +
                "it in the radio's own settings.", fontSize = 13.sp, color = t.warning)
        }
        msg?.let { Text(it, fontSize = 14.sp, color = t.alertText) }
        val max = meshsurvey.core.engine.Station.SUGGESTED_RADIOS
        if (radios.size >= max) Text("$max or more radios are connected. A further Bluetooth radio may drop out on most phones.",
            fontSize = 13.sp, color = t.warning)
        AxLockPanel("Listen first", "Connecting does not start a test.")
    }
}

/** The Astra icon for a kind of link. */
internal fun axLinkIcon(k: LinkKind): String = when (k) {
    LinkKind.BLE -> "bluetooth"; LinkKind.SERIAL -> "usb"; LinkKind.TCP -> "network"; LinkKind.SIMULATED -> "play"
}

/**
 * The slot letter the next radio connected will show (same choice of engine as [connectRadioOption]): the selected engine when
 * it is free, else the first free engine, else a new one at the end.
 */
private fun axNextSlot(model: UiModel, active: List<SurveyEngine>): Char {
    val all = model.station.receivers.value
    val current = model.engine
    val target = if (!current.connectionWanted.value && !model.station.isSimulated(current)) current
        else all.firstOrNull { !it.connectionWanted.value && !model.station.isSimulated(it) }
    if (target == null || target in active) return 'A' + active.size
    val at = all.indexOf(target)
    return 'A' + active.count { all.indexOf(it) in 0 until at }
}
