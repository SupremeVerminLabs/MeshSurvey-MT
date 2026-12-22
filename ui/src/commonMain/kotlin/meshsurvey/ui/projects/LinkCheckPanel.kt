package meshsurvey.ui.projects

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.projects.DirectionReview
import meshsurvey.core.projects.LinkCheck
import meshsurvey.core.projects.LinkRoute
import meshsurvey.core.projects.LinkRun
import meshsurvey.core.projects.Project
import meshsurvey.core.util.newId
import meshsurvey.ui.Button
import meshsurvey.ui.Condensed
import meshsurvey.ui.Dimens
import meshsurvey.ui.GearPanel
import meshsurvey.ui.GearPill
import meshsurvey.ui.MonoFamily
import meshsurvey.ui.OutlinedButton
import meshsurvey.ui.Pal
import meshsurvey.ui.StageInk
import meshsurvey.ui.TextButton
import meshsurvey.ui.UiModel

/**
 * Two-way link check: name the three places, add completed runs (from a recorded link test, or typed in), and see each of
 * the six directions judged on its own. Until the first real run, a made-up example shows; it never joins the project.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LinkCheckPanel(model: UiModel, p: Project) {
    val st = model.projects
    val nowMs = model.station.clock.wallMs()
    val real = p.runs.filter { !it.simulated }
    val example = real.isEmpty() && !st.demo
    val (exRoute, exRuns) = remember { LinkCheck.example(nowMs) }
    val route = if (example) (p.route?.takeIf { LinkCheck.route(it) != null } ?: exRoute) else p.route
    val runs = if (example) exRuns else p.runs
    val groups = LinkCheck.groups(runs)
    var groupIx by remember(p.id, groups.size) { mutableStateOf(groups.size - 1) }
    val group = groups.getOrNull(groupIx)
    var minimum by remember { mutableStateOf(LinkCheck.DEFAULT_MINIMUM) }
    var goal by remember { mutableStateOf(LinkCheck.DEFAULT_GOAL) }
    val report = if (route != null && group != null) LinkCheck.review(p.id, route, group, runs, minimum, goal) else null
    var showReport by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }

    RouteForm(model, p)
    GearPanel("L1", if (example) "EXAMPLE · MADE-UP RUNS" else "SIX DIRECTIONS") {
        if (example) Text("This example shows how the check reads. It disappears when you add your first real run and never joins your project.",
            fontSize = 13.sp, color = StageInk.tx)
        if (groups.size > 1) {
            Text("ONE CONTROLLED EXPERIMENT AT A TIME", style = Condensed, fontSize = 11.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                groups.forEachIndexed { i, g -> GearPill(g.label.ifBlank { "(no labels)" }, i == groupIx) { groupIx = i } }
            }
        } else group?.let { Text(it.label, fontSize = 13.sp, color = Pal.muted) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Each run needs at least", fontSize = 13.sp, color = Pal.muted)
            listOf(5, 10, 20).forEach { m -> GearPill("$m sent", minimum == m) { minimum = m } }
            Text("Goal", fontSize = 13.sp, color = Pal.muted)
            listOf(50, 80, 90).forEach { g -> GearPill("$g %", goal == g) { goal = g } }
        }
        if (route == null || report == null) Text(if (route == null) "Name three different places above to see the check." else "Add a run to start.",
            fontSize = 13.sp, color = Pal.muted)
        else {
            Text("BOTH ENDS DIRECTLY", style = Condensed, fontSize = 11.sp, color = Pal.muted)
            report.rows.take(2).forEach { DirectionRow(it, LinkCheck.label(it.direction, route)) }
            Verdict(report.endToEnd, false)
            Text("THROUGH THE RELAY, LEG BY LEG", style = Condensed, fontSize = 11.sp, color = Pal.muted)
            report.rows.drop(2).forEach { DirectionRow(it, LinkCheck.label(it.direction, route)) }
            Verdict(report.viaLegs, true)
            Text("A direction passes only when at least two qualifying runs all reach the goal. All four legs passing doesn't show which way a packet went, nor that it got from end to end.",
                fontSize = 12.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showReport = !showReport }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text(if (showReport) "Hide report" else "Preview report") }
            }
            if (showReport) {
                val json = LinkCheck.reportJson(report, if (example) "example" else if (runs.any { it.testSessionId == null }) "manual and recorded" else "recorded")
                Text("This is the whole file. It has counts, thresholds and results only: no place names, setup or protocol. Check the numbers don't give anything away.",
                    fontSize = 12.sp, color = Pal.muted)
                SelectionContainer { Text(json, fontFamily = MonoFamily, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().background(Pal.overlay.copy(alpha = 0.4f)).padding(8.dp)) }
                OutlinedButton(onClick = { model.platform.saveText("meshsurvey-link-check.json", "application/json", json) { msg = it?.let { p -> "Saved $p" } ?: "Not saved" } },
                    modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Save report") }
            }
        }
        msg?.let { Text(it, fontSize = 12.sp, color = Pal.muted) }
    }
    if (!st.demo && LinkCheck.route(p.route) != null) AddRun(model, p, group.takeIf { !example }, report?.takeIf { !example }?.let { LinkCheck.nextToFill(it) })
    if (!example && real.isNotEmpty()) RunList(model, p, route)
}

@Composable
private fun RouteForm(model: UiModel, p: Project) {
    val st = model.projects
    var home by remember(p.id) { mutableStateOf(p.route?.home ?: "") }
    var relay by remember(p.id) { mutableStateOf(p.route?.relay ?: "") }
    var dest by remember(p.id) { mutableStateOf(p.route?.destination ?: "") }
    val r = LinkRoute(home, relay, dest)
    GearPanel("L0", "THE THREE PLACES") {
        Text("Private labels: they stay on this device and are never in a shared report.", fontSize = 12.sp, color = Pal.muted)
        OutlinedTextField(home, { home = it.take(40) }, label = { Text("Where you are (home)") }, singleLine = true, enabled = !st.demo, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(dest, { dest = it.take(40) }, label = { Text("Who you want to reach") }, singleLine = true, enabled = !st.demo, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(relay, { relay = it.take(40) }, label = { Text("A possible relay between") }, singleLine = true, enabled = !st.demo, modifier = Modifier.fillMaxWidth())
        if (!st.demo) Button(onClick = { st.update(p.copy(route = LinkRoute(home.trim(), relay.trim(), dest.trim()))) },
            enabled = LinkCheck.route(r) != null && r != p.route, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Save places") }
        if (home.isNotBlank() && relay.isNotBlank() && dest.isNotBlank() && LinkCheck.route(r) == null) Text("Use three different names.", fontSize = 12.sp, color = Pal.bad)
    }
}

@Composable
private fun DirectionRow(r: DirectionReview.Row, label: String) {
    val c = when (r.state) {
        DirectionReview.State.MET -> Pal.ok
        DirectionReview.State.MIXED, DirectionReview.State.REPEAT -> Pal.warn
        DirectionReview.State.BELOW_GOAL -> Pal.bad
        else -> Pal.muted
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(10.dp).background(c, CircleShape))
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(LinkCheck.stateText(r.state) + " · ${r.met} of ${r.eligible} qualifying run(s) met it" +
                (if (r.sent > 0) " · ${r.received}/${r.sent} received" else "") + (if (r.excluded > 0) " · ${r.excluded} left out" else ""),
                fontSize = 12.sp, color = Pal.muted)
        }
    }
}

@Composable
private fun Verdict(v: DirectionReview.Verdict, legs: Boolean) {
    val c: Color = when (v) { DirectionReview.Verdict.MET -> Pal.ok; DirectionReview.Verdict.MISSED -> Pal.bad; else -> Pal.warn }
    Text(LinkCheck.verdictText(v, legs), fontSize = 13.sp, color = c, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.background(c.copy(alpha = 0.1f), RoundedCornerShape(3.dp)).padding(horizontal = 8.dp, vertical = 4.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddRun(model: UiModel, p: Project, group: LinkCheck.Group?, next: DirectionReview.Direction?) {
    val st = model.projects
    val route = p.route ?: return
    var dir by remember(p.id, next) { mutableStateOf(next ?: DirectionReview.Direction.HOME_DESTINATION) }
    var protocol by remember(p.id) { mutableStateOf(group?.protocol ?: "Meshtastic") }
    var setup by remember(p.id) { mutableStateOf(group?.setup ?: "") }
    var placement by remember(p.id) { mutableStateOf(group?.placement ?: "") }
    var sent by remember { mutableStateOf("") }
    var got by remember { mutableStateOf("") }
    var complete by remember { mutableStateOf(true) }
    var fromTest by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    GearPanel("L2", "ADD A COMPLETED RUN") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DirectionReview.Direction.entries.forEach { d -> GearPill(LinkCheck.label(d, route), dir == d) { dir = d } }
        }
        if (next != null) TextButton(onClick = { dir = next }) { Text("Prepare the next missing direction") }
        OutlinedTextField(protocol, { protocol = it.take(20) }, label = { Text("Protocol") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(setup, { setup = it.take(80) }, label = { Text("Setup held the same (preset, antennas, boards)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(placement, { placement = it.take(60) }, label = { Text("Placement (same words = same experiment)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GearPill("Type the counts", !fromTest) { fromTest = false }
            GearPill("From a recorded link test", fromTest) { fromTest = true }
        }
        val g = LinkCheck.Group(protocol.trim(), setup.trim(), placement.trim())
        fun add(r: LinkRun) {
            if (p.runs.any { it.id == r.id }) { err = "That test is already in the check."; return }
            st.update(p.copy(runs = p.runs + r)); err = null; sent = ""; got = ""
        }
        if (!fromTest) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(sent, { sent = it.filter(Char::isDigit).take(7) }, label = { Text("Known sends") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(150.dp))
                OutlinedTextField(got, { got = it.filter(Char::isDigit).take(7) }, label = { Text("Received (unique)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(170.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(complete, { complete = it }); Text("Listened for the whole run", fontSize = 13.sp)
            }
            Text("Typed counts are kept as your report, marked as typed in.", fontSize = 12.sp, color = Pal.muted)
            Button(onClick = {
                val s = sent.toIntOrNull(); val r = got.toIntOrNull()
                err = when {
                    s == null || s <= 0 -> "Type how many were sent."
                    r == null -> "Type how many arrived."
                    r > s -> "More received than sent: check the counts."
                    else -> null
                }
                if (err == null) add(LinkRun(newId(), model.station.clock.wallMs(), dir, g.protocol, g.setup, g.placement, s, r!!, complete))
            }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Add run") }
        } else {
            val store = model.station.store
            val tests = remember(model.dataTick) { store.testSessions().filter { it.endedMs != null }.sortedByDescending { it.startedMs }.take(10) }
            if (tests.isEmpty()) Text("No finished link tests on this device yet. Run one on Link test, then come back.", fontSize = 13.sp, color = Pal.muted)
            tests.forEach { t ->
                val run = remember(t.id, dir, g) { store.testTx(t.id).let { txs -> LinkCheck.fromTest(t, txs, dir, g, cmp =
                    if (t.deliveryMode == meshsurvey.core.model.DeliveryMode.DIRECT_ONLY) meshsurvey.core.abtest.SessionCompare.forTests(store, txs) else null) } }
                val direct = t.deliveryMode == meshsurvey.core.model.DeliveryMode.DIRECT_ONLY
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(model.platform.formatDateTime(t.startedMs) + (run?.let { " · ${it.received}/${it.knownSends} " + (if (direct) "in the other end's log" else "confirmed") }
                        ?: if (direct) " · direct only: nothing confirms these sends. Import the other end's log to count them" else " · this app only received: send count unknown"),
                        fontSize = 13.sp, modifier = Modifier.weight(1f))
                    if (run != null) TextButton(onClick = { add(run) }) { Text("Use") }
                }
            }
        }
        err?.let { Text(it, fontSize = 12.sp, color = Pal.bad) }
    }
}

@Composable
private fun RunList(model: UiModel, p: Project, route: LinkRoute?) {
    val st = model.projects
    GearPanel("L3", "RUNS") {
        p.runs.filter { !it.simulated }.sortedByDescending { it.ms }.forEach { r ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${model.platform.formatDateTime(r.ms)} · " + (route?.let { LinkCheck.label(r.direction, it) } ?: r.direction.name) +
                    " · ${r.received}/${r.knownSends ?: "?"} · ${r.source}" + if (!r.completeWindow) " · incomplete" else "",
                    fontSize = 12.sp, modifier = Modifier.weight(1f))
                if (!st.demo) TextButton(onClick = { st.update(p.copy(runs = p.runs.filterNot { it.id == r.id })) }) { Text("Remove") }
            }
        }
    }
}
