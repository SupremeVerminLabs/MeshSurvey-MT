@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package meshsurvey.ui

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.drawText
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.plan.Clearance
import meshsurvey.core.plan.SiteFinder
import androidx.compose.ui.graphics.Color
import meshsurvey.core.plan.SavedSite
import meshsurvey.core.plan.SavedSites
import meshsurvey.core.predict.Terrain
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.predict.TerrainTile

/**
 * Field Edition "Find a repeater site": a quick line-of-sight scan from terrain already on this device. Offline, sends nothing.
 * The last result stays in [UiModel.siteFinder] so the map can show it and the screen reopens on it.
 */
@Composable
fun SiteFinderDialog(model: UiModel, onClose: () -> Unit) {
    val store = model.platform.terrain
    val scope = rememberCoroutineScope()
    val fix by model.engine.fix.collectAsState()
    val gpsUsable = fix?.let { it.accuracyM == null || it.accuracyM!! <= 50.0 } == true
    var fromGps by remember { mutableStateOf(gpsUsable && model.planRoute == null) }
    val oLat = if (fromGps && fix != null) fix!!.lat else Mercator.lat(model.map.cy)
    val oLon = if (fromGps && fix != null) fix!!.lon else Mercator.lon(model.map.cx)

    var antenna by remember { mutableStateOf("1.5") }
    var mast by remember { mutableStateOf("6") }
    var search by remember { mutableStateOf("5") }
    var study by remember { mutableStateOf("10") }
    var stored by remember { mutableStateOf<Set<Pair<Int, Int>>>(emptySet()) }
    var noData by remember { mutableStateOf<Set<String>>(emptySet()) }
    var busy by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }
    var job by remember { mutableStateOf<Job?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { store?.let { s -> stored = s.list().map { it.latS to it.lonW }.toSet(); noData = s.noData() } }

    val req = run {
        val v = listOf(antenna, mast, search, study).map { parseNumber(it) }
        if (v.any { it == null }) null else SiteFinder.SiteRequest(originLat = oLat, originLon = oLon, originAntennaM = v[0]!!,
            siteMastM = v[1]!!, searchRadiusM = v[2]!! * 1000, studyRadiusM = v[3]!! * 1000)
    }
    val problems = req?.problems() ?: listOf("Fill in every number.")
    val needed = req?.let { Terrain.tilesFor(it.originLat, it.originLon, it.studyRadiusM) } ?: emptyList()
    val missing = needed.filter { it !in stored && Terrain.tileName(it.first, it.second) !in noData }

    fun run(r: SiteFinder.SiteRequest) {
        msg = null
        job = scope.launch {
            try {
                busy = "Loading terrain…"; progress = 0f
                val tiles = ArrayList<TerrainTile>()
                for (t in Terrain.tilesFor(r.originLat, r.originLon, r.studyRadiusM)) store?.load(t.first, t.second)?.let { tiles += it }
                val set = TerrainSet(tiles)
                busy = "Scanning the terrain…"
                val ctx = coroutineContext
                val res = withContext(Dispatchers.Default) {
                    SiteFinder.run(r, { la, lo -> set.known(la, lo) }, isCancelled = { !ctx.isActive }) { progress = it }
                }
                if (res == null) msg = "Scan cancelled." else { model.siteFinder = res; model.siteFinderPlanned = res }
            } catch (e: kotlinx.coroutines.CancellationException) {
                msg = "Scan cancelled."; throw e
            } catch (e: Throwable) {
                msg = "Scan failed: ${e.message ?: e}"
            } finally { busy = null; job = null }
        }
    }

    Dialog(onDismissRequest = { if (job == null) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Find a repeater site", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(enabled = job == null, onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Looks for high ground near you that you can reach, and that would let handhelds reach the most new area. " +
                        "Uses terrain kept on this device. Offline, sends nothing. A quick line-of-sight scan, not a coverage prediction.",
                        fontSize = 13.sp, color = Pal.muted)
                    if (store == null) {
                        Text("Terrain is not available on this device, so the site finder cannot run here.", color = Pal.warn)
                        return@Column
                    }

                    @Composable fun field(label: String, value: String, unit: String, set: (String) -> Unit) = OutlinedTextField(
                        value = value, onValueChange = set, label = { Text(label) }, suffix = { Text(unit) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    // With results on screen the scan settings fold to one line, so the results come first and the page stays short.
                    val hasResults = model.siteFinder != null
                    var settingsOpen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
                    if (hasResults) TextButton(onClick = { settingsOpen = !settingsOpen }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                        Text(if (settingsOpen) "Hide the scan settings" else "Scan settings: antenna $antenna m · mast $mast m · within $search km · area $study km")
                    }
                    if (!hasResults || settingsOpen) {
                        Text("Start from", fontWeight = FontWeight.Bold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = fromGps, enabled = gpsUsable, onClick = { fromGps = true },
                                label = { Text(if (gpsUsable) "My position (GPS)" else "My position (no usable GPS)") },
                                modifier = Modifier.heightIn(min = Dimens.touch))
                            FilterChip(selected = !fromGps, onClick = { fromGps = false }, label = { Text("Centre of the map") },
                                modifier = Modifier.heightIn(min = Dimens.touch))
                    }
                    Text("${fmt(oLat, 5)}, ${fmt(oLon, 5)}", fontSize = 12.sp, color = Pal.muted)
                    model.planRoute?.let { pr -> Text("Planning along \"${pr.name}\": start from a point near the route (the map is centred on it). " +
                        "After the scan, the route section below ranks sites by how much of the route they add.", fontSize = 12.sp, color = Pal.muted) }

                    field("Your antenna above ground", antenna, "m") { antenna = it }
                    field("Repeater mast above ground", mast, "m") { mast = it }
                    field("Look for sites within", search, "km") { search = it }
                    field("Area to cover around you", study, "km") { study = it }
                    Text("Every square in the area is judged for a handheld held at 1.5 m, on 915 MHz, in 100 m squares.",
                        fontSize = 12.sp, color = Pal.muted)
                    }
                    problems.forEach { Text(it, color = Pal.warn, fontSize = 13.sp) }

                    if (needed.isNotEmpty()) {
                        Text("Terrain needed: ${needed.size} tile${if (needed.size == 1) "" else "s"}" +
                            (if (missing.isEmpty()) ", all on this device." else ", ${missing.size} missing (${missing.joinToString { Terrain.tileName(it.first, it.second) }})."),
                            fontSize = 13.sp, color = if (missing.isEmpty()) Pal.muted else Pal.warn)
                        if (missing.isNotEmpty()) Text("Get the missing tiles in Tools > Coverage prediction (download or import). " +
                            "Without them the scan treats that ground as unknown and says so.", fontSize = 12.sp, color = Pal.muted)
                    }

                    busy?.let {
                        Text(it, fontSize = 13.sp)
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(onClick = { job?.cancel() }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Cancel") }
                    } ?: Button(enabled = req != null && problems.isEmpty(), onClick = { req?.let { run(it) } },
                        modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text("Scan for sites") }
                    msg?.let { Text(it, fontSize = 13.sp) }

                    model.siteFinder?.let { r ->
                        HorizontalDivider()
                        val saved = model.savedSites()
                        SiteFinderResults(r, isSaved = { s -> saved.any { kotlin.math.abs(it.lat - s.lat) < 1e-6 && kotlin.math.abs(it.lon - s.lon) < 1e-6 } },
                            onSave = { s -> model.setSavedSites(SavedSites.add(saved, SavedSites.from(r, s, SavedSites.nextId(saved), model.engine.clock.wallMs()))) }) { s ->
                            model.siteFinderPick = r.sites.indexOf(s).coerceAtLeast(0); model.map.centerOn(s.lat, s.lon, 14.0); model.tabRequest = Tab.MAP; onClose() }
                        if (meshsurvey.ui.sky.arCameraSupported && r.sites.isNotEmpty()) {
                            var ar by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                            Button(onClick = { ar = true }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("View sites in the camera") }
                            if (ar) androidx.compose.ui.window.Dialog(onDismissRequest = { ar = false },
                                properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
                                meshsurvey.ui.sky.SitesCamera(model, r, model.siteFinderPick.coerceIn(0, r.sites.size - 1), { model.siteFinderPick = it }) { ar = false }
                            }
                        }
                        OutlinedButton(enabled = job == null, onClick = { model.siteFinder = null; model.siteFinderPlanned = null },
                            modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Clear the results from the map") }
                        if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) {
                            // three follow-on checks sit behind one line, so the page is the results first and stays short
                            var moreChecks by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
                            HorizontalDivider()
                            TextButton(onClick = { moreChecks = !moreChecks }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                                Text(if (moreChecks) "Hide the follow-on checks" else "Follow-on checks: link check, above ideal, route planning")
                            }
                            if (moreChecks) {
                                if (r.sites.isNotEmpty()) { HorizontalDivider(); LinkCheckSection(model, r, scanBusy = job != null) }
                                HorizontalDivider(); AboveIdealSection(model, model.siteFinderPlanned ?: r, scanBusy = job != null)
                                HorizontalDivider(); RoutePlanSection(model, r, scanBusy = job != null)
                            }
                        }
                    }
                    SavedSitesList(model, busy = job != null,
                        onShow = { s -> model.map.centerOn(s.lat, s.lon, 14.0); model.tabRequest = Tab.MAP; onClose() },
                        onScanAgain = { s -> fromGps = false; antenna = fmt(s.originAntennaM, 1); mast = fmt(s.siteMastM, 1)
                            search = fmt(s.searchRadiusM / 1000, 1); study = fmt(s.studyRadiusM / 1000, 1)
                            model.map.centerOn(s.originLat, s.originLon, model.map.zoom); run(s.request()) })
                }
            }
        }
    }
}

/** Sites saved for a field check: they survive closing the app. Scan again rebuilds the full result from the saved assumptions. */
@Composable
private fun SavedSitesList(model: UiModel, busy: Boolean, onShow: (SavedSite) -> Unit, onScanAgain: (SavedSite) -> Unit) {
    val list = model.savedSites()
    if (list.isEmpty()) return
    var solarFor by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<meshsurvey.ui.fieldviews.SolarPlace?>(null) }
    solarFor?.let { p -> meshsurvey.ui.fieldviews.SolarWindowDialog(model, p) { solarFor = null } }
    HorizontalDivider()
    Text("Saved for a field check", fontWeight = FontWeight.Bold)
    list.forEachIndexed { i, s ->
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text("S${i + 1}. ${fmt(s.distanceM / 1000, 1)} km ${compass(s.bearingDeg)} of where you scanned from · ground ${fmt(s.groundM, 0)} m" +
                if (s.checked) " · checked ✓" else "", fontWeight = FontWeight.Bold, color = if (s.checked) Pal.ok else Color.Unspecified)
            Text("Added ${km2(s.addedM2)} new with a ${fmt(s.siteMastM, 1)} m mast · saved ${model.platform.formatDateTime(s.savedMs)}" +
                if (s.partial) " · the scan was partial" else "", fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { onShow(s) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Show on map") }
                TextButton(enabled = !busy, onClick = { onScanAgain(s) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Scan again") }
                TextButton(onClick = { solarFor = meshsurvey.ui.fieldviews.SolarPlace("Site S${i + 1}", s.lat, s.lon) },
                    modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Solar window") }
                TextButton(onClick = { model.setSavedSites(list.map { if (it.id == s.id) it.copy(checked = !it.checked) else it }) },
                    modifier = Modifier.heightIn(min = Dimens.touch)) { Text(if (s.checked) "Mark not checked" else "Mark checked") }
                TextButton(onClick = { model.setSavedSites(list.filterNot { it.id == s.id }) },
                    modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Remove", color = Pal.warn) }
            }
        }
    }
    var comparing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (comparing) meshsurvey.ui.fieldviews.SiteCompareDialog(model) { comparing = false }
    OutlinedButton(onClick = { comparing = true }, modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) {
        Text("Compare these sites: repeaters in view, winter sun, access, evidence")
    }
    Text("Saved on this device only. \"Checked\" is your own note after visiting; it does not change any figure.", fontSize = 12.sp, color = Pal.muted)
    // Skyline: which way each saved site lies from where you are now (true bearings), turning with the phone's compass
    var pointing by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    TextButton(onClick = { pointing = !pointing }, modifier = Modifier.heightIn(min = Dimens.touch)) {
        Text(if (pointing) "Hide the site compass" else "Which way are they from here?")
    }
    if (pointing) {
        val fix by model.engine.fix.collectAsState()
        val f = fix
        if (f == null) Text("No position yet: the site compass needs to know where you are.", fontSize = 13.sp, color = Pal.warn)
        else {
            val heading by androidx.compose.runtime.produceState<Float?>(null, model.platform) {
                model.platform.compassHeadings()?.collect { value = it }
            }
            var now by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(model.engine.clock.wallMs()) }
            androidx.compose.runtime.LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(5_000); now = model.engine.clock.wallMs() } }
            val targets = androidx.compose.runtime.remember(list, f.lat, f.lon) {
                meshsurvey.ui.studies.Skyline.targets(f.lat, f.lon, list.mapIndexed { i, s -> "S${i + 1}" to (s.lat to s.lon) }, list.map { it.savedMs })
            }
            val age = ((now - (f.positionTimeMs ?: f.wallMs)) / 1000).coerceAtLeast(0)
            meshsurvey.ui.studies.SkylineStudy(targets, heading, age, model.reducedMotion, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun SiteFinderResults(r: SiteFinder.Result, isSaved: (SiteFinder.Site) -> Boolean, onSave: (SiteFinder.Site) -> Unit,
                              onShow: (SiteFinder.Site) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Results", fontWeight = FontWeight.Bold)
        if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) SiteFinder.leadSentence(r)?.let { Text(it, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
        Text("From where you stand, handhelds can be reached over ${km2(r.baselineM2)} of the ${km2(r.studyM2)} area. " +
            "${r.contendersCast} candidate site${if (r.contendersCast == 1) "" else "s"} checked.", fontSize = 13.sp)
        if (r.partial) Text("Partial: ${km2(r.excludedM2)} of the area has no terrain and was left out of every count. " +
            "The order could change once those tiles are added.", fontSize = 13.sp, color = Pal.warn)
        r.emptyReason?.let { Text(it, fontSize = 13.sp, color = Pal.warn) }
        r.sites.forEachIndexed { i, s ->
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text("${i + 1}. ${fmt(s.distanceM / 1000, 1)} km ${compass(s.bearingDeg)} · ground ${fmt(s.groundM, 0)} m",
                    fontWeight = FontWeight.Bold)
                Text("Adds ${km2(s.reach.addedM2)} new · ${km2(s.reach.sharedM2)} you already reach", fontSize = 13.sp)
                Text(linkText(s.link), fontSize = 13.sp,
                    color = if (s.link.status == Clearance.Status.CLEAR) Pal.ok else Pal.warn)
                // Toolkit 2A: the ground between you and the site, the first one open
                val chart = if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) androidx.compose.runtime.remember(s, r.request) {
                    Clearance.chart(s.profile, s.profileM, r.request.freqMHz, r.request.originAntennaM, r.request.siteMastM, r.request.k) } else null
                var showProfile by androidx.compose.runtime.saveable.rememberSaveable(i) { androidx.compose.runtime.mutableStateOf(i == 0) }
                if (chart != null && showProfile) ProfileChart(chart, "You", "Site · ${fmt(chart.totalM / 1000, 1)} km · ${fmt(r.request.siteMastM, 0)} m mast")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (chart != null) TextButton(onClick = { showProfile = !showProfile }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                        Text(if (showProfile) "Hide ground profile" else "Ground profile") }
                    TextButton(onClick = { onShow(s) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Show on map") }
                    val saved = isSaved(s)
                    TextButton(enabled = !saved, onClick = { onSave(s) }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                        Text(if (saved) "Saved ✓" else "Save for a field check") }
                }
            }
        }
        if (meshsurvey.core.toolkit.BuildVariant.fieldEdition && r.sites.isNotEmpty())
            Text("Ground profile: brown is the ground with the earth's curve, the line is the straight path from your antenna to " +
                "the mast top, and the dashed line is the lower edge of the space the signal needs. Ground above the dashed line " +
                "weakens the signal; the dot marks the tightest point.", fontSize = 12.sp, color = Pal.muted)
        Text("Line of sight only (k = 4/3 earth bulge, first Fresnel zone on your link). Trees, buildings and access are not " +
            "known: go and look before you mount anything.", fontSize = 12.sp, color = Pal.muted)
    }
}

internal fun km2(m2: Double) = "${fmt(m2 / 1e6, if (m2 < 1e7) 1 else 0)} km²"

internal fun compass(deg: Double): String =
    listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(((deg % 360) + 360 + 22.5) / 45).toInt() % 8]

private fun linkText(l: Clearance.Result) = when (l.status) {
    Clearance.Status.CLEAR -> "Your link to it is clear (${fmt(l.minFresnelMarginM, 0)} m to spare at the tightest point)"
    Clearance.Status.FRESNEL_INTRUSION -> "Your link to it has line of sight, but ground is inside the radio path (Fresnel zone): expect a weaker signal"
    Clearance.Status.OBSTRUCTED -> "Your link to it is blocked"
    Clearance.Status.UNKNOWN -> "Your link to it crosses ground with no terrain"
}

/** Ground between you and one site (toolkit 2A). Heights are drawn stretched: a profile is much longer than it is tall. */
@Composable
internal fun ProfileChart(c: Clearance.Chart, startLabel: String, endLabel: String, height: androidx.compose.ui.unit.Dp = 110.dp,
                          cross: Double? = null, onCross: ((Double) -> Unit)? = null) {
    val tm = androidx.compose.ui.text.rememberTextMeasurer()
    val fg = MaterialTheme.colorScheme.onSurface
    val line = if (c.worst < 0 || c.fresnelLow[c.worst] >= c.ground[c.worst]) Pal.ok else Pal.warn
    val groundCol = androidx.compose.ui.graphics.Color(0xFF8A6A45)
    val dot = Pal.warn
    val pick = if (onCross == null) Modifier else Modifier.pointerInput(c) {
        detectTapGestures { onCross((it.x / size.width).toDouble().coerceIn(0.0, 1.0)) }
    }.pointerInput(c) {
        detectHorizontalDragGestures { ch, _ -> onCross((ch.position.x / size.width).toDouble().coerceIn(0.0, 1.0)) }
    }
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(height).padding(vertical = 4.dp).then(pick)) {
        val bottom = size.height - 16.dp.toPx()
        val pad = (c.maxY - c.minY).coerceAtLeast(10.0) * 0.08
        val lo = c.minY - pad; val hi = c.maxY + pad
        fun x(d: Double) = (d / c.totalM * size.width).toFloat()
        fun y(v: Double) = (bottom - (v - lo) / (hi - lo) * bottom).toFloat()
        val ground = androidx.compose.ui.graphics.Path().apply {
            moveTo(0f, bottom); c.distM.indices.forEach { lineTo(x(c.distM[it]), y(c.ground[it])) }; lineTo(size.width, bottom); close()
        }
        drawPath(ground, groundCol.copy(alpha = 0.55f))
        // One path, so the dashes run on along the whole edge instead of restarting at every point
        val edge = androidx.compose.ui.graphics.Path().apply {
            c.distM.indices.forEach { if (it == 0) moveTo(x(c.distM[it]), y(c.fresnelLow[it])) else lineTo(x(c.distM[it]), y(c.fresnelLow[it])) }
        }
        drawPath(edge, line.copy(alpha = 0.85f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx(),
            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
        drawLine(line, androidx.compose.ui.geometry.Offset(0f, y(c.ray.first())), androidx.compose.ui.geometry.Offset(size.width, y(c.ray.last())), 2.dp.toPx())
        if (c.worst >= 0) drawCircle(dot, 4.dp.toPx(), androidx.compose.ui.geometry.Offset(x(c.distM[c.worst]), y(c.ground[c.worst])))
        val st = androidx.compose.ui.text.TextStyle(fontSize = 10.sp, color = fg.copy(alpha = 0.75f))
        cross?.let { f -> val cx = (f * size.width).toFloat()
            drawLine(fg.copy(alpha = 0.8f), androidx.compose.ui.geometry.Offset(cx, 0f), androidx.compose.ui.geometry.Offset(cx, bottom), 1.dp.toPx()) }
        drawText(tm.measure(startLabel, st), topLeft = androidx.compose.ui.geometry.Offset(2f, bottom + 2.dp.toPx()))
        val end = tm.measure(endLabel, st)
        drawText(end, topLeft = androidx.compose.ui.geometry.Offset(size.width - end.size.width - 2f, bottom + 2.dp.toPx()))
        drawText(tm.measure("${fmt(hi, 0)} m", st), topLeft = androidx.compose.ui.geometry.Offset(2f, 0f))
    }
}
