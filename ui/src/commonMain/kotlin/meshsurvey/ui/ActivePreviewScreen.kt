@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.model.SurveySession
import meshsurvey.core.probe.ActivePreview
import meshsurvey.core.probe.ActiveProfile
import meshsurvey.core.probe.ProbeController
import meshsurvey.core.probe.ProbeKind
import meshsurvey.core.probe.ProbeOutcome
import meshsurvey.core.radio.MeshProtocol
import kotlin.math.cos
import kotlin.math.PI

/**
 * Field Edition "Active preview": what Active would send along a recorded trip or a planned route, and why each held probe was
 * held, worked out on this device with the live rule. Sends nothing. Also shows Active's own decisions from the current run.
 */
@Composable
fun ActivePreviewScreen(model: UiModel) {
    val demo = model.activePreviewDemo
    val probes = model.engine.probes
    val live by probes.state.collectAsState()
    val store = model.engine.store
    val now = model.station.clock.wallMs()
    val radioProto = model.engine.radio.protocol

    var source by remember { mutableStateOf("trip") }           // trip | route
    var trips by remember { mutableStateOf<List<SurveySession>?>(null) }
    var trip by remember { mutableStateOf<SurveySession?>(null) }
    var routeId by remember { mutableStateOf<Long?>(null) }
    var kmh by remember { mutableStateOf(50) }
    var proto by remember { mutableStateOf(radioProto) }
    var pacing by remember { mutableStateOf("mine") }           // mine | LIBERAL | CONSERVATIVE
    var recentH by remember { mutableStateOf(live.smartRecentH) }
    var heard by remember { mutableStateOf(true) }
    var result by remember { mutableStateOf<ActivePreview.Result?>(null) }
    var track by remember { mutableStateOf<List<ActivePreview.Point>>(emptyList()) }
    var covered by remember { mutableStateOf<Set<Pair<Long, Long>>>(emptySet()) }
    var other by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        trips = withContext(Dispatchers.Default) { store.sessions().take(10) }
        if (trip == null) trip = trips?.firstOrNull()
    }
    val routes = if (demo) emptyList() else model.routes()
    if (routeId == null) routeId = routes.firstOrNull()?.id

    fun settings(p: String): ActivePreview.Settings = when (p) {
        "mine" -> ActivePreview.Settings(proto, live.intervalS, live.minDistanceM, live.smartPinging, recentH, live.traceTarget != null, heard)
        else -> ActiveProfile.valueOf(p).let { ActivePreview.Settings(proto, it.intervalS, it.minDistanceM, it.smartPinging, recentH, live.traceTarget != null, heard) }
    }

    LaunchedEffect(demo, source, trip, routeId, kmh, proto, pacing, recentH, heard) {
        busy = true; result = null
        val sim = withContext(Dispatchers.Default) {
            val t: List<ActivePreview.Point>
            val cov: Set<Pair<Long, Long>>
            if (demo) {
                val (r, _) = demoRoutes(45.4215, -75.6972)
                t = ActivePreview.alongRoute(r.first().points.map { it.lat to it.lon }, kmh.toDouble(), now - 3600_000L)
                // pretend the first third of the drive was heard yesterday
                cov = t.take(t.size / 3).map { ActivePreview.square(it.lat, it.lon) }.toSet()
            } else {
                t = when (source) {
                    "route" -> routes.firstOrNull { it.id == routeId }?.let { r ->
                        ActivePreview.alongRoute(r.points.map { it.lat to it.lon }, kmh.toDouble(), now) } ?: emptyList()
                    else -> trip?.let { s -> store.track(sessionId = s.id).sortedBy { it.ms }.map { ActivePreview.Point(it.ms, it.lat, it.lon) } } ?: emptyList()
                }
                val kinds = if (proto == MeshProtocol.MESHCORE) setOf(ProbeKind.MC_PING, ProbeKind.MC_DISCOVER) else setOf(ProbeKind.MT_CHANNEL)
                // the squares the live rule would find covered right now (heard within the window)
                cov = store.probes(sinceMs = now - recentH * 3600_000L, limit = 20_000)
                    .filter { it.outcome == ProbeOutcome.HEARD && it.kind in kinds && it.lat != null && it.lon != null }
                    .map { ActivePreview.square(it.lat!!, it.lon!!) }.toSet()
            }
            val main = ActivePreview.run(settings(pacing), t, cov)
            val alt = if (pacing == "CONSERVATIVE") "LIBERAL" else "CONSERVATIVE"
            val altR = ActivePreview.run(settings(alt), t, cov)
            Triple(t to cov, main, ActiveProfile.valueOf(alt).label to altR.total)
        }
        track = sim.first.first; covered = sim.first.second; result = sim.second; other = sim.third; busy = false
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("11 / " + if (demo) "DEMO · MADE-UP DRIVE" else "WORKED OUT HERE · NOTHING SENT", fontFamily = MonoFamily,
                    fontSize = 12.sp, color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("ACTIVE PREVIEW", style = Condensed, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 2)
            }
            if (demo) GearLamp("SIMULATED", StageInk.tx)
        }
        Text("See what Active would send on a trip before you switch it on, and why it would hold a probe. Uses the same rules " +
            "as Active itself; nothing goes on air.", fontSize = 14.sp)

        if (live.active || live.activeLog.isNotEmpty()) LiveLog(model, live)

        GearPanel("A1", "TRIP") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!demo) {
                    GearPill("A recorded trip", source == "trip") { source = "trip" }
                    GearPill("A planned route", source == "route") { source = "route" }
                }
                OutlinedButton(onClick = { model.activePreviewDemo = !demo }, modifier = Modifier.heightIn(min = 40.dp)) { Text(if (demo) "Close demo" else "Show a demo") }
            }
            if (!demo && source == "trip") {
                val l = trips
                when {
                    l == null -> Text("Reading your trips…", color = Pal.muted, fontSize = 13.sp)
                    l.isEmpty() -> Text("No recorded trips yet. Record a drive, or use a planned route.", fontSize = 13.sp)
                    else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        l.forEach { s -> GearPill(model.platform.formatDateTime(s.startedMs), trip?.id == s.id) { trip = s } }
                    }
                }
            }
            if (demo || source == "route") {
                if (!demo) {
                    if (routes.isEmpty()) Text("No saved routes. Import a GPX or KML file in Tools > Plan > Routes and spots.", fontSize = 13.sp)
                    else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        routes.forEach { r -> GearPill(r.name, routeId == r.id) { routeId = r.id } }
                    }
                }
                Text("Speed", fontSize = 13.sp, color = Pal.muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(5 to "Walk 5 km/h", 15 to "Bike 15", 50 to "Drive 50", 90 to "Highway 90").forEach { (v, l) -> GearPill(l, kmh == v) { kmh = v } }
                }
            }
        }

        GearPanel("A2", "SETTINGS TO TRY", foldedSummary = (if (proto == MeshProtocol.MESHCORE) "MeshCore" else "Meshtastic") + " · " + (when (pacing) { "LIBERAL" -> "Liberal"; "CONSERVATIVE" -> "Conservative"; else -> "my settings (${live.profile.label})" }) + " · a square counts as covered for " + (if (recentH < 168) "$recentH h" else "7 days")) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GearPill("MeshCore", proto == MeshProtocol.MESHCORE) { proto = MeshProtocol.MESHCORE }
                GearPill("Meshtastic", proto == MeshProtocol.MESHTASTIC) { proto = MeshProtocol.MESHTASTIC }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GearPill("My settings (${live.profile.label})", pacing == "mine") { pacing = "mine" }
                GearPill("Liberal", pacing == "LIBERAL") { pacing = "LIBERAL" }
                GearPill("Conservative", pacing == "CONSERVATIVE") { pacing = "CONSERVATIVE" }
            }
            val s = settings(pacing)
            Text("Every ${ProbeController.effectiveIntervalS(proto, s.intervalS)} s" +
                (if (s.minDistanceM > 0) ", after moving ${s.minDistanceM} m" else ", also while stopped") +
                (if (s.smartPinging) ", squares heard in the last ${s.recentH} h held" else ", no square held") + ".", fontSize = 13.sp)
            Text("A square counts as covered for", fontSize = 13.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ProbeController.SMART_RECENT_OPTIONS_H.forEach { h -> GearPill(if (h < 168) "$h h" else "7 days", recentH == h) { recentH = h } }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GearPill("If my pings are heard", heard) { heard = true }
                GearPill("If nothing answers", !heard) { heard = false }
            }
            Text("A heard ping marks its square as covered, so with squares held, a second pass sends less.", fontSize = 12.sp, color = Pal.muted)
            // Applying is the user's own choice; both only ever slow Active down or change how long a square stays covered.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (recentH != live.smartRecentH) OutlinedButton(onClick = { probes.setSmartRecentH(recentH) }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                    Text("Use ${if (recentH < 168) "$recentH h" else "7 days"} for Active")
                }
                if (pacing == "CONSERVATIVE" && live.profile != ActiveProfile.CONSERVATIVE)
                    OutlinedButton(onClick = { probes.setActiveProfile(ActiveProfile.CONSERVATIVE); pacing = "mine" }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                        Text("Switch Active to Conservative")
                    }
            }
            if (recentH < live.smartRecentH) Text("A shorter window lets Active ping squares again sooner, which means more time on air.",
                fontSize = 12.sp, color = Pal.warn)
        }

        val r = result
        when {
            busy && r == null -> Text("Working it out…", color = Pal.muted)
            track.size < 2 -> Text("Pick a trip or a route with at least two positions.", fontSize = 14.sp)
            r != null -> {
                GearPanel("A3", "WHAT ACTIVE WOULD DO") {
                    Text(summary(r, proto, other), style = Condensed, fontSize = 17.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        r.sent.forEach { (k, n) -> GearReadout(k.label, "$n", StageInk.rx, 130.dp) }
                        GearReadout("Held (square)", "${r.deferredTimes}", if (r.deferredTimes > 0) StageInk.tx else Pal.muted, 130.dp)
                        GearReadout("Skipped (distance)", "${r.skippedTimes}", Pal.muted, 150.dp)
                        GearReadout("Per hour", perHour(r), width = 110.dp)
                        GearReadout("Trip", "${fmt(r.distanceM / 1000, 1)} km · ${r.durationMs / 60_000} min", width = 170.dp)
                    }
                    r.stopReason?.let { Text(it + ".", color = Pal.warn, fontSize = 13.sp) }
                    if (proto == MeshProtocol.MESHCORE && r.deferredTimes > 0) Text("While a ping is held, the discovery that would follow it waits " +
                        "too: they take turns, and the turn only moves on when a ping goes out.", fontSize = 12.sp, color = Pal.muted)
                    Text("Assumes the radio stays ready and allowed to send the whole way, and every send goes through. RX only, " +
                        "Stop, or experimental transmit off would stop Active, as always.", fontSize = 12.sp, color = Pal.muted)
                }
                GearPanel("A4", "WHERE · ${ProbeController.SQUARE_M.toInt()} M SQUARES", foldedSummary = "Which squares along the trip get a ping, which are held, and which are already covered.") {
                    SquarePlot(track, r, covered)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("● sent", color = StageInk.rx, fontSize = 12.sp)
                        Text("■ already covered", color = Pal.muted, fontSize = 12.sp)
                        Text("□ held here", color = StageInk.tx, fontSize = 12.sp)
                    }
                    Text("These are the real squares Active uses (about ${ProbeController.SQUARE_M.toInt()} m, separate from the map's " +
                        "grid). Crossing into a new one is what releases a held ping.", fontSize = 12.sp, color = Pal.muted)
                }
                GearPanel("A5", "DECISIONS IN ORDER", right = { Text("${r.events.size}", fontFamily = MonoFamily, color = Pal.muted) }, foldedSummary = "Every send, hold and skip, in the order Active would decide them.") {
                    val t0 = track.first().ms
                    r.events.take(40).forEach { e -> EventRow(e, t0) }
                    if (r.events.size > 40) Text("${r.events.size - 40} more not listed.", fontSize = 12.sp, color = Pal.muted)
                }
            }
        }
    }
}

private fun perHour(r: ActivePreview.Result): String =
    if (r.durationMs < 60_000) "–" else fmt(r.total * 3_600_000.0 / r.durationMs, 0)

private fun summary(r: ActivePreview.Result, proto: MeshProtocol, other: Pair<String, Int>?): String {
    val word = if (r.total == 1) "probe" else "probes"
    val held = if (r.deferredTimes > 0) ", and hold ${r.deferredTimes} time${if (r.deferredTimes == 1) "" else "s"} in covered squares" else ""
    val cmp = other?.let { (name, n) -> " $name would send $n." } ?: ""
    return "About ${r.total} $word on this trip$held.$cmp"
}

@Composable
private fun EventRow(e: ActivePreview.Event, t0: Long) {
    fun clock(ms: Long): String { val s = ((ms - t0) / 1000).coerceAtLeast(0); return "${s / 60}:${(s % 60).toString().padStart(2, '0')}" }
    val color = when (e.type) {
        ActivePreview.Type.SENT -> StageInk.rx
        ActivePreview.Type.DEFERRED -> StageInk.tx
        ActivePreview.Type.STOPPED -> Pal.warn
        else -> Pal.muted
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Text(clock(e.firstMs) + if (e.lastMs - e.firstMs >= 2000) "–" + clock(e.lastMs) else "", fontFamily = MonoFamily,
            fontSize = 12.sp, color = Pal.muted, modifier = Modifier.padding(top = 2.dp))
        Text(if (e.type == ActivePreview.Type.SENT) "Sent ${e.detail}" else e.detail, fontSize = 13.sp, color = color)
    }
}

/** Active's own decisions in the current (or last) run: sends, holds, skips and the stop, each once. Memory only. */
@Composable
private fun LiveLog(model: UiModel, live: meshsurvey.core.probe.ProbeState) {
    GearPanel("A0", if (live.active) "ACTIVE NOW" else "LAST ACTIVE RUN") {
        live.activeNote?.let { Text(it, style = Condensed, fontSize = 16.sp) }
        val list = live.activeLog.takeLast(12).reversed()
        if (list.isEmpty()) Text("Nothing decided yet.", fontSize = 13.sp, color = Pal.muted)
        list.forEach { e ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(model.platform.formatTime(e.firstMs), fontFamily = MonoFamily, fontSize = 12.sp, color = Pal.muted)
                Text((if (e.type == ActivePreview.Type.SENT) "Sent ${e.detail}" else e.detail) +
                    if (e.lastMs - e.firstMs >= 2000) " (for ${(e.lastMs - e.firstMs) / 1000} s)" else "", fontSize = 13.sp)
            }
        }
        Text("Held and skipped probes are their own entries here; they are never counted as failed pings.", fontSize = 12.sp, color = Pal.muted)
    }
}

@Composable
private fun SquarePlot(track: List<ActivePreview.Point>, r: ActivePreview.Result, covered: Set<Pair<Long, Long>>) {
    val rx = StageInk.rx; val tx = StageInk.tx; val grid = Pal.divider; val muted = Pal.muted
    val line = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
    val bg = Pal.overlay.copy(alpha = 0.4f)
    val lat0 = track.first().lat
    val touched = remember(track) { track.map { ActivePreview.square(it.lat, it.lon) }.toSet() }
    val sends = remember(r) { r.events.filter { it.type == ActivePreview.Type.SENT && it.lat != null } }
    Canvas(Modifier.fillMaxWidth().height(260.dp).background(bg, RoundedCornerShape(4.dp))) {
        val kx = cos(lat0 * PI / 180)
        val minLat = track.minOf { it.lat }; val maxLat = track.maxOf { it.lat }
        val minLon = track.minOf { it.lon }; val maxLon = track.maxOf { it.lon }
        val pad = 0.004
        val spanY = (maxLat - minLat + 2 * pad); val spanX = (maxLon - minLon + 2 * pad) * kx
        val sc = minOf(size.width / spanX, size.height / spanY)
        val ox = (size.width - spanX * sc) / 2; val oy = (size.height - spanY * sc) / 2
        fun pt(lat: Double, lon: Double) = Offset((ox + (lon - minLon + pad) * kx * sc).toFloat(), (oy + (maxLat + pad - lat) * sc).toFloat())
        val u = 1.dp.toPx()
        for (sq in touched) {
            val b = ActivePreview.squareBox(sq, lat0)
            val a = pt(b[2], b[1]); val c = pt(b[0], b[3])
            val sz = Size(c.x - a.x, c.y - a.y)
            if (sq in covered) drawRect(muted.copy(alpha = 0.35f), a, sz)
            drawRect(grid, a, sz, style = Stroke(1f))
            if (sq in r.deferredSquares) drawRect(tx, a, sz, style = Stroke(2 * u))
        }
        val path = Path()
        track.forEachIndexed { i, p -> val o = pt(p.lat, p.lon); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
        drawPath(path, line, style = Stroke(2 * u))
        sends.forEach { e -> drawCircle(rx, 3.5f * u, pt(e.lat!!, e.lon!!)) }
    }
}
