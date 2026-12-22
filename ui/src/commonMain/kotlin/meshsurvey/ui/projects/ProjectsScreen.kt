package meshsurvey.ui.projects

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.radio.RadioState
import meshsurvey.core.fleet.Deployments
import meshsurvey.core.fleet.Passport
import meshsurvey.core.projects.Experience
import meshsurvey.core.projects.LinkCheck
import meshsurvey.core.projects.Project
import meshsurvey.core.projects.ProjectBundle
import meshsurvey.core.projects.ProjectGuide
import meshsurvey.core.projects.Projects
import meshsurvey.ui.photoToJpeg
import meshsurvey.ui.Button
import meshsurvey.ui.Condensed
import meshsurvey.ui.Dimens
import meshsurvey.ui.GearLamp
import meshsurvey.ui.GearPanel
import meshsurvey.ui.GearPill
import meshsurvey.ui.GearReadout
import meshsurvey.ui.MonoFamily
import meshsurvey.ui.OutlinedButton
import meshsurvey.ui.Pal
import meshsurvey.ui.StageInk
import meshsurvey.ui.Tab
import meshsurvey.ui.TextButton
import meshsurvey.ui.UiModel

/**
 * Projects: one record for one goal across the app. Opens on the start choices when there is no project yet; a project page
 * shows exactly one suggested next step, its surveys, its installs, the two-way link check and the coverage replay.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectsScreen(model: UiModel) {
    val st = model.projects
    val p = st.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("14 / " + if (st.demo) "DEMO · MADE-UP PROJECT, NOT SAVED" else "KEPT ON THIS DEVICE", fontFamily = MonoFamily, fontSize = 12.sp,
                    color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("PROJECTS", style = Condensed, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface)
            }
            if (st.demo) GearLamp("SIMULATED", StageInk.tx)
        }
        if (st.recovered) Text("The last save of your projects couldn't be read, so the copy before it was opened. Nothing else changed.",
            fontSize = 13.sp, color = Pal.warn)
        Picker(model)
        if (p == null || st.showStart) StartPanel(model)
        if (p != null) ProjectPage(model, p)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Picker(model: UiModel) {
    val st = model.projects
    var adding by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        st.list.filter { !it.archived }.sortedByDescending { it.openedMs }.forEach { pr ->
            GearPill(pr.title, !st.demo && st.currentId == pr.id) { st.select(pr.id); st.section = "home" }
        }
        GearPill("+ New project", adding) { adding = !adding }
        GearPill(if (st.demo) "Leave the demo" else "Demo", st.demo) { st.demo = !st.demo; st.section = "home" }
    }
    if (adding) NewProjectForm(onCancel = { adding = false }) { t, g -> st.create(t, g); adding = false; st.showStart = false }
}

@Composable
private fun NewProjectForm(onCancel: () -> Unit, onCreate: (String, String) -> Unit) {
    var title by remember { mutableStateOf("") }
    var goal by remember { mutableStateOf("") }
    GearPanel("P1", "NEW PROJECT") {
        OutlinedTextField(title, { title = it.take(80) }, label = { Text("Name (for example: Reach the cabin)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(goal, { goal = it.take(Projects.MAX_TEXT) }, label = { Text("What should it answer? (optional)") }, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onCreate(title, goal) }, enabled = title.isNotBlank(), modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Create") }
            OutlinedButton(onClick = onCancel, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Cancel") }
        }
    }
}

/** I'm new / Connect my radio / Resume project, and three of ten interests. Every step can be skipped. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StartPanel(model: UiModel) {
    val st = model.projects
    var exp by remember { mutableStateOf<Experience?>(null) }
    val picked = remember { mutableStateOf(listOf<String>()) }
    GearPanel("S1", "START HERE", right = { if (st.current != null) TextButton(onClick = { st.showStart = false }) { Text("Close") } }) {
        Text("One question to build around: can I reach the people I care about with what I already own? Pick where you are; " +
            "you can skip any step and switch back to explanations later.", fontSize = 14.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Experience.entries.forEach { e -> GearPill(e.label, exp == e) { exp = e } }
            GearPill("Resume a project", false) { st.showStart = false; st.list.filter { !it.archived }.maxByOrNull { it.openedMs }?.let { st.select(it.id) } }
        }
        if (exp == Experience.HAVE_RADIO) Text("Connect it on Radios. Connecting only reads what the radio is; nothing is sent or changed.", fontSize = 13.sp, color = Pal.muted)
        if (exp != null) {
            Text("PICK UP TO THREE (OPTIONAL)", style = Condensed, fontSize = 11.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ProjectGuide.INTERESTS.forEach { i ->
                    val on = i.id in picked.value
                    GearPill(i.label, on) { picked.value = if (on) picked.value - i.id else (picked.value + i.id).takeLast(3) }
                }
            }
            if (picked.value.isNotEmpty()) ProjectGuide.lessons(picked.value).take(picked.value.size).forEach { l ->
                Text("• ${l.label}: ${l.lesson}", fontSize = 13.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val p = st.create(if ("reach" in picked.value || picked.value.isEmpty()) "Reach someone" else ProjectGuide.INTERESTS.first { it.id == picked.value.first() }.label, "")
                    st.update(p.copy(experience = exp, interests = picked.value)); st.showStart = false
                    if (exp == Experience.HAVE_RADIO) model.tabRequest = Tab.SETUP
                }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Start a project") }
                TextButton(onClick = { st.showStart = false; if (exp == Experience.HAVE_RADIO) model.tabRequest = Tab.SETUP }) { Text("Skip") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProjectPage(model: UiModel, p: Project) {
    val st = model.projects
    val nowMs = model.station.clock.wallMs()
    val rs by model.engine.radioStatus.collectAsState()
    val liveNodes by model.engine.nodes.collectAsState()
    // the demo uses the made-up node list, as the passport demo does
    val nodes = if (st.demo) remember { meshsurvey.core.fleet.Fleet.demoNodes(nowMs / 1000).associateBy { it.num } } else liveNodes
    val sites = remember(p.id, st.demo, model.dataTick) { st.deployments().filter { it.projectId == p.id } }
    val receiver = if (st.demo) null else Deployments.Receiver(rs.state == RadioState.READY, model.engine.openWindow(nowMs)?.startMs)
    val needLook = sites.filter { d -> Deployments.reminders(d, d.nodeNum?.let(nodes::get), nowMs, receiver = receiver).any { it.bad } }.map { it.name }
    val changed = sites.filter { Passport.latest(it) != null && Passport.differences(it).isNotEmpty() }.map { it.name }
    val group = LinkCheck.groups(p.runs).lastOrNull()
    val report = if (p.route != null && group != null) LinkCheck.review(p.id, p.route!!, group, p.runs) else null
    val sessions = remember(p.sessionIds) { p.sessionIds.size }
    val step = ProjectGuide.next(p, ProjectGuide.Facts(rs.state == RadioState.READY, sessions, changed, needLook, report,
        { d -> p.route?.let { LinkCheck.label(d, it) } ?: d.name }, LinkCheck.route(p.route) != null))

    GearPanel("P2", p.title.uppercase()) {
        val full = st.section == "home"
        if (full && p.goal.isNotBlank()) Text(p.goal, fontSize = 14.sp)
        if (full) Column(Modifier.fillMaxWidth().background(StageInk.rx.copy(alpha = 0.1f), RoundedCornerShape(4.dp))
            .border(1.dp, StageInk.rx.copy(alpha = 0.5f), RoundedCornerShape(4.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("NEXT STEP", style = Condensed, fontSize = 11.sp, color = StageInk.rx)
            Text(step.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (step.target != ProjectGuide.Target.NONE) Button(onClick = { go(model, step.target) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Go") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GearPill("Overview", st.section == "home") { st.section = "home" }
            GearPill("Link check", st.section == "link") { st.section = "link" }
            GearPill("Coverage replay", st.section == "replay") { st.section = "replay" }
            GearPill("Start choices", st.showStart) { st.showStart = !st.showStart }
        }
    }
    when (st.section) {
        "link" -> LinkCheckPanel(model, p)
        "replay" -> ReplayPanel(model, p)
        else -> {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GearReadout("Surveys", "${p.sessionIds.size}", width = 90.dp)
                GearReadout("Installs", "${sites.size}", width = 90.dp)
                GearReadout("Need a look", "${needLook.size}", if (needLook.isNotEmpty()) Pal.bad else MaterialTheme.colorScheme.onSurface, width = 100.dp)
                GearReadout("Link runs", "${p.runs.count { !it.simulated }}", width = 90.dp)
            }
            SessionsCard(model, p)
            GearPanel("P3", "INSTALLS (REPEATER PASSPORT)") {
                if (sites.isEmpty()) Text("No installs in this project yet. Record one when you put a node up: what went where, and every visit since.", fontSize = 13.sp, color = Pal.muted)
                sites.take(6).forEach { d -> Text("• ${d.name}" + (Passport.latest(d)?.let { " · R${it.n}" } ?: " · no confirmed install") +
                    (if (d.name in needLook) " · needs a look" else "") + (if (d.name in changed) " · plan changed" else ""), fontSize = 13.sp) }
                Button(onClick = { model.passportProject = p.id; model.deploymentsDemo = st.demo; model.tabRequest = Tab.DEPLOYMENTS },
                    modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Open the passport") }
            }
            FilesCard(model, p)
        }
    }
}

internal fun go(model: UiModel, t: ProjectGuide.Target) {
    when (t) {
        ProjectGuide.Target.RADIOS -> model.tabRequest = Tab.SETUP
        ProjectGuide.Target.SURVEY -> model.tabRequest = Tab.MAP
        ProjectGuide.Target.LINK_CHECK -> model.projects.section = "link"
        ProjectGuide.Target.LINK_TEST -> model.tabRequest = Tab.TEST
        ProjectGuide.Target.PASSPORT -> { model.passportProject = model.projects.current?.id; model.deploymentsDemo = model.projects.demo; model.tabRequest = Tab.DEPLOYMENTS }
        ProjectGuide.Target.REPLAY -> model.projects.section = "replay"
        ProjectGuide.Target.PREDICTION -> { model.tabRequest = Tab.MAP; model.openPrediction = true }
        ProjectGuide.Target.TOOLS -> model.tabRequest = Tab.HOME
        ProjectGuide.Target.NONE -> {}
    }
}

@Composable
private fun SessionsCard(model: UiModel, p: Project) {
    val st = model.projects
    val store = model.station.store
    val all = remember(st.list, model.dataTick) { store.sessions().sortedByDescending { it.startedMs } }
    val byId = all.associateBy { it.id }
    val unfiled = remember(all, st.list) { Projects.unfiled(all.map { it.id }, st.list).take(8) }
    val fmt = model.platform::formatDateTime
    GearPanel("P4", "SURVEYS IN THIS PROJECT") {
        Text("A survey stays in your log either way; adding it here only links it to the project.", fontSize = 12.sp, color = Pal.muted)
        if (p.sessionIds.isEmpty()) Text("None yet.", fontSize = 13.sp, color = Pal.muted)
        p.sessionIds.forEach { id ->
            val s = byId[id]
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s?.let { "${fmt(it.startedMs)} · " + (it.endedMs?.let { e -> "${(e - it.startedMs) / 60_000} min" } ?: "still recording") } ?: "Survey not on this device ($id)",
                    fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!st.demo) TextButton(onClick = { st.save(Projects.detach(st.list, p.id, id)) }) { Text("Remove") }
            }
        }
        if (!st.demo && unfiled.isNotEmpty()) {
            Text("RECENT SURVEYS IN NO PROJECT", style = Condensed, fontSize = 11.sp, color = Pal.muted)
            unfiled.forEach { id ->
                val s = byId.getValue(id)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${fmt(s.startedMs)}" + (s.endedMs?.let { e -> " · ${(e - s.startedMs) / 60_000} min" } ?: " · recording"), fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { st.save(Projects.attach(st.list, p.id, id)) }) { Text("Add") }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilesCard(model: UiModel, p: Project) {
    val st = model.projects
    val store = model.station.store
    var msg by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<ProjectBundle.Preview?>(null) }
    var confirmArchive by remember { mutableStateOf(false) }
    GearPanel("P5", "PROJECT FILE") {
        Text("A private copy of this project, its installs and their photos. It has exact notes and place descriptions: keep it to yourself. " +
            "Survey logs aren't inside; move those with the full log export.", fontSize = 12.sp, color = Pal.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val sites = st.deployments().filter { it.projectId == p.id }
                val photos = sites.flatMap { it.photos }.mapNotNull { ph -> store.getMeta(Deployments.photoKey(ph.id))?.let { ph.id to photoToJpeg(it) } }.toMap()
                val text = ProjectBundle.write(p, sites, photos, model.station.clock.wallMs())
                if (text.length > Projects.MAX_FILE_CHARS) {   // the app would refuse to open it again
                    msg = "Not saved: with ${photos.size} photos the file would be over ${Projects.MAX_FILE_CHARS / 1_000_000} MB, too big to open again. Remove some photos first."
                    return@OutlinedButton
                }
                model.platform.saveText("meshsurvey-project-" + p.title.filter { it.isLetterOrDigit() }.take(24).lowercase() + ".json", "application/json", text) { path ->
                    msg = path?.let { "Saved $it" } ?: "Not saved"
                }
            }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Save project file") }
            if (!st.demo) OutlinedButton(onClick = {
                model.platform.openText { text ->
                    if (text == null) return@openText
                    when (val r = ProjectBundle.read(text, model.station.clock.wallMs(), st.list, store.sessions().map { it.id }.toSet())) {
                        is ProjectBundle.Result.Ok -> { preview = r.preview; msg = null }
                        is ProjectBundle.Result.Refused -> { preview = null; msg = "Not opened: ${r.reason}. Nothing changed." }
                    }
                }
            }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Open a project file…") }
            if (!st.demo) TextButton(onClick = { confirmArchive = true }) { Text("Archive this project") }
        }
        preview?.let { pv ->
            Column(Modifier.widthIn(max = 640.dp).border(1.dp, Pal.warn, RoundedCornerShape(4.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("CHECK BEFORE REPLACING", style = Condensed, fontSize = 11.sp, color = Pal.warn)
                pv.lines(st.list, st.deployments()).forEach { Text(it, fontSize = 13.sp) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val sites = Deployments.decode(store.getMeta(Deployments.META_KEY))
                        val (projects, newSites, photos) = ProjectBundle.apply(pv, st.list, sites)
                        photos.forEach { (k, v) -> store.setMeta(Deployments.photoKey(k), v) }
                        store.setMeta(Deployments.META_KEY, Deployments.encode(newSites))
                        st.save(projects); st.select(pv.project.id); preview = null; msg = "Opened ${pv.project.title}."
                        model.dataTick++
                    }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text(if (pv.replaces != null) "Replace" else "Add") }
                    OutlinedButton(onClick = { preview = null }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Cancel") }
                }
            }
        }
        if (confirmArchive) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Archive ${p.title}? Its surveys and installs stay; you can open it again from a saved file.", fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { st.update(p.copy(archived = true)); st.select(null); confirmArchive = false }) { Text("Archive") }
            TextButton(onClick = { confirmArchive = false }) { Text("Keep") }
        }
        msg?.let { Text(it, fontSize = 12.sp, color = Pal.muted) }
    }
}
