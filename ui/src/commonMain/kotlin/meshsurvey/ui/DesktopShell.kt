package meshsurvey.ui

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
import androidx.compose.ui.Alignment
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

/**
 * Windows navigation: a left sidebar in place of the bottom tab row. Expanded it shows icons with labels; collapsed only
 * icons (a tooltip names each). Collapsing is remembered; narrow windows start collapsed. Below the tabs: the optional
 * Map + live split view, Settings, and the collapse toggle. Android keeps its own bottom bar (not affected).
 */
@Composable
fun DesktopSidebar(model: UiModel, tab: Tab, collapsed: Boolean, splitAllowed: Boolean, onOpen: (Tab) -> Unit) {
    val allRx by model.station.receivers.collectAsState()
    var readyCount = 0
    allRx.forEach { e -> androidx.compose.runtime.key(e) { if (e.radioStatus.collectAsState().value.state == RadioState.READY) readyCount++ } }
    // the Dual tab appears while two or more radios are ready (and stays while it is open), as on the old tab row
    val shown = Tab.entries.filter { it != Tab.DUAL || readyCount >= 2 || tab == Tab.DUAL }
    val width by animateDpAsState(if (collapsed) 76.dp else 212.dp)
    val split = model.splitView && splitAllowed
    Column(Modifier.width(width).fillMaxHeight().background(NavigationBarDefaults.containerColor).padding(vertical = 8.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            shown.forEach { t ->
                // in the split view both halves count as open
                val on = tab == t || (split && (t == Tab.MAP || t == Tab.MONITOR) && (tab == Tab.MAP || tab == Tab.MONITOR))
                SideItem(t.label, on, collapsed, onClick = { onOpen(t) }) { TabIcon(t) }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = Pal.divider)
        SideItem(if (splitAllowed) "Map + live" else "Map + live (widen the window)", split, collapsed, enabled = splitAllowed, onClick = {
            val on = !model.splitView
            model.updateSplitView(on)
            if (on && tab != Tab.MAP && tab != Tab.MONITOR) onOpen(Tab.MONITOR)
        }) { SplitGlyph() }
        SideItem("Settings", model.settingsOpen, collapsed, onClick = { model.settingsOpen = true }) {
            MapIconGlyph(MapIcon.GEAR, LocalContentColor.current, Modifier.size(22.dp))
        }
        SideItem(if (collapsed) "Expand sidebar" else "Collapse sidebar", false, collapsed, onClick = { model.updateSidebar(!collapsed) }) {
            ChevronGlyph(pointsLeft = !collapsed)
        }
    }
}

/** One sidebar entry: a pill highlighted when selected, at least 44 dp tall. Collapsed, the label becomes a tooltip. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SideItem(label: String, selected: Boolean, collapsed: Boolean, enabled: Boolean = true, onClick: () -> Unit, icon: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val fg = (if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant).let { if (enabled) it else it.copy(alpha = 0.38f) }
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
    Row(Modifier.fillMaxSize()) {
        Pane(Modifier.weight(0.58f)) { MapScreen(model) }
        VerticalDivider(color = Pal.divider)
        Pane(Modifier.weight(0.42f)) { MonitorScreen(model, embedded = true) }
    }
}

@Composable
private fun Pane(modifier: Modifier, content: @Composable () -> Unit) {
    BoxWithConstraints(modifier.fillMaxHeight()) {
        CompositionLocalProvider(LocalCompact provides (maxWidth < 600.dp)) { Box(Modifier.fillMaxSize()) { content() } }
    }
}

/** True when the sidebar should show collapsed: the user's choice, or automatic for narrow windows. */
fun sidebarCollapsed(model: UiModel, windowWidth: Dp): Boolean = model.sidebarCollapsed ?: (windowWidth < SIDEBAR_AUTO_COLLAPSE)
