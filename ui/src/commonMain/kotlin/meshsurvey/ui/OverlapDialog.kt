@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.map.Grid
import meshsurvey.core.model.KnownNode
import meshsurvey.core.model.Observation
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.toolkit.ObservedOverlap
import meshsurvey.core.toolkit.ObservedOverlap.Kind

/** An observed-overlap result shown on the map, with the two sites' names for the legend. */
data class OverlapShown(val result: ObservedOverlap.Result, val nameA: String, val nameB: String)

internal const val OVL_A = 0xFF2E7BCF        // blue
internal const val OVL_B = 0xFF9C6ADE        // purple
internal const val OVL_BOTH = 0xFFF2B640     // gold (overlap)
internal const val OVL_NEITHER = 0xFF9E9E9E  // grey outline
internal fun overlapColor(k: Kind): Long = when (k) { Kind.A_ONLY -> OVL_A; Kind.B_ONLY -> OVL_B; Kind.BOTH -> OVL_BOTH; Kind.NEITHER -> OVL_NEITHER }
internal fun overlapMark(k: Kind): String = when (k) { Kind.A_ONLY -> "A"; Kind.B_ONLY -> "B"; Kind.BOTH -> "AB"; Kind.NEITHER -> "" }

/**
 * Field Edition "Where is a repeater adding coverage?": pick sites A and B, a time span and a radio; the map then shows the
 * squares where only A, both, or only B was heard, and those visited with neither. Offline, sends nothing.
 */
@Composable
fun OverlapDialog(model: UiModel, onClose: () -> Unit) {
    val store = model.engine.store
    val now = remember { model.engine.clock.wallMs() }
    var days by remember { mutableStateOf<Int?>(30) }
    var receiver by remember { mutableStateOf<Long?>(null) }
    var a by remember { mutableStateOf<KnownNode?>(model.overlapA.also { model.overlapA = null }) }
    var b by remember { mutableStateOf<KnownNode?>(null) }
    var data by remember { mutableStateOf<Pair<List<Observation>, List<TrackPoint>>?>(null) }
    val known = remember { store.knownNodes() }
    LaunchedEffect(days) {
        data = null
        data = withContext(Dispatchers.Default) {
            val from = days?.let { now - it * 86_400_000L }
            store.observations(ObsFilter(fromMs = from, toMs = now)) to store.track(from, now)
        }
    }
    val obs = data?.first?.filter { receiver == null || it.receiverNode == receiver }
    val sites = remember(obs) { obs?.let { ObservedOverlap.sites(it, known) } ?: emptyList() }
    val receivers = data?.first?.mapNotNull { it.receiverNode }?.distinct() ?: emptyList()
    val grid = remember(model.mapFilter.cellM) { Grid(model.mapFilter.cellM.toDouble()) }
    val result = remember(obs, a, b, grid) {
        val x = a; val y = b; val d = data
        if (x == null || y == null || obs == null || d == null) null else ObservedOverlap.compute(grid, obs, d.second, x, y, known)
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Where is a repeater adding coverage?", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    if (model.station.isSimulated(model.engine)) Text("SIMULATED", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Pal.warn)
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Pick two sites. The map then shows where you heard only A, both, or only B, using the same squares, time span, " +
                        "radio and preset for both. This is what was observed, not what would happen if one went offline. Offline, sends nothing.",
                        fontSize = 13.sp, color = Pal.muted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(7 to "7 days", 30 to "30 days", null to "All time").forEach { (d, l) ->
                            FilterChip(days == d, { days = d }, { Text(l) }, modifier = Modifier.heightIn(min = Dimens.touch))
                        }
                    }
                    if (receivers.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(receiver == null, { receiver = null }, { Text("All radios") }, modifier = Modifier.heightIn(min = Dimens.touch))
                        receivers.forEach { r -> FilterChip(receiver == r, { receiver = r }, { Text(radioName(null, r, null)) }, modifier = Modifier.heightIn(min = Dimens.touch)) }
                    }
                    if (obs == null) { Text("Reading recorded packets…", color = Pal.muted); return@Column }
                    if (sites.size < 2) { Text("Fewer than two known sites were heard in this time span. Sites show here once your radio has heard them and knows them.", fontSize = 13.sp); return@Column }
                    listOf("A" to a, "B" to b).forEach { (slot, cur) ->
                        Text("Site $slot" + (cur?.let { ": ${siteLabel(it)}" } ?: ""), fontWeight = FontWeight.Bold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            sites.take(12).forEach { (n, c) ->
                                val other = if (slot == "A") b else a
                                FilterChip(cur?.nodeId == n.nodeId, { if (slot == "A") a = n else b = n }, { Text("${siteLabel(n)} · $c") },
                                    enabled = other?.nodeId != n.nodeId, modifier = Modifier.heightIn(min = Dimens.touch))
                            }
                        }
                    }
                    val r = result ?: return@Column
                    HorizontalDivider()
                    Text(r.line, fontSize = 15.sp)
                    if (r.cells.isNotEmpty()) {
                        Kind.entries.forEach { k -> LegendRow(argb(overlapColor(k)), "${k.label.replace(" A", " ${siteLabel(a!!)}").replace(" B", " ${siteLabel(b!!)}")} · ${r.count(k)} squares") }
                        if (r.ambiguous > 0) Text("${r.ambiguous} receptions in ${r.ambiguousCells} squares came from an ID another known node shares, so they count for neither.",
                            fontSize = 12.sp, color = Pal.muted)
                        Text("Squares never visited are not shown. A single pass can miss a packet, so a thin square says little on its own.",
                            fontSize = 12.sp, color = Pal.muted)
                        Button(onClick = { model.overlap = OverlapShown(r, siteLabel(a!!), siteLabel(b!!)); model.tabRequest = Tab.MAP; onClose() },
                            modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text("Show on the map") }
                    }
                }
            }
        }
    }
}
