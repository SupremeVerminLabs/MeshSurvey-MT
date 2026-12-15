package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.toolkit.ToolCatalog

/** Field Edition Tools: searchable, pinned and recent first, then Survey / Compare / Plan / Diagnose. Full screen on phones. */
@Composable
fun ToolsSheet(model: UiModel, onClose: () -> Unit) {
    val store = model.station.store
    var query by remember { mutableStateOf("") }
    var pinned by remember { mutableStateOf(ToolCatalog.parseIds(store.getMeta("tools_pinned"))) }
    var recent by remember { mutableStateOf(ToolCatalog.parseIds(store.getMeta("tools_recent"))) }
    val ctx = toolContext(model)

    fun open(t: ToolCatalog.Tool) {
        recent = ToolCatalog.touch(recent, t.id)
        onClose()
        openTool(model, t)
    }
    fun togglePin(t: ToolCatalog.Tool) {
        pinned = if (t.id in pinned) pinned - t.id else pinned + t.id
        store.setMeta("tools_pinned", pinned.joinToString(","))
        model.favouritesVersion++
    }

    androidx.compose.ui.window.Dialog(onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Tools", style = androidx.compose.material3.MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(query, { query = it }, label = { Text("Search tools") }, singleLine = true,
                        leadingIcon = if (Field.on) ({ FieldIcon("search", size = 20.dp, tint = Pal.muted) }) else null,
                        trailingIcon = if (Field.on && query.isNotEmpty()) ({
                            androidx.compose.material3.IconButton(onClick = { query = "" }, Modifier.semantics { contentDescription = "Clear search" }) {
                                FieldIcon("close", size = 18.dp) } }) else null,
                        keyboardOptions = DoneKeyboard, keyboardActions = doneActions(), modifier = Modifier.fillMaxWidth())
                    Text("Offline tools never use the radio. RX only tools listen. Tools marked Sends transmit, and only when you start them.",
                        fontSize = 12.sp, color = Pal.muted)
                    val found = ToolCatalog.search(query)
                    val quick = if (query.isBlank()) ToolCatalog.quick(pinned, recent) else emptyList()
                    if (quick.isNotEmpty()) {
                        ToolHeader("Favourites and recent")
                        quick.forEach { ToolRow(it, ctx, it.id in pinned, { open(it) }, { togglePin(it) }) }
                    }
                    ToolCatalog.Group.entries.forEach { g ->
                        val inGroup = found.filter { it.group == g }
                        if (inGroup.isEmpty()) return@forEach
                        ToolHeader(g.label)
                        inGroup.forEach { ToolRow(it, ctx, it.id in pinned, { open(it) }, { togglePin(it) }) }
                    }
                    if (found.isEmpty()) Text("No tool matches \"$query\".", color = Pal.warn)
                }
            }
        }
    }
}

@Composable
private fun ToolHeader(text: String) =
    Text(text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 10.dp))

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ToolRow(t: ToolCatalog.Tool, ctx: ToolCatalog.Context, pinned: Boolean, onOpen: () -> Unit, onPin: () -> Unit) {
    val missing = ToolCatalog.missing(t, ctx)
    Row(Modifier.fillMaxWidth().heightIn(min = Dimens.touch).background(Pal.overlay, RoundedCornerShape(4.dp))
        .clickable(onClickLabel = "Open ${t.name}", onClick = onOpen).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val narrow = Dimens.gutter <= 16.dp
        if (Field.on) FieldIcon(t.id, Modifier.padding(end = if (narrow) 10.dp else 12.dp), size = if (narrow) 22.dp else 26.dp, tint = StageInk.rx)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // the air label wraps under a long name instead of being squeezed into a column of letters
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(t.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                AirBadge(t.air, 12.sp, Modifier.align(Alignment.CenterVertically))
            }
            Text(t.summary, fontSize = 12.sp, color = Pal.muted)
            Text(missing?.let { "Needs: " + radiosWhere(it) } ?: "Ready", fontSize = 12.sp, color = if (missing == null) Pal.ok else Pal.warn)
        }
        TextButton(onClick = onPin, modifier = Modifier.heightIn(min = Dimens.touch).semantics {
            selected = pinned; contentDescription = if (pinned) "Remove favourite: ${t.name}" else "Add favourite: ${t.name}" }) {
            if (Field.on) { FieldIcon("favorite", Modifier.padding(end = 4.dp), size = 18.dp, tint = if (pinned) StageInk.rx else Pal.muted)
                Text("Favourite", fontSize = 12.sp, fontWeight = if (pinned) FontWeight.Bold else FontWeight.Normal) }
            else Text(if (pinned) "★ Favourite" else "☆ Favourite", fontSize = 12.sp) }
    }
}

@Composable
internal fun toolContext(model: UiModel): ToolCatalog.Context {
    val all by model.station.receivers.collectAsState()
    val expTx by model.station.shared.experimentalTx.collectAsState()
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    val fix by model.engine.fix.collectAsState()
    val live = all.filter { it.connectionWanted.collectAsState().value && !model.station.isSimulated(it) }
    val g = gpsState(fix, model.engine)
    return ToolCatalog.Context(
        liveRadios = live.size,
        sameProtocolPair = live.groupBy { it.dualProtocol() }.values.any { it.size >= 2 },
        gpsUsable = g == meshsurvey.core.status.StatusText.Gps.FRESH || g == meshsurvey.core.status.StatusText.Gps.FIXED,
        experimentalTx = expTx, rxOnly = rxOnly)
}

/** Opens a tool from anywhere (Tools list, dashboard favourites, sidebar) and remembers it as recently used. */
internal fun openTool(model: UiModel, t: ToolCatalog.Tool) {
    val store = model.station.store
    store.setMeta("tools_recent", ToolCatalog.touch(ToolCatalog.parseIds(store.getMeta("tools_recent")), t.id).joinToString(","))
    when (t.target) {
        ToolCatalog.Target.MAP -> model.tabRequest = Tab.MAP
        ToolCatalog.Target.LIVE -> model.tabRequest = Tab.MONITOR
        ToolCatalog.Target.PINGS -> model.tabRequest = Tab.PINGS
        ToolCatalog.Target.LINK_TEST -> model.tabRequest = Tab.TEST
        ToolCatalog.Target.COMPARE -> model.tabRequest = Tab.DUAL
        ToolCatalog.Target.CHAT -> model.tabRequest = Tab.CHAT
        ToolCatalog.Target.NODE_ADMIN -> model.tabRequest = Tab.ADMIN
        ToolCatalog.Target.RF_CALC -> model.tabRequest = Tab.RF
        ToolCatalog.Target.FLEET -> model.tabRequest = Tab.FLEET
        ToolCatalog.Target.OBSERVER -> model.tabRequest = Tab.OBSERVER
        ToolCatalog.Target.ROUTES -> model.tabRequest = Tab.ROUTES
        ToolCatalog.Target.TOPOLOGY -> model.tabRequest = Tab.TOPOLOGY
        ToolCatalog.Target.ACTIVE_PREVIEW -> model.tabRequest = Tab.ACTIVE_PREVIEW
        ToolCatalog.Target.SOLAR -> model.tabRequest = Tab.SOLAR
        ToolCatalog.Target.DEPLOYMENTS -> model.tabRequest = Tab.DEPLOYMENTS
        ToolCatalog.Target.DIAGNOSTICS -> model.tabRequest = Tab.DIAGNOSTICS
        ToolCatalog.Target.OFFLINE_MAPS -> model.tabRequest = Tab.OFFLINE_MAPS
        ToolCatalog.Target.NETSIM -> model.tabRequest = Tab.NETSIM
        ToolCatalog.Target.FIRMWARE -> model.tabRequest = Tab.FIRMWARE
        ToolCatalog.Target.LAB -> model.tabRequest = Tab.LAB
        ToolCatalog.Target.HISTORY -> model.tabRequest = Tab.HISTORY
        ToolCatalog.Target.PREDICTION -> { model.tabRequest = Tab.MAP; model.openPrediction = true }
        ToolCatalog.Target.SITE_FINDER -> { model.tabRequest = Tab.MAP; model.openSiteFinder = true }
        ToolCatalog.Target.REMOTE_ADMIN -> { model.tabRequest = Tab.TEST; model.testMoreOpen = true }
        ToolCatalog.Target.BEFORE_AFTER -> { model.tabRequest = Tab.MAP; model.openBeforeAfter = true }
        ToolCatalog.Target.ANTENNA_AIM -> { model.tabRequest = Tab.MAP; model.openAntennaAim = true }
        ToolCatalog.Target.SIGNAL_DISTANCE -> { model.tabRequest = Tab.MAP; model.openSignalDistance = true }
        ToolCatalog.Target.OVERLAP -> { model.tabRequest = Tab.MAP; model.openOverlap = true }
        ToolCatalog.Target.REVISIT -> { model.tabRequest = Tab.MAP; model.openRevisit = true }
        ToolCatalog.Target.LINK_PLAN -> { model.tabRequest = Tab.MAP; model.openLinkPlan = true }
        ToolCatalog.Target.READINESS -> { model.tabRequest = Tab.MAP; model.openReadiness = true }
        ToolCatalog.Target.TRIP_REVIEW -> { model.tabRequest = Tab.MAP; model.openTripReview = true }
    }
}
