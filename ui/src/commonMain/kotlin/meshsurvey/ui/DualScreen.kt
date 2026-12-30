package meshsurvey.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.analysis.CheckState
import meshsurvey.core.analysis.DualLeader
import meshsurvey.core.analysis.DualPairing
import meshsurvey.core.analysis.DualRunGuard
import meshsurvey.core.analysis.DualQuality
import meshsurvey.core.analysis.DualScore
import meshsurvey.core.analysis.DualScoring
import meshsurvey.core.analysis.DualSetup
import meshsurvey.core.analysis.LinkQuality
import meshsurvey.core.analysis.LiveCompare
import meshsurvey.core.analysis.PairClass
import meshsurvey.core.analysis.Results
import meshsurvey.core.engine.LinkHealth
import meshsurvey.core.engine.SurveyEngine
import androidx.compose.foundation.layout.heightIn
import meshsurvey.core.radio.RadioState

/** Fixed colours that read on both themes and stay distinct for most colour-blind viewers. */
object DualColors {
    val a = Color(0xFF4E9AF1)
    val b = Color(0xFFE0559A)
    val rx = Color(0xFF3CC47C)
    val tx = Color(0xFFFFB020)
    /** A and B as text: the bright fills above are kept in the dark theme; on light panels they fell below 4.5:1
     *  (review GUI-12), so the light theme uses deeper shades of the same blue and pink (about 6.5:1 on white). */
    val textA: Color @androidx.compose.runtime.Composable get() = if (Pal.dark) a else Color(0xFF1A5FB4)
    val textB: Color @androidx.compose.runtime.Composable get() = if (Pal.dark) b else Color(0xFFAD1457)
}

/** A comparison run: the two radios, when it started and each link's trouble count at that moment. */
class DualRun(val a: SurveyEngine, val b: SurveyEngine, val startMs: Long, val baseA: LinkHealth, val baseB: LinkHealth) {
    /**
     * The user confirmed for this run that the two radios are side by side. Both radios are logged with this device's one
     * position, which shows nothing about the distance between them, so no leader is named without this (MET-09).
     * A new run starts unconfirmed.
     */
    val together = mutableStateOf(false)
    /** Set by Stop: the run's result is frozen at this time (and the links' trouble counts at that moment). */
    val stoppedMs = mutableStateOf<Long?>(null)
    var stopHealthA: LinkHealth? = null; private set
    var stopHealthB: LinkHealth? = null; private set
    val stopped: Boolean get() = stoppedMs.value != null
    /** Packets this run has counted so far (heard by both, only A, only B): above zero, replacing it asks first. */
    val heard = mutableStateOf(0)
    /** End of the run: its stop time, or now while it runs. */
    fun endMs(): Long = stoppedMs.value ?: a.clock.wallMs()
    fun stop() {
        if (stopped) return
        stopHealthA = a.linkHealth.value; stopHealthB = b.linkHealth.value
        stoppedMs.value = a.clock.wallMs()
    }
}

/** Protocol key of a radio for Dual pairing: radios are only compared with radios of the same protocol. */
fun SurveyEngine.dualProtocol(): String = radio.info.protocol.tag

/**
 * Stop (Dual page and top bar): freezes the given comparison runs and stops what this app transmits on its own, like STOP
 * NOW. [pair] limits the transmit stop to one pair's two radios (the Dual section's button); null stops it on every radio.
 */
fun stopDualAndTransmissions(model: UiModel, runs: Collection<DualRun>, pair: DualRun? = null) {
    runs.forEach { it.stop() }
    if (pair != null) model.station.stopPair(pair.a, pair.b) else model.station.stopAllTransmissions()
}

/** Is anything running that Stop can stop: a live Dual run, or something this app transmits on its own? */
@Composable
fun stoppableRunning(model: UiModel): Boolean {
    val receivers by model.station.receivers.collectAsState()
    // One keyed group per radio: the radio list changes while radios connect, and unkeyed collectAsState calls in a loop
    // would then read another radio's (or another flow's) remembered state (0.1.136 crash: RadioStatus cast to AbState).
    var sending = false
    receivers.forEach { e ->
        androidx.compose.runtime.key(e) { if (engineSending(e)) sending = true }   // the same rule as every status display
    }
    return dualRunLive(model) || sending
}

/** A Dual comparison is counting: not stopped, and both of its radios are live (a run whose radio dropped out waits). */
@Composable
fun dualRunLive(model: UiModel): Boolean {
    val receivers by model.station.receivers.collectAsState()
    val ready = ArrayList<SurveyEngine>()
    receivers.forEach { e -> androidx.compose.runtime.key(e) { if (e.radioStatus.collectAsState().value.state == RadioState.READY) ready += e } }
    return model.dualRuns.values.any { !it.stopped && it.a in ready && it.b in ready }
}

/** Large, red Stop for the Dual page and the top bar. */
@Composable
fun StopButton(label: String, modifier: Modifier = Modifier, compact: Boolean = false, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = modifier,
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F), contentColor = Color.White),
        contentPadding = if (compact) androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp)
            else androidx.compose.material3.ButtonDefaults.ContentPadding) {
        if (Field.on) FieldIcon("stop", Modifier.padding(end = 6.dp), size = if (compact) 16.dp else 20.dp, tint = Color.White)
        Text(if (Field.on) label else "■ $label", fontWeight = FontWeight.Bold, fontSize = if (compact) 13.sp else 16.sp)
    }
}

private class DualView(val score: DualScore, val quality: LinkQuality, val healthA: LinkHealth, val healthB: LinkHealth,
                       val card: meshsurvey.core.analysis.ResultCard, val result: meshsurvey.core.analysis.PairResult? = null)

/**
 * Two (or more) radios side by side, game style: +1 to a radio for each packet only it heard, −1 to the other. Packets
 * heard while the other radio's link was down or silent are left out. Meant for antenna and radio comparisons.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DualScreen(model: UiModel) {
    val receivers by model.station.receivers.collectAsState()
    val live = ArrayList<SurveyEngine>()
    receivers.forEach { e -> androidx.compose.runtime.key(e) {     // keyed: the radio list changes while radios connect
        if (e.radioStatus.collectAsState().value.state == RadioState.READY && e.radio.info.myNodeNum != null) live += e
    } }
    val phone = LocalUiVariant.current == UiVariant.ANDROID
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(if (phone) Dimens.gutter else 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        meshsurvey.ui.review.ReviewBanner(model) { model.tabRequest = Tab.MAP }
        val demoOn = meshsurvey.core.toolkit.BuildVariant.fieldEdition && model.compareDemo && live.size < 2
        // Astra's phone layout (frames 25–27): the app shell draws the page title, so the screen draws none
        val axPhone = phone && Ax.on
        if (phone && !demoOn && !axPhone) Text("Compare radios", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
        if (demoOn && axPhone) { AxCompareDemo(model); return@Column }
        if (live.size < 2 && axPhone) { AxCompareWaiting(model, live.size); return@Column }
        if (demoOn) {
            // the demo console carries its own title; keep the way out to one short line above it
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Demo: two made-up radios, A on the better antenna. Nothing is sent, received or saved.",
                    fontSize = if (phone) 13.sp else 12.sp, color = Pal.warn, modifier = Modifier.weight(1f))
                TextButton(onClick = { model.compareDemo = false }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Close demo") }
            }
            CompareDemoConsole(openA = model.compareDetailsOpen)
            return@Column
        }
        if (live.size < 2) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(if (phone) Dimens.gutter else 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (live.isEmpty()) "No radio connected" else "One radio connected", fontWeight = FontWeight.Bold)
                    Text("Compare needs two radios of the same kind (two Meshtastic or two MeshCore) connected at once, to compare radios or " +
                        "antennas live." + if (phone) "" else " This tab appears on its own while two radios are connected.",
                        fontSize = if (phone) 14.sp else 12.sp, color = Pal.muted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = { model.connectRequest = true; model.tabRequest = Tab.SETUP },
                            modifier = Modifier.heightIn(min = Dimens.touch)) { Text(if (live.isEmpty()) "Connect a radio" else "Connect another radio") }
                        if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) OutlinedButton(onClick = { model.compareDemo = !model.compareDemo },
                            modifier = Modifier.heightIn(min = Dimens.touch)) { Text(if (model.compareDemo) "Close the demo" else "Watch a demo comparison") }
                    }
                }
            }
            return@Column
        }
        if (arenaOffered(model, live.size)) ArenaSection(model, live)
        // One section per protocol: packets cannot match across protocols, so only same-protocol radios are paired. Each
        // pair keeps its own run; a radio of the other protocol connecting or dropping out never restarts it.
        val sections = DualPairing.sections(live, { it.dualProtocol() }, model.dualRuns.mapValues { (_, r) -> r.a to r.b })
        val complete = sections.filter { it.complete }
        sections.filter { !it.complete }.forEach { s ->
            val e = s.members.single()
            Text("${e.radioLabel()} (${e.radio.info.protocol.label}) has no partner: connect a second ${e.radio.info.protocol.label} radio to compare it. " +
                "Radios of different protocols cannot be compared, because they never hear the same packets.", fontSize = 12.sp, color = Pal.warn)
        }
        complete.forEach { s ->
            if (complete.size > 1) Text("${s.a!!.radio.info.protocol.label}: A vs B", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            androidx.compose.runtime.key(s.protocol) { DualPairSection(model, s.protocol, s.members, s.a!!, s.b!!) }
        }
    }
}

/** One protocol pair: its own run, score, A/B pickers, New run and Stop. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DualPairSection(model: UiModel, protocol: String, members: List<SurveyEngine>, a: SurveyEngine, b: SurveyEngine) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // the run follows the chosen pair; a new pair (or "New run") starts the score from zero
        fun newRun(x: SurveyEngine, y: SurveyEngine) {
            model.dualRuns[protocol] = DualRun(x, y, x.clock.wallMs(), x.linkHealth.value, y.linkHealth.value)
        }
        // A run that has counted packets is never thrown away by accident (DualRunGuard): a replacement waits for a yes here.
        var confirm by remember { mutableStateOf<Pair<SurveyEngine, SurveyEngine>?>(null) }
        val run0 = model.dualRuns[protocol]
        val auto = DualRunGuard.onPairingChanged(run0?.let { it.a to it.b }, a, b, run0?.heard?.value ?: 0)
        if (auto == DualRunGuard.Action.START) LaunchedEffect(a, b) { newRun(a, b) }
        if (auto == DualRunGuard.Action.PAUSE && run0 != null) {
            // One of the run's radios dropped out and another radio is there: keep the run (it carries on if the radio comes
            // back) instead of silently starting over with the other radio.
            val missing = listOf(run0.a, run0.b).filter { it !in members }.joinToString { it.radioLabel() }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${run0.a.radioLabel()} vs ${run0.b.radioLabel()} is paused", fontWeight = FontWeight.Bold)
                    Text("$missing is not connected. The comparison (${run0.heard.value} packets so far) carries on if it comes back.",
                        fontSize = 13.sp)
                    OutlinedButton(onClick = { newRun(a, b) }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                        Text("Start a new run: ${a.radioLabel()} vs ${b.radioLabel()}")
                    }
                }
            }
            return@Column
        }
        val run = model.dualRuns[protocol]?.takeIf { it.a === a && it.b === b } ?: return@Column
        val stopped = run.stoppedMs.value
        fun pick(x: SurveyEngine, y: SurveyEngine) = when (DualRunGuard.onPick(run.a to run.b, x, y, run.heard.value)) {
            DualRunGuard.Action.START -> newRun(x, y)
            DualRunGuard.Action.CONFIRM -> confirm = x to y
            else -> {}                                       // the radio already chosen: nothing changes
        }
        confirm?.let { (x, y) ->
            androidx.compose.material3.AlertDialog(onDismissRequest = { confirm = null },
                title = { Text("Replace this comparison?") },
                text = { Text("${run.a.radioLabel()} vs ${run.b.radioLabel()} has counted ${run.heard.value} packets. A new run" +
                    (if (x === run.a && y === run.b) "" else " (${x.radioLabel()} vs ${y.radioLabel()})") +
                    " starts from zero; export this one first if you want to keep it.") },
                confirmButton = { TextButton(onClick = { confirm = null; newRun(x, y) }) { Text("Start new run") } },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text("Keep current run") } })
        }

        val together = run.together.value
        var view by remember(run) { mutableStateOf<DualView?>(null) }
        LaunchedEffect(run, together, stopped) {
            while (true) {
                val na = a.radio.info.myNodeNum; val nb = b.radio.info.myNodeNum
                if (na != null && nb != null) {
                    val now = stopped ?: a.clock.wallMs()        // a stopped run is scored up to its stop time only
                    val openA = a.openWindow(now); val openB = b.openWindow(now)
                    val ha = (run.stopHealthA ?: a.linkHealth.value) - run.baseA; val hb = (run.stopHealthB ?: b.linkHealth.value) - run.baseB
                    view = withContext(Dispatchers.Default) {
                        val r = LiveCompare.compare(a.store, a.radioLabel() to na, b.radioLabel() to nb, run.startMs, now, openA, openB)
                        val s = DualScoring.score(r, "A", "B", confirmedTogether = together)
                        DualView(s, DualQuality.of(s, ha, hb, now - run.startMs), ha, hb, Results.pair(r, "A", "B", confirmedTogether = together), r)
                    }
                    view?.score?.let { run.heard.value = it.both + it.aOnly + it.bOnly }
                }
                if (stopped != null && view != null) break               // frozen: computed once at the stop time
                delay(3_000)
            }
        }
        if (LocalUiVariant.current == UiVariant.ANDROID && Ax.on) {
            AxLivePair(model, run, a, b, members, view, pick = { x, y -> pick(x, y) },
                newRun = { if (DualRunGuard.onNewRun(run.heard.value) == DualRunGuard.Action.CONFIRM) confirm = a to b else newRun(a, b) })
            return@Column
        }

        if (stopped == null) StopButton("Stop this comparison", Modifier.fillMaxWidth()) { stopDualAndTransmissions(model, listOf(run), pair = run) }
        else Text("Stopped at ${model.platform.formatDateTime(stopped)}: the result below is frozen. Press New run to start counting again.",
            fontWeight = FontWeight.Bold, color = Pal.warn, fontSize = 13.sp)

        Checklist(model, a, b)

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // the radio already chosen is ticked, and picking it again changes nothing
            Menu("A: ${a.radioLabel()}", members.filter { it !== b }.map { e -> (if (e === a) "✓ " else "") + e.radioLabel() to { pick(e, b) } })
            Menu("B: ${b.radioLabel()}", members.filter { it !== a }.map { e -> (if (e === b) "✓ " else "") + e.radioLabel() to { pick(a, e) } })
            OutlinedButton(onClick = {
                if (DualRunGuard.onNewRun(run.heard.value) == DualRunGuard.Action.CONFIRM) confirm = a to b else newRun(a, b)
            }) { Text("New run") }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilterChip(together, { run.together.value = !together }, { Text("Radios are side by side (within about 10 m)") })
        }
        if (!together) Text("Tick this to name a leader. Counts and signal show either way.", fontSize = 11.sp, color = Pal.muted)

        val toolkit = meshsurvey.core.toolkit.BuildVariant.fieldEdition
        val panels: @Composable () -> Unit = if (toolkit) { { LiveCompareConsole(run, a, b, view, model.station.store) } } else { {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AntennaPanel(a, "A", DualColors.textA, view?.score?.scoreA, view?.score?.let { it.aOnly to it.bOnly }, view?.score?.let { it.both + it.aOnly },
                    view?.healthA, Modifier.weight(1f))
                AntennaPanel(b, "B", DualColors.textB, view?.score?.scoreB, view?.score?.let { it.bOnly to it.aOnly }, view?.score?.let { it.both + it.bOnly },
                    view?.healthB, Modifier.weight(1f))
            }
        } }
        // Desktop: the two radios first. Phone: the pair and its prerequisites lead, then match quality, then per-radio results.
        // Field Edition: the Compare console leads on both.
        val phone = LocalUiVariant.current == UiVariant.ANDROID
        val consoleFirst = !phone || toolkit
        if (consoleFirst) panels()

        val v = view
        if (v == null) { if (!consoleFirst) panels(); Text("Comparing…", color = Pal.muted); return@Column }
        val mins = (run.endMs() - run.startMs) / 60_000
        var showScore by remember { mutableStateOf(false) }
        var showSplit by remember { mutableStateOf(false) }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(v.score.verdict, fontWeight = FontWeight.Bold,
                    color = when (v.score.leader) { DualLeader.A -> DualColors.textA; DualLeader.B -> DualColors.textB; else -> Pal.muted })
                Text("Run: $mins min · ${v.score.both} heard by both · ${v.score.aOnly} only A · ${v.score.bOnly} only B", fontSize = 12.sp)
                if (v.score.excludedUnknownSettings > 0) Text("${v.score.excludedUnknownSettings} packet(s) left out: preset or frequency is not known for one radio, " +
                    "so it cannot be shown that both could hear them.", fontSize = 12.sp, color = Pal.warn)
                if (v.score.excludedOther > 0) Text("${v.score.excludedOther} packet(s) left out: the radios were on different settings (preset, region or frequency), " +
                    "or the packet id was ambiguous.", fontSize = 12.sp, color = Pal.warn)
                QualityBadge(v)
                if (v.score.points.size >= 2) {
                    // the chart repeats what the console above shows, so it sits behind a toggle to keep the page short
                    TextButton(onClick = { showScore = !showScore }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                        Text(if (showScore) "Hide the running score" else "Show the running score")
                    }
                    if (showScore) {
                        ScoreChart(v.score, run.startMs, Modifier.fillMaxWidth().height(120.dp))
                        Text("Running score of A (blue) and B (pink). Each packet only one radio heard moves the lines apart.", fontSize = 11.sp, color = Pal.muted)
                    }
                }
            }
        }
        if (v.score.points.isNotEmpty() || v.score.leftOut.isNotEmpty()) {
            // Packet split: the last packets by their real paired IDs. Link drops and stalls are listed apart, not read as misses.
            val cells = remember(v) { meshsurvey.ui.studies.Split.cells(
                meshsurvey.core.toolkit.CompareFeed.merge(meshsurvey.core.toolkit.CompareFeed.events(v.score.points),
                    meshsurvey.core.toolkit.CompareFeed.leftOutEvents(v.score.leftOut))) }
            fun down(h: LinkHealth) = "${h.drops} drop(s), ${h.stalls} stall(s)" + (if (h.stalledMs > 0) " for ${h.stalledMs / 1000} s" else "")
            TextButton(onClick = { showSplit = !showSplit }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                Text(if (showSplit) "Hide the packet split" else "Show the packet split (the last ${cells.size} packets, one by one)")
            }
            if (showSplit) meshsurvey.ui.studies.SplitStudy(cells, a.radioLabel(), b.radioLabel(), model.reducedMotion, Modifier.fillMaxWidth(),
                downtime = "A ${down(v.healthA)}; B ${down(v.healthB)}")
        }
        if (!consoleFirst) panels()
        ExportRow(model, run, v)
        // Show more GUI (Visual detail): extra drawing only, from the same scored run. Counts, warnings, Stop and exports stay above.
        meshsurvey.ui.instruments.LayerPicker(model.visual, meshsurvey.ui.instruments.Panel.COMPARE) { model.saveVisual(it) }
        meshsurvey.ui.instruments.OptionalLayers(model.visual.effective(meshsurvey.ui.instruments.Panel.COMPARE),
            devices = { meshsurvey.ui.instruments.RadioCards(listOf(radioCard(a, "A"), radioCard(b, "B")), listOf(DualColors.textA, DualColors.textB)) },
            history = { meshsurvey.ui.instruments.PairHistory(remember(v) { v.score.points.map { meshsurvey.ui.instruments.heardOf(it) } }, trend = false) },
            trend = { meshsurvey.ui.instruments.PairHistory(remember(v) { v.score.points.map { meshsurvey.ui.instruments.heardOf(it) } }, trend = true) },
            detail = { meshsurvey.ui.instruments.PairingDetails(v.score) })
        var details by remember { mutableStateOf(false) }
        TextButton(onClick = { details = !details }) { Text(if (details) "Hide signal details" else "Signal details (SNR difference)…") }
        if (details) ResultCardView(v.card)
    }
}

/** What this app knows about a connected radio, for the Radio cards layer. */
internal fun radioCard(e: SurveyEngine, tag: String, note: String? = null): meshsurvey.ui.instruments.RadioCard {
    val i = e.radio.info
    return meshsurvey.ui.instruments.RadioCard(tag, e.radioLabel(), DualSetup.modelName(i), i.firmware,
        listOfNotNull(i.preset, i.region).joinToString(" · ").ifEmpty { null },
        meshsurvey.core.radio.FrequencyCalc.from(i).takeIf { it.mhz != null }?.label, i.txPowerDbm, i.linkKind?.label, note)
}

@Composable
private fun QualityBadge(v: DualView) {
    val (c, extra) = when (v.quality) {
        LinkQuality.CLEAN -> Pal.ok to "No drops or silent stretches seen on either link. Some losses leave no trace, so this is not a guarantee."
        LinkQuality.GAPS -> Pal.warn to "${v.score.excludedLinkGaps} packet(s) left out because a link was down or silent " +
            "(A: ${v.healthA.drops} drop(s), ${v.healthA.stalls} stall(s); B: ${v.healthB.drops} drop(s), ${v.healthB.stalls} stall(s))."
        LinkQuality.UNRELIABLE -> Pal.bad to "A link kept dropping or going silent, so missed packets may be this app's fault, not the antenna's. " +
            "Use USB if you can and start a new run."
    }
    Text("● ${v.quality.label}", color = c, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    Text(extra, fontSize = 11.sp, color = Pal.muted)
}

/** Setup advice, plus what the app can check itself. One line until opened; the line says how many checks need fixing. */
@Composable
private fun Checklist(model: UiModel, a: SurveyEngine, b: SurveyEngine) {
    val sa by a.radioStatus.collectAsState(); val sb by b.radioStatus.collectAsState()
    val checks = remember(sa, sb) { DualSetup.checks(a.radio.info, b.radio.info, model.platform.platformName.contains("Android", ignoreCase = true)) }
    val warns = checks.count { it.state == CheckState.WARN }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Setup for a fair comparison" + if (warns > 0) " · $warns to fix" else "", fontWeight = FontWeight.Bold,
                    color = if (warns > 0) Pal.warn else Color.Unspecified, modifier = Modifier.weight(1f))
                TextButton(onClick = { model.dualChecklistOpen = !model.dualChecklistOpen }) { Text(if (model.dualChecklistOpen) "Hide" else "Show") }
            }
            if (!model.dualChecklistOpen) return@Column
            Text("Missed packets can be this app's fault: a Bluetooth or USB link can drop or delay packets without any sign. " +
                "The app leaves out times it knows a link was down or silent, but it cannot catch every loss.", fontSize = 12.sp, color = Pal.warn)
            checks.forEach { c ->
                Row(verticalAlignment = Alignment.Top) {
                    Text(when (c.state) { CheckState.OK -> "✓"; CheckState.WARN -> "!"; CheckState.ASK -> "?" },
                        color = when (c.state) { CheckState.OK -> Pal.ok; CheckState.WARN -> Pal.warn; CheckState.ASK -> Pal.muted },
                        fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 6.dp))
                    Column(Modifier.weight(1f)) { Text(c.title, fontSize = 13.sp); Text(c.detail, fontSize = 11.sp, color = Pal.muted) }
                }
            }
            Text("For the fairest result, swap the antennas (or the radios) and run again: a real difference follows the equipment.",
                fontSize = 11.sp, color = Pal.muted)
        }
    }
}

/** One radio: antenna with inward pulses for each packet heard and outward pulses for each packet this app sent. */
@Composable
private fun AntennaPanel(e: SurveyEngine, tag: String, color: Color, score: Int?, onlyAndMissed: Pair<Int, Int>?, heard: Int?, health: LinkHealth?, modifier: Modifier) {
    val recent by e.recent.collectAsState()
    val tx by e.appTx.collectAsState()
    val rxKey = recent.firstOrNull()?.let { it.rxMs to it.packetId }
    val inward = remember { Animatable(1f) }
    val outward = remember { Animatable(1f) }
    val firstRx = remember { mutableStateOf(rxKey) }
    val firstTx = remember { mutableStateOf(tx.count) }
    LaunchedEffect(rxKey) { if (rxKey != firstRx.value) { inward.snapTo(0f); inward.animateTo(1f, tween(900, easing = LinearEasing)) } }
    LaunchedEffect(tx.count) { if (tx.count != firstTx.value) { outward.snapTo(0f); outward.animateTo(1f, tween(1100, easing = LinearEasing)) } }
    val muted = Pal.muted
    Card(modifier) {
        Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("$tag · ${e.radioLabel()}", fontWeight = FontWeight.Bold, color = color, fontSize = 13.sp, maxLines = 1)
            DualSetup.modelName(e.radio.info)?.let { Text(it, fontSize = 11.sp, color = muted, maxLines = 1) }
            Canvas(Modifier.size(110.dp)) { drawAntenna(color, muted, inward.value, outward.value) }
            Text(score?.let { if (it > 0) "+$it" else "$it" } ?: "–", fontSize = 30.sp, fontWeight = FontWeight.Bold,
                color = when { score == null || score == 0 -> Color.Unspecified; score > 0 -> Pal.ok; else -> Pal.bad })
            onlyAndMissed?.let { (only, missed) -> Text("alone $only · missed $missed", fontSize = 11.sp, color = muted) }
            Text((heard?.let { "heard $it this run · " } ?: "") + "sent ${tx.count}", fontSize = 10.sp, color = muted)
            health?.let { if (it.drops + it.stalls > 0 || it.stalledNow) Text(if (it.stalledNow) "link silent now" else "${it.drops} drop(s), ${it.stalls} stall(s)",
                fontSize = 10.sp, color = Pal.warn) }
        }
    }
}

/** A radio box with a mast; inward rings converge on the tip (packet heard), outward rings leave it (packet sent). */
private fun DrawScope.drawAntenna(color: Color, base: Color, inward: Float, outward: Float) {
    val w = size.width; val h = size.height
    val tip = Offset(w * 0.5f, h * 0.22f)
    // radio body and mast
    drawRoundRectSimple(base, Offset(w * 0.32f, h * 0.68f), Size(w * 0.36f, h * 0.24f))
    drawLine(color, Offset(w * 0.5f, h * 0.68f), tip, strokeWidth = w * 0.05f, cap = StrokeCap.Round)
    drawCircle(color, w * 0.045f, tip)
    val maxR = w * 0.42f
    if (inward < 1f) for (k in 0..1) {
        val t = (inward + k * 0.35f).coerceAtMost(1f)
        drawCircle(DualColors.rx.copy(alpha = (1f - t) * 0.9f), maxR * (1f - t) + w * 0.05f, tip, style = Stroke(w * 0.03f))
    }
    if (outward < 1f) for (k in 0..1) {
        val t = (outward - k * 0.3f).coerceAtLeast(0f)
        if (t > 0f) drawCircle(DualColors.tx.copy(alpha = (1f - t) * 0.9f), maxR * t + w * 0.05f, tip, style = Stroke(w * 0.03f))
    }
}

private fun DrawScope.drawRoundRectSimple(c: Color, topLeft: Offset, s: Size) =
    drawRoundRect(c, topLeft, s, androidx.compose.ui.geometry.CornerRadius(s.height * 0.2f), style = Stroke(size.width * 0.03f))

@Composable
private fun ScoreChart(score: DualScore, startMs: Long, modifier: Modifier) {
    val grid = Pal.divider
    Canvas(modifier) { drawScoreLines(score, startMs, Rect(0f, 0f, size.width, size.height), grid, strokeW = 3f) }
}

/** Running score lines of A and B (mirror images around zero) over the run. Shared by the screen and the PNG export. */
private fun DrawScope.drawScoreLines(score: DualScore, startMs: Long, area: Rect, grid: Color, strokeW: Float) {
    val pts = score.points
    if (pts.isEmpty()) return
    val span = maxOf(3, pts.maxOf { kotlin.math.abs(it.scoreA) }).toFloat()
    val t1 = maxOf(pts.last().ms, startMs + 1)
    fun x(t: Long) = area.left + ((t - startMs).toFloat() / (t1 - startMs)) * area.width
    fun y(v: Int) = area.center.y - (v / span) * (area.height / 2 - strokeW * 2)
    drawLine(grid, Offset(area.left, area.center.y), Offset(area.right, area.center.y), strokeWidth = strokeW / 2)
    for ((c, sign) in listOf(DualColors.a to 1, DualColors.b to -1)) {
        val p = Path().apply {
            moveTo(x(startMs), y(0))
            var last = 0
            pts.forEach { q -> val v = q.scoreA * sign; lineTo(x(q.ms), y(last)); lineTo(x(q.ms), y(v)); last = v }
            lineTo(area.right, y(last))
        }
        drawPath(p, c, style = Stroke(strokeW))
    }
}

/** PNG and CSV of the run, for videos and spreadsheets. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExportRow(model: UiModel, run: DualRun, v: DualView) {
    val measurer = rememberTextMeasurer()
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<String?>(null) }
    val nameA = run.a.radioLabel() + (DualSetup.modelName(run.a.radio.info)?.let { " ($it)" } ?: "")
    val nameB = run.b.radioLabel() + (DualSetup.modelName(run.b.radio.info)?.let { " ($it)" } ?: "")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(onClick = {
            msg = "Drawing chart…"
            val sub = buildString {
                append(run.a.radio.info.preset ?: "preset unknown"); append(" · ")
                append(model.platform.formatDateTime(run.startMs)); append(" · ")
                append("${(run.endMs() - run.startMs) / 60_000} min · ${v.quality.label.lowercase()}")
            }
            val png = encodePng(renderRunPng(measurer, v.score, run.startMs, run.endMs(), nameA, nameB, sub))
            if (png == null) msg = "Could not draw the chart"
            else model.platform.saveBytes("meshsurvey-dual-run.png", "image/png", png) { p -> msg = p?.let { "Saved $it" } ?: "Not saved" }
        }) { Text("Chart (PNG)") }
        OutlinedButton(onClick = {
            scope.launch {
                val text = withContext(Dispatchers.Default) { DualScoring.csv(v.score, run.startMs, nameA, nameB) }
                model.platform.saveText("meshsurvey-dual-run.csv", "text/csv", text) { p -> msg = p?.let { "Saved $it" } ?: "Not saved" }
            }
        }) { Text("Data (CSV)") }
    }
    msg?.let { Text(it, fontSize = 12.sp, color = Pal.muted) }
}

/** 1920×1080 chart for video: running score on top, received signal strength of each packet below. */
fun renderRunPng(m: TextMeasurer, s: DualScore, startMs: Long, endMs: Long, nameA: String, nameB: String, subtitle: String): ImageBitmap {
    val w = 1920f; val h = 1080f
    val img = ImageBitmap(w.toInt(), h.toInt())
    val bg = Color(0xFF15181C); val fg = Color(0xFFECE6DA); val muted = Color(0xFF9A948A); val grid = Color(0xFF3A3F45)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), Size(w, h)) {
        drawRect(bg)
        fun text(t: String, x: Float, y: Float, size: Int, c: Color = fg, bold: Boolean = false) =
            drawText(m, t, Offset(x, y), TextStyle(color = c, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal))
        text("$nameA  vs  $nameB", 60f, 40f, 44, bold = true)
        text(subtitle, 60f, 104f, 26, muted)
        // score headline
        text("A  ${signed(s.scoreA)}", 60f, 160f, 40, DualColors.a, bold = true)
        text("B  ${signed(s.scoreB)}", 380f, 160f, 40, DualColors.b, bold = true)
        text(s.verdict, 700f, 172f, 26, fg)
        // score panel
        val top = Rect(60f, 250f, w - 60f, 600f)
        text("Running score (+1 heard alone, −1 missed)", top.left, top.top - 38f, 24, muted)
        drawRect(grid, top.topLeft, top.size, style = Stroke(2f))
        drawScoreLines(s, startMs, top, grid, strokeW = 5f)
        if (s.points.isNotEmpty()) {   // scale: the same span drawScoreLines uses
            val span = maxOf(3, s.points.maxOf { kotlin.math.abs(it.scoreA) })
            text("+$span", 8f, top.top - 6f, 18, muted); text("0", 8f, top.center.y - 12f, 18, muted); text("−$span", 8f, top.bottom - 22f, 18, muted)
        }
        // RSSI panel
        val bot = Rect(60f, 680f, w - 60f, 960f)
        text("Signal strength of each packet (RSSI, dBm)", bot.left, bot.top - 38f, 24, muted)
        drawRect(grid, bot.topLeft, bot.size, style = Stroke(2f))
        val rs = s.points.flatMap { listOfNotNull(it.rssiA, it.rssiB) }
        if (rs.isNotEmpty()) {
            val lo = rs.min() - 3; val hi = rs.max() + 3
            val t1 = maxOf(endMs, startMs + 1)
            fun x(t: Long) = bot.left + ((t - startMs).toFloat() / (t1 - startMs)) * bot.width
            fun y(v: Int) = bot.bottom - ((v - lo).toFloat() / (hi - lo)) * bot.height
            s.points.forEach { p ->
                p.rssiA?.let { drawCircle(DualColors.a, if (p.cls == PairClass.MOBILE_ONLY) 7f else 4f, Offset(x(p.ms), y(it))) }
                p.rssiB?.let { drawCircle(DualColors.b, if (p.cls == PairClass.REFERENCE_ONLY) 7f else 4f, Offset(x(p.ms), y(it))) }
            }
            text("$hi", 8f, bot.top - 6f, 18, muted); text("$lo", 8f, bot.bottom - 22f, 18, muted)
        }
        text("0", top.left, h - 108f, 20, muted)
        text("${(endMs - startMs) / 60_000} min", top.right - 90f, h - 108f, 20, muted)
        text("${s.both} packets heard by both · ${s.aOnly} only A · ${s.bOnly} only B · ${s.excludedLinkGaps + s.excludedOther + s.excludedUnknownSettings} left out " +
            "(link gaps, different or unknown settings). Large dots: heard by that radio alone.", 60f, h - 76f, 20, muted)
        text("MeshSurvey · packets neither radio heard cannot be counted · a link can lose packets without any sign", 60f, h - 44f, 18, muted)
    }
    return img
}

private fun signed(v: Int) = if (v > 0) "+$v" else "$v"


/** Field Edition: the Compare console fed by the two real radios of a run. */
@Composable
private fun LiveCompareConsole(run: DualRun, a: SurveyEngine, b: SurveyEngine, v: DualView?, store: meshsurvey.core.store.SqlStore? = null) {
    val recA by a.recent.collectAsState(); val recB by b.recent.collectAsState()
    val txA by a.appTx.collectAsState(); val txB by b.appTx.collectAsState()
    val hA by a.linkHealth.collectAsState(); val hB by b.linkHealth.collectAsState()
    val stopped = run.stoppedMs.value
    var now by remember(run) { mutableStateOf(run.endMs()) }
    LaunchedEffect(run, stopped) { while (true) { now = run.endMs(); if (run.stopped) break; delay(1_000) } }
    val live = remember(v) { v?.let { meshsurvey.core.toolkit.CompareFeed.of(
        meshsurvey.core.toolkit.CompareFeed.events(it.score.points) + meshsurvey.core.toolkit.CompareFeed.leftOutEvents(it.score.leftOut)) } }
    val nodeA = a.radio.info.myNodeNum; val nodeB = b.radio.info.myNodeNum
    // every packet of the run, plus packets one radio heard straight from the other (not counted in the score)
    val all = remember(v, recA, recB, nodeA, nodeB) {
        fun heard(list: List<meshsurvey.core.model.Observation>) = list.filter { it.rxMs >= run.startMs }
            .map { meshsurvey.core.toolkit.CompareFeed.Heard(it.rxMs, it.fromNode, it.snr, it.rssi, it.hopsAway) }
        meshsurvey.core.toolkit.CompareFeed.merge(
            meshsurvey.core.toolkit.CompareFeed.events(v?.score?.points.orEmpty()) + meshsurvey.core.toolkit.CompareFeed.leftOutEvents(v?.score?.leftOut.orEmpty()),
            meshsurvey.core.toolkit.CompareFeed.sent('A', nodeA, heard(recB)) + meshsurvey.core.toolkit.CompareFeed.sent('B', nodeB, heard(recA)))
    }
    val la = recA.firstOrNull(); val lb = recB.firstOrNull()
    val s = v?.score
    val faceA = RadioFace("A", a.radioLabel(), DualSetup.modelName(a.radio.info), DualColors.a, la?.snr, la?.rssi, live?.levelA ?: 0,
        !hA.stalledNow, s?.scoreA, s?.aOnly, s?.bOnly, s?.let { it.both + it.aOnly }, txA.count, la?.rxMs)
    val faceB = RadioFace("B", b.radioLabel(), DualSetup.modelName(b.radio.info), DualColors.b, lb?.snr, lb?.rssi, live?.levelB ?: 0,
        !hB.stalledNow, s?.scoreB, s?.bOnly, s?.aOnly, s?.let { it.both + it.bOnly }, txB.count, lb?.rxMs)
    // picture choice is kept per radio (by node number), so each radio keeps its picture next time
    fun keyOf(node: Long?, tag: String) = "compareArt:" + (node?.toString(16) ?: tag)
    var artA by remember(nodeA) { mutableStateOf(store?.getMeta(keyOf(nodeA, "A"))) }
    var artB by remember(nodeB) { mutableStateOf(store?.getMeta(keyOf(nodeB, "B"))) }
    // the user's own photo of each radio, kept the same way
    fun photoKey(node: Long?, tag: String) = "comparePhoto:" + (node?.toString(16) ?: tag)
    var photoA by remember(nodeA) { mutableStateOf(store?.getMeta(photoKey(nodeA, "A"))) }
    var photoB by remember(nodeB) { mutableStateOf(store?.getMeta(photoKey(nodeB, "B"))) }
    val src = (a.radio.info.protocol.tag).uppercase()
    CompareConsole(faceA, faceB, live, all, 1,
        ArtPick(artA, a.radio.info.hwModel, photoA, { p -> photoA = p; store?.setMeta(photoKey(nodeA, "A"), p) }) { artA = it; store?.setMeta(keyOf(nodeA, "A"), it) },
        ArtPick(artB, b.radio.info.hwModel, photoB, { p -> photoB = p; store?.setMeta(photoKey(nodeB, "B"), p) }) { artB = it; store?.setMeta(keyOf(nodeB, "B"), it) },
        now, run.startMs, running = stopped == null, demo = false, source = src)
}

/** Astra frame 25 with no comparison possible yet: what is missing and how to get there (or watch the demo). */
@Composable
private fun AxCompareWaiting(model: UiModel, live: Int) {
    val t = Ax.tk
    AxPanel {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (live == 0) "No radio connected" else "One radio connected", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = t.text)
            Text("Compare needs two radios of the same kind (two Meshtastic or two MeshCore) connected at once, to compare radios or antennas live.",
                fontSize = 14.sp, color = t.secondary)
        }
    }
    AxPrimaryButton(if (live == 0) "Connect a radio" else "Connect another radio", Modifier.fillMaxWidth(), icon = "antenna") {
        model.connectRequest = true; model.tabRequest = Tab.SETUP
    }
    if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) AxSecondaryButton("Watch a demo comparison", Modifier.fillMaxWidth(), icon = "play") {
        model.compareDemo = true
    }
}

/**
 * Astra frames 25–27 for a live run: the comparison from this run's real results (counts, direct pairs, the median SNR
 * difference and its verdict from Results.pair), what counted, the setup check with the side-by-side confirmation, and the
 * run's controls (Stop, radios, New run, exports, details) below.
 */
@Composable
private fun AxLivePair(model: UiModel, run: DualRun, a: SurveyEngine, b: SurveyEngine, members: List<SurveyEngine>, v: DualView?,
                       pick: (SurveyEngine, SurveyEngine) -> Unit, newRun: () -> Unit) {
    val t = Ax.tk
    val sa by a.radioStatus.collectAsState(); val sb by b.radioStatus.collectAsState()
    val checks = remember(sa, sb) { DualSetup.checks(a.radio.info, b.radio.info, model.platform.platformName.contains("Android", ignoreCase = true)) }
    val store = model.station.store
    val nodeA = a.radio.info.myNodeNum; val nodeB = b.radio.info.myNodeNum
    // the picture each radio has on the Compare console (kept per radio by node number)
    val artA = remember(nodeA) { store.getMeta("compareArt:" + (nodeA?.toString(16) ?: "A")) }
    val artB = remember(nodeB) { store.getMeta("compareArt:" + (nodeB?.toString(16) ?: "B")) }
    val photoA = remember(nodeA) { store.getMeta("comparePhoto:" + (nodeA?.toString(16) ?: "A")) }
    val photoB = remember(nodeB) { store.getMeta("comparePhoto:" + (nodeB?.toString(16) ?: "B")) }
    var part by remember(run) { mutableStateOf(AxComparePart.MAIN) }
    val together = run.together.value
    if (v == null) {
        Text("Comparing…", fontSize = 15.sp, color = t.secondary)
        return
    }
    val r = v.result
    val st = r?.stats
    val s = v.score
    val pairs = remember(v) {
        r?.packets.orEmpty().filter { it.cls == PairClass.BOTH && it.bothDirect && it.mobile?.snr != null && it.reference?.snr != null }
            .sortedBy { it.mobile!!.rxMs }.map { it.mobile!!.snr!! to it.reference!!.snr!! }
    }
    fun label(e: SurveyEngine) = DualSetup.modelName(e.radio.info) ?: e.radioLabel()
    val data = AxCompareData(label(a), label(b), DeviceArt.resolve(artA, a.radio.info.hwModel), DeviceArt.resolve(artB, b.radio.info.hwModel),
        photoA.takeIf { artA == ArtPick.PHOTO }, photoB.takeIf { artB == ArtPick.PHOTO },
        s.aOnly, s.both, s.bOnly, pairs, st?.snrDiff, v.card.verdict, together, st?.coLocated,
        AxCounted(st?.mobileTotal, st?.referenceTotal, r?.packets?.size, s.comparable,
            st?.excludedIncompatible, st?.excludedUnknownConfig, st?.excludedUnavailable, st?.ambiguous, st?.relayedNotCounted,
            s.both, s.aOnly, s.bOnly, st?.otherHeardRelayed,
            st?.let { it.both - it.signalExcludedNotDirect }, st?.signalExcludedNotDirect, st?.snrDiff, s.verdict),
        demo = false)
    AxComparePages(data, AxSetupData(checks, "This phone, for both radios"), part, { part = it }, { run.together.value = it }) {
        val stopped = run.stoppedMs.value
        if (stopped == null) AxStopButton("Stop this comparison") { stopDualAndTransmissions(model, listOf(run), pair = run) }
        else Text("Stopped at ${model.platform.formatDateTime(stopped)}: the result is frozen. New run starts counting again.",
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = t.warning)
        AxSection("This run")
        val warns = checks.count { it.state == CheckState.WARN }
        AxPanel {
            AxValueRow("Run time", "${(run.endMs() - run.startMs) / 60_000} min")
            AxValueRow("Link quality", v.quality.label, valueColor = when (v.quality) {
                LinkQuality.CLEAN -> t.accent; LinkQuality.GAPS -> t.warning; LinkQuality.UNRELIABLE -> t.alertText })
            AxValueRow("Setup check", if (warns > 0) "$warns to fix" else if (together) "Side by side" else "Placement unconfirmed",
                valueColor = if (warns > 0 || !together) t.warning else t.accent, onClick = { part = AxComparePart.SETUP })
            AxPickRow("Radio A", a.radioLabel(), members.filter { it !== b }, a) { e -> pick(e, b) }
            AxPickRow("Radio B", b.radioLabel(), members.filter { it !== a }, b) { e -> pick(a, e) }
            AxValueRow("New run", "Start from zero", valueColor = t.accent, divider = false, onClick = newRun)
        }
        QualityBadge(v)
        ExportRow(model, run, v)
        var details by remember { mutableStateOf(false) }
        var split by remember { mutableStateOf(false) }
        if (s.points.isNotEmpty() || s.leftOut.isNotEmpty()) {
            TextButton(onClick = { split = !split }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                Text(if (split) "Hide the packet split" else "Packet split (the latest packets, one by one)")
            }
            if (split) {
                val cells = remember(v) { meshsurvey.ui.studies.Split.cells(
                    meshsurvey.core.toolkit.CompareFeed.merge(meshsurvey.core.toolkit.CompareFeed.events(s.points),
                        meshsurvey.core.toolkit.CompareFeed.leftOutEvents(s.leftOut))) }
                fun down(h: LinkHealth) = "${h.drops} drop(s), ${h.stalls} stall(s)" + (if (h.stalledMs > 0) " for ${h.stalledMs / 1000} s" else "")
                meshsurvey.ui.studies.SplitStudy(cells, a.radioLabel(), b.radioLabel(), model.reducedMotion, Modifier.fillMaxWidth(),
                    downtime = "A ${down(v.healthA)}; B ${down(v.healthB)}")
            }
        }
        TextButton(onClick = { details = !details }, modifier = Modifier.heightIn(min = Dimens.touch)) {
            Text(if (details) "Hide signal details" else "Signal details and caveats")
        }
        if (details) ResultCardView(v.card)
        meshsurvey.ui.instruments.LayerPicker(model.visual, meshsurvey.ui.instruments.Panel.COMPARE) { model.saveVisual(it) }
        meshsurvey.ui.instruments.OptionalLayers(model.visual.effective(meshsurvey.ui.instruments.Panel.COMPARE),
            devices = { meshsurvey.ui.instruments.RadioCards(listOf(radioCard(a, "A"), radioCard(b, "B")), listOf(DualColors.textA, DualColors.textB)) },
            history = { meshsurvey.ui.instruments.PairHistory(remember(v) { v.score.points.map { meshsurvey.ui.instruments.heardOf(it) } }, trend = false) },
            trend = { meshsurvey.ui.instruments.PairHistory(remember(v) { v.score.points.map { meshsurvey.ui.instruments.heardOf(it) } }, trend = true) },
            detail = { meshsurvey.ui.instruments.PairingDetails(v.score) })
    }
}

/** A value row that opens a menu of radios; the one in use is ticked and picking it again changes nothing. */
@Composable
private fun AxPickRow(label: String, value: String, options: List<SurveyEngine>, current: SurveyEngine, onPick: (SurveyEngine) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AxValueRow(label, if (options.size > 1) "$value ▾" else value, onClick = if (options.size > 1) ({ open = true }) else null)
        androidx.compose.material3.DropdownMenu(open, { open = false }) {
            options.forEach { e ->
                androidx.compose.material3.DropdownMenuItem(text = { Text((if (e === current) "✓ " else "") + e.radioLabel()) },
                    onClick = { open = false; onPick(e) })
            }
        }
    }
}
