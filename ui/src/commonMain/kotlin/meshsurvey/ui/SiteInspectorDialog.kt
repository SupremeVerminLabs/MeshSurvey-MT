package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.map.NodeIdentity
import meshsurvey.core.model.KnownNode
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.toolkit.SiteInspector

private fun identityText(s: NodeIdentity.State?) = when (s) {
    NodeIdentity.State.CONFIRMED -> "Confirmed: its full ID was heard"
    NodeIdentity.State.CANDIDATE -> "Likely: only part of its ID was heard, and no other known node fits"
    NodeIdentity.State.AMBIGUOUS -> "Unsure: its short ID fits other known nodes too"
    else -> "Not heard by this device"
}

private fun ago(ms: Long): String { val m = ms / 60_000; return when { m < 60 -> "$m min"; m < 2880 -> "${m / 60} h"; else -> "${m / 1440} days" } }

/** Field Edition repeater inspector: tap a known node on the map to see what this device observed from it. */
@Composable
fun SiteInspectorDialog(model: UiModel, n: KnownNode, onClose: () -> Unit) {
    val store = model.engine.store
    val now = remember { model.engine.clock.wallMs() }
    var s by remember { mutableStateOf<SiteInspector.Summary?>(null) }
    LaunchedEffect(n.nodeId) { s = withContext(Dispatchers.Default) { SiteInspector.summarize(n, store.observations(ObsFilter()), store.knownNodes(), now) } }
    AlertDialog(onDismissRequest = onClose,
        title = { Text(siteLabel(n) + (n.kind?.toString()?.lowercase()?.replaceFirstChar { it.uppercase() }?.let { " · $it" } ?: "")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val v = s
                if (model.station.isSimulated(model.engine)) Text("SIMULATED", color = Pal.warn, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                if (v == null) { Text("Reading what was heard…", color = Pal.muted); return@Column }
                @Composable fun row(k: String, t: String) = Row(Modifier.fillMaxWidth()) { Text(k, Modifier.weight(0.38f), color = Pal.muted, fontSize = 13.sp); Text(t, Modifier.weight(0.62f), fontSize = 13.sp) }
                row("Identity", identityText(v.identity))
                row("Heard", "${v.direct} direct, ${v.relayed} through other nodes, on ${v.visits} visit${if (v.visits == 1) "" else "s"}")
                v.firstMs?.let { row("First / last", "${model.platform.formatDateTime(it)} / ${model.platform.formatDateTime(v.lastMs!!)}") }
                if (v.direct > 0) row("Median (direct)", listOfNotNull(v.medianSnr?.let { "SNR ${fmt(it, 1)} dB" }, v.medianRssi?.let { "RSSI ${fmt(it, 0)} dBm" }).joinToString(" · "))
                if (v.receivers.isNotEmpty()) row("Heard by", v.receivers.joinToString(", ") { radioName(null, it, null) } + (v.presets.takeIf { it.isNotEmpty() }?.let { " · ${it.joinToString(", ")}" } ?: ""))
                row("Position", v.positionAgeMs?.let { "Advertised ${ago(it)} ago; often rounded, so distances to it are approximate" } ?: "No position known")
                if (v.shared > 0) Text("${v.shared} more receptions came from a short ID another known node shares, so they are not counted here.", fontSize = 12.sp, color = Pal.muted)
                Text("Signal shown is what this device measured. A relayed packet says nothing about the straight path to this node.", fontSize = 12.sp, color = Pal.muted)
                if (n.lat != null && v.direct > 0) OutlinedButton(onClick = { model.signalDistanceSite = n; model.openSignalDistance = true; onClose() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text("Signal vs distance") }
                if (v.direct + v.relayed > 0) OutlinedButton(onClick = { model.overlapA = n; model.openOverlap = true; onClose() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text("Compare with another site") }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close", fontWeight = FontWeight.Bold) } })
}
