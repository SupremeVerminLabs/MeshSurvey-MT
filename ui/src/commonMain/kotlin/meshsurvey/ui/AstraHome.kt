package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import meshsurvey.core.analysis.DualSetup
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.map.Grid
import meshsurvey.core.map.Scales
import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.RadioState
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.store.SqlStore
import meshsurvey.core.toolkit.ToolCatalog
import kotlin.math.cos

/*
 * Astra frames 01 (Pine Cut dashboard) and 24 (Tools) on a phone in the Standard and Bright sun themes. Everything shown comes
 * from this device's own records: the coverage card draws the cells of the current (or latest) run from stored receptions,
 * and the counts are the loggers' own. Nothing here sends anything to a radio.
 */

/** Receiver letters keep their slot colour on every page (A lime, B blue, C amber, D coral). */
@Composable
internal fun axSlotColor(i: Int): Color = when (i) { 0 -> Ax.tk.accent; 1 -> Ax.tk.information; 2 -> Ax.tk.warning; else -> Ax.tk.alertText }

/** A short name for how a radio is linked, as on the frames (BLE, USB, Wi-Fi). */
internal fun axLinkShort(k: LinkKind?): String? = when (k) {
    LinkKind.BLE -> "BLE"; LinkKind.SERIAL -> "USB"; LinkKind.TCP -> "Wi-Fi"; LinkKind.SIMULATED -> "Simulated"; null -> null
}

/** One cell of the run preview: its grid key and the best SNR heard there (null = heard, no SNR). */
private class AxRunCell(val key: Long, val bestSnr: Double?)

/** The run the Home card shows: the open session(s) or, with none open, the latest one. */
private class AxRun(
    val fromMs: Long, val toMs: Long?, val grid: Grid,
    val cells: List<AxRunCell>, val quiet: List<Long>, val track: List<Pair<Double, Double>>,
    val receptions: Int, val visited: Int,
)

/** Reads the run from the stores (a simulated radio keeps its own store). Open sessions older than a day are left-overs, not a run. */
private fun loadRun(stores: List<SqlStore>, cellM: Int, nowMs: Long): AxRun? {
    val sessions = stores.flatMap { s -> runCatching { s.sessions() }.getOrDefault(emptyList()) }.filter { it.originDevice == null }
    val newest = sessions.maxByOrNull { it.startedMs } ?: return null
    val open = sessions.filter { it.endedMs == null && it.startedMs >= newest.startedMs - 86_400_000L }
    val from = if (open.isNotEmpty()) open.minOf { it.startedMs } else newest.startedMs
    val to = if (open.isNotEmpty()) null else newest.endedMs
    val grid = Grid(cellM.toDouble())
    val best = HashMap<Long, Double?>()
    var receptions = 0
    stores.forEach { s ->
        val obs = runCatching { s.observations(ObsFilter(fromMs = from, toMs = to, limit = 50_000, newestFirst = true)) }.getOrDefault(emptyList())
        receptions += obs.size
        obs.forEach { o ->
            val lat = o.lat ?: return@forEach; val lon = o.lon ?: return@forEach
            val k = grid.key(lat, lon)
            val prev = best[k]
            val v = o.snr
            if (!best.containsKey(k)) best[k] = v else if (v != null && (prev == null || v > prev)) best[k] = v
        }
    }
    val track = stores.flatMap { s -> runCatching { s.track(fromMs = from, toMs = to) }.getOrDefault(emptyList()) }.sortedBy { it.ms }
    val quiet = track.filter { it.radioReady }.map { grid.key(it.lat, it.lon) }.toSet().filter { it !in best }
    val visited = (best.keys + track.map { grid.key(it.lat, it.lon) }).toSet().size
    // a long drive keeps every 4th point for the line; the cells carry the detail
    val step = (track.size / 2_000).coerceAtLeast(1)
    return AxRun(from, to, grid, best.map { (k, v) -> AxRunCell(k, v) }, quiet,
        track.filterIndexed { i, _ -> i % step == 0 }.map { it.lat to it.lon }, receptions, visited)
}

/** Elapsed time as H:MM:SS (or M:SS under an hour). */
private fun axElapsed(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    fun two(v: Long) = v.toString().padStart(2, '0')
    return if (h > 0) "$h:${two(m)}:${two(sec)}" else "$m:${two(sec)}"
}

/** Frame 01: coverage preview of the run, its counts, the live receivers, where the data goes, End run and Live packets. */
@Composable
internal fun AxHome(model: UiModel) {
    val t = Ax.tk
    val receivers = activeReceivers(model)
    val loggedEach = receivers.map { e -> androidx.compose.runtime.key(e) { e.stats.collectAsState().value.logged } }
    val logged = loggedEach.sum()
    val stores = (receivers.map { it.store } + model.station.store).distinct()
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(15_000); tick++ } }
    var clock by remember { mutableStateOf(model.station.clock.wallMs()) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); clock = model.station.clock.wallMs() } }
    val cellM = model.mapFilter.cellM
    val run by produceState<AxRun?>(null, tick, logged / 10, receivers.size, cellM) {
        value = withContext(Dispatchers.Default) { runCatching { loadRun(stores, cellM, model.station.clock.wallMs()) }.getOrNull() }
    }
    val live = run?.toMs == null && run != null
    var confirmEnd by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AxRunCard(model, run, live, Modifier.fillMaxWidth().height(220.dp))
        val r = run
        val receptions = when { r == null -> null; live && logged > 0 -> logged; else -> r.receptions }
        AxStats(listOf(
            "Receptions" to (receptions?.toString() ?: "—"),
            "Visited" to (r?.let { "${it.visited} cells" } ?: "—"),
            (if (live || r == null) "Elapsed" else "Run length") to (r?.let { axElapsed((it.toMs ?: clock) - it.fromMs) } ?: "—"),
        ))

        AxSection("Live receivers", link = "All radios", onLink = { model.tabRequest = Tab.SETUP })
        if (receivers.isEmpty()) AxPanel(Modifier.clickable(onClickLabel = "Connect a radio") { model.connectRequest = true; model.tabRequest = Tab.SETUP }) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AxIcon("plus", size = 24.dp, tint = t.accent)
                Column(Modifier.weight(1f)) {
                    Text("Connect a radio", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text)
                    Text("Bluetooth, USB or network; up to 4 at once", fontSize = 14.sp, color = t.secondary)
                }
            }
        }
        receivers.forEachIndexed { i, e -> androidx.compose.runtime.key(e) { AxReceiverRow(model, e, i, loggedEach[i]) } }

        // where the data goes: always this device; uploads only as the community setting says
        val share = model.shareSettings
        val uploads = when {
            model.offlineMode -> "No uploads (offline mode)"
            share.destination == meshsurvey.core.community.Destination.OFF -> "No uploads"
            share.autoUploadActive -> "Uploads after each run"
            else -> "Uploads only when you choose"
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = "Data and privacy settings") {
                model.settingsFold = "Community"; model.settingsOpen = true },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AxIcon("storage", size = 22.dp, tint = t.secondary)
            Text("Saved locally  ·  $uploads", fontSize = 15.sp, color = t.text, maxLines = 2)
        }

        // the foot actions: End run while a run is open, Start survey otherwise; Live packets always
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (receivers.isNotEmpty()) AxSecondaryButton("End run", Modifier.weight(0.8f)) { confirmEnd = true }
            else AxSecondaryButton("Start survey", Modifier.weight(0.8f), icon = "play") { model.tabRequest = Tab.MAP; model.openReadiness = true }
            AxPrimaryButton("Live packets", Modifier.weight(1.25f), icon = "pulse") { model.tabRequest = Tab.MONITOR }
        }

        AxHomeFavourites(model)
        Spacer(Modifier.height(8.dp))
    }

    if (confirmEnd) AlertDialog(onDismissRequest = { confirmEnd = false },
        title = { Text("End this run?") },
        text = { Text("Disconnects ${if (receivers.size == 1) "the radio" else "all ${receivers.size} radios"} from this app, which closes the run. " +
            "Everything recorded stays saved on this phone. Nothing is sent to a radio unless a link test left it on a test preset " +
            "and sending is allowed, exactly as Disconnect on Radios does.") },
        confirmButton = { TextButton(onClick = {
            confirmEnd = false
            // the same path as Disconnect on Radios, one radio at a time
            model.station.receivers.value.filter { it.connectionWanted.value || it.radioStatus.value.state != RadioState.DISCONNECTED }
                .forEach { e -> model.engine = e; model.disconnectSelected() }
        }) { Text("End run") } },
        dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text("Keep logging") } })
}

/** The coverage card: the run's cells over a plain ground, the run's start at the top left and Open map at the bottom right. */
@Composable
private fun AxRunCard(model: UiModel, run: AxRun?, live: Boolean, modifier: Modifier) {
    val t = Ax.tk
    val shape = RoundedCornerShape(10.dp)
    Box(modifier.clip(shape).background(t.raised).border(t.outlineWidth.dp, t.stroke.copy(alpha = if (t.dark) 0.75f else 1f), shape)) {
        val r = run
        if (r != null && (r.cells.isNotEmpty() || r.track.isNotEmpty() || r.quiet.isNotEmpty())) {
            val lineColor = t.secondary.copy(alpha = 0.7f)
            val edge = if (t.dark) Color(0xFF10140F) else Color(0xFF0B1308)
            val quietInk = AxBands.quiet
            val gridInk = t.divider.copy(alpha = 0.45f)
            Canvas(Modifier.fillMaxSize().semantics {
                contentDescription = "Coverage of this run: ${r.cells.size} cells heard, ${r.quiet.size} passed with nothing heard"
            }) {
                // faint reference grid on the plain ground
                val g = 32.dp.toPx()
                var x = 0f; while (x < size.width) { drawLine(gridInk, Offset(x, 0f), Offset(x, size.height), 1f); x += g }
                var y = 0f; while (y < size.height) { drawLine(gridInk, Offset(0f, y), Offset(size.width, y), 1f); y += g }
                // fit everything into the card (equirectangular around the run's middle latitude)
                val lats = ArrayList<Double>(); val lons = ArrayList<Double>()
                (r.cells.map { it.key } + r.quiet).forEach { k -> val b = r.grid.bounds(k); lats += b.lat0; lats += b.lat1; lons += b.lon0; lons += b.lon1 }
                r.track.forEach { (la, lo) -> lats += la; lons += lo }
                val lat0 = lats.min(); val lat1 = lats.max(); val lon0 = lons.min(); val lon1 = lons.max()
                val k = cos(((lat0 + lat1) / 2) * kotlin.math.PI / 180)
                val wDeg = ((lon1 - lon0) * k).coerceAtLeast(1e-6); val hDeg = (lat1 - lat0).coerceAtLeast(1e-6)
                val pad = 22.dp.toPx()
                val s = minOf((size.width - 2 * pad) / wDeg, (size.height - 2 * pad - 36.dp.toPx()) / hDeg).toFloat()
                val ox = (size.width - (wDeg * s).toFloat()) / 2
                val oy = 36.dp.toPx() + (size.height - 36.dp.toPx() - (hDeg * s).toFloat()) / 2
                fun pt(la: Double, lo: Double) = Offset(ox + ((lo - lon0) * k * s).toFloat(), oy + ((lat1 - la) * s).toFloat())
                if (r.track.size > 1) {
                    val p = Path()
                    r.track.forEachIndexed { i, (la, lo) -> val o = pt(la, lo); if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y) }
                    drawPath(p, lineColor, style = Stroke(1.5.dp.toPx()))
                }
                val minSide = 6.dp.toPx()
                fun cellRect(key: Long): Pair<Offset, Size> {
                    val b = r.grid.bounds(key)
                    val a = pt(b.lat1, b.lon0); val c = pt(b.lat0, b.lon1)
                    val w = (c.x - a.x).coerceAtLeast(minSide); val h = (c.y - a.y).coerceAtLeast(minSide)
                    val cx = (a.x + c.x) / 2; val cy = (a.y + c.y) / 2
                    return Offset(cx - w / 2, cy - h / 2) to Size(w, h)
                }
                r.quiet.forEach { key ->
                    val (o, sz) = cellRect(key)
                    drawRect(quietInk, o, sz, style = Stroke(1.dp.toPx()))
                    drawLine(quietInk, o, Offset(o.x + sz.width, o.y + sz.height), 1.dp.toPx())
                    drawLine(quietInk, Offset(o.x + sz.width, o.y), Offset(o.x, o.y + sz.height), 1.dp.toPx())
                }
                r.cells.forEach { c ->
                    val (o, sz) = cellRect(c.key)
                    drawRect(c.bestSnr?.let { argb(Scales.snr(it)) } ?: quietInk.copy(alpha = 0.6f), o, sz)
                    drawRect(edge, o, sz, style = Stroke(1.dp.toPx()))
                }
                // the newest track point: where the run is now
                if (live) r.track.lastOrNull()?.let { (la, lo) ->
                    val o = pt(la, lo)
                    drawCircle(Color(0xFF89D8EF).copy(alpha = 0.3f), 14.dp.toPx(), o)
                    drawCircle(Color.White, 7.dp.toPx(), o); drawCircle(Color(0xFF1976D2), 5.dp.toPx(), o)
                }
            }
        } else Column(Modifier.align(Alignment.CenterStart).padding(start = 16.dp, end = 16.dp, top = 40.dp, bottom = 52.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (r == null) "No survey yet" else "No positions in this run yet", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text)
            Text("Cells appear as receptions with a position are logged.", fontSize = 14.sp, color = t.secondary)
        }
        // top left: which run
        val label = when {
            run == null -> "No run"
            live -> "Run since " + model.platform.formatTime(run.fromMs).take(5)
            else -> "Last run · " + model.platform.formatDateTime(run.fromMs).take(16)
        }
        Row(Modifier.align(Alignment.TopStart).padding(10.dp).clip(RoundedCornerShape(8.dp)).background(t.panel.copy(alpha = 0.95f))
            .border(t.outlineWidth.dp, t.stroke, RoundedCornerShape(8.dp)).heightIn(min = 36.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AxIcon("map", size = 18.dp, tint = t.text)
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1)
        }
        // bottom right: Open map
        Row(Modifier.align(Alignment.BottomEnd).padding(10.dp).clip(RoundedCornerShape(8.dp)).background(t.panel.copy(alpha = 0.95f))
            .border(t.outlineWidth.dp, t.stroke, RoundedCornerShape(8.dp)).clickable(onClickLabel = "Open map") { model.tabRequest = Tab.MAP }
            .heightIn(min = 44.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AxIcon("expand", size = 18.dp, tint = t.text)
            Text("Open map", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1)
        }
    }
}

/** One live receiver: slot letter, its picture, name, link and preset, and how many receptions it logged. */
@Composable
private fun AxReceiverRow(model: UiModel, e: SurveyEngine, slot: Int, logged: Int) {
    val t = Ax.tk
    val st by e.radioStatus.collectAsState()
    val info = st.info
    val (pic, art) = radioPicture(model, info)
    val name = DualSetup.modelName(info) ?: info.myNodeNum?.let { radioName(info.protocol, it, null) } ?: art.label
    val state = when (st.state) {
        RadioState.READY -> null
        RadioState.DISCONNECTED -> "Off"
        else -> st.state.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
    val sub = listOfNotNull(axLinkShort(info.linkKind), info.preset, state).joinToString("  ·  ")
    AxPanel(Modifier.clickable(onClickLabel = "Open $name in Radios") { model.engine = e; model.tabRequest = Tab.SETUP }) {
        Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(t.raised), contentAlignment = Alignment.Center) {
                if (pic != null) androidx.compose.foundation.Image(pic, contentDescription = art.label,
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit, modifier = Modifier.padding(4.dp).fillMaxSize())
                else AxIcon("antenna", size = 26.dp, tint = t.secondary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${'A' + slot}", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = t.text)
                    Text(name, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (sub.isNotEmpty()) Text(sub, fontSize = 14.sp, color = if (state != null) t.warning else t.secondary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("$logged", style = Condensed.copy(fontSize = 24.sp), color = axSlotColor(slot), maxLines = 1)
                Text("RX", style = axLabel(12.sp), color = t.secondary)
            }
        }
    }
}

/** Favourite tools stay on Home, under the run: two tiles to a row, Edit opens the Tools list. */
@Composable
private fun AxHomeFavourites(model: UiModel) {
    model.favouritesVersion // redraw when favourites change
    val (favs, own) = ToolCatalog.favourites(ToolCatalog.parseIds(model.station.store.getMeta("tools_pinned")))
    if (favs.isEmpty()) return
    AxSection("Favorites", link = "Edit", onLink = { model.openTools = true })
    favs.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            pair.forEach { tool -> AxToolTile(tool.name, axToolIcon(tool.id), Modifier.weight(1f).fillMaxHeight(), sends = tool.air == ToolCatalog.Air.SENDS) { openTool(model, tool) } }
            if (pair.size == 1) Box(Modifier.weight(1f))
        }
    }
    if (!own) Text("Suggestions. Star your own in Tools.", fontSize = 13.sp, color = Ax.tk.secondary)
}

// ------------------------------------------------------------------ frame 24: Tools

/** Astra's icon for a tool in the Tools list (the pack's 72 icons; a generic grid for tools it has none for). */
internal fun axToolIcon(id: String): String = when (id) {
    "compare" -> "compare"; "link-test" -> "arrows"; "projects" -> "folder"; "deployments" -> "receipt"; "fleet" -> "pulse"
    "coverage-replay" -> "history"; "solar" -> "sun"; "live" -> "pulse"; "history" -> "history"; "readiness" -> "check"
    "survey-map" -> "map"; "trip-review" -> "route"; "signal-distance" -> "chart"; "pings" -> "send"; "chat" -> "chat"
    "return-pass" -> "restore"; "time-machine" -> "clock"; "before-after" -> "compare"; "antenna-aim" -> "aim"
    "observer-rover" -> "network"; "overlap" -> "layers"; "offline-maps" -> "offline"; "prediction" -> "terrain"
    "propagation-planner" -> "terrain"; "link-plan" -> "route"; "site-finder" -> "pin"; "ridge-finder" -> "terrain"
    "revisit" -> "flag"; "routes" -> "trail"; "rf-calc" -> "table"; "netsim" -> "mesh"; "active-preview" -> "play"
    "topology" -> "network"; "diagnostics" -> "log"; "ai-look-over" -> "info"; "firmware" -> "board"; "noise-floor" -> "signal"
    "remote-admin" -> "settings"; "meshcore-admin" -> "settings"; "link-check-two-way" -> "arrows"; "lab" -> "scope"
    "builder" -> "cube"
    else -> "grid"
}

/** A Tools tile: icon above the name in a framed panel, 2 to a row. A tool that can transmit says so. */
@Composable
internal fun AxToolTile(name: String, icon: String, modifier: Modifier, sends: Boolean = false, note: String? = null, onClick: () -> Unit) {
    val t = Ax.tk
    val shape = RoundedCornerShape(10.dp)
    Column(modifier.heightIn(min = 84.dp).clip(shape).background(t.panel).border(t.outlineWidth.dp, t.stroke.copy(alpha = if (t.dark) 0.75f else 1f), shape)
        .clickable(onClickLabel = "Open $name", onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AxIcon(icon, size = 24.dp, tint = if (sends) t.warning else t.accent)
            Spacer(Modifier.weight(1f))
            if (sends) AxTag("Sends", t.warning) else if (note != null) AxTag(note, t.secondary)
        }
        Text(name, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** The field tools on Astra's Tools page, in the frame's order; each opens an existing tool. */
private val AX_FIELD_TOOLS = listOf("compare", "link-test", "projects", "deployments", "builder", "fleet", "coverage-replay", "solar")

/** The frame's names for tools whose catalogue name is longer. */
private fun axFieldName(id: String, catalogName: String): String = when (id) {
    "deployments" -> "Repeater Passport"; "fleet" -> "Fleet health"; "coverage-replay" -> "Coverage replay"
    "solar" -> "Sun and skyline"; else -> catalogName
}

/**
 * Frame 24 inside the Tools sheet: search, the field tools as tiles, Data and privacy, and All tools (the full grouped list,
 * [onAllTools]). Searching shows the grouped list's matches instead of the tiles ([searching]).
 */
@Composable
internal fun AxToolsHome(model: UiModel, onOpen: (ToolCatalog.Tool) -> Unit, onClose: () -> Unit, onAllTools: () -> Unit, onEditFavourites: () -> Unit) {
    val t = Ax.tk
    AxSection("Field tools", link = "Edit favorites", onLink = onEditFavourites)
    val tiles: List<Triple<String, String, () -> Unit>> = AX_FIELD_TOOLS.mapNotNull { id ->
        if (id == "builder") Triple<String, String, () -> Unit>("Node builder", "cube", { onClose(); model.nodeBuilderOpen = true })
        else ToolCatalog.tools.firstOrNull { it.id == id }
            ?.takeIf { model.plannerEnabled || it.target != ToolCatalog.Target.PROPAGATION_PLANNER }
            ?.let { tool -> Triple<String, String, () -> Unit>(axFieldName(id, tool.name), axToolIcon(id), { onOpen(tool) }) }
    }
    tiles.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            pair.forEach { (name, icon, open) ->
                val sends = ToolCatalog.tools.firstOrNull { axFieldName(it.id, it.name) == name }?.air == ToolCatalog.Air.SENDS
                AxToolTile(name, icon, Modifier.weight(1f).fillMaxHeight(), sends = sends, note = if (name == "Node builder") "Preview" else null, onClick = open)
            }
            if (pair.size == 1) Box(Modifier.weight(1f))
        }
    }
    Spacer(Modifier.height(4.dp))
    AxPanel(Modifier.clickable(onClickLabel = "Data and privacy") { onClose(); model.settingsFold = "Community"; model.settingsOpen = true }) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(t.raised), contentAlignment = Alignment.Center) {
                AxIcon("shield", size = 22.dp, tint = t.information)
            }
            Column(Modifier.weight(1f)) {
                Text("Data and privacy", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text)
                Text("Exports, sharing and privacy zones", fontSize = 14.sp, color = t.secondary, maxLines = 2)
            }
            AxIcon("right", size = 20.dp, tint = t.secondary)
        }
    }
    AxSecondaryButton("All tools", Modifier.fillMaxWidth(), icon = "grid", onClick = onAllTools)
}
