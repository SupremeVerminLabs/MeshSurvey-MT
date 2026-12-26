package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.analysis.DualSetup
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.model.TestRole
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.RadioState

/*
 * Astra's Radios frames on phones in the Standard and Bright sun themes: 03 Radios (one card per slot A–D, empty slots, other
 * sources, Compare), and the pages it opens: 02 Start a survey, 04 Connect a radio, 05 Position source, 06 Recording settings,
 * 08 Other sources and 09 Receive only. The pages open inside the Radios tab under the shell's page header, with their own
 * back row. Nothing here writes to a radio: connecting and disconnecting are the same calls the older layout makes.
 */

/** The pages the Radios tab opens on phones in the Astra themes. */
enum class AxRadiosPage(val title: String) {
    START("Start a survey"), CONNECT("Connect a radio"), POSITION("Position source"), RECORDING("Recording settings"),
    SOURCES("Other sources"), RX_ONLY("Receive only"),
}

/**
 * A Radios page to open: set it (and open Tab.SETUP) to land on that page, e.g. RX_ONLY from the status strip's RX ONLY key,
 * or before an off-screen shot. The Radios tab opens it, then clears it.
 */
var axRadiosStartPage by mutableStateOf<AxRadiosPage?>(null)

/** The slot letter's colour: A in the accent, B in the information blue (as in the frames), C and D in the text colour. */
@Composable
internal fun axSlotInk(i: Int): Color = when (i) { 0 -> Ax.tk.accent; 1 -> Ax.tk.information; else -> Ax.tk.text }

/** A radio preset as people say it: LONG_FAST → Long Fast; anything else unchanged. */
internal fun axPresetName(p: String?): String? = p?.let { s ->
    if (s.isNotEmpty() && s.all { it.isUpperCase() || it == '_' || it.isDigit() })
        s.split('_').filter { it.isNotEmpty() }.joinToString(" ") { w -> w.lowercase().replaceFirstChar { it.uppercase() } }
    else s
}

/** Radios tab on phones in the Astra themes: the radio list, or one of its pages. */
@Composable
internal fun AxRadiosScreen(model: UiModel, onSettings: () -> Unit, onChoose: (Tab, TestRole?) -> Unit) {
    var page by remember { mutableStateOf(axRadiosStartPage.also { axRadiosStartPage = null }) }
    val wanted = axRadiosStartPage
    androidx.compose.runtime.LaunchedEffect(wanted) { if (wanted != null) { page = wanted; axRadiosStartPage = null } }
    androidx.compose.runtime.LaunchedEffect(model.connectRequest) {
        if (model.connectRequest) { page = AxRadiosPage.CONNECT; model.connectRequest = false }
    }
    PlatformBackHandler(enabled = page != null) { page = null }
    val p = page
    if (p == null) { AxRadiosHome(model) { page = it }; return }
    val back = { page = null }
    Column(Modifier.fillMaxSize()) {
        AxSubHeader(p.title, back)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (p) {
                AxRadiosPage.START -> AxStartSurveyPage(model, onOpen = { page = it }, onChoose = onChoose)
                AxRadiosPage.CONNECT -> AxConnectPage(model, onDone = back)
                AxRadiosPage.POSITION -> AxPositionPage(model, onSettings, onDone = back)
                AxRadiosPage.RECORDING -> AxRecordingPage(model, onDone = back)
                AxRadiosPage.SOURCES -> AxOtherSourcesPage(model)
                AxRadiosPage.RX_ONLY -> AxReceiveOnlyPage(model, onDone = back)
            }
        }
    }
}

/** The back row of a page opened inside a tab (the shell's header above keeps the tab's title). */
@Composable
internal fun AxSubHeader(title: String, onBack: () -> Unit) {
    if (LocalAxShellHeader.current) { AxRegisterSub(title, null, onBack); return }
    val t = Ax.tk
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clickable(onClickLabel = "Back", onClick = onBack), contentAlignment = Alignment.Center) {
            AxIcon("left", size = 22.dp, tint = t.text, contentDescription = "Back")
        }
        Text(title, style = Condensed.copy(fontSize = 23.sp, letterSpacing = 0.2.sp), color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A page body: the content scrolls, the [footer] (the page's main action) stays at the foot. */
@Composable
internal fun AxPageBody(footer: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        if (footer != null) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp), content = footer)
    }
}

/** A square icon tile at the start of a row (the frames' plus, layers and Bluetooth tiles). */
@Composable
internal fun AxIconTile(icon: String, tint: Color = Ax.tk.accent, fill: Color = Ax.tk.selectedSurface) {
    Box(Modifier.size(42.dp).clip(RoundedCornerShape(8.dp)).background(fill), contentAlignment = Alignment.Center) {
        AxIcon(icon, size = 22.dp, tint = tint)
    }
}

/** A panel that is one row: icon tile, title and a line under it, and a chevron. */
@Composable
internal fun AxNavRow(icon: String, title: String, sub: String?, modifier: Modifier = Modifier, tint: Color = Ax.tk.accent,
                      fill: Color = Ax.tk.selectedSurface, highlight: Boolean = false, chevron: Boolean = true, onClick: (() -> Unit)?) {
    val t = Ax.tk
    AxPanel(modifier.then(if (onClick != null) Modifier.clickable(onClickLabel = title, onClick = onClick) else Modifier), highlight = highlight) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AxIconTile(icon, tint, fill)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sub != null) Text(sub, fontSize = 13.sp, color = t.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (chevron && onClick != null) AxIcon("right", size = 20.dp, tint = t.secondary)
        }
    }
}

/** A blue information panel (frames 05 and 06): a title in the information colour and one line. */
@Composable
internal fun AxInfoPanel(title: String, body: String?, modifier: Modifier = Modifier, icon: String = "info") {
    val t = Ax.tk
    val shape = RoundedCornerShape(10.dp)
    Row(modifier.fillMaxWidth().clip(shape).background(t.panel)
        .background(t.information.copy(alpha = if (t.dark) 0.06f else 0.08f)).border(t.outlineWidth.dp, t.information.copy(alpha = if (t.dark) 0.75f else 1f), shape)
        .padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AxIcon(icon, size = 22.dp, tint = t.information)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = t.information)
            if (body != null) Text(body, fontSize = 13.sp, color = t.text)
        }
    }
}

/** A green lock panel (frames 04 and 08): a title in the accent and one line. */
@Composable
internal fun AxLockPanel(title: String, body: String?, icon: String = "lock") {
    val t = Ax.tk
    AxPanel(highlight = true) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AxIcon(icon, size = 22.dp, tint = t.accent)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = t.accent)
                if (body != null) Text(body, fontSize = 13.sp, color = t.text)
            }
        }
    }
}

// ------------------------------------------------------------------ 03 Radios

/** Frame 03: the count with Find a radio, a card per radio (slot letters A–D), empty slots, other sources and the survey pages. */
@Composable
private fun AxRadiosHome(model: UiModel, onOpen: (AxRadiosPage) -> Unit) {
    val t = Ax.tk
    val radios = activeReceivers(model)
    val states = radios.map { e -> key(e) { e.radioStatus.collectAsState().value } }
    val ready = states.count { it.state == RadioState.READY }
    val slots = maxOf(4, radios.size)
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    val sources by model.station.sources.statuses.collectAsState()
    val fix by model.engine.fix.collectAsState()
    // Compare needs two ready radios of the same kind (one MeshCore pair and one Meshtastic pair can run at once)
    val pair = run {
        val readyIdx = radios.indices.filter { states[it].state == RadioState.READY }
        readyIdx.firstNotNullOfOrNull { a -> readyIdx.firstOrNull { b -> b > a && states[b].info.protocol == states[a].info.protocol }?.let { a to it } }
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AxSection("$ready of $slots connected", link = if (radios.size < slots) "Find a radio" else null) { onOpen(AxRadiosPage.CONNECT) }
            radios.forEachIndexed { i, e -> key(e) { AxRadioCard(model, e, i, selected = e === model.engine && radios.size > 1) } }
            for (i in radios.size until slots) AxNavRow("plus", "Slot ${'A' + i}",
                if (i == radios.size) (if (radios.isEmpty()) "Connect a receiver: Bluetooth, USB or network" else "Connect another receiver")
                else "Available for this run") { onOpen(AxRadiosPage.CONNECT) }
            if (radios.size >= Station4) Text(if (radios.size > Station4) "${radios.size} radios are connected. Past $Station4, Bluetooth links on most phones start to drop."
                else "$Station4 radios are connected. A further Bluetooth radio may drop out on most phones.", fontSize = 13.sp, color = t.warning)
            val listening = sources.count { it.state == meshsurvey.core.radio.LinkState.CONNECTED }
            AxNavRow("layers", "Other sources", if (listening > 0) "$listening listening · read-only feeds and files" else "Read-only feeds and files",
                tint = t.information, fill = t.raised) { onOpen(AxRadiosPage.SOURCES) }
            AxSection("Survey")
            AxPanel {
                AxValueRow("Start a survey", "Listen or test", valueColor = t.accent) { onOpen(AxRadiosPage.START) }
                AxValueRow("Position source", if (fix != null) gpsShort(model) else (model.gpsOption?.label?.let { "Waiting" } ?: "Off"),
                    valueColor = if (fix != null) t.text else t.warning) { onOpen(AxRadiosPage.POSITION) }
                AxValueRow("Recording settings", "Local record") { onOpen(AxRadiosPage.RECORDING) }
                AxValueRow("Receive only", if (rxOnly) "On" else "Off · tests may send", valueColor = if (rxOnly) t.accent else t.warning,
                    divider = false) { onOpen(AxRadiosPage.RX_ONLY) }
            }
            Spacer(Modifier.height(4.dp))
        }
        if (pair != null) AxPrimaryButton("Compare ${'A' + pair.first} and ${'A' + pair.second}", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            icon = "compare") { model.tabRequest = Tab.DUAL }
    }
}

/** The suggested number of radios at once (Station.SUGGESTED_RADIOS); past it the app warns rather than blocks. */
private val Station4: Int get() = meshsurvey.core.engine.Station.SUGGESTED_RADIOS

/**
 * One radio slot as a card: picture, slot letter and model, link · protocol, preset and receptions logged, and a tag for its
 * state (LIVE while it receives). A tap opens a menu: use it on the other screens, details, disconnect.
 */
@Composable
private fun AxRadioCard(model: UiModel, e: SurveyEngine, index: Int, selected: Boolean) {
    val t = Ax.tk
    val st by e.radioStatus.collectAsState()
    val stats by e.stats.collectAsState()
    val chat by e.chat.state.collectAsState()
    val info = st.info
    val status = meshsurvey.ui.review.receiverStatus(model, e)
    val receiving = status.kind == meshsurvey.core.review.ReceiverStatus.Kind.RECEIVING
    val ink = axSlotInk(index)
    val (word, tone) = when (st.state) {
        RadioState.READY -> if (receiving) "Live" to ink else "Standby" to t.warning
        RadioState.FAILED -> "Failed" to t.alertText
        RadioState.DISCONNECTED -> "Off" to t.secondary
        else -> "Connecting" to t.warning
    }
    val (pic, art) = radioPicture(model, info)
    val name = axRadioName(info) ?: art.label
    val letter = 'A' + index
    var menu by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    Box {
        AxPanel(Modifier.clickable(onClickLabel = "Options for radio $letter, $name") { menu = true }, highlight = selected) {
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.width(58.dp).height(84.dp), contentAlignment = Alignment.Center) {
                    if (pic != null) androidx.compose.foundation.Image(pic, contentDescription = art.label,
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit, modifier = Modifier.fillMaxSize())
                    else AxIcon("antenna", size = 30.dp, tint = t.secondary)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$letter", style = Condensed.copy(fontSize = 22.sp), color = t.text)
                        Spacer(Modifier.width(10.dp))
                        Text(name, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(6.dp))
                        AxTag(word, tone, icon = if (word == "Live") "signal" else null)
                    }
                    Text(listOfNotNull(info.linkKind?.let { axLinkName(it) }, if (info.protocol == MeshProtocol.MESHCORE) "MeshCore" else "Meshtastic")
                        .joinToString(" · "), fontSize = 14.sp, color = t.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(axPresetName(info.preset) ?: "Preset not reported", fontSize = 15.sp, fontWeight = FontWeight.Bold,
                            color = if (info.preset != null) t.text else t.secondary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${stats.logged} RX", fontFamily = MonoFamily, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = t.text, maxLines = 1)
                    }
                    ConnectProgressView(st.progress, Modifier.fillMaxWidth(), compact = true)
                    if (st.state == RadioState.READY && !receiving) Text(status.headline, fontSize = 13.sp, color = t.warning)
                    if (st.state == RadioState.FAILED && st.detail.isNotBlank()) Text(st.detail, fontSize = 13.sp, color = t.alertText, maxLines = 3)
                    val unread = chat.unread.values.sum()
                    if (unread > 0) Text("$unread new message" + (if (unread == 1) "" else "s") + " · open Comms", fontSize = 13.sp, color = t.accent,
                        modifier = Modifier.clickable(onClickLabel = "Open Comms") { model.engine = e; model.tabRequest = Tab.CHAT })
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (e !== model.engine) DropdownMenuItem(text = { Text("Use radio $letter on the other screens") }, onClick = { menu = false; model.engine = e })
            DropdownMenuItem(text = { Text("Details") }, onClick = { menu = false; details = true })
            DropdownMenuItem(text = { Text("Disconnect radio $letter") }, onClick = { menu = false; model.engine = e; model.disconnectSelected() })
        }
    }
    if (details) meshsurvey.ui.review.ReceiverDetailDialog(model, e) { details = false }
}

/** A radio's model as people write it (T-Beam, Heltec V3), from its reported hardware model; null when it reports none. */
internal fun axRadioName(info: meshsurvey.core.radio.RadioInfo): String? =
    DeviceArt.forHw(info.hwModel)?.label?.removePrefix("LILYGO ")?.removePrefix("B&Q ") ?: DualSetup.modelName(info)

/** How a link is named on a card (Bluetooth, USB, TCP), shorter than [meshsurvey.core.radio.LinkKind.label]. */
internal fun axLinkName(k: meshsurvey.core.radio.LinkKind): String = when (k) {
    meshsurvey.core.radio.LinkKind.BLE -> "Bluetooth"
    meshsurvey.core.radio.LinkKind.SERIAL -> "USB"
    meshsurvey.core.radio.LinkKind.TCP -> "TCP"
    meshsurvey.core.radio.LinkKind.SIMULATED -> "Demo"
}

// ------------------------------------------------------------------ 02 Start a survey

/**
 * Frame 02: radios and position as two checked steps, the collection mode (just listen, a controlled test with its two roles,
 * or comparing radios) and the action that opens it. Listening needs nothing started: logging runs while a radio is connected.
 */
@Composable
private fun AxStartSurveyPage(model: UiModel, onOpen: (AxRadiosPage) -> Unit, onChoose: (Tab, TestRole?) -> Unit) {
    val t = Ax.tk
    val radios = activeReceivers(model)
    val states = radios.map { e -> key(e) { e.radioStatus.collectAsState().value } }
    val readyIdx = radios.indices.filter { states[it].state == RadioState.READY }
    val fix by model.engine.fix.collectAsState()
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    var mode by remember { mutableStateOf(0) }
    var role by remember { mutableStateOf(0) }
    AxPageBody(footer = {
        when (mode) {
            0 -> AxPrimaryButton("Listen on the map", Modifier.fillMaxWidth(), icon = "play") { onChoose(Tab.MAP, null) }
            1 -> AxPrimaryButton(if (role == 0) "Open send tests (A)" else "Open receive tests (B)", Modifier.fillMaxWidth(), icon = "right") {
                onChoose(Tab.TEST, if (role == 0) TestRole.A_SURVEY else TestRole.B_REFERENCE)
            }
            else -> AxPrimaryButton("Open Compare", Modifier.fillMaxWidth(), icon = "compare") { model.tabRequest = Tab.DUAL }
        }
    }) {
        val n = readyIdx.size
        AxStep("01", when { radios.isEmpty() -> "Connect a radio"; n == 0 -> "No radio ready yet"; n == 1 -> "One radio ready"
                n == 2 -> "Two radios ready"; else -> "$n radios ready" },
            readyIdx.joinToString("   ") { i -> "${'A' + i} · " + (axRadioName(states[i].info) ?: radios[i].radioLabel()) }.ifEmpty { "Bluetooth, USB or network" },
            done = n > 0) { onOpen(AxRadiosPage.CONNECT) }
        val fixAge = fix?.let { model.engine.logger.fixAgeMs(it) }
        AxStep("02", model.gpsOption?.let { "Use " + it.label.substringBefore(" (") } ?: "Choose a position",
            listOfNotNull(gpsShort(model), fixAge?.let { meshsurvey.core.status.StatusText.age(it) + " old" }).joinToString(" · "),
            done = fix != null && gpsState(fix, model.engine) != meshsurvey.core.status.StatusText.Gps.STALE) { onOpen(AxRadiosPage.POSITION) }
        AxSection("Collection mode")
        AxModeRow("antenna", "Just listen", "Record receptions without sending.", mode == 0) { mode = 0 }
        AxModeRow("send", "Controlled test", "With a partner's radio · nothing is sent until you start",
            mode == 1, tint = t.warning, fill = t.warningSurface) { mode = 1 }
        if (mode == 1) AxSegmented(listOf("Send tests (A)", "Receive tests (B)"), role) { role = it }
        AxModeRow("compare", "Compare radios", "Two receivers of the same kind side by side", mode == 2,
            tint = t.information, fill = t.raised) { mode = 2 }
        Text(if (rxOnly) "RX only stays on: this app sends nothing." else "RX only is off: tests you start may transmit.",
            fontSize = 14.sp, color = if (rxOnly) t.secondary else t.warning, modifier = Modifier.padding(top = 2.dp))
    }
}

/** A numbered step with a tick once it is done (frame 02). */
@Composable
private fun AxStep(n: String, title: String, sub: String, done: Boolean, onClick: () -> Unit) {
    val t = Ax.tk
    AxPanel(Modifier.clickable(onClickLabel = title, onClick = onClick)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.clip(RoundedCornerShape(5.dp)).background(t.selectedSurface).padding(horizontal = 8.dp, vertical = 3.dp)) {
                Text(n, fontFamily = MonoFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = t.accent)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sub, fontSize = 13.sp, color = t.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            AxIcon(if (done) "check" else "right", size = 22.dp, tint = if (done) t.accent else t.secondary)
        }
    }
}

/** A collection-mode choice: highlighted when chosen. */
@Composable
private fun AxModeRow(icon: String, title: String, sub: String, chosen: Boolean, tint: Color = Ax.tk.accent, fill: Color = Ax.tk.selectedSurface,
                      onClick: () -> Unit) {
    AxNavRow(icon, title, sub, tint = tint, fill = if (chosen) Color.Transparent else fill, highlight = chosen, chevron = false, onClick = onClick)
}

// ------------------------------------------------------------------ 05 Position source

/**
 * Frame 05: the position now (accuracy and age), the sources this device offers with the chosen one marked, and one action to
 * use it. The station has one position for every connected radio. A fixed position is set in Settings.
 */
@Composable
private fun AxPositionPage(model: UiModel, onSettings: () -> Unit, onDone: () -> Unit) {
    val t = Ax.tk
    val fix by model.engine.fix.collectAsState()
    val options = (listOf(RADIO_GPS_OPTION) + model.platform.gpsOptions() + model.sourceGpsOptions()).filter { !it.needsManual }
    val manual = model.platform.gpsOptions().any { it.needsManual }
    var pending by remember { mutableStateOf(model.gpsOption?.id ?: model.platform.defaultGps()?.id?.takeIf { id -> options.any { it.id == id } }) }
    val chosen = options.firstOrNull { it.id == pending }
    val inUse = chosen != null && chosen.id == model.gpsOption?.id
    AxPageBody(footer = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (model.gpsOption != null) AxSecondaryButton("Stop", Modifier.weight(0.6f), icon = "stop") { model.stopGps() }
            AxPrimaryButton(when { chosen == null -> "Done"; inUse -> "Done"; else -> "Use " + chosen.label.substringBefore(" (") },
                Modifier.weight(1.4f), icon = "check") {
                if (chosen != null && !inUse) model.startGps(chosen)
                onDone()
            }
        }
    }) {
        val f = fix
        val acc = f?.accuracyM
        val age = f?.let { model.engine.logger.fixAgeMs(it) }
        AxStats(listOf("Accuracy" to (if (f == null) "—" else acc?.let { "±${it.toInt()} m" } ?: "—"),
            "Fix age" to (age?.let { meshsurvey.core.status.StatusText.age(it) } ?: "—")))
        Text(gpsShort(model) + (model.gpsStatus.takeIf { it.isNotBlank() && it != "GPS off" }?.let { " · $it" } ?: ""), fontSize = 14.sp,
            color = if (f == null) t.warning else t.secondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
        AxPanel {
            options.forEachIndexed { i, g ->
                val value = when {
                    g.id == pending -> "Selected"
                    g.id == model.gpsOption?.id -> "In use"
                    g.id == RADIO_GPS_ID -> "Stationary"
                    g.id.startsWith(SOURCE_GPS_PREFIX) -> "External"
                    else -> ""
                }
                AxValueRow(g.label, value, valueColor = if (g.id == pending) t.accent else t.secondary,
                    divider = i < options.size - 1 || manual) { pending = g.id }
            }
            if (manual) AxValueRow("Fixed location", "In Settings", valueColor = t.secondary, divider = false, onClick = onSettings)
        }
        chosen?.note?.let { Text(it, fontSize = 13.sp, color = t.secondary) }
        AxInfoPanel("One position for every radio", "Each connected radio's receptions are logged with this position.")
    }
}

// ------------------------------------------------------------------ 06 Recording settings

/**
 * Frame 06: what the local record keeps and how logging carries on with the screen locked. Receptions are always logged while a
 * radio is connected (unless capture is paused); decoded summaries of non-text packets are the one switch.
 */
@Composable
private fun AxRecordingPage(model: UiModel, onDone: () -> Unit) {
    val t = Ax.tk
    val engine = model.engine
    val platform = model.platform
    val paused by engine.capturePaused.collectAsState()
    val bg by platform.backgroundStatus.collectAsState()
    var summaries by remember(engine) { mutableStateOf(engine.logger.config.storeSummaries) }
    var note by remember { mutableStateOf<String?>(null) }
    val many = activeReceivers(model).size > 1
    AxPageBody(footer = { AxPrimaryButton("Done", Modifier.fillMaxWidth(), icon = "check", onClick = onDone) }) {
        AxSection("Local record")
        AxPanel {
            AxValueRow("Passive receptions", if (paused) "Paused" else "Always logged", valueColor = if (paused) t.warning else t.accent)
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Telemetry summaries", fontSize = 15.sp, color = t.text, fontWeight = FontWeight.Medium)
                    Text("Decoded non-text packets" + if (many) " · ${engine.radioLabel()}" else "", fontSize = 12.sp, color = t.secondary)
                }
                androidx.compose.material3.Switch(summaries, { on ->
                    summaries = on; engine.setLoggerConfig(engine.logger.config.copy(storeSummaries = on))
                })
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(t.divider))
            AxValueRow("Background logging", if (bg == meshsurvey.core.background.BackgroundStatus.NotNeeded) "Not needed here" else bg.summary,
                valueColor = if (bg.isProblem) t.warning else t.secondary, divider = false) {
                if (bg is meshsurvey.core.background.BackgroundStatus.Failed) platform.retryBackground()
                else if (!platform.openBatterySettings()) { note = "Not needed on this device" }
            }
        }
        Text("While a radio is connected, logging continues with the screen locked (Android shows a notification).",
            fontSize = 13.sp, color = t.secondary)
        AxSection("Phone permissions")
        AxPanel {
            AxValueRow("App permissions", "Open", valueColor = t.accent) { if (!platform.openAppSettings()) { note = "Not available on this device" } }
            AxValueRow("Battery use", "Open", valueColor = t.accent, divider = false) { if (!platform.openBatterySettings()) { note = "Not needed on this device" } }
        }
        note?.let { Text(it, fontSize = 13.sp, color = t.warning) }
        AxInfoPanel("Message text stays out of survey logs", "Text message contents are never stored with receptions. Read chats in Comms.")
    }
}

// ------------------------------------------------------------------ 08 Other sources

/**
 * Frame 08: passive sources beside the mesh radios. Running sources with their counts and Stop, then adding a live source,
 * reading a saved file and what each technology can do here (the existing forms, unchanged). Every source only listens.
 */
@Composable
private fun AxOtherSourcesPage(model: UiModel) {
    val t = Ax.tk
    val hub = model.station.sources
    val statuses by hub.statuses.collectAsState()
    val platform = capabilityPlatform(model.platform.platformName)
    var open by remember { mutableStateOf<String?>(null) }
    AxPageBody {
        AxLockPanel("Receive only", "These sources never transmit. Their records stay separate from your radio receptions.")
        if (statuses.isNotEmpty()) {
            AxSection("Listening now")
            AxPanel {
                statuses.forEachIndexed { i, s ->
                    val state = when (s.state) {
                        meshsurvey.core.radio.LinkState.CONNECTED -> "Listening"; meshsurvey.core.radio.LinkState.CONNECTING -> "Connecting"
                        meshsurvey.core.radio.LinkState.DISCONNECTED -> "Disconnected"; meshsurvey.core.radio.LinkState.FAILED -> "Failed"
                    }
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.label, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("$state · ${s.received} heard" + (s.lastMs?.let { " · last ${model.platform.formatTime(it)}" } ?: ""),
                                fontSize = 13.sp, color = if (s.state == meshsurvey.core.radio.LinkState.FAILED) t.alertText else t.secondary)
                        }
                        Box(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "Stop ${s.label}") {
                            if (model.gpsOption?.id == SOURCE_GPS_PREFIX + s.id) model.stopGps()
                            hub.stop(s.id)
                        }.padding(start = 12.dp), contentAlignment = Alignment.Center) {
                            Text("Stop", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.accent)
                        }
                    }
                    if (i < statuses.size - 1) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(t.divider))
                }
            }
        }
        AxSection("Local inputs")
        AxNavRow("antenna", "Live source", "APRS, LoRaWAN, TAK, GPS and other receivers", highlight = open == "live",
            chevron = false) { open = if (open == "live") null else "live" }
        if (open == "live") AxPanel { Column(Modifier.padding(12.dp)) { LiveSourcesSection(model, showRunning = false) } }
        AxNavRow("file", "Saved records", "Import a supported file", highlight = open == "files", chevron = false) {
            open = if (open == "files") null else "files"
        }
        if (open == "files") AxPanel { Column(Modifier.padding(12.dp)) { ExternalImportsSection(model) } }
        AxNavRow("info", "What works here", sourcesSummary(platform), highlight = open == "caps", chevron = false,
            tint = t.information, fill = t.raised) { open = if (open == "caps") null else "caps" }
        if (open == "caps") AxPanel { Column(Modifier.padding(12.dp)) { SourcesSection(platform) } }
        AxSection("Data origin")
        AxPanel {
            AxValueRow("Source values", "As reported", valueColor = t.secondary)
            AxValueRow("Survey receptions", "Separate", valueColor = t.accent, divider = false)
        }
    }
}
