@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.map.NodeIdentity
import meshsurvey.core.model.KnownNode
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.toolkit.SignalDistance
import meshsurvey.core.toolkit.SignalDistance.Metric

/** A distance band around a site, drawn on the map as a ring after "Show on map" in Signal vs distance. */
data class DistanceBand(val lat: Double, val lon: Double, val fromM: Double, val toM: Double, val label: String)

fun siteLabel(n: KnownNode) = n.name?.takeIf { it.isNotBlank() } ?: NodeIdentity.keyHex(n).take(8)

/**
 * Field Edition "Signal vs distance": how one stationary site's signal falls off with distance, from what this device heard
 * straight from it. Offline, sends nothing. Pick a site, SNR or RSSI, a time span, a radio and a visit; each dot is a packet,
 * the line is the median of bands with enough readings, the shading the middle half. Tap a band to see it on the map.
 */
@Composable
fun SignalDistanceDialog(model: UiModel, onClose: () -> Unit) {
    val store = model.engine.store
    val now = remember { model.engine.clock.wallMs() }
    var days by remember { mutableStateOf<Int?>(30) }
    var metric by remember { mutableStateOf(Metric.SNR) }
    var site by remember { mutableStateOf<KnownNode?>(model.signalDistanceSite) }
    var receiver by remember { mutableStateOf<Long?>(null) }
    var visit by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var obs by remember { mutableStateOf<List<meshsurvey.core.model.Observation>?>(null) }
    val known = remember { store.knownNodes() }

    LaunchedEffect(days) {
        obs = null
        obs = withContext(Dispatchers.Default) { store.observations(ObsFilter(fromMs = days?.let { now - it * 86_400_000L }, toMs = now)) }
    }
    val sites = remember(obs) { obs?.let { SignalDistance.sites(it, known) } ?: emptyList() }
    val all = remember(obs, site, metric) { val s = site; val o = obs; if (s == null || o == null) null else SignalDistance.samples(o, s, known, metric) }
    val receivers = all?.first?.mapNotNull { it.receiver }?.distinct() ?: emptyList()
    val visits = all?.first?.filter { it.session != null }?.groupBy { it.session!! }?.map { (k, v) -> k to v.minOf { it.ms } }
        ?.sortedByDescending { it.second }?.take(6) ?: emptyList()
    val chosen = all?.first?.filter { (receiver == null || it.receiver == receiver) && (visit == null || it.session == visit) } ?: emptyList()
    val plot = remember(chosen, metric) { SignalDistance.plot(chosen, metric) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Signal vs distance", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    if (model.station.isSimulated(model.engine)) Text("SIMULATED", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Pal.warn)
                    if (site != null) TextButton(onClick = { site = null; receiver = null; visit = null; selected = null },
                        modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Other site") }
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("How a fixed node's signal falls off with distance, from packets this device heard straight from it. Offline, sends nothing. " +
                        "Distances use the position the node advertises, which is often rounded, so they are approximate.", fontSize = 13.sp, color = Pal.muted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(7 to "7 days", 30 to "30 days", null to "All time").forEach { (d, l) ->
                            FilterChip(days == d, { days = d; selected = null }, { Text(l) }, modifier = Modifier.heightIn(min = Dimens.touch))
                        }
                    }
                    val o = obs
                    if (o == null) { Text("Reading recorded packets…", color = Pal.muted); return@Column }
                    val s = site
                    if (s == null) {
                        Text("Sites heard directly", fontWeight = FontWeight.Bold)
                        if (sites.isEmpty()) Text("No node with a known position was heard directly in this time span. Nodes show here once your radio " +
                            "has heard one straight (not relayed) and knows where it is.", fontSize = 13.sp)
                        sites.take(15).forEach { (n, c) ->
                            OutlinedButton(onClick = { site = n; model.signalDistanceSite = n }, modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) {
                                Text("${siteLabel(n)}${n.kind?.let { " · $it" } ?: ""} · $c packets", modifier = Modifier.weight(1f))
                            }
                        }
                        return@Column
                    }
                    Text("${siteLabel(s)}${s.kind?.let { " · $it" } ?: ""}", fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Metric.entries.forEach { m -> FilterChip(metric == m, { metric = m; selected = null }, { Text(m.label) }, modifier = Modifier.heightIn(min = Dimens.touch)) }
                    }
                    if (receivers.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(receiver == null, { receiver = null }, { Text("All radios") }, modifier = Modifier.heightIn(min = Dimens.touch))
                        receivers.forEach { r -> FilterChip(receiver == r, { receiver = r; selected = null }, { Text(radioName(null, r, null)) }, modifier = Modifier.heightIn(min = Dimens.touch)) }
                    }
                    if (visits.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(visit == null, { visit = null }, { Text("All visits") }, modifier = Modifier.heightIn(min = Dimens.touch))
                        visits.forEach { (v, ms) -> FilterChip(visit == v, { visit = v; selected = null }, { Text(model.platform.formatDateTime(ms)) }, modifier = Modifier.heightIn(min = Dimens.touch)) }
                    }
                    Text(plot.line, fontSize = 15.sp)
                    if (plot.bins.isNotEmpty()) DistancePlot(plot, metric, selected) { selected = it }
                    all?.second?.let { c ->
                        val left = listOfNotNull(c.relayed.takeIf { it > 0 }?.let { "$it relayed" }, c.noPosition.takeIf { it > 0 }?.let { "$it without a good position" },
                            c.noValue.takeIf { it > 0 }?.let { "$it without ${metric.label}" })
                        Text("${chosen.size} readings used" + (if (left.isEmpty()) "" else "; left out: ${left.joinToString(", ")}") +
                            ". Only what this device heard; answers the site reports back (pings) are not mixed in.", fontSize = 12.sp, color = Pal.muted)
                    }
                    if (plot.bins.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Distance bands with readings (tap one)", fontWeight = FontWeight.Bold)
                        plot.bins.forEachIndexed { i, b ->
                            if (b.count == 0) return@forEachIndexed
                            val sel = i == selected
                            Row(Modifier.fillMaxWidth().heightIn(min = Dimens.touch).clickable { selected = if (sel) null else i }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("${SignalDistance.km(b.fromM)}–${SignalDistance.km(b.toM)}", Modifier.weight(1f), fontWeight = if (sel) FontWeight.Bold else null)
                                Text(when {
                                    b.enough -> "median ${fmt(b.median!!, 1)} ${metric.unit} · ${b.count}"
                                    else -> "${b.count} reading${if (b.count == 1) "" else "s"}, too few for a median"
                                }, fontSize = 13.sp, color = if (b.enough) Color.Unspecified else Pal.muted)
                            }
                        }
                        selected?.let { i ->
                            val b = plot.bins[i]
                            Button(onClick = {
                                model.distanceBand = DistanceBand(s.lat!!, s.lon!!, b.fromM, b.toM, "${siteLabel(s)} ${SignalDistance.km(b.fromM)}–${SignalDistance.km(b.toM)}")
                                model.map.centerOn(s.lat!!, s.lon!!); model.tabRequest = Tab.MAP; onClose()
                            }, modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text("Show this band on the map") }
                        }
                    }
                }
            }
        }
    }
}

/** Dots for packets, a shaded 25–75 % band and a median line that breaks where a band has too few readings. */
@Composable
private fun DistancePlot(p: SignalDistance.Plot, metric: Metric, selected: Int?, onPick: (Int) -> Unit) {
    val tm = rememberTextMeasurer()
    val fg = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.primary
    val values = p.samples.map { it.value }
    val lo = (values.minOrNull() ?: 0.0) - 1; val hi = (values.maxOrNull() ?: 0.0) + 1
    val maxD = p.bins.size * p.widthM
    Canvas(Modifier.fillMaxWidth().height(240.dp).pointerInput(p) {
        detectTapGestures { pos -> val left = 40.dp.toPx(); val w = size.width - left
            if (pos.x >= left) onPick(((pos.x - left) / w * p.bins.size).toInt().coerceIn(0, p.bins.size - 1)) }
    }) {
        val left = 40.dp.toPx(); val bottom = size.height - 20.dp.toPx(); val w = size.width - left
        fun x(d: Double) = left + (d / maxD * w).toFloat()
        fun y(v: Double) = (bottom - (v - lo) / (hi - lo) * bottom).toFloat()
        selected?.let { i -> drawRect(accent.copy(alpha = 0.12f), Offset(x(p.bins[i].fromM), 0f), Size(x(p.bins[i].toM) - x(p.bins[i].fromM), bottom)) }
        drawLine(fg.copy(alpha = 0.5f), Offset(left, bottom), Offset(size.width, bottom))
        drawLine(fg.copy(alpha = 0.5f), Offset(left, 0f), Offset(left, bottom))
        val st = TextStyle(fontSize = 10.sp, color = fg.copy(alpha = 0.7f))
        listOf(hi - 1, (hi + lo) / 2, lo + 1).forEach { v -> drawText(tm.measure("${fmt(v, 0)}", st), topLeft = Offset(2f, y(v) - 6.dp.toPx())) }
        drawText(tm.measure(metric.unit, st), topLeft = Offset(2f, bottom + 4.dp.toPx()))
        drawText(tm.measure(SignalDistance.km(maxD), st), topLeft = Offset(size.width - 44.dp.toPx(), bottom + 4.dp.toPx()))
        drawText(tm.measure("0", st), topLeft = Offset(left, bottom + 4.dp.toPx()))
        p.bins.forEach { b -> if (b.enough) drawRect(accent.copy(alpha = 0.18f), Offset(x(b.fromM), y(b.p75!!)), Size(x(b.toM) - x(b.fromM), y(b.p25!!) - y(b.p75!!))) }
        p.samples.forEach { s -> drawCircle(fg.copy(alpha = 0.35f), 2.5.dp.toPx(), Offset(x(s.distM), y(s.value))) }
        p.bins.zipWithNext().forEach { (a, b) ->
            if (a.enough && b.enough) drawLine(accent, Offset(x((a.fromM + a.toM) / 2), y(a.median!!)), Offset(x((b.fromM + b.toM) / 2), y(b.median!!)), 3.dp.toPx())
        }
        p.bins.forEach { b -> if (b.enough) {
            val c = Offset(x((b.fromM + b.toM) / 2), y(b.median!!))
            drawCircle(accent, 4.dp.toPx(), c); drawCircle(Color.White, 4.dp.toPx(), c, style = Stroke(1.dp.toPx()))
        } }
    }
}
