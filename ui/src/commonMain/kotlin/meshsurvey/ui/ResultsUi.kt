package meshsurvey.ui

import androidx.compose.ui.text.drawText
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import meshsurvey.core.abtest.AdaptiveKind
import meshsurvey.core.analysis.LiveCompare
import meshsurvey.core.analysis.Results
import meshsurvey.core.analysis.ResultCard
import meshsurvey.core.analysis.Verdict
import meshsurvey.core.model.TestRole
import meshsurvey.core.radio.RadioState
import kotlin.math.abs

private fun verdictColor(v: Verdict) = when (v) {
    Verdict.GOOD -> ChipColors.good
    Verdict.MIXED -> ChipColors.busy
    Verdict.POOR -> ChipColors.bad
    Verdict.SAME, Verdict.INCONCLUSIVE -> ChipColors.idle
}

/** A result: verdict badge, headline, the numbers with their denominators, caveats, and a copy button. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ResultCardView(card: ResultCard, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboardManager.current
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(card.title.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Pal.muted, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val bg = verdictColor(card.verdict)
                Text(card.verdict.label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = readableOn(bg),
                    modifier = Modifier.background(bg, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
            }
            Text(card.headline, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            card.facts.forEach { (k, v) ->
                Row {
                    Text(k, fontSize = 12.sp, color = Pal.muted, modifier = Modifier.widthIn(min = 110.dp, max = 160.dp).padding(end = 8.dp))
                    Text(v, fontSize = 12.sp, modifier = Modifier.weight(1f))
                }
            }
            card.caveats.forEach { Text("• $it", fontSize = 11.sp, color = Pal.muted) }
            val platform = LocalPlatform.current
            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
            var saved by remember { mutableStateOf<String?>(null) }
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { clipboard.setText(AnnotatedString(card.text())) }) { Text("Copy result") }
                // a picture of this card to share (no map, no position: only what the card shows)
                if (platform != null) TextButton(onClick = {
                    val png = encodePng(renderCardPng(measurer, card))
                    if (png == null) saved = "Could not draw the card"
                    else platform.saveBytes("meshsurvey-result.png", "image/png", png) { p -> saved = p?.let { "Saved $it" } ?: "Not saved" }
                }) { Text("Save as image") }
            }
            saved?.let { Text(it, fontSize = 11.sp, color = Pal.muted) }
        }
    }
}

/** Result of the most recent A/B test session sent from this radio (shown once it has ended). */
@Composable
fun LastTestResult(model: UiModel) {
    val engine = model.engine
    val ab by engine.abState.collectAsState()
    val version by engine.dataVersion.collectAsState()
    var card by remember { mutableStateOf<ResultCard?>(null) }
    LaunchedEffect(engine, ab.autoRunning, ab.session?.id, version / 20, model.bundleImportVersion) {
        card = withContext(Dispatchers.Default) {
            val s = engine.store.testSessions().filter { it.role == TestRole.A_SURVEY && it.localNode == engine.radio.info.myNodeNum }
                .maxByOrNull { it.startedMs } ?: return@withContext null
            val names = engine.nodes.value
            val tx = engine.store.testTx(s.id); val rx = engine.store.testRx(s.id)
            // B's evidence, found from B's radio (its logging windows and reference sessions), decides which direct-only tests count (MET-01)
            val cmp = meshsurvey.core.abtest.SessionCompare.forTests(engine.store, tx, engine.ab.config.ackTimeoutS * 1000L)
            Results.test(s, tx, rx, names[s.peerNode]?.longName ?: meshsurvey.core.proto.MeshEnums.nodeId(s.peerNode), cmp)
        }
    }
    card?.let { ResultCardView(it) }
}

/**
 * Two radios side by side: packets both heard, the SNR difference over time, and a verdict. Needs two radios connected to
 * this app (Setup → connect a second radio); best with both in the same place, swapping antennas between runs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SideBySideCard(model: UiModel) {
    val receivers by model.station.receivers.collectAsState()
    // observe every radio's status, so the card follows radios connecting, reconnecting and dropping
    val states = receivers.map { it.radioStatus.collectAsState().value }
    val live = receivers.filterIndexed { i, e -> states[i].state == RadioState.READY && e.radio.info.myNodeNum != null }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Side by side (two radios)", fontWeight = FontWeight.Bold)
            if (live.size < 2) {
                Text("Connect a second radio (Setup → Radio → connect another) to compare them live: which one hears better, by how many dB, " +
                    "and which packets only one of them heard. Put both in the same place; then swap antennas and repeat.", fontSize = 12.sp, color = Pal.muted)
                return@Column
            }
            var ai by remember { mutableStateOf(0) }
            var bi by remember { mutableStateOf(1) }
            var minutes by remember { mutableStateOf(30) }
            val a = live.getOrNull(ai) ?: live[0]
            val b = live.getOrNull(bi)?.takeIf { it !== a } ?: live.first { it !== a }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Menu("A: ${a.radioLabel()}", live.mapIndexed { i, e -> e.radioLabel() to { ai = i } })
                Menu("B: ${b.radioLabel()}", live.mapIndexed { i, e -> e.radioLabel() to { bi = i } })
                listOf(10, 30, 120).forEach { m -> FilterChip(minutes == m, { minutes = m }, { Text(if (m < 60) "$m min" else "${m / 60} h") }) }
            }
            // Both radios are logged with this device's one position, which shows nothing about the distance between them:
            // an equipment verdict needs the user's confirmation for this pair (MET-09); it resets when the pair changes.
            var together by remember(a, b) { mutableStateOf(false) }
            FilterChip(together, { together = !together }, { Text("Radios are side by side (within about 10 m)") })
            var result by remember { mutableStateOf<Pair<ResultCard, List<Triple<Long, Double, Int>>>?>(null) }
            LaunchedEffect(a, b, minutes, together) {
                while (true) {
                    // A radio that is reconnecting has no node number until it identifies again: skip this pass (no crash).
                    val na = a.radio.info.myNodeNum; val nb = b.radio.info.myNodeNum
                    if (na != null && nb != null) result = withContext(Dispatchers.Default) {
                        val now = a.clock.wallMs()
                        val r = LiveCompare.compare(a.store, a.radioLabel() to na, b.radioLabel() to nb, now - minutes * 60_000L, now)
                        Results.pair(r, "A", "B", confirmedTogether = together) to LiveCompare.deltaSeries(r, if (minutes <= 30) 60_000 else 300_000)
                    }
                    delay(5_000)
                }
            }
            result?.let { (card, series) ->
                ResultCardView(card)
                if (series.size >= 2) DeltaChart(series)
                Text("Chart: SNR of A minus B for packets both heard directly (not through a relay), per ${if (minutes <= 30) "minute" else "5 minutes"}. Above the line: A hears better.",
                    fontSize = 11.sp, color = Pal.muted)
            } ?: Text("Comparing…", color = Pal.muted)
        }
    }
}

@Composable
private fun DeltaChart(series: List<Triple<Long, Double, Int>>) {
    val line = Pal.muted
    val good = Pal.ok
    val bad = Pal.warn
    val span = maxOf(3.0, series.maxOf { abs(it.second) })
    Canvas(Modifier.fillMaxWidth().height(90.dp)) {
        val mid = size.height / 2
        drawLine(line, Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1f)
        val t0 = series.first().first; val t1 = maxOf(series.last().first, t0 + 1)
        fun x(t: Long) = ((t - t0).toFloat() / (t1 - t0)) * size.width
        fun y(v: Double) = (mid - (v / span) * (size.height / 2 - 4)).toFloat()
        series.zipWithNext().forEach { (p, q) -> drawLine(if ((p.second + q.second) >= 0) good else bad, Offset(x(p.first), y(p.second)), Offset(x(q.first), y(q.second)), strokeWidth = 3f) }
        series.forEach { drawCircle(if (it.second >= 0) good else bad, 3.5f, Offset(x(it.first), y(it.second))) }
    }
}

/**
 * "What do you want to know?" — picks a test and sets it up, then points to where its result will appear.
 * Nothing transmits from here: every choice only opens and prepares the right controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TestWizard(model: UiModel, onPick: (String) -> Unit) {
    var picked by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val options = listOf(
                "radios" to "Which radio or antenna is better",
                "coverage" to "Where my node reaches",
                "link" to "Does my message get through to one node",
                "prediction" to "Does reality match my coverage prediction",
                "listen" to "What's around me (no transmitting)",
            )
            // compact: one line until opened; a picked question replaces the list
            Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(options.firstOrNull { it.first == picked }?.second ?: "Guided test: what do you want to know?", fontWeight = FontWeight.Bold,
                    fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text(if (open) "▾" else if (picked == null) "▸" else "change", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            }
            if (open) options.forEach { (k, label) ->
                Text("›  $label", fontSize = 14.sp, color = if (picked == k) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth().clickable { picked = k; open = false; onPick(k) }.padding(vertical = 6.dp, horizontal = 4.dp))
            }
            val steps: List<String>? = when (picked) {
                "radios" -> listOf("Connect both radios (Setup → Radio, then connect another).", "Put them side by side, same preset.",
                    "Watch Side by side below for 10–30 min (no transmitting needed: it compares what both hear).",
                    "Swap the antennas and repeat: if the winner changes, it's the antenna; if not, the radio.")
                "coverage" -> listOf("At home: run MeshSurvey on the fixed node, Device A → Beacon (fixed node), target = your mobile radio.",
                    "In the car: Device B → start a reference session (or just log: beacon pings are received like any packet).",
                    "Or the other way round: the car pings home with Adaptive (moving) — a ping on every new square, backing off when parked.",
                    "Afterwards: History → that day → the map shows where pings arrived; Sessions shows the result card.")
                "link" -> listOf("Device A → choose the target node and confirm participation.", "Send a few single tests, or a timed session.",
                    "The result card below shows the delivery rate with its denominator; 'no ACK' is unknown, not lost.")
                "prediction" -> listOf("Make a prediction for your node in Meshtastic Site Planner and export it as GeoJSON.",
                    "Map → Prediction… → import it and choose your node as transmitter.", "Drive or walk the area while logging; the map shows agree / stronger / weaker per square.")
                "listen" -> listOf("Just keep the radio connected and move around: everything heard is logged and mapped.",
                    "History → the day's Sessions shows a result card for each session.")
                else -> null
            }
            if (!open) steps?.forEachIndexed { i, s -> Text("${i + 1}. $s", fontSize = 13.sp) }
            when (picked) {
                "prediction" -> Button(onClick = { model.openPrediction = true; model.tabRequest = Tab.MAP }) { Text("Open the prediction import") }
                "listen" -> OutlinedButton(onClick = { model.tabRequest = Tab.MAP }) { Text("Go to the map") }
                else -> {}
            }
        }
    }
}

/** Chosen in the wizard: which kind of automated session the Device A controls should show first. */
fun wizardKind(pick: String): AdaptiveKind? = when (pick) { "coverage" -> AdaptiveKind.MOBILE; else -> null }


/** Result cards for logging sessions (History → day → Sessions). */
@Composable
fun SessionResults(model: UiModel, sessions: List<meshsurvey.core.model.SurveySession>) {
    val store = model.engine.store
    var cards by remember(sessions) { mutableStateOf<List<ResultCard>?>(null) }
    LaunchedEffect(sessions) {
        cards = withContext(Dispatchers.Default) {
            val names = store.nodeNames()
            // advertised Meshtastic node positions, for "farthest heard directly"
            val pos = store.knownNodes().filter { it.nodeId.startsWith("!") && it.lat != null && it.lon != null }
                .mapNotNull { k -> k.nodeId.removePrefix("!").toLongOrNull(16)?.let { it to (k.lat!! to k.lon!!) } }.toMap()
            sessions.sortedBy { it.startedMs }.takeLast(8).map { s ->
                Results.survey(s, store.observations(meshsurvey.core.store.ObsFilter(sessionId = s.id)), store.track(sessionId = s.id),
                    { n -> names[n]?.longName ?: meshsurvey.core.proto.MeshEnums.nodeId(n) }, { n -> pos[n] }).let { it.copy(title = model.platform.formatTime(s.startedMs) + " · " + it.title) }
            }
        }
    }
    val c = cards
    if (c == null) Text("Summarising…", color = Pal.muted) else c.forEach { ResultCardView(it) }
}

/** The platform, for widgets deep in the tree (result cards' "Save as image"). Null in contexts without one. */
val LocalPlatform = androidx.compose.runtime.staticCompositionLocalOf<PlatformServices?> { null }

/** 1080-wide picture of a result card, for sharing. Only the card's own text: no map, no position. */
fun renderCardPng(m: androidx.compose.ui.text.TextMeasurer, card: ResultCard): androidx.compose.ui.graphics.ImageBitmap {
    val w = 1080f; val pad = 56f
    val fg = androidx.compose.ui.graphics.Color(0xFFECE6DA); val muted = androidx.compose.ui.graphics.Color(0xFF9A948A)
    val tan = androidx.compose.ui.graphics.Color(0xFFD4B483)
    fun style(size: Int, c: androidx.compose.ui.graphics.Color, bold: Boolean = false) =
        androidx.compose.ui.text.TextStyle(color = c, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
    val c = androidx.compose.ui.unit.Constraints(maxWidth = (w - 2 * pad).toInt())
    val keyW = 330
    val blocks = buildList {
        add(m.measure(card.title.uppercase() + "  ·  " + card.verdict.label, style(26, tan, true), constraints = c))
        add(m.measure(card.headline, style(40, fg, true), constraints = c))
        card.facts.forEach { (k, v) ->
            add(m.measure(k, style(26, muted), constraints = androidx.compose.ui.unit.Constraints(maxWidth = keyW - 20)))
            add(m.measure(v, style(26, fg), constraints = androidx.compose.ui.unit.Constraints(maxWidth = (w - 2 * pad - keyW).toInt())))
        }
        card.caveats.forEach { add(m.measure("• $it", style(22, muted), constraints = c)) }
        add(m.measure("MeshSurvey", style(22, tan, true), constraints = c))
    }
    // layout: title, headline, then key/value rows side by side, caveats, footer
    var h = pad
    h += blocks[0].size.height + 18; h += blocks[1].size.height + 28
    var i = 2
    repeat(card.facts.size) { h += maxOf(blocks[i].size.height, blocks[i + 1].size.height) + 14; i += 2 }
    h += 14; repeat(card.caveats.size) { h += blocks[i].size.height + 8; i++ }
    h += 24 + blocks[i].size.height + pad
    val img = androidx.compose.ui.graphics.ImageBitmap(w.toInt(), h.toInt())
    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(androidx.compose.ui.unit.Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr,
        androidx.compose.ui.graphics.Canvas(img), androidx.compose.ui.geometry.Size(w, h.toFloat())) {
        drawRect(androidx.compose.ui.graphics.Color(0xFF15181C))
        drawRect(tan, size = androidx.compose.ui.geometry.Size(w, 8f))
        var y = pad
        fun put(t: androidx.compose.ui.text.TextLayoutResult, x: Float) = drawText(t, topLeft = androidx.compose.ui.geometry.Offset(x, y))
        put(blocks[0], pad); y += blocks[0].size.height + 18
        put(blocks[1], pad); y += blocks[1].size.height + 28
        var j = 2
        repeat(card.facts.size) {
            put(blocks[j], pad); put(blocks[j + 1], pad + keyW)
            y += maxOf(blocks[j].size.height, blocks[j + 1].size.height) + 14; j += 2
        }
        y += 14
        repeat(card.caveats.size) { put(blocks[j], pad); y += blocks[j].size.height + 8; j++ }
        y += 24; put(blocks[j], pad)
    }
    return img
}
