@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package meshsurvey.ui

import meshsurvey.core.quality.ConfidenceClass
import meshsurvey.core.quality.ConfidenceRules
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import meshsurvey.core.map.CellClass
import meshsurvey.core.map.CellStats
import meshsurvey.core.map.Coverage
import meshsurvey.core.map.MapTime
import meshsurvey.core.map.MapStyle
import meshsurvey.core.map.MapStyles
import meshsurvey.core.map.Grid
import meshsurvey.core.map.Scales
import meshsurvey.core.model.Observation
import androidx.compose.animation.core.animateFloat
import meshsurvey.core.model.TestRx
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.map.Heard
import meshsurvey.core.map.PredictionCompare
import meshsurvey.core.map.PredictionMap
import meshsurvey.core.model.KnownNode
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer

typealias Metric = meshsurvey.core.map.Metric
typealias TimeRange = meshsurvey.core.map.TimeRange
typealias MapFilter = meshsurvey.core.map.MapFilter

/** Field Edition M2: known nodes on screen, grouped when their markers would overlap. Shared by drawing and taps. */
private class NodeSpot(val n: KnownNode, val p: Offset, val g: String?, val heard: Boolean)

private fun nodeSpots(proj: Projector, d: MapData, f: MapFilter, margin: Float): List<NodeSpot> = d.known.mapNotNull { n ->
    val lat = n.lat ?: return@mapNotNull null; val lon = n.lon ?: return@mapNotNull null
    val g = Heard.groupOf(n)
    if (f.heardGroups?.contains(g) == false) return@mapNotNull null
    val p = proj.toOffset(lat, lon)
    if (p.x < -margin || p.y < -margin || p.x > proj.size.width + margin || p.y > proj.size.height + margin) return@mapNotNull null
    NodeSpot(n, p, g, g != null && (d.heardCounts[g] ?: 0) > 0)
}

private fun nodeGroups(spots: List<NodeSpot>, f: MapFilter, radius: Float): List<List<NodeSpot>> {
    val single = f.heardGroups?.singleOrNull()
    val pts = spots.mapIndexed { i, s -> meshsurvey.core.map.MarkerGroups.Pt(i, s.p.x, s.p.y,
        priority = if (single != null && single == s.g) 3 else if (s.heard) 2 else 1) }
    return meshsurvey.core.map.MarkerGroups.group(pts, radius).map { gr -> gr.ids.map { spots[it] } }
}

private const val GROUP_RADIUS_DP = 18f
private const val STACK_ZOOM = 17.0

private class MapData(
    val grid: Grid,
    val cells: Map<Long, CellStats>,
    val obs: List<Observation>,
    val track: List<TrackPoint>,
    val tests: List<TestTx>,
    val presets: List<String>,
    val known: List<KnownNode>,
    val heardCounts: Map<String, Int>,
    val pred: PredictionMap? = null,
    val predTarget: String? = null,
    val cmp: PredictionCompare.Summary? = null,
    /** Toolkit 5 part 2: residual histogram and the withheld-visit test for the loaded prediction. */
    val check: meshsurvey.core.map.PredictionCheck.Report? = null,
    /** Only the most recent [MAP_OBS_LIMIT] receptions were loaded (the time range holds more). */
    val truncated: Boolean = false,
    /** Test pings this device received that carried the sender's square. */
    val pingSenders: List<TestRx> = emptyList(),
    val testsTruncated: Boolean = false,
    /** Per-send evidence for [tests] (GUI-02): the same table Results and Compare use, so B's log colours the map too. */
    val testOutcomes: Map<Long, meshsurvey.core.abtest.Outcome> = emptyMap(),
    /** Active probes with a position, newest first. */
    val probes: List<meshsurvey.core.probe.ProbeResult> = emptyList(),
    /** Both protocols shown: each protocol's own squares, so a square with both is drawn split (MeshCore / Meshtastic). */
    val cellsMc: Map<Long, CellStats> = emptyMap(),
    val cellsMt: Map<Long, CellStats> = emptyMap(),
    /** More probes matched the filters than [MAP_PING_LIMIT]; only the newest are counted. */
    val probesTruncated: Boolean = false,
    /** Imported positions from other networks (layer "Imported from other networks"), newest first. */
    val imported: List<meshsurvey.core.external.ImportedLayer.Point> = emptyList(),
)

const val MAP_OBS_LIMIT = 50_000
/** TX heard back two-way: cyan, a hue the signal scale does not use. */
private val TX_TWO_WAY = Color(0xFF00BCD4)
private const val MAP_TEST_LIMIT = 50_000
private const val MAP_PING_LIMIT = 5_000

fun argb(v: Long) = Color(v.toInt())

/** How long a heard packet stays on the map as a moving path. */
internal const val PATH_SHOW_MS = 120_000L

internal class PacketPath(val fromLat: Double, val fromLon: Double, val toLat: Double, val toLon: Double, val rxMs: Long)

/** Heard packets that can be drawn as a line: the sender's position is known (Meshtastic node id) and so is where you heard it. */
internal fun packetPaths(recent: List<meshsurvey.core.model.Observation>, known: List<KnownNode>): List<PacketPath> {
    val where = HashMap<Long, Pair<Double, Double>>()
    for (k in known) {
        if (!k.nodeId.startsWith("!")) continue
        val n = meshsurvey.core.proto.MeshEnums.parseNodeId(k.nodeId) ?: continue
        val la = k.lat ?: continue; val lo = k.lon ?: continue
        where[n] = la to lo
    }
    return recent.takeLast(60).mapNotNull { o ->
        val (la, lo) = where[o.fromNode] ?: return@mapNotNull null
        val tl = o.lat ?: return@mapNotNull null; val tn = o.lon ?: return@mapNotNull null
        PacketPath(la, lo, tl, tn, o.rxMs)
    }
}

@Composable
fun MapScreen(model: UiModel) {
    val engine = model.engine
    val f = model.mapFilter
    var data by remember { mutableStateOf<MapData?>(null) }
    LaunchedEffect(data) { model.mapCompared = data?.cmp?.let { c -> model.mapFilter.cellM to c.cells.mapValues { it.value.cls } } }
    var selected by remember { mutableStateOf<Pair<Long, Grid>?>(null) }
    /** The Relief Atlas (3D terrain view) over the map. */
    var show3d by remember { mutableStateOf(false) }
    val fix by engine.fix.collectAsState()

    // Reload after imports or filter changes, and at most every 3 s while live data changes.
    LaunchedEffect(engine, f, model.bundleImportVersion) {
        var loaded = -1L
        while (true) {
            if (loaded != engine.dataVersion.value) {
                loaded = engine.dataVersion.value
                // database reads and tile building off the UI thread (the map stays responsive with large logs)
                data = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { load(model, f) }
                if (!model.centeredOnce) {
                    val d = data
                    val first = d?.obs?.lastOrNull { it.lat != null }
                    val tp = d?.track?.lastOrNull()
                    when {
                        first != null -> { model.map.centerOn(first.lat!!, first.lon!!, 14.0); model.centeredOnce = true }
                        tp != null -> { model.map.centerOn(tp.lat, tp.lon, 14.0); model.centeredOnce = true }
                    }
                }
            }
            delay(3000)
        }
    }

    // Follow: keep the current position in the middle at the current zoom (turned off when the map is dragged by hand).
    LaunchedEffect(model.mapFollow, fix) { if (model.mapFollow) fix?.let { model.map.centerOn(it.lat, it.lon) } }

    // Heading up: direction of travel from the fixes while moving, the phone's compass while standing still (HeadingUp has
    // the rules). Without Follow there is no heading-up; ending it puts north back at the top.
    val headingUp = remember { meshsurvey.core.map.HeadingUp() }
    var headingDeg by remember { mutableStateOf<Double?>(null) }
    var headingSource by remember { mutableStateOf(meshsurvey.core.map.HeadingUp.Source.NONE) }
    fun applyHeading() {
        val h = headingUp.current(model.engine.clock.monotonicMs())
        headingSource = headingUp.source
        if (h == null) return
        // small changes are skipped so the map does not redraw for every wobble of the compass
        if (headingDeg == null || meshsurvey.core.map.HeadingUp.diff(headingDeg!!, h) >= 1.0) headingDeg = h
        if (model.mapHeadingUp) model.map.bearing = headingDeg!!
    }
    LaunchedEffect(fix) { fix?.let { headingUp.onFix(it); applyHeading() } }
    LaunchedEffect(model.mapFollow) { if (!model.mapFollow) model.mapHeadingUp = false }
    LaunchedEffect(model.mapHeadingUp) {
        if (!model.mapHeadingUp) { model.map.bearing = 0.0; return@LaunchedEffect }
        applyHeading()
        model.platform.compassHeadings()?.collect { deg -> headingUp.onCompass(deg.toDouble(), model.engine.clock.monotonicMs()); applyHeading() }
    }
    fun headingName() = when {
        !model.mapHeadingUp -> "Heading up (map turns to the way you are going)"
        headingSource == meshsurvey.core.map.HeadingUp.Source.COURSE -> "Heading up: direction of travel (tap for north up)"
        headingSource == meshsurvey.core.map.HeadingUp.Source.COMPASS -> "Heading up: compass (tap for north up)"
        headingSource == meshsurvey.core.map.HeadingUp.Source.LAST -> "Heading up: last known direction (tap for north up)"
        else -> "Heading up: waiting for movement (tap for north up)"
    }
    fun toggleHeading() {
        model.mapHeadingUp = !model.mapHeadingUp
        if (model.mapHeadingUp && !model.mapFollow) { model.mapFollow = true; fix?.let { model.map.centerOn(it.lat, it.lon, maxOf(model.map.zoom, 15.0)) } }
    }

    val textMeasurer = rememberTextMeasurer()
    // Field Edition: packets heard in the last two minutes, drawn as moving lines from the sender (when its position is known)
    // to where you were when you heard it. Meshtastic only for now: MeshCore packets don't carry a full sender id to place.
    val recentObs by engine.recent.collectAsState()
    val pathColor = StageInk.rx
    val packetPaths = if (Field.on && model.showPacketPaths) remember(recentObs, data) { packetPaths(recentObs, data?.known.orEmpty()) } else emptyList()
    val pathPhase = if (packetPaths.isNotEmpty()) androidx.compose.animation.core.rememberInfiniteTransition().animateFloat(0f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1600, easing = androidx.compose.animation.core.LinearEasing)))
        else null
    val phone = LocalUiVariant.current == UiVariant.ANDROID
    // Astra's interface on a phone (frame 10): metric tabs over the map, a three-key rail, the signal key and the mode tabs below.
    val ax = phone && Ax.on
    // Phone: one sheet at a time over the map (Layers or Filters); the map stays where it is.
    var sheet by remember { mutableStateOf<String?>(null) }
    var pickNodes by remember { mutableStateOf(false) }
    var predDialog by remember { mutableStateOf(false) }
    LaunchedEffect(model.openPrediction) { if (model.openPrediction) { predDialog = true; model.openPrediction = false } }
    var siteDialog by remember { mutableStateOf(false) }
    LaunchedEffect(model.openSiteFinder) { if (model.openSiteFinder) { siteDialog = true; model.openSiteFinder = false } }
    var baDialog by remember { mutableStateOf(false) }
    LaunchedEffect(model.openBeforeAfter) { if (model.openBeforeAfter) { baDialog = true; model.openBeforeAfter = false } }
    var aimDialog by remember { mutableStateOf(false) }
    LaunchedEffect(model.openAntennaAim) { if (model.openAntennaAim) { aimDialog = true; model.openAntennaAim = false } }
    var distDialog by remember { mutableStateOf(false) }
    var ovlDialog by remember { mutableStateOf(false) }
    var revDialog by remember { mutableStateOf(false) }
    var ridgeDialog by remember { mutableStateOf(false) }
    var returnDialog by remember { mutableStateOf(false) }
    var timeMachine by remember { mutableStateOf(false) }
    var tripDialog by remember { mutableStateOf(false) }
    var inspectNode by remember { mutableStateOf<KnownNode?>(null) }
    var stackPick by remember { mutableStateOf<List<KnownNode>?>(null) }
    LaunchedEffect(model.inspectSite) { model.inspectSite?.let { inspectNode = it; model.inspectSite = null } }
    LaunchedEffect(model.openTripReview) { if (model.openTripReview) { tripDialog = true; model.openTripReview = false } }
    LaunchedEffect(model.openRevisit) { if (model.openRevisit) { revDialog = true; model.openRevisit = false } }
    LaunchedEffect(model.openRidgeFinder) { if (model.openRidgeFinder) { ridgeDialog = true; model.openRidgeFinder = false } }
    LaunchedEffect(model.openReturnPass) { if (model.openReturnPass) { returnDialog = true; model.openReturnPass = false } }
    LaunchedEffect(model.openTimeMachine) { if (model.openTimeMachine) { timeMachine = true; model.openTimeMachine = false } }
    var showPlanner by remember { mutableStateOf(false) }
    LaunchedEffect(model.openPlanner) { if (model.openPlanner) { showPlanner = model.plannerEnabled; model.openPlanner = false } }
    var linkDialog by remember { mutableStateOf(false) }
    LaunchedEffect(model.openLinkPlan) { if (model.openLinkPlan) { linkDialog = true; model.openLinkPlan = false } }
    var readyDialog by remember { mutableStateOf(false) }
    var swipeFrac by remember { mutableStateOf(0.5f) }
    LaunchedEffect(model.openReadiness) { if (model.openReadiness) { readyDialog = true; model.openReadiness = false } }
    LaunchedEffect(model.openOverlap) { if (model.openOverlap) { ovlDialog = true; model.openOverlap = false } }
    LaunchedEffect(model.openSignalDistance) { if (model.openSignalDistance) { distDialog = true; model.openSignalDistance = false } }
    // Community squares: from the local cache first, refreshed off the UI thread (at most hourly per area, or on demand).
    var community by remember { mutableStateOf<List<meshsurvey.core.community.Community.CommunityCell>>(emptyList()) }
    val cLat = kotlin.math.round(Mercator.lat(model.map.cy) * 5) / 5; val cLon = kotlin.math.round(Mercator.lon(model.map.cx) * 5) / 5
    LaunchedEffect(f.showCommunity, cLat, cLon, model.communityRefresh, model.shareSettings.destinationKey, model.shareSettings.downloadMap, model.offlineMode) {
        val cs = model.shareSettings
        if (!f.showCommunity || cs.destination == meshsurvey.core.community.Destination.OFF || !cs.downloadMap) { community = emptyList(); return@LaunchedEffect }
        val area = "$cLat,$cLon"
        community = model.contributions.cachedMap(area).cells
        val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            model.contributions.refreshMap(area, "${cs.endpoint}?action=aggregate&lat0=${cLat - 0.3}&lat1=${cLat + 0.3}&lon0=${cLon - 0.4}&lon1=${cLon + 0.4}",
                model.station.clock.wallMs(), force = model.communityRefresh > model.communityRefreshSeen, maxAgeMs = 3_600_000, endpoint = cs.endpoint) { u -> model.platform.httpGet(u) }
        }
        model.communityRefreshSeen = model.communityRefresh
        community = r.cells
        model.communityMapInfo = (r.fetchedMs?.let { "updated ${model.platform.formatDateTime(it).substring(5, 16)}" } ?: "not downloaded yet") + (r.message?.let { " · $it" } ?: "")
    }
    // Windows toolkit: a tapped square opens in a resizable inspector on the right when there is room, else in the dialog (M2).
    // Site finder overlay for the picked site, built once per result and pick, never in the draw pass (toolkit M2A).
    val siteOverlay = remember(model.siteFinder, model.siteFinderPick) {
        model.siteFinder?.let { sf -> sf.sites.getOrNull(model.siteFinderPick)?.let { siteOverlayBitmap(sf, it) } }
    }
    val savedSites = if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) remember(model.savedSitesCache) { model.savedSites() } else emptyList()
    val revisit = if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) remember(model.revisitCache) { model.revisitList() } else emptyList()
    val mapSpots = if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) remember(model.bookmarksCache, model.routesDemo, model.routesDemoAt) {
        model.bookmarks() + (model.demoRoutesNow()?.second ?: emptyList())
    } else emptyList()
    val shownRoute = if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) model.shownRoute else null
    var docked by remember { mutableStateOf(false) }
    // Phone toolkit (M2): a tapped square opens in a three-position sheet over the map instead of a dialog.
    val sheetMode = phone && meshsurvey.core.toolkit.BuildVariant.fieldEdition
    var cellLevel by remember { mutableStateOf(0) }
    LaunchedEffect(selected) { if (selected == null) cellLevel = 0 }
    LaunchedEffect(model.mapSelectAt, data) {
        val at = model.mapSelectAt ?: return@LaunchedEffect
        val d = data ?: return@LaunchedEffect
        val kx = kotlin.math.cos(at.first * kotlin.math.PI / 180)
        d.cells.keys.minByOrNull { k -> d.grid.bounds(k).let { b ->
            val e = (b.centerLon - at.second) * kx; val n = b.centerLat - at.first; e * e + n * n } }?.let { selected = it to d.grid }
        cellLevel = model.mapSelectLevel; model.mapSelectLevel = 0
        model.mapSelectAt = null
    }
    val inspectorFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(selected, docked) { if (selected != null && docked) runCatching { inspectorFocus.requestFocus() } }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    docked = !phone && meshsurvey.core.toolkit.BuildVariant.fieldEdition && maxWidth >= 900.dp
    Row(Modifier.fillMaxSize().focusRequester(inspectorFocus).focusable().onPreviewKeyEvent { e ->
        val sel = selected
        if (!docked || sel == null || e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val dir = when (e.key) {
            androidx.compose.ui.input.key.Key.DirectionUp -> meshsurvey.core.toolkit.CellNav.Dir.UP
            androidx.compose.ui.input.key.Key.DirectionDown -> meshsurvey.core.toolkit.CellNav.Dir.DOWN
            androidx.compose.ui.input.key.Key.DirectionLeft -> meshsurvey.core.toolkit.CellNav.Dir.LEFT
            androidx.compose.ui.input.key.Key.DirectionRight -> meshsurvey.core.toolkit.CellNav.Dir.RIGHT
            androidx.compose.ui.input.key.Key.Escape -> { selected = null; return@onPreviewKeyEvent true }
            else -> return@onPreviewKeyEvent false
        }
        val keys = data?.cells?.keys ?: return@onPreviewKeyEvent false
        meshsurvey.core.toolkit.CellNav.next(sel.second, keys, sel.first, dir)?.let { selected = it to sel.second }
        true
    }) {
    Column(Modifier.weight(1f).fillMaxHeight()) {
        // Desktop keeps the filter strip; phones get Layers, Filters and Prediction buttons on the map instead.
        if (!phone) FilterBar(model, data?.presets ?: emptyList(), { predDialog = true }) { pickNodes = true }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val mapHeight = maxHeight
            val tapDensOuter = androidx.compose.ui.platform.LocalDensity.current.density
            val mapWpx = constraints.maxWidth.toFloat(); val mapHpx = constraints.maxHeight.toFloat()
            LaunchedEffect(mapWpx, mapHpx) { model.mapViewPx = mapWpx to mapHpx }
            // Phone in landscape (toolkit M2): the tapped square opens in a side panel instead of a bottom sheet.
            val sidePanel = sheetMode && maxWidth > maxHeight
            val sideW = minOf(maxWidth * 0.45f, 400.dp)
            val sideWpx = sideW.value * tapDensOuter
            val d = data
            val tapDens = androidx.compose.ui.platform.LocalDensity.current.density
            val reviewMinute = model.review.selectedMinute()
            val reviewInk = androidx.compose.material3.MaterialTheme.colorScheme.primary
            SlippyMap(model.map, model.tiles, Modifier.fillMaxSize(),
                onDrawError = { e -> model.reportDrawError(e) },
                locked = model.mapHold, onUserPan = { if (model.mapFollow) model.mapFollow = false },
                relief = if (model.showRelief) model.reliefTiles else null, reliefStrength = if (Pal.dark) 0.7f else 0.55f,
                onTap = { proj, off ->
                    if (d == null) return@SlippyMap
                    val (lat, lon) = proj.toLatLon(off)
                    // Field Edition: a tap on a known node's marker opens the repeater inspector.
                    // A tap on a numbered group zooms in, or lists the nodes when they sit on top of each other.
                    if (meshsurvey.core.toolkit.BuildVariant.fieldEdition && f.showKnown) {
                        val groups = nodeGroups(nodeSpots(proj, d, f, 20f * tapDens), f, GROUP_RADIUS_DP * tapDens)
                        val hit = groups.map { it to (it.first().p - off).getDistance() }
                            .filter { it.second <= 22f * tapDens }.minByOrNull { it.second }?.first
                        if (hit != null) {
                            if (hit.size == 1) inspectNode = hit.first().n
                            else if (model.map.zoom < STACK_ZOOM) {
                                val a = hit.first().n
                                model.map.centerOn(a.lat!!, a.lon!!, (model.map.zoom + 2).coerceAtMost(STACK_ZOOM))
                            } else stackPick = hit.map { it.n }
                            return@SlippyMap
                        }
                    }
                    val k = d.grid.key(lat, lon)
                    if (d.cells.containsKey(k) || d.cmp?.cells?.containsKey(k) == true) {
                        selected = k to d.grid
                        // keep the tapped square above the sheet: move it to about a third of the way down
                        if (sidePanel) { val free = mapWpx - sideWpx - 76f * tapDens; if (off.x > free - 20f * tapDens) model.map.pan(free / 2f - off.x, 0f) }
                        else if (sheetMode && off.y > mapHpx * 0.4f) model.map.pan(0f, mapHpx * 0.3f - off.y)
                    }
                },
                overlay = { proj ->
                    model.signalPalette // read so the squares redraw when the signal colours change
                    // Marker sizes and line widths are in dp (u = pixels per dp), so they look the same on every phone and on
                    // Windows; they were raw pixels, which came out 2.6–3.5× smaller on phones than on a 100 % Windows screen.
                    val u = density
                    if (d == null) return@SlippyMap
                    val styleNowMs = model.engine.clock.wallMs()
                    val pr = d.pred
                    val swipeOn = model.predSwipe && pr != null && d.cmp != null && meshsurvey.core.toolkit.BuildVariant.fieldEdition
                    fun drawBands(fillA: Float) { if (pr != null) for (b in pr.bands.sortedBy { it.dbm }) {
                        val col = argb(Scales.rssi(b.dbm.toInt()))
                        for (poly in b.polys) {
                            val tl = proj.toOffset(poly.maxLat, poly.minLon); val br = proj.toOffset(poly.minLat, poly.maxLon)
                            if (br.x < 0 || tl.x > proj.size.width || br.y < 0 || tl.y > proj.size.height) continue
                            val path = Path()
                            for (ring in poly.rings) {
                                var lx = Float.NaN; var ly = Float.NaN
                                var i = 0
                                while (i < ring.size) {
                                    val o = proj.toOffset(ring[i], ring[i + 1])
                                    if (i == 0) { path.moveTo(o.x, o.y); lx = o.x; ly = o.y }
                                    else if (kotlin.math.abs(o.x - lx) + kotlin.math.abs(o.y - ly) >= 1.5f || i == ring.size - 2) { path.lineTo(o.x, o.y); lx = o.x; ly = o.y }
                                    i += 2
                                }
                                path.close()
                            }
                            path.fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
                            drawPath(path, col.copy(alpha = fillA))
                            drawPath(path, col.copy(alpha = 0.7f), style = Stroke(1.2f * u))
                        }
                    } }
                    val cmp = d.cmp
                    if (swipeOn && cmp != null) {
                        // Toolkit 5 part 2: predicted bands left of the divider, measured signal from the same transmitter right of
                        // it, both on the same dBm colour scale, so the two can be compared by sliding the divider.
                        val xd = proj.size.width * swipeFrac
                        clipRect(right = xd) { drawBands(0.45f) }
                        clipRect(left = xd) {
                            for (c in cmp.cells.values) {
                                val b = d.grid.bounds(c.key)
                                val tl = proj.toOffset(b.lat1, b.lon0); val br = proj.toOffset(b.lat0, b.lon1)
                                if (br.x < xd || br.x < 0 || tl.x > proj.size.width || br.y < 0 || tl.y > proj.size.height) continue
                                val sz = Size((br.x - tl.x).coerceAtLeast(2f * u), (br.y - tl.y).coerceAtLeast(2f * u))
                                val m = c.medianRssi
                                if (m != null) drawRect(argb(Scales.rssi(m.toInt())).copy(alpha = 0.75f), tl, sz)
                                else { // passed through, heard nothing: a light square with a dark edge, readable on any basemap
                                    drawRect(Color.White.copy(alpha = 0.22f), tl, sz)
                                    drawRect(Color(0xFF303030).copy(alpha = 0.7f), tl, sz, style = Stroke(1.5f * u)) }
                            }
                        }
                        drawLine(Color.White, Offset(xd, 0f), Offset(xd, proj.size.height), 2f * u)
                        drawLine(Color.Black.copy(alpha = 0.5f), Offset(xd + 2f * u, 0f), Offset(xd + 2f * u, proj.size.height), 1f * u)
                    }
                    else if (pr != null && f.showBands) drawBands(0.10f)
                    if (swipeOn) Unit
                    else if (f.showGrid && cmp != null && f.compare) for (c in cmp.cells.values) {
                        val b = d.grid.bounds(c.key)
                        val tl = proj.toOffset(b.lat1, b.lon0); val br = proj.toOffset(b.lat0, b.lon1)
                        if (br.x < 0 || tl.x > proj.size.width || br.y < 0 || tl.y > proj.size.height) continue
                        val sz = Size((br.x - tl.x).coerceAtLeast(2f * u), (br.y - tl.y).coerceAtLeast(2f * u))
                        val cc = argb(PredictionCompare.color(c.cls))
                        // no reception there: drawn as an outline only, because "not heard while passing" is weak evidence
                        if (c.receptions > 0) drawRect(cc.copy(alpha = 0.6f), tl, sz)
                        else { drawRect(cc.copy(alpha = 0.12f), tl, sz); drawRect(cc.copy(alpha = 0.8f), tl, sz, style = Stroke(1.5f * u)) }
                        if (c.nearNoise && sz.width > 10 * u) drawRect(Color.Black, tl, sz, style = Stroke(1f * u))
                    }
                    else if (f.showGrid) for (c in d.cells.values) {
                        val b = d.grid.bounds(c.key)
                        val tl = proj.toOffset(b.lat1, b.lon0); val br = proj.toOffset(b.lat0, b.lon1)
                        if (br.x < 0 || tl.x > proj.size.width || br.y < 0 || tl.y > proj.size.height) continue
                        val col = cellColor(c, f, styleNowMs)
                        val sz = Size((br.x - tl.x).coerceAtLeast(2f * u), (br.y - tl.y).coerceAtLeast(2f * u))
                        val mc = d.cellsMc[c.key]?.takeIf { it.observations > 0 || it.txTotal > 0 }
                        val mt = d.cellsMt[c.key]?.takeIf { it.observations > 0 || it.txTotal > 0 }
                        if (mc != null && mt != null) {
                            // both protocols here: MeshCore top-left half, Meshtastic bottom-right half, each by its own signal
                            val upper = Path().apply { moveTo(tl.x, tl.y); lineTo(tl.x + sz.width, tl.y); lineTo(tl.x, tl.y + sz.height); close() }
                            val lower = Path().apply { moveTo(tl.x + sz.width, tl.y); lineTo(tl.x + sz.width, tl.y + sz.height); lineTo(tl.x, tl.y + sz.height); close() }
                            drawPath(upper, cellColor(mc, f, styleNowMs).copy(alpha = 0.5f)); drawPath(lower, cellColor(mt, f, styleNowMs).copy(alpha = 0.5f))
                            if (sz.width > 10 * u) drawLine(Color.White.copy(alpha = 0.8f), Offset(tl.x + sz.width, tl.y), Offset(tl.x, tl.y + sz.height), 1f * u)
                        } else drawRect(col.copy(alpha = 0.45f), tl, sz)
                        if (c.direct > 0 && sz.width > 10 * u) drawRect(Color(0xFF0B3D0B), tl, sz, style = Stroke(2f * u))
                        // TX marks, one corner each (toolkit M1): cyan = a named node answered or ACKed (top-left), pale teal = our
                        // send was repeated nearby, delivery unknown (bottom-left), orange = nothing came back (top-right),
                        // purple = not received at B or the send failed (bottom-right)
                        if (sz.width > 8 * u) {
                            val m = (sz.width / 3f).coerceIn(4f * u, 12f * u)
                            if (c.txDelivered + c.txAnswered > 0) drawRect(TX_TWO_WAY, tl, Size(m, m))
                            if (c.txRepeated > 0) drawRect(argb(Scales.SEND_REPEATED), Offset(tl.x, tl.y + sz.height - m), Size(m, m))
                            if (c.txNoReply > 0) drawRect(argb(Scales.TEST_NO_ACK), Offset(tl.x + sz.width - m, tl.y), Size(m, m))
                            if (c.txNotReceived + c.txSendError > 0) drawRect(argb(Scales.TEST_NOT_RECEIVED), Offset(tl.x + sz.width - m, tl.y + sz.height - m), Size(m, m))
                        }
                    }
                    if (f.showCommunity) for (c in community) {
                        if (f.protocol != null && c.protocol != f.protocol) continue
                        if (f.preset != null && c.preset != f.preset) continue
                        if (c.n == 0) continue
                        val p = proj.toOffset(c.lat, c.lon)
                        if (p.x < -20 * u || p.y < -20 * u || p.x > proj.size.width + 20 * u || p.y > proj.size.height + 20 * u) continue
                        val half = ((meshsurvey.core.community.Community.CELL_M / 2) / proj.metersPerPx(c.lat)).toFloat().coerceAtLeast(2.5f * u)
                        val col = c.snrMedian?.let { argb(Scales.snr(it)) } ?: Color.Gray
                        drawRect(col.copy(alpha = 0.55f), Offset(p.x - half, p.y - half), Size(2 * half, 2 * half))
                        if (c.pendingReview > 0) drawRect(Color(0xFFFF6F00), Offset(p.x - half, p.y - half), Size(2 * half, 2 * half), style = Stroke(1.5f * u))
                    }
                    if (f.showTrack && d.track.size > 1) {
                        val path = Path()
                        var started = false
                        var prev: TrackPoint? = null
                        for (t in d.track) {
                            val o = proj.toOffset(t.lat, t.lon)
                            if (!started || (prev != null && t.ms - prev.ms > 300_000)) { path.moveTo(o.x, o.y); started = true } else path.lineTo(o.x, o.y)
                            prev = t
                        }
                        drawPath(path, Color(0xCC37474F), style = Stroke(3f * u))
                    }
                    // the minute under review: its part of the track and its receptions, drawn over everything below
                    reviewMinute?.let { rm ->
                        val seg = d.track.filter { it.ms >= rm.startMs - 1_000 && it.ms < rm.endMs }
                        if (seg.size > 1) {
                            val hp = Path()
                            seg.forEachIndexed { i, t -> val o = proj.toOffset(t.lat, t.lon); if (i == 0) hp.moveTo(o.x, o.y) else hp.lineTo(o.x, o.y) }
                            drawPath(hp, reviewInk, style = Stroke(6f * u))
                        } else seg.firstOrNull()?.let { t -> drawCircle(reviewInk, 6f * u, proj.toOffset(t.lat, t.lon)) }
                        for (o in d.obs) {
                            if (o.rxMs < rm.startMs || o.rxMs >= rm.endMs) continue
                            val la = o.lat ?: continue
                            drawCircle(reviewInk, 4.5f * u, proj.toOffset(la, o.lon!!), style = Stroke(2f * u))
                        }
                    }
                    if (f.showAccuracy) for (o in d.obs) {
                        val lat = o.lat ?: continue; val acc = o.accuracyM ?: continue
                        val p = proj.toOffset(lat, o.lon!!)
                        drawCircle(Color(0x553949AB), (acc / proj.metersPerPx(lat)).toFloat().coerceAtLeast(2f * u), p, style = Stroke(1.5f * u))
                    }
                    if (f.showPoints) for (o in d.obs) {
                        val lat = o.lat ?: continue
                        val p = proj.toOffset(lat, o.lon!!)
                        if (p.x < -10 * u || p.y < -10 * u || p.x > proj.size.width + 10 * u || p.y > proj.size.height + 10 * u) continue
                        val col = when (f.metric) { Metric.SNR -> o.snr?.let { argb(Scales.snr(it)) }; Metric.RSSI -> o.rssi?.let { argb(Scales.rssi(it)) } } ?: Color.Gray
                        drawCircle(col, 5f * u, p); drawCircle(Color.Black, 5f * u, p, style = Stroke(1f * u))
                    }
                    if (f.showTests) for (t in d.tests) {
                        val lat = t.lat ?: continue
                        val p = proj.toOffset(lat, t.lon!!)
                        val col = when (Coverage.classify(t, d.testOutcomes[t.id])) {
                            Coverage.TestClass.REACHED_B -> argb(Scales.TEST_OK)
                            Coverage.TestClass.CONFIRMED_NOT_RECEIVED -> argb(Scales.TEST_NOT_RECEIVED)
                            Coverage.TestClass.NO_ACK -> argb(Scales.TEST_NO_ACK)
                            Coverage.TestClass.UNKNOWN -> argb(Scales.TEST_UNKNOWN)
                            Coverage.TestClass.NOT_TRANSMITTED -> continue
                        }
                        val path = Path().apply { moveTo(p.x, p.y - 8 * u); lineTo(p.x + 8 * u, p.y); lineTo(p.x, p.y + 8 * u); lineTo(p.x - 8 * u, p.y); close() }
                        drawPath(path, col); drawPath(path, Color.Black, style = Stroke(1.5f * u))
                    }
                    if (f.showProbes) {
                        // Active probes: lines to the repeaters/nodes that answered (when their position is known), then a dot
                        // coloured by outcome: answered / nothing heard / failed / waiting.
                        for (pr in d.probes.take(300)) {
                            if (pr.outcome != meshsurvey.core.probe.ProbeOutcome.HEARD) continue
                            val p = proj.toOffset(pr.lat ?: continue, pr.lon ?: continue)
                            for (h in pr.heard) {
                                val k = if (h.id.startsWith("mc:")) d.known.filter { it.protocol == "meshcore" && it.nodeId.startsWith(h.id.removePrefix("mc:")) && it.lat != null }.singleOrNull()
                                    else d.known.firstOrNull { it.protocol == "meshtastic" && it.nodeId == h.id.removePrefix("mt:") && it.lat != null }
                                k ?: continue
                                val col = h.snr?.let { argb(Scales.snr(it)) } ?: Color.Gray
                                drawLine(col.copy(alpha = 0.55f), p, proj.toOffset(k.lat!!, k.lon!!), 2f * u,
                                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8f * u, 6f * u)))
                            }
                        }
                        for (pr in d.probes) {
                            val p = proj.toOffset(pr.lat ?: continue, pr.lon ?: continue)
                            if (p.x < -10 * u || p.y < -10 * u || p.x > proj.size.width + 10 * u || p.y > proj.size.height + 10 * u) continue
                            val col = when (pr.outcome) {
                                meshsurvey.core.probe.ProbeOutcome.HEARD -> pr.heard.mapNotNull { it.snr }.maxOrNull()?.let { argb(Scales.snr(it)) } ?: argb(Scales.TEST_OK)
                                meshsurvey.core.probe.ProbeOutcome.NONE -> argb(Scales.TEST_NOT_RECEIVED)
                                meshsurvey.core.probe.ProbeOutcome.FAILED -> argb(Scales.TEST_NO_ACK)
                                meshsurvey.core.probe.ProbeOutcome.PENDING -> argb(Scales.TEST_UNKNOWN)
                            }
                            drawCircle(Color.White, 7.5f * u, p); drawCircle(col, 6f * u, p)
                        }
                    }
                    if (f.showPingSenders) for (t in d.pingSenders) {
                        // "a ping sent from this square was heard here": the sender's ≈37 m square, coloured by how this device heard it
                        val la = t.senderLat ?: continue; val lo = t.senderLon ?: continue
                        val p = proj.toOffset(la, lo)
                        if (p.x < -40 * u || p.y < -40 * u || p.x > proj.size.width + 40 * u || p.y > proj.size.height + 40 * u) continue
                        val half = ((meshsurvey.core.community.Community.CELL_M / 2) / proj.metersPerPx(la)).toFloat().coerceAtLeast(5f * u)
                        val col = when (f.metric) { Metric.SNR -> t.snr?.let { argb(Scales.snr(it)) }; Metric.RSSI -> t.rssi?.let { argb(Scales.rssi(it)) } } ?: Color.Gray
                        drawRect(col.copy(alpha = 0.8f), Offset(p.x - half, p.y - half), androidx.compose.ui.geometry.Size(half * 2, half * 2))
                        drawRect(Color.White, Offset(p.x - half, p.y - half), androidx.compose.ui.geometry.Size(half * 2, half * 2), style = Stroke(2f * u))
                    }
                    if (f.showHeard) {
                        // where each node was heard directly; with one node selected, lines to its advertised position
                        val single = f.heardGroups?.singleOrNull()?.let { g -> Heard.candidates(g, d.known).singleOrNull()?.takeIf { it.lat != null } }
                        val target = single?.let { proj.toOffset(it.lat!!, it.lon!!) }
                        for (o in d.obs.takeLast(5000)) {
                            val lat = o.lat ?: continue; val h = o.heardId ?: continue
                            val p = proj.toOffset(lat, o.lon!!)
                            if (p.x < -10 * u || p.y < -10 * u || p.x > proj.size.width + 10 * u || p.y > proj.size.height + 10 * u) continue
                            val col = argb(Heard.color(Heard.group(h)))
                            if (target != null) drawLine(col.copy(alpha = 0.25f), p, target, 1.5f * u)
                            drawCircle(col, 4.5f * u, p); drawCircle(Color.White, 4.5f * u, p, style = Stroke(1f * u))
                        }
                    }
                    // Field Edition: names are placed after all markers, avoiding each other and other markers (M2 label clutter).
                    val tkLabels = meshsurvey.core.toolkit.BuildVariant.fieldEdition
                    val labelCands = ArrayList<meshsurvey.core.map.LabelPlacer.Cand>()
                    val labelLays = ArrayList<Pair<Offset, androidx.compose.ui.text.TextLayoutResult>>()
                    val singleNode = f.heardGroups?.singleOrNull()
                    val spots = if (f.showKnown) nodeSpots(proj, d, f, 20 * u) else emptyList()
                    // Field Edition: overlapping markers become one numbered group (M2 clustering); the stable app draws each.
                    val drawGroups = if (tkLabels) nodeGroups(spots, f, GROUP_RADIUS_DP * u) else spots.map { listOf(it) }
                    for (grp in drawGroups) {
                        if (grp.size > 1) {
                            val p = grp.first().p
                            val ring = grp.firstOrNull { it.heard && it.g != null }?.let { argb(Heard.color(it.g!!)) } ?: Color(0xFF9E9E9E)
                            drawCircle(ring, 12f * u, p); drawCircle(Color(0xFF263238), 9f * u, p)
                            val lay = textMeasurer.measure(if (grp.size > 99) "99+" else grp.size.toString(), TextStyle(fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold))
                            rotate(model.map.bearing.toFloat(), p) { drawText(lay, topLeft = Offset(p.x - lay.size.width / 2f, p.y - lay.size.height / 2f)) }
                            continue
                        }
                        val sp = grp.single(); val n = sp.n; val p = sp.p; val g = sp.g; val heard = sp.heard
                        val col = if (heard && g != null) argb(Heard.color(g)) else Color(0xFF9E9E9E)
                        val repeater = n.kind == "repeater" || n.kind == "room server" || (n.kind?.startsWith("ROUTER") == true) || n.kind == "REPEATER"
                        if (repeater) {
                            val tri = Path().apply { moveTo(p.x, p.y - 10 * u); lineTo(p.x + 9 * u, p.y + 7 * u); lineTo(p.x - 9 * u, p.y + 7 * u); close() }
                            drawPath(tri, col); drawPath(tri, Color.Black, style = Stroke(1.5f * u))
                        } else {
                            drawRect(col, Offset(p.x - 5 * u, p.y - 5 * u), Size(10f * u, 10f * u)); drawRect(Color.Black, Offset(p.x - 5 * u, p.y - 5 * u), Size(10f * u, 10f * u), style = Stroke(1f * u))
                        }
                        val nm = n.name
                        // Measure first, then draw the laid-out text: drawText(String) derives its width limit from the space
                        // left to the canvas edge, which is negative for a node near the right edge and crashed the app.
                        if (tkLabels && model.map.zoom >= 12 && nm != null && p.x > 0 && p.x < proj.size.width && p.y > 0 && p.y < proj.size.height) {
                            val lay = textMeasurer.measure(nm.take(20), TextStyle(fontSize = 12.sp, color = Color.Black, background = Color(0xCCFFFFFF)))
                            val (sx, sy) = meshsurvey.core.map.LabelPlacer.toScreen(p.x, p.y, model.map.bearing)
                            labelCands += meshsurvey.core.map.LabelPlacer.Cand(labelLays.size, sx, sy, lay.size.width.toFloat(), lay.size.height.toFloat(),
                                priority = if (singleNode != null && singleNode == g) 3 else if (heard) 2 else 1, newestMs = n.updatedMs, markR = 10 * u)
                            labelLays += p to lay
                        } else if (!tkLabels && model.map.zoom >= 12 && nm != null && p.x + 10 * u < proj.size.width && p.y > 0 && p.y < proj.size.height) {
                            val lay = textMeasurer.measure(nm.take(20), TextStyle(fontSize = 12.sp, color = Color.Black, background = Color(0xCCFFFFFF)))
                            // heading-up: names are turned back so they stay upright on the screen
                            rotate(model.map.bearing.toFloat(), p) { drawText(lay, topLeft = Offset(p.x + 10 * u, p.y - 8 * u)) }
                        }
                    }
                    // Imported from other networks: APRS stations (filled = heard on air, hollow = internet report) and
                    // LoRaWAN gateways (squares). Kept visibly apart from your own radio's markers.
                    if (d.imported.isNotEmpty()) {
                        val nowI = model.engine.clock.wallMs()
                        for (ip in d.imported) {
                            val p = proj.toOffset(ip.lat, ip.lon)
                            if (p.x < -10 * u || p.y < -10 * u || p.x > proj.size.width + 10 * u || p.y > proj.size.height + 10 * u) continue
                            val col = when (ip.kind) {
                                meshsurvey.core.external.ImportedLayer.Kind.APRS_HEARD -> Color(0xFF7E57C2)
                                meshsurvey.core.external.ImportedLayer.Kind.APRS_INTERNET -> Color(0xFF9E9E9E)
                                meshsurvey.core.external.ImportedLayer.Kind.LORAWAN_GATEWAY -> Color(0xFFFF8F00)
                                meshsurvey.core.external.ImportedLayer.Kind.RETICULUM_HEARD -> Color(0xFF00897B)
                                meshsurvey.core.external.ImportedLayer.Kind.TAK_REPORT -> Color(0xFF1E88E5)
                                meshsurvey.core.external.ImportedLayer.Kind.DEVICE_REPORTED -> Color(0xFF43A047)
                            }
                            if (ip.kind == meshsurvey.core.external.ImportedLayer.Kind.RETICULUM_HEARD || ip.kind == meshsurvey.core.external.ImportedLayer.Kind.DEVICE_REPORTED) {
                                drawCircle(col, 5.5f * u, p); drawCircle(Color.Black, 5.5f * u, p, style = Stroke(1.5f * u))
                            } else if (ip.kind == meshsurvey.core.external.ImportedLayer.Kind.TAK_REPORT) {
                                drawCircle(col, 5.5f * u, p, style = Stroke(2.5f * u))          // hollow: over the network, not heard on air
                            } else if (ip.kind == meshsurvey.core.external.ImportedLayer.Kind.LORAWAN_GATEWAY) {
                                drawRect(col, Offset(p.x - 5 * u, p.y - 5 * u), Size(10f * u, 10f * u), style = Stroke(2.5f * u))
                            } else {
                                val dia = Path().apply { moveTo(p.x, p.y - 7 * u); lineTo(p.x + 7 * u, p.y); lineTo(p.x, p.y + 7 * u); lineTo(p.x - 7 * u, p.y); close() }
                                if (ip.kind == meshsurvey.core.external.ImportedLayer.Kind.APRS_HEARD) drawPath(dia, col)
                                drawPath(dia, if (ip.kind == meshsurvey.core.external.ImportedLayer.Kind.APRS_HEARD) Color.Black else col, style = Stroke(1.5f * u))
                            }
                            if (model.map.zoom >= 12 && p.x + 10 * u < proj.size.width && p.y > 0 && p.y < proj.size.height) {
                                val lay = textMeasurer.measure(ip.label(nowI).take(60), TextStyle(fontSize = 11.sp, color = Color.Black, background = Color(0xCCFFFFFF)))
                                rotate(model.map.bearing.toFloat(), p) { drawText(lay, topLeft = Offset(p.x + 9 * u, p.y + 4 * u)) }
                            }
                        }
                    }
                    pathPhase?.let { ph ->
                        val t = ph.value; val nowP = model.engine.clock.wallMs()
                        for (pp in packetPaths) {
                            val age = nowP - pp.rxMs
                            if (age > PATH_SHOW_MS || age < -5_000) continue
                            val fade = (1f - age.toFloat() / PATH_SHOW_MS).coerceIn(0.15f, 1f)
                            val a = proj.toOffset(pp.fromLat, pp.fromLon); val b = proj.toOffset(pp.toLat, pp.toLon)
                            drawLine(Color.Black.copy(alpha = 0.45f * fade), a, b, 4f * u)
                            drawLine(pathColor.copy(alpha = 0.85f * fade), a, b, 2f * u,
                                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(7f * u, 6f * u), -t * 13f * u))
                            // the packet itself, travelling from the sender to you; newer packets are brighter
                            val head = Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
                            drawCircle(pathColor.copy(alpha = 0.3f * fade), 9f * u, head)
                            drawCircle(pathColor.copy(alpha = fade), 4f * u, head)
                            drawCircle(Color.White.copy(alpha = fade), 1.6f * u, head)
                        }
                    }
                    if (labelCands.isNotEmpty()) for (pl in meshsurvey.core.map.LabelPlacer.place(labelCands, gap = 2 * u).placed) {
                        val (p, lay) = labelLays[pl.id]
                        // heading-up: the offset is in screen directions, so draw it inside the turn-back around the marker
                        rotate(model.map.bearing.toFloat(), p) { drawText(lay, topLeft = Offset(p.x + pl.dx, p.y + pl.dy)) }
                    }
                    // The square open in the inspector or dialog: a white frame with a dark edge, readable on any style (toolkit M2).
                    if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) selected?.let { (k, g) ->
                        val b = g.bounds(k)
                        val tl = proj.toOffset(b.lat1, b.lon0); val br = proj.toOffset(b.lat0, b.lon1)
                        val sz = Size((br.x - tl.x).coerceAtLeast(6f * u), (br.y - tl.y).coerceAtLeast(6f * u))
                        drawRect(Color.Black.copy(alpha = 0.7f), tl, sz, style = Stroke(5f * u))
                        drawRect(Color.White, tl, sz, style = Stroke(2.5f * u))
                    }
                    model.siteFinder?.let { sf ->
                        // Field Edition site finder: the study circle, your start point and the ranked sites (1 = most new area)
                        val rq = sf.request
                        siteOverlay?.let { img ->
                            // The picked site's overlay, one pixel per study cell drawn into the study square (cached bitmap).
                            val g = sf.grid; val h = g.half * rq.cellM
                            val tl = proj.toOffset(g.lat(h), g.lon(-h)); val br = proj.toOffset(g.lat(-h), g.lon(h))
                            drawImage(img, srcOffset = androidx.compose.ui.unit.IntOffset.Zero, srcSize = androidx.compose.ui.unit.IntSize(img.width, img.height),
                                dstOffset = androidx.compose.ui.unit.IntOffset(tl.x.toInt(), tl.y.toInt()),
                                dstSize = androidx.compose.ui.unit.IntSize((br.x - tl.x).toInt().coerceAtLeast(1), (br.y - tl.y).toInt().coerceAtLeast(1)),
                                alpha = 0.5f, filterQuality = androidx.compose.ui.graphics.FilterQuality.None)
                        }
                        val o = proj.toOffset(rq.originLat, rq.originLon)
                        drawCircle(Color(0xFF2E7BCF), (rq.studyRadiusM / proj.metersPerPx(rq.originLat)).toFloat(), o, style = Stroke(1.5f * u))
                        drawCircle(Color.White, 6f * u, o); drawCircle(Color(0xFF2E7BCF), 4.5f * u, o)
                        sf.sites.forEachIndexed { i, st ->
                            val p = proj.toOffset(st.lat, st.lon)
                            drawLine(Color(0xCCFFFFFF), o, p, 1f * u)
                            val dia = Path().apply { moveTo(p.x, p.y - 11 * u); lineTo(p.x + 11 * u, p.y); lineTo(p.x, p.y + 11 * u); lineTo(p.x - 11 * u, p.y); close() }
                            drawPath(dia, Color(0xFFF2B640)); drawPath(dia, Color.Black, style = Stroke(1.5f * u))
                            val lay = textMeasurer.measure("${i + 1}", TextStyle(fontSize = 12.sp, color = Color.Black, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
                            rotate(model.map.bearing.toFloat(), p) { drawText(lay, topLeft = Offset(p.x - lay.size.width / 2f, p.y - lay.size.height / 2f)) }
                        }
                    }
                    // Observed overlap: squares that heard only A, both, only B (filled, with a letter when big enough), or neither (outline).
                    model.overlap?.let { ov ->
                        val g = ov.result.grid
                        for ((k, kind) in ov.result.cells) {
                            val b = g.bounds(k)
                            val tl = proj.toOffset(b.lat1, b.lon0); val br = proj.toOffset(b.lat0, b.lon1)
                            if (br.x < 0 || tl.x > proj.size.width || br.y < 0 || tl.y > proj.size.height) continue
                            val sz = Size((br.x - tl.x).coerceAtLeast(2f * u), (br.y - tl.y).coerceAtLeast(2f * u))
                            val col = argb(overlapColor(kind))
                            if (overlapOutlineOnly(kind)) drawRect(col.copy(alpha = 0.8f), tl, sz, style = Stroke(1.2f * u))
                            else {
                                drawRect(col.copy(alpha = 0.6f), tl, sz)
                                if (sz.width > 22 * u) {
                                    val lay = textMeasurer.measure(overlapMark(ov.result, k, kind), TextStyle(fontSize = 10.sp, color = Color.Black, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
                                    val cp = Offset(tl.x + sz.width / 2, tl.y + sz.height / 2)
                                    rotate(model.map.bearing.toFloat(), cp) { drawText(lay, topLeft = Offset(cp.x - lay.size.width / 2f, cp.y - lay.size.height / 2f)) }
                                }
                            }
                        }
                    }
                    // Signal vs distance: the chosen distance band around its site, as a shaded ring.
                    model.distanceBand?.let { db ->
                        val c = proj.toOffset(db.lat, db.lon); val mpp = proj.metersPerPx(db.lat)
                        val ro = (db.toM / mpp).toFloat(); val ri = (db.fromM / mpp).toFloat()
                        val ring = Path().apply {
                            fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
                            addOval(androidx.compose.ui.geometry.Rect(c, ro)); if (ri > 0f) addOval(androidx.compose.ui.geometry.Rect(c, ri))
                        }
                        drawPath(ring, Color(0x33F2B640))
                        drawCircle(Color(0xFFF2B640), ro, c, style = Stroke(2f * u)); if (ri > 0f) drawCircle(Color(0xFFF2B640), ri, c, style = Stroke(2f * u))
                        drawCircle(Color.White, 6f * u, c); drawCircle(Color(0xFFF2B640), 4.5f * u, c)
                    }
                    // Saved revisit list: hollow circles R1, R2… at the squares to go back to.
                    revisit.forEachIndexed { i, (la, lo) ->
                        val p = proj.toOffset(la, lo)
                        drawCircle(Color.Black, 9f * u, p, style = Stroke(4f * u)); drawCircle(Color(0xFF4FC3F7), 9f * u, p, style = Stroke(2.5f * u))
                        val lay = textMeasurer.measure("R${i + 1}", TextStyle(fontSize = 12.sp, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                            background = Color(0xAA000000)))
                        rotate(model.map.bearing.toFloat(), p) { drawText(lay, topLeft = Offset(p.x + 11 * u, p.y - lay.size.height / 2f)) }
                    }
                    // Route shown from Routes and spots: a dark-edged purple line, its name at the end.
                    shownRoute?.let { rt ->
                        val path = Path()
                        rt.points.forEachIndexed { i, p -> val o = proj.toOffset(p.lat, p.lon); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
                        drawPath(path, Color(0xCC000000), style = Stroke(7f * u, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                        drawPath(path, Color(0xFFB388FF), style = Stroke(4f * u, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                        // Name at the far end, below the line, so it doesn't sit on a spot pin at the start (a trailhead, say).
                        val en = proj.toOffset(rt.points.last().lat, rt.points.last().lon)
                        val lay = textMeasurer.measure(rt.name, TextStyle(fontSize = 12.sp, color = Color.White, background = Color(0xAA000000)))
                        rotate(model.map.bearing.toFloat(), en) { drawText(lay, topLeft = Offset(en.x - lay.size.width / 2f, en.y + 8 * u)) }
                    }
                    // Map spots: small pins with their names.
                    mapSpots.forEach { b ->
                        val p = proj.toOffset(b.lat, b.lon)
                        val pin = Path().apply { moveTo(p.x, p.y); lineTo(p.x - 6 * u, p.y - 12 * u); lineTo(p.x + 6 * u, p.y - 12 * u); close() }
                        drawPath(pin, Color.Black, style = Stroke(3f * u)); drawPath(pin, Color(0xFFB388FF))
                        drawCircle(Color.Black, 7f * u, Offset(p.x, p.y - 14 * u)); drawCircle(Color(0xFFB388FF), 5.5f * u, Offset(p.x, p.y - 14 * u))
                        val lay = textMeasurer.measure(b.name, TextStyle(fontSize = 11.sp, color = Color.White, background = Color(0xAA000000)))
                        rotate(model.map.bearing.toFloat(), p) { drawText(lay, topLeft = Offset(p.x + 9 * u, p.y - 14 * u - lay.size.height / 2f)) }
                    }
                    // Sites saved for a field check: hollow diamonds labelled S1, S2…; green once you marked them checked.
                    savedSites.forEachIndexed { i, st ->
                        val p = proj.toOffset(st.lat, st.lon)
                        val dia = Path().apply { moveTo(p.x, p.y - 10 * u); lineTo(p.x + 10 * u, p.y); lineTo(p.x, p.y + 10 * u); lineTo(p.x - 10 * u, p.y); close() }
                        drawPath(dia, Color.Black, style = Stroke(4f * u))
                        drawPath(dia, if (st.checked) Color(0xFF3DDC97) else Color(0xFFF2B640), style = Stroke(2.5f * u))
                        val lay = textMeasurer.measure("S${i + 1}", TextStyle(fontSize = 12.sp, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                            background = Color(0xAA000000)))
                        rotate(model.map.bearing.toFloat(), p) { drawText(lay, topLeft = Offset(p.x + 12 * u, p.y - lay.size.height / 2f)) }
                    }
                    fix?.let { fx ->
                        val p = proj.toOffset(fx.lat, fx.lon)
                        fx.accuracyM?.let { drawCircle(Color(0x332196F3), (it / proj.metersPerPx(fx.lat)).toFloat(), p) }
                        // heading-up: a pointer ahead of your dot shows the way the map is facing
                        if (model.mapHeadingUp) headingDeg?.let { h ->
                            val (vx, vy) = meshsurvey.core.map.MapTurn.headingVector(h)
                            val fx = vx.toFloat(); val fy = vy.toFloat()
                            val tip = Offset(p.x + fx * 22 * u, p.y + fy * 22 * u)
                            val l = Offset(p.x - fy * 8 * u + fx * 6 * u, p.y + fx * 8 * u + fy * 6 * u)
                            val r = Offset(p.x + fy * 8 * u + fx * 6 * u, p.y - fx * 8 * u + fy * 6 * u)
                            val arrow = Path().apply { moveTo(tip.x, tip.y); lineTo(l.x, l.y); lineTo(r.x, r.y); close() }
                            drawPath(arrow, Color(0xFF1976D2)); drawPath(arrow, Color.White, style = Stroke(1.5f * u))
                        }
                        // your own position: a bigger dot with a white ring, easy to find at a glance while driving
                        drawCircle(Color.White, 10f * u, p); drawCircle(Color(0xFF1976D2), 7.5f * u, p)
                    }
                })
            // Measured heights of the phone top bar (it grows when its status line shows) and of the bottom panel, so the icon
            // rail and the scale bar sit between them on any screen height, landscape included, instead of at fixed offsets.
            val dens = androidx.compose.ui.platform.LocalDensity.current
            var topBarH by remember { mutableStateOf(0.dp) }
            var panelH by remember { mutableStateOf(0.dp) }
            // landscape (short map): no metric tabs over the map; Layers holds SNR / RSSI and the prediction
            if (ax && mapHeight < 420.dp) Unit
            else if (ax) AxMapTop(model, data, Modifier.align(Alignment.TopStart).fillMaxWidth()
                .onSizeChanged { topBarH = with(dens) { it.height.toDp() } }.padding(horizontal = 12.dp, vertical = 10.dp),
                short = mapHeight < 420.dp, onFilters = { sheet = if (sheet == "filters") null else "filters" },
                onPrediction = { if (data?.pred != null) { sheet = if (sheet == "prediction") null else "prediction" } else { sheet = null; predDialog = true } })
            else if (phone) PhoneTopBar(model, data, sheet, Modifier.align(Alignment.TopStart).fillMaxWidth()
                .onSizeChanged { topBarH = with(dens) { it.height.toDp() } }.padding(12.dp),
                onSheet = { sheet = if (sheet == it) null else it }, onPrediction = { sheet = null; predDialog = true })
            val compact = LocalCompact.current
            // Legend starts closed; when open it is limited in size and scrolls, so the map stays visible.
            var legend by remember { mutableStateOf(false) }
            fun fitAll() {
                val pts = ArrayList<Pair<Double, Double>>()
                data?.let { dd ->
                    dd.obs.forEach { o -> if (o.lat != null && o.lon != null) pts += o.lat!! to o.lon!! }
                    dd.track.forEach { pts += it.lat to it.lon }
                    dd.probes.forEach { pr -> if (pr.lat != null && pr.lon != null) pts += pr.lat!! to pr.lon!! }
                    dd.tests.forEach { t -> if (t.lat != null && t.lon != null) pts += t.lat!! to t.lon!! }
                }
                fix?.let { pts += it.lat to it.lon }
                meshsurvey.core.map.MapViewMath.fit(pts, mapWpx, mapHpx)?.let {
                    model.mapFollow = false; model.map.centerOn(it.lat, it.lon, it.zoom)
                }
            }
            // Phone: pinch zooms, so the rail is centre/follow, hold, fit and legend as icons (long press shows the name).
            // Short screens (landscape): the rail scrolls rather than running under the bottom panel.
            if (phone) Column(Modifier.align(Alignment.TopEnd)
                .padding(end = 12.dp, top = if (topBarH > 0.dp) topBarH + 4.dp else 76.dp, bottom = panelH + 28.dp)
                .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(if (ax) 8.dp else if (Field.on) 4.dp else 10.dp)) {
                // Astra rail: Layers and Filters first (the top row holds the metric tabs instead)
                if (ax) {
                    MapIconButton(MapIcon.LAYERS, "Map layers", on = sheet == "layers") { sheet = if (sheet == "layers") null else "layers" }
                    MapIconButton(MapIcon.FILTER, "Filter the map", on = sheet == "filters", badge = activeFilters(f)) { sheet = if (sheet == "filters") null else "filters" }
                }
                // centre: tap centres; a second tap within 3 s, or a long press, turns Follow on (lit while following)
                var lastCentre by remember { mutableStateOf(0L) }
                fun follow() { model.mapFollow = !model.mapFollow; if (model.mapFollow) fix?.let { model.map.centerOn(it.lat, it.lon, maxOf(model.map.zoom, 15.0)) } }
                MapIconButton(MapIcon.CENTER, if (model.mapFollow) "Following (tap to stop)" else "Centre · tap again to follow",
                    on = model.mapFollow, onLongClick = { follow() }) {
                    val now = model.engine.clock.monotonicMs()
                    when {
                        model.mapFollow -> model.mapFollow = false
                        now - lastCentre < 3_000 -> follow()
                        else -> fix?.let { model.map.centerOn(it.lat, it.lon, maxOf(model.map.zoom, 15.0)) }
                    }
                    lastCentre = now
                }
                // heading up: the needle always points north, so it doubles as the map's north arrow
                if (!ax) {
                    MapIconButton(MapIcon.NORTH, headingName(), on = model.mapHeadingUp, iconRotation = -model.map.bearing.toFloat()) { toggleHeading() }
                    MapIconButton(MapIcon.CUBE, "3D terrain view", on = show3d) { show3d = !show3d }
                }
                // Phone redesign: Hold, Fit and Legend sit behind More; Hold stays lit on More while it is on.
                // Astra keeps three keys on the rail, so North and 3D move behind More too (lit on More while either is on).
                var more by remember { mutableStateOf(false) }
                MapIconButton(MapIcon.MORE, if (more) "Fewer map controls" else if (ax) "More map controls: north, 3D, hold, fit, legend" else "More map controls: hold, fit, legend",
                    on = more || model.mapHold || legend || (ax && (model.mapHeadingUp || show3d))) { more = !more }
                if (more) {
                    if (ax) {
                        MapIconButton(MapIcon.NORTH, headingName(), on = model.mapHeadingUp, iconRotation = -model.map.bearing.toFloat()) { toggleHeading() }
                        MapIconButton(MapIcon.CUBE, "3D terrain view", on = show3d) { show3d = !show3d }
                    }
                    MapIconButton(MapIcon.LOCK, if (model.mapHold) "Held: map and panel locked" else "Hold (lock map and panel)", on = model.mapHold) { model.mapHold = !model.mapHold }
                    MapIconButton(MapIcon.FIT, "Fit everything logged") { fitAll() }
                    MapIconButton(MapIcon.INFO, "Legend", on = legend) { legend = !legend }
                }
            }
            if (!phone && Field.on) Column(Modifier.align(Alignment.TopEnd).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalAlignment = Alignment.End) {
                // Field Edition: a column of dark panel keys; lit (with an LED) when a mode is on
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FieldMapKey("", "Zoom in", fieldIcon = "zoom-in") { model.map.zoom = (model.map.zoom + 1).coerceAtMost(19.0) }
                    FieldMapKey("", "Zoom out", fieldIcon = "zoom-out") { model.map.zoom = (model.map.zoom - 1).coerceAtLeast(2.0) }
                }
                FieldMapKey("Centre", "Centre on you", icon = MapIcon.CENTER, wide = true) { fix?.let { model.map.centerOn(it.lat, it.lon, maxOf(model.map.zoom, 15.0)) } }
                FieldMapKey(if (model.mapFollow) "Following" else "Follow", "Follow your position", on = model.mapFollow, wide = true, fieldIcon = "map-follow") {
                    model.mapFollow = !model.mapFollow
                    if (model.mapFollow) fix?.let { model.map.centerOn(it.lat, it.lon, maxOf(model.map.zoom, 15.0)) }
                }
                FieldMapKey(if (model.mapHeadingUp) "Heading up" else "North up", headingName(), on = model.mapHeadingUp, icon = MapIcon.NORTH,
                    iconRotation = -model.map.bearing.toFloat(), wide = true) { toggleHeading() }
                FieldMapKey(if (model.mapHold) "Held" else "Hold", "Hold (lock map and panel)", on = model.mapHold, icon = MapIcon.LOCK, wide = true) { model.mapHold = !model.mapHold }
                FieldMapKey("Fit", "Fit everything logged", icon = MapIcon.FIT, wide = true) { fitAll() }
                FieldMapKey("3D", "3D terrain view", on = show3d, icon = MapIcon.CUBE, wide = true) { show3d = !show3d }
            }
            else if (!phone) Column(Modifier.align(Alignment.TopEnd).padding(start = 8.dp, end = 8.dp, bottom = 8.dp, top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(if (phone) 8.dp else 4.dp)) {
                val zp = androidx.compose.foundation.layout.PaddingValues(0.dp)
                val zm = Modifier.size(if (phone) Dimens.touch else 44.dp)
                Button(onClick = { model.map.zoom = (model.map.zoom + 1).coerceAtMost(19.0) }, zm, contentPadding = zp) { Text("+", fontSize = 18.sp) }
                Button(onClick = { model.map.zoom = (model.map.zoom - 1).coerceAtLeast(2.0) }, zm, contentPadding = zp) { Text("−", fontSize = 18.sp) }
                Button(onClick = { fix?.let { model.map.centerOn(it.lat, it.lon, maxOf(model.map.zoom, 15.0)) } }, zm, contentPadding = zp) { Text("◎", fontSize = 16.sp) }
                // Follow keeps you in the middle; Hold locks the view against stray touches; Fit frames everything logged.
                val on = androidx.compose.material3.MaterialTheme.colorScheme.primary
                val off = androidx.compose.material3.MaterialTheme.colorScheme.secondaryContainer
                val onTxt = androidx.compose.material3.MaterialTheme.colorScheme.onPrimary
                val offTxt = androidx.compose.material3.MaterialTheme.colorScheme.onSecondaryContainer
                val tp = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)
                val tb = Modifier.heightIn(min = if (phone) Dimens.touch else 36.dp)
                Button(onClick = {
                    model.mapFollow = !model.mapFollow
                    if (model.mapFollow) fix?.let { model.map.centerOn(it.lat, it.lon, maxOf(model.map.zoom, 15.0)) }
                }, tb, contentPadding = tp, colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = if (model.mapFollow) on else off, contentColor = if (model.mapFollow) onTxt else offTxt)) {
                    Text(if (model.mapFollow) "Following" else "Follow", fontSize = 12.sp)
                }
                Button(onClick = { toggleHeading() }, tb, contentPadding = tp, colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = if (model.mapHeadingUp) on else off, contentColor = if (model.mapHeadingUp) onTxt else offTxt)) {
                    MapIconGlyph(MapIcon.NORTH, androidx.compose.material3.LocalContentColor.current,
                        Modifier.size(16.dp).rotate(-model.map.bearing.toFloat()).padding(end = 2.dp))
                    Text(if (model.mapHeadingUp) "Heading up" else "North up", fontSize = 12.sp)
                }
                Button(onClick = { model.mapHold = !model.mapHold }, tb, contentPadding = tp, colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = if (model.mapHold) on else off, contentColor = if (model.mapHold) onTxt else offTxt)) {
                    Text(if (model.mapHold) "Held" else "Hold", fontSize = 12.sp)
                }
                Button(onClick = { fitAll() }, tb, contentPadding = tp, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = off, contentColor = offTxt)) {
                    Text("Fit", fontSize = 12.sp)
                }
                Button(onClick = { show3d = !show3d }, tb.testTag("map.3d"), contentPadding = tp, colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = if (show3d) on else off, contentColor = if (show3d) onTxt else offTxt)) {
                    Text("3D", fontSize = 12.sp)
                }
            }
            if (show3d) data?.let { d ->
                val scene = remember(d, model.map.cx, model.map.cy, model.map.zoom) { reliefScene(model, d) }
                meshsurvey.ui.terrain3d.ReliefAtlas(model, scene, { show3d = false }, Modifier.fillMaxSize())
            }
            if (showPlanner) meshsurvey.ui.planner.PropagationPlanner(model, { showPlanner = false }, Modifier.fillMaxSize())
            if (model.predSwipe && data?.pred != null && data?.cmp != null && meshsurvey.core.toolkit.BuildVariant.fieldEdition) {
                // The divider's handle and its two labels: drag sideways to slide between predicted (left) and measured (right).
                val dens = androidx.compose.ui.platform.LocalDensity.current.density
                val xPx = mapWpx * swipeFrac
                // Labels sit just above the handle, so they never cover the map's top bar or summary card.
                Row(Modifier.align(Alignment.TopStart)
                    .offset { androidx.compose.ui.unit.IntOffset((xPx - 92f * dens).toInt().coerceIn(0, (mapWpx - 184f * dens).toInt().coerceAtLeast(0)),
                        (mapHpx / 2 - 56f * dens).toInt()) },
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Predicted", fontSize = 12.sp, color = Pal.onOverlay, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.width(84.dp)
                        .background(Pal.overlay, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                    Text("Measured", fontSize = 12.sp, color = Pal.onOverlay, modifier = Modifier.width(84.dp)
                        .background(Pal.overlay, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                }
                Box(Modifier.align(Alignment.TopStart)
                    .offset { androidx.compose.ui.unit.IntOffset((xPx - 22f * dens).toInt(), (mapHpx / 2 - 22f * dens).toInt()) }
                    .size(44.dp).background(Color.White, CircleShape)
                    .semantics { contentDescription = "Divider between predicted and measured; drag sideways" }
                    .pointerInput(mapWpx) { detectHorizontalDragGestures { ch, dx ->
                        ch.consume(); swipeFrac = (swipeFrac + dx / mapWpx).coerceIn(0.05f, 0.95f) } },
                    contentAlignment = Alignment.Center) {
                        if (Field.on) FieldIcon("divider", size = 26.dp, tint = Color.Black) else Text("◀▶", color = Color.Black, fontSize = 13.sp) }
            }
            if (model.showLastPing && meshsurvey.core.toolkit.BuildVariant.fieldEdition) {
                // Toolkit 4: last ping's top three. "Move" cycles left, right and bottom so it can sit clear of what you need.
                val spot = when (model.lastPingSpot) {
                    1 -> Modifier.align(Alignment.CenterEnd).padding(end = if (phone) 104.dp else 64.dp)
                    2 -> Modifier.align(Alignment.BottomCenter).padding(bottom = if (phone) panelH + 72.dp else 72.dp)
                    else -> Modifier.align(Alignment.CenterStart).padding(start = 8.dp)
                }
                LastPingCard(model, spot)
            }
            // Phone: lifted clear of the map credit line in the bottom corner, which used to cover the mode bar
            Column(Modifier.align(Alignment.BottomStart).padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = if (phone) 24.dp else 8.dp)) {
                if (legend) Legend(model, f, data, Modifier.padding(bottom = 4.dp).heightIn(max = if (compact) 260.dp else 420.dp)
                    .verticalScroll(androidx.compose.foundation.rememberScrollState()))
                if (data?.testsTruncated == true) Text("Showing the newest 50,000 map tests. Narrow the time filter for older tests.",
                    modifier = Modifier.background(Pal.overlay).padding(4.dp), fontSize = 12.sp)
                if (data?.probesTruncated == true) Text("Showing the newest ${MAP_PING_LIMIT / 1000}k probes that match the filters. Narrow the time filter for older probes.",
                    modifier = Modifier.background(Pal.overlay).padding(4.dp), fontSize = 12.sp)
                if (ax) Column(Modifier.onSizeChanged { panelH = with(dens) { it.height.toDp() } }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!predictionErrorOn(f) && mapHeight >= 420.dp) data?.let { d ->
                        val heard = d.cells.values.count { it.observations > 0 }
                        val quiet = d.cells.values.count { it.observations == 0 && it.cls == meshsurvey.core.map.CellClass.SURVEYED_NOTHING_HEARD }
                        AxBandKey(if (f.metric == meshsurvey.core.map.Metric.RSSI) "Best RSSI per cell" else "Best SNR per cell", "$heard heard", quiet,
                            rssi = f.metric == meshsurvey.core.map.Metric.RSSI,
                            note = if (d.cells.isEmpty()) "Nothing logged in this selection yet." else "Empty map space has no measurement.")
                    }
                    MapModeBar(model, Modifier.padding(bottom = 4.dp))
                }
                else MapModeBar(model, Modifier.onSizeChanged { panelH = with(dens) { it.height.toDp() } }.padding(bottom = 4.dp))
                if (!phone) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = { legend = !legend }, modifier = if (phone) Modifier.heightIn(min = Dimens.touch) else Modifier,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = if (phone) 16.dp else 10.dp, vertical = 2.dp)) {
                        Text(if (legend) "Hide legend" else "Legend", fontSize = if (phone) 14.sp else 12.sp)
                    }
                    // the map has no top bar, so Settings gets its own button here
                    FilledTonalButton(onClick = { model.settingsOpen = true },
                        modifier = if (phone) Modifier.heightIn(min = Dimens.touch) else Modifier,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = if (phone) 16.dp else 10.dp, vertical = 2.dp)) {
                        val fg = androidx.compose.material3.LocalContentColor.current
                        MapIconGlyph(MapIcon.GEAR, fg, Modifier.size(16.dp).padding(end = 2.dp)); Text("Settings", fontSize = if (phone) 14.sp else 12.sp)
                    }
                    MapStatusPill(model)
                }
                if (data?.truncated == true) Text("Showing the latest ${MAP_OBS_LIMIT / 1000}k receptions — choose a shorter time range to see older data",
                    fontSize = 12.sp, color = Pal.onOverlay, modifier = Modifier.padding(top = 4.dp).background(Pal.overlay, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
            }
            data?.let { d -> if (d.pred != null && !phone) PredictionCard(model, d, Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 8.dp, end = 60.dp)) }
            // Scale bar (metric and imperial) above the attribution, like MeshMapper's map.
            run {
                val mpp = 40_075_016.686 * kotlin.math.cos(Mercator.lat(model.map.cy) * kotlin.math.PI / 180) / model.map.worldPx
                val bar = meshsurvey.core.map.MapViewMath.scaleBar(mpp, 110f * androidx.compose.ui.platform.LocalDensity.current.density)
                val dp = (bar.px / androidx.compose.ui.platform.LocalDensity.current.density).dp
                // Phone: the bottom panel is nearly as wide as the screen at 360 dp, so the scale bar sits above it.
                Column(Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = if (phone) panelH + 32.dp else 20.dp)
                    .background(Color(0xCCFFFFFF)).padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalAlignment = Alignment.End) {
                    Text(meshsurvey.core.map.MapViewMath.label(bar.meters, false) + "  ·  " + meshsurvey.core.map.MapViewMath.imperial(bar.meters),
                        fontSize = 12.sp, color = Color(0xFF222222))
                    Box(Modifier.width(dp).height(3.dp).background(Color(0xFF222222)))
                }
            }
            Text(model.tiles.attribution + if (model.showRelief) " · Relief: USGS" else "", fontSize = 12.sp, color = Color(0xFF222222), modifier = Modifier.align(Alignment.BottomEnd)
                .background(Color(0xCCFFFFFF)).padding(horizontal = 4.dp))
            // Phone sheets sit inside the map (at most 70 % of its height), so the Stop strip above the map stays reachable.
            if (phone) when (sheet) {
                "layers" -> MapSheet(if (ax) "Map layers" else "Layers", { sheet = null }, Modifier.align(Alignment.BottomCenter).heightIn(max = mapHeight * 0.7f)) {
                    LayersSheet(model, onPrediction = { sheet = null; predDialog = true }) { sheet = null; pickNodes = true }
                }
                "filters" -> MapSheet(if (ax) "Filter the map" else "Filters", { sheet = null }, Modifier.align(Alignment.BottomCenter).heightIn(max = mapHeight * 0.7f),
                    action = if (ax) null else "Reset" to { model.mapFilter = model.mapFilter.withFiltersCleared() }) {
                    FilterControls(model, data?.presets ?: emptyList(), matching = data?.cells?.size, onDone = { sheet = null })
                }
                "prediction" -> MapSheet(if (ax) "Prediction check" else "Prediction", { sheet = null }, Modifier.align(Alignment.BottomCenter).heightIn(max = mapHeight * 0.7f),
                    action = "Change…" to { sheet = null; predDialog = true }) {
                    data?.let { d -> d.pred?.let { pr ->
                        // Astra frame 16 (AstraMap.kt)
                        if (ax) AxPredictionSummary(model, pr.name, d.predTarget?.let { transmitterLabel(model, it, d.known) }, d.cmp, d.check) {
                            sheet = null; predDialog = true }
                        else { Text(pr.name, fontWeight = FontWeight.Bold); predSummary(d)?.let { Text(it, fontSize = 13.sp) }; PredictionDetails(model, d) } } }
                }
            }
            // the tapped square's sheet (phone toolkit); a tool sheet on top of it wins
            if (sheetMode && sheet == null) selected?.let { (key, grid) ->
                if (sidePanel) CellSheet(model, grid, key, f, data, maxOf(cellLevel, 1), mapHeight, { cellLevel = it }, { selected = null },
                    Modifier.align(Alignment.CenterEnd).padding(end = 76.dp, top = 64.dp, bottom = 8.dp).width(sideW).fillMaxHeight(), side = true)
                else CellSheet(model, grid, key, f, data, cellLevel, mapHeight, { cellLevel = it }, { selected = null }, Modifier.align(Alignment.BottomCenter))
            }
        }
        // Follow one bad minute (Astra 07): the strip under the map; the timeline opens under it, or beside the map when docked.
        meshsurvey.ui.review.ReviewStrip(model, docked)
        if (model.review.expanded && !docked) meshsurvey.ui.review.ReviewPanel(model, Modifier.fillMaxWidth().heightIn(max = 340.dp), selected?.first)
    }
    if (docked && model.review.expanded) meshsurvey.ui.review.ReviewPanel(model, Modifier.width(380.dp).fillMaxHeight(), selected?.first)
    if (docked) selected?.let { (key, grid) ->
        InspectorPanel(model, cellTitle(grid, key, f), "Arrow keys step to the next square with data · Esc closes", { selected = null }) {
            CellDetails(model, grid, key, f, data, data?.cmp?.cells?.get(key), 360.dp)
        }
    }
    }
    }
    if (!docked && !sheetMode) selected?.let { (key, grid) -> CellDialog(model, grid, key, f, data, data?.cmp?.cells?.get(key)) { selected = null } }
    if (pickNodes) data?.let { d -> NodePicker(model, d) { pickNodes = false } }
    if (predDialog) PredictionDialog(model) { predDialog = false }
    if (siteDialog) SiteFinderDialog(model) { siteDialog = false }
    if (baDialog) BeforeAfterDialog(model) { baDialog = false }
    if (aimDialog) AntennaAimDialog(model) { aimDialog = false }
    if (distDialog) SignalDistanceDialog(model) { distDialog = false }
    if (ovlDialog) OverlapDialog(model) { ovlDialog = false }
    if (revDialog) RevisitDialog(model) { revDialog = false }
    if (ridgeDialog) meshsurvey.ui.sky.RidgeFinderDialog(model) { ridgeDialog = false }
    if (returnDialog) ReturnPassDialog(model) { returnDialog = false }
    if (timeMachine) TimeMachineDialog(model) { timeMachine = false }
    if (linkDialog) LinkPlanDialog(model) { linkDialog = false }
    if (readyDialog) ReadinessDialog(model) { readyDialog = false }
    if (tripDialog) TripReviewDialog(model) { tripDialog = false }
    inspectNode?.let { n -> SiteInspectorDialog(model, n) { inspectNode = null } }
    stackPick?.let { list ->
        // Nodes whose markers sit on top of each other even close up: pick one to inspect.
        AlertDialog(onDismissRequest = { stackPick = null },
            title = { Text("${list.size} nodes here") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("These nodes advertise the same spot or nearly so. Pick one.", fontSize = 13.sp, color = Pal.muted)
                    list.sortedWith(compareBy<KnownNode> { it.name ?: it.nodeId }).forEach { n ->
                        TextButton(onClick = { stackPick = null; inspectNode = n }, modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) {
                            Text(siteLabel(n) + (n.kind?.toString()?.lowercase()?.replaceFirstChar { it.uppercase() }?.let { " · $it" } ?: ""),
                                modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { stackPick = null }) { Text("Close") } })
    }
}

/** Overlay colours for the site finder: mint = the site adds this, blue = you already reach it, grey checks = terrain unknown. */
internal const val SITE_ADDED = 0xFF3DDC97L
internal const val SITE_SHARED = 0xFF2E7BCFL
internal const val SITE_UNKNOWN = 0xFF9E9E9EL

private fun siteOverlayBitmap(sf: meshsurvey.core.plan.SiteFinder.Result, site: meshsurvey.core.plan.SiteFinder.Site): androidx.compose.ui.graphics.ImageBitmap {
    val n = sf.grid.n
    val gains = meshsurvey.core.plan.SiteFinder.gains(sf, site)
    val img = androidx.compose.ui.graphics.ImageBitmap(n, n)
    val canvas = androidx.compose.ui.graphics.Canvas(img)
    val paints = mapOf(
        meshsurvey.core.plan.SiteFinder.Gain.ADDED to androidx.compose.ui.graphics.Paint().apply { color = argb(SITE_ADDED) },
        meshsurvey.core.plan.SiteFinder.Gain.SHARED to androidx.compose.ui.graphics.Paint().apply { color = argb(SITE_SHARED) },
        meshsurvey.core.plan.SiteFinder.Gain.UNKNOWN to androidx.compose.ui.graphics.Paint().apply { color = argb(SITE_UNKNOWN) },
    )
    for (i in gains.indices) {
        val gain = gains[i]
        val row = i / n; val col = i % n
        // unknown is a checkerboard, so it reads as "no data" rather than as a colour band
        if (gain == meshsurvey.core.plan.SiteFinder.Gain.UNKNOWN && (row + col) % 2 == 1) continue
        val p = paints[gain] ?: continue
        canvas.drawRect(col.toFloat(), row.toFloat(), col + 1f, row + 1f, p)
    }
    return img
}

/** Toolkit map style selector: the plain styles, plus "Prediction error" while a prediction is loaded (its compare view). */
internal fun predictionErrorOn(f: MapFilter) = f.predictionId != null && f.compare
internal fun styleLabel(f: MapFilter) = if (predictionErrorOn(f)) "Prediction error" else f.style.label
internal fun styleQuestion(f: MapFilter) =
    if (predictionErrorOn(f)) "Where did the real signal beat or miss the prediction?" else f.style.question
internal fun styleUsesMetric(f: MapFilter) = f.style == MapStyle.SIGNAL && !predictionErrorOn(f)
internal fun styleChoices(f: MapFilter): List<Pair<String, MapFilter>> =
    MapStyle.entries.map { it.label to f.copy(style = it, compare = false) } +
        (if (f.predictionId != null) listOf("Prediction error" to f.copy(compare = true)) else emptyList())

private fun cellColor(c: CellStats, f: MapFilter, nowMs: Long): Color =
    MapStyles.color(c, f.style, nowMs)?.let { argb(it) } ?: cellColor(c, f.metric)

private fun cellColor(c: CellStats, m: Metric): Color = when (c.cls) {
    CellClass.MEASURED -> when (m) {
        Metric.SNR -> c.bestSnr?.let { argb(Scales.snr(it)) }
        Metric.RSSI -> c.bestRssi?.let { argb(Scales.rssi(it)) }
    } ?: Color.Gray
    CellClass.TEST_NOT_RECEIVED -> argb(Scales.TEST_NOT_RECEIVED)
    CellClass.TEST_NO_ACK -> argb(Scales.TEST_NO_ACK)
    CellClass.TEST_REACHED_B -> argb(Scales.TEST_OK)
    CellClass.SEND_ANSWERED -> argb(Scales.SEND_ANSWERED)
    CellClass.SEND_REPEATED -> argb(Scales.SEND_REPEATED)
    CellClass.SURVEYED_NOTHING_HEARD -> argb(Scales.NOTHING_HEARD)
}

private fun obsFilter(model: UiModel, f: MapFilter): ObsFilter {
    val now = model.engine.clock.wallMs()
    val mine = if (f.onlyMyDevices) model.engine.store.testDevices().map { it.nodeNum }.toSet() else null
    val (from, to) = MapTime.interval(f.window, f.range.ms, now)
    return ObsFilter(fromMs = from, toMs = to, preset = f.preset, minSnr = f.minSnr,
        maxAccuracyM = f.maxAccuracyM, fromNodes = mine, withPositionOnly = true, limit = MAP_OBS_LIMIT, newestFirst = true, receiverNode = f.receiverNode,
        protocol = f.protocol, heardGroups = f.heardGroups)
}

private fun load(model: UiModel, f: MapFilter): MapData {
    val store = model.engine.store
    val now = model.engine.clock.wallMs()
    // The newest receptions when the range holds more than the limit (review GUI-01), oldest first again for drawing.
    val newest = store.observations(obsFilter(model, f).copy(limit = MAP_OBS_LIMIT + 1))
    val truncated = newest.size > MAP_OBS_LIMIT
    val obs = (if (truncated) newest.take(MAP_OBS_LIMIT) else newest).asReversed()
    // When truncated, the track starts where the loaded receptions start, so older places aren't shown as "nothing heard".
    val (intervalFrom, to) = MapTime.interval(f.window, f.range.ms, now)
    val from = if (truncated) obs.first().rxMs else intervalFrom
    // The track belongs to the radios that logged it: with a receiver or protocol filter, only their sessions' track counts
    // (review FN-03/MI-15). Several radios record the same station position each second: keep one point per second.
    val trackSessions = if (f.receiverNode != null || f.protocol != null)
        store.sessions().filter { (f.receiverNode == null || it.receiverNode == f.receiverNode) && (f.protocol == null || it.protocol == f.protocol) }.map { it.id }.toSet()
        else null
    val track = store.track(fromMs = from, toMs = to)
        .filter { t -> (f.maxAccuracyM == null || (t.accuracyM != null && t.accuracyM!! <= f.maxAccuracyM!!)) && (trackSessions == null || t.sessionId in trackSessions) }
        .distinctBy { it.ms / 1000 }
    // One evidence scope for every layer (toolkit M1): receiver, protocol and accuracy apply in the query, before each cap.
    val scope = meshsurvey.core.map.EvidenceScope(receiverNode = f.receiverNode, protocol = f.protocol, maxAccuracyM = f.maxAccuracyM)
    val newestTests = if (f.protocol == "meshcore") emptyList() else store.mapTestTx(from, to, f.maxAccuracyM, MAP_TEST_LIMIT + 1, sender = f.receiverNode)
    val testsTruncated = newestTests.size > MAP_TEST_LIMIT
    val tests = if (testsTruncated) newestTests.drop(1) else newestTests
    val grid = Grid(f.cellM.toDouble())
    // When filtering by signal quality or device, "nothing heard" cells would be misleading; omit track then.
    val trackForCells = if (f.minSnr != null || f.onlyMyDevices || f.preset != null || f.heardGroups != null) emptyList() else track
    val outcomes = meshsurvey.core.abtest.SessionCompare.forTests(store, tests, model.engine.ab.config.ackTimeoutS * 1000L).byTxId()
    // TX outcomes in the squares come from every probe in range (the Probes layer only adds the dots and lines)
    val scopedProbes = store.mapProbes(from ?: 0L, to ?: Long.MAX_VALUE, MAP_PING_LIMIT, scope)
    val allProbes = scopedProbes.items
    val testsForCells = if (f.heardGroups != null || f.protocol == "meshcore") emptyList() else tests
    val cells = Coverage.addProbes(Coverage.aggregate(grid, obs, trackForCells, testsForCells) { outcomes[it.id] }, grid,
        if (f.heardGroups != null) emptyList() else allProbes)
    val split = f.protocol == null && f.heardGroups == null
    val cellsMc = if (!split) emptyMap() else Coverage.addProbes(Coverage.aggregate(grid, obs.filter { it.protocol == "meshcore" }, emptyList(), emptyList()), grid, allProbes, "meshcore")
    val cellsMt = if (!split) emptyMap() else Coverage.addProbes(Coverage.aggregate(grid, obs.filter { it.protocol != "meshcore" }, emptyList(), testsForCells) { outcomes[it.id] }, grid, allProbes, "meshtastic")
    val presets = store.sessions().filter { f.protocol == null || it.protocol == f.protocol }.mapNotNull { it.preset }.distinct()
    val known = store.knownNodes(f.protocol)
    val heard = store.heardGroupCounts(f.protocol)
    val imported = if (f.showImported) meshsurvey.core.external.ImportedLayer.points(store.externalObservations(limit = 5000)) else emptyList()
    val ps = if (f.showPingSenders && f.protocol != "meshcore") store.mapPingSenders(from, to, MAP_PING_LIMIT, receiver = f.receiverNode) else emptyList()
    val probes = if (f.showProbes) allProbes else emptyList()
    val pid = f.predictionId ?: return MapData(grid, cells, obs, track, tests, presets, known, heard, truncated = truncated, pingSenders = ps, testsTruncated = testsTruncated, testOutcomes = outcomes, probes = probes, cellsMc = cellsMc, cellsMt = cellsMt, probesTruncated = scopedProbes.truncated, imported = imported)
    val pred = model.prediction(pid) ?: return MapData(grid, cells, obs, track, tests, presets, known, heard, truncated = truncated, pingSenders = ps, testsTruncated = testsTruncated, testOutcomes = outcomes, probes = probes, cellsMc = cellsMc, cellsMt = cellsMt, probesTruncated = scopedProbes.truncated, imported = imported)
    val target = store.predictions().firstOrNull { it.id == pid }?.target
    val cmp = target?.let { t ->
        val tf = obsFilter(model, f).copy(heardGroups = if (t.startsWith("mc:")) setOf(t) else null, heardIds = if (t.startsWith("mt:")) setOf(t) else null,
            protocol = null, receiverNode = f.receiverNode)
        val tobs = store.observations(tf)
        PredictionCompare.compare(pred, grid, tobs, track.filter { it.radioReady }, f.toleranceDb) to
            (if (meshsurvey.core.toolkit.BuildVariant.fieldEdition)
                meshsurvey.core.map.PredictionCheck.run(pred, grid, tobs, { o -> model.localDay(o.rxMs) }, f.toleranceDb) else null)
    }
    // The MeshCore / Meshtastic split stays when a prediction is loaded (toolkit M1).
    return MapData(grid, cells, obs, track, tests, presets, known, heard, pred, target, cmp?.first, cmp?.second, truncated, ps, testsTruncated, outcomes, probes,
        cellsMc = cellsMc, cellsMt = cellsMt, probesTruncated = scopedProbes.truncated, imported = imported)
}

@Composable
private fun FilterBar(model: UiModel, presets: List<String>, onPrediction: () -> Unit, onPickNodes: () -> Unit) {
    val f = model.mapFilter
    fun set(n: MapFilter) { model.mapFilter = n }
    var filters by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) {
            Menu("Colour: " + styleLabel(f), styleChoices(f).map { (label, n) -> label to { set(n) } })
        }
        if (!meshsurvey.core.toolkit.BuildVariant.fieldEdition || styleUsesMetric(f)) {
            FilterChip(f.metric == Metric.SNR, { set(f.copy(metric = Metric.SNR)) }, { Text("SNR") })
            FilterChip(f.metric == Metric.RSSI, { set(f.copy(metric = Metric.RSSI)) }, { Text("RSSI") })
        }
        CheckMenu("Layers", layerItems(model))
        Menu("Map: " + (model.tiles.baseMap?.label ?: "custom"), BaseMap.entries.map { b -> b.label to { model.useBaseMap(b) } })
        val active = activeFilters(f)
        OutlinedButton(onClick = { filters = true }) { Text("Filters" + if (active > 0) " ($active)" else "", fontSize = 13.sp) }
        OutlinedButton(onClick = onPickNodes) { Text(f.heardGroups?.let { "Nodes: ${it.size}" } ?: "Nodes: all", fontSize = 13.sp) }
        OutlinedButton(onClick = onPrediction) { Text(if (f.predictionId != null) "Prediction ✓" else "Prediction…", fontSize = 13.sp) }
        Menu("Cell ${f.cellM} m", listOf(37, 100, 250, 500, 1000, 2000).map { (if (it == 37) "37 m (⅓ acre)" else "$it m") to { set(f.copy(cellM = it)) } })
    }
    if (filters) AlertDialog(onDismissRequest = { filters = false },
        confirmButton = { TextButton(onClick = { filters = false }) { Text("Done") } },
        dismissButton = { TextButton(onClick = { set(f.withFiltersCleared()) }) { Text("Reset filters") } },
        title = { Text("Map filters") },
        text = { FilterControls(model, presets) })
}


/** Shown under a satellite choice: where the photos cover and what they need. */
internal const val BASE_MAP_NOTE = "Satellite: USGS aerial photos, about 1 m detail across the lower 48 US states (California included), " +
    "coarser elsewhere. Needs a data signal; viewed areas are kept for offline use. Closest zoom is enlarged."

/** The map's layer switches (desktop Layers menu, phone Layers sheet). */
private fun layerItems(model: UiModel): List<Triple<String, Boolean, () -> Unit>> {
    val f = model.mapFilter
    fun set(n: MapFilter) { model.mapFilter = n }
    return listOf(
        Triple("Tile colours", f.showGrid) { set(model.mapFilter.copy(showGrid = !model.mapFilter.showGrid)) },
        Triple("Points", f.showPoints) { set(model.mapFilter.copy(showPoints = !model.mapFilter.showPoints)) },
        Triple("Track", f.showTrack) { set(model.mapFilter.copy(showTrack = !model.mapFilter.showTrack)) },
        Triple("Known nodes", f.showKnown) { set(model.mapFilter.copy(showKnown = !model.mapFilter.showKnown)) },
        Triple("Heard from (per node)", f.showHeard) { set(model.mapFilter.copy(showHeard = !model.mapFilter.showHeard)) },
        Triple("Tests", f.showTests) { set(model.mapFilter.copy(showTests = !model.mapFilter.showTests)) },
        Triple("Pings heard (sender squares)", f.showPingSenders) { set(model.mapFilter.copy(showPingSenders = !model.mapFilter.showPingSenders)) },
        Triple("Probes (TX pings, traces)", f.showProbes) { set(model.mapFilter.copy(showProbes = !model.mapFilter.showProbes)) },
        Triple("GPS accuracy", f.showAccuracy) { set(model.mapFilter.copy(showAccuracy = !model.mapFilter.showAccuracy)) },
        Triple("Prediction bands", f.showBands) { set(model.mapFilter.copy(showBands = !model.mapFilter.showBands)) },
        Triple("Community squares", f.showCommunity) { model.setCommunityLayer(!model.mapFilter.showCommunity) },
        Triple("Imported from other networks", f.showImported) { set(model.mapFilter.copy(showImported = !model.mapFilter.showImported)) },
    ) + listOf(Triple("Terrain shading", model.showRelief) { model.updateRelief(!model.showRelief) }) +
        (if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) listOf(Triple("Moving packet paths", model.showPacketPaths) { model.showPacketPaths = !model.showPacketPaths }) else emptyList())
}

/** Number of filters that hide receptions (shown on the Filters button). */
private fun activeFilters(f: MapFilter) = listOfNotNull(f.protocol, f.preset, f.minSnr, f.maxAccuracyM, f.receiverNode, f.onlyMyDevices.takeIf { it },
    f.range.takeIf { it != TimeRange.ALL && f.window == null }).size

/** The map filters (desktop dialog, phone Filters sheet). */
@Composable
private fun FilterControls(model: UiModel, presets: List<String>, matching: Int? = null, onDone: (() -> Unit)? = null) {
    if (Ax.on && LocalUiVariant.current == UiVariant.ANDROID) { AxFilterContent(model, presets, matching, onDone); return }   // Astra frame 13
    fun set(n: MapFilter) { model.mapFilter = n }
            val g = model.mapFilter
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterRow("Protocol") { Menu(when (g.protocol) { "meshtastic" -> "Meshtastic"; "meshcore" -> "MeshCore"; else -> "Both" },
                    listOf("Both" to { set(model.mapFilter.copy(protocol = null, heardGroups = null, preset = null)) },
                        "Meshtastic" to { set(model.mapFilter.copy(protocol = "meshtastic", heardGroups = null, preset = null)) },
                        "MeshCore" to { set(model.mapFilter.copy(protocol = "meshcore", heardGroups = null, preset = null)) })) }
                val w = g.window
                if (w != null) FilterRow("Time") { Text("Replay window ${model.platform.formatDateTime(w.first)} to ${model.platform.formatDateTime(w.last)}; " +
                    "the relative Time control is not used while replaying.", fontSize = 12.sp, color = Pal.muted) }
                else FilterRow("Time") { Menu(g.range.label, TimeRange.entries.map { it.label to { set(model.mapFilter.copy(range = it)) } }) }
                FilterRow("Preset") { Menu(g.preset ?: "All", listOf("All" to { set(model.mapFilter.copy(preset = null)) }) +
                    presets.map { p -> p to { set(model.mapFilter.copy(preset = p)) } }) }
                FilterRow("Signal") { Menu(g.minSnr?.let { "SNR ≥ ${it.toInt()} dB" } ?: "Any",
                    listOf("Any" to { set(model.mapFilter.copy(minSnr = null)) }) + listOf(-10.0, -5.0, 0.0, 5.0).map { v -> "SNR ≥ ${v.toInt()} dB" to { set(model.mapFilter.copy(minSnr = v)) } }) }
                FilterRow("GPS accuracy") { Menu(g.maxAccuracyM?.let { "≤ ${it.toInt()} m" } ?: "Any",
                    listOf("Any" to { set(model.mapFilter.copy(maxAccuracyM = null)) }) + listOf(10.0, 25.0, 50.0).map { v -> "≤ ${v.toInt()} m" to { set(model.mapFilter.copy(maxAccuracyM = v)) } }) }
                val receivers = remember { model.engine.store.sessions().mapNotNull { it.receiverNode }.distinct() }
                if (receivers.size > 1) FilterRow("Receiver") { Menu(g.receiverNode?.let { MeshEnums.nodeId(it) } ?: "All",
                    listOf("All" to { set(model.mapFilter.copy(receiverNode = null)) }) + receivers.map { n -> MeshEnums.nodeId(n) to { set(model.mapFilter.copy(receiverNode = n)) } }) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(g.onlyMyDevices, { set(model.mapFilter.copy(onlyMyDevices = it)) })
                    Text("Only remembered test targets", fontSize = 13.sp)
                }
                Text("Filters that hide receptions also hide \"surveyed, nothing heard\" cells, which would otherwise mislead.", fontSize = 12.sp, color = Pal.muted)
            }
}

@Composable
private fun FilterRow(label: String, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, modifier = Modifier.widthIn(min = 110.dp).padding(end = 8.dp))
        content()
    }
}

/** A dropdown of on/off items that stays open while toggling. */
@Composable
fun CheckMenu(label: String, items: List<Triple<String, Boolean, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text("$label ▾", fontSize = 13.sp) }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            items.forEach { (l, on, toggle) ->
                DropdownMenuItem(text = { Text(l) }, onClick = toggle, leadingIcon = { Checkbox(on, { toggle() }) })
            }
        }
    }
}

@Composable
fun Menu(label: String, items: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text(label, fontSize = 13.sp) }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            items.forEach { (l, a) -> DropdownMenuItem(text = { Text(l) }, onClick = { open = false; a() }) }
        }
    }
}

@Composable
private fun Legend(model: UiModel, f: MapFilter, d: MapData?, modifier: Modifier) {
    Column(modifier.widthIn(max = if (LocalCompact.current) 240.dp else 300.dp).background(Pal.overlay, RoundedCornerShape(6.dp)).padding(6.dp)) {
        if (f.protocol == null && d != null && d.heardCounts.keys.any { it.startsWith("mc:") } && d.heardCounts.keys.any { it.startsWith("mt:") })
            Text("Both protocols shown: coverage only, not a like-for-like comparison", fontSize = 12.sp, color = Pal.warn)
        if (f.showHeard && d != null) {
            Text("Heard directly from", fontSize = 12.sp)
            val groups = (f.heardGroups?.toList() ?: d.heardCounts.keys.toList()).take(8)
            groups.forEach { g -> LegendRow(argb(Heard.color(g)), Heard.label(g, d.known) + " · ${d.heardCounts[g] ?: 0}") }
            if ((f.heardGroups?.size ?: d.heardCounts.size) > 8) Text("…", fontSize = 12.sp)
            // toolkit M1: receptions from a first byte several known nodes share are not tied to one site
            val shared = d.heardCounts.filterKeys { Heard.candidates(it, d.known).size > 1 }.values.sum()
            if (shared > 0) Text("$shared receptions came from IDs several known nodes share, so they aren't counted for any one site.",
                fontSize = 12.sp, color = Pal.muted)
        }
        if (f.showCommunity) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(meshsurvey.core.community.CommunityLayer.blockedNote(model.shareSettings)
                ?: "Community (trusted median SNR; orange outline = more awaiting review) · ${model.communityMapInfo}", fontSize = 12.sp, color = Pal.muted,
                modifier = Modifier.weight(1f, fill = false))
            TextButton(onClick = { model.communityRefresh++ }) { Text("Refresh", fontSize = 12.sp) }
        }
        if (f.showKnown) Text("▲ repeater  ■ other node, at its advertised position (grey = not heard directly yet)", fontSize = 12.sp, color = Pal.muted)
        if (f.showImported) Text("Imported: ◆ APRS heard on air  ◇ APRS internet report  □ LoRaWAN gateway  ● Reticulum announce your radio heard " +
            "(placed on your track). From files you imported; " +
            "never counted as your radio's coverage.", fontSize = 12.sp, color = Pal.muted)
        model.siteFinder?.takeIf { it.sites.isNotEmpty() }?.let { sf ->
            Text("Site ${model.siteFinderPick + 1} of ${sf.sites.size}: what it would reach", fontSize = 12.sp)
            LegendRow(argb(SITE_ADDED), "New area (you don't reach it now)")
            LegendRow(argb(SITE_SHARED), "You already reach it")
            LegendRow(argb(SITE_UNKNOWN), "Checkered: terrain unknown, not counted")
        }
        val revisitSaved = remember(model.revisitCache) { model.revisitList() }
        if (revisitSaved.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Blue rings R1–R${revisitSaved.size}: your saved revisit list", fontSize = 12.sp, modifier = Modifier.weight(1f, fill = false))
            TextButton(onClick = { model.setRevisitList(emptyList()) }) { Text("Clear", fontSize = 12.sp) }
        }
        model.overlap?.let { ov ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Observed overlap, ${ov.result.preset ?: "?"}", fontSize = 12.sp, modifier = Modifier.weight(1f, fill = false))
                TextButton(onClick = { model.overlap = null }) { Text("Hide", fontSize = 12.sp) }
            }
            ov.result.kinds.forEach { k ->
                LegendRow(argb(overlapColor(k)), (if (ov.names.isEmpty()) k.label.replace(" A", " ${ov.nameA} (A)").replace(" B", " ${ov.nameB} (B)") else k.label) + " · ${ov.result.count(k)}")
            }
            if (ov.names.isNotEmpty()) Text(ov.names.mapIndexed { i, n -> "${i + 1} $n" }.joinToString(" · "), fontSize = 11.sp, color = Pal.muted)
        }
        model.distanceBand?.let { db ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Gold ring: ${db.label} (distance band from Signal vs distance)", fontSize = 12.sp, modifier = Modifier.weight(1f, fill = false))
                TextButton(onClick = { model.distanceBand = null }) { Text("Hide", fontSize = 12.sp) }
            }
        }
        if (!f.showGrid) return@Column
        if (d?.cmp != null && f.compare) {
            Text("Measured vs predicted (cells)", fontSize = 12.sp)
            PredictionCompare.CellClass.entries.forEach { LegendRow(argb(PredictionCompare.color(it)), it.label) }
            Text("Outlined: SNR below −5 dB, RSSI reads high there", fontSize = 12.sp, color = Pal.muted)
            return@Column
        }
        if (f.style != MapStyle.SIGNAL) {
            Text("${f.style.label}: ${f.style.question}", fontSize = 12.sp)
            MapStyles.bands(f.style).forEach { LegendRow(argb(it.color), it.label) }
        } else {
        model.signalPalette // the legend follows the signal colours
        val entries = if (f.metric == Metric.SNR)
            listOf(5.0 to "≥ 5 dB", 0.0 to "≥ 0", -7.0 to "≥ −7", -12.0 to "≥ −12", -99.0 to "< −12").map { argb(Scales.snr(it.first)) to it.second }
        else listOf(-80 to "≥ −90 dBm", -100 to "≥ −105", -110 to "≥ −115", -120 to "≥ −122", -130 to "< −122").map { argb(Scales.rssi(it.first)) to it.second }
        Text("Best ${f.metric.name} in cell (measured)", fontSize = 12.sp)
        entries.forEach { (c, l) -> LegendRow(c, l) }
        }
        LegendRow(argb(Scales.NOTHING_HEARD), "Surveyed, nothing heard")
        LegendRow(argb(Scales.TEST_OK), "Test reached B (B's own ACK / NAK / log)")
        LegendRow(argb(Scales.SEND_ANSWERED), "A node answered a discovery or trace")
        LegendRow(argb(Scales.SEND_REPEATED), "Your send was repeated nearby (echo), delivery unknown")
        LegendRow(argb(Scales.TEST_NOT_RECEIVED), "Test not received (B was logging)")
        LegendRow(argb(Scales.TEST_NO_ACK), "No ACK after retries (delivery unknown)")
        Text("Corner marks: what your sends got there", fontSize = 12.sp)
        LegendRow(TX_TWO_WAY, "top-left: a named node answered or ACKed")
        LegendRow(argb(Scales.SEND_REPEATED), "bottom-left: repeated nearby, delivery unknown")
        LegendRow(argb(Scales.TEST_NO_ACK), "top-right: nothing came back (not proof of a dead zone)")
        LegendRow(argb(Scales.TEST_NOT_RECEIVED), "bottom-right: not received at B, or the send failed")
        if (f.protocol == null) Text("Split squares: MeshCore top-left half, Meshtastic bottom-right half", fontSize = 12.sp, color = Pal.muted)
        Text("No colour = no data collected", fontSize = 12.sp, color = Pal.muted)
    }
}

@Composable
internal fun LegendRow(c: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.padding(end = 4.dp).background(c, RoundedCornerShape(2.dp)).padding(6.dp))
        Text(label, fontSize = 12.sp)
    }
}

@Composable
private fun CellDialog(model: UiModel, grid: Grid, key: Long, f: MapFilter, data: MapData?, cmp: PredictionCompare.Cell?, onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text(cellTitle(grid, key, f)) },
        text = { CellDetails(model, grid, key, f, data, cmp, 420.dp) })
}

/**
 * Phone toolkit (M2): the tapped square in a three-position sheet. 0 = one-line summary that leaves the map usable,
 * 1 = half height with the figures, 2 = nearly full with the receptions list. Back steps down one level, then closes.
 */
@Composable
private fun CellSheet(model: UiModel, grid: Grid, key: Long, f: MapFilter, data: MapData?, level: Int,
                      mapHeight: androidx.compose.ui.unit.Dp, setLevel: (Int) -> Unit, onClose: () -> Unit, modifier: Modifier, side: Boolean = false) {
    // A side panel (landscape) has no levels: Back closes it.
    PlatformBackHandler(enabled = true) { if (level > 0 && !side) setLevel(level - 1) else onClose() }
    val cell = data?.cells?.get(key)
    // the phone's square summary (Astra pack 14) needs a little over half the map; the map stays visible above it
    val phoneSummary = !side && level < 2 && LocalUiVariant.current == UiVariant.ANDROID
    val maxH = if (phoneSummary) mapHeight * 0.62f else when (level) { 0 -> mapHeight * 0.3f; 1 -> mapHeight * 0.5f; else -> mapHeight * 0.92f }
    val axSheet = phoneSummary && Ax.on
    androidx.compose.material3.Surface(if (side) modifier else modifier.fillMaxWidth().heightIn(max = maxH),
        shape = if (side) RoundedCornerShape(12.dp) else RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = if (axSheet) Ax.tk.canvas else androidx.compose.material3.MaterialTheme.colorScheme.surface,
        border = if (axSheet) androidx.compose.foundation.BorderStroke(Ax.tk.outlineWidth.dp, Ax.tk.stroke) else null,
        tonalElevation = 3.dp, shadowElevation = 8.dp) {
        if (phoneSummary && Ax.on) {
            // Astra frame 11 (and 14 for a cell with no reception), AstraMap.kt
            val obs = remember(key, data) { data?.let { Coverage.cellObservations(it.obs, grid, key) } ?: emptyList() }
            AxCellPanel(model, grid, key, f.cellM, cell, obs, data?.cmp?.cells?.get(key), f.toleranceDb, onPackets = { setLevel(2) }, onClose = onClose)
        } else if (phoneSummary) {
            PhoneSquareSummary(model, grid, key, f, data, cell, onPackets = { setLevel(2) }, onClose = onClose)
        } else Column(Modifier.padding(horizontal = Dimens.gutter, vertical = 6.dp)) {
            // handle: tap to step up a level (wraps back to the summary)
            if (!side) Box(Modifier.fillMaxWidth().heightIn(min = 20.dp).clickable { setLevel((level + 1) % 3) }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(40.dp, 4.dp).background(Pal.muted, RoundedCornerShape(2.dp)))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(cellTitle(grid, key, f), style = androidx.compose.material3.MaterialTheme.typography.titleSmall)
                    Text(cell?.let { c ->
                        listOfNotNull("${c.observations} heard (${c.direct} direct)",
                            c.snrs.maxOrNull()?.let { "best SNR ${fmt(it, 1)} dB" },
                            c.newestMs?.let { "newest ${model.platform.formatDateTime(it).substring(5, 16)}" }).joinToString(" · ")
                    } ?: "Nothing heard here in this view", fontSize = 13.sp, color = Pal.muted)
                }
                if (!side) TextButton(onClick = { setLevel(if (level < 2) level + 1 else 1) }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                    Text(if (level < 2) "More" else "Less") }
                TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Close") }
            }
            if (level > 0) Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                CellDetails(model, grid, key, f, data, data?.cmp?.cells?.get(key), if (side) 400.dp else if (level == 1) 160.dp else 600.dp)
            }
        }
    }
}

private fun cellTitle(grid: Grid, key: Long, f: MapFilter): String =
    grid.bounds(key).let { b -> "Cell ${f.cellM} m · ${fmt(b.centerLat, 5)}, ${fmt(b.centerLon, 5)}" }

/** A square's figures and receptions: the same content in the phone dialog and the Windows inspector (toolkit M2). */
@Composable
private fun CellDetails(model: UiModel, grid: Grid, key: Long, f: MapFilter, data: MapData?, cmp: PredictionCompare.Cell?,
                        listMax: androidx.compose.ui.unit.Dp) {
    val engine = model.engine
    val names = remember { engine.store.nodeNames() }
    val known = remember { engine.store.knownNodes() }
    // Review GUI-05: the figures are the map's own cell (same filters, time range, receiver, track and test rules), and the list is
    // drawn from the receptions the map loaded, so this dialog cannot count differently from the colour the cell has on the map.
    val cell = data?.cells?.get(key)
    val obs = remember(key, data) { data?.let { Coverage.cellObservations(it.obs, grid, key) } ?: emptyList() }
            Column {
                if (data?.truncated == true) Text("The map loaded only the newest $MAP_OBS_LIMIT receptions in this range, so older ones are not counted here either.", fontSize = 12.sp, color = Pal.muted)
                if (cmp != null) {
                    Text("Prediction: ${cmp.cls.label}", color = argb(PredictionCompare.color(cmp.cls)), fontSize = 13.sp)
                    Text("Predicted ${cmp.predLo?.let { lo -> "${lo.toInt()}" + (cmp.predHi?.let { " to ${it.toInt()}" } ?: " or more") + " dBm" } ?: "nothing (below the planner's floor)"}" +
                        " · " + (cmp.medianRssi?.let { "measured median ${fmt(it, 0)} dBm from ${cmp.receptions} direct receptions" } ?: cmp.missingRssiDetail()) +
                        (cmp.residualDb?.let { " · difference ${if (it > 0) "+" else ""}${fmt(it, 1)} dB" } ?: "") +
                        (if (cmp.trackPoints > 0) " · ${cmp.trackPoints} track points while logging" else ""), fontSize = 12.sp)
                    if (cmp.nearNoise) Text("Median SNR ${fmt(cmp.medianSnr!!, 1)} dB: near the noise floor, RSSI reads higher than the signal.", fontSize = 12.sp, color = Pal.warn)
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                }
                if (obs.isNotEmpty()) TextButton(onClick = {
                    val first = obs.minOf { it.rxMs }; val last = obs.maxOf { it.rxMs }
                    model.review.enter(first - 15 * 60_000L, last + 15 * 60_000L, first)
                }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Follow these minutes on the timeline") }
                if (cell != null) {
                    Text("${cell.observations} receptions · ${cell.direct} heard straight from the sender (0 hops)")
                    Text("SNR best ${cell.bestSnr?.let { fmt(it, 1) } ?: "–"} / median ${cell.medianSnr?.let { fmt(it, 1) } ?: "–"} dB · " +
                        "RSSI best ${cell.bestRssi ?: "–"} / median ${cell.medianRssi?.let { fmt(it, 0) } ?: "–"} dBm")
                    Text("Track points while radio connected: ${cell.trackReady} · tests: ${cell.testsSent} sent, ${cell.testsReachedB} reached B, " +
                        "${cell.testsNotReceived} not received (B logging), ${cell.testsNoAck} no ACK, ${cell.testsUnknown} unknown")
                    Text("GPS accuracy ${cell.bestAccuracyM?.let { fmt(it, 0) } ?: "?"}–${cell.worstAccuracyM?.let { fmt(it, 0) } ?: "?"} m", fontSize = 12.sp)
                }
                cell?.let { c -> if (c.txTotal > 0) {
                    Text("Sends here: ${c.txTotal}", fontWeight = FontWeight.Bold)
                    Text(listOf(c.txDelivered to "reached B (B's own ACK or log)", c.txAnswered to "answered (discovery / trace reply)",
                        c.txRepeated to "repeated nearby, delivery unknown", c.txNoReply to "nothing came back",
                        c.txNotReceived to "not received at B (B was logging)", c.txSendError to "send failed")
                        .filter { it.first > 0 }.joinToString(" · ") { "${it.first} ${it.second}" }, fontSize = 13.sp)
                } }
                val cellProbes = remember(key, data) { data?.probes?.filter { p -> p.lat != null && p.lon != null && grid.key(p.lat!!, p.lon!!) == key } ?: emptyList() }
                if (cellProbes.isNotEmpty()) {
                    val top = remember(cellProbes) { meshsurvey.core.probe.ProbeMatch.strongest(cellProbes) }
                    Text("Probes here: ${cellProbes.size} sent, ${cellProbes.count { it.outcome == meshsurvey.core.probe.ProbeOutcome.HEARD }} heard", fontWeight = FontWeight.Bold)
                    if (top.isNotEmpty()) Text("Strongest repeaters:", fontSize = 13.sp)
                    top.forEachIndexed { i, h ->
                        Text("${i + 1}. ${Heard.label(Heard.group(h.id), known)}" + (h.snr?.let { " · SNR ${fmt(it, 1)} dB" } ?: "") +
                            (h.remoteSnr?.let { " · they heard us ${fmt(it, 1)} dB" } ?: ""), fontSize = 13.sp)
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                }
                Text("Relay byte = last byte of the relaying node's number (Meshtastic) or of the last repeater's key (MeshCore); " +
                    "it alone does not identify a node.",
                    fontSize = 12.sp, color = Pal.muted)
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                LazyColumn(Modifier.heightIn(max = listMax)) {
                    items(obs) { o ->
                        Column(Modifier.padding(vertical = 3.dp)) {
                            Text("${model.platform.formatDateTime(o.rxMs)}  ${o.type}  ${o.status}", fontSize = 12.sp)
                            Text("from ${names[o.fromNode]?.label ?: MeshEnums.nodeId(o.fromNode)} · RSSI ${o.rssi ?: "?"} · SNR ${o.snr?.let { fmt(it, 2) } ?: "?"} · " +
                                "hops ${o.hopsAway ?: "?"} (${o.hopLimit ?: "?"}/${o.hopStart ?: "?"}) · relay ${o.relayByte?.let { "0x" + it.toString(16).padStart(2, '0') } ?: "?"}" +
                                    (if (o.protocol == "meshcore") " · MeshCore" else "") + (o.heardId?.let { " · heard from ${Heard.label(Heard.group(it), known)}" } ?: ""),
                                fontSize = 12.sp, fontFamily = MonoFamily)
                            val conf = ConfidenceRules.classify(o)
                            Text(conf.cls.label + (if (conf.reasons.isEmpty()) "" else ": " + conf.reasons.joinToString("; ")), fontSize = 12.sp,
                                color = when (conf.cls) { ConfidenceClass.VALID -> Pal.ok; ConfidenceClass.LIMITED -> Pal.warn; else -> Pal.bad })
                            Text("id ${o.packetId.toString(16)} · position ${o.fixSource?.lowercase() ?: "none"} ±${o.accuracyM?.let { fmt(it, 0) } ?: "?"} m, " +
                                "age ${(o.positionAgeMs ?: o.fixAgeMs)?.let { a -> if (a >= 120_000) "${a / 60_000} min" else "${a / 1000} s" } ?: "?"} · ${o.preset ?: "preset ?"} · " +
                                "${o.frequencyMhz?.let { fmt(it, 3) + " MHz " + (if (o.frequencySource == "CALCULATED") "calc." else "cfg.") } ?: "freq ?"} · ${o.source}" +
                                (o.originDevice?.let { " · imported from $it" } ?: "") + (o.summary?.let { " · $it" } ?: ""), fontSize = 12.sp, color = Pal.muted)
                        }
                    }
                }
            }
}

/** Label for a transmitter key: "mt:!xxxxxxxx" (Meshtastic node) or "mc:xx" (MeshCore key-prefix group). */
fun transmitterLabel(model: UiModel, t: String, known: List<KnownNode>): String =
    if (t.startsWith("mt:!")) {
        val num = t.removePrefix("mt:!").toLongOrNull(16)
        val nm = num?.let { model.engine.store.nodeNames()[it]?.label }
        if (nm != null) "$nm (${t.removePrefix("mt:")})" else t.removePrefix("mt:")
    } else Heard.label(t, known) + " · MeshCore"

/** Summary of the active prediction and, once a transmitter is chosen, the measured-vs-predicted comparison. */
@Composable
private fun PredictionCard(model: UiModel, d: MapData, modifier: Modifier) {
    val f = model.mapFilter
    val compact = LocalCompact.current
    var open by remember(compact) { mutableStateOf(!compact) }
    Column(modifier.widthIn(max = 420.dp).heightIn(max = if (compact) 360.dp else 520.dp).background(Pal.overlay, RoundedCornerShape(6.dp))
        .verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Prediction: ${d.pred!!.name}", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f, fill = false))
            TextButton(onClick = { open = !open }) { Text(if (open) "Hide" else "Show") }
        }
        if (!open) {
            d.cmp?.let { c -> Text("Heard in ${c.heardCells} cells · ${c.agrees} agree, ${c.stronger} stronger, ${c.weaker} weaker" +
                (c.medianResidualDb?.let { r -> " · median ${if (r > 0) "+" else ""}${fmt(r, 1)} dB" } ?: "") +
                (if (c.heardNoRssiCells > 0) " · ${c.heardNoRssiCells} more heard without RSSI" else ""), fontSize = 12.sp) }
            return@Column
        }
        PredictionDetails(model, d)
    }
}

/** The prediction's bands, transmitter, comparison switches and result lines (desktop card and phone sheet). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PredictionDetails(model: UiModel, d: MapData) {
    val f = model.mapFilter
    Column {
        val p = d.pred ?: return@Column
        Text("Bands ${p.levels.firstOrNull()?.toInt()} to ${p.levels.lastOrNull()?.toInt()} dBm, ${fmt(p.stepDb, 1)} dB apart · predicted received signal for one transmitter",
            fontSize = 12.sp, color = Pal.muted)
        val t = d.predTarget
        if (t == null) { Text("Choose which transmitter this prediction is for (Prediction… button) to compare it with your measurements.", fontSize = 12.sp); return@Column }
        Text("Transmitter: ${transmitterLabel(model, t, d.known)}", fontSize = 12.sp)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilterChip(f.compare, { model.mapFilter = f.copy(compare = !f.compare) }, { Text("Colour tiles by comparison", fontSize = 12.sp) })
            FilterChip(f.showBands, { model.mapFilter = f.copy(showBands = !f.showBands) }, { Text("Bands", fontSize = 12.sp) })
            d.check?.let { rep ->
                var open by remember { mutableStateOf(false) }
                LaunchedEffect(model.openPredCheck) { if (model.openPredCheck) { open = true; model.openPredCheck = false } }
                FilterChip(false, { open = true }, { Text("How far off is it?", fontSize = 12.sp) })
                FilterChip(model.predSwipe, { model.predSwipe = !model.predSwipe }, { Text("Side by side", fontSize = 12.sp) })
                if (open) PredictionCheckDialog(rep, d.pred?.name ?: "prediction") { open = false }
            }
        }
        d.cmp?.lines()?.forEach { Text("• $it", fontSize = 12.sp) }
        Text("RSSI measured by your radio vs the planner's predicted received signal. The planner's settings (antenna heights, gains, " +
            "cable loss, clutter) and your receiver's antenna both shift the result.", fontSize = 12.sp, color = Pal.muted)
    }
}

/** Import, choose and configure coverage predictions. */
@Composable
private fun PredictionDialog(model: UiModel, onClose: () -> Unit) {
    if (Ax.on && LocalUiVariant.current == UiVariant.ANDROID) { AxPredictionDialog(model, onClose); return }   // Astra frame 15
    val store = model.engine.store
    var list by remember { mutableStateOf(store.predictions()) }
    var msg by remember { mutableStateOf<String?>(null) }
    val f = model.mapFilter
    val transmitters = remember { store.directTransmitters() }
    val known = remember { store.knownNodes() }
    var onDevice by remember { mutableStateOf(model.openDevicePrediction) }
    LaunchedEffect(Unit) { model.openDevicePrediction = false }
    // one dialog at a time: Predictions steps aside while the on-device dialog is open, and comes back when it closes
    if (onDevice) { DevicePredictionDialog(model, onDone = { m -> msg = m; list = store.predictions(); onDevice = false }) { onDevice = false }; return }
    AlertDialog(onDismissRequest = onClose, confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text("Coverage predictions") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (model.platform.terrain != null) {
                    Button(onClick = { onDevice = true }) { Text("Predict on this device…") }
                    Text("Computes a prediction here from terrain tiles (download them once, or import USGS files). No Site Planner needed.",
                        fontSize = 12.sp, color = Pal.muted)
                    HorizontalDivider()
                }
                Text("Import a prediction from the Meshtastic Site Planner (site.meshtastic.org): run your site, then Export → GeoJSON. " +
                    "PNG and KML exports hold colours only and cannot be compared.", fontSize = 12.sp)
                val uri = androidx.compose.ui.platform.LocalUriHandler.current
                OutlinedButton(onClick = { try { uri.openUri("https://site.meshtastic.org/") } catch (e: Exception) { msg = "Could not open the browser: ${e.message}" } }) {
                    Text("Open Site Planner (site.meshtastic.org)")
                }
                Button(onClick = {
                    model.platform.openText { text ->
                        if (text == null) return@openText
                        val (p, err) = PredictionMap.parse(text, "prediction")
                        if (p == null) { msg = err; return@openText }
                        val id = store.insertPrediction(p.name, null, text, model.engine.clock.wallMs())
                        list = store.predictions()
                        model.mapFilter = model.mapFilter.copy(predictionId = id)
                        msg = "Imported \"${p.name}\" (${p.bands.size} bands). Now choose its transmitter below."
                    }
                }) { Text("Import GeoJSON…") }
                msg?.let { Text(it, fontSize = 12.sp, color = Pal.warn) }
                HorizontalDivider()
                if (list.isEmpty()) Text("No predictions yet.", fontSize = 12.sp)
                list.forEach { sp ->
                    val active = model.mapFilter.predictionId == sp.id
                    Column(Modifier.fillMaxWidth().background(if (active) Pal.highlight else Color.Transparent, RoundedCornerShape(4.dp)).padding(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(sp.name + " · " + model.platform.formatDateTime(sp.importedMs), fontSize = 13.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = { model.mapFilter = model.mapFilter.copy(predictionId = if (active) null else sp.id) }) { Text(if (active) "Hide" else "Show") }
                            TextButton(onClick = {
                                store.deletePrediction(sp.id); model.forgetPrediction(sp.id); list = store.predictions()
                                if (active) model.mapFilter = model.mapFilter.copy(predictionId = null)
                            }) { Text("Delete") }
                        }
                        val suggestions = transmitters.keys.sortedByDescending { k -> transmitterLabel(model, k, known).contains(sp.name, ignoreCase = true) }
                        Menu("Transmitter: " + (sp.target?.let { transmitterLabel(model, it, known) } ?: "choose…"),
                            suggestions.map { k -> "${transmitterLabel(model, k, known)} · ${transmitters[k]} direct receptions" to {
                                store.setPredictionTarget(sp.id, k); list = store.predictions()
                                model.mapFilter = model.mapFilter.copy(predictionId = sp.id)
                            } })
                    }
                }
                if (transmitters.isEmpty()) Text("No transmitter heard directly yet: comparisons use only receptions heard straight from the " +
                    "predicted node (zero hops), because relayed copies say nothing about its own signal.", fontSize = 12.sp, color = Pal.muted)
                HorizontalDivider()
                Menu("Tolerance ±${f.toleranceDb.toInt()} dB", listOf(3.0, 6.0, 10.0).map { v -> "±${v.toInt()} dB" to { model.mapFilter = model.mapFilter.copy(toleranceDb = v) } })
                Text("Measured RSSI inside the predicted range ± tolerance counts as agreeing. Use a small cell size (100–250 m).", fontSize = 12.sp, color = Pal.muted)
            }
        })
}

/** Choose which heard-from nodes the map shows (tiles, points, "Heard from" and "Known nodes" layers). */
@Composable
private fun NodePicker(model: UiModel, d: MapData, onClose: () -> Unit) {
    val f = model.mapFilter
    var chosen by remember { mutableStateOf(f.heardGroups ?: d.heardCounts.keys) }
    AlertDialog(onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = {
            model.mapFilter = f.copy(heardGroups = if (chosen.containsAll(d.heardCounts.keys)) null else chosen); onClose()
        }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
        title = { Text("Nodes heard directly") },
        text = {
            Column {
                Text("Receptions are grouped by the short ID the packet carries (MeshCore: first key byte; Meshtastic relays: last node-number " +
                    "byte). Two nodes can share an ID; those are shown as \"possibly\".", fontSize = 12.sp, color = Pal.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { chosen = d.heardCounts.keys }) { Text("All") }
                    TextButton(onClick = { chosen = emptySet() }) { Text("None") }
                }
                if (d.heardCounts.isEmpty()) Text("Nothing heard yet with an identifiable sender.")
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(d.heardCounts.entries.toList()) { (g, n) ->
                        Row(Modifier.fillMaxWidth().clickable { chosen = if (g in chosen) chosen - g else chosen + g },
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(g in chosen, { chosen = if (g in chosen) chosen - g else chosen + g })
                            Box(Modifier.padding(end = 6.dp).background(argb(Heard.color(g)), RoundedCornerShape(2.dp)).padding(6.dp))
                            Text("${Heard.label(g, d.known)} · $n", fontSize = 13.sp)
                        }
                    }
                }
            }
        })
}

fun fmt(v: Double, decimals: Int): String {
    var m = 1.0; repeat(decimals) { m *= 10 }
    val r = kotlin.math.round(v * m) / m
    val s = r.toString()
    if (decimals == 0) return r.toLong().toString()
    val dot = s.indexOf('.')
    return if (dot < 0) s + "." + "0".repeat(decimals) else s.padEnd(dot + 1 + decimals, '0').take(dot + 1 + decimals)
}


/** The map tab has no top bar: radio and position state as one small pill; tap it for Setup. */
/** Radio activity and GPS in one pill: listening, sending, connection lost; GPS accuracy, stale, waiting, denied or off. Tap: Radios. */
@Composable
private fun MapStatusPill(model: UiModel, modifier: Modifier = Modifier) {
    val sv = stationView(model)
    val phone = LocalUiVariant.current == UiVariant.ANDROID
    val text = sv.label + " · " + gpsShort(model)
    if (Field.on) {
        // a lit status lamp on a dark plate, in the activity's colour
        val c = activityColor(sv.activity)
        Row(modifier.widthIn(max = if (phone) 320.dp else 260.dp).background(Color.Black.copy(alpha = 0.72f)).border(1.dp, c.copy(alpha = 0.8f))
            .clickable { model.tabRequest = Tab.SETUP }.padding(horizontal = 10.dp, vertical = if (phone) 8.dp else 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Led(c, 8.dp)
            Text(text.uppercase(), fontFamily = MonoFamily, fontSize = if (phone) 12.sp else 11.sp, letterSpacing = 0.6.sp, color = Color.White,
                maxLines = if (phone) 2 else 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        return
    }
    Text(text, color = Color.White, fontSize = if (phone) 13.sp else 11.sp, maxLines = if (phone) 2 else 1,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        modifier = modifier.widthIn(max = if (phone) 300.dp else 220.dp).background(activityColor(sv.activity), RoundedCornerShape(10.dp))
            .clickable { model.tabRequest = Tab.SETUP }.padding(horizontal = if (phone) 12.dp else 8.dp, vertical = if (phone) 8.dp else 4.dp))
}

/** One line about the comparison with measurements ("1 cell · +7.0 dB"), or null before a transmitter is chosen. */
private fun predSummary(d: MapData): String? = d.cmp?.let { c ->
    "${c.heardCells} cell${if (c.heardCells == 1) "" else "s"}" + (c.medianResidualDb?.let { r -> " · ${if (r > 0) "+" else ""}${fmt(r, 1)} dB" } ?: "")
}

/**
 * Phone: the map's top row, kept to one line. Layers and Filters as icons, the prediction as a chip carrying its own summary
 * (tap: details), the status dot (tap: the full status line), Settings.
 */
@Composable
private fun PhoneTopBar(model: UiModel, d: MapData?, open: String?, modifier: Modifier, onSheet: (String) -> Unit, onPrediction: () -> Unit) {
    val f = model.mapFilter
    var status by remember { mutableStateOf(false) }
    LaunchedEffect(status) { if (status) { delay(6_000); status = false } }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
      androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Phone redesign (Astra pack 14): Layers and Filters as worded keys when the phone is wide enough (icons below 380 dp)
        val worded = maxWidth >= 380.dp && d?.pred == null
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (worded) {
                MapLabelKey(MapIcon.LAYERS, "Layers", "Layers", on = open == "layers", modifier = Modifier.weight(1f)) { onSheet("layers") }
                MapLabelKey(MapIcon.FILTER, "Filters", "Filters", on = open == "filters", badge = activeFilters(f), modifier = Modifier.weight(1f)) { onSheet("filters") }
            } else {
                MapIconButton(MapIcon.LAYERS, "Layers", on = open == "layers") { onSheet("layers") }
                MapIconButton(MapIcon.FILTER, "Filters", on = open == "filters", badge = activeFilters(f)) { onSheet("filters") }
            }
            val pred = d?.pred
            val cs = androidx.compose.material3.MaterialTheme.colorScheme
            // Phone redesign: with no prediction there is no chip (Layers has "Add a prediction"), so the row stays light.
            if (pred == null) { if (!worded) Spacer(Modifier.weight(1f)) }
            else Column(Modifier.weight(1f).heightIn(min = Dimens.touch)
                .then(if (Field.on) Modifier.background(if (open == "prediction") cs.primary.copy(alpha = 0.9f) else Color.Black.copy(alpha = 0.66f), CutCornerShape(topStart = 8.dp))
                    .border(1.dp, cs.primary.copy(alpha = if (open == "prediction") 1f else 0.35f), CutCornerShape(topStart = 8.dp))
                    else Modifier.background(if (open == "prediction") cs.primary else cs.secondaryContainer.copy(alpha = 0.92f), RoundedCornerShape(24.dp)))
                .clickable { if (pred != null) onSheet("prediction") else onPrediction() }.padding(horizontal = 14.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.Center) {
                val fg = if (open == "prediction") cs.onPrimary else if (Field.on) cs.primary else cs.onSecondaryContainer
                Text(pred.name, color = fg, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(d.let(::predSummary) ?: "choose its transmitter", color = fg.copy(alpha = 0.8f), fontSize = 12.sp, maxLines = 1)
            }
            StatusDot(model) { status = !status }
            MapIconButton(MapIcon.GEAR, "Settings") { model.settingsOpen = true }
        }
      }
        // Phone redesign: the status line shows only what needs attention (a warning or alert); tap the dot for all of it.
        if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) { FieldTopLineRow(model, alertsOnly = !status); FilterChipRow(model) }
        else if (status) MapStatusPill(model)
    }
}

/**
 * Field Edition (toolkit pre-alpha): the map's always-visible status line, in words with a matching colour. Tap: Radios.
 * See [meshsurvey.core.toolkit.FieldTopLine] for what each part means.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun FieldTopLineRow(model: UiModel, modifier: Modifier = Modifier, alertsOnly: Boolean = false) {
    val sv = stationView(model)
    val all by model.station.receivers.collectAsState()
    val expTx by model.station.shared.experimentalTx.collectAsState()
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    val fix by model.engine.fix.collectAsState()
    val g = gpsState(fix, model.engine)
    val gpsOk = g == meshsurvey.core.status.StatusText.Gps.FRESH || g == meshsurvey.core.status.StatusText.Gps.FIXED
    val live = all.filter { it.connectionWanted.collectAsState().value && !model.station.isSimulated(it) }
    val f = model.mapFilter
    val view = f.receiverNode?.let { n -> all.firstOrNull { it.radio.info.myNodeNum == n }?.radioLabel() ?: "radio !${n.toString(16)}" }
    val listening = sv.radios.any { it.kind == meshsurvey.core.status.StatusText.RadioView.Kind.READY }
    val input = meshsurvey.core.toolkit.FieldTopLine.Input(
        viewRadio = view, liveRadios = live.size, protocol = f.protocol, gps = gpsTiny(fix, model.engine), gpsUsable = gpsOk,
        logging = listening && gpsOk,
        tx = when { sv.sending -> meshsurvey.core.toolkit.FieldTopLine.Tx.SENDING; expTx && !rxOnly -> meshsurvey.core.toolkit.FieldTopLine.Tx.ARMED
            else -> meshsurvey.core.toolkit.FieldTopLine.Tx.RX_ONLY },
        sendingOn = sv.sendingOn.map { it.radioLabel() })
    val all0 = meshsurvey.core.toolkit.FieldTopLine.parts(input)
    val parts = if (!alertsOnly) all0 else all0.filter {
        it.tone == meshsurvey.core.toolkit.FieldTopLine.Tone.WARN || it.tone == meshsurvey.core.toolkit.FieldTopLine.Tone.ALERT }
    if (parts.isEmpty()) return
    androidx.compose.foundation.layout.FlowRow(modifier.background(Pal.overlay, RoundedCornerShape(4.dp))
        .clickable(onClickLabel = "Open Radios") { model.tabRequest = Tab.SETUP }
        .semantics(mergeDescendants = true) { contentDescription = meshsurvey.core.toolkit.FieldTopLine.text(input) }
        .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        parts.forEach { p ->
            val c = when (p.tone) {
                meshsurvey.core.toolkit.FieldTopLine.Tone.NORMAL -> Pal.onOverlay
                meshsurvey.core.toolkit.FieldTopLine.Tone.GOOD -> Pal.ok
                meshsurvey.core.toolkit.FieldTopLine.Tone.WARN -> Pal.warn
                meshsurvey.core.toolkit.FieldTopLine.Tone.ALERT -> Pal.bad
            }
            val mark = when (p.tone) { meshsurvey.core.toolkit.FieldTopLine.Tone.ALERT -> "■ "; meshsurvey.core.toolkit.FieldTopLine.Tone.WARN -> "▲ "; else -> "" }
            Text(mark + p.text, color = c, fontSize = 12.sp, maxLines = 1,
                fontWeight = if (p.tone == meshsurvey.core.toolkit.FieldTopLine.Tone.ALERT) FontWeight.Bold else FontWeight.Normal)
        }
    }
}

/**
 * The radio activity as a dot (green listening, amber connecting or sending, red lost, grey no radio) with the GPS accuracy
 * next to it; a red ring while this app may transmit (experimental transmit on, RX-only off).
 */
@Composable
private fun StatusDot(model: UiModel, onClick: () -> Unit) {
    val sv = stationView(model)
    val expTx by model.station.shared.experimentalTx.collectAsState()
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    val fix by model.engine.fix.collectAsState()
    val txAllowed = expTx && !rxOnly
    // one line (phone redesign, Astra pack 14): the activity dot, then the GPS accuracy; tap for the full status line
    Row(Modifier.heightIn(min = Dimens.touch).background(Pal.overlay, RoundedCornerShape(24.dp)).clickable(onClickLabel = "Show the full status", onClick = onClick)
        .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(16.dp).then(if (txAllowed) Modifier.border(2.dp, ChipColors.bad, CircleShape) else Modifier).padding(3.dp)
            .background(activityColor(sv.activity), CircleShape))
        // fresh shows accuracy, a typed-in position says fixed, an old fix says how old (it is no longer logged)
        val g = gpsState(fix, model.engine)
        Text(gpsTiny(fix, model.engine).let { t -> if (t == "GPS" || t.contains("GPS")) t else "GPS $t" }, fontSize = 13.sp, maxLines = 1, fontFamily = if (Field.on) MonoFamily else null,
            color = if (g == meshsurvey.core.status.StatusText.Gps.STALE) Color(0xFFFFB74D) else Pal.onOverlay)
    }
}

/** Phone sheet over the map: title, an optional action, Done; the content scrolls. Back closes it. */
@Composable
private fun MapSheet(title: String, onClose: () -> Unit, modifier: Modifier, action: Pair<String, () -> Unit>? = null,
                     content: @Composable () -> Unit) {
    PlatformBackHandler(enabled = true, onBack = onClose)
    // Astra look in the Standard and Bright sun themes (AstraMap.kt); the sheet works the same
    if (Ax.on) { AxMapSheetFrame(title, onClose, modifier, action) { content() }; return }
    androidx.compose.material3.Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Column(Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = androidx.compose.material3.MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                action?.let { (l, a) -> TextButton(onClick = a, modifier = Modifier.heightIn(min = Dimens.touch)) { Text(l) } }
                TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
        }
    }
}

/** Phone Layers sheet: colour metric, square size, which nodes, and the layer switches (the same state as the desktop strip). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun LayersSheet(model: UiModel, onPrediction: (() -> Unit)? = null, onPickNodes: () -> Unit) {
    if (Ax.on && LocalUiVariant.current == UiVariant.ANDROID) { AxLayersContent(model, onPrediction, onPickNodes); return }   // Astra frame 12
    val f = model.mapFilter
    fun set(n: MapFilter) { model.mapFilter = n }
    // Phone redesign: the prediction is a layer, so it is added here (the top row only shows it while one is on)
    if (onPrediction != null) OutlinedButton(onClick = onPrediction, modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) {
        Text("Prediction: add or change a coverage prediction")
    }
    Text("Background map", style = androidx.compose.material3.MaterialTheme.typography.labelLarge, color = Pal.muted)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BaseMap.entries.forEach { b ->
            FilterChip(model.tiles.baseMap == b, { model.useBaseMap(b) }, { Text(b.label) }, Modifier.heightIn(min = Dimens.touch))
        }
    }
    if (model.tiles.baseMap != BaseMap.STREETS) Text(BASE_MAP_NOTE, fontSize = 12.sp, color = Pal.muted)
    Text("Colour squares by", style = androidx.compose.material3.MaterialTheme.typography.labelLarge, color = Pal.muted)
    if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) {
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            styleChoices(f).forEach { (label, n) ->
                FilterChip(styleLabel(f) == label, { set(n) }, { Text(label) }, Modifier.heightIn(min = Dimens.touch))
            }
        }
        Text(styleQuestion(f), fontSize = 12.sp, color = Pal.muted)
    }
    if (!meshsurvey.core.toolkit.BuildVariant.fieldEdition || styleUsesMetric(f)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(f.metric == Metric.SNR, { set(f.copy(metric = Metric.SNR)) }, { Text("SNR") })
        FilterChip(f.metric == Metric.RSSI, { set(f.copy(metric = Metric.RSSI)) }, { Text("RSSI") })
    }
    Text("Square size", style = androidx.compose.material3.MaterialTheme.typography.labelLarge, color = Pal.muted)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(37, 100, 250, 500, 1000, 2000).forEach { m ->
            FilterChip(f.cellM == m, { set(f.copy(cellM = m)) }, { Text(if (m >= 1000) "${m / 1000} km" else "$m m") })
        }
    }
    Text("Nodes", style = androidx.compose.material3.MaterialTheme.typography.labelLarge, color = Pal.muted)
    OutlinedButton(onClick = onPickNodes, modifier = Modifier.heightIn(min = Dimens.touch)) {
        Text(f.heardGroups?.let { "${it.size} chosen · change" } ?: "All nodes · choose")
    }
    Text("Show on the map", style = androidx.compose.material3.MaterialTheme.typography.labelLarge, color = Pal.muted)
    layerItems(model).forEach { (label, on, toggle) ->
        Row(Modifier.fillMaxWidth().heightIn(min = Dimens.touch).clickable(onClick = toggle), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(on, { toggle() })
            Text(label, fontSize = 15.sp)
        }
    }
}

/**
 * Mode bar on the map, like MeshMapper's: Passive (listen only), Send ping (one probe from the radio shown: MeshCore #wardriving
 * TX ping, Meshtastic private-channel ping), Active (MeshMapper's Hybrid: ping and discovery alternating each interval;
 * experimental) and a big STOP whenever this app is sending. A one-radio feature: no second device needed. The older
 * target-device adaptive pings live in the Test tab. STOP ends everything this app sends on every radio; logging continues.
 */
@Composable
fun MapModeBar(model: UiModel, modifier: Modifier = Modifier) {
    // one keyed read of every radio (see stationView): the radio list changes while radios connect
    val sv = stationView(model)
    val sending = sv.sending
    val expTx by model.station.shared.experimentalTx.collectAsState()
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    val st by model.engine.probes.state.collectAsState()
    val mc = model.engine.radio.info.protocol == meshsurvey.core.radio.MeshProtocol.MESHCORE
    var msg by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(st.message) { if (st.message != null) msg = st.message }
    fun ready(): String? = when {
        rxOnly -> "RX-only is on: tap the RX-only chip to allow sending"
        !expTx -> { model.tabRequest = Tab.LAB; "Pings are experimental: turn on experimental transmit features (Lab tab)" }
        st.channelSlot == null -> if (mc && st.freeSlot != null) { model.tabRequest = Tab.PINGS; "Add the public ${meshsurvey.core.radio.MeshCoreTx.WARDRIVING_NAME} channel first (Pings)" }
            else if (mc) "Checking for ${meshsurvey.core.radio.MeshCoreTx.WARDRIVING_NAME}… (Tools → Pings shows why if it does not appear)"
            else { model.tabRequest = Tab.PINGS; "Add the private \"meshsurvey\" channel first (Pings)" }
        else -> null
    }
    // a message from the panel fades after 10 s (a newer one restarts the wait)
    LaunchedEffect(msg) { if (msg != null) { delay(10_000); msg = null } }
    val held = model.mapHold
    Column(modifier) {
        st.recent.firstOrNull()?.let { LastProbeCard(model, it, quiet = msg != null) }
        // Say what is sending when it is not this radio's Active pings (tests, DM answers, or another radio), so the STOP below
        // never appears without a reason on screen.
        val status = if (st.active) "Active (${st.profile.label}): ${st.activeNote ?: ""}"
            else if (sending) "Sending: " + sv.sendingOn.joinToString { it.radioLabel() }.ifBlank { "this app" }
            else null
        (msg ?: status)?.let { Text(it, fontSize = 12.sp, color = Pal.onOverlay, modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
            .background(Pal.overlay, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) }
        // STOP gets its own full-width row while this app is sending: in the panel row it came last and was squeezed to a
        // sliver on narrow phones (360 dp) or with large system text. Hold never locks it.
        if (sending) Button(onClick = { stopAll(model); msg = "Stopped: listening only" },
            modifier = Modifier.padding(bottom = 4.dp).widthIn(max = 420.dp).fillMaxWidth().heightIn(min = 56.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = ChipColors.alarm, contentColor = Color.White),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp)) {
            Text("■ STOP sending", fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1)
        }
        // Astra (frame 10): Passive / Ping / Active as one segmented row; the protocol filter lives in Filters.
        if (Ax.on && LocalUiVariant.current == UiVariant.ANDROID) {
            val sel = if (st.active) 2 else 0
            AxSegmented(listOf("Passive", "Ping", if (st.active) "Active ●" else "Active"), sel) { i ->
                if (held) { msg = "Held: tap the lock to release"; return@AxSegmented }
                when (i) {
                    0 -> { stopAll(model); msg = if (sending) "Stopped: listening only" else null }
                    1 -> msg = if (rxOnly) "Receive only is on: pings are blocked (tap RX ONLY at the top to change)" else ready() ?: model.engine.probes.ping()
                    else -> msg = if (rxOnly) "Receive only is on: active pings are blocked (tap RX ONLY at the top to change)"
                        else if (st.active) { model.engine.probes.stopActive("Active stopped: listening only"); "Active stopped: listening only" }
                        else ready() ?: model.engine.probes.startActive()
                }
            }
        }
        // One panel: the protocol shown (one button that cycles) and what this app sends. Hold locks it, except STOP.
        else Row(Modifier.then(if (Field.on) Modifier.background(Color.Black.copy(alpha = 0.7f), CutCornerShape(topStart = 10.dp))
                .border(1.dp, androidx.compose.material3.MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), CutCornerShape(topStart = 10.dp))
                else Modifier.background(Pal.overlay, RoundedCornerShape(16.dp))).padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            val pf = model.mapFilter.protocol
            val (short, next) = when (pf) {
                null -> "MC+MT" to "meshcore"
                "meshcore" -> "MC" to "meshtastic"
                else -> "MT" to null
            }
            val cs = androidx.compose.material3.MaterialTheme.colorScheme
            FilledTonalButton(onClick = {
                model.mapFilter = model.mapFilter.copy(protocol = next, heardGroups = null, preset = null)
                msg = "Map shows " + when (next) { null -> "both protocols"; "meshcore" -> "MeshCore only"; else -> "Meshtastic only" }
            }, enabled = !held, modifier = Modifier.heightIn(min = Dimens.touch),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) {
                Text(short, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            val segShape = if (Field.on) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(10.dp)
            Row(Modifier.background(cs.surface.copy(alpha = 0.35f), if (Field.on) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(12.dp)).padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                @Composable fun Seg(label: String, on: Boolean, enabled: Boolean, click: () -> Unit) =
                    TextButton(onClick = click, enabled = enabled, modifier = Modifier.heightIn(min = Dimens.touch)
                        .background(if (on) cs.primary else Color.Transparent, segShape),
                        shape = segShape,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
                        colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = if (on) cs.onPrimary else Pal.onOverlay)) {
                        if (Field.on) Text(label.uppercase(), style = Condensed, fontSize = 15.sp, letterSpacing = 1.sp) else Text(label, fontSize = 13.sp)
                    }
                Seg("Passive", !sending, !held) { stopAll(model); msg = if (sending) "Stopped: listening only" else null }
                Seg("Ping", false, !held && !rxOnly) { msg = ready() ?: model.engine.probes.ping() }
                Seg(if (st.active) "Active ●" else "Active", st.active, !held && !rxOnly) {
                    msg = if (st.active) { model.engine.probes.stopActive("Active stopped: listening only"); "Active stopped: listening only" }
                        else ready() ?: model.engine.probes.startActive()
                }
            }
        }
        if (held) Text("Held: map and panel locked (tap the lock to release)", fontSize = 12.sp, color = Pal.onOverlay,
            modifier = Modifier.padding(top = 2.dp).background(Pal.overlay, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

/**
 * The newest probe, big and colour-coded so a result is obvious at a glance while driving, even inside a square that is already
 * green: blue while listening (with a countdown), green HEARD, orange NOT HEARD, red FAILED. Large for 20 s after the result,
 * then a one-line reminder. The "N s ago" and the probe time change with every new probe, so two results in a row are told apart.
 */
@Composable
private fun LastProbeCard(model: UiModel, p: meshsurvey.core.probe.ProbeResult, quiet: Boolean = false) {
    val clock = model.engine.clock
    var now by remember { mutableStateOf(clock.wallMs()) }
    LaunchedEffect(p.id, p.outcome) { while (true) { now = clock.wallMs(); kotlinx.coroutines.delay(500) } }
    val ago = ((now - p.sentMs) / 1000).coerceAtLeast(0)
    val pending = p.outcome == meshsurvey.core.probe.ProbeOutcome.PENDING
    val (bg, head) = when (p.outcome) {
        meshsurvey.core.probe.ProbeOutcome.PENDING -> Color(0xFF1565C0) to "LISTENING ${((p.kind.timeoutMs / 1000) - ago).coerceAtLeast(0)} s"
        meshsurvey.core.probe.ProbeOutcome.HEARD -> ChipColors.good to "✓ HEARD"
        meshsurvey.core.probe.ProbeOutcome.NONE -> ChipColors.busy to "✗ NOT HEARD"
        meshsurvey.core.probe.ProbeOutcome.FAILED -> ChipColors.bad to "✗ FAILED"
    }
    val fresh = pending || ago <= p.kind.timeoutMs / 1000 + 20
    var open by remember { mutableStateOf(false) }
    if (open) ProbeDetailDialog(model, p) { open = false }
    if (fresh) Column(Modifier.padding(bottom = 4.dp).widthIn(min = 220.dp, max = 420.dp).background(bg, RoundedCornerShape(10.dp))
        .clickable { open = true }.padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(head, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        Text(if (pending) "${p.kind.label} sent ${ago} s ago" else "${p.kind.label} · ${p.summary}", color = Color.White, fontSize = 14.sp)
        if (!pending && p.heard.isNotEmpty() && p.kind != meshsurvey.core.probe.ProbeKind.MT_CHANNEL)
            Text(p.heard.take(6).joinToString("  ") { h -> h.id.removePrefix("mc:").removePrefix("mt:") + (h.snr?.let { " ${kotlin.math.round(it * 10) / 10} dB" } ?: "") },
                color = Color.White, fontSize = 12.sp)
        Text("${ago} s ago · tap for names", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
    } else if (!quiet && ago < 120) Text("Last ${p.kind.label}: ${p.summary} (${if (ago < 120) "$ago s" else "${ago / 60} min"} ago)", fontSize = 12.sp, color = Pal.onOverlay,
        modifier = Modifier.padding(top = 2.dp).clickable { open = true }.background(Pal.overlay, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
}

/** Stops everything this app transmits on every radio (automated tests, adaptive pings, beacon, DM answers). Logging continues. */
fun stopAll(model: UiModel) = model.station.stopAllTransmissions()

/**
 * Field Edition: each active map filter as a chip that removes only itself, and Reset when there are two or more.
 * Nothing shows when no filter is set. Layers and display choices are not filters and never show here.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun FilterChipRow(model: UiModel, modifier: Modifier = Modifier) {
    val all by model.station.receivers.collectAsState()
    val chips = meshsurvey.core.toolkit.FilterChips.chips(model.mapFilter) { n ->
        all.firstOrNull { it.radio.info.myNodeNum == n }?.radioLabel() ?: meshsurvey.core.proto.MeshEnums.nodeId(n) }
    if (chips.isEmpty()) return
    androidx.compose.foundation.layout.FlowRow(modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        chips.forEach { c ->
            Row(Modifier.heightIn(min = Dimens.touch).background(Pal.overlay, RoundedCornerShape(4.dp))
                .clickable(onClickLabel = "Remove the filter ${c.label}") {
                    model.mapFilter = meshsurvey.core.toolkit.FilterChips.remove(model.mapFilter, c.key) }
                .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(c.label, color = Pal.onOverlay, fontSize = 13.sp, maxLines = 1)
                Text("  ✕", color = Pal.onOverlay, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (chips.size >= 2) Row(Modifier.heightIn(min = Dimens.touch).background(Pal.overlay, RoundedCornerShape(4.dp))
            .clickable(onClickLabel = "Clear every map filter") { model.mapFilter = model.mapFilter.withFiltersCleared() }
            .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Reset", color = Pal.warn, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** What the Relief Atlas shows for the map's current view: the measured squares, saved nodes and track inside it. */
private fun reliefScene(model: UiModel, d: MapData): meshsurvey.ui.terrain3d.ReliefScene {
    val lat = Mercator.lat(model.map.cy); val lon = Mercator.lon(model.map.cx)
    val mpp = 156_543.03 * kotlin.math.cos(lat * kotlin.math.PI / 180) / Math2.pow2(model.map.zoom)
    val halfM = (mpp * 450).coerceIn(800.0, 30_000.0)
    val frame = meshsurvey.core.view3d.LocalFrame(lat, lon)
    fun inside(la: Double, lo: Double) = kotlin.math.abs(frame.x(lo)) <= halfM && kotlin.math.abs(frame.y(la)) <= halfM
    val cells = d.cells.mapNotNull { (k, c) ->
        val b = d.grid.bounds(k); val la = (b.lat0 + b.lat1) / 2; val lo = (b.lon0 + b.lon1) / 2
        if (!inside(la, lo)) null else meshsurvey.ui.terrain3d.ReliefCell(k, la, lo, c.medianSnr, c.snrs.size, c.observations)
    }.take(4000)
    val nodes = d.known.mapNotNull { n ->
        val la = n.lat ?: return@mapNotNull null; val lo = n.lon ?: return@mapNotNull null
        if (!inside(la, lo)) return@mapNotNull null
        val g = Heard.groupOf(n)
        meshsurvey.ui.terrain3d.ReliefNode(n.nodeId, n.name ?: n.nodeId, la, lo, g != null && (d.heardCounts[g] ?: 0) > 0)
    }.sortedByDescending { it.heard }.take(24)
    val track = d.track.filter { inside(it.lat, it.lon) }.let { t -> if (t.size <= 2000) t else t.filterIndexed { i, _ -> i % (t.size / 2000 + 1) == 0 } }
    val fly = d.track.filter { inside(it.lat, it.lon) }.sortedBy { it.ms }.let { t -> if (t.size <= 3000) t else t.filterIndexed { i, _ -> i % (t.size / 3000 + 1) == 0 } }
        .map { meshsurvey.ui.terrain3d.ReliefFix(it.ms, it.lat, it.lon) }
    val events = d.obs.mapNotNull { o ->
        val la = o.lat ?: return@mapNotNull null; val lo = o.lon ?: return@mapNotNull null
        if (!inside(la, lo)) null else meshsurvey.ui.terrain3d.ReliefEvent(o.rxMs, la, lo, o.snr)
    }.sortedBy { it.ms }.takeLast(5000)
    return meshsurvey.ui.terrain3d.ReliefScene(lat, lon, halfM, cells, nodes, track.map { it.lat to it.lon }, fly, events)
}

private object Math2 { fun pow2(z: Double) = kotlin.math.exp(z * kotlin.math.ln(2.0)) }

/**
 * Phone redesign (Astra pack 14, frame 3): the tapped square as one calm sheet. Its size and what is shown, three figures
 * (packets, median RSSI in dBm, median SNR in dB, from the same cell the map coloured), a bar per recent packet, the
 * receiver and when it last heard something here, then Packets (the full receptions list) and Timeline (follow those minutes).
 */
@Composable
private fun PhoneSquareSummary(model: UiModel, grid: Grid, key: Long, f: MapFilter, data: MapData?, cell: meshsurvey.core.map.CellStats?,
                               onPackets: () -> Unit, onClose: () -> Unit) {
    val obs = remember(key, data) { data?.let { Coverage.cellObservations(it.obs, grid, key) } ?: emptyList() }
    val b = grid.bounds(key)
    Column(Modifier.padding(horizontal = Dimens.gutter, vertical = 6.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxWidth().heightIn(min = 16.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(40.dp, 4.dp).background(Pal.muted, RoundedCornerShape(2.dp)))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("SQUARE", style = Condensed, fontSize = 24.sp, letterSpacing = 1.sp)
                Text(listOf("${f.cellM} × ${f.cellM} m", when (f.protocol) { "meshcore" -> "MeshCore"; "meshtastic" -> "Meshtastic"; else -> "MeshCore + Meshtastic" },
                    "${fmt(b.centerLat, 5)}, ${fmt(b.centerLon, 5)}").joinToString(" · "), fontSize = 14.sp, color = Pal.muted, maxLines = 2)
            }
            TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch).semantics { contentDescription = "Close the square" }) { Text("✕", fontSize = 22.sp) }
        }
        if (cell == null) { Text("Nothing heard here in this view.", fontSize = 14.sp, color = Pal.muted); return@Column }
        Row(Modifier.fillMaxWidth().border(1.dp, Pal.divider, RoundedCornerShape(6.dp)).padding(vertical = 10.dp)) {
            SquareFigure("${cell.observations}", "PACKETS", Modifier.weight(1f))
            SquareFigure(cell.medianRssi?.let { fmt(it, 0).replace('-', '−') } ?: "–", "RSSI · DBM", Modifier.weight(1f))
            SquareFigure(cell.medianSnr?.let { (if (it > 0) "+" else "") + fmt(it, 1).replace('-', '−') } ?: "–", "SNR · DB", Modifier.weight(1f))
        }
        Text("Medians of what this square heard · ${cell.direct} straight from the sender", fontSize = 12.sp, color = Pal.muted)
        val bars = obs.take(18).reversed()
        if (bars.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("SIGNAL STRENGTH", style = Condensed, fontSize = 14.sp, letterSpacing = 1.sp, color = Pal.muted, modifier = Modifier.weight(1f))
                Text("Latest ${bars.size} packets", fontSize = 13.sp, color = Pal.muted)
            }
            Row(Modifier.fillMaxWidth().height(52.dp).semantics { contentDescription = "RSSI of the latest ${bars.size} packets here, oldest first" },
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                bars.forEach { o ->
                    val r = o.rssi
                    val frac = r?.let { ((it + 130f) / 70f).coerceIn(0.12f, 1f) } ?: 0.12f
                    Box(Modifier.width(14.dp).fillMaxHeight(frac).background(if (r == null) Pal.muted else if (r >= -110) Pal.ok else Pal.warn))
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(model.engine.radioLabel(), fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 1)
            cell.newestMs?.let { t ->
                val ago = ((model.engine.clock.wallMs() - t) / 1000).coerceAtLeast(0)
                Text("Last heard " + when { ago < 60 -> "$ago s"; ago < 3600 -> "${ago / 60} min"; ago < 86_400 -> "${ago / 3600} h"; else -> "${ago / 86_400} d" } + " ago",
                    fontSize = 14.sp, color = Pal.muted)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onPackets, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) {
                Text("☰  PACKETS", style = Condensed, fontSize = 16.sp, letterSpacing = 1.sp)
            }
            OutlinedButton(onClick = {
                if (obs.isNotEmpty()) { val first = obs.minOf { it.rxMs }; val last = obs.maxOf { it.rxMs }; model.review.enter(first - 15 * 60_000L, last + 15 * 60_000L, first) }
                model.review.expanded = true
            }, enabled = obs.isNotEmpty(), modifier = Modifier.weight(1f).heightIn(min = 52.dp)) {
                Text("◷  TIMELINE", style = Condensed, fontSize = 16.sp, letterSpacing = 1.sp)
            }
        }
    }
}

@Composable
private fun SquareFigure(value: String, label: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = Condensed, fontSize = 28.sp, color = StageInk.rx, maxLines = 1)
        Text(label, style = Condensed, fontSize = 13.sp, letterSpacing = 1.sp, color = Pal.muted, maxLines = 1)
    }
}

/**
 * Astra frame 10, over the top of the map: Best SNR / RSSI / Prediction tabs, then the cell size key (tap for Filters) and,
 * with a prediction loaded, its name. Prediction opens the prediction picker when none is loaded yet.
 */
@Composable
private fun AxMapTop(model: UiModel, d: MapData?, modifier: Modifier, short: Boolean = false, onFilters: () -> Unit, onPrediction: () -> Unit) {
    val f = model.mapFilter
    val t = Ax.tk
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val sel = if (predictionErrorOn(f)) 2 else if (f.metric == meshsurvey.core.map.Metric.RSSI) 1 else 0
        AxSegmented(listOf("Best SNR", "RSSI", "Prediction"), sel) { i ->
            when (i) {
                0 -> model.mapFilter = f.copy(metric = meshsurvey.core.map.Metric.SNR, compare = false, style = MapStyle.SIGNAL)
                1 -> model.mapFilter = f.copy(metric = meshsurvey.core.map.Metric.RSSI, compare = false, style = MapStyle.SIGNAL)
                else -> if (f.predictionId != null) model.mapFilter = f.copy(compare = true) else onPrediction()
            }
        }
        if (!short) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(8.dp)).background(t.panel.copy(alpha = 0.95f))
                .border(t.outlineWidth.dp, t.stroke, RoundedCornerShape(8.dp)).clickable(onClickLabel = "Change the cell size and filters", onClick = onFilters)
                .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AxIcon("grid", size = 18.dp, tint = t.text)
                Text("${f.cellM} m cells", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1)
            }
            d?.pred?.let { pr ->
                Row(Modifier.weight(1f, fill = false).heightIn(min = 40.dp).clip(RoundedCornerShape(8.dp)).background(t.panel.copy(alpha = 0.95f))
                    .border(t.outlineWidth.dp, t.stroke, RoundedCornerShape(8.dp)).clickable(onClickLabel = "Change the prediction", onClick = onPrediction)
                    .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AxIcon("terrain", size = 18.dp, tint = t.text)
                    Text(pr.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
        }
        // what needs attention (warnings only), as on the earlier phone top bar
        if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) { FieldTopLineRow(model, alertsOnly = true); FilterChipRow(model) }
    }
}
