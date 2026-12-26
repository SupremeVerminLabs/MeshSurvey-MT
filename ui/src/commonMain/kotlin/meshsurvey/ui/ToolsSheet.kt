package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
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
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ToolsSheet(model: UiModel, onClose: () -> Unit) {
    val store = model.station.store
    var query by remember { mutableStateOf("") }
    var pinned by remember { mutableStateOf(ToolCatalog.parseIds(store.getMeta("tools_pinned"))) }
    var recent by remember { mutableStateOf(ToolCatalog.parseIds(store.getMeta("tools_recent"))) }
    var openGroup by remember { mutableStateOf<ToolCatalog.Group?>(null) }
    var groupChosen by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }   // the one row whose details are open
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

    // Astra frame 24 on a phone in the Standard and Bright sun themes: field tool tiles first, the full list behind All tools
    val ax = Ax.on && LocalUiVariant.current == UiVariant.ANDROID
    var showAll by remember { mutableStateOf(false) }

    androidx.compose.ui.window.Dialog(onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = if (ax) Ax.tk.canvas else androidx.compose.material3.MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                if (ax) AxPageHeader(if (showAll) "All tools" else "Tools", onBack = if (showAll) ({ showAll = false }) else null) {
                    AxIconButton("close", "Close Tools", onClick = onClose)
                }
                else Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Tools", style = androidx.compose.material3.MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = if (ax) 16.dp else Dimens.gutter, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(if (ax) 10.dp else 6.dp)) {
                    if (ax) OutlinedTextField(query, { query = it }, placeholder = { Text("Find a tool, project or bookmark") }, singleLine = true,
                        leadingIcon = { AxIcon("search", size = 22.dp, tint = Ax.tk.secondary) },
                        trailingIcon = if (query.isNotEmpty()) ({
                            androidx.compose.material3.IconButton(onClick = { query = "" }, Modifier.semantics { contentDescription = "Clear search" }) {
                                AxIcon("close", size = 18.dp, tint = Ax.tk.secondary) } }) else null,
                        shape = RoundedCornerShape(10.dp),
                        keyboardOptions = DoneKeyboard, keyboardActions = doneActions(), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp))
                    else OutlinedTextField(query, { query = it }, label = { Text("Search tools and your records") }, singleLine = true,
                        leadingIcon = if (Field.on) ({ FieldIcon("search", size = 20.dp, tint = Pal.muted) }) else null,
                        trailingIcon = if (Field.on && query.isNotEmpty()) ({
                            androidx.compose.material3.IconButton(onClick = { query = "" }, Modifier.semantics { contentDescription = "Clear search" }) {
                                FieldIcon("close", size = 18.dp) } }) else null,
                        keyboardOptions = DoneKeyboard, keyboardActions = doneActions(), modifier = Modifier.fillMaxWidth())
                    if (ax && !showAll && query.isBlank()) {
                        AxToolsHome(model, onOpen = { open(it) }, onClose = onClose, onAllTools = { showAll = true }, onEditFavourites = { showAll = true })
                        return@Column
                    }
                    // legend for the small glyphs on each row
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        ToolCatalog.Air.entries.forEach { AirBadge(it, 12.sp) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            InfoMark(Pal.muted); Text("for details", fontSize = 12.sp, color = Pal.muted)
                        }
                    }
                    val found = ToolCatalog.search(query).filter { model.plannerEnabled || it.target != ToolCatalog.Target.PROPAGATION_PLANNER }
                    val quick = (if (query.isBlank()) ToolCatalog.quick(pinned, recent) else emptyList()).filter { model.plannerEnabled || it.target != ToolCatalog.Target.PROPAGATION_PLANNER }
                    if (quick.isNotEmpty()) {
                        ToolHeader("Favourites and recent")
                        ToolList(quick, ctx, pinned, info, { info = it }, { open(it) }, { togglePin(it) })
                    }
                    // On a phone the groups fold into one open at a time, so the whole list is about one scroll. Search and wide
                    // windows show every group as before. With no favourites yet, Survey starts open so the page is not just headers.
                    val fold = LocalCompact.current && query.isBlank()
                    ToolCatalog.Group.entries.forEach { g ->
                        val inGroup = found.filter { it.group == g }
                        if (inGroup.isEmpty()) return@forEach
                        if (fold) {
                            val isOpen = openGroup == g || (openGroup == null && !groupChosen && quick.isEmpty() && g == ToolCatalog.Group.SURVEY)
                            FoldHeader(g.label, inGroup.size, isOpen) { openGroup = if (isOpen) null else g; groupChosen = true }
                            if (isOpen) ToolList(inGroup, ctx, pinned, info, { info = it }, { open(it) }, { togglePin(it) })
                        } else {
                            ToolHeader(g.label)
                            ToolList(inGroup, ctx, pinned, info, { info = it }, { open(it) }, { togglePin(it) })
                        }
                    }
                    if (found.isEmpty()) Text("No tool matches \"$query\".", color = Pal.warn)
                    meshsurvey.ui.review.RecordHits(model, query, onClose)
                }
            }
        }
    }
}

/** A group header that opens and closes its list: the name, how many tools it holds, and an arrow. */
@Composable
private fun FoldHeader(text: String, count: Int, open: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = Dimens.touch).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Text("$count", color = Pal.muted, fontSize = 13.sp)
        Text(if (open) "  ▾" else "  ▸", color = Pal.muted)
    }

@Composable
private fun ToolHeader(text: String) =
    Text(text, style = androidx.compose.material3.MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 10.dp))

/** Rows one under another on phones; two side by side when the window is wide, so more tools fit without scrolling. */
@Composable
private fun ToolList(tools: List<ToolCatalog.Tool>, ctx: ToolCatalog.Context, pinned: List<String>, info: String?, onInfo: (String?) -> Unit,
                     onOpen: (ToolCatalog.Tool) -> Unit, onPin: (ToolCatalog.Tool) -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints {
        val cols = if (maxWidth >= 720.dp) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            tools.chunked(cols).forEach { rowTools ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowTools.forEach { t ->
                        Box(Modifier.weight(1f)) {
                            ToolRow(t, ctx, t.id in pinned, info == t.id, { onInfo(if (info == t.id) null else t.id) }, { onOpen(t) }, { onPin(t) })
                        }
                    }
                    if (rowTools.size < cols) Box(Modifier.weight((cols - rowTools.size).toFloat()))
                }
            }
        }
    }
}

/** A small circled "i", drawn so it does not depend on the font having the symbol. */
@Composable
private fun InfoMark(color: androidx.compose.ui.graphics.Color) =
    Box(Modifier.size(20.dp).border(1.5.dp, color, androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
        Text("i", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = color)
    }

/**
 * One compact line: icon, name, capability glyph, details (i) and favourite. Tap the line to open; (i) shows what it does and what it needs.
 * Phone (redesign, Astra pack 14): the name, one badge and the star only; a long press on the row shows the details.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ToolRow(t: ToolCatalog.Tool, ctx: ToolCatalog.Context, pinned: Boolean, showInfo: Boolean, onInfo: () -> Unit,
                    onOpen: () -> Unit, onPin: () -> Unit) {
    val missing = ToolCatalog.missing(t, ctx)
    val phone = LocalUiVariant.current == UiVariant.ANDROID
    Column(Modifier.fillMaxWidth().background(Pal.overlay, RoundedCornerShape(4.dp))) {
        if (phone) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).heightIn(min = 56.dp)
                    .combinedClickable(onClickLabel = "Open ${t.name}", onLongClickLabel = "Details: ${t.name}", onClick = onOpen, onLongClick = onInfo)
                    .padding(start = 14.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t.name, fontSize = 16.sp, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        color = if (missing == null) androidx.compose.material3.LocalContentColor.current else Pal.muted, modifier = Modifier.weight(1f))
                    // one badge: what it does on the air (offline, receive only, sends)
                    val badge = when (t.air) { ToolCatalog.Air.OFFLINE -> "OFFLINE"; ToolCatalog.Air.RX_ONLY -> "RX ONLY"; ToolCatalog.Air.SENDS -> "SENDS" }
                    val bc = when (t.air) { ToolCatalog.Air.OFFLINE -> Pal.muted; ToolCatalog.Air.RX_ONLY -> StageInk.rx; ToolCatalog.Air.SENDS -> Pal.warn }
                    Text(badge, fontFamily = MonoFamily, fontSize = 11.sp, color = bc, maxLines = 1,
                        modifier = Modifier.border(1.dp, bc.copy(alpha = 0.7f), RoundedCornerShape(2.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
                            .semantics { contentDescription = t.air.label })
                }
                Box(Modifier.width(1.dp).height(32.dp).background(Pal.muted.copy(alpha = 0.3f)))
                androidx.compose.material3.IconButton(onClick = onPin, modifier = Modifier.size(Dimens.touch).semantics {
                    selected = pinned; contentDescription = if (pinned) "Remove favourite: ${t.name}" else "Add favourite: ${t.name}" }) {
                    if (Field.on) FieldIcon("favorite", size = 20.dp, tint = if (pinned) StageInk.rx else Pal.muted)
                    else Text(if (pinned) "★" else "☆", fontSize = 18.sp)
                }
            }
        } else
        Row(Modifier.fillMaxWidth().heightIn(min = Dimens.touch).clickable(onClickLabel = "Open ${t.name}", onClick = onOpen)
            .padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (Field.on) FieldIcon(t.id, Modifier.padding(end = 10.dp), size = 22.dp, tint = if (missing == null) StageInk.rx else Pal.muted)
            Text(t.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                color = if (missing == null) androidx.compose.material3.LocalContentColor.current else Pal.muted, modifier = Modifier.weight(1f))
            AirBadge(t.air, 12.sp, Modifier.padding(horizontal = 4.dp), iconOnly = true)
            androidx.compose.material3.IconButton(onClick = onInfo, modifier = Modifier.size(Dimens.touch).semantics {
                contentDescription = if (showInfo) "Hide details: ${t.name}" else "Details: ${t.name}"; selected = showInfo }) {
                InfoMark(if (showInfo) StageInk.rx else Pal.muted)
            }
            androidx.compose.material3.IconButton(onClick = onPin, modifier = Modifier.size(Dimens.touch).semantics {
                selected = pinned; contentDescription = if (pinned) "Remove favourite: ${t.name}" else "Add favourite: ${t.name}" }) {
                if (Field.on) FieldIcon("favorite", size = 20.dp, tint = if (pinned) StageInk.rx else Pal.muted)
                else Text(if (pinned) "★" else "☆", fontSize = 18.sp)
            }
        }
        if (showInfo) Column(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(t.summary, fontSize = 13.sp)
            AirBadge(t.air, 12.sp)
            Text(missing?.let { "Needs: " + radiosWhere(it) } ?: "Ready", fontSize = 12.sp, color = if (missing == null) Pal.ok else Pal.warn)
        }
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
        ToolCatalog.Target.AI_LOOK_OVER -> model.aiLookOver = AiAsk()
        ToolCatalog.Target.PROJECTS -> { model.projects.section = "home"; model.tabRequest = Tab.PROJECTS }
        ToolCatalog.Target.LINK_CHECK_TWO_WAY -> { model.projects.section = "link"; model.tabRequest = Tab.PROJECTS }
        ToolCatalog.Target.COVERAGE_REPLAY -> { model.projects.section = "replay"; model.tabRequest = Tab.PROJECTS }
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
        ToolCatalog.Target.RIDGE_FINDER -> { model.tabRequest = Tab.MAP; model.openRidgeFinder = true }
        ToolCatalog.Target.RETURN_PASS -> { model.tabRequest = Tab.MAP; model.openReturnPass = true }
        ToolCatalog.Target.TIME_MACHINE -> { model.tabRequest = Tab.MAP; model.openTimeMachine = true }
        ToolCatalog.Target.PROPAGATION_PLANNER -> { model.tabRequest = Tab.MAP; model.openPlanner = true }
        ToolCatalog.Target.LINK_PLAN -> { model.tabRequest = Tab.MAP; model.openLinkPlan = true }
        ToolCatalog.Target.READINESS -> { model.tabRequest = Tab.MAP; model.openReadiness = true }
        ToolCatalog.Target.TRIP_REVIEW -> { model.tabRequest = Tab.MAP; model.openTripReview = true }
    }
}
