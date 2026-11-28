package meshsurvey.ui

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
            TextButton(onClick = { clipboard.setText(AnnotatedString(card.text())) }) { Text("Copy result") }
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
    LaunchedEffect(ab.autoRunning, ab.session?.id, version / 20) {
        card = withContext(Dispatchers.Default) {
            val s = engine.store.testSessions().filter { it.role == TestRole.A_SURVEY && it.localNode == engine.radio.info.myNodeNum }
                .maxByOrNull { it.startedMs } ?: return@withContext null
            val names = engine.nodes.value
            val tx = engine.store.testTx(s.id); val rx = engine.store.testRx(s.id)
            // B's logging windows (imported with B's log) decide which direct-only tests count (review MI-05)
            val bWin = engine.store.windows().filter { it.receiverNode == s.peerNode }
            val cmp = if (rx.isNotEmpty() && bWin.isNotEmpty()) meshsurvey.core.abtest.SessionCompare.compare(tx, rx, bWin) else null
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
            var result by remember { mutableStateOf<Pair<ResultCard, List<Triple<Long, Double, Int>>>?>(null) }
            LaunchedEffect(a, b, minutes) {
                while (true) {
                    // A radio that is reconnecting has no node number until it identifies again: skip this pass (no crash).
                    val na = a.radio.info.myNodeNum; val nb = b.radio.info.myNodeNum
                    if (na != null && nb != null) result = withContext(Dispatchers.Default) {
                        val now = a.clock.wallMs()
                        val r = LiveCompare.compare(a.store, a.radioLabel() to na, b.radioLabel() to nb, now - minutes * 60_000L, now)
                        Results.pair(r, "A", "B") to LiveCompare.deltaSeries(r, if (minutes <= 30) 60_000 else 300_000)
                    }
                    delay(5_000)
                }
            }
            result?.let { (card, series) ->
                ResultCardView(card)
                if (series.size >= 2) DeltaChart(series)
                Text("Chart: SNR of A minus B for packets both heard, per ${if (minutes <= 30) "minute" else "5 minutes"}. Above the line: A hears better.",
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
            sessions.sortedBy { it.startedMs }.takeLast(8).map { s ->
                Results.survey(s, store.observations(meshsurvey.core.store.ObsFilter(sessionId = s.id)), store.track(sessionId = s.id)) { n ->
                    names[n]?.longName ?: meshsurvey.core.proto.MeshEnums.nodeId(n)
                }.let { it.copy(title = model.platform.formatTime(s.startedMs) + " · " + it.title) }
            }
        }
    }
    val c = cards
    if (c == null) Text("Summarising…", color = Pal.muted) else c.forEach { ResultCardView(it) }
}
