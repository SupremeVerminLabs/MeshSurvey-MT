package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.fleet.Deployment
import meshsurvey.core.fleet.Deployments
import meshsurvey.core.fleet.FeedLine
import meshsurvey.core.fleet.FeedLines
import meshsurvey.core.fleet.Fleet
import meshsurvey.core.fleet.Visit
import meshsurvey.core.fleet.Passport
import meshsurvey.core.fleet.Revision
import meshsurvey.core.fleet.SitePhoto
import meshsurvey.core.fleet.SiteTask
import meshsurvey.core.radio.RadioState
import androidx.compose.foundation.Image
import androidx.compose.material3.Checkbox
import androidx.compose.ui.graphics.ImageBitmap
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.proto.NodeRecord
import meshsurvey.ui.instruments.Part
import meshsurvey.ui.instruments.PartNote

/**
 * Field Edition deployment records: each node you put up, where, on what, and every visit since, tied to the radio's node list
 * so it says which installs are silent, low or due a visit. Kept on this device only; "Save as text" writes a plain list.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeploymentsScreen(model: UiModel) {
    val store = model.station.store
    val demo = model.deploymentsDemo
    val nowMs = model.station.clock.wallMs()
    val live by model.engine.nodes.collectAsState()
    val nodes: Map<Long, NodeRecord> = if (demo) remember { Fleet.demoNodes(nowMs / 1000) }.associateBy { it.num } else live
    var list by remember(demo) { mutableStateOf(if (demo) Deployments.demo(nowMs) else Deployments.decode(store.getMeta(Deployments.META_KEY))) }
    fun save(new: List<Deployment>) { list = new; if (!demo) store.setMeta(Deployments.META_KEY, Deployments.encode(new)) }
    // Feed lines live beside the records under their own key; the demo keeps them in memory only.
    var feeds by remember(demo) { mutableStateOf(if (demo) emptyMap() else FeedLines.decode(store.getMeta(FeedLines.META_KEY))) }
    fun saveFeeds(new: Map<Long, FeedLine>) { feeds = new; if (!demo) store.setMeta(FeedLines.META_KEY, FeedLines.encode(new)) }
    val radioMhz = remember(live) { meshsurvey.core.radio.FrequencyCalc.from(model.engine.radio.info).mhz }
    var every by remember { mutableStateOf(Deployments.DEFAULT_VISIT_EVERY_DAYS) }
    var open by remember { mutableStateOf<Long?>(null) }
    var editing by remember { mutableStateOf<Deployment?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }

    val rs by model.engine.radioStatus.collectAsState()
    // your own receiver: an install only counts as silent when this radio listened the whole time
    val receiver = if (demo) null else Deployments.Receiver(rs.state == RadioState.READY, model.engine.openWindow(nowMs)?.startMs)
    val projectId = model.passportProject
    val projectTitle = projectId?.let { id -> if (id == meshsurvey.ui.projects.ProjectsState.DEMO_ID) "Reach the cabin (demo)" else model.projects.list.firstOrNull { it.id == id }?.title }
    val shownList = if (projectId == null || (demo && projectId == meshsurvey.ui.projects.ProjectsState.DEMO_ID)) list else list.filter { it.projectId == projectId }
    var findText by remember { mutableStateOf("") }
    var planning by remember { mutableStateOf(false) }
    val chosen = remember { androidx.compose.runtime.mutableStateListOf<Long>() }
    val active = shownList.filter { !it.retired }
    val rem = active.associate { it.id to Deployments.reminders(it, it.nodeNum?.let(nodes::get), nowMs, it.serviceEveryDays ?: every, receiver) }
    val dupTags = Passport.duplicateTags(list)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("13 / " + (if (demo) "DEMO · MADE-UP INSTALLS" else "YOUR INSTALLS · KEPT ON THIS DEVICE"), fontFamily = MonoFamily,
                    fontSize = 12.sp, color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("REPEATER PASSPORT", style = Condensed, fontSize = 28.sp, maxLines = 2, color = MaterialTheme.colorScheme.onSurface)
            }
            if (demo) GearLamp("SIMULATED", StageInk.tx)
        }
        Text("What's planned and what's up at each install, every visit, and what to bring next time.", fontSize = 14.sp)
        if (projectId != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Project: ${projectTitle ?: "not on this device"}", fontSize = 13.sp, color = StageInk.rx, modifier = Modifier.weight(1f))
            TextButton(onClick = { model.passportProject = null }) { Text("Show all installs") }
        }
        if (receiver != null && !receiver.connected && active.any { it.nodeNum != null })
            Text("Your receiver isn't connected, so silence can't be judged: installs show \"can't tell\" rather than down.", fontSize = 12.sp, color = Pal.warn)
        if (dupTags.isNotEmpty()) Text("Two installs share a tag. Make a new tag for one of them.", fontSize = 12.sp, color = Pal.bad)

        editing?.let { e ->
            val isNew = list.none { it.id == e.id }
            DeploymentForm(model, e, nodes, isNew = isNew, onCancel = { editing = null }) { d ->
                // visits, photos and installs recorded while the form was open are in the list, not in the form's copy
                val now = list.firstOrNull { it.id == d.id }
                save(Deployments.upsert(list, if (now == null) Passport.create(d, model.station.clock.wallMs()) else Deployments.withPlan(now, d))); editing = null; open = d.id
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GearReadout("In service", "${active.size}", width = 96.dp)
            val bad = rem.values.count { r -> r.any { it.bad } }
            GearReadout("Need a look", "$bad", if (bad > 0) Pal.bad else MaterialTheme.colorScheme.onSurface, width = 100.dp)
            val due = rem.values.count { Deployments.Reminder.VISIT_DUE in it }
            GearReadout("Visits due", "$due", if (due > 0) Pal.warn else MaterialTheme.colorScheme.onSurface, width = 96.dp)
            GearReadout("Retired", "${list.size - active.size}", width = 84.dp)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Visit every", fontSize = 13.sp, color = Pal.muted)
            listOf(90 to "3 months", 180 to "6 months", 365 to "Year").forEach { (d, l) -> GearPill(l, every == d) { every = d } }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { editing = Deployment(Deployments.nextId(list), "", installedMs = nowMs, projectId = projectId?.takeIf { !demo }) }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                Text("Add an install")
            }
            if (list.isNotEmpty()) OutlinedButton(onClick = {
                val text = Deployments.report(list, nodes, nowMs, receiver, model.platform::formatDateTime)
                model.platform.saveText("meshsurvey-deployments.txt", "text/plain", text) { p -> msg = p?.let { "Saved $it" } ?: "Not saved" }
            }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Save as text") }
            OutlinedButton(onClick = { model.deploymentsDemo = !demo; open = null; editing = null }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                Text(if (demo) "Leave the demo" else "Show a demo")
            }
            if (active.isNotEmpty()) OutlinedButton(onClick = { planning = !planning; chosen.clear() }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                Text(if (planning) "Cancel visit plan" else "Plan visits")
            }
        }
        if (planning) {
            Text("Tick the installs for one trip, then save a combined list: where, what's up there, open tasks and spares to bring.", fontSize = 13.sp, color = Pal.muted)
            if (chosen.isNotEmpty()) {
                var confirm by remember { mutableStateOf(false) }
                if (!confirm) Button(onClick = { confirm = true }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Save service run (${chosen.size})") }
                else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This list has site descriptions and access notes. Keep it private.", fontSize = 13.sp, color = Pal.warn, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        val text = Passport.serviceRun(shownList.filter { it.id in chosen }, nowMs, model.platform::formatDateTime)
                        model.platform.saveText("meshsurvey-service-run.txt", "text/plain", text) { p -> msg = p?.let { "Saved $it" } ?: "Not saved" }
                        confirm = false
                    }) { Text("Save") }
                    TextButton(onClick = { confirm = false }) { Text("Cancel") }
                }
            }
        }
        OutlinedTextField(findText, { findText = it.take(20) }, label = { Text("Find a tag (type or paste the id from a QR reader)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth())
        if (findText.isNotBlank()) {
            val hits = Passport.findTag(list, findText)
            Text(when { hits.isEmpty() -> "No install has that tag."; hits.size > 1 -> "More than one install has that tag: give one a new tag."; else -> "Found: ${hits[0].name}" },
                fontSize = 13.sp, color = if (hits.size == 1) Pal.ok else Pal.warn)
            if (hits.size == 1 && open != hits[0].id) TextButton(onClick = { open = hits[0].id; model.passportProject = null }) { Text("Open ${hits[0].name}") }
        }
        msg?.let { Text(it, fontSize = 12.sp, color = Pal.muted) }
        if (shownList.isEmpty()) Text("No installs recorded yet. Add one when you put a node up; it takes a minute and saves a trip later.",
            fontSize = 14.sp, color = Pal.muted)

        Deployments.sorted(shownList, nodes, nowMs, every, receiver).forEach { d ->
            if (planning && !d.retired) Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(d.id in chosen, { on -> if (on) chosen.add(d.id) else chosen.remove(d.id) }); Text("Include ${d.name}", fontSize = 13.sp)
            }
            DeploymentCard(model, d, d.nodeNum?.let(nodes::get), rem[d.id].orEmpty(), nowMs, open == d.id, feeds[d.id], radioMhz,
                demo = demo, onSave = { nd -> save(Deployments.upsert(list, nd)) },
                onPhoto = { ph -> save(list.map { if (it.id == d.id) it.copy(photos = it.photos + ph) else it }) },
                onFeed = { f -> saveFeeds(feeds + (d.id to f)) },
                onToggle = { open = if (open == d.id) null else d.id },
                onEdit = { editing = d },
                onVisit = { note -> save(Deployments.addVisit(list, d.id, Visit(model.station.clock.wallMs(), note))) },
                onRetire = { save(Deployments.upsert(list, d.copy(retired = !d.retired))) },
                onDelete = { save(list.filterNot { it.id == d.id }); if (d.id in feeds) saveFeeds(feeds - d.id); open = null })
        }
        Text("Records stay on this device and are never uploaded. A node counts as silent after 6 hours without being heard (or its own check-in time) while your receiver listened.",
            fontSize = 12.sp, color = Pal.muted)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeploymentCard(model: UiModel, d: Deployment, node: NodeRecord?, rem: List<Deployments.Reminder>, nowMs: Long, open: Boolean,
                           feed: FeedLine?, radioMhz: Double?, demo: Boolean = false, onSave: (Deployment) -> Unit = {}, onPhoto: (SitePhoto) -> Unit = {}, onFeed: (FeedLine) -> Unit,
                           onToggle: () -> Unit, onEdit: () -> Unit, onVisit: (String) -> Unit, onRetire: () -> Unit, onDelete: () -> Unit) {
    val tone = when { d.retired -> Pal.muted; rem.any { it.bad } -> Pal.bad; rem.isNotEmpty() -> Pal.warn; else -> Pal.ok }
    val fmt = model.platform::formatDateTime
    Column(Modifier.fillMaxWidth().background(if (open) StageInk.rx.copy(alpha = 0.08f) else Pal.overlay.copy(alpha = 0.35f), RoundedCornerShape(4.dp))
        .border(1.dp, if (open) StageInk.rx.copy(alpha = 0.6f) else Pal.divider, RoundedCornerShape(4.dp))
        .clickable(onClickLabel = if (open) "Close ${d.name}" else "Open ${d.name}", onClick = onToggle).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(10.dp).background(tone, CircleShape))
            Text(d.name.uppercase(), style = Condensed, fontSize = 16.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (d.retired) "RETIRED" else Deployments.status(rem),
                style = Condensed, fontSize = 12.sp, color = tone, maxLines = 1)
        }
        if (d.site.isNotBlank()) Text(d.site, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("Up ${ageText(nowMs - d.installedMs)} · last visit ${ageText(nowMs - d.lastSeenInPersonMs)} ago" +
            (d.nodeNum?.let { n -> " · ${MeshEnums.nodeId(n)}" + (node?.lastHeard?.let { " heard ${ageText(nowMs - it * 1000)} ago" } ?: "") } ?: ""),
            fontFamily = MonoFamily, fontSize = 12.sp, color = Pal.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        rem.forEach { r -> Text("• ${r.label}", fontSize = 12.sp, color = if (r.bad) Pal.bad else Pal.warn) }
        val latest = Passport.latest(d)
        val diff = Passport.differences(d)
        Text(latest?.let { "Up there: R${it.n} · ${Passport.summary(it)}" } ?: "No confirmed install on record yet",
            fontSize = 12.sp, color = Pal.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (latest != null && diff.isNotEmpty()) Text("Plan changed: " + diff.joinToString(", ") { it.label.lowercase() }, fontSize = 12.sp, color = Pal.warn)
        if (open) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                GearReadout("Installed", fmt(d.installedMs), width = 170.dp)
                GearReadout("Height", d.heightM?.let { "${trimNum(it)} m" } ?: "--", width = 80.dp)
                node?.metrics?.batteryLevel?.let { GearReadout("Battery", if (it > 100) "POWER" else "$it %", width = 80.dp) }
            }
            val la = d.lat; val lo = d.lon
            if (la != null && lo != null) Text("Position ${fmt5(la)}, ${fmt5(lo)}", fontFamily = MonoFamily, fontSize = 12.sp)
            if (d.antenna.isNotBlank()) Text("Antenna: ${d.antenna}", fontSize = 13.sp)
            if (d.power.isNotBlank()) Text("Power: ${d.power}", fontSize = 13.sp)
            if (d.notes.isNotBlank()) Text("Notes: ${d.notes}", fontSize = 13.sp)
            if (d.parts.isNotBlank()) Text("Boards and modules (plan): ${d.parts}", fontSize = 13.sp)
            if (d.firmware.isNotBlank()) Text("Firmware (plan): ${d.firmware}", fontSize = 13.sp)
            meshsurvey.ui.instruments.HardwareCard(d.name, hardwareNotes(d, node, nowMs), feed, radioMhz, onFeed)
            PassportPart(model, d, demo, diff, onSave, onPhoto)
            Text("VISITS", style = Condensed, fontSize = 11.sp, color = Pal.muted)
            if (d.visits.isEmpty()) Text("None yet.", fontSize = 13.sp, color = Pal.muted)
            d.visits.asReversed().forEach { v -> Text("${fmt(v.ms)} · " + (if (v.kind == "service") "service: " else "") + v.note, fontSize = 13.sp) }
            var note by remember(d.id) { mutableStateOf("") }
            OutlinedTextField(note, { note = it.take(200) }, label = { Text("What you did or saw") }, modifier = Modifier.fillMaxWidth())
            var confirmDelete by remember(d.id) { mutableStateOf(false) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onVisit(note.trim().ifBlank { "Checked" }); note = "" }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Log a visit now") }
                OutlinedButton(onClick = { if (note.isNotBlank()) { onSave(d.copy(visits = (d.visits + Visit(model.station.clock.wallMs(), note.trim(), "service")).sortedBy { it.ms })); note = "" } },
                    enabled = note.isNotBlank(), modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Add as service note") }
                OutlinedButton(onClick = onEdit, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Edit") }
                OutlinedButton(onClick = onRetire, modifier = Modifier.heightIn(min = Dimens.touch)) { Text(if (d.retired) "Back in service" else "Retire") }
                if (!confirmDelete) TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = Pal.bad) }
            }
            if (confirmDelete) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Delete ${d.name} and its visits?", fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onDelete) { Text("Delete", color = Pal.bad) }
                TextButton(onClick = { confirmDelete = false }) { Text("Keep") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeploymentForm(model: UiModel, start: Deployment, nodes: Map<Long, NodeRecord>, isNew: Boolean, onCancel: () -> Unit, onSave: (Deployment) -> Unit) {
    val nowMs = model.station.clock.wallMs()
    val fix by model.engine.fix.collectAsState()
    var name by remember(start.id) { mutableStateOf(start.name) }
    var site by remember(start.id) { mutableStateOf(start.site) }
    var height by remember(start.id) { mutableStateOf(start.heightM?.let(::trimNum) ?: "") }
    var antenna by remember(start.id) { mutableStateOf(start.antenna) }
    var power by remember(start.id) { mutableStateOf(start.power) }
    var notes by remember(start.id) { mutableStateOf(start.notes) }
    var lat by remember(start.id) { mutableStateOf(start.lat?.let(::fmt5) ?: "") }
    var lon by remember(start.id) { mutableStateOf(start.lon?.let(::fmt5) ?: "") }
    val daysAtStart = remember(start.id) { ((nowMs - start.installedMs) / Deployments.DAY_MS).coerceAtLeast(0).toString() }
    var daysAgo by remember(start.id) { mutableStateOf(daysAtStart) }
    var nodeNum by remember(start.id) { mutableStateOf(start.nodeNum) }
    var parts by remember(start.id) { mutableStateOf(start.parts) }
    var firmware by remember(start.id) { mutableStateOf(start.firmware) }
    var spares by remember(start.id) { mutableStateOf(start.spares.joinToString(", ")) }
    var serviceDays by remember(start.id) { mutableStateOf(start.serviceEveryDays?.toString() ?: "") }
    var checkIn by remember(start.id) { mutableStateOf(start.checkInEveryMin?.toString() ?: "") }
    var projectId by remember(start.id) { mutableStateOf(start.projectId) }
    GearPanel("D1", if (isNew) "ADD AN INSTALL" else "EDIT ${start.name.uppercase()}") {
        OutlinedTextField(name, { name = it.take(60) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(site, { site = it.take(120) }, label = { Text("Where (a description that gets you there)") }, modifier = Modifier.fillMaxWidth())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FormNum("Installed", daysAgo, "days ago") { daysAgo = it.filter(Char::isDigit) }
            FormNum("Antenna height", height, "m") { height = it }
            FormNum("Latitude", lat, "") { lat = it }
            FormNum("Longitude", lon, "") { lon = it }
        }
        fix?.let { f -> TextButton(onClick = { lat = fmt5(f.lat); lon = fmt5(f.lon) }) { Text("Use where I am now") } }
        OutlinedTextField(antenna, { antenna = it.take(120) }, label = { Text("Antenna and cable") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(power, { power = it.take(120) }, label = { Text("Power (panel, battery, mains)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(parts, { parts = it.take(160) }, label = { Text("Boards and modules (for example RAK19007 + RAK4631)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(firmware, { firmware = it.take(40) }, label = { Text("Firmware") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(spares, { spares = it.take(300) }, label = { Text("Spares to keep for it (separate with commas)") }, modifier = Modifier.fillMaxWidth())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FormNum("Service every", serviceDays, "days") { serviceDays = it.filter(Char::isDigit) }
            FormNum("Heard every", checkIn, "min") { checkIn = it.filter(Char::isDigit) }
        }
        val projects = model.projects.list.filter { !it.archived }
        if (projects.isNotEmpty()) {
            Text("PROJECT", style = Condensed, fontSize = 11.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GearPill("None", projectId == null) { projectId = null }
                projects.forEach { pr -> GearPill(pr.title, projectId == pr.id) { projectId = pr.id } }
            }
        }
        Text(if (isNew) "Saving records this plan as the first install (R1). Later edits change the plan only, until you confirm a new install."
            else "Edits change the plan. The installed history only changes when you confirm an install.", fontSize = 12.sp, color = Pal.muted)
        OutlinedTextField(notes, { notes = it.take(400) }, label = { Text("Notes (access, keys, quirks)") }, modifier = Modifier.fillMaxWidth())
        Text("WHICH NODE IS IT", style = Condensed, fontSize = 11.sp, color = Pal.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GearPill("Not tied to a node", nodeNum == null) { nodeNum = null }
            nodes.values.sortedBy { (it.longName ?: it.shortName ?: "").lowercase() }.take(24).forEach { n ->
                GearPill(n.longName ?: n.shortName ?: MeshEnums.nodeId(n.num), nodeNum == n.num) {
                    nodeNum = n.num; if (name.isBlank()) name = n.longName ?: n.shortName ?: ""
                }
            }
        }
        if (nodes.isEmpty()) Text("Connect a radio to tie this record to a node it has heard.", fontSize = 12.sp, color = Pal.muted)
        val la = lat.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }; val lo = lon.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
        val posOk = (lat.isBlank() && lon.isBlank()) || (la != null && lo != null)
        if (!posOk) Text("Type both latitude and longitude in degrees, or leave both empty.", fontSize = 12.sp, color = Pal.bad)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = name.isNotBlank() && posOk, onClick = {
                onSave(start.copy(name = name.trim(), site = site.trim(), nodeNum = nodeNum, lat = la, lon = lo,
                    // whole days only: an untouched field must not move the date
                    installedMs = daysAgo.toLongOrNull()?.takeIf { daysAgo != daysAtStart }?.let { nowMs - it * Deployments.DAY_MS } ?: start.installedMs, heightM = height.toDoubleOrNull(),
                    antenna = antenna.trim(), power = power.trim(), notes = notes.trim(), parts = parts.trim(), firmware = firmware.trim(),
                    spares = spares.split(',').map { it.trim() }.filter { it.isNotEmpty() }, serviceEveryDays = serviceDays.toIntOrNull()?.takeIf { it > 0 },
                    checkInEveryMin = checkIn.toIntOrNull()?.takeIf { it > 0 }, projectId = projectId))
            }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Save") }
            OutlinedButton(onClick = onCancel, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Cancel") }
        }
    }
}

@Composable
private fun FormNum(label: String, v: String, unit: String, set: (String) -> Unit) {
    OutlinedTextField(v, { s -> set(s.filter { it.isDigit() || it == '.' || it == '-' }.take(11)) }, label = { Text(label) }, singleLine = true,
        suffix = if (unit.isEmpty()) null else ({ Text(unit, fontSize = 12.sp, color = Pal.muted) }),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.width(160.dp))
}

/** What the record and the node list say about each part, as written. Nothing is read out of the free text. */
private fun hardwareNotes(d: Deployment, node: NodeRecord?, nowMs: Long): Map<Part, PartNote> {
    val radio = node?.let { n ->
        listOfNotNull(n.longName ?: n.shortName, n.hwModel?.let { MeshEnums.hwModelName(it) }, MeshEnums.nodeId(n.num),
            n.lastHeard?.let { "heard ${ageText(nowMs - it * 1000)} ago" }).joinToString(" · ")
    } ?: d.nodeNum?.let { "${MeshEnums.nodeId(it)} · not in your radio's node list" }
    val battery = listOfNotNull(d.power.ifBlank { null }, node?.metrics?.batteryLevel?.let { if (it > 100) "node reports external power" else "node reports $it %" })
        .joinToString(" · ").ifBlank { null }
    return mapOf(
        Part.PANEL to PartNote(d.power.ifBlank { null }, "Power, as recorded"),
        Part.COAX to PartNote(d.antenna.ifBlank { null }, "Antenna and cable, as recorded"),
        Part.RADIO to PartNote(radio, "Radio"),
        Part.BATTERY to PartNote(battery, "Battery and power"),
    )
}

private fun ageText(ms: Long): String {
    val d = ms / Deployments.DAY_MS
    return when {
        ms < 3_600_000L -> "${(ms / 60_000).coerceAtLeast(0)} min"
        ms < Deployments.DAY_MS -> "${ms / 3_600_000} h"
        d < 60 -> "$d days"
        d < 730 -> "${d / 30} months"
        else -> "${d / 365} years"
    }
}

private fun fmt5(v: Double) = (kotlin.math.round(v * 1e5) / 1e5).toString()
private fun trimNum(v: Double) = if (v == kotlin.math.floor(v)) v.toLong().toString() else v.toString()

/** Installed revisions, confirm-install, tag, tasks, spares, photos and status marks for one install. */
@OptIn(ExperimentalLayoutApi::class, kotlin.io.encoding.ExperimentalEncodingApi::class)
@Composable
private fun PassportPart(model: UiModel, d: Deployment, demo: Boolean, diff: List<Passport.Field>, onSave: (Deployment) -> Unit,
                         onPhoto: (SitePhoto) -> Unit) {
    val store = model.station.store
    val fmt = model.platform::formatDateTime
    var msg by remember(d.id) { mutableStateOf<String?>(null) }
    // ---- installed history ----
    Text("INSTALLED (EACH CONFIRMED INSTALL IS KEPT)", style = Condensed, fontSize = 11.sp, color = Pal.muted)
    if (d.installed.isEmpty()) Text("Nothing confirmed yet. Older records start their history at the next confirmed install; nothing is filled in for before.",
        fontSize = 12.sp, color = Pal.muted)
    d.installed.asReversed().forEach { r ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("R${r.n} · ${fmt(r.ms)} · ${Passport.summary(r)}" + (if (r.note.isNotBlank()) " · ${r.note}" else ""), fontSize = 12.sp, modifier = Modifier.weight(1f))
            if (!demo) TextButton(onClick = { onSave(Passport.copyToPlan(d, r)); msg = "R${r.n} copied to the plan. The installed history didn't change." }) { Text("Copy to plan") }
        }
    }
    var confirming by remember(d.id) { mutableStateOf(false) }
    var instNote by remember(d.id) { mutableStateOf("") }
    if (diff.isNotEmpty() && !demo) {
        if (!confirming) OutlinedButton(onClick = { confirming = true }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Confirm what's installed…") }
        else Column(Modifier.border(1.dp, Pal.warn, RoundedCornerShape(4.dp)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Record the plan as installed R${(Passport.latest(d)?.n ?: 0) + 1}? Changed: " + diff.joinToString(", ") { it.label.lowercase() } +
                ". Earlier installs stay as they were.", fontSize = 13.sp)
            OutlinedTextField(instNote, { instNote = it.take(200) }, label = { Text("Note (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onSave(Passport.confirmInstall(d, model.station.clock.wallMs(), instNote)); confirming = false; instNote = "" },
                    modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Yes, it's installed") }
                OutlinedButton(onClick = { confirming = false }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Not yet") }
            }
        }
    }
    // ---- tag ----
    Text("TAG", style = Condensed, fontSize = 11.sp, color = Pal.muted)
    val tag = d.tag
    if (tag == null) {
        Text("A tag is a random id to stick on the enclosure. Anyone can read it; it unlocks nothing and says nothing about the site.", fontSize = 12.sp, color = Pal.muted)
        if (!demo) OutlinedButton(onClick = { onSave(d.copy(tag = Passport.newTag())) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Make a tag") }
    } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        QrCode(tag, 120.dp)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tag, fontFamily = MonoFamily, fontSize = 18.sp)
            Text("Only the id is on the tag: no position, channel, keys or serials.", fontSize = 12.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val png = qrPng(tag)
                    if (png == null) msg = "Couldn't make the picture." else model.platform.saveBytes("meshsurvey-tag-$tag.png", "image/png", png) { p -> msg = p?.let { "Saved $it" } ?: "Not saved" }
                }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Save tag picture") }
                if (!demo) TextButton(onClick = { onSave(d.copy(tag = Passport.newTag())) }) { Text("Replace tag") }
            }
        }
    }
    // ---- tasks ----
    Text("TASKS", style = Condensed, fontSize = 11.sp, color = Pal.muted)
    d.tasks.forEachIndexed { i, t ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(t.done, { on -> if (!demo) onSave(d.copy(tasks = d.tasks.mapIndexed { j, x -> if (j == i) x.copy(done = on) else x })) })
            Text(t.text, fontSize = 13.sp, color = if (t.done) Pal.muted else MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            if (!demo && t.done) TextButton(onClick = { onSave(d.copy(tasks = d.tasks.filterIndexed { j, _ -> j != i })) }) { Text("Clear") }
        }
    }
    if (!demo) {
        var task by remember(d.id) { mutableStateOf("") }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(task, { task = it.take(120) }, label = { Text("Add a task for the next visit") }, singleLine = true, modifier = Modifier.weight(1f))
            TextButton(onClick = { onSave(d.copy(tasks = d.tasks + SiteTask(task.trim()))); task = "" }, enabled = task.isNotBlank()) { Text("Add") }
        }
    }
    if (d.spares.isNotEmpty()) Text("Spares: " + d.spares.joinToString(", "), fontSize = 13.sp)
    // ---- photos ----
    Text("PHOTOS (KEPT ON THIS DEVICE)", style = Condensed, fontSize = 11.sp, color = Pal.muted)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        d.photos.forEach { ph ->
            val img = remember(ph.id) { store.getMeta(Deployments.photoKey(ph.id))?.let { b -> runCatching { decodeImage(kotlin.io.encoding.Base64.decode(b)) }.getOrNull() } }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (img != null) Image(img, ph.caption.ifBlank { "Photo of ${d.name}" }, Modifier.size(96.dp))
                else Text("(photo missing)", fontSize = 11.sp, color = Pal.muted)
                Text(fmt(ph.ms).take(10), fontSize = 10.sp, color = Pal.muted)
                if (!demo) TextButton(onClick = { onSave(d.copy(photos = d.photos - ph)) }) { Text("Remove") }
            }
        }
        if (!demo && d.photos.size < 12) OutlinedButton(onClick = {
            model.platform.openFiles { files ->
                val f = files.firstOrNull() ?: return@openFiles
                val stored = runCatching { photoToStored(f.read(), 900, jpeg = true) }.getOrNull()
                if (stored == null) { msg = "That file isn't a picture this app can read. Try a PNG or JPEG."; return@openFiles }
                val id = meshsurvey.core.util.newId()
                store.setMeta(Deployments.photoKey(id), stored)
                onPhoto(SitePhoto(id, model.station.clock.wallMs()))   // added to the record as it is now: picking a file takes a while
            }
        }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Add photo") }
    }
    // ---- status marks ----
    if (!demo) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GearPill("In maintenance", d.maintenance) { onSave(d.copy(maintenance = !d.maintenance)) }
        GearPill(if (d.operatorDownMs != null) "Marked down (tap to clear)" else "Mark down on purpose", d.operatorDownMs != null) {
            onSave(d.copy(operatorDownMs = if (d.operatorDownMs != null) null else model.station.clock.wallMs()))
        }
    }
    msg?.let { Text(it, fontSize = 12.sp, color = Pal.muted) }
}
