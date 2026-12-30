package meshsurvey.ui

import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.gestures.draggable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.radio.RadioState

/** Windows: below this width the sidebar starts collapsed (icons only) unless the user chose otherwise. */
val SIDEBAR_AUTO_COLLAPSE = 900.dp
/** Windows: Map + live receptions side by side needs at least this much room for the content (beside the sidebar). */
val SPLIT_MIN_WIDTH = 960.dp

/** Field Edition sidebar entries, most used first. The rest open from Tools. */
val FIELD_SIDEBAR = listOf(Tab.HOME, Tab.MAP, Tab.CHAT, Tab.SETUP, Tab.HISTORY, Tab.MONITOR, Tab.DUAL)

/**
 * Windows navigation: a left sidebar in place of the bottom tab row. Expanded it shows icons with labels; collapsed only
 * icons (a tooltip names each). Collapsing is remembered; narrow windows start collapsed. Below the tabs: the optional
 * Map + live split view, Settings, and the collapse toggle. Android keeps its own bottom bar (not affected).
 */
@Composable
fun DesktopSidebar(model: UiModel, tab: Tab, collapsed: Boolean, splitAllowed: Boolean, onOpen: (Tab) -> Unit) {
    // Astra's Standard and Bright sun themes: the grouped Windows sidebar (W01–W08), in AstraDesktop.kt
    if (Ax.on && LocalUiVariant.current != UiVariant.ANDROID) { AxDesktopSidebar(model, tab, collapsed, splitAllowed, onOpen); return }
    val allRx by model.station.receivers.collectAsState()
    var readyCount = 0
    allRx.forEach { e -> androidx.compose.runtime.key(e) { if (e.radioStatus.collectAsState().value.state == RadioState.READY) readyCount++ } }
    // the Dual tab appears while two or more radios are ready (and stays while it is open), as on the old tab row
    // (the Field Edition always shows it, as Compare, so its demo can be found without two radios)
    val shown = Tab.entries.filter { it != Tab.DUAL || readyCount >= 2 || tab == Tab.DUAL || meshsurvey.core.toolkit.BuildVariant.fieldEdition }
        .filter { (it != Tab.HOME && it != Tab.CHAT && it != Tab.ADMIN && it != Tab.RF && it != Tab.FLEET && it != Tab.OBSERVER && it != Tab.ROUTES && it != Tab.TOPOLOGY && it != Tab.ACTIVE_PREVIEW && it != Tab.SOLAR && it != Tab.DEPLOYMENTS && it != Tab.DIAGNOSTICS && it != Tab.OFFLINE_MAPS && it != Tab.NETSIM && it != Tab.FIRMWARE) || meshsurvey.core.toolkit.BuildVariant.fieldEdition }
        // Field Edition: the main destinations only (Dashboard, Map, Comms, Radios, History, Live packets, Compare), as in
        // other mesh apps; every other screen is in Tools, and shows here too while it is open so you can see where you are.
        .let { l -> if (!meshsurvey.core.toolkit.BuildVariant.fieldEdition) l else
            FIELD_SIDEBAR.filter { it in l } + listOf(tab).filter { it in l && it !in FIELD_SIDEBAR } }
    val width by animateDpAsState(if (collapsed) 76.dp else 212.dp)
    val split = model.splitView && splitAllowed
    val fieldRail = Field.on
    val railOutline = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    val railColor = if (fieldRail) LocalPalette.current.bar else NavigationBarDefaults.containerColor
    Column(Modifier.width(width).fillMaxHeight().background(railColor).then(if (fieldRail) Modifier.drawBehind {
            drawLine(railOutline, Offset(size.width - 1, 0f), Offset(size.width - 1, size.height), 1.dp.toPx())
        } else Modifier).padding(vertical = 8.dp)) {
        if (fieldRail) {
            SvlWordmark(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 10.dp), mark = 32.dp, small = collapsed)
            Box(Modifier.fillMaxWidth().height(1.dp).background(railOutline))
            Spacer(Modifier.height(6.dp))
        }
        // Keep the open screen's entry in view: the Field Edition list is taller than a laptop window.
        val navScroll = rememberScrollState()
        val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { 46.dp.toPx() }
        androidx.compose.runtime.LaunchedEffect(tab, navScroll.viewportSize) {
            val i = shown.indexOf(tab)
            if (i >= 0 && navScroll.viewportSize > 0) {
                val top = i * rowPx
                if (top < navScroll.value || top + rowPx > navScroll.value + navScroll.viewportSize)
                    navScroll.scrollTo((top - navScroll.viewportSize / 2f + rowPx / 2).toInt().coerceIn(0, navScroll.maxValue))
            }
        }
        Column(Modifier.weight(1f).verticalScroll(navScroll), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            shown.forEach { t ->
                // in the split view both halves count as open
                val on = tab == t || (split && (t == Tab.MAP || t == Tab.MONITOR) && (tab == Tab.MAP || tab == Tab.MONITOR))
                SideItem(t.title, on, collapsed, onClick = { onOpen(t) }) { TabIcon(t) }
            }
            if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) SidebarFavourites(model, collapsed)
        }
        HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = Pal.divider)
        SideItem(if (splitAllowed) "Map + live" else "Map + live (widen the window)", split, collapsed, enabled = splitAllowed, onClick = {
            val on = !model.splitView
            model.updateSplitView(on)
            if (on && tab != Tab.MAP && tab != Tab.MONITOR) onOpen(Tab.MONITOR)
        }) { if (fieldRail) FieldIcon("map-live") else SplitGlyph() }
        if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) {
            // Field Edition: the grouped, searchable Tools list (on the phone it is the Tools tab).
            var tools by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            androidx.compose.runtime.LaunchedEffect(model.openTools) { if (model.openTools) { tools = true; model.openTools = false } }
            SideItem("Tools", tools, collapsed, onClick = { tools = true }) { ToolsIcon() }
            if (tools) ToolsSheet(model) { tools = false }
            WorkspaceItem(model, tab, collapsed)
        }
        SideItem("Settings", model.settingsOpen, collapsed, onClick = { model.settingsOpen = true }) {
            if (fieldRail) FieldIcon("settings") else MapIconGlyph(MapIcon.GEAR, LocalContentColor.current, Modifier.size(22.dp))
        }
        SideItem(if (collapsed) "Expand" else "Collapse", false, collapsed, onClick = { model.updateSidebar(!collapsed) }) {
            ChevronGlyph(pointsLeft = !collapsed)
        }
    }
}

/** One sidebar entry: a pill highlighted when selected, at least 44 dp tall. Collapsed, the label becomes a tooltip. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SideItem(label: String, selected: Boolean, collapsed: Boolean, enabled: Boolean = true, onClick: () -> Unit, icon: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val field = Field.on
    val acc = StageInk.rx
    val fg = (if (selected) (if (field) acc else cs.onSecondaryContainer) else cs.onSurfaceVariant).let { if (enabled) it else it.copy(alpha = 0.38f) }
    if (field) {
        val row: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp)
                .drawBehind {
                    if (selected) {
                        drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(acc.copy(alpha = 0.18f), Color.Transparent)))
                        drawRect(acc, size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height))
                    }
                }
                .clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = label }
                .padding(start = if (collapsed) 0.dp else 20.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.spacedBy(12.dp)) {
                CompositionLocalProvider(LocalContentColor provides fg) {
                    icon()
                    if (!collapsed) Text(label.uppercase(), style = Condensed, color = fg, fontSize = 15.sp, letterSpacing = 0.9.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (collapsed) TooltipBox(positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(), tooltip = { PlainTooltip { Text(label) } },
            state = rememberTooltipState()) { row() } else row()
        return
    }
    val row: @Composable () -> Unit = {
        Row(Modifier.padding(horizontal = 10.dp).fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp))
            .background(if (selected) cs.secondaryContainer else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = label }
            .padding(horizontal = if (collapsed) 0.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.spacedBy(12.dp)) {
            CompositionLocalProvider(LocalContentColor provides fg) {
                icon()
                if (!collapsed) Text(label, color = fg, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (selected) FontWeight.SemiBold else null)
            }
        }
    }
    if (collapsed) TooltipBox(positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(), tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState()) { row() }
    else row()
}

/** Two panes side by side (drawn, like the other icons). */
@Composable
private fun SplitGlyph() {
    val c = LocalContentColor.current
    Canvas(Modifier.size(22.dp)) {
        val sw = size.width * 0.09f
        drawRoundRect(c, topLeft = Offset(sw, size.height * 0.18f), size = androidx.compose.ui.geometry.Size(size.width - 2 * sw, size.height * 0.64f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(sw), style = Stroke(sw))
        drawLine(c, Offset(size.width * 0.5f, size.height * 0.18f), Offset(size.width * 0.5f, size.height * 0.82f), sw)
    }
}

@Composable
private fun ChevronGlyph(pointsLeft: Boolean) {
    // Field Edition: the chevron points right; flipped when the bar can collapse (it then points left)
    if (Field.on) { FieldIcon("chevron", Modifier.rotate(if (pointsLeft) 180f else 0f)); return }
    val c = LocalContentColor.current
    Canvas(Modifier.size(22.dp)) {
        val sw = size.width * 0.09f
        val (x0, x1) = if (pointsLeft) size.width * 0.62f to size.width * 0.36f else size.width * 0.38f to size.width * 0.64f
        drawLine(c, Offset(x0, size.height * 0.25f), Offset(x1, size.height * 0.5f), sw, StrokeCap.Round)
        drawLine(c, Offset(x1, size.height * 0.5f), Offset(x0, size.height * 0.75f), sw, StrokeCap.Round)
    }
}

/**
 * Windows split view: the map on the left, live receptions on the right, each laid out for its own width (a narrow
 * receptions pane gets the compact table, and packet details open in a dialog there).
 */
@Composable
fun SplitMapLive(model: UiModel) {
    if (!meshsurvey.core.toolkit.BuildVariant.fieldEdition) {
        Row(Modifier.fillMaxSize()) {
            Pane(Modifier.weight(0.58f)) { MapScreen(model) }
            VerticalDivider(color = Pal.divider)
            Pane(Modifier.weight(0.42f)) { MonitorScreen(model, embedded = true) }
        }
        return
    }
    // Toolkit (M2): drag the divider to share the width; the share is kept between sessions.
    var frac by androidx.compose.runtime.remember(model.workspaceRev) { androidx.compose.runtime.mutableStateOf(splitFraction(model)) }
    // Astra's Standard and Bright sun themes: W01, the Map + live packets page (same divider share), in AstraDesktop.kt
    if (Ax.on) AxSplitMapLive(model, frac) { frac = it } else
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val totalPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        Row(Modifier.fillMaxSize()) {
            Pane(Modifier.weight(frac)) { MapScreen(model) }
            Box(Modifier.fillMaxHeight().width(if (Field.on) 16.dp else 8.dp).background(Pal.muted.copy(alpha = 0.25f))
                .semantics { contentDescription = "Divider between the map and the receptions; drag sideways" }
                .splitDrag { dx -> frac = (frac + dx / totalPx).coerceIn(SPLIT_MIN_FRAC, SPLIT_MAX_FRAC) },
                contentAlignment = Alignment.Center) {
                    if (Field.on) FieldIcon("divider", size = 16.dp, tint = Pal.muted) else Text("⋮", color = Pal.muted, fontSize = 14.sp) }
            Pane(Modifier.weight(1f - frac)) { MonitorScreen(model, embedded = true) }
        }
    }
    androidx.compose.runtime.LaunchedEffect(frac) {
        kotlinx.coroutines.delay(400)
        model.station.store.setMeta(SPLIT_META, ((frac * 1000).toInt() / 1000.0).toString())
    }
}

private const val SPLIT_META = "split_frac"
internal const val SPLIT_MIN_FRAC = 0.35f
internal const val SPLIT_MAX_FRAC = 0.75f
internal fun splitFraction(model: UiModel): Float =
    (model.station.store.getMeta(SPLIT_META)?.toFloatOrNull() ?: 0.58f).coerceIn(SPLIT_MIN_FRAC, SPLIT_MAX_FRAC)

@Composable
private fun Modifier.splitDrag(onDelta: (Float) -> Unit): Modifier =
    this.draggable(androidx.compose.foundation.gestures.rememberDraggableState(onDelta), androidx.compose.foundation.gestures.Orientation.Horizontal)

@Composable
private fun Pane(modifier: Modifier, content: @Composable () -> Unit) {
    BoxWithConstraints(modifier.fillMaxHeight()) {
        CompositionLocalProvider(LocalCompact provides (maxWidth < 600.dp)) { Box(Modifier.fillMaxSize()) { content() } }
    }
}

/** True when the sidebar should show collapsed: the user's choice, or automatic for narrow windows. */
fun sidebarCollapsed(model: UiModel, windowWidth: Dp): Boolean = model.sidebarCollapsed ?: (windowWidth < SIDEBAR_AUTO_COLLAPSE)

/** Windows (toolkit M2): pick a named workspace, save the current layout under a name, or delete one of your own. */
@Composable
private fun WorkspaceItem(model: UiModel, tab: Tab, collapsed: Boolean) {
    var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    Box {
        SideItem("Workspace: " + (model.workspaceName ?: "none"), false, collapsed, onClick = { open = true }) {
            if (Field.on) FieldIcon("workspace") else Text("▦", fontSize = 18.sp, color = LocalContentColor.current)
        }
        WorkspaceMenu(model, tab, open) { open = false }
    }
}

/**
 * The named screen layouts as a dropdown (put it in a Box beside its anchor), with the Save this layout dialog. Used by the
 * older sidebar's Workspace entry and by the Astra sidebar's Local workspace footer.
 */
@Composable
internal fun WorkspaceMenu(model: UiModel, tab: Tab, open: Boolean, onDismiss: () -> Unit) {
    var naming by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var own by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(model.ownWorkspaces()) }
    androidx.compose.runtime.LaunchedEffect(open) { if (open) own = model.ownWorkspaces() }
    androidx.compose.material3.DropdownMenu(open, onDismiss) {
        Text("Sets the screen layout only. Radios and recordings carry on.", fontSize = 12.sp, color = Pal.muted,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).width(260.dp))
        (meshsurvey.core.toolkit.Workspaces.BUILT_IN + own).forEach { w ->
            androidx.compose.material3.DropdownMenuItem(
                text = { Column { Text(w.name + if (w.name == model.workspaceName) "  ✓" else "")
                    if (w.note.isNotEmpty()) Text(w.note, fontSize = 12.sp, color = Pal.muted) } },
                onClick = { onDismiss(); model.applyWorkspace(w) },
                trailingIcon = if (w.builtIn) null else ({
                    TextButton(onClick = {
                        own = own.filterNot { it.id == w.id }; model.setOwnWorkspaces(own)
                        if (model.workspaceName == w.name) model.workspaceName = null
                    }) { Text("Delete") }
                }))
        }
        HorizontalDivider()
        androidx.compose.material3.DropdownMenuItem(text = { Text("Save this layout…") }, onClick = { onDismiss(); naming = true })
    }
    if (naming) {
        var name by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
        androidx.compose.material3.AlertDialog(onDismissRequest = { naming = false },
            title = { Text("Save this layout") },
            text = { Column {
                Text("Keeps the open tab, Map + live and its divider, map colours and known nodes. Up to ${meshsurvey.core.toolkit.Workspaces.MAX_OWN} of your own.", fontSize = 13.sp)
                androidx.compose.material3.OutlinedTextField(name, { name = it.take(40) }, label = { Text("Name") }, singleLine = true)
            } },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = {
                val w = meshsurvey.core.toolkit.Workspaces.Workspace(meshsurvey.core.toolkit.Workspaces.nextId(own), name, tab.name, model.splitView,
                    splitFraction(model), model.mapFilter.style, model.mapFilter.showKnown)
                own = meshsurvey.core.toolkit.Workspaces.save(own, w); model.setOwnWorkspaces(own)
                model.workspaceName = meshsurvey.core.toolkit.Workspaces.clean(name); model.station.store.setMeta("workspace_current", model.workspaceName!!)
                naming = false
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } })
    }
}

/** Tools that open a screen the Field Edition sidebar already lists, so favourites don't show them twice. */
private val SIDEBAR_TARGETS = setOf(meshsurvey.core.toolkit.ToolCatalog.Target.MAP, meshsurvey.core.toolkit.ToolCatalog.Target.LIVE,
    meshsurvey.core.toolkit.ToolCatalog.Target.HISTORY, meshsurvey.core.toolkit.ToolCatalog.Target.CHAT, meshsurvey.core.toolkit.ToolCatalog.Target.COMPARE)

/** Field Edition sidebar: your favourite tools (or the suggestions) one click away; the Dashboard shows the same list. */
@Composable
private fun SidebarFavourites(model: UiModel, collapsed: Boolean) {
    model.favouritesVersion
    val (all, _) = meshsurvey.core.toolkit.ToolCatalog.favourites(
        meshsurvey.core.toolkit.ToolCatalog.parseIds(model.station.store.getMeta("tools_pinned")), limit = 5)
    val favs = all.filter { it.target !in SIDEBAR_TARGETS } // already a sidebar entry above (Live packets, History, ...)
    if (collapsed || favs.isEmpty()) return
    Text("FAVOURITES", fontSize = 11.sp, color = Pal.muted, modifier = Modifier.padding(start = 24.dp, top = 6.dp, bottom = 2.dp))
    favs.forEach { t -> SideItem(t.name, false, false, onClick = { openTool(model, t) }) {
        if (t.id in FieldIcons.ids) FieldIcon(t.id, tint = StageInk.rx) else Text("★", fontSize = 16.sp, color = StageInk.rx) } }
}
