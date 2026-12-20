package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.fleet.Fleet
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.radio.RadioState
import meshsurvey.core.toolkit.Diagnostics
import meshsurvey.core.toolkit.RadioSnapshot

/**
 * Field Edition diagnostics report: a check-up of the app, radio settings, logging, GPS, noise and nearby nodes, each with a
 * verdict, and the whole thing as text to copy or save when asking someone for help. Nothing is sent; positions and keys are
 * never included, node names and IDs only when switched on.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiagnosticsScreen(model: UiModel) {
    val e = model.engine
    val st by e.radioStatus.collectAsState()
    val stats by e.stats.collectAsState()
    val nodes by e.nodes.collectAsState()
    val fix by e.fix.collectAsState()
    val noise by e.noise.flow.collectAsState()
    val events by e.events.collectAsState()
    val recent by e.recent.collectAsState()
    val demo = model.diagnosticsDemo
    var ids by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val clip = LocalClipboardManager.current
    val nowMs = e.clock.wallMs()
    val time = model.platform.formatDateTime(nowMs)

    val input = if (demo) Diagnostics.demo(time) else {
        val i = st.info
        val all = Fleet.rows(nodes.values, nowMs / 1000, onlyInfrastructure = false, myNum = i.myNodeNum)
        val infra = Fleet.summary(Fleet.rows(nodes.values, nowMs / 1000, onlyInfrastructure = true, myNum = i.myNodeNum))
        Diagnostics.Input(
            app = "MeshSurvey ${e.edition} ${e.appVersion}" + if (meshsurvey.core.toolkit.BuildVariant.toolkitPrealpha) " (Field Edition pre-alpha)" else "",
            platform = model.platform.platformName, time = time,
            connected = st.state == RadioState.READY, radioState = st.state.name, radioDetail = st.detail,
            hardware = i.hwModel?.let { MeshEnums.hwModelName(it).replace('_', ' ') }, link = i.linkKind?.name?.lowercase()?.replace('_', ' '),
            settings = if (st.state == RadioState.READY) RadioSnapshot.fields(i) else emptyList(), stats = stats,
            gpsLine = fix?.let { f -> listOfNotNull(f.source.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() },
                f.accuracyM?.let { "±${it.toInt()} m" }, "${((nowMs - f.wallMs) / 1000).coerceAtLeast(0)} s old").joinToString(", ") },
            gpsHasFix = fix?.let { nowMs - it.wallMs < 120_000 } == true,
            noiseSupported = noise.supported, noiseFloorDbm = noise.last?.noiseFloorDbm,
            nodesKnown = all.size, nodesHeardLastHour = all.count { (it.ageS ?: Long.MAX_VALUE) <= 3600 },
            fleetProblems = infra.problems, fleetWatch = infra.watch, events = events)
    }
    val checks = Diagnostics.checks(input)
    val report = Diagnostics.report(input, ids)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("14 / " + (if (demo) "DEMO · MADE-UP RADIO" else "A CHECK-UP YOU CAN SHARE · NOTHING SENT"), fontFamily = MonoFamily,
                    fontSize = 12.sp, color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("DIAGNOSTICS REPORT", style = Condensed, fontSize = 28.sp, maxLines = 2, color = MaterialTheme.colorScheme.onSurface)
            }
            if (demo) GearLamp("SIMULATED", StageInk.tx)
        }
        Text("Checks the radio's settings, logging, GPS, noise and the nodes around it, then writes it all up as text you can send " +
            "to whoever is helping you.", fontSize = 14.sp)
        val bad = checks.count { it.level == Diagnostics.Level.BAD }; val warn = checks.count { it.level == Diagnostics.Level.WARN }
        // Ring with its three readouts stacked beside it, so they stay together on a narrow phone.
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            HealthRing(bad, warn, checks.count { it.level == Diagnostics.Level.OK })
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GearReadout("Problems", "$bad", if (bad > 0) Pal.bad else MaterialTheme.colorScheme.onSurface, width = 100.dp)
                GearReadout("To check", "$warn", if (warn > 0) Pal.warn else MaterialTheme.colorScheme.onSurface, width = 100.dp)
                GearReadout("Fine", "${checks.count { it.level == Diagnostics.Level.OK }}", width = 100.dp)
            }
        }
        val series = if (demo) DiagDemo.series(nowMs) else DiagDemo.build(
            recent.filter { it.snr != null }.sortedBy { it.rxMs }.takeLast(200).map { it.rxMs to it.snr!!.toFloat() },
            recent.filter { it.rssi != null }.sortedBy { it.rxMs }.takeLast(200).map { it.rxMs to it.rssi!!.toFloat() },
            noise.samples.filter { it.valid && it.noiseDbm != null }.takeLast(200).map { it.ms to it.noiseDbm!!.toFloat() })
        GearPanel("X0", "LIVE GRAPHS") {
            ScrubGraph(series, nowMs) { ms -> val sec = ms / 1000; if (sec < 90) "$sec s ago" else "${sec / 60} min ago" }
        }
        GearPanel("X1", "CHECKS · TAP ONE TO SEE WHAT IT MEANS") {
            var open by remember { mutableStateOf<String?>(null) }
            // Checks that are fine sit behind one line, so the page is the problems first and stays about one scroll long.
            var showFine by remember { mutableStateOf(false) }
            val fine = checks.count { it.level == Diagnostics.Level.OK }
            val noiseNow = input.noiseFloorDbm
            checks.filter { showFine || it.level != Diagnostics.Level.OK }.forEach { c ->
                val tone = when (c.level) { Diagnostics.Level.BAD -> Pal.bad; Diagnostics.Level.WARN -> Pal.warn; Diagnostics.Level.OK -> Pal.ok; Diagnostics.Level.INFO -> Pal.muted }
                val isOpen = open == c.title
                Column(Modifier.fillMaxWidth().clickable { open = if (isOpen) null else c.title }
                    .then(if (isOpen) Modifier.fieldWell() else Modifier).padding(vertical = 4.dp, horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.padding(top = 4.dp)) { Led(tone, 10.dp) }
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(c.title, style = Condensed, fontSize = 15.sp, modifier = Modifier.weight(1f))
                                Text(c.level.tag, fontFamily = MonoFamily, fontSize = 10.sp, color = tone)
                            }
                            Text(c.detail, fontSize = 13.sp, color = Pal.muted)
                        }
                    }
                    if (isOpen) ExplainDiagram(c, noiseNow)
                }
            }
            if (fine > 0) TextButton(onClick = { showFine = !showFine }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                Text(if (showFine) "Hide the $fine checks that are fine" else "Show the $fine checks that are fine")
            }
        }
        GearPanel("X2", "THE REPORT", foldedSummary = "Copy it, save it, or ask AI to explain it. Names and IDs are left out unless you choose otherwise.") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GearPill("Leave out names and IDs", !ids) { ids = false }; GearPill("Include names and IDs", ids) { ids = true }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { clip.setText(AnnotatedString(report)); msg = "Copied" }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Copy") }
                OutlinedButton(onClick = {
                    model.platform.saveText("meshsurvey-diagnostics.txt", "text/plain", report) { p -> msg = p?.let { "Saved $it" } ?: "Not saved" }
                }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Save as text") }
                OutlinedButton(onClick = { model.aiLookOver = AiAsk { withIds -> Diagnostics.report(input, withIds) } },
                    modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Ask AI to explain") }
                OutlinedButton(onClick = { model.diagnosticsDemo = !demo }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                    Text(if (demo) "Leave the demo" else "Show a demo")
                }
            }
            msg?.let { Text(it, fontSize = 12.sp, color = Pal.muted) }
            SelectionContainer {
                Text(report, fontFamily = MonoFamily, fontSize = 11.sp, modifier = Modifier.fillMaxWidth()
                    .background(Pal.overlay.copy(alpha = 0.4f), RoundedCornerShape(4.dp)).padding(10.dp))
            }
        }
        Text("Positions and keys are never in the report. Read it before you send it anywhere.", fontSize = 12.sp, color = Pal.muted)
    }
}
