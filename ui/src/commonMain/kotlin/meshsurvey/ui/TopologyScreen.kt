@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.topology.Topology
import meshsurvey.core.topology.Topology.Kind
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Field Edition "Repeater web", My radio scope: which links between radios are known, drawn by how they are known (heard directly by your
 * radio, reported by a traceroute or a repeater, or guessed from a relay byte), with direction and times. Reads recorded packet
 * headers and probe results on this device only; never message text; sends nothing.
 */
@Composable
fun TopologyScreen(model: UiModel) {
    // Repeater web: My radio keeps the hop map, evidence filters, ranges and link list; Network shows the whole web one receiver heard.
    Column(Modifier.fillMaxSize()) {
        ScopeBar(model.networkScope) { model.networkScope = it }
        meshsurvey.ui.review.ReviewBanner(model) { model.tabRequest = Tab.MAP }
        if (model.networkScope) {
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                meshsurvey.ui.network.NetworkScreen(model, phone = maxWidth < 760.dp, onBack = { model.networkScope = false })
            }
        } else Box(Modifier.fillMaxWidth().weight(1f)) { MyRadioLinks(model) }
    }
}

@Composable
private fun ScopeBar(network: Boolean, onPick: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().background(Color(0xFF101A25)).padding(horizontal = Dimens.gutter, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        GearPill("My radio", !network) { onPick(false) }
        GearPill("Network", network) { onPick(true) }
    }
}

@Composable
private fun MyRadioLinks(model: UiModel) {
    val demo = model.topologyDemo
    val store = model.station.store
    val now = model.station.clock.wallMs()
    var rangeH by remember { mutableStateOf(24) }
    var kinds by remember { mutableStateOf(Kind.values().toSet()) }
    var picked by remember { mutableStateOf<String?>(null) }
    var graph by remember { mutableStateOf<Topology.Graph?>(null) }
    // Connected radios' node lists add their direct (zero-hop) neighbours, so the web isn't empty right after connecting.
    val engines by model.station.receivers.collectAsState()
    val liveEngines by rememberUpdatedState(engines)
    // Reviewing history: the web is built from the review range up to the end of the selected minute, so scrubbing the shared
    // playhead shows which links were known by then. A pinned (picked) node stays picked while you scrub.
    val review = model.review
    val reviewEnd = if (review.reviewing) review.selectedMinute()?.endMs else null
    LaunchedEffect(demo, rangeH, review.reviewing, reviewEnd) {
        graph = null
        if (!review.reviewing) picked = null
        if (demo) { graph = Topology.demo(now); return@LaunchedEffect }
        if (review.reviewing) {
            val from = review.fromMs; val to = reviewEnd ?: review.toMs
            graph = withContext(Dispatchers.Default) {
                Topology.build(store.observations(ObsFilter(fromMs = from, toMs = to)), store.probes(sinceMs = from, untilMs = to), store.knownNodes(), from)
            }
            return@LaunchedEffect
        }
        var built: String? = null
        while (isActive) {
            val at = model.station.clock.wallMs()
            val since = at - rangeH * 3_600_000L
            val direct = withContext(Dispatchers.Default) { meshsurvey.ui.network.NetworkFeed.direct(liveEngines, since, at) }
            val reports = withContext(Dispatchers.Default) { meshsurvey.core.topology.NeighbourReports.load(store::getMeta).filter { it.ms >= since } }
            val paths = withContext(Dispatchers.Default) { meshsurvey.core.topology.ContactPaths.load(store::getMeta).filter { it.ms >= since } }
            val key = meshsurvey.ui.network.NetworkFeed.directStamp(direct) + ":${reports.size}:${reports.maxOfOrNull { it.ms } ?: 0}:${paths.size}"
            if (key != built) {
                graph = withContext(Dispatchers.Default) {
                    Topology.build(store.observations(ObsFilter(fromMs = since)), store.probes(sinceMs = since), store.knownNodes(), since, direct,
                        neighbourReports = reports, contactPaths = paths)
                }
                built = key
            }
            delay(10_000)
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("10 / " + if (demo) "DEMO · MADE-UP LINKS" else "PACKET HEADERS AND PROBES · NOTHING SENT", fontFamily = MonoFamily,
                    fontSize = 12.sp, color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("REPEATER WEB", style = Condensed, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 2)
            }
            if (demo) GearLamp("SIMULATED", StageInk.tx)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!demo) listOf(1 to "Last hour", 24 to "Today", 168 to "Week", 720 to "30 days").forEach { (h, l) -> GearPill(l, rangeH == h) { rangeH = h } }
            OutlinedButton(onClick = { model.topologyDemo = !demo }, modifier = Modifier.heightIn(min = 40.dp)) { Text(if (demo) "Close demo" else "Show a demo") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Kind.values().forEach { k -> GearPill(kindName(k), k in kinds) { kinds = if (k in kinds) kinds - k else kinds + k } }
        }

        val g = graph
        if (g == null) { Text("Reading…", color = Pal.muted); return@Column }
        val links = g.links.filter { it.kind in kinds }
        if (g.links.isEmpty()) {
            Text("No links known for this time. Links come from packets your radio heard directly, traceroutes and MeshCore discovery " +
                "or trace answers. Record for a while, run a traceroute in Test, or look at the demo.", fontSize = 14.sp)
            return@Column
        }

        GearPanel("N1", "LINK MAP · BY HOPS FROM YOUR RADIO") {
            LinkMap(g, links, picked) { picked = if (picked == it) null else it }
            Legend()
            Text("Rings are hops from your radio over any known link. Tap a radio to list only its links.", fontSize = 12.sp, color = Pal.muted)
        }

        GearPanel("N2", if (picked != null) "LINKS OF ${g.node(picked!!)?.label?.uppercase() ?: "?"}" else "LINKS, NEWEST FIRST",
            right = { Text("${links.size}", fontFamily = MonoFamily, color = Pal.muted) }) {
            if (picked != null) TextButton(onClick = { picked = null }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Show every link") }
            val shown = links.filter { picked == null || it.from == picked || it.to == picked }
            shown.take(60).forEach { l ->
                Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("●", color = kindColor(l.kind))
                        Text("${g.node(l.from)?.label ?: l.from} → ${g.node(l.to)?.label ?: l.to}", style = Condensed, fontSize = 15.sp,
                            modifier = Modifier.weight(1f), maxLines = 2)
                    }
                    Text("${kindName(l.kind)} · ${if (l.sources == setOf("node list")) "" else "${l.count}× · "}last ${linkAgo(now - l.lastMs)} · first ${linkAgo(now - l.firstMs)}" +
                        (l.bestSnr?.let { " · best ${fmt(it, 1)} dB at ${g.node(l.to)?.label ?: "the far end"}" } ?: "") +
                        " · from ${l.sources.joinToString()}", fontSize = 12.sp, color = Pal.muted)
                }
            }
            if (shown.size > 60) Text("${shown.size - 60} older links not listed.", fontSize = 12.sp, color = Pal.muted)
        }

        if (g.unresolvedRelays + g.ambiguousRelays > 0) Text("Relayed packets name only one byte of the relay. " +
            (if (g.ambiguousRelays > 0) "${g.ambiguousRelays} fitted more than one known radio" else "") +
            (if (g.ambiguousRelays > 0 && g.unresolvedRelays > 0) " and " else "") +
            (if (g.unresolvedRelays > 0) "${g.unresolvedRelays} fitted none" else "") + ", so they are not drawn.", fontSize = 12.sp, color = Pal.muted)
        Text("Only links seen or reported are shown; nothing is filled in. A link one way doesn't mean the other way works. " +
            "Message text is never read for this.", fontSize = 12.sp, color = Pal.muted)
    }
}

private fun kindName(k: Kind) = when (k) { Kind.OBSERVED -> "Heard directly"; Kind.REPORTED -> "Reported"; Kind.INFERRED -> "Guessed" }
@Composable
private fun kindColor(k: Kind): Color = when (k) { Kind.OBSERVED -> StageInk.rx; Kind.REPORTED -> StageInk.tx; Kind.INFERRED -> Pal.muted }

private fun linkAgo(ms: Long): String = when {
    ms < 90_000 -> "just now"
    ms < 3_600_000 -> "${ms / 60_000} min ago"
    ms < 172_800_000 -> "${ms / 3_600_000} h ago"
    else -> "${ms / 86_400_000} days ago"
}

@Composable
private fun Legend() {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(Kind.OBSERVED to "solid", Kind.REPORTED to "dashed", Kind.INFERRED to "dotted").forEach { (k, style) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("━", color = kindColor(k)); Text("${kindName(k)} ($style)", fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun LinkMap(g: Topology.Graph, links: List<Topology.Link>, picked: String?, onPick: (String) -> Unit) {
    val tm = rememberTextMeasurer()
    val fg = MaterialTheme.colorScheme.onSurface
    val ringInk = Pal.divider; val meInk = StageInk.rx; val pickInk = StageInk.tx
    val inks = Kind.values().associateWith { kindColor(it) }
    val bg = Pal.overlay.copy(alpha = 0.4f)
    val plate = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
    val hops = remember(g) { g.hops() }
    val maxHop = (hops.values.maxOrNull() ?: 0).coerceAtLeast(1)
    // Radial tree: each radio sits on the ring of its hop count, inside the slice of the radio it is reached through, so a chain
    // reads outward in a line and branches fan out. Slices are sized by how many radios hang below. Radios with no path to
    // yours go evenly round an outer ring.
    val outer = maxHop + 1
    val maxRing = remember(g) { if (g.nodes.any { it.id !in hops }) outer else maxHop }
    val angles = remember(g) {
        val parent = HashMap<String, String>()
        for (n in g.nodes.sortedBy { it.id }) {
            val r = hops[n.id] ?: continue
            if (r < 2) continue
            g.links.asSequence().mapNotNull { l -> if (l.from == n.id) l.to else if (l.to == n.id) l.from else null }
                .filter { hops[it] == r - 1 }.sorted().firstOrNull()?.let { parent[n.id] = it }
        }
        val kids = HashMap<String, MutableList<String>>()
        g.nodes.filter { hops[it.id] == 1 }.sortedBy { it.id }.forEach { kids.getOrPut("·root") { mutableListOf() }.add(it.id) }
        parent.entries.sortedBy { it.key }.forEach { (c, p) -> kids.getOrPut(p) { mutableListOf() }.add(c) }
        val leaves = HashMap<String, Int>()
        fun count(id: String): Int = leaves.getOrPut(id) { (kids[id] ?: emptyList()).sumOf { count(it) }.coerceAtLeast(1) }
        val out = HashMap<String, Double>()
        fun place(id: String, from: Double, to: Double) {
            val cs = kids[id] ?: return
            val total = cs.sumOf { count(it) }.toDouble()
            var at = from
            for (c in cs) { val span = (to - from) * count(c) / total; out[c] = at + span / 2; place(c, at, at + span); at += span }
        }
        place("·root", -PI / 2, 3 * PI / 2)
        val lost = g.nodes.filter { it.id !in hops }
        lost.forEachIndexed { i, n -> out[n.id] = -PI / 2 + PI / lost.size.coerceAtLeast(1) + 2 * PI * i / lost.size.coerceAtLeast(1) }
        // A radio whose path didn't resolve (a parent off-screen) still gets a spot.
        g.nodes.filter { it.id !in out && (hops[it.id] ?: 0) > 0 }.forEachIndexed { i, n -> out[n.id] = 2 * PI * i / 7 }
        out
    }
    var size by remember { mutableStateOf(androidx.compose.ui.geometry.Size.Zero) }
    fun ringR(r: Int, w: Float, h: Float) = minOf(w, h) / 2 * 0.80f * r / maxRing.coerceAtLeast(1)
    fun pos(id: String, w: Float, h: Float): Offset {
        val r = hops[id] ?: outer
        if (r == 0) return Offset(w / 2, h / 2)
        val a = angles[id] ?: 0.0
        val rad = ringR(r, w, h)
        return Offset((w / 2 + rad * cos(a)).toFloat(), (h / 2 + rad * sin(a)).toFloat())
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val mapH = (maxWidth * 0.85f).coerceIn(300.dp, 520.dp)
    Canvas(Modifier.fillMaxWidth().height(mapH).background(bg, RoundedCornerShape(4.dp))
        .pointerInput(g) { detectTapGestures { t ->
            g.nodes.minByOrNull { val p = pos(it.id, size.width, size.height); hypot(p.x - t.x, p.y - t.y) }
                ?.takeIf { val p = pos(it.id, size.width, size.height); hypot(p.x - t.x, p.y - t.y) < 30.dp.toPx() }?.let { onPick(it.id) }
        } }) {
        size = this.size
        val w = this.size.width; val h = this.size.height
        for (r in 1..maxRing) drawCircle(ringInk, ringR(r, w, h), Offset(w / 2, h / 2), style = Stroke(1f))
        val u = 1.dp.toPx()
        for (l in links) {
            val a = pos(l.from, w, h); val b = pos(l.to, w, h)
            val ang = atan2(b.y - a.y, b.x - a.x)
            // Offset the two directions sideways so A→B and B→A both show.
            val off = Offset((-sin(ang) * 3 * u).toFloat(), (cos(ang) * 3 * u).toFloat())
            val s = a + off; val e = b + off
            val dim = picked != null && l.from != picked && l.to != picked
            val c = inks.getValue(l.kind).copy(alpha = if (dim) 0.15f else 0.9f)
            val effect = when (l.kind) {
                Kind.OBSERVED -> null
                Kind.REPORTED -> PathEffect.dashPathEffect(floatArrayOf(8 * u, 5 * u))
                Kind.INFERRED -> PathEffect.dashPathEffect(floatArrayOf(2 * u, 4 * u))
            }
            // Stop short of the node so the arrowhead shows.
            val len = hypot(e.x - s.x, e.y - s.y).coerceAtLeast(1f)
            val stop = Offset(e.x - (e.x - s.x) / len * 12 * u, e.y - (e.y - s.y) / len * 12 * u)
            drawLine(c, s, stop, 2 * u, pathEffect = effect)
            val head = androidx.compose.ui.graphics.Path().apply {
                moveTo(stop.x, stop.y)
                lineTo((stop.x - cos(ang - 0.45) * 8 * u).toFloat(), (stop.y - sin(ang - 0.45) * 8 * u).toFloat())
                lineTo((stop.x - cos(ang + 0.45) * 8 * u).toFloat(), (stop.y - sin(ang + 0.45) * 8 * u).toFloat()); close()
            }
            drawPath(head, c)
        }
        for (n in g.nodes) {
            val p = pos(n.id, w, h)
            val sel = n.id == picked
            drawCircle(if (n.isYours) meInk else fg, (if (n.isYours) 8f else 6f) * u, p)
            if (sel) drawCircle(pickInk, 11 * u, p, style = Stroke(2 * u))
            val lay = tm.measure(n.label.take(16), TextStyle(fontSize = 11.sp, color = fg))
            // Label on the outward side, away from the links that come in from the middle.
            val dx = p.x - w / 2; val dy = p.y - h / 2; val d = hypot(dx, dy)
            val ux = if (d < 1f) 0f else dx / d; val uy = if (d < 1f) 1f else dy / d
            val lw = lay.size.width.toFloat(); val lh = lay.size.height.toFloat()
            val gap = 10 * u
            val x0 = when { ux > 0.35f -> p.x + gap; ux < -0.35f -> p.x - gap - lw; else -> p.x - lw / 2 }
            val y0 = when { uy > 0.35f || d < 1f -> p.y + gap; uy < -0.35f -> p.y - gap - lh; else -> p.y - lh / 2 }
            val tl = Offset(x0.coerceIn(2f, w - lw - 2f), y0.coerceIn(2f, h - lh - 2f))
            // A dark plate behind the name, so a link line passing under it never cuts through the letters.
            drawRoundRect(plate, Offset(tl.x - 3 * u, tl.y - 1 * u), androidx.compose.ui.geometry.Size(lw + 6 * u, lh + 2 * u),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(4 * u))
            drawText(lay, topLeft = tl)
        }
    }
    }
}
