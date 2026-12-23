@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.plan.LinkPlan
import meshsurvey.core.plan.Route
import meshsurvey.core.plan.RouteImport
import meshsurvey.core.plan.RoutePoint
import meshsurvey.core.plan.SavedRoutes
import meshsurvey.core.planner.Band
import meshsurvey.core.planner.BandScale
import meshsurvey.core.planner.Footprint
import meshsurvey.core.planner.LinkState
import meshsurvey.core.planner.Mount
import meshsurvey.core.planner.PlannerArea
import meshsurvey.core.planner.PlannerLink
import meshsurvey.core.planner.Propagation
import meshsurvey.core.planner.RepeaterLinks
import meshsurvey.core.planner.RouteForecast
import meshsurvey.core.planner.RidgeOptimizer
import meshsurvey.core.planner.RouteLayers
import meshsurvey.core.planner.Contours
import meshsurvey.core.planner.PlannerRoute
import meshsurvey.core.planner.PlannerTarget
import meshsurvey.core.view3d.LocalFrame
import meshsurvey.ui.Mercator
import meshsurvey.ui.UiModel
import meshsurvey.ui.routes
import meshsurvey.ui.setRoutes
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

internal object PInk {
    val bg = Color(0xFF0E1D29); val panel = Color(0xFF112434); val line = Color(0xFF29455A)
    val text = Color(0xFFF0FBFF); val dim = Color(0xFF9FB6C4); val sel = Color(0xFF71F3CD); val predicted = Color(0xFFFFBC70)
}

internal fun rgb(c: Int, alpha: Float = 1f) = Color(0xFF000000 or c.toLong()).copy(alpha = alpha)

internal fun linkColour(s: LinkState) = when (s) {
    LinkState.FAVOURABLE -> Color(0xFF3DFF6E); LinkState.MARGINAL -> Color(0xFFFFE04A)
    LinkState.UNFAVOURABLE -> Color(0xFFF0453A); LinkState.UNKNOWN -> Color(0xFF8C96A0)
}

/** What the calculation produced for one radio position. */
private class Calc(val fp: Footprint, val handheldKm2: Double?, val volume: List<Footprint>, val links: List<PlannerLink>, val reach: Map<String, Boolean>)

/**
 * The Dynamic Propagation Planner (spec "Dynamic Propagation Planner", parts 1, 2 and 6 so far): a virtual radio moves along a route
 * over 3D terrain and the predicted coverage around it is redrawn as it moves. A quick estimate is shown while the slider is dragged
 * or playing; the terrain model (Longley-Rice) replaces it once the slider rests. Everything shown is modelled, labelled PREDICTED,
 * and kept apart from recorded measurements. Reads stored nodes and terrain only: nothing is sent to a radio.
 */
@Composable
fun PropagationPlanner(model: UiModel, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val st = remember { PlannerState(model) }
    LaunchedEffect(Unit) {
        st.scale = if (model.signalPalette == meshsurvey.core.map.SignalPalette.COLOUR_SAFE) BandScale.COLOUR_SAFE else BandScale.CLASSIC
        st.loadNodes()
        st.loadSaved()
        val req = model.plannerRequest
        val shown = model.shownRoute
        if (req != null) {
            // A virtual node from Node Builder (or another tool): use its radio, stand it where it was placed, start a plan with it.
            model.plannerRequest = null
            st.profiles = st.profiles.filterNot { it.id == req.profile.id } + req.profile
            st.useProfile(req.profile)
            val la = req.lat ?: Mercator.lat(model.map.cy); val lo = req.lon ?: Mercator.lon(model.map.cx)
            st.setRoute(listOf(RoutePoint(la, lo)), req.name)
            st.scenario = meshsurvey.core.planner.NetworkPlan.Scenario("nb-${req.profile.id}", req.name,
                listOf(meshsurvey.core.planner.NetworkPlan.Node(req.profile.id, req.name, la, lo, req.profile, proposed = true)))
        } else if (shown != null && shown.points.size >= 2) st.setRoute(shown.points, shown.name) else exampleRoute(model, st)
    }
    PlannerBody(st, onClose, modifier)
}

/** The planner for a prepared state (the screen above, or a test with its own terrain). */
@Composable
fun PlannerBody(st: PlannerState, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val model = st.model
    val scope = rememberCoroutineScope()
    // Terrain for the current square.
    LaunchedEffect(st.area) {
        val a = st.area ?: return@LaunchedEffect
        if (st.model == null) return@LaunchedEffect   // a test supplies its own grid
        st.terrainNote = "Loading terrain…"
        st.trails = emptyList()
        val (g, msg) = st.loadArea(a)
        st.grid = g; st.terrainNote = msg
        if (st.scenario != null) runNetwork(st, this)
    }
    // Playback: the whole route in about 45 s at 1×.
    LaunchedEffect(st.playing, st.speed) {
        if (!st.playing) return@LaunchedEffect
        var last = withFrameMillis { it }
        while (st.playing && isActive) {
            val now = withFrameMillis { it }
            st.f = (st.f + (now - last) / 45_000f * st.speed).coerceAtMost(1f)
            last = now
            if (st.f >= 1f) st.playing = false
        }
    }
    // Follow camera: turn smoothly to look along the direction of travel.
    LaunchedEffect(st.follow) {
        if (!st.follow) return@LaunchedEffect
        st.orbit = st.orbit.copy(distance = minOf(st.orbit.distance, 1.4), pitchDeg = minOf(st.orbit.pitchDeg, 30.0))
        // Turn only while there is turning to do, so a resting view asks for no frames (and tests can go idle).
        snapshotFlow { st.position()?.headingDeg }.collectLatest { want ->
            if (want == null) return@collectLatest
            while (isActive) {
                val cur = st.orbit.yawDeg
                val diff = ((want - cur + 540) % 360) - 180
                if (kotlin.math.abs(diff) <= 0.5) break
                withFrameMillis { }
                st.orbit = st.orbit.copy(yawDeg = (cur + diff * 0.12 + 360) % 360)
            }
        }
    }
    // Route forecast: whenever the route, radio or destinations change (not on every slider move).
    LaunchedEffect(Unit) {
        snapshotFlow { listOf(st.route, st.radio, st.locked, st.nodes, st.grid, st.terrain) }.collectLatest {
            val route = st.route ?: return@collectLatest
            if (st.grid == null) return@collectLatest
            val targets = st.locked.ifEmpty { nearestRepeaters(st, route) }
            if (targets.isEmpty()) { st.forecast = null; return@collectLatest }
            // Repeaters up to 40 km out: read the tiles along their paths too, not only those under the square. New tiles
            // change st.terrain, which runs this (and the links below) again with them.
            st.ensureTilesFor(route, targets)
            val job = coroutineContext[Job]
            val elev = st.elevation()
            st.forecast = withContext(Dispatchers.Default) { RouteForecast.run(route, st.radio, targets, elev, if (st.android) 120 else 200) { job?.isActive == false } }
        }
    }
    // Route coverage layers, only while one is shown.
    LaunchedEffect(Unit) {
        snapshotFlow { listOf(st.route, st.radio, st.grid, st.layerKind != null) }.collectLatest {
            val route = st.route ?: return@collectLatest
            val g = st.grid ?: return@collectLatest
            if (st.layerKind == null) return@collectLatest
            val job = coroutineContext[Job]
            st.layers = withContext(Dispatchers.Default) { RouteLayers.run(g, route, st.radio, if (st.android) 24 else 40) { job?.isActive == false } }
        }
    }
    // Calculation: quick on every move, detailed once still. collectLatest drops a detailed run as soon as the radio moves again.
    LaunchedEffect(Unit) {
        snapshotFlow { listOf(st.grid, st.route, st.f, st.radio, st.view, st.locked, st.dragging || st.playing, st.nodes, st.terrain) }.collectLatest { k ->
            if (st.exporting) return@collectLatest
            val g = st.grid ?: return@collectLatest
            val pos = st.position() ?: return@collectLatest
            PlannerArea.follow(st.area ?: return@collectLatest, pos.lat, pos.lon)?.let { st.area = it; return@collectLatest }
            val moving = k[6] as Boolean
            val radio = st.radio
            val x = g.frame.x(pos.lon); val y = g.frame.y(pos.lat)
            val elev = st.elevation()
            val inArea = st.nodes.filter { g.inside(g.frame.x(it.target.lon), g.frame.y(it.target.lat)) || st.locked.any { l -> l.id == it.target.id } }.take(80)
            val quick = withContext(Dispatchers.Default) {
                // The real ground under the radio (terrain tile), so the antenna isn't put on the coarse grid's smoothed summit.
                val tg = elev.at(pos.lat, pos.lon)
                val fp = Propagation.fast(g, x, y, radio, st.stride, txGroundM = tg)
                // Same quick calculation on both sides, so the comparison never mixes the quick and detailed models.
                val hh = if (radio.antennaM != Mount.HANDHELD.metres)
                    Propagation.fast(g, x, y, radio, 2, txGroundM = tg).areaKm2(g) - Propagation.fast(g, x, y, radio.copy(antennaM = Mount.HANDHELD.metres), 2, txGroundM = tg).areaKm2(g) else null
                val vol = if (st.view == meshsurvey.ui.planner.PlannerView.VOLUME)
                    Propagation.VOLUME_HEIGHTS.drop(1).map { h -> Propagation.fast(g, x, y, radio, 2, h, tg) } else emptyList()
                val links = st.locked.map { RepeaterLinks.evaluate(pos.lat, pos.lon, radio, it, elev, detailed = false) }
                val reach = inArea.associate { it.target.id to RepeaterLinks.evaluate(pos.lat, pos.lon, radio, it.target, elev, false, 150.0, 120).reachable }
                Calc(fp, hh, vol, links, reach)
            }
            st.footprint = quick.fp; st.handheldGainKm2 = quick.handheldKm2; st.volume = quick.volume; st.links = quick.links; st.reach = quick.reach
            if (st.trailsOn) {
                val lastAt = st.trails.lastOrNull()?.second
                if (lastAt == null || kotlin.math.hypot(lastAt.first - x, lastAt.second - y) > g.step * 3)
                    st.trails = (st.trails + (Contours.segments(quick.fp.margin, quick.fp.n, 0f) to (x to y))).takeLast(10)
            }
            if (moving) return@collectLatest
            delay(250)
            val job = coroutineContext[Job]
            val detailed = withContext(Dispatchers.Default) {
                val fp = Propagation.detailed(g, x, y, radio, elev, stepM = 90.0, isCancelled = { job?.isActive == false })
                val links = st.locked.map { RepeaterLinks.evaluate(pos.lat, pos.lon, radio, it, elev, detailed = true) }
                fp to links
            }
            detailed.first?.let { st.footprint = it }
            st.links = detailed.second
        }
    }

    BoxWithConstraints(modifier.background(PInk.bg).testTag("planner")) {
        val wide = maxWidth > 760.dp
        if (st.cinema) Box(Modifier.fillMaxSize()) { CinemaStage(st, scope) }
        else if (wide) Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) { Stage(st, onClose) }
            Box(Modifier.width(340.dp).fillMaxHeight().background(PInk.panel)) { Inspector(st, model, scope) }
        } else Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) { Stage(st, onClose) }
            Box(Modifier.fillMaxWidth().heightIn(max = 300.dp).background(PInk.panel)) { Inspector(st, model, scope) }
        }
    }
}

/** A straight line through the map centre so the planner works before any route exists. */
private fun exampleRoute(model: UiModel, st: PlannerState) {
    val lat = Mercator.lat(model.map.cy); val lon = Mercator.lon(model.map.cx)
    val f = LocalFrame(lat, lon)
    st.setRoute(listOf(RoutePoint(lat, f.lon(-2_500.0)), RoutePoint(lat, f.lon(2_500.0))), "Example line through the map centre")
}

@Composable
private fun BoxScope.Stage(st: PlannerState, onClose: () -> Unit) {
    PlannerScene(st, Modifier.fillMaxSize())
    // Top bar: what this is, view mode, close.
    Row(Modifier.align(Alignment.TopStart).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Chip("PREDICTED", false, "planner.predicted", PInk.predicted) {}
        PlannerView.entries.forEach { v -> Chip(v.label, st.view == v, "planner.view.${v.name.lowercase()}") { st.view = v } }
        Chip("CINEMA", false, "planner.cinema") { st.cinema = true; st.follow = true; st.f = 0f; st.playing = true }
    }
    Row(Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 54.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("FOLLOW", st.follow, "planner.follow") { st.follow = !st.follow }
        Chip("FRESNEL", st.fresnel, "planner.fresnel") { st.fresnel = !st.fresnel }
        Chip("CUTAWAY", st.cutaway, "planner.cutawayToggle") { st.cutaway = !st.cutaway }
    }
    Row(Modifier.align(Alignment.TopEnd).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("−", false, "planner.out") { st.orbit = st.orbit.zoomed(1 / 1.25f) }
        Chip("+", false, "planner.in") { st.orbit = st.orbit.zoomed(1.25f) }
        Chip("CLOSE", true, "planner.close") { st.playing = false; onClose() }
    }
    // Antenna height: a vertical slider on the right edge (spec 6).
    Column(Modifier.align(Alignment.CenterEnd).padding(end = 6.dp, top = 56.dp, bottom = 80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("${fmtM(st.radio.antennaM)}", color = PInk.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("planner.height"))
        Slider(st.radio.antennaM.toFloat(), { st.radio = st.radio.copy(antennaM = (it * 2).roundToInt() / 2.0) }, valueRange = 0.5f..40f,
            onValueChangeFinished = {},
            modifier = Modifier.vertical().width(200.dp).testTag("planner.heightSlider"),
            colors = SliderDefaults.colors(thumbColor = PInk.sel, activeTrackColor = PInk.sel, inactiveTrackColor = PInk.line))
        Text("ANT", color = PInk.dim, fontSize = 11.sp)
    }
    // Cutaway between the radio and the selected node, above the slider (spec 5).
    val sel = st.selected()
    if (st.cutaway && sel != null) Cutaway(sel, Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 56.dp, bottom = 110.dp).widthIn(max = 560.dp))
    // Elevation profile under the view, coloured by the forecast and synced with the slider (spec 4).
    if (st.route != null) ElevationProfile(st, Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(bottom = 48.dp).height(54.dp))
    // Route slider and playback along the bottom (spec 1).
    val r = st.route
    if (r != null) Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(PInk.bg.copy(alpha = .82f)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip(if (st.playing) "PAUSE" else "PLAY", st.playing, "planner.play") {
            if (!st.playing && st.f >= 1f) st.f = 0f
            st.playing = !st.playing
        }
        Chip("${fmtSpeed(st.speed)}×", false, "planner.speed") { st.speed = when (st.speed) { 0.5f -> 1f; 1f -> 2f; 2f -> 4f; else -> 0.5f } }
        Slider(st.f, { st.playing = false; st.dragging = true; st.f = it }, onValueChangeFinished = { st.dragging = false },
            modifier = Modifier.weight(1f).testTag("planner.slider"),
            colors = SliderDefaults.colors(thumbColor = PInk.sel, activeTrackColor = PInk.sel, inactiveTrackColor = PInk.line))
        Text("${fmtKm(r.lengthM * st.f)} / ${fmtKm(r.lengthM)}", color = PInk.text, fontSize = 12.sp, modifier = Modifier.testTag("planner.along"))
    }
}

/** Cinematic playback: controls hidden, the camera follows the radio, with recording to MP4 or GIF (spec 10). */
@Composable
private fun BoxScope.CinemaStage(st: PlannerState, scope: kotlinx.coroutines.CoroutineScope) {
    val tm = androidx.compose.ui.text.rememberTextMeasurer()
    PlannerScene(st, Modifier.fillMaxSize())
    Text(st.routeName.uppercase(), color = PInk.text, fontSize = 16.sp, letterSpacing = 1.sp, modifier = Modifier.align(Alignment.TopStart).padding(14.dp))
    Text("PREDICTED · model estimate from terrain, not measured", color = PInk.predicted, fontSize = 12.sp,
        modifier = Modifier.align(Alignment.BottomStart).padding(14.dp).testTag("planner.cinema.caption"))
    Row(Modifier.align(Alignment.TopEnd).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val p = st.exportProgress
        if (p != null) Chip("RECORDING ${(p * 100).roundToInt()} %", true, "planner.cinema.progress") {}
        else {
            Chip(if (st.playing) "PAUSE" else "PLAY", st.playing, "planner.cinema.play") { if (!st.playing && st.f >= 1f) st.f = 0f; st.playing = !st.playing }
            PlannerCinema.Format.entries.forEach { fmt ->
                Chip("RECORD ${fmt.label}", false, "planner.cinema.${fmt.ext}") {
                    st.playing = false
                    scope.launch {
                        st.exportProgress = 0f
                        val bytes = runCatching { PlannerCinema.export(st, tm, fmt, progress = { st.exportProgress = it }) }
                        st.exportProgress = null
                        bytes.onSuccess { b ->
                            val m = st.model
                            if (m == null) st.note = "Clip made (${b.size / 1024} KB)."
                            else m.platform.saveBytes("meshsurvey-planner.${fmt.ext}", fmt.mime, b) { path -> st.note = if (path == null) "Clip not saved." else "Clip saved: $path" }
                        }.onFailure { e -> st.note = "Couldn't make the clip: ${e.message}" }
                    }
                }
            }
        }
        Chip("EXIT", true, "planner.cinema.exit") { st.cinema = false; st.playing = false; st.follow = false }
    }
}

/** Turns a horizontal control upright (bottom = low). */
private fun Modifier.vertical() = this
    .graphicsLayer { rotationZ = 270f; transformOrigin = TransformOrigin(0f, 0f) }
    .layout { m, c ->
        val p = m.measure(Constraints(minWidth = c.minHeight, maxWidth = c.maxHeight, minHeight = c.minWidth, maxHeight = c.maxWidth))
        layout(p.height, p.width) { p.place(-p.width, 0) }
    }

@Composable
internal fun Chip(text: String, on: Boolean, tag: String = "", tint: Color = PInk.text, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, if (on) PInk.sel else tint.copy(alpha = .8f), RoundedCornerShape(8.dp))
        .background(if (on) PInk.sel.copy(alpha = .16f) else PInk.bg.copy(alpha = .78f)).clickable(onClick = onClick)
        .then(if (tag.isNotEmpty()) Modifier.testTag(tag) else Modifier).padding(horizontal = 11.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center) {
        Text(text, color = tint, fontSize = 12.sp, letterSpacing = 1.sp)
    }
}

@Composable
private fun Inspector(st: PlannerState, model: UiModel?, scope: kotlinx.coroutines.CoroutineScope) {
    var pickRoute by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("planner.inspector"), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text("PROPAGATION PLANNER  /  PREDICTED", color = PInk.predicted, fontSize = 12.sp, letterSpacing = 1.sp)
        Text("Model estimate from terrain, not a measurement and not a guarantee.", color = PInk.dim, fontSize = 12.sp)
        val pos = st.position(); val g = st.grid; val fp = st.footprint
        Text(st.routeName.ifEmpty { "No route yet" }, color = PInk.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("planner.route"))
        if (pos != null && g != null) {
            val ground = g.at(g.frame.x(pos.lon), g.frame.y(pos.lat))
            Readout("Radio", "${fmt5(pos.lat)}, ${fmt5(pos.lon)}")
            Readout("Ground", if (g.knownAt(g.frame.x(pos.lon), g.frame.y(pos.lat))) "${ground.roundToInt()} m" else "no terrain")
            Readout("Antenna", "${fmtM(st.radio.antennaM)} above ground")
            if (fp != null) {
                val km2 = fp.areaKm2(g)
                Readout("Predicted reach", "${fmt1(km2)} km² at 0 dB margin or better", "planner.area")
                st.handheldGainKm2?.let { d -> Readout("vs handheld", "${if (d >= 0) "+" else "−"}${fmt1(kotlin.math.abs(d))} km² (quick estimate)", "planner.gain") }
                Readout("Calculation", (if (fp.detailed) "Terrain model (Longley-Rice)" else "Quick preview (knife edge)") +
                    (if (st.radio.calibrationDb != 0.0) ", calibrated ${fmtSigned(st.radio.calibrationDb)} dB" else ""), "planner.quality")
            }
            val inArea = st.reach.size
            if (inArea > 0) Readout("Reachable nodes", "${st.reach.values.count { it }} of $inArea in this area (predicted)", "planner.reach")
        }
        if (st.terrainNote.isNotEmpty()) Text(st.terrainNote, color = PInk.predicted, fontSize = 12.sp, modifier = Modifier.testTag("planner.note"))
        if (st.note.isNotEmpty()) Text(st.note, color = PInk.dim, fontSize = 12.sp)
        // Antenna presets (spec 6).
        Text("ANTENNA", color = PInk.dim, fontSize = 11.sp, letterSpacing = 1.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Mount.entries.forEach { m -> Chip(m.label, st.radio.antennaM == m.metres, "planner.mount.${m.name.lowercase()}") { st.radio = st.radio.copy(antennaM = m.metres) } }
        }
        ProfileSection(st, model)
        // Locked repeaters (spec 3).
        Text("REPEATER LOCK", color = PInk.dim, fontSize = 11.sp, letterSpacing = 1.sp)
        if (st.links.isEmpty()) Text(if (st.nodes.isEmpty()) "No saved nodes with a position yet." else "Tap a node on the terrain, or one below, to lock it as a destination.",
            color = PInk.dim, fontSize = 12.sp)
        st.links.forEach { l -> LinkRow(l, st.selected()?.target?.id == l.target.id, { st.selectedLink = l.target.id }) { st.toggleLock(l.target) } }
        // Ridgeline optimisation (spec 7).
        Text("RIDGELINE OPTIMISER  /  PREDICTED", color = PInk.dim, fontSize = 11.sp, letterSpacing = 1.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val drawingRidge = st.drawing && st.drawFor == DrawFor.RIDGE
            Chip(if (drawingRidge && !st.ridgeArea) "DONE" else "RIDGELINE", drawingRidge && !st.ridgeArea, "planner.ridge.line") {
                if (drawingRidge) st.drawing = false
                else { st.drawFor = DrawFor.RIDGE; st.ridgeArea = false; st.ridgePts = emptyList(); st.ridge = null; st.drawing = true; st.playing = false
                    st.note = "Tap along the ridgeline, then DONE and RANK." }
            }
            Chip(if (drawingRidge && st.ridgeArea) "DONE" else "AREA", drawingRidge && st.ridgeArea, "planner.ridge.area") {
                if (drawingRidge) st.drawing = false
                else { st.drawFor = DrawFor.RIDGE; st.ridgeArea = true; st.ridgePts = emptyList(); st.ridge = null; st.drawing = true; st.playing = false
                    st.note = "Tap the corners of the area, then DONE and RANK." }
            }
            Chip("USE ROUTE", false, "planner.ridge.route") { st.ridgeArea = false; st.ridgePts = st.points; st.ridge = null }
            Chip("SUN", st.ridgeSolar, "planner.ridge.sun") { st.ridgeSolar = !st.ridgeSolar }
            if (st.ridgePts.size >= (if (st.ridgeArea) 3 else 2) && !st.drawing) Chip(if (st.ridgeBusy) "RANKING…" else "RANK", false, "planner.ridge.rank") {
                if (!st.ridgeBusy) runRidge(st, scope)
            }
        }
        val ranked = st.ridge
        if (ranked != null) {
            if (ranked.isEmpty()) Text("No spots with terrain data there.", color = PInk.dim, fontSize = 12.sp)
            else {
                val c = ranked[st.ridgeIndex.coerceIn(0, ranked.size - 1)]
                Text("#${st.ridgeIndex + 1} of ${ranked.size}: score ${(c.score * 100).roundToInt()}, ground ${c.groundM.roundToInt()} m, ${fmt1(c.areaKm2)} km², " +
                    "${c.repeaters} repeater${if (c.repeaters == 1) "" else "s"}, ${c.destinations} destination${if (c.destinations == 1) "" else "s"}, horizon ${fmt1(c.horizonDeg)}°" +
                    if (st.ridgeSolar) ", sun ${(c.solar * 100).roundToInt()} %" else "", color = PInk.text, fontSize = 13.sp, modifier = Modifier.testTag("planner.ridge.pick"))
                if (ranked.size > 1) Slider(st.ridgeIndex.toFloat(), { st.ridgeIndex = it.roundToInt(); refreshRidgeCoverage(st, scope) }, valueRange = 0f..(ranked.size - 1).toFloat(),
                    steps = (ranked.size - 2).coerceAtLeast(0), modifier = Modifier.fillMaxWidth().testTag("planner.ridge.slider"),
                    colors = SliderDefaults.colors(thumbColor = PInk.sel, activeTrackColor = PInk.sel, inactiveTrackColor = PInk.line))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("SHOW ITS COVERAGE", st.ridgeCoverage, "planner.ridge.coverage") { st.ridgeCoverage = !st.ridgeCoverage; refreshRidgeCoverage(st, scope) }
                    Chip("PUT RADIO HERE", false, "planner.ridge.place") {
                        st.setRoute(listOf(RoutePoint(c.lat, c.lon)), "Ridge spot #${st.ridgeIndex + 1}")
                    }
                }
                Text("Weights: coverage 35 %, existing repeaters 20 %, destinations (locked nodes) 20 %, redundancy 10 %, open horizon 15 %" +
                    if (st.ridgeSolar) ", sun 15 %." else ".", color = PInk.dim, fontSize = 11.sp)
            }
        }
        // Measured versus predicted (spec 9).
        Text("MEASURED VS PREDICTED", color = PInk.dim, fontSize = 11.sp, letterSpacing = 1.sp)
        val selT = st.selected()?.target
        if (selT == null || model == null) Text("Lock a node to compare its prediction with what you recorded from it.", color = PInk.dim, fontSize = 12.sp)
        else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(if (st.mvpBusy) "COMPARING…" else "COMPARE ${selT.name.uppercase().take(14)}", st.mvpFor == selT.id, "planner.mvp.run") {
                    if (!st.mvpBusy) runMvp(st, selT, scope)
                }
                if (st.mvp != null) Chip("ON TERRAIN", st.mvpShow, "planner.mvp.show") { st.mvpShow = !st.mvpShow }
            }
            st.mvp?.takeIf { st.mvpFor == selT.id }?.let { r ->
                Column(Modifier.testTag("planner.mvp"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("${r.used} direct receptions, ${r.compared} squares with both a measurement and a prediction" +
                        (if (r.relayed + r.nearNoise > 0) " (${r.relayed} relayed and ${r.nearNoise} near the noise left out)" else "") + ".",
                        color = PInk.text, fontSize = 12.sp)
                    meshsurvey.core.planner.MeasuredVsPredicted.Kind.entries.forEach { k ->
                        val c = r.count(k)
                        if (c > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).background(rgb(k.rgb), RoundedCornerShape(2.dp)))
                            Text("  ${k.label}: $c square${if (c == 1) "" else "s"}", color = PInk.dim, fontSize = 12.sp)
                        }
                    }
                    val off = r.offsetDb()
                    if (off == null) Text("Not enough squares (5 or more) to suggest a calibration.", color = PInk.dim, fontSize = 11.sp)
                    else Chip(if (st.radio.calibrationDb != 0.0) "CALIBRATED ${fmtSigned(st.radio.calibrationDb)} dB  (TAP TO UNDO)" else "CALIBRATE ${fmtSigned(off)} dB FROM MY SURVEYS",
                        st.radio.calibrationDb != 0.0, "planner.mvp.calibrate") {
                        st.radio = st.radio.copy(calibrationDb = if (st.radio.calibrationDb != 0.0) 0.0 else off)
                    }
                    Text("Calibration shifts every prediction by the typical difference you measured. It stays a prediction, and it also absorbs your own antenna and cable.",
                        color = PInk.dim, fontSize = 11.sp)
                }
            }
        }
        // Route connectivity forecast (spec 4).
        Text("ROUTE FORECAST  /  PREDICTED", color = PInk.dim, fontSize = 11.sp, letterSpacing = 1.sp)
        val fc = st.forecast; val rt = st.route
        if (fc == null || rt == null) Text(if (st.nodes.none { it.repeater } && st.locked.isEmpty()) "Lock a node or save repeaters with positions to forecast connectivity along the route."
            else "Working out the route forecast…", color = PInk.dim, fontSize = 12.sp)
        else {
            Column(Modifier.testTag("planner.forecast"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (!fc.coveredShare.isNaN()) Text("${(fc.coveredShare * 100).roundToInt()} % of the route within predicted coverage", color = PInk.text, fontSize = 13.sp)
                Text("${fmtDist(fc.unfavourableM)} with no predicted link", color = PInk.text, fontSize = 13.sp)
                fc.longestGap?.let { gp -> Text("Longest gap ${fmtDist(gp.lengthM)}, from ${fmtKm(gp.fromM)} to ${fmtKm(gp.toM)}", color = PInk.text, fontSize = 13.sp) }
                val here = rt.lengthM * st.f
                val until = fc.untilConnected(here)
                val now = fc.stationAt(here)
                Text(when {
                    now == null || now.bestDb.isNaN() -> "Unknown here (no terrain)"
                    now.bestDb >= 0 -> "Predicted link here (${fmtSigned(now.bestDb)} dB)"
                    until != null -> "No predicted link here; it returns in ${fmtDist(until)}"
                    else -> "No predicted link from here to the end"
                }, color = PInk.text, fontSize = 13.sp, modifier = Modifier.testTag("planner.forecast.here"))
                if (fc.multi.isNotEmpty()) Text("Two or more repeaters reachable on ${fc.multi.size} stretch${if (fc.multi.size == 1) "" else "es"}, ${fmtDist(fc.multi.sumOf { it.lengthM })} in all",
                    color = PInk.text, fontSize = 13.sp)
                if (st.locked.isEmpty()) Text("Using the nearest saved repeaters; lock nodes to choose.", color = PInk.dim, fontSize = 11.sp)
            }
            if (fc.stops.isNotEmpty()) {
                Text("Best places to stop and call", color = PInk.dim, fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    fc.stops.forEach { s -> Chip("${fmtKm(s.distM)}  ${fmtSigned(s.bestDb)} dB", false, "planner.stop") { st.playing = false; st.f = (s.distM / rt.lengthM).toFloat() } }
                }
            }
        }
        // Route coverage layers and trails (spec 8).
        Text("ROUTE LAYERS", color = PInk.dim, fontSize = 11.sp, letterSpacing = 1.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("TRAILS", st.trailsOn, "planner.trails") { st.trailsOn = !st.trailsOn; if (!st.trailsOn) st.trails = emptyList() }
            RouteLayers.Kind.entries.forEach { k -> Chip(k.label, st.layerKind == k, "planner.layer.${k.name.lowercase()}") { st.layerKind = if (st.layerKind == k) null else k } }
        }
        if (st.layerKind != null) Text(if (st.layers == null) "Working out the layer from ${if (st.android) 24 else 40} points along the route…"
            else "From ${st.layers!!.stations} points along the route. Reachable means 0 dB margin or better.", color = PInk.dim, fontSize = 11.sp)
        NetworkSection(st, scope)
        // Vegetation assumption for profiles (spec 5).
        Text("TREES OR BUILDINGS", color = PInk.dim, fontSize = 11.sp, letterSpacing = 1.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0.0, 5.0, 10.0, 20.0).forEach { c -> Chip(if (c == 0.0) "Bare earth" else fmtM(c), st.radio.clutterM == c, "planner.clutter.${c.toInt()}") { st.radio = st.radio.copy(clutterM = c) } }
        }
        val g2 = st.grid
        val unlocked = st.nodes.filter { n -> st.locked.none { it.id == n.target.id } && g2 != null && g2.inside(g2.frame.x(n.target.lon), g2.frame.y(n.target.lat)) }.take(8)
        if (unlocked.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            unlocked.forEach { n -> Chip("+ ${n.target.name.take(16)}", false, "planner.lock") { st.toggleLock(n.target) } }
        }
        // Route source.
        Text("ROUTE", color = PInk.dim, fontSize = 11.sp, letterSpacing = 1.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (model != null) Chip("SAVED", pickRoute, "planner.saved") { pickRoute = !pickRoute }
            if (model != null) Chip("IMPORT GPX", false, "planner.import") { importRoute(model, st, scope) }
            Chip(if (st.drawing && st.drawFor == DrawFor.ROUTE) "DONE" else "DRAW", st.drawing && st.drawFor == DrawFor.ROUTE, "planner.draw") {
                if (st.drawing && st.drawFor == DrawFor.ROUTE) { st.drawing = false; if (st.points.size >= 2) st.setRoute(st.points, "Drawn route") }
                else { st.drawFor = DrawFor.ROUTE; st.drawing = true; st.playing = false; st.points = emptyList(); st.note = "Tap the terrain to add points along a road, trail or ridgeline, then DONE." }
            }
            if (st.drawing && st.drawFor == DrawFor.ROUTE) Chip("UNDO", false, "planner.undo") { st.points = st.points.dropLast(1) }
            if (model != null && !st.drawing && st.points.size >= 2 && st.routeName == "Drawn route") Chip("SAVE ROUTE", false, "planner.save") {
                val r = Route(0, "Planner route", st.points)
                model.setRoutes(SavedRoutes.add(model.routes(), listOf(r))); st.note = "Saved to Routes and spots."
            }
            if (model != null) Chip("EXAMPLE", false, "planner.example") { exampleRoute(model, st) }
        }
        if (pickRoute && model != null) model.routes().take(12).forEach { r ->
            Text(r.name, color = PInk.sel, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().clickable { pickRoute = false; st.setRoute(r.points, r.name) }.padding(vertical = 6.dp))
        }
        if (pickRoute && model != null && model.routes().isEmpty()) Text("No saved routes. Import a GPX or KML here or in Routes and spots.", color = PInk.dim, fontSize = 12.sp)
        // Colour scale and legend.
        Text("COLOURS", color = PInk.dim, fontSize = 11.sp, letterSpacing = 1.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BandScale.entries.forEach { s -> Chip(s.label, st.scale == s, "planner.scale.${s.name.lowercase()}") { st.scale = s } }
        }
        Band.entries.forEach { b ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(rgb(st.scale.of(b)), RoundedCornerShape(2.dp)))
                Text("  ${b.label}${legendRange(b)}", color = PInk.dim, fontSize = 12.sp)
            }
        }
        Text("Margin is the predicted signal above the listener's limit (Long Fast, 22 dBm, 2.15 dBi, listener at ${fmtM(st.radio.listenerM)}). " +
            "Drag to turn the view, pinch or +/− to zoom.", color = PInk.dim, fontSize = 11.sp)
    }
}

private fun legendRange(b: Band) = when (b) {
    Band.STRONG -> " (20 dB or more)"; Band.FAVOURABLE -> " (10 to 20 dB)"; Band.MARGINAL -> " (5 to 10 dB)"
    Band.UNRELIABLE -> " (0 to 5 dB)"; Band.UNLIKELY -> " (below 0 dB)"; Band.NO_DATA -> ""
}

@Composable
private fun Readout(label: String, value: String, tag: String = "") {
    Row(Modifier.fillMaxWidth().then(if (tag.isNotEmpty()) Modifier.testTag(tag) else Modifier)) {
        Text(label, color = PInk.dim, fontSize = 13.sp, modifier = Modifier.width(120.dp))
        Text(value, color = PInk.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun LinkRow(l: PlannerLink, selected: Boolean, select: () -> Unit, unlock: () -> Unit) {
    Column(Modifier.fillMaxWidth().border(if (selected) 2.dp else 1.dp, linkColour(l.state).copy(alpha = if (selected) 1f else .6f), RoundedCornerShape(8.dp))
        .clickable(onClick = select).padding(10.dp).testTag("planner.link")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(linkColour(l.state), RoundedCornerShape(5.dp)))
            Text("  ${l.target.name}", color = PInk.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("UNLOCK", color = PInk.dim, fontSize = 11.sp, modifier = Modifier.clickable(onClick = unlock).padding(4.dp))
        }
        Text("${fmtKm(l.distanceM)} at ${l.bearingDeg.roundToInt()}° · ${if (l.marginDb.isNaN()) "margin unknown" else "${fmtSigned(l.marginDb)} dB margin"} · ${l.state.label}",
            color = PInk.dim, fontSize = 12.sp)
        val c = l.clearance
        if (!c.minFresnelMarginM.isNaN()) Text(
            if (c.minClearanceM <= 0) "Line of sight blocked by ${kotlin.math.abs(c.minClearanceM).roundToInt()} m"
            else if (c.minFresnelMarginM < 0) "Line of sight, but 60 % Fresnel zone short by ${(-c.minFresnelMarginM).roundToInt()} m"
            else "Line of sight and 60 % Fresnel zone clear by ${c.minFresnelMarginM.roundToInt()} m", color = PInk.dim, fontSize = 12.sp)
        l.obstruction?.takeIf { it.deficitM > 0 }?.let { ob ->
            Text("Controlling point ${fmtKm(ob.fromRadioM)} from the radio (${fmt5(ob.lat)}, ${fmt5(ob.lon)}), ground ${ob.groundM.roundToInt()} m, ${ob.deficitM.roundToInt()} m short",
                color = PInk.dim, fontSize = 12.sp, modifier = Modifier.testTag("planner.obstruction"))
        }
        if (l.detailed) Text(l.minAntennaM?.let { "Your antenna needs ${fmtM((it * 2).roundToInt() / 2.0)} or more for 60 % clearance" }
            ?: "No antenna height up to 300 m clears 60 % of the zone here", color = PInk.dim, fontSize = 12.sp, modifier = Modifier.testTag("planner.minHeight"))
    }
}

private fun runRidge(st: PlannerState, scope: kotlinx.coroutines.CoroutineScope) {
    val g = st.grid ?: return
    st.ridgeBusy = true
    val pts = st.ridgePts; val area = st.ridgeArea
    val radio = st.radio.copy(antennaM = maxOf(st.radio.antennaM, 6.0))
    val existing = st.nodes.filter { it.repeater && g.inside(g.frame.x(it.target.lon), g.frame.y(it.target.lat)) }.map { it.target }.take(30)
    val dest = st.locked
    val w = RidgeOptimizer.Weights(solar = if (st.ridgeSolar) 0.15 else 0.0)
    val elev = st.elevation()
    scope.launch {
        val out = withContext(Dispatchers.Default) {
            val spots = if (area) RidgeOptimizer.insideArea(g, pts, if (st.android) 50 else 100) else RidgeOptimizer.alongLine(g, pts, maxOf(100.0, g.step), if (st.android) 50 else 90)
            RidgeOptimizer.run(g, spots, radio, existing, dest, elev, w)
        }
        st.ridge = out; st.ridgeIndex = 0; st.ridgeBusy = false
        refreshRidgeCoverage(st, scope)
    }
}

private fun runMvp(st: PlannerState, t: PlannerTarget, scope: kotlinx.coroutines.CoroutineScope) {
    val g = st.grid ?: return
    st.mvpBusy = true
    scope.launch {
        val (obs, track) = st.measurements(t)
        // The prediction from the node itself (reciprocal path), at its own height, to a listener at the survey radio's height.
        val radio = st.radio.copy(antennaM = t.heightM, listenerM = 1.5)
        val elev = st.elevation()
        val r = withContext(Dispatchers.Default) {
            val fp = Propagation.detailed(g, g.frame.x(t.lon), g.frame.y(t.lat), radio, elev, stepM = 90.0)
                ?: Propagation.fast(g, g.frame.x(t.lon), g.frame.y(t.lat), radio)
            meshsurvey.core.planner.MeasuredVsPredicted.run(g, fp, radio, obs, track)
        }
        st.mvp = r; st.mvpFor = t.id; st.mvpBusy = false; st.mvpShow = true
    }
}

private fun refreshRidgeCoverage(st: PlannerState, scope: kotlinx.coroutines.CoroutineScope) {
    val g = st.grid; val c = st.ridge?.getOrNull(st.ridgeIndex)
    if (!st.ridgeCoverage || g == null || c == null) { st.ridgeFootprint = null; return }
    val radio = st.radio.copy(antennaM = maxOf(st.radio.antennaM, 6.0))
    scope.launch { st.ridgeFootprint = withContext(Dispatchers.Default) { Propagation.fast(g, g.frame.x(c.lon), g.frame.y(c.lat), radio, st.stride) } }
}

private fun importRoute(model: UiModel, st: PlannerState, scope: kotlinx.coroutines.CoroutineScope) {
    model.platform.openRouteFiles { files ->
        val f = files.firstOrNull() ?: return@openRouteFiles
        scope.launch {
            val parsed = withContext(Dispatchers.Default) {
                runCatching { f.read() }.getOrNull()?.takeIf { it.size <= 25_000_000 }?.let { RouteImport.parse(f.name, it.decodeToString()) }
            }
            val r = parsed?.routes?.firstOrNull()
            if (r == null) { st.note = "${f.name}: no route found${parsed?.notes?.firstOrNull()?.let { " ($it)" } ?: ""}."; return@launch }
            model.setRoutes(SavedRoutes.add(model.routes(), listOf(r)))
            st.setRoute(r.points, r.name); st.note = "Imported ${r.name} and saved it to Routes and spots."
        }
    }
}

internal fun fmt1(v: Double) = ((v * 10).roundToInt() / 10.0).toString()
internal fun fmt5(v: Double) = ((v * 100_000).roundToInt() / 100_000.0).toString()
internal fun fmtM(m: Double) = if (m == m.roundToInt().toDouble()) "${m.roundToInt()} m" else "${fmt1(m)} m"
internal fun fmtKm(m: Double) = if (m < 1000) "${m.roundToInt()} m" else "${fmt1(m / 1000)} km"
internal fun fmtDist(m: Double) = "${fmtKm(m)} (${fmt1(m / 1609.344)} mi)"

/** Saved repeaters closest to the route, for the forecast when none is locked. */
internal fun nearestRepeaters(st: PlannerState, route: PlannerRoute, max: Int = 12): List<PlannerTarget> =
    st.nodes.filter { it.repeater }.map { it.target to route.nearest(it.target.lat, it.target.lon).second }
        .filter { it.second < 40_000 }.sortedBy { it.second }.take(max).map { it.first }

internal fun fmtSigned(v: Double) = (if (v >= 0) "+" else "−") + fmt1(kotlin.math.abs(v))
private fun fmtSpeed(s: Float) = if (s == 0.5f) "0.5" else s.roundToInt().toString()
internal fun distanceM(a: Pair<Double, Double>, b: Pair<Double, Double>) = LinkPlan.distanceM(a.first, a.second, b.first, b.second)
