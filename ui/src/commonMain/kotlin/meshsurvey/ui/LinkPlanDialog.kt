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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.plan.LinkPlan
import meshsurvey.core.predict.Terrain
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.predict.TerrainTile

/**
 * Field Edition "Plan a link" (section 5): pick two points, set the antenna heights and frequency, and see the ground between
 * them with the straight path and the Fresnel zone. Terrain on this device only. Offline, sends nothing. Heights and
 * frequency recompute at once from the profile already read.
 */
@Composable
fun LinkPlanDialog(model: UiModel, onClose: () -> Unit) {
    val store = model.platform.terrain
    val scope = rememberCoroutineScope()
    val fix by model.engine.fix.collectAsState()
    val gps = fix?.takeIf { it.accuracyM == null || it.accuracyM!! <= 50.0 }

    // Every point the planner can start or end at, each with where its position came from
    val choices = remember(gps?.lat, gps?.lon, model.savedSitesCache) {
        buildList {
            gps?.let { add(LinkPlan.End("Your position", it.lat, it.lon, "your GPS" + (it.accuracyM?.let { a -> " (±${fmt(a, 0)} m)" } ?: ""))) }
            add(LinkPlan.End("Map centre", Mercator.lat(model.map.cy), Mercator.lon(model.map.cx), "the centre of the map"))
            model.savedSites().forEachIndexed { i, s -> add(LinkPlan.End("Site S${i + 1}", s.lat, s.lon, "a site you saved")) }
            val cLat = Mercator.lat(model.map.cy); val cLon = Mercator.lon(model.map.cx)
            model.station.store.knownNodes().filter { it.lat != null && it.lon != null }
                .sortedBy { LinkPlan.distanceM(cLat, cLon, it.lat!!, it.lon!!) }.take(8)
                .forEach { n -> add(LinkPlan.End(n.name ?: n.nodeId, n.lat!!, n.lon!!, "its advertised position (rounded, so approximate)")) }
        }
    }
    val last = model.linkPlan?.request
    var endA by remember { mutableStateOf(last?.a ?: choices.firstOrNull()) }
    var endB by remember { mutableStateOf(last?.b ?: choices.getOrNull(2) ?: choices.getOrNull(1)) }
    var hA by remember { mutableStateOf(last?.let { fmt(it.heightAM, 1) } ?: "2") }
    var hB by remember { mutableStateOf(last?.let { fmt(it.heightBM, 1) } ?: "10") }
    var freq by remember { mutableStateOf(last?.let { fmt(it.freqMHz, 0) } ?: "915") }
    var result by remember { mutableStateOf(model.linkPlan) }
    LaunchedEffect(result) { model.linkPlan = result }
    var cross by remember { mutableStateOf(model.linkPlan?.let { r -> r.minMarginAtM.takeIf { it.isFinite() }?.let { it / r.distanceM } } ?: 0.5) }
    var busy by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var lab by remember { mutableStateOf(false) }
    var skyline by remember { mutableStateOf(false) }

    val nums = listOf(hA, hB, freq).map { parseNumber(it) }
    val req = if (endA != null && endB != null && nums.all { it != null })
        LinkPlan.Request(endA!!, endB!!, nums[0]!!, nums[1]!!, nums[2]!!) else null
    val problems = req?.problems() ?: listOf("Pick both ends and fill in every number.")
    // Heights and frequency recompute from the profile already read; new ends need a new read
    LaunchedEffect(req) {
        val r = result
        if (req != null && problems.isEmpty() && r != null && r.request.a == req.a && r.request.b == req.b && r.request != req)
            result = LinkPlan.withRequest(r, req)
    }
    val stale = result?.let { req == null || it.request.a != req.a || it.request.b != req.b } == true

    fun check(r: LinkPlan.Request) {
        msg = null
        job = scope.launch {
            try {
                busy = true
                val tiles = ArrayList<TerrainTile>()
                val need = LinkPlan.tilesFor(r)
                for (t in need) store?.load(t.first, t.second)?.let { tiles += it }
                val set = TerrainSet(tiles)
                val res = withContext(Dispatchers.Default) { LinkPlan.run(r, { la, lo -> set.known(la, lo) }, stepM = set.arcSec * 30.87 / 2) }
                result = res; cross = res.minMarginAtM.takeIf { it.isFinite() }?.let { it / res.distanceM } ?: 0.5
                if (tiles.size < need.size) msg = "${need.size - tiles.size} of the ${need.size} terrain tiles this path crosses are not on this device."
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Throwable) { msg = "Could not check the link: ${e.message ?: e}"
            } finally { busy = false; job = null }
        }
    }

    Dialog(onDismissRequest = { if (job == null) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Plan a link", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(enabled = job == null, onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Pick two points and see the ground between them, the straight path between the antennas, and the space " +
                        "the signal needs. Uses terrain on this device. Offline, sends nothing.", fontSize = 13.sp, color = Pal.muted)
                    if (store == null) { Text("Terrain is not available on this device, so links cannot be planned here.", color = Pal.warn); return@Column }

                    EndPicker("From (A)", endA, choices) { endA = it }
                    EndPicker("To (B)", endB, choices) { endB = it }

                    @Composable fun field(label: String, v: String, unit: String, mod: Modifier, set: (String) -> Unit) = OutlinedTextField(
                        v, set, label = { Text(label) }, suffix = { Text(unit) }, singleLine = true, modifier = mod,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        field("Antenna at A", hA, "m", Modifier.width(150.dp)) { hA = it }
                        field("Antenna at B", hB, "m", Modifier.width(150.dp)) { hB = it }
                        field("Frequency", freq, "MHz", Modifier.width(150.dp)) { freq = it }
                    }
                    Text("Heights are above the ground at each end. Frequency: 915 MHz is the US band, 868 MHz Europe, 433 MHz some " +
                        "other regions; use your radio's. Changing these recalculates at once.", fontSize = 12.sp, color = Pal.muted)
                    problems.forEach { Text(it, color = Pal.warn, fontSize = 13.sp) }

                    if (busy) Text("Reading the terrain…", fontSize = 13.sp)
                    else if (result != null && !stale) Text("Change an end to check another link. Heights and frequency update the answer at once.",
                        fontSize = 13.sp, color = Pal.muted)
                    else Button(enabled = req != null && problems.isEmpty(), onClick = { req?.let { check(it) } },
                        modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text(if (result == null) "Check this link" else "Check the new ends") }
                    msg?.let { Text(it, fontSize = 13.sp, color = Pal.warn) }

                    result?.takeIf { !stale }?.let { r -> LinkPlanResult(r, cross, model.reducedMotion, onLab = { lab = true }, onSkyline = { skyline = true }) { cross = it } }
                }
            }
        }
    }
    result?.takeIf { lab && !stale }?.let { r -> meshsurvey.ui.fieldviews.ClearanceLabDialog(r, onClose = { lab = false }, onSkyline = { skyline = true }) }
    result?.takeIf { skyline && !stale }?.let { r -> meshsurvey.ui.fieldviews.SkylineCheckDialog(model, r) { skyline = false } }
}

@Composable
private fun EndPicker(title: String, current: LinkPlan.End?, choices: List<LinkPlan.End>, onPick: (LinkPlan.End) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    var lat by remember { mutableStateOf("") }
    var lon by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title + ": " + (current?.let { "${it.label} · ${fmt(it.lat, 5)}, ${fmt(it.lon, 5)}" } ?: "not chosen"), fontWeight = FontWeight.Bold)
        current?.let { Text("Position from ${it.source}.", fontSize = 12.sp, color = Pal.muted) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // A kept end (from the last check) stands in for today's choice of the same name, so no label shows twice
            val shown = if (current == null || current in choices || current.source == "coordinates you typed") choices
                else if (choices.any { it.label == current.label }) choices.map { if (it.label == current.label) current else it } else listOf(current) + choices
            shown.forEach { c ->
                FilterChip(selected = current == c, onClick = { typing = false; onPick(c) }, label = { Text(c.label) },
                    modifier = Modifier.heightIn(min = Dimens.touch))
            }
            FilterChip(selected = typing || current?.source == "coordinates you typed", onClick = { typing = !typing },
                label = { Text("Type coordinates") }, modifier = Modifier.heightIn(min = Dimens.touch))
        }
        if (typing) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(lat, { lat = it }, label = { Text("Latitude") }, singleLine = true, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            OutlinedTextField(lon, { lon = it }, label = { Text("Longitude") }, singleLine = true, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            val la = parseNumber(lat); val lo = parseNumber(lon)
            TextButton(enabled = la != null && lo != null && la in -85.0..85.0 && lo in -180.0..180.0,
                onClick = { onPick(LinkPlan.End("Typed point", la!!, lo!!, "coordinates you typed")); typing = false },
                modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Use") }
        }
    }
}

@Composable
private fun LinkPlanResult(r: LinkPlan.Result, cross: Double, still: Boolean, onLab: () -> Unit, onSkyline: () -> Unit, onCross: (Double) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        Button(onClick = onLab, modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text("Open Clearance Lab: masts, trees and the Fresnel zone") }
        OutlinedButton(onClick = onSkyline, modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text("Skyline Check: trees the terrain misses, seen from ${r.request.a.label}") }
        Text("${fmt(r.distanceM / 1000, 2)} km, heading ${fmt(r.bearingDeg, 0)}° true (${compass(r.bearingDeg)}) from ${r.request.a.label} " +
            "to ${r.request.b.label}", fontWeight = FontWeight.Bold)
        val v = LinkPlan.verdict(r)
        v.forEachIndexed { i, line ->
            val good = r.complete && (if (i == 0) r.minClearM > 0 else r.minMarginM >= 0)
            Text(line, fontSize = 14.sp, color = if (good) Pal.ok else Pal.warn)
        }
        r.chart?.let { c ->
            ProfileChart(c, r.request.a.label, r.request.b.label, height = 180.dp, cross = cross, onCross = onCross)
            Slider(value = cross.toFloat(), onValueChange = { onCross(it.toDouble()) }, modifier = Modifier.fillMaxWidth())
            val ro = LinkPlan.readout(r, cross)
            Text("At ${LinkPlan.distText(ro.fromAM)} from ${r.request.a.label}: ground ${ro.groundM?.let { fmt(it, 0) + " m" } ?: "unknown"}" +
                (ro.clearM?.let { ", straight line ${if (it >= 0) fmt(it, 0) + " m above the ground" else fmt(-it, 0) + " m below the ground"}" } ?: "") +
                (ro.marginM?.let { ", ${if (it >= 0) fmt(it, 0) + " m to spare for the signal" else fmt(-it, 0) + " m short of the space the signal needs"}" } ?: "") + ".",
                fontSize = 13.sp)
            Text("Brown is the ground with the earth's curve (k = ${fmt(r.request.k, 2)}), the line is the straight path between the " +
                "antennas, the dashed line is the lower edge of the space the signal needs (60 % of the first Fresnel zone). Drag on the " +
                "profile or the slider to read any point.", fontSize = 12.sp, color = Pal.muted)
        }
        // Ridge study: B's antenna raised step by step, each step worked out by the same clearance calculation as above.
        if (r.chart != null || !r.complete) {
            var ridge by remember(r) { mutableStateOf(false) }
            TextButton(onClick = { ridge = !ridge }) { Text(if (ridge) "Hide the mast study" else "How high does ${r.request.b.label} need to be?") }
            if (ridge) {
                val sweep = remember(r) {
                    val needed = meshsurvey.ui.studies.RidgeSweep.neededHeightB(r)
                    needed to meshsurvey.ui.studies.RidgeSweep.heights(r, needed).map { meshsurvey.ui.studies.RidgeSweep.at(r, it) }
                }
                meshsurvey.ui.studies.RidgeStudy(r, sweep.second, sweep.first, still, Modifier.fillMaxWidth())
            }
        }
        Text("Terrain only: trees, buildings, weather and the terrain's resolution are not in this model. A clear profile is a reason " +
            "to try the link, not a promise; a blocked one can still work by reflection, just weaker.", fontSize = 12.sp, color = Pal.muted)
    }
}
