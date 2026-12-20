@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui

import androidx.compose.foundation.background
import meshsurvey.core.admin.InfoPart
import androidx.compose.foundation.layout.FlowRow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.material3.Switch
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.abtest.AdaptiveKind
import meshsurvey.core.abtest.AdaptivePings
import meshsurvey.core.abtest.CompareResult
import meshsurvey.core.abtest.Outcome
import meshsurvey.core.abtest.SessionCompare
import meshsurvey.core.export.Bundle
import meshsurvey.core.model.DeliveryMode
import meshsurvey.core.model.TestDevice
import meshsurvey.core.model.TestRole
import meshsurvey.core.preset.PresetPlan
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.radio.FrequencyCalc
import meshsurvey.core.radio.Presets
import meshsurvey.core.radio.RadioState
import meshsurvey.core.radio.TestBudget

@Composable
fun TestScreen(model: UiModel) {
    val engine = model.engine
    val ab by engine.abState.collectAsState()
    val radio by engine.radioStatus.collectAsState()

    if (radio.info.protocol == meshsurvey.core.radio.MeshProtocol.MESHCORE) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${engine.radioLabel()} is a MeshCore radio", fontWeight = FontWeight.Bold)
            Text("A/B tests and preset changes are Meshtastic only. For MeshCore, the Pings screen sends MeshMapper-style TX pings, " +
                "discoveries and traces; otherwise the app only listens.")
            OutlinedButton(onClick = { model.tabRequest = Tab.PINGS }) { Text("Open Pings") }
            Text("Select a Meshtastic radio in the top bar to run A/B tests.", fontSize = 12.sp, color = Pal.muted)
        }
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Passive logging is always on. Nothing below transmits until you press a send/start button.", fontSize = 12.sp, color = Pal.muted)
        TestWizard(model) { pick ->
            model.wizardKind = wizardKind(pick)
            model.wizardRadios = pick == "radios"
            if (pick == "coverage" || pick == "link") engine.ab.setRole(TestRole.A_SURVEY)
        }
        val receivers by model.station.receivers.collectAsState()
        if (model.wizardRadios || receivers.count { it.radio.state == RadioState.READY } >= 2) SideBySideCard(model)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Role:", fontWeight = FontWeight.Bold)
            FilterChip(ab.role == TestRole.A_SURVEY, { engine.ab.setRole(TestRole.A_SURVEY) }, { Text("Device A · survey (sends)") })
            FilterChip(ab.role == TestRole.B_REFERENCE, { engine.ab.setRole(TestRole.B_REFERENCE) }, { Text("Device B · reference (listens)") })
        }
        if (ab.role == TestRole.A_SURVEY) {
            TargetCard(model)
            SurveyRole(model, radio.state == RadioState.READY)
        } else ReferenceRole(model)
        var more by remember { mutableStateOf(model.testMoreOpen) }
        LaunchedEffect(model.testMoreOpen) { if (model.testMoreOpen) { more = true; model.testMoreOpen = false } }
        TextButton(onClick = { more = !more }) { Text(if (more) "Hide more options" else "More options (test on another preset, remote admin, compare logs)") }
        if (more) { PresetCard(model); RemoteAdminCard(model); CompareCard(model) }
    }
}

/**
 * Choose Device B and establish its participation: either B's operator started a reference session and
 * read out its 6-digit code, or B is a stock radio the operator of A controls (ACK mode only).
 */
@Composable
private fun TargetCard(model: UiModel) {
    val engine = model.engine
    val ab by engine.abState.collectAsState()
    val nodes by engine.nodes.collectAsState()
    var refresh by remember { mutableStateOf(0) }
    val remembered = remember(refresh) { engine.store.testDevices() }
    var idText by remember { mutableStateOf("") }
    var codeText by remember { mutableStateOf("") }
    var stockMode by remember { mutableStateOf(false) }
    var ownsB by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Device B", fontWeight = FontWeight.Bold)
            ab.peer?.let { p ->
                Text("Testing ${nodes[p]?.longName ?: remembered.firstOrNull { it.nodeNum == p }?.label ?: ""} ${MeshEnums.nodeId(p)} · " + when (ab.participation) {
                    meshsurvey.core.model.Participation.CODE -> "participation code ${ab.refCode}"
                    meshsurvey.core.model.Participation.OPERATOR_CONTROLS_B -> "stock radio you control (participation not verifiable)"
                    null -> "participation not set"
                }, color = if (ab.peerConfirmed) Pal.ok else Pal.bad)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(idText, { idText = it }, label = { Text("B's node ID") }, placeholder = { Text("!a1b2c3d4") }, singleLine = true, keyboardOptions = DoneKeyboard, keyboardActions = doneActions(), modifier = Modifier.width(200.dp))
                Menu("Pick heard node", nodes.values.filter { it.num != engine.radio.info.myNodeNum }.take(40).map { n ->
                    "${n.shortName ?: "?"} ${n.longName ?: ""} ${MeshEnums.nodeId(n.num)}" to { idText = MeshEnums.nodeId(n.num) }
                })
                if (remembered.isNotEmpty()) Menu("Remembered", remembered.map { d -> "${d.label} ${MeshEnums.nodeId(d.nodeNum)}" to { idText = MeshEnums.nodeId(d.nodeNum) } })
            }
            // A participation code is optional now: B records tests addressed to it with or without one.
            OutlinedTextField(codeText, { codeText = it.filter(Char::isDigit).take(6) }, label = { Text("B's code (optional)") }, placeholder = { Text("6 digits") },
                singleLine = true, keyboardOptions = DigitsKeyboard, keyboardActions = doneActions(), modifier = Modifier.width(220.dp))
            Text("Only send tests to radios you own or have permission to test.", fontSize = 11.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(enabled = idText.isNotBlank() && (codeText.isEmpty() || codeText.length == 6), onClick = {
                    val n = MeshEnums.parseNodeId(idText)
                    err = when {
                        n == null -> "Not a valid node ID"
                        n == engine.radio.info.myNodeNum -> "That is the radio connected to this app"
                        codeText.isEmpty() -> { engine.ab.setPeer(n, confirmed = true); null }
                        else -> engine.ab.setTargetWithCode(n, codeText.toInt())
                    }
                }) { Text("Use as Device B") }
                OutlinedButton(enabled = ab.peer != null, onClick = {
                    val p = ab.peer!!
                    engine.store.upsertTestDevice(TestDevice(p, nodes[p]?.longName ?: MeshEnums.nodeId(p), engine.clock.wallMs())); refresh++
                }) { Text("Remember") }
                err?.let { Text(it, color = Pal.bad, fontSize = 12.sp) }
            }
        }
    }
}

@Composable
private fun SurveyRole(model: UiModel, ready: Boolean) {
    val engine = model.engine
    val ab by engine.abState.collectAsState()
    val radio by engine.radioStatus.collectAsState()
    var interval by remember { mutableStateOf(engine.ab.config.defaultIntervalS.toString()) }
    var duration by remember { mutableStateOf((engine.ab.config.defaultDurationS / 60).toString()) }
    var err by remember { mutableStateOf<String?>(null) }
    val budget = remember(radio.info, ab.mode) { engine.ab.budget(ab.mode) }
    val fq = remember(radio.info) { FrequencyCalc.from(radio.info) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Device A — controlled tests", fontWeight = FontWeight.Bold)
            val rxOnly by model.station.shared.rxOnly.collectAsState()
            val expTx by model.station.shared.experimentalTx.collectAsState()
            if (rxOnly) Text("RX-only mode is on: tests are blocked. Turn it off in Settings (or tap the RX-only chip) to send tests.",
                fontSize = 12.sp, color = Pal.bad)
            Text("Every test is a real transmission on a shared channel that others rely on. Use the longest spacing that answers your " +
                "question, stop when you have enough, and avoid busy presets. With ACK requested the radio may send up to 3 times.",
                fontSize = 12.sp, color = Pal.warn)
            Text("Tests run on ${radio.info.preset ?: "preset ?"} · ${fq.label}", fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(ab.mode == DeliveryMode.ACKED, { err = engine.ab.setMode(DeliveryMode.ACKED) }, { Text("ACK requested") })
                FilterChip(ab.mode == DeliveryMode.DIRECT_ONLY, { err = engine.ab.setMode(DeliveryMode.DIRECT_ONLY) }, { Text("Direct only (no relay, no ACK)") })
                if (ab.mode == DeliveryMode.ACKED) Menu("Hop limit: ${ab.hopLimit ?: "radio default (${radio.info.hopLimit ?: "?"})"}",
                    listOf<Pair<String, () -> Unit>>("Radio default" to { err = engine.ab.setMode(DeliveryMode.ACKED, null) }) +
                        (1..7).map { h -> "$h" to { err = engine.ab.setMode(DeliveryMode.ACKED, h) } })
            }
            Text(if (ab.mode == DeliveryMode.ACKED)
                "One direct message with an ACK request. The firmware makes up to 3 transmissions (initial + 2 retries, the last one flooded) " +
                    "and relays may rebroadcast it. Works with a Device B that is not running this app."
            else "One direct message with hop limit 0: exactly one transmission, never relayed, no ACK. Only Device B's own MeshSurvey log " +
                    "can confirm reception — use this when B runs MeshSurvey for the least airtime.", fontSize = 12.sp, color = Pal.muted)
            budget?.let { b ->
                Text("Estimated airtime of these tests (this radio's test packets only, calculated, not measured): ~${b.airtimePerTransmissionMs.toInt()} ms per " +
                    "transmission, up to ${b.worstCaseMsPerTest.toInt()} ms per test. Spacing ≥ ${b.minIntervalS} s; ≤ ${b.maxTestsPerSession} tests per session. " +
                    "Relays rebroadcasting tests add airtime that cannot be estimated here.", fontSize = 12.sp)
            } ?: Text("LoRa parameters unknown — connect the radio to compute airtime limits.", fontSize = 12.sp, color = Pal.bad)
            val m by engine.radioMetrics.collectAsState()
            Text(m?.let { "Reported by your radio (all its traffic, its own averaging window): transmitting ${it.airUtilTxPct?.let { v -> fmt(v, 1) } ?: "?"} % · " +
                "channel busy ${it.channelUtilPct?.let { v -> fmt(v, 1) } ?: "?"} % (all nodes it hears), as of ${model.platform.formatTime(it.wallMs)}" }
                ?: "Your radio has not reported its airtime yet (it does so with its device telemetry).", fontSize = 12.sp)
            var withPos by remember(engine) { mutableStateOf(engine.pingPositionOn) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(withPos, { withPos = it; engine.pingPositionOn = it })
                Text("  Include my rough position (its ≈37 m square, never inside privacy zones) so Device B can map where each ping came from. " +
                    "Device B needs this version of MeshSurvey.", fontSize = 12.sp)
            }
            Button(enabled = ready && !rxOnly && ab.peer != null && ab.peerConfirmed && !ab.autoRunning && ab.cooldownRemainingS == 0,
                onClick = { err = engine.ab.sendSingle() }) {
                Text(if (ab.cooldownRemainingS > 0) "Wait ${ab.cooldownRemainingS} s" else "Send one test")
            }
            HorizontalDivider()
            Text("Timed session — finite; stops on its own, on disconnect, 15 min after the app leaves the screen, or with STOP; pauses while the channel is over 25 % busy", fontSize = 13.sp)
            var kind by remember { mutableStateOf(model.wizardKind) }
            LaunchedEffect(model.wizardKind) { if (!ab.autoRunning) kind = model.wizardKind }
            var aMin by remember { mutableStateOf(AdaptivePings.DEFAULT_MIN_S.toString()) }
            var aMax by remember { mutableStateOf(AdaptivePings.DEFAULT_MAX_S.toString()) }
            var hours by remember { mutableStateOf("2") }
            var beaconS by remember { mutableStateOf("60") }
            var beaconMin by remember { mutableStateOf("60") }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(kind == null, { if (!ab.autoRunning) kind = null }, { Text("Fixed interval") })
                FilterChip(kind == AdaptiveKind.MOBILE, { if (!ab.autoRunning) kind = AdaptiveKind.MOBILE }, { Text("Adaptive (moving)") })
                FilterChip(kind == AdaptiveKind.BEACON, { if (!ab.autoRunning) kind = AdaptiveKind.BEACON }, { Text("Beacon (fixed node)") })
            }
            if (kind == AdaptiveKind.MOBILE) {
                Text("Pings as soon as you enter a ≈37 m square not tested this session, spaced between your minimum (quiet channel) and maximum " +
                    "(busier channel). Stopped or in a tested square: from 30 s, ~50 % longer each ping, up to a fixed 2 h. Paused while the " +
                    "channel is over 25 % busy; never more than 3 % of any 10 minutes or 240 pings an hour. First minutes: no faster than 30 s " +
                    "while it learns how busy the channel is.", fontSize = 12.sp, color = Pal.muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(aMin, { aMin = it.filter(Char::isDigit) }, label = { Text("Min s (≥ ${AdaptivePings.FLOOR_S})") },
                        singleLine = true, keyboardOptions = DigitsKeyboard, keyboardActions = doneActions(), modifier = Modifier.width(130.dp), enabled = !ab.autoRunning)
                    OutlinedTextField(aMax, { aMax = it.filter(Char::isDigit) }, label = { Text("Max s") },
                        singleLine = true, keyboardOptions = DigitsKeyboard, keyboardActions = doneActions(), modifier = Modifier.width(110.dp), enabled = !ab.autoRunning)
                    OutlinedTextField(hours, { hours = it.filter(Char::isDigit) }, label = { Text("Hours (≤ 8)") },
                        singleLine = true, keyboardOptions = DigitsKeyboard, keyboardActions = doneActions(), modifier = Modifier.width(110.dp), enabled = !ab.autoRunning)
                }
            }
            if (kind == AdaptiveKind.BEACON) {
                Text("For a node that stays put (home, hilltop): a steady ping, at most once a minute, for at most an hour. Afterwards the node you " +
                    "ping can restart it by sending this radio a direct message \"restart <PIN>\" (PIN shown when it starts; up to 6 restarts " +
                    "within 24 h; other nodes are ignored).", fontSize = 12.sp, color = Pal.muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(beaconS, { beaconS = it.filter(Char::isDigit) }, label = { Text("Every s (≥ 60)") },
                        singleLine = true, keyboardOptions = DigitsKeyboard, keyboardActions = doneActions(), modifier = Modifier.width(130.dp), enabled = !ab.autoRunning)
                    OutlinedTextField(beaconMin, { beaconMin = it.filter(Char::isDigit) }, label = { Text("Minutes (≤ 60)") },
                        singleLine = true, keyboardOptions = DigitsKeyboard, keyboardActions = doneActions(), modifier = Modifier.width(130.dp), enabled = !ab.autoRunning)
                }
            }
            if (kind != null && !expTx) Text("Experimental: turn on experimental transmit features in the Lab tab to use this.", fontSize = 12.sp, color = Pal.warn)
            if (kind != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!ab.autoRunning) Button(enabled = ready && !rxOnly && expTx && ab.peer != null && ab.peerConfirmed, onClick = {
                    err = if (kind == AdaptiveKind.MOBILE) engine.ab.startAdaptive(AdaptiveKind.MOBILE, aMin.toIntOrNull() ?: 0, aMax.toIntOrNull() ?: 0,
                        (hours.toIntOrNull() ?: 0) * 3600)
                    else { val b = beaconS.toIntOrNull() ?: 0; engine.ab.startAdaptive(AdaptiveKind.BEACON, b, b, (beaconMin.toIntOrNull() ?: 0) * 60) }
                }) { Text(if (kind == AdaptiveKind.MOBILE) "Start adaptive pings" else "Start beacon") }
                else Button(onClick = { engine.ab.stop() }) { Text("STOP NOW") }
            }
            if (ab.adaptive != null && ab.autoRunning) Text("Next ping in ${ab.nextSendInS?.let { AdaptivePings.label(it) } ?: "?"} · ${ab.adaptiveNote ?: ""}" +
                (if (ab.adaptive == AdaptiveKind.MOBILE) " · ${ab.testedSquares} squares tested" else "") + " · ends in " +
                (ab.remainingS?.let { "${it / 3600}:${((it % 3600) / 60).toString().padStart(2, '0')}" } ?: "?"), color = Pal.ok, fontSize = 13.sp)
            ab.restartPin?.let { Text("Beacon restart PIN: $it" + (ab.restartsLeft?.let { n -> " · $n restarts left" } ?: ""), fontSize = 12.sp) }
            if (kind == null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(interval, { interval = it.filter(Char::isDigit) }, label = { Text("Interval s (≥ ${budget?.minIntervalS ?: 30})") },
                    singleLine = true, keyboardOptions = DigitsKeyboard, keyboardActions = doneActions(), modifier = Modifier.width(170.dp), enabled = !ab.autoRunning)
                OutlinedTextField(duration, { duration = it.filter(Char::isDigit) }, label = { Text("Duration min (≤ ${engine.ab.config.maxDurationS / 60})") },
                    singleLine = true, keyboardOptions = DigitsKeyboard, keyboardActions = doneActions(), modifier = Modifier.width(170.dp), enabled = !ab.autoRunning)
                if (!ab.autoRunning) Button(enabled = ready && !rxOnly && ab.peer != null && ab.peerConfirmed, onClick = {
                    err = engine.ab.startAuto(interval.toIntOrNull() ?: 0, (duration.toIntOrNull() ?: 0) * 60)
                }) { Text("Start session") }
                else Button(onClick = { engine.ab.stop() }) { Text("STOP NOW") }
            }
            if (ab.autoRunning && ab.adaptive == null) Text("Running every ${ab.effectiveIntervalS} s · next in ${ab.nextSendInS ?: "?"} s · ends in " +
                (ab.remainingS?.let { "${it / 60}:${(it % 60).toString().padStart(2, '0')}" } ?: "?"), color = Pal.ok)
            (err ?: ab.message)?.let { Text(it, fontSize = 12.sp) }
            Text("This session: sent ${ab.sent} · delivered (destination ACK) ${ab.delivered}" + (if (ab.lateAcks > 0) " (${ab.lateAcks} late)" else "") +
                " · relay observed only ${ab.relayObserved} · rejected by B ${ab.rejected} · no ACK after retries ${ab.noAck} · " +
                "not transmitted ${ab.notTransmitted} · unknown ${ab.unknown}", fontSize = 13.sp)
            if (!ab.autoRunning) LastTestResult(model)
            Text("“Sent” = handed to your radio; if the channel is busy it may transmit later. ACKs that arrive late are still matched.",
                fontSize = 11.sp, color = Pal.muted)
            Text("Only “delivered” (or B's own log) proves reception. “Relay observed” means a retransmission was heard; “no ACK” means delivery is unknown.",
                fontSize = 11.sp, color = Pal.muted)
            // Show more GUI (Visual detail): extra drawing only, from this session's own requests. Send, Start, STOP and the counts stay above.
            val all = remember(ab) { ab.session?.let { engine.store.testTx(it.id) }.orEmpty() }
            meshsurvey.ui.instruments.LayerPicker(model.visual, meshsurvey.ui.instruments.Panel.LINK_TEST) { model.saveVisual(it) }
            meshsurvey.ui.instruments.OptionalLayers(model.visual.effective(meshsurvey.ui.instruments.Panel.LINK_TEST),
                devices = {
                    val nodes by engine.nodes.collectAsState()
                    val peer = ab.peer
                    val bCard = peer?.let { p -> val n = nodes[p]
                        meshsurvey.ui.instruments.RadioCard("B", n?.longName ?: MeshEnums.nodeId(p), n?.hwModel?.let { MeshEnums.hwModelName(it).replace('_', ' ') },
                            null, null, null, null, null, note = "${MeshEnums.nodeId(p)} · as this radio last heard it" +
                                (n?.snr?.let { ", SNR ${fmt(it.toDouble(), 1)} dB" } ?: "") + (n?.hopsAway?.let { ", $it hop(s) away" } ?: "")) }
                        ?: meshsurvey.ui.instruments.RadioCard("B", "not chosen", null, null, null, null, null, null, note = "Choose Device B above.")
                    meshsurvey.ui.instruments.RadioCards(listOf(radioCard(engine, "A"), bCard), listOf(DualColors.textA, DualColors.textB))
                },
                history = { meshsurvey.ui.instruments.AckHistory(all.map { meshsurvey.ui.instruments.deliveryOf(it.status) }, trend = false) },
                trend = { meshsurvey.ui.instruments.AckHistory(all.map { meshsurvey.ui.instruments.deliveryOf(it.status) }, trend = true) },
                detail = { meshsurvey.ui.instruments.DeliveryDetails(all) { model.platform.formatTime(it) } })
            ab.session?.let { s ->
                val txs = remember(ab) { engine.store.testTx(s.id).takeLast(20).reversed() }
                txs.forEach { t ->
                    Text("#${t.seq} ${model.platform.formatTime(t.sentMs)} ${t.preset ?: ""} ${t.status}${t.routingError?.let { " ($it)" } ?: ""} · " +
                        (if (t.lat != null) "GPS ±${t.accuracyM?.let { fmt(it, 0) } ?: "?"} m" else "no fresh GPS fix"),
                        fontSize = 12.sp, fontFamily = MonoFamily)
                }
            }
        }
    }
}

/** Manual preset selection for testing. Nothing is changed without reviewing the full plan and confirming. */
@Composable
private fun PresetCard(model: UiModel) {
    val engine = model.engine
    val radio by engine.radioStatus.collectAsState()
    val change by engine.presetChange.collectAsState()
    var plan by remember { mutableStateOf<PresetPlan?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Test preset", fontWeight = FontWeight.Bold)
            Text("Radio is on ${radio.info.preset ?: "?"} · ${FrequencyCalc.from(radio.info).label}. Every measurement is tagged with the preset and frequency it was taken on.",
                fontSize = 12.sp)
            if (change == null) {
                Menu("Test on another preset…", Presets.selectable.map { p -> MeshEnums.preset(p) to { plan = engine.presets.plan(p) } })
                Text("Or change the preset yourself in the official app — MeshSurvey reads and records whatever the radio reports.",
                    fontSize = 11.sp, color = Pal.muted)
            } else Text("A temporary preset is open (see banner). Restore it before choosing another.", fontSize = 12.sp)
        }
    }
    plan?.let { p -> PresetPlanDialog(model, p) { plan = null } }
}

@Composable
private fun PresetPlanDialog(model: UiModel, plan: PresetPlan, onClose: () -> Unit) {
    val engine = model.engine
    var autoRestore by remember { mutableStateOf(true) }
    var understood by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onClose,
        title = { Text("Temporarily switch ${plan.currentName ?: "?"} → ${plan.targetName}?") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Before: ${plan.currentName} · ${plan.frequencyBefore.label}", fontSize = 13.sp)
                Text("After:  ${plan.targetName} · ${plan.frequencyAfter.label}", fontSize = 13.sp)
                plan.frequencyAfter.params?.let { Text(it.label, fontSize = 12.sp) }
                plan.budgetAcked?.let { Text("Test airtime on ${plan.targetName}: ~${it.airtimePerTransmissionMs.toInt()} ms per transmission; min spacing ${it.minIntervalS} s with ACK, " +
                    "${plan.budgetDirect?.minIntervalS ?: "?"} s direct-only", fontSize = 12.sp) }
                Text("Only use_preset and modem_preset are changed. Every other LoRa setting is preserved byte-for-byte, and the exact original " +
                    "configuration is saved on this device before anything is sent.", fontSize = 12.sp)
                plan.warnings.forEach { Text("• $it", fontSize = 12.sp) }
                plan.blockers.forEach { Text("✗ $it", fontSize = 12.sp, color = Pal.bad) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(autoRestore, { autoRestore = it })
                    Text("Go back to the radio's own preset automatically: when the timed test session ends, when you press Disconnect, " +
                        "and when you next connect if the radio was unplugged while still on the test preset. (Meshtastic saves every " +
                        "preset change in the radio, so a radio unplugged mid-test keeps the test preset until it is connected again.)", fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(understood, { understood = it })
                    Text("I understand my radio will reboot and leave my normal mesh until I restore it", fontSize = 12.sp)
                }
                err?.let { Text(it, color = Pal.bad, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(enabled = plan.canApply && understood, onClick = {
                err = engine.presets.apply(plan, autoRestore)
                if (err == null) onClose()
            }) { Text("Apply temporary preset") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } })
}

@Composable
private fun ReferenceRole(model: UiModel) {
    val engine = model.engine
    val rx by engine.testRxRecent.collectAsState()
    val ref by engine.referenceState.collectAsState()
    var msg by remember { mutableStateOf<String?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Device B — receive tests", fontWeight = FontWeight.Bold)
            val s = ref.session
            if (s == null) {
                Text("Start a session to take part. You'll get a 6-digit code to give to Device A's operator. Only tests with your code are " +
                    "recorded, and only while the session runs. This radio never transmits test traffic (unless you turn on DM answers below).", fontSize = 12.sp, color = Pal.muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(30 to "30 min", 120 to "2 h", 480 to "8 h").forEach { (min, label) ->
                        Button(onClick = { msg = engine.reference.start(min * 60) }) { Text("Start · $label") }
                    }
                }
            } else {
                Text("Participation code", fontSize = 12.sp)
                Text(s.refCode.toString().chunked(3).joinToString(" "), fontSize = 40.sp, fontWeight = FontWeight.Bold, fontFamily = MonoFamily)
                Text("Tell Device A's operator this code and your node ID ${engine.radio.info.myNodeNum?.let { MeshEnums.nodeId(it) } ?: "?"}. " +
                    "Ends in ${ref.remainingS?.let { "${it / 3600}:${((it % 3600) / 60).toString().padStart(2, '0')}" } ?: "?"}. " +
                    "Same preset and channel as Device A required (now ${engine.radio.info.preset ?: "?"}).", fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = { engine.reference.stop() }) { Text("Stop session") }
                    OutlinedButton(onClick = {
                        model.platform.saveLines("meshsurvey-${engine.deviceId}.bundle.json", "application/json",
                            { line -> Bundle.write(engine.store, engine.deviceId, engine.appVersion, engine.clock.wallMs(), out = line) }) { msg = it?.let { p -> "Saved $p — give this file to Device A" } }
                    }) { Text("Export my log for Device A") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val expTxB by model.station.shared.experimentalTx.collectAsState()
                Checkbox(ref.ackDms, { msg = engine.reference.setAckDms(it) }, enabled = expTxB)
                Text("Answer direct messages with their last 5 characters (manual ACK for senders without MeshSurvey). Only while a session " +
                    "runs, and turned off when it ends (a session started by an incoming test never answers); messages of 5 characters or fewer are never answered; ≥ 30 s apart per sender, ≤ 60 an hour. Each answer is a " +
                    "transmission. Off by default." + if (ref.acksSent > 0) " Sent: ${ref.acksSent}" else "", fontSize = 12.sp)
            }
            if (engine.source().name == "SIMULATED") {
                FilterChip(model.peerSendsTests, { model.peerSendsTests = !model.peerSendsTests }, { Text("Simulator: peer sends tests (reconnect)") })
            }
            msg?.let { Text(it, fontSize = 12.sp) }
            Text("Recorded ${ref.received} · ignored: ${ref.ignoredNoSession} outside a session, ${ref.ignoredWrongCode} with another code", fontSize = 13.sp)
            rx.take(20).forEach { r ->
                Text("${model.platform.formatTime(r.rxMs)} from ${MeshEnums.nodeId(r.fromNode)} #${r.seq} · ${r.preset ?: "?"} · " +
                    "RSSI ${r.rssi ?: "?"} · SNR ${r.snr?.let { fmt(it, 1) } ?: "?"} · hops ${r.hopStart?.let { hs -> r.hopLimit?.let { hs - it } } ?: "?"}",
                    fontSize = 12.sp, fontFamily = MonoFamily)
            }
        }
    }
}

@Composable
private fun CompareCard(model: UiModel) {
    val engine = model.engine
    var status by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    val sessions = remember(refresh) { engine.store.testSessions().filter { it.role == TestRole.A_SURVEY && it.originDevice == null } }
    var chosen by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<CompareResult?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Compare with Device B's log (after the survey, no over-the-air reporting)", fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = {
                    model.platform.openLines { file ->
                        if (file == null) return@openLines
                        val r = try { Bundle.import(file, engine.store, engine.deviceId, engine.clock.wallMs()) }
                            catch (e: Exception) { status = "Import failed: ${e.message}"; return@openLines }
                        if (r.error == null && !r.duplicateFile) model.bundleImportVersion++
                        status = when {
                            r.error != null -> r.error
                            r.duplicateFile -> "This file was already imported"
                            else -> "Imported from ${r.originDevice}: ${r.testRx} test receptions, ${r.observations} observations, ${r.windows} logging windows" +
                                (if (r.skippedRows > 0) " (${r.skippedRows} duplicate/invalid rows skipped)" else "")
                        }
                        refresh++
                    }
                }) { Text("Import Device B log…") }
                Menu(chosen?.let { id -> sessions.firstOrNull { it.id == id }?.let { "${model.platform.formatDateTime(it.startedMs)} ${it.mode}" } } ?: "Choose session",
                    sessions.map { s -> "${model.platform.formatDateTime(s.startedMs)} · ${s.mode} · ${s.preset ?: "?"} · ${s.deliveryMode ?: ""} · to ${MeshEnums.nodeId(s.peerNode)}" to { chosen = s.id } })
                Button(enabled = chosen != null, onClick = {
                    val sid = chosen!!
                    // B's windows and reference sessions are found from B's radio, not from its receptions, so a run B
                    // fully missed is still judged (MET-01); the same table colours the Map (GUI-02)
                    result = SessionCompare.forTests(engine.store, engine.store.testTx(sid), engine.ab.config.ackTimeoutS * 1000L)
                }) { Text("Compare") }
            }
            status?.let { Text(it, fontSize = 12.sp) }
            result?.let { r ->
                Text("Transmitted ${r.sent} · measured delivery ratio ${r.measuredDeliveryRatio?.let { fmt(it * 100, 0) + " %" } ?: "n/a (no B log coverage)"}",
                    fontWeight = FontWeight.Bold)
                r.directRatio?.let { Text("Heard straight from A: ${fmt(it * 100, 0)} % (copies that came through a repeater count as misses here)", fontSize = 12.sp) }
                Outcome.entries.forEach { o -> if (r.count(o) > 0) Text("${o.label}: ${r.count(o)}", fontSize = 12.sp) }
                r.rows.forEach { row ->
                    Text("#${row.tx.seq} ${model.platform.formatTime(row.tx.sentMs)} ${row.tx.preset ?: ""} A:${row.tx.status} → ${row.outcome.name}" +
                        (row.rx?.let { " · at B RSSI ${it.rssi ?: "?"} SNR ${it.snr?.let { s -> fmt(s, 1) } ?: "?"}" +
                            (if (row.outcome == Outcome.RELAYED_TO_B) " via repeater ~${it.relayByte?.toString(16)?.padStart(2, '0') ?: "?"}" else "") } ?: ""),
                        fontSize = 12.sp, fontFamily = MonoFamily)
                }
            }
        }
    }
}

/** Read status, change a few settings and reboot your own nodes over the mesh (remote admin). */
@Composable
private fun RemoteAdminCard(model: UiModel) {
    val engine = model.engine
    val ra by engine.remoteAdminState.collectAsState()
    val nodes by engine.nodes.collectAsState()
    val radio by engine.radioStatus.collectAsState()
    var idText by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var showEdit by remember { mutableStateOf(false) }
    var draft by remember(ra.target) { mutableStateOf(mapOf<meshsurvey.core.admin.RemoteField, Long>()) }
    var review by remember { mutableStateOf(false) }
    val store = model.station.store
    // Admin info pulls: what "Ask for first pull" requests. Battery is always free (from the node's own broadcasts).
    var first by remember { mutableStateOf(InfoPart.parse(store.getMeta("admin_first_pull"))) }
    var showParts by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(model.engine.clock.wallMs()) }
    LaunchedEffect(ra.target) { while (true) { now = model.engine.clock.wallMs(); kotlinx.coroutines.delay(1000) } }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Remote admin (your own nodes)", fontWeight = FontWeight.Bold)
            Text("Read a node's settings, change a few of them, or reboot it over the mesh. Works only on nodes with Meshtastic 2.5 or newer " +
                "that list this radio's public key under Security → Admin keys (set it once with the Meshtastic app). Each request is a short " +
                "encrypted transmission; only the settings listed under Change settings can be changed from here.", fontSize = 12.sp, color = Pal.muted)
            Text("MeshCore remote admin is not in this build yet.", fontSize = 11.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val choices = nodes.values.filter { it.num != radio.info.myNodeNum }.sortedBy { it.longName ?: "" }.take(40)
                Menu(ra.target?.let { t -> (nodes[t]?.longName ?: "") + " " + MeshEnums.nodeId(t) } ?: "Choose a node",
                    choices.map { n -> "${n.longName ?: n.shortName ?: ""} ${MeshEnums.nodeId(n.num)}" to { engine.remoteAdmin.setTarget(n.num); err = null } })
                OutlinedTextField(idText, { idText = it.trim() }, label = { Text("or node ID (!abcd1234)") }, singleLine = true, keyboardOptions = DoneKeyboard, keyboardActions = doneActions(), modifier = Modifier.width(190.dp))
                OutlinedButton(enabled = idText.isNotEmpty(), onClick = {
                    val n = MeshEnums.parseNodeId(idText)
                    if (n == null) err = "Not a node ID" else { engine.remoteAdmin.setTarget(n); err = null }
                }) { Text("Use ID") }
            }
            // What is already known first (read-only): battery from broadcasts, then anything the node answered.
            if (ra.target != null) {
                val st = ra.status
                Text(st?.batteryLine(now) ?: "Battery: not heard yet. Nodes broadcast it on their own, usually every 30 minutes.",
                    fontSize = 13.sp, color = if (st?.batteryLine(now) == null) Pal.muted else androidx.compose.ui.graphics.Color.Unspecified)
                st?.lines()?.forEach { Text(it, fontSize = 13.sp) }
                st?.updatedMs?.let { Text("Settings as reported at ${model.platform.formatTime(it)}", fontSize = 11.sp, color = Pal.muted) }
            }
            val ready = ra.target != null && radio.state == RadioState.READY
            val firstReq = InfoPart.requestsFor(first)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(enabled = ready && firstReq > 0, onClick = { err = engine.remoteAdmin.read(first) }) {
                    Text(if (ra.waiting > 0) "Waiting (${ra.waiting})…" else "Ask for first pull ($firstReq request${if (firstReq == 1) "" else "s"})")
                }
                OutlinedButton(enabled = ready, onClick = { err = engine.remoteAdmin.read() }) { Text("Ask for everything (4 requests)") }
                OutlinedButton(enabled = ra.target != null && ra.canReboot, onClick = { confirm = true }) { Text("Reboot…") }
            }
            TextButton(onClick = { showParts = !showParts }) { Text(if (showParts) "Hide the parts" else "Ask part by part, or change the first pull") }
            if (showParts) {
                Text("Each part is one short request. In a busy mesh, ask for only what you need; where it is quiet, ask for everything. " +
                    "Ticked parts are what \"Ask for first pull\" requests.", fontSize = 12.sp, color = Pal.muted)
                InfoPart.entries.forEach { part ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(checked = part in first, onCheckedChange = { on ->
                            first = if (on) first + part else first - part
                            store.setMeta("admin_first_pull", InfoPart.store(first))
                        })
                        Column(Modifier.weight(1f)) {
                            Text(part.label + (if (ra.status?.answered?.contains(part) == true) "  ✓ answered" else ""), fontSize = 13.sp)
                            Text(part.detail, fontSize = 11.sp, color = Pal.muted)
                        }
                        if (part.request() != null) {
                            val wait = if (ra.target != null) { now; engine.remoteAdmin.waitSeconds(part) } else 0
                            OutlinedButton(enabled = ready && wait == 0, onClick = { err = engine.remoteAdmin.read(setOf(part)) }) {
                                Text(if (wait > 0) "${wait} s" else "Ask")
                            }
                        }
                    }
                }
            }
            if (ra.target != null && !ra.canReboot) Text("Reboot and settings changes become available for a few minutes after the node answers any request.",
                fontSize = 11.sp, color = Pal.muted)
            if (ra.target != null && ra.sections.isNotEmpty()) {
                TextButton(onClick = { showEdit = !showEdit }) { Text(if (showEdit) "Hide settings changes" else "Change settings…") }
                if (showEdit) RemoteEditPanel(ra, draft, { draft = it }, onReview = { review = true })
            }
            if (ra.unconfirmed.isNotEmpty()) Text("Not checked yet: " + ra.unconfirmed.joinToString { "${it.field.label.lowercase()} → " +
                meshsurvey.core.admin.RemoteConfig.show(it.field, it.to) } + ". Read the node again to check.", fontSize = 11.sp, color = Pal.warn)
            (err ?: ra.message)?.let { Text(it, fontSize = 12.sp) }
        }
    }
    val t = ra.target
    if (review && t != null) {
        val edits = draft.map { (f, to) -> meshsurvey.core.admin.RemoteEdit(f, ra.sections[f.section]?.let { meshsurvey.core.admin.RemoteConfig.current(f, it) } ?: 0L, to) }
            .sortedBy { it.field.ordinal }
        val name = nodes[t]?.longName ?: ""
        AlertDialog(onDismissRequest = { review = false },
            title = { Text("Change ${edits.size} setting${if (edits.size == 1) "" else "s"} on $name ${MeshEnums.nodeId(t)}?") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                edits.forEach { e ->
                    Text("${e.field.label}: ${meshsurvey.core.admin.RemoteConfig.show(e.field, e.from)} → ${meshsurvey.core.admin.RemoteConfig.show(e.field, e.to)}",
                        fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    meshsurvey.core.admin.RemoteConfig.warning(e)?.let { Text(it, fontSize = 12.sp,
                        color = if (meshsurvey.core.admin.RemoteConfig.risky(e)) Pal.bad else Pal.warn) }
                }
                Text("Only these numbers change; every other setting stays as the node has it. Radio and role changes can restart the node. " +
                    "Read it again in a minute to check the change took.", fontSize = 12.sp, color = Pal.muted)
            } },
            confirmButton = { Button(onClick = {
                err = engine.remoteAdmin.change(t, edits); review = false
                if (err == null) draft = emptyMap()
            }) { Text("Send to ${nodes[t]?.shortName ?: MeshEnums.nodeId(t)}") } },
            dismissButton = { TextButton(onClick = { review = false }) { Text("Cancel") } })
    }
    if (confirm && t != null) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Reboot ${nodes[t]?.longName ?: ""} ${MeshEnums.nodeId(t)}?") },
        text = { Text("The node restarts after 5 s and is off the mesh for up to a minute. If it doesn't come back, someone may need to " +
            "reach it in person. At most one reboot per node every 10 minutes.") },
        confirmButton = { Button(onClick = { err = engine.remoteAdmin.reboot(t); confirm = false }) { Text("Reboot") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
}


/** The settings the node reported, each with a picker; changed ones are marked. Sending goes through a confirmation. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RemoteEditPanel(ra: meshsurvey.core.admin.RemoteAdminState, draft: Map<meshsurvey.core.admin.RemoteField, Long>,
                            onDraft: (Map<meshsurvey.core.admin.RemoteField, Long>) -> Unit, onReview: () -> Unit) {
    val rc = meshsurvey.core.admin.RemoteConfig
    Column(Modifier.fillMaxWidth().background(Pal.overlay, androidx.compose.foundation.shape.RoundedCornerShape(6.dp)).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Current values are what the node reported. Pick a new value to change it; nothing is sent until you confirm.",
            fontSize = 12.sp, color = Pal.muted)
        meshsurvey.core.admin.RemoteField.entries.groupBy { it.part }.forEach { (part, fields) ->
            val raw = ra.sections[fields.first().section]
            if (raw == null) { Text("${part.label}: read them first to change them", fontSize = 12.sp, color = Pal.muted); return@forEach }
            Text(part.label, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            fields.forEach { f ->
                val now = rc.current(f, raw)
                val pick = draft[f]
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(f.label, fontSize = 13.sp)
                        Text("now ${rc.show(f, now)}" + (pick?.let { " → ${rc.show(f, it)}" } ?: ""), fontSize = 11.sp,
                            color = if (pick != null) Pal.warn else Pal.muted, fontWeight = if (pick != null) FontWeight.Bold else null)
                    }
                    Menu(pick?.let { rc.show(f, it) } ?: "Keep", listOf("Keep (${rc.show(f, now)})" to { onDraft(draft - f) }) +
                        rc.choices(f).filter { it != now }.map { v -> rc.show(f, v) to { onDraft(draft + (f to v)) } })
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(enabled = draft.isNotEmpty() && ra.canChange, onClick = onReview, modifier = Modifier.heightIn(min = Dimens.touch)) {
                Text(if (draft.isEmpty()) "Review changes" else "Review ${draft.size} change${if (draft.size == 1) "" else "s"}…")
            }
            if (draft.isNotEmpty()) TextButton(onClick = { onDraft(emptyMap()) }) { Text("Clear") }
        }
        if (draft.isNotEmpty() && !ra.canChange) Text("The node's session key has expired. Ask it for its settings again, then review.",
            fontSize = 11.sp, color = Pal.warn)
    }
}
