package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.analysis.Lab
import meshsurvey.core.analysis.MeasurementGroup
import meshsurvey.core.analysis.ResultCard
import meshsurvey.core.model.SurveySession
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.store.ObsFilter
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lab: analyses of logged data (passive) plus the switch for experimental transmit features. Less tested than the rest of
 * the app; results say what they rest on. Results computed here can be saved together as an HTML report.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LabScreen(model: UiModel) {
    val engine = model.engine
    val store = engine.store
    val scope = rememberCoroutineScope()
    val names = remember(engine) { store.nodeNames() }
    fun name(n: Long) = names[n]?.longName ?: MeshEnums.nodeId(n)
    val cards = remember { mutableStateListOf<ResultCard>() }
    fun keep(c: ResultCard) { cards.removeAll { it.title == c.title }; cards.add(0, c) }
    fun run(block: () -> ResultCard) { scope.launch { keep(withContext(Dispatchers.Default) { block() }) } }
    val sessions = remember(engine) { store.sessions().sortedByDescending { it.startedMs }.take(40) }
    fun label(s: SurveySession) = "${model.platform.formatDateTime(s.startedMs)} · ${s.preset ?: "?"}"

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Lab — experimental", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text("Tools here are newer and less tested. Analyses only read your log (nothing transmits). Each result states what it rests on.",
            fontSize = 12.sp, color = Pal.muted)

        val expTx by model.station.shared.experimentalTx.collectAsState()
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(expTx, { model.station.shared.setExperimentalTx(it) })
                Text("Experimental transmit features: adaptive pings, beacon (and its DM restart), answering DMs as Device B, remote admin. " +
                    "Not yet validated on hardware; off by default. RX-only still blocks all of them.", fontSize = 12.sp)
            }
        }

        Section("1 · Before / after", "Same route or area, before and after a change (antenna, mast, firmware).") {
            var before by remember { mutableStateOf<SurveySession?>(null) }
            var after by remember { mutableStateOf<SurveySession?>(null) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Menu("Before: ${before?.let(::label) ?: "choose"}", sessions.map { s -> label(s) to { before = s } })
                Menu("After: ${after?.let(::label) ?: "choose"}", sessions.map { s -> label(s) to { after = s } })
                val b = before; val a = after
                Button(enabled = b != null && a != null && b != a, onClick = { run {
                    Lab.beforeAfter(MeasurementGroup("before", store.observations(ObsFilter(sessionId = b!!.id)), listOf(b)),
                        MeasurementGroup("after", store.observations(ObsFilter(sessionId = a!!.id)), listOf(a)))
                } }) { Text("Compare") }
            }
        }

        Section("2 · Link margin & preset advisor", "How far each direct link is above the decode limit, and which faster presets would likely still work.") {
            val radio by engine.radioStatus.collectAsState()
            val preset = radio.info.preset
            Button(enabled = preset != null, onClick = { run {
                val now = engine.clock.wallMs()
                val obs = store.observations(ObsFilter(fromMs = now - 7 * 86_400_000L, receiverNode = radio.info.myNodeNum))
                Lab.advisorCard(Lab.advisor(obs, preset!!), preset, ::name)
            } }) { Text(if (preset == null) "Connect a radio first" else "Analyse the last 7 days on $preset") }
        }

        Section("3 · Experiment (A / B / A)", "One radio, alternate between two set-ups (e.g. antennas). Mark each run; the result gives a 95 % range.") {
            val segs = model.labSegments
            val now = engine.clock.wallMs()
            val open = segs.lastOrNull()?.takeIf { it.toMs == Long.MAX_VALUE }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("A", "B").forEach { l ->
                    OutlinedButton(onClick = {
                        // the time of the click, not of the last redraw (review GUI-03); the open run is re-read too
                        val t = engine.clock.wallMs()
                        segs.lastOrNull()?.takeIf { it.toMs == Long.MAX_VALUE }?.let { segs[segs.lastIndex] = it.copy(toMs = t) }
                        segs.add(Lab.Segment(l, t, Long.MAX_VALUE))
                    }) { Text(if (open?.label == l) "Running $l" else "Start $l") }
                }
                OutlinedButton(enabled = open != null, onClick = {
                    segs.lastOrNull()?.takeIf { it.toMs == Long.MAX_VALUE }?.let { segs[segs.lastIndex] = it.copy(toMs = engine.clock.wallMs()) } }) { Text("Stop") }
                Button(enabled = segs.size >= 2, onClick = {
                    val node = engine.radio.info.myNodeNum
                    val list = segs.map { if (it.toMs == Long.MAX_VALUE) it.copy(toMs = engine.clock.wallMs()) else it }
                    run { Lab.experiment(store.observations(ObsFilter(fromMs = list.first().fromMs, receiverNode = node)), store.sessions(), list) }
                }) { Text("Result") }
                OutlinedButton(onClick = { segs.clear() }) { Text("Clear") }
            }
            if (segs.isNotEmpty()) Text(segs.joinToString(" → ") { s -> s.label + " " + model.platform.formatTime(s.fromMs) }, fontSize = 12.sp, color = Pal.muted)
        }

        Section("4 · Antenna pattern", "How a fixed node is heard around it (walk or drive a circle around it). 30° sectors, distance-corrected.") {
            val nodes by engine.nodes.collectAsState()
            val located = nodes.values.filter { it.lat != null && it.lon != null }
            var node by remember { mutableStateOf<Long?>(null) }
            var sectors by remember { mutableStateOf<List<Lab.Sector>>(emptyList()) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Menu(node?.let(::name) ?: "Choose a node with a position", located.map { n -> (n.longName ?: MeshEnums.nodeId(n.num)) to { node = n.num } })
                Button(enabled = node != null, onClick = {
                    val n = located.first { it.num == node }
                    scope.launch { sectors = withContext(Dispatchers.Default) {
                        Lab.antennaPattern(store.observations(ObsFilter(fromNodes = setOf(n.num))), n.num, n.lat!!, n.lon!!) } }
                }) { Text("Plot") }
            }
            if (sectors.any { it.n > 0 }) PolarPlot(sectors)
        }

        Section("5 · Site scout", "Compare candidate sites: stand at each for 3+ minutes while logging; ranked by nodes heard, then signal.") {
            Button(onClick = { run {
                val now = engine.clock.wallMs(); val from = now - 7 * 86_400_000L
                Lab.scoutCard(Lab.scoutStops(store.track(from, now), store.observations(ObsFilter(fromMs = from, receiverNode = engine.radio.info.myNodeNum)))) { s ->
                    "${model.platform.formatDateTime(s.fromMs)} (${coord(s.lat)}, ${coord(s.lon)})" }
            } }) { Text("Rank stops of the last 7 days") }
        }

        Section("6 · Mesh doctor", "Passive checks on what this radio heard: chatty nodes, large hop limits, frequent positions.") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 24).forEach { h -> OutlinedButton(onClick = { run {
                    val now = engine.clock.wallMs()
                    Lab.doctor(store.observations(ObsFilter(fromMs = now - h * 3_600_000L, receiverNode = engine.radio.info.myNodeNum)), h.toDouble(), ::name)
                } }) { Text("Last $h h") } }
            }
        }

        Section("7 · Compare by firmware, protocol, preset or receiver", "Groups your sessions and compares two groups at the same places and senders.") {
            var by by remember { mutableStateOf(Lab.GroupBy.FIRMWARE) }
            var a by remember { mutableStateOf<String?>(null) }
            var b by remember { mutableStateOf<String?>(null) }
            val keys = remember(by) { store.sessions().mapNotNull { Lab.groupKey(it, by) }.distinct().sorted() }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Lab.GroupBy.entries.forEach { g -> FilterChip(by == g, { by = g; a = null; b = null }, { Text(g.label) }) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Menu("1: ${a ?: "choose"}", keys.map { k -> k to { a = k } })
                Menu("2: ${b ?: "choose"}", keys.map { k -> k to { b = k } })
                Button(enabled = a != null && b != null && a != b, onClick = { run {
                    val gs = Lab.groups(store.sessions(), store.observations(ObsFilter()), by)
                    Lab.beforeAfter(gs.getValue(a!!), gs.getValue(b!!)).let { it.copy(title = "${by.label}: ${a} vs ${b}") }
                } }) { Text("Compare") }
            }
        }

        Section("8 · Report", "Saves the results below as one HTML page to share (no scripts, works offline).") {
            Button(enabled = cards.isNotEmpty(), onClick = {
                val html = Lab.reportHtml("MeshSurvey report", model.platform.formatDateTime(engine.clock.wallMs()), engine.appVersion, cards.toList())
                model.platform.saveText("meshsurvey-report.html", "text/html", html) { p -> if (p != null) keep(ResultCard("Report", "Saved $p", meshsurvey.core.analysis.Verdict.GOOD, emptyList())) }
            }) { Text("Save report (${cards.size} results)") }
        }

        cards.forEach { ResultCardView(it) }
    }
}

@Composable
private fun Section(title: String, info: String, content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text(if (open) "▾" else "▸", color = MaterialTheme.colorScheme.primary)
            }
            if (open) { Text(info, fontSize = 12.sp, color = Pal.muted); content() }
        }
    }
}

/** 12 sectors, north up; radius = distance-corrected median SNR (−25…+15 dB at 1 km). */
@Composable
private fun PolarPlot(sectors: List<Lab.Sector>) {
    val ring = Pal.muted; val fill = Pal.ok
    Canvas(Modifier.widthIn(max = 280.dp).fillMaxWidth().aspectRatio(1f)) {
        val r = size.minDimension / 2 * 0.92f
        listOf(0.33f, 0.66f, 1f).forEach { drawCircle(ring, r * it, center, style = Stroke(1f)) }
        sectors.forEach { s ->
            val v = s.normalizedDb ?: return@forEach
            val k = ((v + 25) / 40).toFloat().coerceIn(0.05f, 1f)
            val mid = (s.fromDeg + 15) * PI / 180
            val p = Offset(center.x + (sin(mid) * r * k).toFloat(), center.y - (cos(mid) * r * k).toFloat())
            drawLine(fill, center, p, strokeWidth = 10f)
            drawCircle(fill, 5f, p)
        }
    }
    Text("North is up. Longer bars: stronger (distance-corrected). Sectors without bars had no direct receptions.", fontSize = 11.sp, color = Pal.muted)
}

private fun coord(v: Double): String = ((v * 10_000).toLong() / 10_000.0).toString()
