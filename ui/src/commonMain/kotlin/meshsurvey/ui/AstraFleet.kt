package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.fleet.Fleet
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.review.WatchReview

/*
 * Astra frame 38 (Fleet health after one receiver gap) on phones in the Standard and Bright sun themes. A receiver incident comes
 * first: the sites only that receiver hears are grouped under it as unknown, never as down, with the receiver to inspect. Then the
 * node list from the radio, problems first, with the same settings backups as before. Reading the node list sends nothing; a
 * restore still goes through the existing review that names the node before anything is sent.
 */

@Composable
internal fun AxFleet(
    model: UiModel, demo: Boolean, ready: Boolean, empty: Boolean, rows: List<Fleet.Row>, sum: Fleet.Summary,
    infraOnly: Boolean, onInfraOnly: (Boolean) -> Unit, picked: Long?, onPick: (Long) -> Unit, backupsHere: Boolean,
) {
    val t = Ax.tk
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (demo) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AxTag("Simulated", t.warning)
            Text("Made-up nodes and an example incident", fontSize = 14.sp, color = t.secondary, modifier = Modifier.weight(1f))
        }
        if (!demo && (!ready || empty)) {
            AxPanel {
                Text(if (!ready) "Connect a radio in Radios. This page then lists every node it knows, with the ones that need a look first."
                    else "Your radio hasn't reported any other nodes yet. Give it a few minutes on the mesh.", fontSize = 15.sp, color = t.text,
                    modifier = Modifier.padding(14.dp))
            }
            AxSecondaryButton("Show a demo", Modifier.fillMaxWidth()) { model.fleetDemo = true }
            return@Column
        }

        // receiver incidents: real ones from this app's logging windows, or the labelled example in the demo
        val now = model.station.clock.wallMs()
        val (res, labels) = if (demo) remember { val (w, o) = WatchReview.learnExample(now)
            WatchReview.review(w, o, now, 2 * 3_600_000L) to mapOf("example:A" to "A", "example:B" to "B") } else rememberReceiverIncidents(model)
        res.incidents.forEach { inc -> AxIncident(model, inc, res, labels[inc.observer] ?: "receiver", demo) }

        AxStats(listOf("Nodes" to "${sum.total}", "Need a look" to "${sum.problems}", "Watch" to "${sum.watch}", "Heard 1 h" to "${sum.heardLastHour}"))
        AxSegmented(listOf("Routers and repeaters", "Everyone"), if (infraOnly) 0 else 1) { onInfraOnly(it == 0) }
        if (rows.isEmpty()) Text("No routers or repeaters in your radio's list. Tap Everyone to see all nodes.", fontSize = 15.sp, color = t.secondary)
        else AxPanel {
            rows.forEachIndexed { i, r ->
                if (i > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(t.divider))
                AxFleetRow(r, picked == r.num) { onPick(r.num) }
            }
        }
        rows.firstOrNull { it.num == picked }?.let { r ->
            if (backupsHere) BackupsPanel(model, r, demo)
            else Text("Settings backups are for Meshtastic nodes. For MeshCore nodes, use Node admin.", fontSize = 13.sp, color = t.secondary)
        }
        Text("Verdicts come from what your radio last heard: over 6 h silent, battery under 15 % or a channel over 40 % busy needs a look. " +
            "Battery 101 means the node runs on outside power.", fontSize = 13.sp, color = t.secondary)
        if (!demo) meshsurvey.ui.review.LearnDisconnectExample()
        if (demo) AxSecondaryButton("Leave the demo", Modifier.fillMaxWidth()) { model.fleetDemo = false }
    }
}

/** One receiver incident: how many sites are unknown because of it, no outage verdict, the sites, and the receiver to inspect. */
@Composable
private fun AxIncident(model: UiModel, inc: WatchReview.Incident, res: WatchReview.Result, who: String, example: Boolean) {
    val t = Ax.tk
    var all by remember(inc) { mutableStateOf(false) }
    val sites = res.sites.filter { it.site in inc.sites }
    val n = sites.size
    AxPanel(highlight = true) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (example) "EXAMPLE · ONE RECEIVER INCIDENT" else "ONE RECEIVER INCIDENT", style = axLabel(13.sp), color = t.accent,
                    modifier = Modifier.weight(1f), maxLines = 1)
                AxIcon("network", size = 22.dp, tint = t.accent)
            }
            Text("$n site${if (n == 1) "" else "s"} unknown", style = Condensed.copy(fontSize = 30.sp), color = t.text, maxLines = 1)
            Text("Each relied on receiver $who in this window. $who stopped logging at ${model.platform.formatTime(inc.fromMs).take(5)}" +
                (inc.toMs?.let { " until ${model.platform.formatTime(it).take(5)}." } ?: " and isn't logging now."), fontSize = 14.sp, color = t.secondary)
        }
    }
    if (sites.none { it.confirmedDown }) AxNotice("No outage verdict", "Check the receiver before judging sites.")
    AxSection("Affected sites", link = if (n > 4) (if (all) "Show fewer" else "View all $n") else null, onLink = if (n > 4) ({ all = !all }) else null)
    val shown = if (all) sites else sites.take(4)
    AxPanel {
        shown.forEachIndexed { i, s ->
            AxValueRow(s.label, if (s.confirmedDown) "Reports down" else "Unknown", if (s.confirmedDown) t.alertText else t.warning,
                divider = i < shown.lastIndex)
        }
    }
    if (!all && n > 4) Text("${n - 4} more site${if (n - 4 == 1) "" else "s"} share this receiver.", fontSize = 14.sp, color = t.secondary)
    AxPrimaryButton("Inspect receiver $who", Modifier.fillMaxWidth(), icon = "antenna") { model.tabRequest = Tab.SETUP }
}

@Composable
private fun AxFleetRow(r: Fleet.Row, open: Boolean, onClick: () -> Unit) {
    val t = Ax.tk
    val tone: Color = when (r.health) { Fleet.Health.PROBLEM -> t.alertText; Fleet.Health.WATCH -> t.warning; Fleet.Health.OK -> t.accent; Fleet.Health.UNKNOWN -> t.secondary }
    Column(Modifier.fillMaxWidth().background(if (open) t.selectedSurface else Color.Transparent)
        .clickable(onClickLabel = if (open) "Close ${r.name}" else "Open ${r.name}", onClick = onClick)
        .heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(10.dp).background(tone, CircleShape))
            Text(r.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(r.health.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = tone, maxLines = 1)
        }
        Text(listOfNotNull(MeshEnums.nodeId(r.num), r.role, "heard ${r.ageText}").joinToString(" · "), fontFamily = MonoFamily,
            fontSize = 12.sp, color = t.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 20.dp))
        if (open) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(
                    "Battery" to (r.battery?.let { if (it > 100) "Power" else "$it %" } ?: "—"),
                    "Channel" to (r.channelPct?.let { "${it.toInt()} %" } ?: "—"),
                    "Sends" to (r.airTxPct?.let { "${(it * 10).toInt() / 10.0} %" } ?: "—"),
                    "SNR" to (r.snr?.let { "${(it * 10).toInt() / 10.0}" } ?: "—"),
                    "Hops" to (r.hops?.toString() ?: "—"),
                ).forEach { (k, v) ->
                    Column(Modifier.weight(1f)) {
                        Text(k.uppercase(), style = axLabel(11.sp), color = t.secondary, maxLines = 1)
                        Text(v, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1)
                    }
                }
            }
            r.flags.forEach { f -> Text("• ${f.label}", fontSize = 13.sp, color = if (f.bad) t.alertText else t.secondary, modifier = Modifier.padding(start = 20.dp)) }
        }
    }
}
