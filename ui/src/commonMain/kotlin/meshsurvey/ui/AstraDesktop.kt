package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.map.MapStyle
import meshsurvey.core.map.Metric
import meshsurvey.core.model.FixSource
import meshsurvey.core.model.Observation
import meshsurvey.core.model.Source
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.radio.RadioState

/*
 * Astra's Windows workspace (pack of Dec 26, frames W01–W08) in the Standard and Bright sun themes: the grouped sidebar
 * (Field, Review, Plan, Library), the context header over the content and the Map + live packets page (W01). Older themes
 * and the phone keep their own layouts. Nothing here sends anything to a radio: the only transmit-related control is the
 * same RX ONLY / STOP NOW key the phone strip has, with the same confirmation before transmissions are allowed.
 */

/** A prediction is shown as measured-vs-predicted on the map. */
private fun predictionShown(f: meshsurvey.core.map.MapFilter) = f.predictionId != null && f.compare

// ------------------------------------------------------------------ sidebar

/** Width of the expanded Astra sidebar (the frames' 236 px column); collapsed it is 76 dp like the older one. */
val AX_SIDEBAR_WIDTH = 236.dp

/** One sidebar destination: where it goes and when it shows as the open one. */
private class AxNavEntry(val label: String, val icon: String, val selected: Boolean, val badge: String? = null, val onClick: () -> Unit)

/**
 * Windows sidebar in Astra's themes (W01–W08 left column): MESH SURVEY at the top, destinations grouped under FIELD, REVIEW,
 * PLAN and LIBRARY, and the local workspace at the foot (tap for the saved screen layouts). Collapsed, only icons show.
 */
@Composable
internal fun AxDesktopSidebar(model: UiModel, tab: Tab, collapsed: Boolean, splitAllowed: Boolean, onOpen: (Tab) -> Unit) {
    val t = Ax.tk
    val all by model.station.receivers.collectAsState()
    var readyCount = 0
    all.forEach { e -> androidx.compose.runtime.key(e) { if (e.radioStatus.collectAsState().value.state == RadioState.READY) readyCount++ } }
    var tools by remember { mutableStateOf(false) }
    LaunchedEffect(model.openTools) { if (model.openTools) { tools = true; model.openTools = false } }
    val pred = predictionShown(model.mapFilter)
    val onMap = tab == Tab.MAP || tab == Tab.MONITOR
    fun settings(fold: String?) { model.settingsFold = fold; model.settingsOpen = true }

    val field = buildList {
        add(AxNavEntry("Dashboard", "home", tab == Tab.HOME) { onOpen(Tab.HOME) })
        if (splitAllowed) add(AxNavEntry("Map + live", "map", onMap && !(tab == Tab.MAP && pred)) {
            model.updateSplitView(true)
            if (!onMap) onOpen(Tab.MAP)
        }) else {
            // a narrow window has no room for both: the map and the packet list are two entries
            add(AxNavEntry("Map", "map", tab == Tab.MAP && !pred) { onOpen(Tab.MAP) })
            add(AxNavEntry("Live packets", "pulse", tab == Tab.MONITOR) { onOpen(Tab.MONITOR) })
        }
        add(AxNavEntry("Comms", "chat", tab == Tab.CHAT) { onOpen(Tab.CHAT) })
        add(AxNavEntry("Radios", "antenna", tab == Tab.SETUP, badge = readyCount.takeIf { it > 0 }?.toString()) { onOpen(Tab.SETUP) })
    }
    val review = listOf(
        AxNavEntry("Session replay", "history", tab == Tab.HISTORY) { onOpen(Tab.HISTORY) },
        AxNavEntry("Compare", "compare", tab == Tab.DUAL) { onOpen(Tab.DUAL) },
        // the map with a coverage prediction: opens the prediction picker on the map (as Tools › Prediction does)
        AxNavEntry("Predictions", "layers", tab == Tab.MAP && pred) { onOpen(Tab.MAP); model.openPrediction = true },
        AxNavEntry("Fleet health", "mesh", tab == Tab.FLEET) { onOpen(Tab.FLEET) },
    )
    val mapped = setOf(Tab.HOME, Tab.MAP, Tab.MONITOR, Tab.CHAT, Tab.SETUP, Tab.HISTORY, Tab.DUAL, Tab.FLEET, Tab.PROJECTS)
    val plan = listOf(
        AxNavEntry("Project Desk", "folder", tab == Tab.PROJECTS) { onOpen(Tab.PROJECTS) },
        AxNavEntry("Node builder", "cube", model.nodeBuilderOpen) { model.nodeBuilderOpen = true },
        // every other screen opens from All tools, so it shows as the open entry while one of them is up
        AxNavEntry("All tools", "grid", tools || tab !in mapped) { tools = true },
    )
    val library = listOf(
        AxNavEntry("Export", "export", false) { settings("Data") },
        AxNavEntry("Data and privacy", "shield", false) { settings("Community") },
        AxNavEntry("Settings", "settings", model.settingsOpen) { settings(null) },
    )

    androidx.compose.animation.core.animateDpAsState(if (collapsed) 76.dp else AX_SIDEBAR_WIDTH).let { w ->
    Column(Modifier.width(w.value).fillMaxHeight().background(t.strip).drawBehind {
        drawLine(t.divider, Offset(size.width - 1f, 0f), Offset(size.width - 1f, size.height), 1.dp.toPx())
    }) {
        // wordmark, with the collapse toggle beside it (under it when collapsed)
        if (collapsed) Column(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            SvlMark(Modifier.size(32.dp), t.text, t.accent)
            AxIconButton("right", "Expand the sidebar", tint = t.secondary) { model.updateSidebar(false) }
        } else Row(Modifier.fillMaxWidth().padding(start = 18.dp, top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            SvlMark(Modifier.size(32.dp), t.text, t.accent)
            Spacer(Modifier.width(9.dp))
            Text("MESH", style = Condensed.copy(fontSize = 26.sp, letterSpacing = 0.4.sp), color = t.text, maxLines = 1)
            Spacer(Modifier.width(5.dp))
            Text("SURVEY", style = Condensed.copy(fontSize = 26.sp, letterSpacing = 0.4.sp), color = t.accent, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(36.dp).clickable(onClickLabel = "Collapse the sidebar") { model.updateSidebar(true) }
                .semantics { contentDescription = "Collapse the sidebar" }, contentAlignment = Alignment.Center) {
                AxIcon("left", size = 18.dp, tint = t.secondary)
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp)) {
            AxNavGroup("Field", field, collapsed, first = true)
            AxNavGroup("Review", review, collapsed)
            AxNavGroup("Plan", plan, collapsed)
            AxNavGroup("Library", library, collapsed)
        }
        AxWorkspaceFooter(model, tab, collapsed)
    }
    }
    if (tools) ToolsSheet(model) { tools = false }
}

@Composable
private fun AxNavGroup(title: String, entries: List<AxNavEntry>, collapsed: Boolean, first: Boolean = false) {
    val t = Ax.tk
    if (collapsed) { if (!first) Box(Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 10.dp).height(1.dp).background(t.divider)) }
    else Text(title.uppercase(), style = axLabel(13.sp), color = t.secondary, maxLines = 1,
        modifier = Modifier.padding(start = 12.dp, top = if (first) 10.dp else 22.dp, bottom = 6.dp))
    entries.forEach { e -> AxNavRow(e, collapsed) }
}

/** One destination: icon and label, 44 dp tall; the open one on the selected surface with an accent bar at its left edge. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AxNavRow(e: AxNavEntry, collapsed: Boolean) {
    val t = Ax.tk
    val fg = if (e.selected) t.accent else t.text
    val row: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp))
            .background(if (e.selected) t.selectedSurface else Color.Transparent)
            .drawBehind { if (e.selected) drawRect(t.accent, size = Size(3.dp.toPx(), size.height)) }
            .semantics { role = Role.Tab; selected = e.selected; contentDescription = e.label }
            .clickable(onClickLabel = e.label, onClick = e.onClick)
            .padding(start = if (collapsed) 0.dp else 12.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.spacedBy(14.dp)) {
            Box {
                AxIcon(e.icon, size = 22.dp, tint = fg)
                if (collapsed && e.badge != null) Box(Modifier.align(Alignment.TopEnd).size(8.dp).clip(RoundedCornerShape(4.dp)).background(t.accent))
            }
            if (!collapsed) {
                Text(e.label, fontSize = 16.sp, fontWeight = if (e.selected) FontWeight.Bold else t.bodyWeight.let { if (it == FontWeight.Bold) FontWeight.SemiBold else FontWeight.Medium },
                    color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (e.badge != null) Box(Modifier.clip(RoundedCornerShape(5.dp)).background(t.selectedSurface)
                    .border(1.dp, t.accent.copy(alpha = 0.6f), RoundedCornerShape(5.dp)).padding(horizontal = 7.dp, vertical = 1.dp)) {
                    Text(e.badge, style = axLabel(13.sp), color = t.accent, maxLines = 1)
                }
            }
        }
    }
    if (collapsed) TooltipBox(positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(), tooltip = { PlainTooltip { Text(e.label) } },
        state = rememberTooltipState()) { row() } else row()
}

/** Foot of the sidebar: everything is kept on this computer; the line under it names the screen layout (tap to change it). */
@Composable
private fun AxWorkspaceFooter(model: UiModel, tab: Tab, collapsed: Boolean) {
    val t = Ax.tk
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(1.dp).background(t.divider))
    Box(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClickLabel = "Screen layouts") { open = true }
            .semantics { contentDescription = "Local workspace. Layout: " + (model.workspaceName ?: "none") + ". Tap for screen layouts." }
            .padding(start = if (collapsed) 0.dp else 20.dp, end = if (collapsed) 0.dp else 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.spacedBy(10.dp)) {
            AxIcon("storage", size = 20.dp, tint = t.accent)
            if (!collapsed) Column(Modifier.weight(1f)) {
                Text("Local workspace", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1, softWrap = false,
                    overflow = TextOverflow.Ellipsis)
                Text((model.workspaceName ?: "Default layout") + "  /  This PC", fontSize = 13.sp, color = t.secondary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        WorkspaceMenu(model, tab, open) { open = false }
    }
}

// ------------------------------------------------------------------ context header

/** Where the open page sits in the sidebar groups (first part of the header's breadcrumb). */
private fun axGroupOf(tab: Tab): String = when (tab) {
    Tab.HOME, Tab.MAP, Tab.MONITOR, Tab.CHAT, Tab.SETUP, Tab.TEST, Tab.PINGS -> "Field"
    Tab.HISTORY, Tab.DUAL, Tab.FLEET, Tab.OBSERVER, Tab.DIAGNOSTICS -> "Review"
    Tab.PROJECTS, Tab.RF, Tab.ROUTES, Tab.TOPOLOGY, Tab.SOLAR, Tab.DEPLOYMENTS, Tab.NETSIM, Tab.ACTIVE_PREVIEW -> "Plan"
    else -> "Tools"
}

/**
 * Windows context header in Astra's themes (W01–W08 top row): breadcrumb (Session › Live session on the map and packet pages,
 * group › page elsewhere), receivers logging, the clock, the RX ONLY key and the Standard / Bright sun switch. Reviewing a saved
 * run swaps the right side to "On this device · LOCAL", as the phone strip does. The key turns into STOP NOW while this app sends.
 */
@Composable
fun AxDesktopHeader(model: UiModel, tab: Tab) {
    val t = Ax.tk
    val engine = model.engine
    val fix by engine.fix.collectAsState()
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    val receivers = activeReceivers(model)
    val states = receivers.map { e -> androidx.compose.runtime.key(e) { e.radioStatus.collectAsState().value.state } }
    val simulated = engine.source() == Source.SIMULATED || fix?.source == FixSource.SIMULATED
    val reviewing = model.review.reviewing
    val stoppable = stoppableRunning(model)
    var now by remember { mutableStateOf(model.station.clock.wallMs()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1000); now = model.station.clock.wallMs() } }
    var details by remember { mutableStateOf(false) }
    var confirmTx by remember { mutableStateOf(false) }
    var themes by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(t.canvas).drawBehind {
            drawLine(t.divider, Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1.dp.toPx())
        }.heightIn(min = 76.dp).padding(start = 28.dp, end = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        // breadcrumb
        val live = tab == Tab.MAP || tab == Tab.MONITOR
        val (first, second) = when {
            live && reviewing -> "Session" to ("Saved run" + (model.review.playheadMs?.let { " · " + model.platform.formatTime(it).take(5) } ?: ""))
            live -> "Session" to "Live session"
            else -> axGroupOf(tab) to axTitle(tab)
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AxIcon("folder", size = 20.dp, tint = t.text)
            Text(first, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1)
            AxIcon("right", size = 16.dp, tint = t.secondary)
            Text(second, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = t.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (reviewing && !stoppable) {
            AxIcon("storage", size = 20.dp, tint = t.text)
            Text("On this device", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = t.text, maxLines = 1)
            AxHeaderKey("LOCAL", "storage", t.selectedSurface, t.accent, t.accent.copy(alpha = 0.6f), "This run is saved on this device only") { }
        } else {
            // receivers: tap to see each radio and pick the one the pages show
            Box {
                val ready = states.count { it == RadioState.READY }
                val gap = receivers.isNotEmpty() && ready in 1 until receivers.size
                val (icon, label, tint) = when {
                    simulated -> Triple("play", "Simulated", t.information)
                    receivers.isEmpty() -> Triple("offline", "No radio", t.secondary)
                    gap -> Triple("signal", states.mapIndexed { i, s -> "${'A' + i} " + if (s == RadioState.READY) "on" else "gap" }.joinToString(" · "), t.warning)
                    ready == 0 -> Triple("offline", if (states.any { it == RadioState.CONNECTING || it == RadioState.DOWNLOADING_CONFIG }) "Connecting" else "Not logging", t.warning)
                    else -> Triple("signal", "$ready logging", t.accent)
                }
                Row(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "Show radio status") { details = true }.padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AxIcon(icon, size = 19.dp, tint = tint)
                    Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = tint, maxLines = 1)
                }
                DropdownMenu(details, { details = false }) {
                    if (receivers.isEmpty()) DropdownMenuItem(text = { Text("No radio connected. Open Radios to connect one.") },
                        onClick = { details = false; model.tabRequest = Tab.SETUP })
                    receivers.forEachIndexed { i, e ->
                        DropdownMenuItem(text = {
                            Column {
                                Text((if (e === engine) "▸ " else "") + "Radio ${'A' + i} · ${e.radioLabel()}", fontWeight = FontWeight.SemiBold)
                                Text(radioLabel(states[i]), fontSize = 12.sp, color = Pal.muted)
                            }
                        }, onClick = { model.engine = e; details = false })
                    }
                    if (simulated) DropdownMenuItem(text = { Text("Demo data: not from a real radio or GPS", color = t.information) }, onClick = { details = false })
                }
            }
            Text(model.platform.formatTime(now).take(5), fontFamily = MonoFamily, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1,
                modifier = Modifier.padding(horizontal = 10.dp))
            when {
                stoppable -> AxHeaderKey("STOP NOW", "stop", t.stopFill, t.stopText, t.stopFill, "Stop every test and transmission now") {
                    stopDualAndTransmissions(model, model.dualRuns.values.toList()) }
                rxOnly -> AxHeaderKey("RX ONLY", "lock", t.selectedSurface, t.accent, t.accent.copy(alpha = 0.6f),
                    "Receive only is on. Click to allow tests you start to transmit") { confirmTx = true }
                else -> AxHeaderKey("TX REVIEW", "send", t.reviewFill, t.reviewText, t.reviewFill,
                    "Tests you start may transmit. Click to switch to receive only") { model.station.setRxOnly(true) }
            }
        }
        Box(Modifier.width(1.dp).height(40.dp).background(t.divider))
        // theme switch: Standard and Bright sun here; the other themes stay in Settings › Appearance
        Box {
            Row(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "Change the theme") { themes = true }.padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AxIcon(if (t.dark) "exposure" else "sun", size = 20.dp, tint = t.text)
                Text(t.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1)
                AxIcon("down", size = 18.dp, tint = t.text)
            }
            DropdownMenu(themes, { themes = false }) {
                listOf(ThemeMode.STANDARD, ThemeMode.SUN).forEach { m ->
                    DropdownMenuItem(text = { Text(m.label + if (model.theme == m) "  ✓" else "") }, onClick = { themes = false; model.updateTheme(m) })
                }
                DropdownMenuItem(text = { Text("Other themes…", color = Pal.muted) },
                    onClick = { themes = false; model.settingsFold = "Appearance"; model.settingsOpen = true })
            }
        }
    }
    if (confirmTx) androidx.compose.material3.AlertDialog(onDismissRequest = { confirmTx = false },
        title = { Text("Allow transmissions?") },
        text = { Text("The app may then send tests you start (and, if switched on in the Lab tab, experimental pings and answers). " +
            "Passive logging never transmits. This setting describes what this app does; it cannot silence the radio's own firmware.") },
        confirmButton = { TextButton(onClick = { model.station.setRxOnly(false); confirmTx = false }) { Text("Allow") } },
        dismissButton = { TextButton(onClick = { confirmTx = false }) { Text("Keep RX only") } })
}

/** A framed key in the header (RX ONLY, LOCAL, STOP NOW): icon and caps label, 34 dp box in a 48 dp click area. */
@Composable
private fun AxHeaderKey(text: String, icon: String, fill: Color, ink: Color, border: Color, label: String, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center) {
        Row(Modifier.clip(RoundedCornerShape(5.dp)).background(fill).border(1.dp, border, RoundedCornerShape(5.dp))
            .heightIn(min = 34.dp).width(128.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AxIcon(icon, size = 16.dp, tint = ink)
            Text(text, style = axLabel(15.sp), color = ink, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

/** Page title row of a Windows page (W01–W08): the title at the left in the condensed face, actions at the right. */
@Composable
fun AxDesktopPageTitle(title: String, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = Condensed.copy(fontSize = 38.sp, letterSpacing = 0.2.sp), color = Ax.tk.text, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        actions()
    }
}

// ------------------------------------------------------------------ W01 · Map + live packets

/** One row of the live table: the radio that heard it and the reception. */
private typealias AxRx = Pair<SurveyEngine, Observation>

private fun axRxKey(p: AxRx) = "${p.second.id}:${p.second.packetId}:${p.second.rxMs}:${p.second.receiverNode}"

/**
 * W01 in Astra's themes: page title with Filter receivers and Pause / Resume packet list, the map (Best SNR / RSSI / Prediction
 * tabs above it, the signal key below) beside the live packet table (receiver tabs above it, the selected packet's detail below).
 * Only receptions this app logged are shown; selecting a row with a position centres the map there. The divider can be dragged
 * as before, and its share is kept. The full Live packets page (event log, chart, waterfall, HUD) stays one click away.
 */
@Composable
internal fun AxSplitMapLive(model: UiModel, frac: Float, onFrac: (Float) -> Unit) {
    val t = Ax.tk
    val receivers by model.station.receivers.collectAsState()
    val lists = ArrayList<Pair<SurveyEngine, List<Observation>>>()
    receivers.forEach { e -> androidx.compose.runtime.key(e) { lists += e to e.recent.collectAsState().value } }
    val nodes by model.engine.nodes.collectAsState()
    val active = activeReceivers(model).ifEmpty { receivers }
    val f = model.mapFilter
    val merged: List<AxRx> = lists.flatMap { (e, l) -> l.map { e to it } }.sortedByDescending { it.second.rxMs }.take(300)
    val shownAll = merged.filter { f.receiverNode == null || it.second.receiverNode == f.receiverNode }
    var frozen by remember { mutableStateOf<List<AxRx>?>(null) }
    val waiting = frozen?.let { fr -> val top = fr.maxOfOrNull { it.second.rxMs } ?: Long.MIN_VALUE; shownAll.count { it.second.rxMs > top } } ?: 0
    val rows = frozen?.filter { f.receiverNode == null || it.second.receiverNode == f.receiverNode } ?: shownAll
    var selectedKey by remember { mutableStateOf<String?>(null) }
    val selected = rows.firstOrNull { axRxKey(it) == selectedKey }
    var opened by remember { mutableStateOf<AxRx?>(null) }
    var pickRx by remember { mutableStateOf(false) }
    fun letterOf(e: SurveyEngine): String = active.indexOf(e).takeIf { it >= 0 }?.let { "${'A' + it}" } ?: "–"
    fun nodeOf(e: SurveyEngine, o: Observation) = nodes[o.fromNode] ?: e.nodes.value[o.fromNode]
    fun pickReceiver(e: SurveyEngine?) { model.mapFilter = f.copy(receiverNode = e?.radio?.info?.myNodeNum) }

    Column(Modifier.fillMaxSize().background(t.canvas).padding(horizontal = 28.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        AxDesktopPageTitle("Map + live packets") {
            AxIconButton("expand", "Full-size map (leave Map + live)", tint = t.secondary) { model.updateSplitView(false); model.tabRequest = Tab.MAP }
            Box {
                AxSecondaryButton("Filter receivers", Modifier.width(230.dp), icon = "filter") { pickRx = true }
                DropdownMenu(pickRx, { pickRx = false }) {
                    DropdownMenuItem(text = { Text("All receivers" + if (f.receiverNode == null) "  ✓" else "") }, onClick = { pickRx = false; pickReceiver(null) })
                    active.forEachIndexed { i, e ->
                        val num = e.radio.info.myNodeNum
                        DropdownMenuItem(enabled = num != null, text = {
                            Text("Only ${'A' + i} · ${e.radioLabel()}" + if (num != null && f.receiverNode == num) "  ✓" else "")
                        }, onClick = { pickRx = false; pickReceiver(e) })
                    }
                    Text("Filters the map and this list. Recording carries on for every radio.", fontSize = 12.sp, color = Pal.muted,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).width(260.dp))
                }
            }
            if (frozen == null) AxPrimaryButton("Pause packet list", Modifier.width(230.dp), icon = "pause") { frozen = shownAll }
            else AxPrimaryButton(if (waiting > 0) "Resume · $waiting new" else "Resume packet list", Modifier.width(230.dp), icon = "play") { frozen = null }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val totalPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            Row(Modifier.fillMaxSize()) {
                // ---- left: metric tabs, the map, the signal key
                Column(Modifier.weight(frac).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    val sel = if (predictionShown(f)) 2 else if (f.metric == Metric.RSSI) 1 else 0
                    AxSegmented(listOf("Best SNR", "RSSI", "Prediction"), sel) { i ->
                        when (i) {
                            0 -> model.mapFilter = f.copy(metric = Metric.SNR, compare = false, style = MapStyle.SIGNAL)
                            1 -> model.mapFilter = f.copy(metric = Metric.RSSI, compare = false, style = MapStyle.SIGNAL)
                            else -> if (f.predictionId != null) model.mapFilter = f.copy(compare = true) else model.openPrediction = true
                        }
                    }
                    val shape = RoundedCornerShape(10.dp)
                    Box(Modifier.weight(1f).fillMaxWidth().clip(shape).border(t.outlineWidth.dp, t.stroke.copy(alpha = if (t.dark) 0.75f else 1f), shape)) {
                        // phone-width map controls only when the map pane itself is narrow (as in the older split view)
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            androidx.compose.runtime.CompositionLocalProvider(LocalCompact provides (maxWidth < 600.dp)) { MapScreen(model) }
                        }
                    }
                    if (!predictionShown(f)) AxBandKey(if (f.metric == Metric.RSSI) "Best RSSI" else "Best SNR", "${f.cellM} m cells", null,
                        note = if (f.metric == Metric.RSSI) "dBm per cell · empty map space has no measurement" else "dB per cell · empty map space has no measurement",
                        rssi = f.metric == Metric.RSSI)
                }
                // ---- divider (drag sideways)
                Box(Modifier.fillMaxHeight().width(22.dp)
                    .semantics { contentDescription = "Divider between the map and the packet list; drag sideways" }
                    .axSplitDrag { dx -> onFrac((frac + dx / totalPx).coerceIn(SPLIT_MIN_FRAC, SPLIT_MAX_FRAC)) },
                    contentAlignment = Alignment.Center) {
                    Box(Modifier.width(3.dp).height(36.dp).clip(RoundedCornerShape(2.dp)).background(t.divider))
                }
                // ---- right: receiver tabs, the table, the selected packet
                Column(Modifier.weight(1f - frac).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    val counts = active.map { e -> e.radio.info.myNodeNum.let { n -> merged.count { it.second.receiverNode == n && n != null } } }
                    val rxSel = if (f.receiverNode == null) 0 else active.indexOfFirst { it.radio.info.myNodeNum == f.receiverNode }.let { if (it < 0) -1 else it + 1 }
                    AxSegmented(listOf("All · ${merged.size}") + active.mapIndexed { i, _ -> "${'A' + i} · ${counts[i]}" }, rxSel) { i ->
                        if (i == 0) pickReceiver(null) else pickReceiver(active[i - 1])
                    }
                    AxPanel(Modifier.weight(1f)) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            AxIcon("pulse", size = 22.dp, tint = t.accent)
                            Text("Live packets", style = Condensed.copy(fontSize = 24.sp), color = t.text, maxLines = 1)
                            if (rows.any { it.second.source == Source.SIMULATED }) AxTag("Simulated", t.information)
                            Spacer(Modifier.weight(1f))
                            val newest = rows.firstOrNull()?.second?.rxMs
                            Text((if (frozen != null) "List paused" else "Live") + (newest?.let { "  ·  " + model.platform.formatTime(it) } ?: ""),
                                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = t.secondary, maxLines = 1)
                            var more by remember { mutableStateOf(false) }
                            Box {
                                AxIconButton("more", "More live views", tint = t.secondary) { more = true }
                                DropdownMenu(more, { more = false }) {
                                    DropdownMenuItem(text = { Text("Full Live packets page (event log, chart, waterfall)") },
                                        onClick = { more = false; model.updateSplitView(false); model.tabRequest = Tab.MONITOR })
                                    if (hudOffered(model)) DropdownMenuItem(text = { Text("HUD (heads-up display)") }, onClick = { more = false; model.hudOpen = true })
                                }
                            }
                        }
                        AxPacketHeaderRow()
                        if (rows.isEmpty()) Text(if (frozen != null) "Nothing in the paused list for this receiver."
                            else "Nothing received yet. Receptions appear here as your radio hears them.",
                            fontSize = 15.sp, color = t.secondary, modifier = Modifier.padding(18.dp))
                        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                            items(rows) { p ->
                                val (e, o) = p
                                val n = nodeOf(e, o)
                                AxPacketRow(model, o, n?.longName?.takeIf { it.isNotBlank() } ?: n?.shortName ?: MeshEnums.nodeId(o.fromNode),
                                    letterOf(e), axRxKey(p) == selectedKey) {
                                    selectedKey = axRxKey(p)
                                    val lat = o.lat; val lon = o.lon
                                    if (lat != null && lon != null) { model.mapFollow = false; model.map.centerOn(lat, lon) }
                                }
                            }
                        }
                    }
                    // the selected packet (the newest one until a row is chosen)
                    val focus = selected ?: rows.firstOrNull()
                    if (focus != null) AxPanel {
                        val (e, o) = focus
                        val n = nodeOf(e, o)
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(((if (selected != null) "Selected packet" else "Newest packet") + "  /  " + packetTypeLabel(o.type)).uppercase(),
                                    style = axLabel(14.sp), color = t.accent, maxLines = 1)
                                val hops = when (val h = o.hopsAway) { null -> "hops unknown"; 0 -> "direct to ${letterOf(e)}"; 1 -> "1 hop to ${letterOf(e)}"; else -> "$h hops to ${letterOf(e)}" }
                                Text((n?.longName?.takeIf { it.isNotBlank() } ?: n?.shortName ?: MeshEnums.nodeId(o.fromNode)) + "  ·  " +
                                    hops.replaceFirstChar { it.uppercase() }, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Text(listOf(o.snr?.let { axSigned(it) + " dB SNR" } ?: "SNR not reported", o.rssi?.let { axMinus(it.toString()) + " dBm RSSI" } ?: "RSSI not reported")
                                    .joinToString("   /   "), fontSize = 14.sp, color = t.secondary, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                            AxSecondaryButton("Details", Modifier.width(150.dp), icon = "right") { opened = focus }
                        }
                    }
                }
            }
        }
    }
    opened?.let { (e, o) -> AxPacketDetailsDialog(model, e, o, nodeOf(e, o)) { opened = null } }
}

@Composable
private fun Modifier.axSplitDrag(onDelta: (Float) -> Unit): Modifier =
    this.draggable(rememberDraggableState(onDelta), Orientation.Horizontal)

private const val W_TIME = 92
private const val W_RX = 44
private const val W_SNR = 58
private const val W_RSSI = 62
private const val W_HOPS = 52

@Composable
private fun AxPacketHeaderRow() {
    val t = Ax.tk
    Row(Modifier.fillMaxWidth().background(t.raised).heightIn(min = 40.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        AxColHead("TIME", Modifier.width(W_TIME.dp)); AxColHead("SENDER", Modifier.weight(1.25f)); AxColHead("TYPE", Modifier.weight(1f))
        AxColHead("RX", Modifier.width(W_RX.dp), true); AxColHead("SNR", Modifier.width(W_SNR.dp), true); AxColHead("RSSI", Modifier.width(W_RSSI.dp), true)
        AxColHead("HOPS", Modifier.width(W_HOPS.dp), true)
    }
}

@Composable
private fun AxColHead(s: String, m: Modifier, center: Boolean = false) = Text(s, style = axLabel(13.sp), color = Ax.tk.secondary, maxLines = 1,
    modifier = m, textAlign = if (center) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start)

/** One reception in the W01 table; the selected one on the selected surface with an accent bar. */
@Composable
private fun AxPacketRow(model: UiModel, o: Observation, sender: String, letter: String, selected: Boolean, onClick: () -> Unit) {
    val t = Ax.tk
    val center = androidx.compose.ui.text.style.TextAlign.Center
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).background(if (selected) t.selectedSurface else Color.Transparent)
            .drawBehind { if (selected) drawRect(t.accent, size = Size(4.dp.toPx(), size.height)) }
            .semantics { this.selected = selected }
            .clickable(onClickLabel = "Select this packet", onClick = onClick).padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(model.platform.formatTime(o.rxMs), fontFamily = MonoFamily, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = t.text,
                maxLines = 1, modifier = Modifier.width(W_TIME.dp))
            Text(sender, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1.25f).padding(end = 6.dp))
            Text(packetTypeLabel(o.type) + if (o.status == meshsurvey.core.model.RxStatus.QUEUED_LATE) " (late)" else "", fontSize = 15.sp,
                color = t.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 6.dp))
            Box(Modifier.width(W_RX.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(width = 28.dp, height = 26.dp).clip(RoundedCornerShape(5.dp)).background(t.raised)
                    .border(1.dp, (if (letter == "A") t.accent else t.information).copy(alpha = 0.5f), RoundedCornerShape(5.dp)),
                    contentAlignment = Alignment.Center) {
                    Text(letter, style = axLabel(14.sp), color = if (letter == "A") t.accent else t.information, maxLines = 1)
                }
            }
            Text(o.snr?.let { axSigned(it) } ?: "–", fontFamily = MonoFamily, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                color = when { o.snr == null -> t.secondary; o.snr!! < 0 -> t.warning; else -> t.accent }, textAlign = center, modifier = Modifier.width(W_SNR.dp))
            Text(o.rssi?.let { axMinus(it.toString()) } ?: "–", fontFamily = MonoFamily, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = t.text,
                maxLines = 1, textAlign = center, modifier = Modifier.width(W_RSSI.dp))
            Text(o.hopsAway?.toString() ?: "–", fontFamily = MonoFamily, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1,
                textAlign = center, modifier = Modifier.width(W_HOPS.dp))
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(t.divider))
    }
}

/** Every stored field of one reception (message text is never stored), from the Details button. */
@Composable
private fun AxPacketDetailsDialog(model: UiModel, e: SurveyEngine, o: Observation, n: meshsurvey.core.proto.NodeRecord?, onClose: () -> Unit) {
    val t = Ax.tk
    androidx.compose.material3.AlertDialog(onDismissRequest = onClose,
        title = { Text(n?.longName?.takeIf { it.isNotBlank() } ?: n?.shortName ?: MeshEnums.nodeId(o.fromNode)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                packetFields(model, e, o, n).forEach { (l, v) ->
                    Row {
                        Text(l, fontSize = 13.sp, color = t.secondary, modifier = Modifier.width(110.dp))
                        Text(v, fontSize = 14.sp, color = t.text, modifier = Modifier.weight(1f))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } })
}

private fun axMinus(s: String) = s.replace('-', '−')
private fun axSigned(v: Double) = axMinus((if (v > 0) "+" else "") + fmt(v, 1))
