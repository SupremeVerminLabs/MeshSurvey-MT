package meshsurvey.ui.planner

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import meshsurvey.core.model.KnownNode
import meshsurvey.core.plan.Elevation
import meshsurvey.core.plan.RoutePoint
import meshsurvey.core.planner.AreaGrid
import meshsurvey.core.planner.BandScale
import meshsurvey.core.planner.Footprint
import meshsurvey.core.planner.PlannerArea
import meshsurvey.core.planner.PlannerLink
import meshsurvey.core.planner.PlannerRadio
import meshsurvey.core.planner.PlannerRoute
import meshsurvey.core.planner.PlannerTarget
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.predict.TerrainTile
import meshsurvey.core.view3d.LocalFrame
import meshsurvey.core.view3d.Orbit
import meshsurvey.ui.UiModel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor

/** What the taps on the terrain draw. */
enum class DrawFor { ROUTE, RIDGE }

/** Surface, volume or wireframe (spec 2). */
enum class PlannerView(val label: String) { SURFACE("SURFACE"), VOLUME("VOLUME"), WIREFRAME("WIREFRAME") }

/** A known node with a position, as a possible destination. [repeater] marks the ones whose role says they relay. */
class PlannerNode(val target: PlannerTarget, val repeater: Boolean, val protocol: String)

/**
 * Everything the propagation planner shows, as Compose state. The screen reads it; [PropagationPlanner] runs the calculations.
 * Nothing here talks to a radio: the planner reads stored nodes and terrain only.
 */
class PlannerState(val model: UiModel?) {
    /** The route as given (drawn, imported or saved); [route] is the evenly resampled version the slider moves along. */
    var points by mutableStateOf<List<RoutePoint>>(emptyList())
    var routeName by mutableStateOf("")
    var route by mutableStateOf<PlannerRoute?>(null)
        private set
    fun setRoute(pts: List<RoutePoint>, name: String) {
        points = pts; routeName = name
        route = PlannerRoute.of(pts, allowSingle = true)
        f = 0f
        trails = emptyList(); forecast = null; layers = null
        route?.let { area = PlannerArea.forRoute(it, maxHalfM) }
    }

    /** Position along the route, 0..1. */
    var f by mutableStateOf(0f)
    var dragging by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var speed by mutableStateOf(1f)

    var radio by mutableStateOf(PlannerRadio())
    var view by mutableStateOf(PlannerView.SURFACE)
    var scale by mutableStateOf(BandScale.CLASSIC)

    var area by mutableStateOf<PlannerArea.Spec?>(null)
    var grid by mutableStateOf<AreaGrid?>(null)
    var terrainNote by mutableStateOf("Loading terrain…")
    /**
     * Tiles read so far, by (south, west): kept for the session so moving the area does not read files again. Only tiles that
     * loaded are kept: a missing or failed one is asked for again next time (the store itself remembers ocean tiles and failed
     * downloads), so a load cancelled halfway never leaves terrain marked as missing. Guarded by [tileLock].
     */
    private val tiles = HashMap<Pair<Int, Int>, TerrainTile>()
    private val tileLock = Mutex()
    /** Every tile loaded so far, as one set. Compose state, so links and the forecast are worked out again when tiles arrive. */
    var terrain by mutableStateOf<TerrainSet?>(null)
        private set

    var footprint by mutableStateOf<Footprint?>(null)
    /** Area a handheld would cover from the same spot, for the antenna slider's gain or loss. */
    /** Quick-model area gained over a handheld at the same spot (km²). */
    var handheldGainKm2 by mutableStateOf<Double?>(null)
    var volume by mutableStateOf<List<Footprint>>(emptyList())

    var nodes by mutableStateOf<List<PlannerNode>>(emptyList())
    var locked by mutableStateOf<List<PlannerTarget>>(emptyList())
    var links by mutableStateOf<List<PlannerLink>>(emptyList())
    /** Quick reachability of every known node in the area, by id. */
    var reach by mutableStateOf<Map<String, Boolean>>(emptyMap())

    /** Camera follows the radio from behind; otherwise it overlooks the whole square (spec 3). */
    var follow by mutableStateOf(false)
    /** Show the Fresnel ellipsoid of the selected link and the cutaway under the view (specs 3 and 5). */
    var fresnel by mutableStateOf(true)
    var cutaway by mutableStateOf(true)
    var selectedLink by mutableStateOf<String?>(null)
    fun selected(): meshsurvey.core.planner.PlannerLink? = links.firstOrNull { it.target.id == selectedLink } ?: links.firstOrNull()

    /** Route connectivity forecast (spec 4) and the route's coverage layers and trails (spec 8). */
    var forecast by mutableStateOf<meshsurvey.core.planner.RouteForecast.Result?>(null)
    var layerKind by mutableStateOf<meshsurvey.core.planner.RouteLayers.Kind?>(null)
    var layers by mutableStateOf<meshsurvey.core.planner.RouteLayers?>(null)
    var trailsOn by mutableStateOf(false)
    /** 0 dB outlines of earlier positions, oldest first, with where each was taken (local x, y). */
    var trails by mutableStateOf<List<Pair<FloatArray, Pair<Double, Double>>>>(emptyList())

    /** Ridgeline optimisation (spec 7): what a tap adds to while drawing, the ridgeline or area, and the ranked spots. */
    var drawFor by mutableStateOf(DrawFor.ROUTE)
    var ridgePts by mutableStateOf<List<RoutePoint>>(emptyList())
    var ridgeArea by mutableStateOf(false)
    var ridgeSolar by mutableStateOf(false)
    var ridge by mutableStateOf<List<meshsurvey.core.planner.RidgeOptimizer.Candidate>?>(null)
    var ridgeIndex by mutableStateOf(0)
    var ridgeBusy by mutableStateOf(false)
    var ridgeCoverage by mutableStateOf(false)
    var ridgeFootprint by mutableStateOf<Footprint?>(null)

    /** Cinematic playback (spec 10) and clip export. While exporting, the exporter drives the radio and the live calculation waits. */
    var cinema by mutableStateOf(false)
    var exporting by mutableStateOf(false)
    var exportProgress by mutableStateOf<Float?>(null)

    /** Measured versus predicted for one node (spec 9). */
    var mvp by mutableStateOf<meshsurvey.core.planner.MeasuredVsPredicted.Result?>(null)
    var mvpFor by mutableStateOf<String?>(null)
    var mvpShow by mutableStateOf(true)
    var mvpBusy by mutableStateOf(false)

    /** Radio profiles (platform spec, section 2) and network scenarios (section 8). */
    var profiles by mutableStateOf(meshsurvey.core.planner.RadioProfiles.builtIn)
    var profileId by mutableStateOf("handheld")
    var scenarios by mutableStateOf<List<meshsurvey.core.planner.NetworkPlan.Scenario>>(emptyList())
    var scenario by mutableStateOf<meshsurvey.core.planner.NetworkPlan.Scenario?>(null)
    var network by mutableStateOf<meshsurvey.core.planner.NetworkPlan.Result?>(null)
    var showNetwork by mutableStateOf(false)

    fun loadSaved() {
        val store = model?.station?.store ?: return
        // The user's own equipment profiles (Settings > Equipment, or Node Builder's "Use as equipment profile") as radios here.
        profiles = meshsurvey.core.planner.RadioProfiles.builtIn + store.profiles().filter { it.originDevice == null }.map { p ->
            meshsurvey.core.planner.RadioProfile("eq:${p.id}", p.name, antennaGainDbi = (p.antennaGainDbi ?: 2.15).coerceIn(-10.0, 30.0),
                antennaM = (p.antennaHeightM ?: 1.5).coerceIn(0.5, 300.0), source = if (p.id.startsWith("build-")) "node-builder" else "user")
        }
        scenarios = meshsurvey.core.planner.NetworkPlan.decode(store.getMeta(meshsurvey.core.planner.NetworkPlan.META_KEY))
    }
    fun saveScenarios() { model?.station?.store?.setMeta(meshsurvey.core.planner.NetworkPlan.META_KEY, meshsurvey.core.planner.NetworkPlan.encode(scenarios)) }

    /** Uses a profile for the virtual radio, keeping the listener, clutter and calibration. */
    fun useProfile(p: meshsurvey.core.planner.RadioProfile) {
        profileId = p.id
        radio = p.toward(listenerM = radio.listenerM, clutterM = radio.clutterM).copy(calibrationDb = radio.calibrationDb)
    }

    var drawing by mutableStateOf(false)
    var orbit by mutableStateOf(Orbit(yawDeg = 20.0, pitchDeg = 42.0, distance = 2.4, exaggeration = 2.0))
    var note by mutableStateOf("")

    val android = model?.platform?.platformName?.contains("Android", ignoreCase = true) ?: false
    /** Phones keep a smaller square and grid; Windows simulates a bigger area at a finer grid (spec, implementation direction). */
    val maxHalfM = if (android) 8_000.0 else 20_000.0
    val maxGrid = if (android) 56 else 84
    val stride = if (android) 2 else 1

    /** Where the radio is now, or null without a route. */
    fun position(): PlannerRoute.Pos? = route?.at(f.toDouble())

    /**
     * Real terrain where tiles are loaded (a void sample is unknown, never sea level), else the planner grid where no tile
     * exists and the grid has data; null where nothing is known.
     */
    fun elevation(): Elevation {
        val set = terrain; val g = grid
        return Elevation { la, lo ->
            val tile = set?.tileAt(la, lo)
            if (tile != null) tile.nearestKnown(la, lo)
            else g?.let { gg -> val x = gg.frame.x(lo); val y = gg.frame.y(la); if (gg.knownAt(x, y)) gg.at(x, y) else null }
        }
    }

    /**
     * Makes sure these tiles are read (each once per session) and returns the terrain with every tile loaded so far. A cancelled
     * load is passed on, not stored as "no tile"; two loads at once take turns.
     */
    suspend fun ensureTiles(keys: Collection<Pair<Int, Int>>): TerrainSet? = tileLock.withLock {
        val store = model?.platform?.terrain
        var added = false
        if (store != null) for (k in keys) {
            if (tiles.containsKey(k)) continue
            val t = try { store.load(k.first, k.second) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (t != null) { tiles[k] = t; added = true }
        }
        if (added || (terrain == null && tiles.isNotEmpty())) terrain = runCatching { TerrainSet(tiles.values.toList()) }.getOrNull()
        terrain
    }

    /** Tiles along the paths from the route to each target, read before links and the forecast so a neighbouring tile isn't "unknown". */
    suspend fun ensureTilesFor(route: PlannerRoute?, targets: List<PlannerTarget>) {
        if (route == null || targets.isEmpty() || model == null) return
        val keys = LinkedHashSet<Pair<Int, Int>>()
        // Route points about every 5 km (tiles are 1°, about 111 km), then each path to a target about every 5 km.
        val m = maxOf(2, minOf(route.size, kotlin.math.ceil(route.lengthM / 5_000.0).toInt() + 1))
        val ends = List(m) { route.at(it.toDouble() / (m - 1)) }
        for (t in targets) for (e in ends) {
            val d = meshsurvey.core.plan.LinkPlan.distanceM(e.lat, e.lon, t.lat, t.lon)
            val steps = maxOf(2, kotlin.math.ceil(d / 5_000.0).toInt())
            for (i in 0..steps) {
                val (la, lo) = meshsurvey.core.plan.LinkPlan.pointAt(e.lat, e.lon, t.lat, t.lon, i.toDouble() / steps)
                keys += floor(la).toInt() to floor(lo).toInt()
            }
        }
        // A route far from its repeaters could ask for many tiles (≈3 MB each in memory); past a handful, leave those links unknown.
        if (keys.size <= 9) withContext(Dispatchers.Default) { ensureTiles(keys) }
    }

    /** Reads the tiles a square needs (once each) and samples the planner grid. */
    suspend fun loadArea(spec: PlannerArea.Spec): Pair<AreaGrid, String> = withContext(Dispatchers.Default) {
        val latR = spec.halfM / 111_320.0
        val lonR = spec.halfM / (111_320.0 * cos(spec.centerLat * PI / 180).coerceAtLeast(0.01))
        val keys = ArrayList<Pair<Int, Int>>()
        for (la in floor(spec.centerLat - latR).toInt()..floor(spec.centerLat + latR).toInt())
            for (lo in floor(spec.centerLon - lonR).toInt()..floor(spec.centerLon + lonR).toInt()) keys += la to lo
        val set = ensureTiles(keys)
        val n = PlannerArea.gridSize(spec.halfM, maxGrid)
        // A void sample is unknown (grey), not a 0 m pit; the grid step (hundreds of metres) makes nearest versus bilinear moot.
        val g = AreaGrid.sample(LocalFrame(spec.centerLat, spec.centerLon), n, spec.halfM) { la, lo -> set?.known(la, lo) }
        val msg = when {
            set == null -> "No terrain on this device for this area, so nothing can be predicted. Turn on Download terrain automatically in Settings, or add terrain in Offline maps."
            g.knownCount < n * n -> "Part of this area has no terrain data; it shows grey (insufficient data)."
            else -> ""
        }
        g to msg
    }

    /** Stored nodes with a position, repeaters first. */
    suspend fun loadNodes() {
        val list = withContext(Dispatchers.Default) { runCatching { model?.station?.store?.knownNodes() }.getOrNull() ?: emptyList() }
        nodes = list.mapNotNull { n -> toNode(n) }.sortedByDescending { it.repeater }
    }

    private fun toNode(n: KnownNode): PlannerNode? {
        val la = n.lat ?: return null; val lo = n.lon ?: return null
        if (la == 0.0 && lo == 0.0) return null
        val k = n.kind.orEmpty().lowercase()
        val rep = "repeater" in k || "router" in k || "room" in k
        return PlannerNode(PlannerTarget(n.protocol + ":" + n.nodeId, n.name ?: n.nodeId, la, lo, if (rep) 6.0 else 1.5), rep, n.protocol)
    }

    /** Recorded receptions heard directly from a node, and the track with the radio ready, for measured versus predicted. */
    suspend fun measurements(t: PlannerTarget): Pair<List<meshsurvey.core.model.Observation>, List<meshsurvey.core.model.TrackPoint>> = withContext(Dispatchers.Default) {
        val store = model?.station?.store ?: return@withContext emptyList<meshsurvey.core.model.Observation>() to emptyList()
        val protocol = t.id.substringBefore(':'); val nodeId = t.id.substringAfter(':')
        val g = grid
        val box = g?.let { doubleArrayOf(it.frame.lat(-it.halfM), it.frame.lat(it.halfM), it.frame.lon(-it.halfM), it.frame.lon(it.halfM)) }
        val filter = if (protocol == "meshcore")
            meshsurvey.core.store.ObsFilter(heardGroups = setOf("mc:" + nodeId.take(2).lowercase()), withPositionOnly = true, bbox = box, limit = 50_000)
        else meshsurvey.core.store.ObsFilter(heardIds = setOf("mt:$nodeId"), withPositionOnly = true, bbox = box, limit = 50_000)
        val obs = runCatching { store.observations(filter) }.getOrDefault(emptyList())
        val track = runCatching { store.track() }.getOrDefault(emptyList()).filter { tp -> g == null || g.inside(g.frame.x(tp.lon), g.frame.y(tp.lat)) }
        obs to track
    }

    fun toggleLock(t: PlannerTarget) {
        locked = if (locked.any { it.id == t.id }) locked.filterNot { it.id == t.id } else locked + t
    }
}
