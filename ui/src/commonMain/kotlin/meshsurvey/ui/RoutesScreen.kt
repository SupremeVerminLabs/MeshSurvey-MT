@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.plan.Bookmark
import meshsurvey.core.plan.Bookmarks
import meshsurvey.core.plan.PackReadiness
import meshsurvey.core.plan.Route
import meshsurvey.core.plan.RouteImport
import meshsurvey.core.plan.SavedRoutes

/**
 * Field Edition "Routes and spots": GPX and KML route import, map spots (bookmarks), an offline check for each, and a way into
 * the site finder focused on a route. Everything stays on this device; nothing is sent or uploaded.
 */
@Composable
fun RoutesScreen(model: UiModel) {
    val demo = model.routesDemo
    val scope = rememberCoroutineScope()
    val demoData = remember(demo, model.routesDemoAt) { model.demoRoutesNow() }
    val routes = demoData?.first ?: remember(model.routesCache) { model.routes() }
    val spots = demoData?.second ?: remember(model.bookmarksCache) { model.bookmarks() }
    var notes by remember { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var checks by remember { mutableStateOf<Map<String, List<PackReadiness.Item>>>(emptyMap()) }
    var spotName by remember { mutableStateOf("") }
    var along by remember { mutableStateOf<Long?>(null) }

    fun importFiles() {
        model.platform.openRouteFiles { files ->
            if (files.isEmpty()) return@openRouteFiles
            busy = true
            scope.launch {
                val out = ArrayList<String>()
                var newRoutes = emptyList<Route>(); var newSpots = emptyList<Bookmark>()
                withContext(Dispatchers.Default) {
                    for (f in files) {
                        val bytes = runCatching { f.read() }.getOrNull()
                        if (bytes == null) { out += "${f.name}: couldn't be read."; continue }
                        if (bytes.size > 25_000_000) { out += "${f.name}: over 25 MB, too big to import."; continue }
                        val p = RouteImport.parse(f.name, bytes.decodeToString())
                        newRoutes = newRoutes + p.routes; newSpots = newSpots + p.spots
                        out += "${f.name}: ${p.routes.size} route${if (p.routes.size == 1) "" else "s"}, ${p.spots.size} spot${if (p.spots.size == 1) "" else "s"}."
                        p.notes.forEach { out += "${f.name}: $it" }
                    }
                }
                if (newRoutes.isNotEmpty()) model.setRoutes(SavedRoutes.add(model.routes(), newRoutes))
                if (newSpots.isNotEmpty()) model.setBookmarks(Bookmarks.add(model.bookmarks(), newSpots))
                notes = out; busy = false
            }
        }
    }

    fun check(key: String, box: DoubleArray, padM: Double) {
        scope.launch { checks = checks + (key to model.packCheck(box, padM)) }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("09 / " + if (demo) "DEMO · MADE-UP ROUTES" else "ON THIS DEVICE · NOTHING SENT", fontFamily = MonoFamily,
                    fontSize = 12.sp, color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("ROUTES AND SPOTS", style = Condensed, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 2)
            }
            if (demo) GearLamp("SIMULATED", StageInk.tx)
        }

        GearPanel("R1", "IMPORT") {
            Text("Bring in a road, trail or drive as a GPX or KML file (from a GPS app, Google Earth, CalTopo, Gaia and others). " +
                "Lines become routes and single points become spots. The file stays on this device.", fontSize = 13.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !busy && !demo, onClick = { importFiles() }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                    Text(if (busy) "Reading…" else "Import GPX or KML") }
                OutlinedButton(onClick = {
                    if (!demo) model.routesDemoAt = Mercator.lat(model.map.cy) to Mercator.lon(model.map.cx)
                    model.routesDemo = !demo; checks = emptyMap(); if (demo && (model.shownRoute?.id ?: 0) < 0) model.shownRoute = null },
                    modifier = Modifier.heightIn(min = Dimens.touch)) { Text(if (demo) "Close demo" else "Show a demo") }
            }
            notes.forEach { Text(it, fontSize = 12.sp, color = if ("left out" in it || "couldn't" in it || "doesn't look" in it) Pal.warn else Pal.muted) }
        }

        GearPanel("R2", "ROUTES", right = { Text("${routes.size}", fontFamily = MonoFamily, color = Pal.muted) }) {
            if (routes.isEmpty()) Text("No routes yet. Import a GPX or KML file, or look at the demo.", fontSize = 14.sp)
            routes.forEachIndexed { i, r ->
                if (i > 0) androidx.compose.material3.HorizontalDivider(color = Pal.divider)
                val shown = model.shownRoute?.id == r.id
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(r.name, style = Condensed, fontSize = 17.sp, modifier = Modifier.weight(1f), maxLines = 2)
                        if (shown) GearLamp("ON MAP", StageInk.rx)
                    }
                    Text("${lengthText(r.lengthM)} · ${r.points.size} points", fontFamily = MonoFamily, fontSize = 12.sp, color = Pal.muted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { model.showRoute(r) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Show on map") }
                        if (shown) TextButton(onClick = { model.shownRoute = null }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Hide from map") }
                        TextButton(onClick = { check("r${r.id}", r.box(), 2_000.0) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Ready offline?") }
                        TextButton(onClick = { along = if (along == r.id) null else r.id }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                            Text(if (along == r.id) "Close the route check" else "Check along the route") }
                        TextButton(onClick = { model.showRoute(r); model.planRoute = r; model.openSiteFinder = true },
                            modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Plan repeater sites along it") }
                        if (!demo) TextButton(onClick = { model.setRoutes(model.routes().filterNot { it.id == r.id }) },
                            modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Delete", color = Pal.warn) }
                    }
                    checks["r${r.id}"]?.let { PackLines(it, "Checked for the route and 2 km either side.") }
                    if (along == r.id) RouteCheckCard(r, demo, model.platform::offlineTileSaved) { lat, lon, z ->
                        model.shownRoute = r; model.map.centerOn(lat, lon, z.toDouble()); model.tabRequest = Tab.MAP }
                }
            }
        }

        GearPanel("R3", "SPOTS", right = { Text("${spots.size}", fontFamily = MonoFamily, color = Pal.muted) }) {
            Text("Spots are places to jump back to on the map: a trailhead, a lookout, a possible repeater site.", fontSize = 13.sp, color = Pal.muted)
            if (!demo) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(spotName, { spotName = it.take(60) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = {
                    model.setBookmarks(Bookmarks.add(model.bookmarks(), listOf(Bookmark(0, spotName.ifBlank { "Spot ${model.bookmarks().size + 1}" },
                        Mercator.lat(model.map.cy), Mercator.lon(model.map.cx), model.map.zoom))))
                    spotName = ""
                }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Save map centre") }
            }
            spots.forEach { b ->
                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(b.name, style = Condensed, fontSize = 16.sp)
                    Text("${fmt(b.lat, 5)}, ${fmt(b.lon, 5)}", fontFamily = MonoFamily, fontSize = 12.sp, color = Pal.muted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { model.map.centerOn(b.lat, b.lon, b.zoom ?: 15.0); model.tabRequest = Tab.MAP },
                            modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Go there") }
                        TextButton(onClick = { check("b${b.id}", doubleArrayOf(b.lat, b.lon, b.lat, b.lon), 5_000.0) },
                            modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Ready offline?") }
                        if (!demo) TextButton(onClick = { model.setBookmarks(Bookmarks.remove(model.bookmarks(), b.id)) },
                            modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Delete", color = Pal.warn) }
                    }
                    checks["b${b.id}"]?.let { PackLines(it, "Checked for 5 km around the spot.") }
                }
            }
        }
        Text("\"Ready offline?\" only looks at what is already on this device: terrain tiles (for the site finder and predictions) and " +
            "the offline map file picked in Settings. It downloads nothing.", fontSize = 12.sp, color = Pal.muted)
    }
}

@Composable
private fun PackLines(items: List<PackReadiness.Item>, scope: String) {
    Column(Modifier.padding(start = 4.dp, top = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items.forEach { it ->
            val c: Color = when (it.state) { PackReadiness.State.READY -> Pal.ok; PackReadiness.State.PARTLY -> Pal.warn; PackReadiness.State.MISSING -> Pal.bad }
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(when (it.state) { PackReadiness.State.READY -> "●"; PackReadiness.State.PARTLY -> "◐"; PackReadiness.State.MISSING -> "○" }, color = c)
                Text("${it.what}: ${it.detail}", fontSize = 13.sp)
            }
        }
        Text(scope, fontSize = 11.sp, color = Pal.muted)
    }
}
