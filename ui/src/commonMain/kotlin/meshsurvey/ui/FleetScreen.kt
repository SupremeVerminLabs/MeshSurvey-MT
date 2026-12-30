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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.admin.RemoteConfig
import meshsurvey.core.admin.RemoteField
import meshsurvey.core.fleet.ConfigBackups
import meshsurvey.core.fleet.Fleet
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.proto.MeshProto
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.RadioState

/**
 * Field Edition Fleet health: every node the selected radio knows, problems first, and settings backups for your own
 * Meshtastic nodes (back up, compare, restore). Reading the node list sends nothing; a restore goes through the same
 * review as any remote settings change and names the node before anything is sent.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FleetScreen(model: UiModel) {
    val e = model.engine
    val st by e.radioStatus.collectAsState()
    val live by e.nodes.collectAsState()
    val demo = model.fleetDemo
    val nowS = model.station.clock.wallMs() / 1000
    val nodes = if (demo) remember { Fleet.demoNodes(nowS) }.associateBy { it.num } else live
    var infraOnly by remember { mutableStateOf(true) }
    var picked by remember { mutableStateOf<Long?>(null) }
    val rows = Fleet.rows(nodes.values, nowS, infraOnly, myNum = st.info.myNodeNum)
    val sum = Fleet.summary(rows)
    // Astra frame 38 on phones in the Standard and Bright sun themes; the same data and actions, restyled.
    if (Ax.on && LocalUiVariant.current == UiVariant.ANDROID) {
        AxFleet(model, demo, ready = st.state == RadioState.READY, empty = nodes.isEmpty(), rows = rows, sum = sum, infraOnly = infraOnly,
            onInfraOnly = { infraOnly = it }, picked = picked, onPick = { picked = if (picked == it) null else it },
            backupsHere = demo || st.info.protocol == MeshProtocol.MESHTASTIC)
        return
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("07 / " + (if (demo) "DEMO · MADE-UP NODES" else "FROM YOUR RADIO'S NODE LIST · NOTHING SENT"), fontFamily = MonoFamily,
                    fontSize = 12.sp, color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("FLEET HEALTH", style = Condensed, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
            }
            if (demo) GearLamp("SIMULATED", StageInk.tx)
        }
        if (!demo && (st.state != RadioState.READY || nodes.isEmpty())) {
            Text(if (st.state != RadioState.READY) "Connect a radio in Radios. This screen then lists every node it knows, with the ones that need a look first."
                else "Your radio hasn't reported any other nodes yet. Give it a few minutes on the mesh.", fontSize = 14.sp)
            OutlinedButton(onClick = { model.fleetDemo = true }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Show a demo") }
            return@Column
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GearReadout("Nodes", "${sum.total}", width = 84.dp)
            GearReadout("Need a look", "${sum.problems}", if (sum.problems > 0) Pal.bad else MaterialTheme.colorScheme.onSurface, width = 96.dp)
            GearReadout("Watch", "${sum.watch}", if (sum.watch > 0) Pal.warn else MaterialTheme.colorScheme.onSurface, width = 84.dp)
            GearReadout("Heard last hour", "${sum.heardLastHour}", width = 150.dp)
        }
        if (!demo) ReceiverIncidents(model)
        meshsurvey.ui.review.LearnDisconnectExample()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GearPill("Routers and repeaters", infraOnly) { infraOnly = true }
            GearPill("Everyone", !infraOnly) { infraOnly = false }
        }
        if (rows.isEmpty()) Text("No routers or repeaters in your radio's list. Tap Everyone to see all nodes.", fontSize = 14.sp, color = Pal.muted)
        rows.forEach { r ->
            FleetRow(r, picked == r.num) { picked = if (picked == r.num) null else r.num }
            if (picked == r.num) {
                if (demo || st.info.protocol == MeshProtocol.MESHTASTIC) BackupsPanel(model, r, demo)
                else Text("Settings backups are for Meshtastic nodes. For MeshCore nodes, use Node admin.", fontSize = 12.sp, color = Pal.muted)
            }
        }
        Text("Verdicts come from what your radio last heard: over 6 h silent, battery under 15 % or a channel over 40 % busy needs a look. " +
            "Battery 101 means the node runs on outside power.", fontSize = 12.sp, color = Pal.muted)
        if (demo) OutlinedButton(onClick = { model.fleetDemo = false }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Leave the demo") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FleetRow(r: Fleet.Row, open: Boolean, onClick: () -> Unit) {
    val tone = when (r.health) { Fleet.Health.PROBLEM -> Pal.bad; Fleet.Health.WATCH -> Pal.warn; Fleet.Health.OK -> Pal.ok; Fleet.Health.UNKNOWN -> Pal.muted }
    Column(Modifier.fillMaxWidth().background(if (open) StageInk.rx.copy(alpha = 0.08f) else Pal.overlay.copy(alpha = 0.35f), RoundedCornerShape(4.dp))
        .border(1.dp, if (open) StageInk.rx.copy(alpha = 0.6f) else Pal.divider, RoundedCornerShape(4.dp))
        .clickable(onClickLabel = if (open) "Close ${r.name}" else "Open ${r.name}", onClick = onClick).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(10.dp).background(tone, CircleShape))
            Text(r.name.uppercase(), style = Condensed, fontSize = 16.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(r.health.label.uppercase(), style = Condensed, fontSize = 12.sp, color = tone, maxLines = 1)
        }
        Text(listOfNotNull(MeshEnums.nodeId(r.num), r.role, "heard ${r.ageText}").joinToString(" · "), fontFamily = MonoFamily,
            fontSize = 12.sp, color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            GearReadout("Battery", r.battery?.let { if (it > 100) "POWER" else "$it %" } ?: "--", width = 68.dp)
            GearReadout("Channel", r.channelPct?.let { "${it.toInt()} %" } ?: "--", width = 68.dp)
            GearReadout("Sends", r.airTxPct?.let { "${(it * 10).toInt() / 10.0} %" } ?: "--", width = 68.dp)
            GearReadout("SNR", r.snr?.let { "${(it * 10).toInt() / 10.0}" } ?: "--", width = 60.dp)
            GearReadout("Hops", r.hops?.toString() ?: "--", width = 48.dp)
        }
        r.flags.forEach { f -> Text("• ${f.label}", fontSize = 12.sp, color = if (f.bad) Pal.bad else Pal.muted) }
    }
}

/** Backups of one node: back up from the last read, compare (with now or another backup), restore through a review, delete. */
@Composable
internal fun BackupsPanel(model: UiModel, r: Fleet.Row, demo: Boolean) {
    val store = model.station.store
    var all by remember { mutableStateOf(if (demo) demoBackups(r.num, model.station.clock.wallMs()) else ConfigBackups.decode(store.getMeta(ConfigBackups.META))) }
    fun save(l: List<ConfigBackups.Backup>) { all = l; if (!demo) store.setMeta(ConfigBackups.META, ConfigBackups.encode(l)) }
    val ra by model.engine.remoteAdminState.collectAsState()
    val sections = if (demo) demoSections() else if (ra.target == r.num) ra.sections else emptyMap()
    val mine = all.filter { it.node == r.num }.sortedByDescending { it.takenMs }
    var label by remember { mutableStateOf("") }
    var compare by remember { mutableStateOf<Pair<ConfigBackups.Backup, ConfigBackups.Backup?>?>(null) }
    var restore by remember { mutableStateOf<ConfigBackups.Backup?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }

    GearPanel("F1", "SETTINGS BACKUPS · ${r.name.uppercase()}") {
        if (sections.isEmpty()) {
            Text("To back up or restore, read this node's settings first in remote admin (your radio's key must be in the node's admin keys).",
                fontSize = 13.sp)
            OutlinedButton(onClick = {
                model.engine.remoteAdmin.setTarget(r.num); model.testMoreOpen = true; model.tabRequest = Tab.TEST
            }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Open remote admin for ${r.name}") }
        } else {
            Text("Read from the node this session: ${ConfigBackups.current(sections).size} settings.", fontSize = 13.sp, color = Pal.muted)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(label, { label = it.take(40) }, singleLine = true, modifier = Modifier.weight(1f),
                    placeholder = { Text("Name (optional), e.g. before the storm") })
                Button(onClick = {
                    val name = label.ifBlank { "Backup " + model.platform.formatDateTime(model.station.clock.wallMs()) }
                    val b = ConfigBackups.take(r.num, sections, model.station.clock.wallMs(), name, ra.status?.firmware)
                    if (b != null) { save(ConfigBackups.add(all, b)); label = ""; msg = "Saved in this app: ${b.label}" }
                }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Back up now") }
            }
        }
        if (mine.isEmpty()) Text("No backups of this node yet.", fontSize = 13.sp, color = Pal.muted)
        mine.forEach { b ->
            Column(Modifier.fillMaxWidth().border(1.dp, Pal.divider, RoundedCornerShape(4.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(b.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(model.platform.formatDateTime(b.takenMs) + " · ${b.values.size} settings" + (b.firmware?.let { " · firmware $it" } ?: ""),
                    fontSize = 12.sp, color = Pal.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (sections.isNotEmpty()) TextButton(onClick = { compare = b to null }) { Text("Compare with now") }
                    mine.firstOrNull { it != b }?.let { other -> TextButton(onClick = { compare = b to other }) { Text("Compare with older") } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { restore = b }, enabled = sections.isNotEmpty()) { Text("Restore…") }
                    TextButton(onClick = { save(ConfigBackups.remove(all, b)) }) { Text("Delete", color = Pal.bad) }
                }
            }
        }
        msg?.let { Text(it, fontSize = 12.sp) }
    }

    compare?.let { (b, other) ->
        val right = other?.values ?: ConfigBackups.current(sections)
        val rows = ConfigBackups.diff(b.values, right)
        AlertDialog(onDismissRequest = { compare = null },
            title = { Text("${b.label} vs ${other?.label ?: "now"}") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val n = rows.count { it.differs }
                Text(if (n == 0) "Same on every setting both sides have." else "$n setting${if (n == 1) "" else "s"} differ.",
                    fontWeight = FontWeight.Bold, fontSize = 14.sp)
                rows.forEach { d -> DiffLine(d) }
            } },
            confirmButton = { TextButton(onClick = { compare = null }) { Text("Close") } })
    }

    restore?.let { b ->
        val plan = ConfigBackups.restorePlan(b, sections)
        val problem = if (plan.edits.isEmpty()) null else RemoteConfig.check(plan.edits, sections)
        AlertDialog(onDismissRequest = { restore = null },
            title = { Text(if (plan.edits.isEmpty()) "${r.name} already matches this backup" else
                "Restore ${plan.edits.size} setting${if (plan.edits.size == 1) "" else "s"} on ${r.name} ${MeshEnums.nodeId(r.num)}?") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                plan.edits.forEach { ed ->
                    Text("${ed.field.label}: ${RemoteConfig.show(ed.field, ed.from)} → ${RemoteConfig.show(ed.field, ed.to)}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    RemoteConfig.warning(ed)?.let { Text(it, fontSize = 12.sp, color = if (RemoteConfig.risky(ed)) Pal.bad else Pal.warn) }
                }
                plan.skipped.forEach { (f, why) -> Text("${f.label} skipped: $why", fontSize = 12.sp, color = Pal.muted) }
                problem?.let { Text(it, fontSize = 13.sp, color = Pal.bad) }
                if (plan.edits.isNotEmpty()) Text("Only these numbers change; every other setting stays as the node has it. Radio and role changes can restart " +
                    "the node. Read it again in a minute to check the change took." + if (demo) " (Demo: nothing is sent.)" else "", fontSize = 12.sp, color = Pal.muted)
            } },
            confirmButton = {
                if (plan.edits.isNotEmpty() && problem == null) Button(onClick = {
                    msg = if (demo) "Demo: nothing was sent." else model.engine.remoteAdmin.change(r.num, plan.edits) ?: "Sent to ${r.name}. Read it again in a minute to check."
                    restore = null
                }, enabled = demo || ra.canChange) { Text("Send to ${r.name}") }
                else TextButton(onClick = { restore = null }) { Text("Close") }
            },
            dismissButton = { if (plan.edits.isNotEmpty() && problem == null) TextButton(onClick = { restore = null }) { Text("Cancel") } })
    }
}

@Composable
private fun DiffLine(d: ConfigBackups.DiffRow) {
    val c = if (d.differs) Pal.warn else MaterialTheme.colorScheme.onSurface
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(d.field.label, fontSize = 13.sp, modifier = Modifier.width(110.dp), color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(d.leftText(), fontSize = 13.sp, modifier = Modifier.weight(1f), color = c, fontWeight = if (d.differs) FontWeight.Bold else null)
        Text(d.rightText(), fontSize = 13.sp, modifier = Modifier.weight(1f), color = c, fontWeight = if (d.differs) FontWeight.Bold else null)
    }
}

/** Demo only: made-up config sections and two made-up backups, so the screen can be explored without a node. */
private fun demoSections(): Map<Int, ByteArray> = mapOf(
    MeshProto.CONFIG_DEVICE to meshsurvey.core.proto.ProtoWriter().varint(1, 2).varint(6, 0).varint(7, 10_800).toByteArray(),
    MeshProto.CONFIG_POSITION to meshsurvey.core.proto.ProtoWriter().varint(1, 3_600).toByteArray(),
    MeshProto.CONFIG_LORA to meshsurvey.core.proto.ProtoWriter().bool(1, true).varint(2, 0).varint(8, 5).bool(9, true).varint(10, 27).toByteArray(),
)

private fun demoBackups(node: Long, nowMs: Long): List<ConfigBackups.Backup> {
    val v = ConfigBackups.current(demoSections())
    return listOf(
        ConfigBackups.Backup(node, nowMs - 14L * 86_400_000L, "After install on the mast", v + mapOf(RemoteField.HOP_LIMIT to 3L, RemoteField.TX_POWER to 20L), "2.6.11"),
        ConfigBackups.Backup(node, nowMs - 2L * 86_400_000L, "Before the storm", v + mapOf(RemoteField.HOP_LIMIT to 3L), "2.7.15"),
    )
}

/**
 * Why a local disconnect can look like several broken repeaters (Astra 07, PR 1): when one of your receivers stopped logging,
 * the routers and repeaters only it hears go quiet too. They are grouped under that one receiver incident and shown as unknown,
 * not down. Built from this app's logging windows and each radio's node list; nothing is sent.
 */
@Composable
private fun ReceiverIncidents(model: UiModel) {
    val (r, labels) = rememberReceiverIncidents(model)
    if (r.incidents.isEmpty()) return
    Column(Modifier.fillMaxWidth().border(1.dp, Pal.warn.copy(alpha = 0.6f)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        r.incidents.forEach { inc ->
            val who = labels[inc.observer] ?: "A receiver"
            Text("$who stopped logging at ${model.platform.formatTime(inc.fromMs)}" + (inc.toMs?.let { " until ${model.platform.formatTime(it)}" } ?: " and isn't logging now") + ".",
                fontWeight = FontWeight.Bold, fontSize = 14.sp)
            val names = r.sites.filter { it.site in inc.sites }.joinToString(", ") { it.label }
            Text("${inc.sites.size} router${if (inc.sites.size == 1) "" else "s"} and repeater${if (inc.sites.size == 1) "" else "s"} it hears went quiet at the same time ($names). " +
                "That is one receiver problem; those sites are unknown, not down.", fontSize = 13.sp)
        }
        if (r.confirmedDown == 0) Text("No site reported itself down.", fontSize = 12.sp, color = Pal.muted)
    }
}

/**
 * The receiver incidents of the last six hours (see [ReceiverIncidents]) and a label per observer key; recomputed each minute and
 * whenever a receiver's node list changes. Reads only.
 */
@Composable
internal fun rememberReceiverIncidents(model: UiModel): Pair<meshsurvey.core.review.WatchReview.Result, Map<String, String>> {
    val receivers by model.station.receivers.collectAsState()
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(60_000); tick++ } }
    val nodeMaps = receivers.map { e -> androidx.compose.runtime.key(e) { e.nodes.collectAsState().value } }
    val result = remember(receivers, nodeMaps, tick) {
        val now = model.station.clock.wallMs()
        val since = now - 6 * 3_600_000L
        val windows = model.engine.store.windowsBetween(since, now)
        val watches = ArrayList<meshsurvey.core.review.WatchReview.Watch>()
        val outages = ArrayList<meshsurvey.core.review.WatchReview.Outage>()
        val labels = HashMap<String, String>()
        receivers.forEachIndexed { i, e ->
            val me = e.radio.info.myNodeNum ?: return@forEachIndexed
            val key = meshsurvey.core.review.ReviewTimeline.observerKey(null, me, e.radio.info.protocol.tag)
            labels[key] = e.radioLabel()
            val ws = windows.filter { it.originDevice == null && (it.receiverNode == null || it.receiverNode == me) }.map { it.startMs to it.endMs } +
                listOfNotNull(e.openWindow(now)?.let { it.startMs to it.endMs })
            outages += meshsurvey.core.review.WatchReview.outagesFromWindows(key, ws, since, now, loggingNow = e.openWindow(now) != null)
            nodeMaps.getOrNull(i)?.values?.filter { it.num != me && Fleet.isInfrastructure(it) }?.forEach { n ->
                watches += meshsurvey.core.review.WatchReview.Watch(n.num.toString(), n.shortName ?: n.longName ?: meshsurvey.core.proto.MeshEnums.nodeId(n.num),
                    key, n.lastHeard?.takeIf { it > 0 }?.let { it * 1000 })
            }
        }
        meshsurvey.core.review.WatchReview.review(watches, outages, now, 2 * 3_600_000L) to labels
    }
    return result
}
