@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.plan.Route
import meshsurvey.core.plan.RoutePlan
import meshsurvey.core.plan.SiteFinder
import meshsurvey.core.predict.Terrain
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.predict.TerrainTile

/**
 * Field Edition route planning inside the site finder: focus the scan's sites on a route, count an existing network as already
 * covered, and pick sites one by one with the others recounted after each pick. Terrain line of sight only; sends nothing.
 */
@Composable
internal fun RoutePlanSection(model: UiModel, r: SiteFinder.Result, scanBusy: Boolean) {
    val scope = rememberCoroutineScope()
    val nodes by model.engine.nodes.collectAsState()
    val routes = remember(model.routesCache, model.routesDemo, model.routesDemoAt) {
        val saved = model.routes()
        (listOfNotNull(model.planRoute) + saved + (model.demoRoutesNow()?.first ?: emptyList()))
            .distinctBy { it.id to it.name }
    }
    var route by remember(r) { mutableStateOf(model.planRoute ?: model.shownRoute) }
    var widthM by remember { mutableStateOf(500.0) }
    var useSaved by remember { mutableStateOf(false) }
    var useRadio by remember { mutableStateOf(false) }
    val saved = model.savedSites()
    val radioRepeaters = nodes.values.filter { it.role in setOf(2, 3, 4, 11) && it.lat != null && it.lon != null }

    var focus by remember(r) { mutableStateOf<BooleanArray?>(null) }
    var cover by remember(r) { mutableStateOf<RoutePlan.Cover?>(null) }
    var covered by remember(r) { mutableStateOf<BooleanArray?>(null) }
    var chosen by remember(r) { mutableStateOf<List<SiteFinder.Site>>(emptyList()) }
    var gains by remember(r) { mutableStateOf<List<RoutePlan.Gain>>(emptyList()) }
    var busy by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var msg by remember(r) { mutableStateOf<String?>(null) }

    fun recount() { covered?.let { gains = RoutePlan.gains(r, it, focus, chosen) } }

    fun workOut() {
        msg = null
        job = scope.launch {
            try {
                val rt = route
                val f = rt?.let { RoutePlan.focus(r.grid, it, widthM) }
                if (rt != null && f == null) { msg = "\"${rt.name}\" doesn't pass through the scanned area. Scan from a point nearer the route."; return@launch }
                val network = buildList {
                    if (useSaved) saved.forEachIndexed { i, s -> add(RoutePlan.Existing("Saved site S${i + 1}", s.lat, s.lon, s.siteMastM)) }
                    if (useRadio) radioRepeaters.forEach { n -> add(RoutePlan.Existing(n.longName ?: n.shortName ?: "Node", n.lat!!, n.lon!!, r.request.siteMastM)) }
                }
                busy = if (network.isEmpty()) "Counting…" else "Working out what ${network.size} existing site${if (network.size == 1) "" else "s"} already see…"
                val store = model.platform.terrain
                val tiles = ArrayList<TerrainTile>()
                if (network.isNotEmpty()) for (t in Terrain.tilesFor(r.request.originLat, r.request.originLon, r.request.studyRadiusM + r.request.searchRadiusM))
                    store?.load(t.first, t.second)?.let { tiles += it }
                val set = TerrainSet(tiles)
                val ctx = coroutineContext
                val c = withContext(Dispatchers.Default) { RoutePlan.cover(r, { la, lo -> set.known(la, lo) }, network, isCancelled = { !ctx.isActive }) }
                    ?: run { msg = "Stopped."; return@launch }
                focus = f; cover = c; covered = c.covered; chosen = emptyList()
                gains = withContext(Dispatchers.Default) { RoutePlan.gains(r, c.covered, f) }
            } catch (e: kotlinx.coroutines.CancellationException) { msg = "Stopped."; throw e }
            catch (e: Throwable) { msg = "Couldn't work it out: ${e.message ?: e}" }
            finally { busy = null; job = null }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Route and existing network", fontWeight = FontWeight.Bold)
        Text("Rank the sites by how much of a road or trail they add, count repeaters you already have as covered, and pick sites " +
            "one at a time: after each pick the rest are counted again, so two sites that see the same valley don't both look good.",
            fontSize = 13.sp, color = Pal.muted)

        Text("Focus on", fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GearPill("Whole area", route == null) { route = null; cover = null }
            routes.forEach { rt -> GearPill(rt.name, route?.id == rt.id && route?.name == rt.name) { route = rt; cover = null } }
        }
        if (routes.isEmpty()) Text("No routes yet: import a GPX or KML file in Tools > Routes and spots.", fontSize = 12.sp, color = Pal.muted)
        if (route != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(250.0, 500.0, 1_000.0).forEach { w -> GearPill("${lengthText(w)} either side", widthM == w) { widthM = w; cover = null } }
        }

        Text("Already covered by", fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GearPill("Saved sites (${saved.size})", useSaved) { useSaved = !useSaved; cover = null }
            GearPill("Repeaters your radio knows (${radioRepeaters.size})", useRadio) { useRadio = !useRadio; cover = null }
        }
        Text("Your own spot always counts. Existing sites are judged at a ${fmt(r.request.siteMastM, 0)} m mast unless saved with another height; " +
            "repeaters come from your radio's node list and only those that report a position count.", fontSize = 12.sp, color = Pal.muted)

        busy?.let {
            Text(it, fontSize = 13.sp)
            LinearProgressIndicator(Modifier.fillMaxWidth())
            OutlinedButton(onClick = { job?.cancel() }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Stop") }
        } ?: Button(enabled = !scanBusy && r.shortlist.isNotEmpty(), onClick = { workOut() },
            modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text(if (cover == null) "Rank sites for this" else "Start over") }
        if (r.shortlist.isEmpty()) Text("The scan found no sites to rank.", fontSize = 12.sp, color = Pal.muted)
        msg?.let { Text(it, fontSize = 13.sp, color = Pal.warn) }

        val c = cover; val cov = covered
        if (c != null && cov != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                RoutePlan.focusShare(r, cov, focus)?.let { GearReadout("Route seen now", "${(it * 100).toInt()} %", if (it >= 0.8) Pal.ok else Pal.warn, width = 130.dp) }
                if (c.cast.isNotEmpty()) GearReadout("Network adds", km2(c.networkM2), width = 120.dp)
                GearReadout("Sites picked", "${chosen.size}", width = 100.dp)
            }
            if (c.skipped.isNotEmpty()) Text("Left out: ${c.skipped.joinToString()}.", fontSize = 12.sp, color = Pal.warn)
            if (c.unknownNetwork > 0) Text("${c.unknownNetwork} existing site${if (c.unknownNetwork == 1) "" else "s"} ran into missing terrain; " +
                "what they would see there isn't counted as covered.", fontSize = 12.sp, color = Pal.warn)

            chosen.forEachIndexed { i, s ->
                Text("Picked ${i + 1}: ${fmt(s.distanceM / 1000, 1)} km ${compass(s.bearingDeg)} · ground ${fmt(s.groundM, 0)} m",
                    fontSize = 13.sp, color = Pal.ok)
            }
            if (chosen.isNotEmpty()) TextButton(onClick = {
                chosen = chosen.dropLast(1)
                var cv = c.covered; chosen.forEach { cv = RoutePlan.choose(cv, it) }; covered = cv; recount()
            }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Undo last pick") }

            if (gains.isEmpty()) Text(if (route != null) "No remaining site adds anything along this route." else "No remaining site adds new area.", fontSize = 13.sp)
            gains.take(5).forEachIndexed { i, g ->
                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text("${i + 1}. ${fmt(g.site.distanceM / 1000, 1)} km ${compass(g.site.bearingDeg)} · ground ${fmt(g.site.groundM, 0)} m",
                        fontWeight = FontWeight.Bold)
                    Text(if (route != null) "Adds ${km2(g.focusM2)} along the route · ${km2(g.addedM2)} new overall"
                        else "Adds ${km2(g.addedM2)} new, counting what's already covered", fontSize = 13.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = {
                            chosen = chosen + g.site; covered = RoutePlan.choose(cov, g.site); recount()
                        }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Pick this one") }
                        TextButton(onClick = {
                            r.sites.indexOf(g.site).takeIf { it >= 0 }?.let { model.siteFinderPick = it }
                            model.map.centerOn(g.site.lat, g.site.lon, 14.0)
                        }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Centre map here") }
                    }
                }
            }
            Text("Terrain line of sight to a handheld, as in the scan above. Picks here are a plan only; nothing is saved or sent " +
                "until you save a site for a field check.", fontSize = 12.sp, color = Pal.muted)
        }
    }
}
