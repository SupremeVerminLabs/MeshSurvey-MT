package meshsurvey.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.map.OfflineAreas.Bounds
import meshsurvey.core.model.KnownNode
import meshsurvey.core.predict.Terrain
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.predict.TerrainTile
import meshsurvey.core.radio.LoraParams
import meshsurvey.core.radio.Presets
import meshsurvey.core.toolkit.NetSim
import meshsurvey.core.toolkit.NetSim.Node
import meshsurvey.core.toolkit.NetSim.Role
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Holds the made-up network (saved with the app's settings) and works it out again whenever something changes. */
class NetSimManager(
    private val platform: PlatformServices,
    private val getMeta: (String) -> String?,
    private val setMeta: (String, String) -> Unit,
    private val known: () -> List<KnownNode>,
    private val scope: CoroutineScope,
) {
    var placed by mutableStateOf(NetSim.decode(runCatching { getMeta(KEY) }.getOrNull()))
        private set
    var preset by mutableStateOf(0)
    var clutter by mutableStateOf(NetSim.Clutter.RURAL)
    var hopLimit by mutableStateOf(3)
    var includeReal by mutableStateOf(true)
    var sourceId by mutableStateOf<Int?>(null)
    var selectedId by mutableStateOf<Int?>(null)
    var report by mutableStateOf<NetSim.Report?>(null)
        private set
    var working by mutableStateOf(false)
        private set
    /** Real nodes that were left out because the mesh gave no position. */
    var realWithoutPosition by mutableStateOf(0)
        private set
    /** Screenshots and the example: a made-up network that is shown but not saved. */
    var demo: List<Node>? by mutableStateOf(null)
    private var job: Job? = null
    private var realCache: List<Node> = emptyList()

    val settings get() = NetSim.Settings(params = Presets.params(preset) ?: LoraParams(250.0, 11, 5), clutter = clutter, hopLimit = hopLimit)

    fun nodes(): List<Node> = (demo ?: placed) + if (includeReal && demo == null) realCache else emptyList()

    fun refreshReal() {
        val k = runCatching { known() }.getOrDefault(emptyList()).distinctBy { it.nodeId }
        realWithoutPosition = k.count { it.lat == null || it.lon == null }
        realCache = k.filter { it.lat != null && it.lon != null && !(it.lat == 0.0 && it.lon == 0.0) }.take(60).mapIndexed { i, n ->
            val kind = n.kind.orEmpty().lowercase()
            val role = when {
                kind == "repeater" || kind.startsWith("router") || kind == "room server" -> Role.REPEATER
                kind.contains("mute") || kind == "companion" || kind == "sensor" -> Role.QUIET
                else -> Role.CLIENT
            }
            Node(-(i + 1), n.name?.takeIf { it.isNotBlank() } ?: n.nodeId.takeLast(6), n.lat!!, n.lon!!,
                heightM = if (role == Role.REPEATER) 8.0 else 1.5, role = role, real = true)
        }
    }

    private fun persist() { if (demo == null) runCatching { setMeta(KEY, NetSim.encode(placed)) } }

    private fun edit(f: (List<Node>) -> List<Node>) {
        val d = demo
        if (d != null) demo = f(d) else { placed = f(placed); persist() }
        recompute()
    }

    fun add(lat: Double, lon: Double) {
        val all = demo ?: placed
        val id = NetSim.nextId(all)
        edit { it + Node(id, "Repeater ${all.count { n -> !n.real } + 1}", lat, lon) }
        selectedId = id
    }

    fun update(n: Node) {
        if (n.real) { realCache = realCache.map { if (it.id == n.id) n else it }; recompute(); return }
        edit { l -> l.map { if (it.id == n.id) n else it } }
    }

    fun delete(id: Int) {
        if (selectedId == id) selectedId = null
        if (sourceId == id) sourceId = null
        edit { l -> l.filterNot { it.id == id } }
    }

    fun clearPlaced() { selectedId = null; sourceId = null; demo = null; placed = emptyList(); persist(); recompute() }

    fun example(lat: Double, lon: Double) {
        val n = NetSim.demo(lat, lon)
        if (demo != null) demo = n else { placed = n; persist() }
        sourceId = n.first().id; selectedId = null; recompute()
    }

    /** Works out every link again, over the saved terrain where the app has it. */
    fun recompute() {
        job?.cancel()
        val ns = nodes(); val s = settings
        val src = sourceId?.takeIf { id -> ns.any { it.id == id } } ?: ns.firstOrNull { it.role == Role.REPEATER && !it.down }?.id ?: ns.firstOrNull()?.id
        sourceId = src
        if (ns.size < 2) { report = if (ns.isEmpty()) null else NetSim.analyse(ns, emptyList(), src, s); return }
        // the screenshot network is made up: worked out at once over smooth ground
        if (demo != null) { report = NetSim.analyse(ns, NetSim.links(ns, s), src, s); return }
        working = true
        job = scope.launch {
            delay(120)   // let quick edits (a few taps on + or −) settle first
            try {
                val tiles = ArrayList<TerrainTile>()
                val store = platform.terrain
                if (store != null) {
                    val wanted = ns.flatMap { Terrain.tilesFor(it.lat, it.lon, 2_000.0) }.distinct().take(16)
                    for (t in wanted) runCatching { store.load(t.first, t.second) }.getOrNull()?.let { tiles += it }
                }
                val set = if (tiles.isEmpty()) null else TerrainSet(tiles)
                val r = withContext(Dispatchers.Default) {
                    val links = NetSim.links(ns, s, set?.let { t -> { la: Double, lo: Double -> t.known(la, lo) } })
                    NetSim.analyse(ns, links, src, s)
                }
                report = r
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (_: Throwable) { /* keep the last result */ }
            finally { working = false }
        }
    }

    companion object { const val KEY = "netsim_nodes" }
}

private enum class SimMode { SELECT, PLACE }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NetSimScreen(model: UiModel) {
    val sim = model.netSim
    var mode by remember { mutableStateOf(SimMode.SELECT) }
    var animate by remember { mutableStateOf(false) }
    val st = remember { MapState() }
    var fitted by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { sim.refreshReal(); sim.recompute() }

    val nodes = sim.nodes()
    val rep = sim.report
    val sel = nodes.firstOrNull { it.id == sim.selectedId }
    val byId = nodes.associateBy { it.id }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            if (!LocalCompact.current) Text("16 / TRY A NETWORK BEFORE YOU BUILD IT", fontFamily = MonoFamily, fontSize = 12.sp, color = Pal.muted)
            Text("NETWORK SIMULATOR", style = Condensed, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface)
        }
        Text("Place made-up repeaters on the map, alongside the real nodes your radios have heard, and see who can reach whom " +
            "and what breaks if one goes down. It's a model over the terrain: nothing is sent, and real results can differ.", fontSize = 14.sp)

        GearPanel("S1", "MAP", right = { if (sim.working) GearLamp("WORKING", Pal.warn) }) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GearPill("Select", mode == SimMode.SELECT) { mode = SimMode.SELECT }
                GearPill("Place repeater", mode == SimMode.PLACE) { mode = SimMode.PLACE }
                GearPill(if (animate) "Stop message" else "Send a test message", animate) { animate = !animate }
                GearPill("Fit", false) { fitted = false }
            }
            if (mode == SimMode.PLACE) Text("Tap the map to put a repeater there.", fontSize = 13.sp, color = StageInk.rx)
            BoxWithConstraints(Modifier.fillMaxWidth().height(if (Dimens.gutter > 16.dp) 460.dp else 300.dp).fieldWell()) {
                val wPx = constraints.maxWidth.toFloat(); val hPx = constraints.maxHeight.toFloat()
                if (!fitted) {
                    val b = if (nodes.isEmpty()) viewBounds(model) else boundsOf(nodes)
                    if (b != null) st.centerOn((b.north + b.south) / 2, (b.west + b.east) / 2, if (nodes.size <= 1) 13.0 else fitZoom(b, wPx, hPx))
                    else model.map.let { st.cx = it.cx; st.cy = it.cy; st.zoom = it.zoom }
                    fitted = true
                }
                val steps = rep?.let { NetSim.floodSteps(it.reach) } ?: emptyList()
                val phase = if (animate && steps.isNotEmpty()) {
                    val tr = rememberInfiniteTransition()
                    val p by tr.animateFloat(0f, steps.size + 1.5f, infiniteRepeatable(tween((steps.size + 2) * 650, easing = LinearEasing), RepeatMode.Restart))
                    p
                } else null
                val ok = Pal.ok; val warn = Pal.warn; val bad = Pal.bad; val rx = StageInk.rx; val tx = StageInk.tx
                SlippyMap(st, model.tiles, Modifier.fillMaxSize(), onTap = { p, o ->
                    when (mode) {
                        SimMode.PLACE -> { val (la, lo) = p.toLatLon(o); sim.add(la, lo); mode = SimMode.SELECT }
                        SimMode.SELECT -> {
                            val hit = nodes.minByOrNull { val q = p.toOffset(it.lat, it.lon); hypot(q.x - o.x, q.y - o.y) }
                            val q = hit?.let { p.toOffset(it.lat, it.lon) }
                            sim.selectedId = if (hit != null && q != null && hypot(q.x - o.x, q.y - o.y) < 60f) hit.id else null
                        }
                    }
                }, overlay = { p ->
                    drawNetwork(p, nodes, rep, sim.settings.solidDb, sim.sourceId, sim.selectedId, phase, ok, warn, bad, rx, tx)
                })
                // On a phone the key would cover the network, so it sits under the map instead
                if (Dimens.gutter > 16.dp) SimKey(Modifier.align(Alignment.BottomStart).padding(8.dp))
            }
            if (Dimens.gutter <= 16.dp) SimKey(Modifier.fillMaxWidth(), row = true)
        }

        val upCount = nodes.count { !it.down }
        val reached = rep?.reach?.size ?: 0
        GearPanel("S2", "RESULT") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GearReadout("Nodes", "$upCount${if (upCount != nodes.size) "/${nodes.size}" else ""}")
                GearReadout("Links", rep?.let { r -> "${r.links.count { it.margin >= 0 }}" } ?: "–")
                GearReadout("Reached", if (nodes.size < 2) "–" else "$reached/${(upCount - 1).coerceAtLeast(0)}",
                    if (upCount > 1 && reached >= upCount - 1) Pal.ok else Pal.warn)
                GearReadout("All pairs", rep?.let { "${it.pairsPct}%" } ?: "–", if ((rep?.pairsPct ?: 0) >= 90) Pal.ok else Pal.warn)
                GearReadout("Terrain", rep?.let { r -> if (r.links.isEmpty()) "–" else "${r.terrainLinks * 100 / r.links.size}%" } ?: "–")
            }
            val src = sim.sourceId?.let { byId[it] }
            if (src != null) Text("A message from ${src.name} reaches ${if (reached == upCount - 1) "every working node" else "$reached of the ${upCount - 1} other working nodes"} " +
                "within ${sim.hopLimit} ${if (sim.hopLimit == 1) "hop" else "hops"}.", fontSize = 14.sp)
            rep?.isolated?.takeIf { it.isNotEmpty() }?.let { iso ->
                Text("Nobody hears: ${iso.mapNotNull { byId[it]?.name }.joinToString(", ")}.", fontSize = 13.sp, color = Pal.bad)
            }
            if (rep != null && rep.links.isNotEmpty() && rep.terrainLinks < rep.links.size)
                Text("Some links assume smooth ground because the terrain there isn't saved. Save it from Coverage or Link check for a truer result.",
                    fontSize = 12.sp, color = Pal.muted)
        }

        if (sel != null) SelectedNode(sim, sel, model.reducedMotion)

        GearPanel("S3", "IF ONE GOES DOWN", foldedSummary = rep?.failures.orEmpty().size.let { n ->
            when { nodes.size < 3 -> "Place at least three nodes to see which ones the rest depend on."
                n == 0 -> "No single node cuts anyone off."
                else -> "$n node${if (n == 1) "" else "s"} cut someone off if they go down. Tap to see which." } }) {
            val fails = rep?.failures.orEmpty()
            when {
                nodes.size < 3 -> Text("Place at least three nodes to see which ones the rest depend on.", fontSize = 13.sp, color = Pal.muted)
                fails.isEmpty() -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Led(Pal.ok, 9.dp); Text("No single node cuts anyone off from ${sim.sourceId?.let { byId[it]?.name } ?: "the source"}.", fontSize = 14.sp)
                }
                else -> fails.take(6).forEach { f ->
                    val n = byId[f.node] ?: return@forEach
                    Row(Modifier.fillMaxWidth().fieldWell().clickable { sim.selectedId = n.id }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Led(Pal.bad, 9.dp)
                        Column(Modifier.weight(1f)) {
                            Text(n.name.uppercase(), style = Condensed, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("If it goes down, ${f.cutOff.mapNotNull { byId[it]?.name }.joinToString(", ")} lose${if (f.cutOff.size == 1) "s" else ""} contact.",
                                fontSize = 13.sp, color = Pal.muted)
                        }
                        GearPill("Try it", false) { sim.update(n.copy(down = true)) }
                    }
                }
            }
            if (nodes.any { it.down }) OutlinedButton(onClick = { nodes.filter { it.down }.forEach { sim.update(it.copy(down = false)) } },
                modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Bring every node back") }
        }

        GearPanel("S4", "RADIO SETTINGS", foldedSummary = "${Presets.displayName(sim.preset, true)} · ${sim.clutter.label} · up to ${sim.hopLimit} hops" + if (sim.includeReal) " · heard nodes included" else "") {
            Text("PRESET", style = Condensed, fontSize = 13.sp, letterSpacing = 1.2.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Presets.selectable.forEach { n -> GearPill(Presets.displayName(n, true), sim.preset == n) { sim.preset = n; sim.recompute() } }
            }
            Text("WHAT'S ON THE GROUND", style = Condensed, fontSize = 13.sp, letterSpacing = 1.2.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                NetSim.Clutter.entries.forEach { c -> GearPill(c.label, sim.clutter == c) { sim.clutter = c; sim.recompute() } }
            }
            Text("HOP LIMIT", style = Condensed, fontSize = 13.sp, letterSpacing = 1.2.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..7).forEach { h -> GearPill("$h", sim.hopLimit == h) { sim.hopLimit = h; sim.recompute() } }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GearPill("Include heard nodes", sim.includeReal) { sim.includeReal = !sim.includeReal; sim.refreshReal(); sim.recompute() }
            }
            if (sim.includeReal && sim.realWithoutPosition > 0)
                Text("${sim.realWithoutPosition} heard nodes have no position, so they're left out.", fontSize = 12.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = {
                    val la = Mercator.lat(model.map.cy); val lo = Mercator.lon(model.map.cx)
                    sim.example(la, lo); fitted = false
                }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Load an example network") }
                if (nodes.any { !it.real }) OutlinedButton(onClick = { sim.clearPlaced() }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                    Text("Remove my made-up nodes")
                }
            }
        }

        GearPanel("S5", "HOW IT WORKS", foldedSummary = "How the signal is modelled and how a message spreads.") {
            Text("Each pair of nodes gets a modelled signal both ways (Longley-Rice over saved terrain, plus a loss for what's on the ground). " +
                "A link counts if the signal is above what the receiver can hear; solid links have 10 dB or more to spare. " +
                "A message then floods out the way Meshtastic does: every node that relays passes it on once, until the hop limit runs out. " +
                "Clients that don't relay hear it but don't pass it on.", fontSize = 13.sp, color = Pal.muted)
        }
    }
}

private fun boundsOf(ns: List<Node>): Bounds {
    val pad = 0.15
    val w = ns.minOf { it.lon }; val e = ns.maxOf { it.lon }; val s = ns.minOf { it.lat }; val n = ns.maxOf { it.lat }
    val dx = (e - w).coerceAtLeast(0.01) * pad; val dy = (n - s).coerceAtLeast(0.01) * pad
    return Bounds(w - dx, s - dy, e + dx, n + dy)
}

private fun DrawScope.drawNetwork(
    p: Projector, nodes: List<Node>, rep: NetSim.Report?, solidDb: Double, source: Int?, selected: Int?, phase: Float?,
    ok: Color, warn: Color, bad: Color, rx: Color, tx: Color,
) {
    val byId = nodes.associateBy { it.id }
    val at = nodes.associate { it.id to p.toOffset(it.lat, it.lon) }
    // links: solid ones bright, weak ones dashed amber; dead links aren't drawn
    rep?.links?.forEach { l ->
        val a = at[l.a] ?: return@forEach; val b = at[l.b] ?: return@forEach
        val down = byId[l.a]?.down == true || byId[l.b]?.down == true
        val q = l.quality(solidDb)
        if (q == NetSim.Quality.NONE) return@forEach
        val c = if (down) Color.Gray.copy(alpha = 0.35f) else if (q == NetSim.Quality.SOLID) ok else warn
        val oneWay = l.marginAB < 0 || l.marginBA < 0
        drawLine(Color.Black.copy(alpha = 0.55f), a, b, 4.5.dp.toPx())
        drawLine(c, a, b, 2.dp.toPx(), pathEffect = if (q == NetSim.Quality.WEAK || oneWay) PathEffect.dashPathEffect(floatArrayOf(9f, 6f)) else null)
    }
    // the test message: rings spreading out from each node as it is reached
    if (phase != null && rep != null && source != null) {
        val hopOf = rep.reach + (source to 0)
        hopOf.forEach { (id, h) ->
            val c = at[id] ?: return@forEach
            val t = phase - h
            if (t in 0f..1f) drawCircle(tx.copy(alpha = (1f - t) * 0.8f), 10.dp.toPx() + t * 36.dp.toPx(), c, style = Stroke(2.5.dp.toPx()))
        }
        // the packet travelling along each link it used
        hopOf.forEach { (id, h) ->
            if (h == 0) return@forEach
            val to = at[id] ?: return@forEach
            val from = rep.links.filter { it.a == id || it.b == id }.map { it.other(id) }
                .firstOrNull { o -> hopOf[o] == h - 1 && (o == source || byId[o]?.role?.relays == true) }?.let { at[it] } ?: return@forEach
            val t = phase - (h - 1)
            if (t in 0f..1f) drawCircle(tx, 4.dp.toPx(), from + (to - from) * t)
        }
    }
    nodes.forEach { n ->
        val c = at[n.id] ?: return@forEach
        val col = when { n.down -> Color.Gray; n.id == source -> tx; rep?.reach?.containsKey(n.id) == true -> rx; else -> bad }
        val r = (if (n.role == Role.REPEATER) 9 else 7).dp.toPx()
        if (n.id == selected) drawCircle(Color.White, r + 7.dp.toPx(), c, style = Stroke(2.dp.toPx()))
        if (n.id == source) drawCircle(tx.copy(alpha = 0.5f), r + 12.dp.toPx(), c, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))))
        val shape = Path().apply {
            when (n.role) {
                Role.REPEATER -> { moveTo(c.x, c.y - r * 1.25f); lineTo(c.x + r, c.y); lineTo(c.x, c.y + r * 1.25f); lineTo(c.x - r, c.y); close() }
                Role.CLIENT -> addOval(androidx.compose.ui.geometry.Rect(c, r))
                Role.QUIET -> addRect(androidx.compose.ui.geometry.Rect(c, r * 0.8f))
            }
        }
        drawPath(shape, Color.Black.copy(alpha = 0.7f), style = Stroke(4.dp.toPx()))
        drawPath(shape, if (n.real) col.copy(alpha = 0.35f) else col)
        drawPath(shape, if (n.real) col else Color.Black.copy(alpha = 0.5f), style = Stroke(1.5.dp.toPx()))
        if (n.down) {
            val k = r * 0.8f
            drawLine(Color.Black, c + Offset(-k, -k), c + Offset(k, k), 3.dp.toPx()); drawLine(Color.Black, c + Offset(k, -k), c + Offset(-k, k), 3.dp.toPx())
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SimKey(modifier: Modifier, row: Boolean = false) {
    val ink = if (row) Pal.muted else Color.White
    @Composable fun line(c: Color, t: String) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.width(14.dp).height(3.dp).background(c)); Text(t, fontFamily = MonoFamily, fontSize = 10.sp, color = ink)
    }
    val ok = Pal.ok; val warn = Pal.warn; val rx = StageInk.rx; val bad = Pal.bad
    if (row) FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        line(ok, "SOLID"); line(warn, "WEAK / ONE WAY"); line(rx, "REACHED"); line(bad, "NOT REACHED")
        Text("◆ REPEATER  ● CLIENT  ■ NO RELAY", fontFamily = MonoFamily, fontSize = 10.sp, color = ink)
    } else Column(modifier.background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        line(ok, "SOLID LINK"); line(warn, "WEAK / ONE WAY")
        line(rx, "REACHED"); line(bad, "NOT REACHED")
        Text("◆ REPEATER  ● CLIENT  ■ NO RELAY", fontFamily = MonoFamily, fontSize = 10.sp, color = ink)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectedNode(sim: NetSimManager, n: Node, still: Boolean) {
    val rep = sim.report
    // "Watch what breaks": a moving study of this simulator copy without the node. Nothing changes until "Knock it out".
    var watching by remember(n.id) { mutableStateOf(false) }
    GearPanel(if (n.real) "HEARD" else "MADE UP", n.name.uppercase(), right = { if (n.down) GearLamp("DOWN", Pal.bad) }) {
        if (!n.real) OutlinedTextField(n.name, { sim.update(n.copy(name = it.take(30))) }, label = { Text("Name") }, singleLine = true,
            modifier = Modifier.fillMaxWidth())
        else Text("Heard by your radios. Changes here are only for this test and aren't sent to it.", fontSize = 12.sp, color = Pal.muted)
        @Composable fun stepper(label: String, value: String, minus: () -> Unit, plus: () -> Unit) =
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GearPill("−", false, minus)
                GearReadout(label, value, width = 112.dp)
                GearPill("+", false, plus)
            }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            stepper("Mast height", "${n.heightM.roundToInt()} m", { sim.update(n.copy(heightM = (n.heightM - 1).coerceAtLeast(1.0))) },
                { sim.update(n.copy(heightM = (n.heightM + 1).coerceAtMost(100.0))) })
            stepper("Power", "${n.txDbm.roundToInt()} dBm", { sim.update(n.copy(txDbm = (n.txDbm - 1).coerceAtLeast(2.0))) },
                { sim.update(n.copy(txDbm = (n.txDbm + 1).coerceAtMost(30.0))) })
            stepper("Antenna", "${n.gainDbi.roundToInt()} dBi", { sim.update(n.copy(gainDbi = (n.gainDbi - 1).coerceAtLeast(-3.0))) },
                { sim.update(n.copy(gainDbi = (n.gainDbi + 1).coerceAtMost(15.0))) })
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Role.entries.forEach { r -> GearPill(r.label, n.role == r) { sim.update(n.copy(role = r)) } }
        }
        val links = rep?.links.orEmpty().filter { (it.a == n.id || it.b == n.id) && it.margin > -20 }.sortedByDescending { it.margin }.take(3)
        if (links.isNotEmpty()) {
            Text("BEST LINKS", style = Condensed, fontSize = 13.sp, letterSpacing = 1.2.sp, color = Pal.muted)
            val names = sim.nodes().associate { it.id to it.name }
            links.forEach { l ->
                val m = l.margin
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Led(if (m >= sim.settings.solidDb) Pal.ok else if (m >= 0) Pal.warn else Pal.bad, 7.dp)
                    Text(names[l.other(n.id)] ?: "?", fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("%.1f km".format(l.km), fontFamily = MonoFamily, fontSize = 12.sp, color = Pal.muted)
                    Text("%+.0f dB".format(m), fontFamily = MonoFamily, fontSize = 13.sp, modifier = Modifier.width(64.dp))
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (sim.sourceId != n.id) OutlinedButton(onClick = { sim.sourceId = n.id; sim.recompute() }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                Text("Send the test message from here")
            }
            OutlinedButton(onClick = { sim.update(n.copy(down = !n.down)) }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                Text(if (n.down) "Bring it back" else "Knock it out")
            }
            val src = sim.sourceId
            if (rep != null && src != null && src != n.id && n.role.relays && !n.down)
                OutlinedButton(onClick = { watching = !watching }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                    Text(if (watching) "Hide the study" else "Watch what breaks")
                }
            if (!n.real) OutlinedButton(onClick = { sim.delete(n.id) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Remove") }
        }
        val src = sim.sourceId
        if (watching && rep != null && src != null && src != n.id && !n.down) {
            val nodes = sim.nodes()
            val study = remember(rep, n.id, src, sim.hopLimit) { meshsurvey.ui.studies.Outage.run(nodes, rep.links, src, sim.hopLimit, n.id) }
            meshsurvey.ui.studies.OutageStudy(nodes, rep.links, study, still, Modifier.fillMaxWidth())
        }
    }
}
