@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui.review

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.radio.RadioState
import meshsurvey.core.review.IncidentBookmarks
import meshsurvey.core.review.ReceiverStatus
import meshsurvey.core.review.WatchReview
import meshsurvey.core.tools.LocalSearch
import meshsurvey.ui.Dimens
import meshsurvey.ui.OutlinedButton
import meshsurvey.ui.Pal
import meshsurvey.ui.Tab
import meshsurvey.ui.TextButton
import meshsurvey.ui.UiModel
import meshsurvey.ui.bookmarks
import meshsurvey.ui.radioLabel
import meshsurvey.ui.routes
import meshsurvey.ui.showRoute

// ------------------------------------------------------------------ radio rack

@Composable
fun receiverStatus(model: UiModel, e: SurveyEngine): ReceiverStatus.Status {
    val rs by e.radioStatus.collectAsState()
    val health by e.linkHealth.collectAsState()
    val paused by e.capturePaused.collectAsState()
    val recent by e.recent.collectAsState()
    val connecting = rs.state != RadioState.READY && rs.state != RadioState.DISCONNECTED && rs.state != RadioState.FAILED
    return ReceiverStatus.of(rs.state == RadioState.READY, connecting, health.stalledNow, paused, recent.lastOrNull()?.rxMs, model.engine.clock.wallMs())
}

/**
 * One receiver in detail (Astra 07, PR 2 radio rack): transport, protocol, last valid reception, link health, position source and
 * recording state, with the plain status that keeps a connected but quiet radio apart from one that is receiving.
 */
@Composable
fun ReceiverDetailDialog(model: UiModel, e: SurveyEngine, onClose: () -> Unit) {
    val rs by e.radioStatus.collectAsState()
    val health by e.linkHealth.collectAsState()
    val fix by e.fix.collectAsState()
    val recent by e.recent.collectAsState()
    val paused by e.capturePaused.collectAsState()
    val st = receiverStatus(model, e)
    AlertDialog(onDismissRequest = onClose, title = { Text(e.radioLabel()) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(st.headline, fontWeight = FontWeight.Bold, color = when (st.kind) {
                    ReceiverStatus.Kind.RECEIVING -> Pal.ok
                    ReceiverStatus.Kind.CONNECTED_QUIET, ReceiverStatus.Kind.PAUSED -> Pal.warn
                    else -> Pal.bad
                })
                Text(st.detail, fontSize = 13.sp)
                Row2("Transport", (e.radio.linkKind?.name?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "none") + (rs.detail.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""))
                Row2("Protocol", rs.info.protocol.label)
                Row2("Last valid reception", recent.lastOrNull()?.let { model.platform.formatTime(it.rxMs) } ?: "none since the app started")
                Row2("Link since the app started", "${health.drops} drop${if (health.drops == 1) "" else "s"}, ${health.stalls} silent stretch${if (health.stalls == 1) "" else "es"}")
                Row2("Queue drops", "not measured by this radio")
                Row2("Position source", fix?.source?.name?.lowercase()?.replace('_', ' ') ?: "no position")
                Row2("Recording", when { paused -> "paused"; rs.state == RadioState.READY -> "recording"; else -> "not recording" })
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } })
}

@Composable
private fun Row2(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(label, fontSize = 13.sp, color = Pal.muted, modifier = Modifier.weight(0.45f))
        Text(value, fontSize = 13.sp, modifier = Modifier.weight(0.55f))
    }
}

// ------------------------------------------------------------------ field use

/**
 * Field controls on the strip (Astra 07, PR 2): one large Bookmark button and a glove-friendly Pause / Resume. Recording,
 * reviewing history and paused capture are three different states, each named on screen.
 */
@Composable
fun FieldControls(model: UiModel) {
    val paused by model.engine.capturePaused.collectAsState()
    var note by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<String?>(null) }
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(onClick = { note = "" }, modifier = Modifier.heightIn(min = 56.dp)
            .semantics { contentDescription = "Bookmark the last minute" }) { Text("Bookmark", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        OutlinedButton(onClick = { model.station.receivers.value.forEach { it.setCapturePaused(!paused) } }, modifier = Modifier.heightIn(min = 56.dp)
            .semantics { contentDescription = if (paused) "Resume capture" else "Pause capture" }) {
            Text(if (paused) "Resume capture" else "Pause capture", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        Text(when { paused -> "PAUSED: nothing is being recorded"; model.review.reviewing -> "Reviewing history; recording goes on"; else -> "Recording" },
            fontWeight = FontWeight.Bold, fontSize = 14.sp, color = if (paused) Pal.warn else Pal.ok, modifier = Modifier.align(Alignment.CenterVertically))
        saved?.let { Text(it, fontSize = 12.sp, color = Pal.muted, modifier = Modifier.align(Alignment.CenterVertically)) }
    }
    note?.let { text ->
        AlertDialog(onDismissRequest = { note = null }, title = { Text("Bookmark the last minute") },
            text = { OutlinedTextField(text, { note = it.take(IncidentBookmarks.NOTE_MAX) }, label = { Text("Note (optional)") }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = {
                val b = model.review.bookmarkNow(text, model.engine.clock.wallMs())
                saved = "Saved bookmark ${model.platform.formatTime(b.fromMs)}"
                note = null
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { note = null }) { Text("Cancel") } })
    }
}

// ------------------------------------------------------------------ learn

/**
 * The offline example of why one local disconnect can look like three broken repeaters. Permanently marked as an example; it
 * is computed in memory each time and never written to your history.
 */
@Composable
fun LearnDisconnectExample(modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().border(1.dp, Pal.muted.copy(alpha = 0.4f)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("EXAMPLE · MADE-UP SITES", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Pal.warn, modifier = Modifier.weight(1f))
            TextButton(onClick = { open = !open }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text(if (open) "Hide" else "Learn") }
        }
        Text("Why one unplugged receiver can look like three broken repeaters", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        if (open) {
            val now = 0L
            val (watches, outages) = WatchReview.learnExample(now)
            val r = WatchReview.review(watches, outages, now, 30 * 60_000L)
            Text("Seven sites: three heard only by receiver A, four by receiver B. Receiver A's cable came loose 90 minutes ago.", fontSize = 13.sp)
            r.sites.forEach { s -> Text("${s.label}: ${s.connectivity.label}", fontSize = 13.sp, color = if (s.connectivity == WatchReview.Connectivity.HEARD) Pal.ok else Pal.warn) }
            Text("Result: ${r.incidents.size} receiver incident, ${r.uncertain} sites unknown, ${r.confirmedDown} sites down. " +
                "Only a site's own report can say it is down; silence while your receiver was out says nothing about the site.", fontSize = 13.sp)
        }
    }
}

// ------------------------------------------------------------------ search

/** Everything you named yourself, for the one search in Tools. Read from this device only. */
fun searchItems(model: UiModel): List<LocalSearch.Item> {
    val store = model.engine.store
    val known = store.knownNodes()
    val items = ArrayList<LocalSearch.Item>()
    known.forEach { n ->
        items += LocalSearch.Item(LocalSearch.Kind.NODE, n.protocol + ":" + n.nodeId, n.name ?: n.nodeId,
            listOfNotNull(n.name, n.nodeId, n.kind), n.kind)
    }
    model.aliases.forEach { (id, alias) -> items += LocalSearch.Item(LocalSearch.Kind.ALIAS, id, alias, listOf(alias, id), "nickname for $id") }
    model.bookmarks().forEach { b -> items += LocalSearch.Item(LocalSearch.Kind.SPOT, b.id.toString(), b.name, listOf(b.name)) }
    model.routes().forEach { r -> items += LocalSearch.Item(LocalSearch.Kind.ROUTE, r.id.toString(), r.name, listOf(r.name)) }
    model.engine.profiles.value.forEach { p ->
        items += LocalSearch.Item(LocalSearch.Kind.EQUIPMENT, p.id, p.name, listOfNotNull(p.name, p.radioMake, p.radioModel, p.antennaMake, p.antennaModel))
    }
    model.ownWorkspaces().forEach { w -> items += LocalSearch.Item(LocalSearch.Kind.WORKSPACE, w.id, w.name, listOf(w.name)) }
    model.review.bookmarks.forEach { b ->
        items += LocalSearch.Item(LocalSearch.Kind.BOOKMARK, b.id.toString(), b.note.ifBlank { "Bookmark" }, listOf(b.note, model.platform.formatDateTime(b.fromMs)),
            model.platform.formatDateTime(b.fromMs))
    }
    store.sessions().filter { it.originDevice == null }.takeLast(500).forEach { s ->
        val day = model.platform.formatDateTime(s.startedMs)
        items += LocalSearch.Item(LocalSearch.Kind.DAY, s.id, "Session $day", listOfNotNull(day, s.notes, s.preset), s.notes)
    }
    return items
}

/** Opens the exact record a search hit came from. */
fun openRecord(model: UiModel, hit: LocalSearch.Hit) {
    val it = hit.item
    when (it.kind) {
        LocalSearch.Kind.NODE, LocalSearch.Kind.ALIAS -> {
            val n = model.engine.store.knownNodes().firstOrNull { k -> k.protocol + ":" + k.nodeId == it.id || k.nodeId == it.id || "mt:" + k.nodeId == it.id }
            if (n != null) { n.lat?.let { la -> n.lon?.let { lo -> model.map.centerOn(la, lo, maxOf(model.map.zoom, 14.0)) } }; model.inspectSite = n }
            model.tabRequest = Tab.MAP
        }
        LocalSearch.Kind.SPOT -> model.bookmarks().firstOrNull { b -> b.id.toString() == it.id }?.let { b ->
            model.map.centerOn(b.lat, b.lon, b.zoom ?: maxOf(model.map.zoom, 14.0)); model.tabRequest = Tab.MAP }
        LocalSearch.Kind.ROUTE -> model.routes().firstOrNull { r -> r.id.toString() == it.id }?.let { r -> model.showRoute(r); model.tabRequest = Tab.MAP }
        LocalSearch.Kind.EQUIPMENT -> { model.settingsFold = "Equipment profile"; model.settingsOpen = true }
        LocalSearch.Kind.WORKSPACE -> model.ownWorkspaces().firstOrNull { w -> w.id == it.id }?.let { w -> model.applyWorkspace(w) }
        LocalSearch.Kind.BOOKMARK -> model.review.bookmarks.firstOrNull { b -> b.id.toString() == it.id }?.let { b -> model.review.open(b); model.tabRequest = Tab.MAP }
        LocalSearch.Kind.DAY -> model.engine.store.sessions().firstOrNull { s -> s.id == it.id }?.let { s ->
            model.review.enter(s.startedMs, (s.endedMs ?: model.engine.clock.wallMs()) + 1, s.startedMs); model.tabRequest = Tab.MAP }
        LocalSearch.Kind.SITE -> {}
    }
}

/** The "Your records" part of the Tools search: each hit names its kind and opens the exact record. */
@Composable
fun RecordHits(model: UiModel, query: String, onOpened: () -> Unit) {
    if (query.isBlank()) return
    val items = remember(model.review.bookmarks, model.aliases, model.routesCache, model.bookmarksCache) { searchItems(model) }
    val hits = remember(items, query) { LocalSearch.search(items, query) }
    if (hits.isEmpty()) return
    Text("Your records", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
    Text("Searched on this device only.", fontSize = 12.sp, color = Pal.muted)
    hits.forEach { h ->
        Column(Modifier.fillMaxWidth().heightIn(min = Dimens.touch).clickable { openRecord(model, h); onOpened() }
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)).padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text(h.item.title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(h.item.kind.label + (h.item.subtitle?.let { " · $it" } ?: ""), fontSize = 12.sp, color = Pal.muted)
        }
    }
}
