package meshsurvey.ui.network

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.topology.Topology
import meshsurvey.ui.PlatformBackHandler
import meshsurvey.ui.UiModel
import kotlin.math.floor

/**
 * The Network scope of Repeater web. Demo only when the user turns it on (the existing topologyDemo switch); otherwise the web
 * one receiver of this device heard, rebuilt off the UI thread when something new is recorded, the window or filter changes, or
 * a minute passes (so old links expire). Listening only: reads the local database and cached terrain, never sends or downloads.
 */
@Composable
fun NetworkScreen(model: UiModel, phone: Boolean, onBack: () -> Unit) {
    val demo = model.topologyDemo
    val reduced = model.reducedMotion
    var ui by remember { mutableStateOf(NetUi.opening(reduced)) }
    if (phone) PlatformBackHandler(enabled = ui.sheet == null, onBack = onBack)

    val save: (ByteArray, String, (String?) -> Unit) -> Unit = { bytes, name, done -> model.platform.saveBytes(name, "image/png", bytes, done) }
    val saveClip: (ByteArray, String, (String?) -> Unit) -> Unit = { bytes, name, done -> model.platform.saveBytes(name, if (name.endsWith(".mp4")) "video/mp4" else "image/gif", bytes, done) }
    val savedAt = { model.platform.formatDateTime(model.station.clock.wallMs()) }

    Column(Modifier.fillMaxSize().background(NetPal.base)) {
        if (demo) {
            val data = remember { NetData.demo() }
            LaunchedEffect(Unit) { ui = ui.reconcile(data.network, data.anchor) }
            SourceBar(model, emptyList(), null, demo = true, onReceiver = {})
            NetworkView(data, ui, { ui = it }, phone, Modifier.fillMaxWidth().weight(1f), reduced, savePng = save, savedAt = savedAt, saveClip = saveClip)
        } else LiveNetwork(model, phone, ui, { ui = it }, save, savedAt, reduced, saveClip)
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.LiveNetwork(
    model: UiModel, phone: Boolean, ui: NetUi, setUi: (NetUi) -> Unit,
    save: (ByteArray, String, (String?) -> Unit) -> Unit, savedAt: () -> String, reduced: Boolean,
    saveClip: (ByteArray, String, (String?) -> Unit) -> Unit,
) {
    val store = model.station.store
    val clock = model.station.clock
    // Connected radios' node lists: their direct (zero-hop) neighbours show as soon as the radio connects.
    val engines by model.station.receivers.collectAsState()
    val liveEngines by rememberUpdatedState(engines)
    var receivers by remember { mutableStateOf<List<Receiver>?>(null) }
    LaunchedEffect(Unit) {
        while (isActive) {
            val now = clock.wallMs()
            val since = now - 86_400_000L
            receivers = withContext(Dispatchers.Default) {
                runCatching { NetworkFeed.receivers(store, since, now, NetworkFeed.connected(NetworkFeed.direct(liveEngines, since, now))) }
                    .getOrDefault(emptyList())
            }
            // a radio that just connected replays its node list over a few seconds, so look again soon while nothing shows
            delay(if (receivers.isNullOrEmpty()) 5_000 else 30_000)
        }
    }
    val list = receivers
    val receiver = list?.firstOrNull { it.key == model.networkReceiver } ?: list?.firstOrNull()
    SourceBar(model, list.orEmpty(), receiver, demo = false) { model.networkReceiver = it.key }
    val pairUp = list.orEmpty().let { l -> l.firstOrNull { it.protocol == "meshtastic" }?.let { a -> l.firstOrNull { it.protocol == "meshcore" }?.let { b -> a to b } } }
    if (model.networkDual && pairUp != null) { DualLive(model, pairUp.first, pairUp.second, ui.settings.seconds, phone); return }

    if (list == null) { Waiting("Reading what this device recorded…"); return }
    if (receiver == null) {
        Empty(model, "Nothing recorded in the last 24 hours. The web fills in as your radio hears other radios: connect a radio and " +
            "leave it listening. Nothing is sent.")
        return
    }

    val anchor = receiver.node?.takeIf { receiver.protocol == "meshtastic" }?.let { Topology.mt(it) } ?: "radio:${receiver.protocol}"
    val cache = remember(receiver.key) { LayoutCache() }
    var graph by remember(receiver.key) { mutableStateOf<LiveGraph?>(null) }
    var terrain by remember(receiver.key) { mutableStateOf<Pair<MapPlane, TerrainSet>?>(null) }
    val seconds = ui.settings.seconds
    val filter = ui.settings.filter
    // Guesses from hop counts (filled, or single hops) apply to live Galaxy only, so Web and Terrain keep to measured links.
    val guessHops = if (ui.settings.view == View.GALAXY && receiver.protocol == "meshtastic") ui.settings.guessHops else 0
    val fill = guessHops > 0
    val rule = meshsurvey.core.topology.Topology.GuessRule.valueOf(ui.settings.connect.name)
    val seed = ui.settings.seed
    val current by rememberUpdatedState(ui)
    val apply by rememberUpdatedState(setUi)

    // polls only while the app is started: with background logging on, a hidden Network tab doesn't keep rebuilding the graph
    val started by meshsurvey.ui.rememberAppStarted()
    LaunchedEffect(receiver.key, seconds, filter, terrain, guessHops, rule, seed, started) {
        if (!started) return@LaunchedEffect
        var lastStamp: String? = null
        var builtAt = 0L
        while (isActive) {
            val now = clock.wallMs()
            val since = now - seconds * 1000
            val listed = withContext(Dispatchers.Default) {
                runCatching { (if (fill) NetworkFeed.listed(liveEngines, since, now) else NetworkFeed.direct(liveEngines, since, now))
                    .filter { it.receiverNode == receiver.node && receiver.protocol == "meshtastic" } }
                    .getOrDefault(emptyList())
            }
            val stamp = withContext(Dispatchers.Default) {
                runCatching { NetworkFeed.stamp(store, receiver, since, now) + ":" + NetworkFeed.directStamp(listed) }.getOrNull()
            }
            if (stamp != lastStamp || now - builtAt >= 60_000) {
                val t = terrain?.second
                val g = withContext(Dispatchers.Default) {
                    runCatching { NetworkFeed.load(store, receiver, now, seconds, filter, cache, current.settings.selected, t?.let { ts -> { la: Double, lo: Double -> ts.elevation(la, lo) } }, listed, fill, guessHops, rule, seed) }
                        .getOrElse { LiveGraph.Empty(receiver, "Couldn't read the recorded packets: ${it.message ?: it::class.simpleName}.", "") }
                }
                graph = g
                lastStamp = stamp; builtAt = now
                if (g is LiveGraph.Ready) {
                    apply(current.reconcile(g.network, anchor))
                    val plane = g.plane
                    if (plane != null && terrain?.first != plane) {
                        val set = withContext(Dispatchers.Default) { loadTerrain(model, plane) }
                        if (set != null) { terrain = plane to set; return@LaunchedEffect } // restarts with heights
                    }
                }
            }
            delay(4_000)
        }
    }

    when (val g = graph) {
        null -> Waiting("Building the web for ${receiver.name}…")
        is LiveGraph.Empty -> Empty(model, g.reason, ui, setUi)
        is LiveGraph.Ready -> {
            val t = terrain?.takeIf { it.first == g.plane }?.second
            val plane = g.plane
            val heights = g.heights
            val relief: ((Int, Int, Boolean) -> IntArray?)? = if (t != null && plane != null && heights != null) { w, h, ph ->
                ReliefRaster.render(w, h, ph, null) { x, y ->
                    val (la, lo) = plane.toLatLon(x, y)
                    heights.of(t.elevation(la, lo)).let { if (it.isNaN()) 0.0 else it }
                }
            } else null
            val notes = buildList {
                if (g.guessed > 0) add("${g.guessed} guessed relay link${if (g.guessed == 1) "" else "s"} stay in My radio")
                val hop = g.network.links.count { it.guessed }
                if (hop > 0) add("$hop dashed grey link${if (hop == 1) " is a guess" else "s are guesses"} from hop counts, not measured. Tick Show only observed paths to hide them")
                if (g.unnamed > 0) add("${g.unnamed} link${if (g.unnamed == 1) "" else "s"} left out: an end couldn't be named for certain")
            }
            val replays by produceState(emptyList<meshsurvey.core.topology.TraceReplay.Replay>(), g, seconds) {
                value = withContext(Dispatchers.Default) {
                    val now = model.engine.clock.wallMs()
                    runCatching { NetworkFeed.replays(model.station.store, receiver, now - seconds * 1000, now) }.getOrDefault(emptyList())
                }
            }
            val data = NetData(g.network, anchor, g.all, demo = false, receiverName = receiver.name, omitted = g.omitted,
                batteryKnown = g.batteryKnown, relief = relief, reliefKey = Triple(receiver.key, plane, t != null),
                displayId = NetworkFeed::shortId, note = notes.joinToString(". ").ifEmpty { null },
                canFill = receiver.protocol == "meshtastic", replays = replays, nowMs = model.engine.clock.wallMs())
            NetworkView(data, ui, setUi, phone, Modifier.fillMaxWidth().weight(1f), reduced, savePng = save, savedAt = savedAt, saveClip = saveClip)
        }
    }
}

/** Cached terrain only (never downloads): the one-degree tiles under the part of the plane the Terrain view can show, at most six. */
private suspend fun loadTerrain(model: UiModel, plane: MapPlane): TerrainSet? {
    val store = model.platform.terrain ?: return null
    val corners = listOf(-1.3 to -1.75, 1.3 to -1.75, -1.3 to 1.85, 1.3 to 1.85).map { (x, y) -> plane.toLatLon(x, y) }
    val latS = floor(corners.minOf { it.first }).toInt()..floor(corners.maxOf { it.first }).toInt()
    val lonW = floor(corners.minOf { it.second }).toInt()..floor(corners.maxOf { it.second }).toInt()
    val cached = runCatching { store.list() }.getOrDefault(emptyList())
    val wanted = cached.filter { it.latS in latS && it.lonW in lonW }.take(6)
    val tiles = wanted.mapNotNull { runCatching { store.load(it.latS, it.lonW) }.getOrNull() }
    return if (tiles.isEmpty()) null else runCatching { TerrainSet(tiles) }.getOrNull()
}

@Composable
private fun SourceBar(model: UiModel, receivers: List<Receiver>, current: Receiver?, demo: Boolean, onReceiver: (Receiver) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(NetPal.header).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("HEARD BY", color = NetPal.dim, fontFamily = NetMono, fontSize = 11.sp)
        Box(Modifier.weight(1f)) {
            val label = when {
                demo -> "Demo radios"
                current == null -> "No receiver yet"
                else -> current.name
            }
            Text(label + if (!demo && receivers.size > 1) "  ▾" else "", color = NetPal.fg, fontFamily = NetSans, fontSize = 14.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.heightIn(min = 40.dp).widthIn(max = 360.dp)
                    .clickable(enabled = !demo && receivers.size > 1) { open = true }.padding(vertical = 10.dp))
            DropdownMenu(open, onDismissRequest = { open = false }) {
                receivers.forEach { r ->
                    DropdownMenuItem(text = { Text(r.name + if (r.protocol == "meshcore") "  · MeshCore" else "  · Meshtastic") },
                        onClick = { open = false; onReceiver(r) })
                }
            }
        }
        // Dual-protocol universe: offered only when both a Meshtastic and a MeshCore radio have recorded something.
        if (!demo && receivers.any { it.protocol == "meshtastic" } && receivers.any { it.protocol == "meshcore" })
            Text(if (model.networkDual) "One radio" else "Both protocols", color = NetPal.hi, fontFamily = NetHeading, fontWeight = FontWeight.Bold,
                fontSize = 15.sp, modifier = Modifier.heightIn(min = 40.dp).border(1.dp, NetPal.line, NetCut)
                    .clickable { model.networkDual = !model.networkDual }.testTag("net.dual").padding(horizontal = 12.dp, vertical = 10.dp))
        Text(if (demo) "Close demo" else "Show a demo", color = NetPal.hi, fontFamily = NetHeading, fontWeight = FontWeight.Bold,
            fontSize = 15.sp, modifier = Modifier.heightIn(min = 40.dp).border(1.dp, NetPal.line, NetCut)
                .clickable { model.topologyDemo = !demo }.padding(horizontal = 12.dp, vertical = 10.dp))
    }
}

/** Both protocols' webs, read the same way as one, on one shared map area. Reads only; nothing is sent. */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.DualLive(model: UiModel, mt: Receiver, mc: Receiver, seconds: Long, phone: Boolean) {
    val store = model.station.store
    var sides by remember(mt.key, mc.key, seconds) { mutableStateOf<List<DualUniverse.Side>?>(null) }
    LaunchedEffect(mt.key, mc.key, seconds) {
        sides = withContext(Dispatchers.Default) {
            val now = model.station.clock.wallMs()
            val known = runCatching { store.knownNodes() }.getOrDefault(emptyList())
            val pos = known.mapNotNull { k ->
                val la = k.lat ?: return@mapNotNull null; val lo = k.lon ?: return@mapNotNull null
                val id = if (k.protocol == "meshcore") "mc:" + k.nodeId.lowercase().take(12) else "mt:" + k.nodeId.lowercase()
                id to (la to lo)
            }.toMap()
            listOf(mt, mc).map { r ->
                val g = runCatching { NetworkFeed.load(store, r, now, seconds, Evidence.ALL, LayoutCache(), null, null) }.getOrNull()
                val net = (g as? LiveGraph.Ready)?.network ?: Network(emptyList(), emptyList())
                val anchor = r.node?.takeIf { r.protocol == "meshtastic" }?.let { Topology.mt(it) } ?: "radio:${r.protocol}"
                DualUniverse.Side(r.protocol, (if (r.protocol == "meshcore") "MeshCore · " else "Meshtastic · ") + r.name, net, anchor, pos)
            }
        }
    }
    val s = sides
    if (s == null) Waiting("Reading both radios' webs…") else DualUniverseView(s, phone, Modifier.fillMaxWidth().weight(1f))
}

@Composable
private fun Waiting(text: String) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Text(text, color = NetPal.dim, fontFamily = NetSans, fontSize = 14.sp)
}

/** The real reason nothing can be drawn, with ways out; never swaps in the demo by itself. */
@Composable
private fun Empty(model: UiModel, reason: String, ui: NetUi? = null, setUi: ((NetUi) -> Unit)? = null) =
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 440.dp).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("NOTHING TO DRAW YET", color = NetPal.fg, fontFamily = NetHeading, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(reason, color = NetPal.dim, fontFamily = NetSans, fontSize = 14.sp, lineHeight = 20.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (ui != null && setUi != null && (ui.settings.filter != Evidence.ALL || ui.settings.seconds != 86400L))
                    EmptyButton("Show all links, 24 hours") { setUi(ui.filter(Evidence.ALL).window(86400L)) }
                EmptyButton("Show a demo") { model.topologyDemo = true }
            }
        }
    }

@Composable
private fun EmptyButton(label: String, onClick: () -> Unit) =
    Text(label, color = NetPal.hi, fontFamily = NetHeading, fontWeight = FontWeight.Bold, fontSize = 15.sp,
        modifier = Modifier.heightIn(min = 44.dp).border(1.dp, NetPal.line, NetCut).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp))
