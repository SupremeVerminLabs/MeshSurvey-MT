@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package meshsurvey.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.map.Grid
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.toolkit.Revisit
import meshsurvey.core.util.Geo

/** The saved revisit list (cached; written to local settings at once). */
fun UiModel.revisitList(): List<Pair<Double, Double>> =
    revisitCache ?: Revisit.decode(station.store.getMeta(Revisit.META_KEY)).also { revisitCache = it }
fun UiModel.setRevisitList(l: List<Pair<Double, Double>>) { revisitCache = l; station.store.setMeta(Revisit.META_KEY, Revisit.encode(l)) }


/**
 * Field Edition "Where should I go back?": squares around the map centre that a new visit would add most to, from your own
 * recorded drives. Offline. Tap one to centre the map; save the list to see R1, R2… markers on the map.
 */
@Composable
fun RevisitDialog(model: UiModel, onClose: () -> Unit) {
    val store = model.engine.store
    val now = remember { model.engine.clock.wallMs() }
    val cLat = remember { Mercator.lat(model.map.cy) }; val cLon = remember { Mercator.lon(model.map.cx) }
    var radiusKm by remember { mutableStateOf(if (model.revisitAlongTrip) -1 else 5).also { model.revisitAlongTrip = false } }
    var freshDays by remember { mutableStateOf(30) }
    var data by remember { mutableStateOf<Pair<List<meshsurvey.core.model.Observation>, List<meshsurvey.core.model.TrackPoint>>?>(null) }
    LaunchedEffect(Unit) { data = withContext(Dispatchers.Default) { store.observations(ObsFilter()) to store.track() } }
    val grid = remember(model.mapFilter.cellM) { Grid(model.mapFilter.cellM.toDouble()) }
    // The map's loaded prediction, if any, on the same square size: squares where it and your measurements disagree rank higher.
    val compared = remember(model.mapCompared, model.mapFilter.cellM) { model.mapCompared?.takeIf { it.first == model.mapFilter.cellM }?.second.orEmpty() }
    // "On screen": the part of the map showing behind this dialog (north up; when the map is turned, the circle around the screen).
    val screenBox = remember {
        model.mapViewPx?.let { (w, h) ->
            val pj = Projector(model.map, androidx.compose.ui.geometry.Size(w, h))
            if (model.map.bearing == 0.0) {
                val (n, wLon) = pj.toLatLon(androidx.compose.ui.geometry.Offset(0f, 0f)); val (sLat, eLon) = pj.toLatLon(androidx.compose.ui.geometry.Offset(w, h))
                Revisit.Box(sLat, n, wLon, eLon)
            } else null
        }
    }
    val screenRadiusM = remember { model.mapViewPx?.let { (w, h) -> kotlin.math.hypot(w.toDouble(), h.toDouble()) / 2 * Projector(model.map, androidx.compose.ui.geometry.Size(w, h)).metersPerPx(cLat) } }
    val onScreen = radiusKm == 0
    // "Along a trip" (radiusKm -1): a recorded trip is the route; only squares along it count.
    val alongTrip = radiusKm < 0
    val route = remember { RouteLimit() }
    val ranked = remember(data, radiusKm, freshDays, grid, compared, route.corridor) {
        if (alongTrip) data?.let { (o, t) -> route.corridor?.let { c ->
            val (lo, lt) = meshsurvey.core.toolkit.Corridor.limit(grid, c, o, t)
            Revisit.rank(grid, lo, lt, now, freshDays, cLat, cLon, Double.MAX_VALUE, compared = compared) } }
        else data?.let { (o, t) -> Revisit.rank(grid, o, t, now, freshDays, cLat, cLon,
            if (onScreen) screenRadiusM ?: 5000.0 else radiusKm * 1000.0, compared = compared, box = if (onScreen) screenBox else null) }
    }
    var saved by remember { mutableStateOf(model.revisitList()) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Where should I go back?", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    if (model.station.isSimulated(model.engine)) Text("SIMULATED", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Pal.warn)
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Squares in the chosen area where another visit would add the most: one visit only, nothing heard, or heard long ago. " +
                        "Parking in one spot counts as one visit. Squares you never visited are not listed, and nothing says whether a road gets you there.",
                        fontSize = 13.sp, color = Pal.muted)
                    Text(if (compared.isNotEmpty()) "Using the prediction loaded on the map: squares where your measurements are stronger or weaker than it, " +
                        "or heard where it predicted nothing, rank higher. Passing through without hearing anything does not count against it."
                        else "Load a prediction on the map to also rank squares where it and your measurements disagree.", fontSize = 12.sp, color = Pal.muted)
                    Text("Area", fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (model.mapViewPx != null) FilterChip(onScreen, { radiusKm = 0 }, { Text("On screen") }, modifier = Modifier.heightIn(min = Dimens.touch))
                        listOf(2, 5, 20).forEach { k -> FilterChip(radiusKm == k, { radiusKm = k }, { Text("$k km") }, modifier = Modifier.heightIn(min = Dimens.touch)) }
                        FilterChip(alongTrip, { radiusKm = -1 }, { Text("Along a trip") }, modifier = Modifier.heightIn(min = Dimens.touch))
                    }
                    if (alongTrip) TripChips(model, grid, route)
                    Text("Old means older than", fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(7, 30, 90).forEach { d -> FilterChip(freshDays == d, { freshDays = d }, { Text("$d days") }, modifier = Modifier.heightIn(min = Dimens.touch)) }
                    }
                    val r = ranked
                    if (r == null) { Text("Reading your recorded drives…", color = Pal.muted); return@Column }
                    if (r.isEmpty()) { Text("Nothing to go back for here: every visited square in this area was visited often and heard recently, or nothing was recorded here yet.", fontSize = 13.sp); return@Column }
                    HorizontalDivider()
                    Text("${r.size} squares, best first (tap one to see it on the map)", fontWeight = FontWeight.Bold)
                    r.take(15).forEachIndexed { i, c ->
                        val d = Geo.distanceM(cLat, cLon, c.lat, c.lon)
                        Column(Modifier.fillMaxWidth().heightIn(min = Dimens.touch)
                            .clickable { model.map.centerOn(c.lat, c.lon, 15.0); model.tabRequest = Tab.MAP; onClose() }.padding(vertical = 4.dp)) {
                            Text("${i + 1}. ${meshsurvey.core.toolkit.SignalDistance.km(d)} ${compass(Geo.bearingDeg(cLat, cLon, c.lat, c.lon))} · ${c.reasons.joinToString(" and ") { it.label.lowercase() }.replaceFirstChar { it.uppercase() }}",
                                fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("${c.visits} visit${if (c.visits == 1) "" else "s"} · ${c.receptions} packets · last visit ${model.platform.formatDateTime(c.lastVisitMs)}" +
                                (c.lastHeardMs?.let { " · last heard ${model.platform.formatDateTime(it)}" } ?: ""), fontSize = 12.sp, color = Pal.muted)
                            c.disagree?.let { Text("Prediction: ${it.label.replaceFirstChar { ch -> ch.lowercase() }}", fontSize = 12.sp,
                                color = argb(meshsurvey.core.map.PredictionCompare.color(it))) }
                        }
                    }
                    Button(onClick = { val l = r.take(10).map { it.lat to it.lon }; model.setRevisitList(l); saved = l },
                        modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text("Save the top ${minOf(10, r.size)} as my revisit list") }
                    if (saved.isNotEmpty()) {
                        Text("Saved: ${saved.size} squares, shown on the map as R1, R2… Kept on this device only.", fontSize = 12.sp, color = Pal.muted)
                        OutlinedButton(onClick = { model.setRevisitList(emptyList()); saved = emptyList() },
                            modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text("Clear the saved list") }
                    }
                }
            }
        }
    }
}

