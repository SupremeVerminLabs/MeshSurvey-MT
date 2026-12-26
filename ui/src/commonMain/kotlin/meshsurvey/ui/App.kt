package meshsurvey.ui

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.clipRect
import meshsurvey.core.radio.MeshProtocol

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.engine.Station
import meshsurvey.core.proto.MeshEnums
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.foundation.clickable
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import meshsurvey.core.model.Fix
import meshsurvey.core.model.FixSource
import meshsurvey.core.model.Source
import meshsurvey.core.radio.RadioState

enum class Tab(val label: String) { HOME("Dashboard"), SETUP("Setup"), MAP("Map"), MONITOR("Monitor"), HISTORY("History"), TEST("Test"), PINGS("Pings"), DUAL("Dual"), LAB("Lab"), CHAT("Chat"), ADMIN("Node admin"), RF("RF calculators"), FLEET("Fleet health"), OBSERVER("Observer and rover"), ROUTES("Routes and spots"), TOPOLOGY("Repeater web"), ACTIVE_PREVIEW("Active preview"), SOLAR("Solar and battery"), DEPLOYMENTS("Deployment records"), DIAGNOSTICS("Diagnostics report"), OFFLINE_MAPS("Offline maps"), NETSIM("Network simulator"), FIRMWARE("Firmware updates"), PROJECTS("Projects") }

/** Screens reached from the phone bar's Tools menu: Back returns to where they were opened from. */
/** Name shown for a tab: the Field Edition calls the Dual page Compare. */
val Tab.title: String get() = if (!meshsurvey.core.toolkit.BuildVariant.fieldEdition) label else when (this) {
    Tab.DUAL -> "Compare"; Tab.CHAT -> "Comms"; Tab.SETUP -> "Radios"; Tab.MONITOR -> "Live packets"; Tab.TEST -> "Link test"; else -> label
}
/**
 * Child screens: Back returns to where they were opened from. In the Field Edition, Comms (chat) is one of the six main
 * destinations and Live packets moves into Tools.
 */
val Tab.isChild: Boolean get() = if (meshsurvey.core.toolkit.BuildVariant.fieldEdition)
    this == Tab.TEST || this == Tab.PINGS || this == Tab.DUAL || this == Tab.LAB || this == Tab.MONITOR || this == Tab.ADMIN || this == Tab.RF || this == Tab.FLEET || this == Tab.OBSERVER || this == Tab.ROUTES || this == Tab.TOPOLOGY || this == Tab.ACTIVE_PREVIEW || this == Tab.SOLAR || this == Tab.DEPLOYMENTS || this == Tab.DIAGNOSTICS || this == Tab.OFFLINE_MAPS || this == Tab.NETSIM || this == Tab.FIRMWARE || this == Tab.PROJECTS
else this == Tab.TEST || this == Tab.PINGS || this == Tab.DUAL || this == Tab.LAB || this == Tab.CHAT || this == Tab.ADMIN || this == Tab.RF || this == Tab.FLEET || this == Tab.OBSERVER || this == Tab.ROUTES || this == Tab.TOPOLOGY || this == Tab.ACTIVE_PREVIEW || this == Tab.SOLAR || this == Tab.DEPLOYMENTS || this == Tab.DIAGNOSTICS || this == Tab.OFFLINE_MAPS || this == Tab.NETSIM || this == Tab.FIRMWARE || this == Tab.PROJECTS

/** Where Back ends up and where the app opens once a radio is set up: the Dashboard in the Field Edition, else the Map. */
val homeTab: Tab get() = if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) Tab.HOME else Tab.MAP

/**
 * The Android phone bar: five stable destinations. Existing routes keep their names inside the app (tab requests and
 * shortcuts still name [Tab]s); each maps onto a phone tab, and Tools holds Compare radios, Link test and Lab.
 */
enum class PhoneTab(val label: String, val target: Tab?) {
    MAP("Map", Tab.MAP), LIVE("Live", Tab.MONITOR), HISTORY("History", Tab.HISTORY), RADIOS("Radios", Tab.SETUP), TOOLS("Tools", null),
    HOME("Home", Tab.HOME), COMMS("Comms", Tab.CHAT);

    companion object {
        /**
         * The bar in use: five tabs (Home, Map, Comms, Radios, Tools). Past surveys (History) is in Tools and on Home, so it no
         * longer takes a sixth tab that squeezed every label on a 360 dp phone (phone redesign, 2026-12-23).
         */
        fun shown(): List<PhoneTab> = if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) listOf(HOME, MAP, COMMS, RADIOS, TOOLS, HISTORY)
            else listOf(MAP, LIVE, HISTORY, RADIOS, TOOLS)
    }
}

/** The phone tab highlighted for a route: a child screen highlights its parent (Tools). */
fun Tab.phoneParent(): PhoneTab {
    val fe = meshsurvey.core.toolkit.BuildVariant.fieldEdition
    return when (this) {
        Tab.HOME -> PhoneTab.HOME
        Tab.MAP -> PhoneTab.MAP; Tab.HISTORY -> PhoneTab.HISTORY; Tab.SETUP -> PhoneTab.RADIOS
        Tab.MONITOR -> if (fe) PhoneTab.COMMS else PhoneTab.LIVE
        Tab.CHAT -> if (fe) PhoneTab.COMMS else PhoneTab.TOOLS
        Tab.TEST, Tab.PINGS, Tab.DUAL, Tab.LAB, Tab.ADMIN, Tab.RF, Tab.FLEET, Tab.OBSERVER, Tab.ROUTES, Tab.TOPOLOGY, Tab.ACTIVE_PREVIEW, Tab.SOLAR, Tab.DEPLOYMENTS, Tab.DIAGNOSTICS, Tab.OFFLINE_MAPS, Tab.NETSIM, Tab.FIRMWARE, Tab.PROJECTS -> PhoneTab.TOOLS
    }
}

/** Which layout family is in use (set once at the top of the app). */
val LocalUiVariant = staticCompositionLocalOf { UiVariant.DESKTOP }

/** UI-wide state that outlives tab switches. */
class UiModel(val station: Station, val platform: PlatformServices, scope: CoroutineScope) {
    /** Settings → Updates (contacts GitHub only when the user taps Check for updates). */
    val updater = AppUpdater(platform, station.store, scope)
    /** The radio the screens currently show (each connected radio has its own engine). */
    var engine by mutableStateOf(station.primary)
    /** Which connection option each engine was connected with, to refuse connecting the same radio twice. */
    val connectedOption = mutableStateMapOf<SurveyEngine, String>()
    /** Astra frame 07: when each receiver stopped logging (kept until it logs again), and which ones have logged this launch. */
    val axGapSince = mutableStateMapOf<SurveyEngine, Long>()
    val axHadReady = mutableSetOf<SurveyEngine>()
    val tiles = TileLoader(platform, scope)
    val map = MapState()
    var mapFilter by mutableStateOf(MapFilter())
    /** One playhead for the whole app: Live or Reviewing history, and the selected minute (Astra 07, PR 1). */
    val review = meshsurvey.ui.review.ReviewState(this)
    var bundleImportVersion by mutableStateOf(0)
    var gpsOption by mutableStateOf<GpsOption?>(null)
    var gpsStatus by mutableStateOf("GPS off")
    var peerSendsTests by mutableStateOf(false)
    var centeredOnce = false
    /** Map Follow: the map keeps your position in the middle (dragging the map turns it off). */
    var mapFollow by mutableStateOf(false)
    /** Map Hold: the view is locked, so a bump or stray touch cannot move or zoom it. */
    var mapHold by mutableStateOf(false)
    /**
     * Map heading up: Follow, with the map turned so the way you are going is at the top (direction of travel while moving,
     * the phone's compass while standing still). Turning Follow off turns this off and puts north back at the top.
     */
    var mapHeadingUp by mutableStateOf(false)
    /** Lets a screen switch tabs (e.g. the map's status pill opens Setup). */
    var tabRequest by mutableStateOf<Tab?>(null)
    /** Opens the Radios tab with the connect dialog (from Compare radios when only one radio is connected). */
    var connectRequest by mutableStateOf(false)
    /** Set by the test wizard: open the map's prediction import. */
    var openPrediction by mutableStateOf(false)
    /** Field Edition: open the repeater site finder over the map; its last result stays here for the map and for reopening. */
    var openSiteFinder by mutableStateOf(false)
    /** Field Edition route planning: saved routes and map spots (read lazily), the route drawn on the map, and the made-up demo. */
    var routesCache by mutableStateOf<List<meshsurvey.core.plan.Route>?>(null)
    var bookmarksCache by mutableStateOf<List<meshsurvey.core.plan.Bookmark>?>(null)
    var shownRoute by mutableStateOf<meshsurvey.core.plan.Route?>(null)
    var routesDemo by mutableStateOf(false)
    var topologyDemo by mutableStateOf(false)
    /** Repeater web: Network scope (the whole web one receiver heard) instead of My radio, and which receiver it shows. */
    var networkScope by mutableStateOf(false)
    var networkReceiver by mutableStateOf<String?>(null)
    /** Network: show the Meshtastic and MeshCore webs side by side on one map area (dual-protocol universe). */
    var networkDual by mutableStateOf(false)
    var activePreviewDemo by mutableStateOf(false)
    var deploymentsDemo by mutableStateOf(false)
    /** Projects on this device and the open one (Project Desk). */
    val projects by lazy { meshsurvey.ui.projects.ProjectsState(this) }
    /** The passport shows this project's installs only; null shows every install. */
    var passportProject by mutableStateOf<String?>(null)
    /** Bumped when stored records change outside the screen showing them (an import), so lists re-read. */
    var dataTick by mutableStateOf(0)
    var diagnosticsDemo by mutableStateOf(false)
    /** Where the demo routes were placed (the map centre when the demo opened). */
    var routesDemoAt by mutableStateOf<Pair<Double, Double>?>(null)
    /** The route the site finder should focus on next time it opens ("Plan repeater sites along it"). */
    var planRoute by mutableStateOf<meshsurvey.core.plan.Route?>(null)
    /** Open the Field Edition Tools list (used by the screenshot renders). */
    var openTools by mutableStateOf(false)
    /** Open Link test with its More options shown (Tools > Remote admin). */
    var testMoreOpen by mutableStateOf(false)
    /** Open the Field Edition before-and-after test (over the map). */
    var openBeforeAfter by mutableStateOf(false)
    var openAntennaAim by mutableStateOf(false)
    /** Toolkit: select the square with data nearest this point on the map (linked selection; also used by the screenshot build). */
    var mapSelectAt by mutableStateOf<Pair<Double, Double>?>(null)
    var siteFinder by mutableStateOf<meshsurvey.core.plan.SiteFinder.Result?>(null)
    /** Which site finder result's added/shared/unknown overlay the map shows (index into its sites; 0 = the best). */
    var siteFinderPick by mutableStateOf(0)
    /** The scan at the planned mast height, kept while the map shows a taller-mast what-if (toolkit pre-alpha). */
    var siteFinderPlanned by mutableStateOf<meshsurvey.core.plan.SiteFinder.Result?>(null)
    /** Toolkit Signal vs distance: open request, last site, and a distance band shown as a ring on the map. */
    var openSignalDistance by mutableStateOf(false)
    var signalDistanceSite by mutableStateOf<meshsurvey.core.model.KnownNode?>(null)
    var distanceBand by mutableStateOf<DistanceBand?>(null)
    /** Toolkit observed overlap: open request and the result shown on the map (A, B, both, neither). */
    var openOverlap by mutableStateOf(false)
    var overlap by mutableStateOf<OverlapShown?>(null)
    /** Site A to start the overlap with (from the repeater inspector). */
    var overlapA by mutableStateOf<meshsurvey.core.model.KnownNode?>(null)
    /** Request to open the repeater inspector for this node (map tap or screenshot). */
    var inspectSite by mutableStateOf<meshsurvey.core.model.KnownNode?>(null)
    /** Sheet level (0-2) for the square that [mapSelectAt] selects on a phone (screenshots). */
    var mapSelectLevel by mutableStateOf(0)
    /** Toolkit "Where should I go back?": open request and the saved revisit list (cached). */
    var openRevisit by mutableStateOf(false)
    var openRidgeFinder by mutableStateOf(false)
    var openReturnPass by mutableStateOf(false)
    var openTimeMachine by mutableStateOf(false)
    /** Propagation planner: open request, and whether it is offered at all (Settings; on unless switched off). */
    var openPlanner by mutableStateOf(false)
    var plannerEnabled by mutableStateOf(station.store.getMeta("planner.enabled") != "0")
    fun updatePlannerEnabled(on: Boolean) { plannerEnabled = on; station.store.setMeta("planner.enabled", if (on) "1" else "0") }
    /** Open the go-back list already set to "Along a trip" (screenshots). */
    var revisitAlongTrip = false
    var openLinkPlan by mutableStateOf(false)
    var openReadiness by mutableStateOf(false)
    /** "Want AI to look it over?" is open (with the diagnostics report when opened from Diagnostics). */
    var aiLookOver by mutableStateOf<AiAsk?>(null)
    /** The survey heads-up display is open (full screen, from the Live tab). */
    var hudOpen by mutableStateOf(false)
    /** Screenshots only: open "How far off is it?" as soon as the prediction legend appears. */
    var openPredCheck by mutableStateOf(false)
    /** Toolkit: the map's loaded prediction comparison (square size in metres, square key to class), for "Where should I go back?". */
    /** Toolkit: the map view's size in pixels, so a tool can use "the area on screen". */
    var mapViewPx by mutableStateOf<Pair<Float, Float>?>(null)
    var mapCompared by mutableStateOf<Pair<Int, Map<Long, meshsurvey.core.map.PredictionCompare.CellClass>>?>(null)
    /** Toolkit: predicted bands and measured squares side by side on the map, split by a draggable divider. */
    var predSwipe by mutableStateOf(false)
    /** Toolkit 4: the last ping's top three on the map, where it sits (0 left, 1 right, 2 bottom) and your local names for nodes. */
    var showLastPing by mutableStateOf(station.store.getMeta("toolkit.lastping") != "0")
    fun updateShowLastPing(on: Boolean) { showLastPing = on; station.store.setMeta("toolkit.lastping", if (on) "1" else "0") }
    var lastPingSpot by mutableStateOf(station.store.getMeta("toolkit.lastping.spot")?.toIntOrNull()?.coerceIn(0, 2) ?: 0)
    fun moveLastPing() { lastPingSpot = (lastPingSpot + 1) % 3; station.store.setMeta("toolkit.lastping.spot", lastPingSpot.toString()) }
    var aliases by mutableStateOf(meshsurvey.core.toolkit.LastPing.decode(station.store.getMeta(meshsurvey.core.toolkit.LastPing.META_ALIASES)))
    /** Screenshots only: probe results and the time to show on the last-ping card in place of the radio's. */
    var lastPingDemo by mutableStateOf<List<meshsurvey.core.probe.ProbeResult>?>(null)
    var lastPingDemoNow: Long? = null
    /** Last "Plan a link" result (toolkit section 5): the screen reopens on it. */
    var linkPlan by mutableStateOf<meshsurvey.core.plan.LinkPlan.Result?>(null)
    var openTripReview by mutableStateOf(false)
    /** Open Trip review straight on the newest trip (after Finish, and for screenshots). */
    var tripReviewFirst by mutableStateOf(false)
    var revisitCache by mutableStateOf<List<Pair<Double, Double>>?>(null)
    /** Sites saved for a field check, read from the local database on first use (toolkit M2A); null until read. */
    var savedSitesCache by mutableStateOf<List<meshsurvey.core.plan.SavedSite>?>(null)
    /** Opens Predictions straight into "Predict on this device" (screens render, deep links). */
    var openDevicePrediction by mutableStateOf(false)
    /** Set by the test wizard: which automated session type the Device A controls show first. */
    var wizardKind by mutableStateOf<meshsurvey.core.abtest.AdaptiveKind?>(null)
    /** Set by the test wizard: show the side-by-side comparison even before a second radio is connected. */
    var wizardRadios by mutableStateOf(false)
    /** The current dual-radio run of each protocol pair, by protocol tag (score counts from its start). */
    val dualRuns = androidx.compose.runtime.mutableStateMapOf<String, DualRun>()
    var dualChecklistOpen by mutableStateOf(false)
    /** Field Edition: the Compare demo (made-up radios) is open on the Compare page. */
    var compareDemo by mutableStateOf(false)
    /** Screenshots only: open radio A's details on the Compare demo. */
    var compareDetailsOpen = false
    /** Field Edition: the chat screen shows its made-up demo conversation. */
    var chatDemo by mutableStateOf(false)
    /** The open chat conversation (ChatInbox key, or "all:<channel>"), or null for the list. */
    var chatRoom by mutableStateOf<String?>(null)
    var adminDemo by mutableStateOf(false)
    /** Field Edition: Fleet health with made-up nodes and backups (demo and screenshots). */
    var fleetDemo by mutableStateOf(false)
    var observerDemo by mutableStateOf(false)
    /** Field Edition: this device as an always-on observer (uptime, packets per hour), sampled every 30 s. */
    val observerWatch = meshsurvey.core.toolkit.ObserverWatch(station.clock.wallMs())
    /** Bumped when favourite tools change, so the dashboard and sidebar redraw. */
    var favouritesVersion by mutableStateOf(0)
    /** Radios asking for their Bluetooth PIN during pairing (Windows), oldest first; several can wait when radios connect together. */
    val pinRequests = androidx.compose.runtime.mutableStateListOf<PinRequest>()
    /** The PIN request shown now. */
    val pinRequest: PinRequest? get() = pinRequests.firstOrNull()
    /** The Settings dialog is open. Opened from the top bar (every tab but the map), the map's own button, or Radios. */
    var settingsOpen by mutableStateOf(false)
    /** Settings group to show open when the Settings dialog opens (screen renders). */
    var settingsFold: String? = null
    /** Lab experiment runs (A / B segments) of this app session. */
    val labSegments = androidx.compose.runtime.mutableStateListOf<meshsurvey.core.analysis.Lab.Segment>()
    /** Dark by default (Ranger in the pre-alpha toolkit build); stored with the app's settings on this device. */
    // Astra redesign (Dec 26): every install opens once in the new Standard theme; any theme can be picked again in Settings.
    var theme by mutableStateOf(if (station.store.getMeta("theme.astra") == null) ThemeMode.STANDARD.also { station.store.setMeta("theme.astra", "1"); station.store.setMeta("theme", it.name) }
        else ThemeMode.restore(station.store.getMeta("theme"), meshsurvey.core.toolkit.BuildVariant.fieldEdition))
    fun updateTheme(t: ThemeMode) { theme = t; station.store.setMeta("theme", t.name) }
    /** Signal colours (toolkit): kept on this device; [meshsurvey.core.map.Scales] draws with it. Read in the map overlay so it redraws. */
    var signalPalette by mutableStateOf(
        if (meshsurvey.core.toolkit.BuildVariant.fieldEdition && station.store.getMeta("toolkit.palette") == "safe")
            meshsurvey.core.map.SignalPalette.COLOUR_SAFE else meshsurvey.core.map.SignalPalette.STANDARD
    ).also { meshsurvey.core.map.Scales.palette = it.value }
    fun updateSignalPalette(p: meshsurvey.core.map.SignalPalette) {
        signalPalette = p; meshsurvey.core.map.Scales.palette = p
        station.store.setMeta("toolkit.palette", if (p == meshsurvey.core.map.SignalPalette.COLOUR_SAFE) "safe" else "standard")
    }
    /** Keep the screen on while the app is in front (Android; for drives). Off by default; stored with the app's settings. */
    /** Windows sidebar: null = automatic (collapsed in narrow windows), otherwise the user's last choice (remembered). */
    var sidebarCollapsed by mutableStateOf(station.store.getMeta("sidebar")?.let { it == "collapsed" })
    fun updateSidebar(collapsed: Boolean) { sidebarCollapsed = collapsed; station.store.setMeta("sidebar", if (collapsed) "collapsed" else "expanded") }
    /** Windows: Map and live receptions side by side (remembered; used only when the window is wide enough). */
    var splitView by mutableStateOf(station.store.getMeta("split_view") == "1")
    fun updateSplitView(on: Boolean) { splitView = on; station.store.setMeta("split_view", if (on) "1" else "0") }
    /** Windows named workspaces (toolkit M2): your own, the last one applied, and a counter that re-reads the split share. */
    fun ownWorkspaces() = meshsurvey.core.toolkit.Workspaces.decode(station.store.getMeta("workspaces"))
    fun setOwnWorkspaces(l: List<meshsurvey.core.toolkit.Workspaces.Workspace>) = station.store.setMeta("workspaces", meshsurvey.core.toolkit.Workspaces.encode(l))
    var workspaceName by mutableStateOf(station.store.getMeta("workspace_current"))
    var workspaceRev by mutableStateOf(0)
    /** Sets where you look only: never starts or stops a radio, recording or test. */
    fun applyWorkspace(w: meshsurvey.core.toolkit.Workspaces.Workspace) {
        updateSplitView(w.split)
        station.store.setMeta("split_frac", w.splitFrac.toString())
        mapFilter = mapFilter.copy(style = w.style, showKnown = w.showKnown)
        Tab.entries.firstOrNull { it.name == w.tab }?.let { tabRequest = it }
        workspaceName = w.name; station.store.setMeta("workspace_current", w.name)
        workspaceRev++
    }
    /** Screen renders only: open the packet at this row of the Windows packet table on first draw. */
    var monitorSelectRow: Int? = null
    /** Field Edition first-run welcome: shown until finished or skipped once on this device. */
    var showWelcome by mutableStateOf(meshsurvey.core.toolkit.BuildVariant.fieldEdition && station.store.getMeta("toolkit.welcome") != "seen")
    /** Toolkit 4: sound and vibration when a radio's link drops or comes back (off unless turned on). */
    var linkCues by mutableStateOf(station.store.getMeta("toolkit.linkcues") == "1")
    fun updateLinkCues(on: Boolean) { linkCues = on; station.store.setMeta("toolkit.linkcues", if (on) "1" else "0") }
    /**
     * The first-launch galaxy (not in the Field Edition, which has its own start-up). Marked seen as soon as it starts, so it never
     * plays twice, not even when turning a phone rebuilds the screen halfway through. Settings can play it again.
     */
    /** Visual detail (Settings > Appearance) and the Show more GUI layers on Compare and Link test. Presentation only. */
    var visual by mutableStateOf(meshsurvey.ui.instruments.VisualSettings.load(station.store.getMeta("visual.settings")))
    fun saveVisual(v: meshsurvey.ui.instruments.VisualSettings) { visual = v; station.store.setMeta("visual.settings", v.text()) }
    /** Field instrument views (radio rack, waterfall, arena, polar study, HUD): which show, and the drawing quality. Presentation only. */
    var instruments by mutableStateOf(meshsurvey.ui.instruments.InstrumentPrefs.load(station.store.getMeta("instruments.settings")))
    fun saveInstruments(p: meshsurvey.ui.instruments.InstrumentPrefs) { instruments = p; station.store.setMeta("instruments.settings", p.text()) }
    /** The device's reduced-motion setting, or Motion off / Minimal in Visual detail. */
    val reducedMotion: Boolean get() = platform.reducedMotion || !visual.animate(reducedMotion = false, foreground = true)
    var showOrbitIntro by mutableStateOf(!meshsurvey.core.toolkit.BuildVariant.fieldEdition && station.store.getMeta("intro.orbit") != "seen" && visual.intro)
    fun orbitIntroStarted() = station.store.setMeta("intro.orbit", "seen")
    fun replayOrbitIntro() { showOrbitIntro = true }
    /** Settings > Quick checks: sample frames to vote Looks right or Something's off. Votes stay on this device. */
    var quickChecksOpen by mutableStateOf(false)
    /** Settings > Node builder preview (pre-alpha): a part model loaded from this device. Never touches a radio. */
    var nodeBuilderOpen by mutableStateOf(false)
    fun quickCheckResults() = meshsurvey.ui.quick.QuickChecks.decode(station.store.getMeta("qc.results"))
    fun saveQuickCheck(r: meshsurvey.ui.quick.QuickChecks.Result) = station.store.setMeta("qc.results",
        meshsurvey.ui.quick.QuickChecks.encode(meshsurvey.ui.quick.QuickChecks.record(quickCheckResults(), r)))
    var keepScreenOn by mutableStateOf(station.store.getMeta("keep_screen_on") == "1")
    fun updateKeepScreenOn(on: Boolean) { keepScreenOn = on; station.store.setMeta("keep_screen_on", if (on) "1" else "0") }
    private val reportedDrawErrors = HashSet<String>()
    /** Map drawing failures go to the event log once each (they are bugs to report, not to hide). */
    fun reportDrawError(e: Throwable) {
        val key = "${e::class.simpleName}: ${e.message}".take(200)
        if (reportedDrawErrors.add(key)) engine.event("Map drawing error (layer skipped, please report): $key")
    }

    /** Parsed coverage predictions by stored id (parsing a large GeoJSON on every map refresh would be wasteful). */
    private val predictionCache = HashMap<Long, meshsurvey.core.map.PredictionMap?>()
    fun prediction(id: Long): meshsurvey.core.map.PredictionMap? = predictionCache.getOrPut(id) {
        engine.store.predictionGeoJson(id)?.let { meshsurvey.core.map.PredictionMap.parse(it, "prediction").first }
    }
    fun forgetPrediction(id: Long) { predictionCache.remove(id) }

    private val placesLazy by lazy { platform.loadPlaces() }

    /** Community contributions (real data only: the station's real database, never the simulation database). */
    val contributions by lazy { meshsurvey.core.community.Contributions(station.store, station.primary.appVersion) }
    var communityStatus by mutableStateOf("")
    /**
     * The one observable copy of the community settings shared by every settings view (Settings → Community, the zone editor, the
     * contribution dialog). Separate remembered copies used to overwrite each other's newer choices (audit COM-02), which could
     * switch a sharing choice back on.
     */
    var shareSettings by mutableStateOf(contributions.settings); private set
    fun updateShare(n: meshsurvey.core.community.ShareSettings) { contributions.update(n); shareSettings = n }
    /** Manual community-map refresh requests (Legend → Refresh), and what the map last reported. */
    var communityRefresh by mutableStateOf(0)
    var communityRefreshSeen = 0
    var communityMapInfo by mutableStateOf("")
    /**
     * App-wide offline mode (persisted): map tiles only from the cache or local files, and no community requests (map download,
     * upload, withdrawal, report). Saved community squares and local data stay visible; radio connections are not affected.
     */
    var offlineMode by mutableStateOf(false); private set
    fun updateOfflineMode(on: Boolean) {
        offlineMode = on; contributions.offline = on
        TerrainFetch.enabled = terrainAuto && !on
        tiles.offlineOnly = on; tiles.clearMemory()
        reliefTiles.offlineOnly = on; reliefTiles.clearMemory()
    }
    /** Field Edition: map areas saved for use with no signal, and the one download running at a time. */
    val firmwareUpdates by lazy { FirmwareManager(platform, { station.clock.wallMs() }, scope) }
    val netSim by lazy { NetSimManager(platform, { station.store.getMeta(it) }, { k, v -> station.store.setMeta(k, v) }, { station.store.knownNodes() }, scope) }
    val offlineMaps by lazy { OfflineMapManager(platform, { station.store.getMeta(it) }, { k, v -> station.store.setMeta(k, v) }, scope) }
    /** Hill shading over the map (Field Edition layer), remembered between launches. */
    val reliefTiles by lazy { TileLoader(platform, scope).also { it.urlTemplate = RELIEF_URL; it.attribution = "Relief: USGS The National Map"; it.offlineOnly = offlineMode } }
    var showRelief by mutableStateOf(false); private set
    fun updateRelief(on: Boolean) { showRelief = on; station.store.setMeta("map_relief", if (on) "1" else "0") }
    /** Field Edition: recent packets drawn as moving lines from the node that sent them to where you heard them. */
    var showPacketPaths by mutableStateOf(true)
    /** Streets or satellite: remembered between launches. */
    fun useBaseMap(b: BaseMap) { tiles.use(b); station.store.setMeta("base_map", b.name) }
    /** Download a missing terrain tile when a tool needs it (on unless switched off; never in offline mode). */
    var terrainAuto by mutableStateOf(true); private set
    fun updateTerrainAuto(on: Boolean) {
        terrainAuto = on; station.store.setMeta("terrain_auto", if (on) "1" else "0"); TerrainFetch.enabled = on && !offlineMode
    }
    init {
        offlineMode = contributions.offline
        terrainAuto = station.store.getMeta("terrain_auto") != "0"
        TerrainFetch.enabled = terrainAuto && !offlineMode
        tiles.offlineOnly = offlineMode
        station.store.getMeta("base_map")?.let { n -> BaseMap.entries.firstOrNull { it.name == n } }?.let { tiles.use(it) }
        showRelief = station.store.getMeta("map_relief")?.let { it == "1" } ?: meshsurvey.core.toolkit.BuildVariant.fieldEdition
        // The map opens with community coverage shown (view only; nothing is uploaded), unless the user turned the layer off. Saved Off,
        // Custom and legacy-sheet choices keep it off until the user turns it on, so an upgrade never starts contacting a server the
        // user chose earlier. See CommunityLayer.
        mapFilter = mapFilter.copy(showCommunity = meshsurvey.core.community.CommunityLayer.startsOn(
            station.store.getMeta(meshsurvey.core.community.CommunityLayer.META_KEY), contributions.settings))
    }
    /** Turns the map's Community squares layer on or off and remembers the choice between launches. */
    fun setCommunityLayer(on: Boolean) {
        mapFilter = mapFilter.copy(showCommunity = on)
        station.store.setMeta(meshsurvey.core.community.CommunityLayer.META_KEY, meshsurvey.core.community.CommunityLayer.saved(on))
    }
    /** Session waiting for the end-of-session "contribute?" prompt. */
    var promptSession by mutableStateOf<String?>(null)
    /** Session whose debrief opens by itself after the recording ended (spec item 25; off with the debrief's own tickbox). */
    var debriefSession by mutableStateOf<String?>(null)
    fun localDay(ms: Long) = platform.formatDateTime(ms).take(10)
    fun ownNodes(): Set<Long> = station.receivers.value.mapNotNull { it.radio.info.myNodeNum }.toSet()
    /** Uploads or resumes one session; blocking network, so call from a background coroutine. */
    fun uploadSession(id: String): String = contributions.upload(id, ::localDay, ownNodes(), station.clock.wallMs()) { u, b -> platform.httpPost(u, b) }
        .also { m -> communityStatus = m; engine.event("Community: $m") }
    /** Offline place names, loaded once on first use (call off the UI thread). */
    fun places(): meshsurvey.core.history.Places? = placesLazy
    /** The start panel stays open until a radio is connected and the user picked what to do. */
    var startOpen by mutableStateOf(true)

    fun startGps(opt: GpsOption, manual: Triple<Double, Double, Double?>? = null) {
        platform.stopGps()
        station.sources.onSourceFix = null
        station.receivers.value.forEach { it.radioGps.stop() }
        if (gpsOption?.id != opt.id) station.clearFix()       // nothing from the previous source is attached to new data (MET-11)
        gpsOption = opt
        // The station has one position; it applies to every connected radio. Radio GPS uses the selected radio's GPS
        // (or the first radio that reports a position).
        if (opt.id == RADIO_GPS_ID) {
            val src = engine.takeIf { it.radioPosition.value != null } ?: station.receivers.value.firstOrNull { it.radioPosition.value != null } ?: engine
            radioGpsEngine = src
            src.radioGps.start({ station.onFix(it) }, { gpsStatus = (if (station.receivers.value.size > 1) "${src.radioLabel()}: " else "") + it })
        } else if (opt.id.startsWith(SOURCE_GPS_PREFIX)) {
            // A running passive GPS source (Settings > Radios and sources > Other sources): only its fixes are used.
            val srcId = opt.id.removePrefix(SOURCE_GPS_PREFIX)
            gpsStatus = "Waiting for a fix from ${opt.label.removePrefix("External GPS source: ")}"
            station.sources.onSourceFix = { id, f ->
                if (id == srcId) {
                    station.onFix(meshsurvey.core.model.Fix(f.lat, f.lon, f.accuracyM, f.altitudeM, f.wallMs, station.clock.monotonicMs(),
                        meshsurvey.core.model.FixSource.NMEA_SERIAL))
                    gpsStatus = "Fix from the external GPS source" + (f.satellites?.let { ", $it satellites" } ?: "")
                }
            }
        } else platform.startGps(opt, manual, { station.onFix(it) }, { gpsStatus = it })
    }

    /**
     * Running passive sources that deliver receiver positions, offered as position sources. A UDP source takes datagrams from
     * any sender on the network, so it says so (review S4).
     */
    fun sourceGpsOptions(): List<GpsOption> = station.sources.statuses.value
        .filter { meshsurvey.core.sources.SourceCapability.GPS_FIX in it.declared }
        .map { GpsOption(SOURCE_GPS_PREFIX + it.id, "External GPS source: ${it.label}" +
            if (it.transport == meshsurvey.core.sources.SourceTransport.UDP) " (any device on this network can send to it)" else "") }

    /** The radio whose GPS is the station position (when radio GPS is chosen). */
    var radioGpsEngine: SurveyEngine? = null

    fun stopGps() { platform.stopGps(); station.sources.onSourceFix = null; station.receivers.value.forEach { it.radioGps.stop() }; station.clearFix(); gpsOption = null; gpsStatus = "GPS off" }

    /** Disconnects the selected radio; additional radios are removed, the first one stays as the empty slot. */
    fun disconnectSelected() {
        val e = engine
        connectedOption.remove(e)
        station.removeReceiver(e)
        if (e !== station.primary) engine = station.receivers.value.lastOrNull { it.connectionWanted.value } ?: station.primary
        // The station position came from this radio's GPS: don't keep logging without position (review FN-09). Another radio
        // that reports a position takes over; otherwise position is off and the user sees it.
        if (gpsOption?.id == RADIO_GPS_ID && radioGpsEngine === e) {
            val other = station.receivers.value.firstOrNull { it !== e && it.radioPosition.value != null }
            if (other != null) { radioGpsEngine = null; startGps(gpsOption!!) } else stopGps()
        }
    }
}

/**
 * @param runTickLoop true when the UI owns the engine's 1 Hz tick (desktop). Android runs the
 * tick from its Application/foreground service instead so logging survives the activity.
 */
@Composable
fun MeshSurveyApp(station: Station, platform: PlatformServices, runTickLoop: Boolean, initialTab: Tab? = null,
                  /** Community auto-upload loop (needs the user's standing permission too). Off only for screen renders. */
                  allowAutoUpload: Boolean = true,
                  initialSettings: Boolean = false,
                  /** Overrides the platform's layout family (screen renders draw the Android layout on desktop). */
                  uiVariant: UiVariant? = null,
                  /** Screen renders: draw the Field Edition start-up at this point (0..1) instead of running it. */
                  introAt: Float? = null,
                  onModel: (UiModel) -> Unit = {}) {
    val variant = uiVariant ?: platform.uiVariant
    val phone = variant == UiVariant.ANDROID
    val scope = rememberCoroutineScope()
    val model = remember { UiModel(station, platform, scope).also(onModel) }
    val engine = model.engine
    meshsurvey.ui.review.ReviewDataEffect(model)
    // First screen: Setup until a radio is connected, then the map.
    var tab by remember { mutableStateOf(initialTab ?: if (station.anyWanted()) homeTab else Tab.SETUP) }
    // Where a child screen (Compare radios, Link test, Lab) was opened from, so Back returns there.
    var childFrom by remember { mutableStateOf<Tab?>(null) }
    fun openTab(t: Tab) {
        if (t.isChild && !tab.isChild) childFrom = tab
        if (!t.isChild) childFrom = null
        tab = t
    }
    LaunchedEffect(model.tabRequest) { model.tabRequest?.let { openTab(it); model.tabRequest = null } }
    remember { if (initialSettings) model.settingsOpen = true; 0 }   // before the first frame (screenshots open it directly)
    // Bluetooth pairing asks for the PIN only when the radio wants one (Windows; Android shows its own dialog)
    androidx.compose.runtime.DisposableEffect(platform) {
        platform.setPinPrompt { radio, answer ->
            val req = PinRequest(radio, answer)
            model.pinRequests.add(req)
            val close: () -> Unit = { model.pinRequests.removeAll { it === req } }
            close
        }
        onDispose { platform.setPinPrompt(null) }
    }

    // 1 Hz engine tick (heartbeats, test scheduling, ACK timeouts, simulator) on the UI thread.
    if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) ObserverAutoConnect(model)
    if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) LaunchedEffect(model) {
        while (true) {
            runCatching {
                val rs = station.receivers.value
                model.observerWatch.sample(station.clock.wallMs(), rs.any { it.radioStatus.value.state == meshsurvey.core.radio.RadioState.READY },
                    rs.sumOf { it.stats.value.logged })
            }
            delay(30_000)
        }
    }
    if (runTickLoop) LaunchedEffect(Unit) {
        while (true) { delay(1000); try { station.tick() } catch (e: Exception) { /* Station.tick isolates each radio; this is the last backstop so the loop never ends */ } }
    }

    // Background logging stays on while any radio is connected; radio GPS is picked up from whichever radio reports a position.
    LaunchedEffect(Unit) {
        var last: Boolean? = null
        while (true) {
            val any = station.anyWanted()
            if (any != last) { platform.onSurveyActive(any); last = any }
            if (model.gpsOption == null && station.receivers.value.any { it.radioPosition.value != null }) model.startGps(RADIO_GPS_OPTION)
            delay(1000)
        }
    }
    LaunchedEffect(Unit) { if (model.gpsOption == null) platform.defaultGps()?.let { model.startGps(it) } }
    // End of a real session: offer to contribute it (only if the user wants to be asked and it has not been decided).
    val receiversNow by station.receivers.collectAsState()
    receiversNow.filter { !station.isSimulated(it) }.forEach { e -> androidx.compose.runtime.key(e) {
        val ended by e.lastEndedSession.collectAsState()
        LaunchedEffect(ended) {
            val id = ended ?: return@LaunchedEffect
            val c = model.contributions
            if (c.settings.destination != meshsurvey.core.community.Destination.OFF && c.settings.promptAfterSession && !c.settings.autoUploadActive &&
                c.status(id) == null && model.promptSession == null) model.promptSession = id
        }
        // The engine keeps its last ended session for the whole process, so remember which ones were shown: reopening the app
        // must not open an old debrief again.
        LaunchedEffect(ended) {
            val id = ended ?: return@LaunchedEffect
            val shown = station.store.getMeta(meshsurvey.ui.fieldviews.DEBRIEF_SHOWN_KEY)?.split(',').orEmpty()
            if (meshsurvey.ui.fieldviews.debriefAuto(model) && id !in shown) {
                station.store.setMeta(meshsurvey.ui.fieldviews.DEBRIEF_SHOWN_KEY, (shown + id).takeLast(8).joinToString(","))
                model.debriefSession = id
            }
        }
    } }
    // Auto-upload (only when the user gave the standing permission in Settings), off the UI thread. Independent of who
    // ticks the engine: on Android a service ticks it, and this loop used to never start there (audit GUI-04).
    // Manual-only in this version (ShareSettings.AUTOMATIC_UPLOADS_ENABLED = false): the loop is not started at all, so neither an
    // earlier standing permission nor a scheduled retry can post in the background.
    if (allowAutoUpload && meshsurvey.core.community.ShareSettings.AUTOMATIC_UPLOADS_ENABLED) LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            // only with the user's standing permission; one session per minute at most, failed ones wait for their retry time
            model.contributions.autoCandidates(station.clock.wallMs()).firstOrNull()?.let { id ->
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { model.uploadSession(id) }
            }
        }
    }
    // No position source chosen (typical for a Windows base station) and the radio knows where it is:
    // use the radio's own position automatically. Android keeps the phone GPS, which suits driving.

    val systemDark = isSystemInDarkTheme()
    val appDark = model.theme.isDark(systemDark)
    LaunchedEffect(appDark) { platform.setDarkSystemBars(appDark) }
    LaunchedEffect(model.keepScreenOn) { platform.setKeepScreenOn(model.keepScreenOn) }
    if (meshsurvey.core.toolkit.BuildVariant.fieldEdition && model.linkCues) LinkCueWatcher(model)
    MeshSurveyTheme(model.theme, systemDark) {
        // Astra's themes draw signal squares in the pack's colours (same band edges); Colour-safe still wins when chosen.
        meshsurvey.core.map.Scales.palette = if (Ax.on && model.signalPalette == meshsurvey.core.map.SignalPalette.STANDARD)
            meshsurvey.core.map.SignalPalette.SURVEY else model.signalPalette
        // tapping anywhere outside a text field closes the on-screen keyboard (taps on buttons etc. still go to them)
        val focus = androidx.compose.ui.platform.LocalFocusManager.current
        Surface(Modifier.fillMaxSize().fieldBackdrop().pointerInput(Unit) {
            detectTapGestures(onTap = { focus.clearFocus() }) }, color = if (Field.on) Color.Transparent else MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface) {
          // stay clear of the status bar, navigation/gesture bar, display cutout and on-screen keyboard (zero on desktop)
          BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing)) {
           // Phone-width layout below 600 dp (Android phones, narrow desktop windows): fewer labels, panels collapsed.
           CompositionLocalProvider(LocalCompact provides (phone || maxWidth < 600.dp), LocalPlatform provides platform, LocalUiVariant provides variant,
               LocalQuality provides model.instruments.quality) {
            if (model.showWelcome) WelcomeDialog(model)
            // Android Back: sheets and dialogs close themselves first (their own handlers are innermost); then a child screen
            // returns to where it was opened from, another tab returns to the Map, and Back on the Map leaves the app.
            PlatformBackHandler(enabled = phone && tab != homeTab) {
                if (tab.isChild) { tab = childFrom ?: homeTab; childFrom = null } else tab = homeTab
            }
            // Windows: a collapsible sidebar on the left (it replaced the bottom tab row) and, when wide enough, the optional
            // Map + live split view. Android keeps its bottom bar and layouts unchanged.
            val sidebar = !phone
            val collapsed = sidebarCollapsed(model, maxWidth)
            val splitAllowed = sidebar && maxWidth - (if (collapsed) 76.dp else if (Ax.on) AX_SIDEBAR_WIDTH else 212.dp) >= SPLIT_MIN_WIDTH
            val split = splitAllowed && model.splitView && (tab == Tab.MAP || tab == Tab.MONITOR)
            Row(Modifier.fillMaxSize()) {
            if (sidebar) DesktopSidebar(model, tab, collapsed, splitAllowed) { openTab(it) }
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val areaW = maxWidth; val areaH = maxHeight
            // the content area decides phone-width layouts on Windows (the sidebar takes part of the window)
            CompositionLocalProvider(LocalCompact provides (phone || maxWidth < 600.dp)) {
            Column(Modifier.fillMaxSize()) {
                if (meshsurvey.core.toolkit.BuildVariant.toolkitPrealpha) PrealphaRibbon()
                // The map gets the whole screen: its status shows as a small pill on the map instead of the top bar.
                // Settings is on the top bar of every tab on phones, in the sidebar on Windows, and on the map's own button row.
                val ax = Ax.on && phone
                // Astra L01: a phone on its side gets one header row and no bottom bar; the map shares the screen with live packets
                val axLand = ax && axLandscape(areaW, areaH)
                if (axLand) AxLandHeader(model, tab, onBack = if (tab.isChild) ({ tab = childFrom ?: homeTab; childFrom = null }) else null) { openTab(it) }
                else if (ax) {
                    // Astra: the 40 dp status strip on every page (its right key becomes STOP NOW while this app sends), then the
                    // page title; the map keeps its whole area under the strip.
                    AxStatusStrip(model)
                    val sub = axShellSub
                    if (sub != null) AxPageHeader(sub.title, onBack = sub.onBack, sub = sub.sub) {
                        AxIconButton("settings", "Settings") { model.settingsOpen = true }
                    }
                    else if (tab != Tab.MAP) AxPageHeader(axTitle(tab), logo = tab == Tab.HOME,
                        onBack = if (tab.isChild) ({ tab = childFrom ?: homeTab; childFrom = null }) else null) {
                        AxIconButton("settings", "Settings") { model.settingsOpen = true }
                    }
                    AxGapBanner(model)
                }
                // Astra on Windows (W01): the context header (breadcrumb, logging, clock, transmit key, theme) on every page
                else if (Ax.on && sidebar) { AxDesktopHeader(model, tab); AxGapBanner(model) }
                else if (tab != Tab.MAP || split) TopBar(model, onSettings = { model.settingsOpen = true }.takeIf { !sidebar })
                // The map's mode bar has its own big STOP while this app is sending; this slim one is for a live Dual run.
                else if (dualRunLive(model)) Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) { TopStop(model) }
                TerrainFetchNote()
                PresetBanner(model)
                BackgroundNotice(platform)
                SilenceNotice(model)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                  CompositionLocalProvider(LocalAxShellHeader provides (ax && !axLand)) {
                    if (split) SplitMapLive(model) else when (tab) {
                        Tab.HOME -> DashboardScreen(model)
                        Tab.SETUP -> SetupScreen(model, onSettings = { model.settingsOpen = true }) { t, role ->
                            role?.let { engine.ab.setRole(it) }
                            openTab(t)
                        }
                        Tab.MAP -> if (axLand) AxLandMapLive(model) else MapScreen(model)
                        Tab.MONITOR -> if (fieldPhoneComms()) Column { CommsSwitch(model, Tab.MONITOR); Box(Modifier.weight(1f)) { MonitorScreen(model) } }
                            else MonitorScreen(model)
                        Tab.HISTORY -> HistoryScreen(model)
                        Tab.TEST -> TestScreen(model)
                        Tab.PINGS -> PingsScreen(model)
                        Tab.LAB -> LabScreen(model)
                        Tab.DUAL -> DualScreen(model)
                        Tab.CHAT -> if (fieldPhoneComms()) Column { CommsSwitch(model, Tab.CHAT); Box(Modifier.weight(1f)) { ChatScreen(model) } }
                            else ChatScreen(model)
                        Tab.ADMIN -> NodeAdminScreen(model)
                        Tab.RF -> RfCalcScreen(model)
                        Tab.FLEET -> FleetScreen(model)
                        Tab.OBSERVER -> ObserverScreen(model)
                        Tab.ROUTES -> RoutesScreen(model)
                        Tab.TOPOLOGY -> TopologyScreen(model)
                        Tab.ACTIVE_PREVIEW -> ActivePreviewScreen(model)
                        Tab.SOLAR -> SolarScreen(model)
                        Tab.DEPLOYMENTS -> DeploymentsScreen(model)
                        Tab.DIAGNOSTICS -> DiagnosticsScreen(model)
                        Tab.OFFLINE_MAPS -> OfflineMapsScreen(model)
                        Tab.NETSIM -> NetSimScreen(model)
                        Tab.FIRMWARE -> FirmwareScreen(model)
                        Tab.PROJECTS -> meshsurvey.ui.projects.ProjectsScreen(model)
                    }
                  }
                }
                if (phone && !axLand) PhoneNavBar(model, tab) { openTab(it) }
            }
            }
            }
            }
            if (model.settingsOpen) SettingsDialog(model) { model.settingsOpen = false }
            model.aiLookOver?.let { ask -> AiLookOverDialog(model, ask) { model.aiLookOver = null } }
            if (model.hudOpen) HudScreen(model) { model.hudOpen = false }
            model.pinRequest?.let { req -> PinDialog(req) { model.pinRequests.removeAll { it === req } } }
            model.promptSession?.let { id -> ContributionDialog(model, id, afterSession = true) { model.promptSession = null } }
            if (model.promptSession == null) model.debriefSession?.let { id -> meshsurvey.ui.fieldviews.SurveyDebriefDialog(model, id) { model.debriefSession = null } }
            // Field Edition start-up sequence, once per launch (screen renders skip it unless asked for a still frame)
            // (process-wide flag: turning an Android phone rebuilds the screen and must not replay it)
            var introOn by remember { mutableStateOf(introAt != null || (allowAutoUpload && !IntroOnce.shown)) }
            if (Field.on && introOn) StartupIntro("${engine.edition} ${engine.appVersion}", introAt) { introOn = false; IntroOnce.shown = true }
            // First launch: a short turning galaxy over the first screen, or one still frame when the system asks for less
            // motion. Not in screen renders.
            if (!Field.on && allowAutoUpload && model.showOrbitIntro) {
                LaunchedEffect(Unit) { model.orbitIntroStarted() }
                FirstOrbit(model.reducedMotion) { model.showOrbitIntro = false }
            }
            if (model.quickChecksOpen) QuickChecksOverlay(model) { model.quickChecksOpen = false }
            if (model.nodeBuilderOpen) {
                PlatformBackHandler(true) { model.nodeBuilderOpen = false }
                meshsurvey.ui.builder.NodeBuilderPreviewPage(model.platform, model.station.store,
                    LocalUiVariant.current == UiVariant.ANDROID, { model.station.clock.wallMs() }, { p -> model.engine.saveProfile(p) },
                    { model.engine.nodes.value }, { model.engine.radio.info.myNodeNum }) { model.nodeBuilderOpen = false }
            }
           }
          }
        }
    }
}

private object IntroOnce { var shown = false }

/** Settings > Quick checks over the whole window. Back closes it. */
@Composable
private fun QuickChecksOverlay(model: UiModel, onClose: () -> Unit) {
    var saved by remember { mutableStateOf(model.quickCheckResults()) }
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    PlatformBackHandler(true) { onClose() }
    meshsurvey.ui.quick.QuickChecksPage(model.engine.appVersion, model.platform.platformName, model.reducedMotion,
        LocalUiVariant.current == UiVariant.ANDROID, saved,
        onSave = { model.saveQuickCheck(it); saved = model.quickCheckResults() },
        now = { model.station.clock.wallMs() },
        onCopy = { clip.setText(androidx.compose.ui.text.AnnotatedString(it)) },
        onClose = onClose)
}

/**
 * Always-visible mark of the pre-alpha toolkit build (its own data, no uploads, no updates), so a screenshot or a glance can
 * never be mistaken for the stable app.
 */
@Composable
fun PrealphaRibbon() {
    val ink = Color(0xFF141812)
    Row(Modifier.fillMaxWidth().background(Color(0xFFFFC26A)).drawBehind {
            // hazard stripes at the left end, like the tape on test equipment
            val w = 26.dp.toPx(); val step = 7.dp.toPx()
            clipRect(0f, 0f, w, size.height) {
                var x = -size.height
                while (x < w) { drawLine(ink, androidx.compose.ui.geometry.Offset(x, size.height), androidx.compose.ui.geometry.Offset(x + size.height, 0f), 3.dp.toPx()); x += step }
            }
        }.padding(start = 34.dp, end = 10.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(meshsurvey.core.toolkit.BuildVariant.TOOLKIT_LABEL, color = ink, fontSize = 12.sp, fontWeight = FontWeight.Bold,
            fontFamily = MonoFamily, letterSpacing = 0.6.sp, maxLines = 1, softWrap = false)
        Text("  ·  experimental · separate data · no uploads", color = ink, fontSize = 11.sp, maxLines = 1, fontFamily = MonoFamily,
            softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/**
 * Android phone bar: Map, Live, History, Radios, Tools. Tools opens a short menu (Compare radios, Link test, Lab); the
 * open child screen highlights Tools.
 */
@Composable
private fun PhoneNavBar(model: UiModel, tab: Tab, onOpen: (Tab) -> Unit) {
    var tools by remember { mutableStateOf(false) }
    // Field Edition: Tools opens the searchable, grouped list instead of the short menu.
    val fieldTools = meshsurvey.core.toolkit.BuildVariant.fieldEdition
    LaunchedEffect(model.openTools) { if (model.openTools) { tools = fieldTools; model.openTools = false } }
    if (fieldTools && tools) ToolsSheet(model) { tools = false }
    if (Ax.on) { AxNavBar(tab, onPick = { p -> val t = p.target; if (t == null) tools = !tools else { tools = false; onOpen(t) } }); return }
    if (Field.on) { FieldNavBar(tab, onPick = { p -> val t = p.target; if (t == null) tools = !tools else { tools = false; onOpen(t) } }); return }
    NavigationBar {
        PhoneTab.shown().forEach { p ->
            NavigationBarItem(selected = tab.phoneParent() == p,
                onClick = { val t = p.target; if (t == null) tools = !tools else { tools = false; onOpen(t) } },
                icon = {
                    Box {
                        when (p) {
                            PhoneTab.MAP -> TabIcon(Tab.MAP); PhoneTab.LIVE -> TabIcon(Tab.MONITOR); PhoneTab.HISTORY -> TabIcon(Tab.HISTORY)
                            PhoneTab.RADIOS -> TabIcon(Tab.SETUP); PhoneTab.TOOLS -> ToolsIcon()
                            PhoneTab.HOME -> TabIcon(Tab.HOME); PhoneTab.COMMS -> TabIcon(Tab.CHAT)
                        }
                        if (p == PhoneTab.TOOLS && !fieldTools) androidx.compose.material3.DropdownMenu(tools, onDismissRequest = { tools = false }) {
                            listOf(Triple(Tab.DUAL, "Compare radios", "Two radios side by side"),
                                Triple(Tab.TEST, "Link test", "Short tests to one radio you choose"),
                                Triple(Tab.PINGS, "Pings", "TX pings, discovery and traceroutes (MeshCore and Meshtastic)"),
                                Triple(Tab.LAB, "Lab", "Experimental analyses and features")).forEach { (t, title, sub) ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Column { Text(title, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (tab == t) FontWeight.Bold else null)
                                        Text(sub, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = Pal.muted) } },
                                    onClick = { tools = false; onOpen(t) }, modifier = Modifier.heightIn(min = Dimens.touch))
                            }
                        }
                    }
                },
                label = { Text(p.label, maxLines = 1, softWrap = false) })
        }
    }
}

/** Tools: four small squares. */
@Composable
internal fun ToolsIcon() {
    if (Field.on) { FieldIcon("tools"); return }
    val c = androidx.compose.material3.LocalContentColor.current
    androidx.compose.foundation.Canvas(Modifier.size(22.dp)) {
        val s = size.width * 0.36f; val g = size.width * 0.14f; val sw = size.width * 0.09f
        for (x in 0..1) for (y in 0..1) drawRoundRect(c, androidx.compose.ui.geometry.Offset(x * (s + g) + sw / 2, y * (s + g) + sw / 2),
            androidx.compose.ui.geometry.Size(s, s), androidx.compose.ui.geometry.CornerRadius(s * 0.25f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = sw))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopBar(model: UiModel, onSettings: (() -> Unit)?) {
    val engine = model.engine
    val radio by engine.radioStatus.collectAsState()
    val fix by engine.fix.collectAsState()
    val simulated = engine.source() == Source.SIMULATED || fix?.source == FixSource.SIMULATED
    val pal = LocalPalette.current
    val compact = LocalCompact.current
    val field = Field.on
    val hair = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    if (compact && field && onSettings != null) { CompactTopBar(model, onSettings); return }
    Row(Modifier.fillMaxWidth().then(if (field) Modifier.drawBehind {
            drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(pal.bar, pal.bar.copy(alpha = 0.92f))))
            drawLine(hair, androidx.compose.ui.geometry.Offset(0f, size.height - 1), androidx.compose.ui.geometry.Offset(size.width, size.height - 1), 1.dp.toPx())
        } else Modifier.background(pal.bar)).padding(horizontal = 10.dp, vertical = if (field) 8.dp else 6.dp), verticalAlignment = Alignment.CenterVertically) {
        // the side bar carries the wordmark on wide windows; the top bar carries it when there is no side bar
        if (field && onSettings != null) SvlWordmark(Modifier.padding(end = 14.dp), mark = if (compact) 30.dp else 34.dp, small = compact)
        // Status chips wrap onto a second line in narrow windows instead of running off the screen.
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // First in the bar (and in the chip row on narrow screens), from every tab, only while something can be stopped.
            TopStop(model, Modifier.align(Alignment.CenterVertically))
            if (!compact && !field) Text("MeshSurvey ${engine.edition.name.lowercase().replaceFirstChar { it.uppercase() }}", color = pal.onBar,
                fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.align(Alignment.CenterVertically))
            val receivers = activeReceivers(model)
            val pm1 by engine.radioMetrics.collectAsState()
            if (receivers.size <= 1) Chip(radioLabel(radio.state) + (if (radio.info.protocol == MeshProtocol.MESHCORE) " · MeshCore" else ""), radioColor(radio.state), pm1)
            else receivers.forEach { e -> androidx.compose.runtime.key(e) {
                val st by e.radioStatus.collectAsState()
                val pm by e.radioMetrics.collectAsState()
                // one chip per radio; ▸ marks the one shown in the screens below; tap to switch. On phones the tap area is
                // 48 dp tall (the chip itself stays small), so a thumb doesn't hit the chip next to it.
                Row(Modifier.then(if (compact) Modifier.minimumInteractiveComponentSize() else Modifier).background(radioColor(st.state), RoundedCornerShape(10.dp)).clickable { model.engine = e }
                    .padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text((if (e === engine) "▸ " else "") + "${e.radioLabel()} · ${radioLabel(st.state)}", color = Color.White, fontSize = 12.sp, maxLines = 1)
                    BatteryBadge(pm, Color.White)
                }
            } }
            Chip(gpsLabel(fix, engine, model), gpsColor(gpsState(fix, engine), model))
            if (simulated) Chip("SIMULATED", ChipColors.alarm)
            val rxOnly by model.station.shared.rxOnly.collectAsState()
            // Always visible: whether this app may transmit. Tap to change (with an explanation in Settings).
            var confirmTx by remember { mutableStateOf(false) }
            // Turning RX-only ON is immediate (safe); turning it OFF asks first (review TX-06). Experimental TX shows on the chip.
            val txLabel = if (rxOnly) "RX-only" else if (compact) "TX on" else "TX allowed"
            if (Field.on) FieldChip(txLabel, if (rxOnly) ChipColors.good else ChipColors.busy, null,
                Modifier.align(Alignment.CenterVertically).then(if (compact) Modifier.minimumInteractiveComponentSize() else Modifier)
                    .clickable { if (rxOnly) confirmTx = true else model.station.setRxOnly(true) })
            else Text(txLabel, color = Color.White,
                fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier.then(if (compact) Modifier.minimumInteractiveComponentSize() else Modifier).background(if (rxOnly) ChipColors.good else ChipColors.busy, RoundedCornerShape(10.dp))
                    .clickable { if (rxOnly) confirmTx = true else model.station.setRxOnly(true) }.padding(horizontal = 8.dp, vertical = 2.dp))
            if (confirmTx) androidx.compose.material3.AlertDialog(onDismissRequest = { confirmTx = false },
                title = { Text("Allow transmissions?") },
                text = { Text("The app may then send tests you start (and, if switched on in the Lab tab, experimental pings and answers). " +
                    "Passive logging never transmits.") },
                confirmButton = { TextButton(onClick = { model.station.setRxOnly(false); confirmTx = false }) { Text("Allow") } },
                dismissButton = { TextButton(onClick = { confirmTx = false }) { Text("Keep RX-only") } })
            val tx by engine.appTx.collectAsState()
            if (tx.count > 0) Chip("App sent ${tx.count}", ChipColors.busy)
        }
        // compact, so the bar is only as tall as its chips
        // A real button, not plain text: easy to spot and at least 48 dp to tap
        if (onSettings != null) FilledTonalButton(onClick = onSettings,
            modifier = Modifier.heightIn(min = if (compact) 48.dp else 36.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = if (compact) 12.dp else 14.dp, vertical = 2.dp)) {
            // drawn gear, not the ⚙ character: some Windows and Android fonts show that as an empty box or a colour emoji
            val fg = androidx.compose.material3.LocalContentColor.current
            if (compact) MapIconGlyph(MapIcon.GEAR, fg, Modifier.size(24.dp))
            else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MapIconGlyph(MapIcon.GEAR, fg, Modifier.size(18.dp)); Text("Settings", fontSize = 14.sp)
            }
        }
    }
}

/**
 * Phones: one slim row. The mark, then status lamps (each radio, GPS, transmit, simulated) as small coloured dots with a
 * few letters; tap them for the full status lines, to switch radio or to change transmit. Stop appears while something
 * can be stopped; the gear opens Settings.
 */
@Composable
private fun CompactTopBar(model: UiModel, onSettings: () -> Unit) {
    val engine = model.engine
    val fix by engine.fix.collectAsState()
    val pal = LocalPalette.current
    val simulated = engine.source() == Source.SIMULATED || fix?.source == FixSource.SIMULATED
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    val tx by engine.appTx.collectAsState()
    val receivers = activeReceivers(model)
    var details by remember { mutableStateOf(false) }
    var confirmTx by remember { mutableStateOf(false) }
    val hair = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    Row(Modifier.fillMaxWidth().background(pal.bar).drawBehind {
        drawLine(hair, androidx.compose.ui.geometry.Offset(0f, size.height - 1), androidx.compose.ui.geometry.Offset(size.width, size.height - 1), 1.dp.toPx())
    }.padding(start = 10.dp, end = 4.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SvlMark(Modifier.size(26.dp), MaterialTheme.colorScheme.onSurface, Field.style?.rx ?: MaterialTheme.colorScheme.primary)
        Box(Modifier.weight(1f)) {
            Row(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "Show status") { details = true },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (receivers.isEmpty()) Lamp(radioColor(engine.radioStatus.collectAsState().value.state), "NO RADIO")
                receivers.forEachIndexed { i, e -> androidx.compose.runtime.key(e) {
                    val st by e.radioStatus.collectAsState()
                    Lamp(radioColor(st.state), (if (receivers.size > 1) "${'A' + i}" else "RADIO") + if (e === engine && receivers.size > 1) "▸" else "")
                } }
                Lamp(gpsColor(gpsState(fix, engine), model), fix?.accuracyM?.let { "±${it.toInt()}m" } ?: if (fix == null) "NO GPS" else "GPS")
                Lamp(if (rxOnly) ChipColors.good else ChipColors.busy, if (rxOnly) "RX ONLY" else "TX OK")
                if (simulated) Lamp(ChipColors.alarm, "DEMO")
                if (tx.count > 0) Text("↑${tx.count}", fontFamily = MonoFamily, fontSize = 11.sp, color = Pal.muted)
            }
            DropdownMenu(details, { details = false }) {
                receivers.forEachIndexed { i, e ->
                    val st by e.radioStatus.collectAsState()
                    val pm by e.radioMetrics.collectAsState()
                    DropdownMenuItem(text = {
                        Column {
                            Text((if (e === engine) "▸ " else "") + "Radio ${'A' + i} · ${e.radioLabel()}", fontWeight = FontWeight.SemiBold)
                            Text(radioLabel(st.state) + (if (st.info.protocol == MeshProtocol.MESHCORE) " · MeshCore" else " · Meshtastic") +
                                (pm?.batteryLevel?.let { if (it > 100) " · external power" else " · battery $it %" } ?: ""), fontSize = 12.sp, color = Pal.muted)
                        }
                    }, onClick = { model.engine = e; details = false })
                }
                DropdownMenuItem(text = { Text(gpsLabel(fix, engine, model)) }, onClick = { details = false })
                DropdownMenuItem(text = {
                    Column {
                        Text(if (rxOnly) "Receive only" else "Tests you start may transmit", fontWeight = FontWeight.SemiBold)
                        Text(if (rxOnly) "Tap to allow tests you start to transmit" else "Tap to switch to receive only", fontSize = 12.sp, color = Pal.muted)
                    }
                }, onClick = { details = false; if (rxOnly) confirmTx = true else model.station.setRxOnly(true) })
                if (tx.count > 0) DropdownMenuItem(text = { Text("This app sent ${tx.count} packets") }, onClick = { details = false })
                if (simulated) DropdownMenuItem(text = { Text("Demo data: not from a real radio or GPS", color = ChipColors.alarm) }, onClick = { details = false })
            }
        }
        TopStop(model)
        androidx.compose.material3.IconButton(onClick = onSettings, modifier = Modifier.size(48.dp)) {
            MapIconGlyph(MapIcon.GEAR, MaterialTheme.colorScheme.onSurface, Modifier.size(24.dp))
        }
    }
    if (confirmTx) androidx.compose.material3.AlertDialog(onDismissRequest = { confirmTx = false },
        title = { Text("Allow transmissions?") },
        text = { Text("The app may then send tests you start (and, if switched on in the Lab tab, experimental pings and answers). " +
            "Passive logging never transmits.") },
        confirmButton = { TextButton(onClick = { model.station.setRxOnly(false); confirmTx = false }) { Text("Allow") } },
        dismissButton = { TextButton(onClick = { confirmTx = false }) { Text("Keep RX-only") } })
}

/** While a terrain tile downloads for a tool, a one-line note; a download that failed stays until dismissed. */
@Composable
private fun TerrainFetchNote() {
    val status by TerrainFetch.status.collectAsState()
    val problem by TerrainFetch.problem.collectAsState()
    val text = status ?: problem ?: return
    Row(Modifier.fillMaxWidth().background((if (status != null) Pal.ok else Pal.warn).copy(alpha = 0.14f)).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 2)
        if (status == null) TextButton(onClick = { TerrainFetch.problem.value = null }) { Text("OK", fontSize = 12.sp) }
    }
}

/** A small lit dot with a few capital letters, for the phone status row. */
@Composable
private fun Lamp(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(8.dp).background(lampOf(color), androidx.compose.foundation.shape.CircleShape))
        Text(label, fontFamily = MonoFamily, fontSize = 11.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * The always-reachable Stop: shown only while a Dual comparison runs or this app is sending (test sessions, beacon restart,
 * DM answers). It freezes every Dual run and stops all of this app's transmissions on every radio (as STOP NOW).
 */
@Composable
fun TopStop(model: UiModel, modifier: Modifier = Modifier) {
    if (!stoppableRunning(model)) return
    // taller on phones, so Stop is easy to hit while driving; the desktop bar keeps its slimmer button
    StopButton("Stop", modifier.height(if (LocalCompact.current) 40.dp else 30.dp), compact = true) { stopDualAndTransmissions(model, model.dualRuns.values.toList()) }
}

@Composable
fun Chip(text: String, color: Color, battery: meshsurvey.core.radio.RadioMetrics? = null) {
    val c = LocalCompact.current
    if (Field.on) { FieldChip(text, color, battery); return }
    Row(Modifier.background(color, RoundedCornerShape(10.dp)).padding(horizontal = if (c) 6.dp else 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = Color.White, fontSize = if (c) 11.sp else 12.sp, maxLines = 1)
        BatteryBadge(battery, Color.White, if (c) 11.sp else 12.sp)
    }
}

fun radioLabel(s: RadioState) = when (s) {
    RadioState.DISCONNECTED -> "No radio"
    RadioState.CONNECTING -> "Connecting…"
    RadioState.DOWNLOADING_CONFIG -> "Syncing…"
    RadioState.READY -> "Logging"
    RadioState.FAILED -> "Radio error"
}

fun radioColor(s: RadioState) = when (s) {
    RadioState.READY -> ChipColors.good
    RadioState.FAILED -> ChipColors.bad
    RadioState.DISCONNECTED -> ChipColors.idle
    else -> ChipColors.busy
}

/** Fresh, fixed (typed-in position), stale (older than the logger accepts) or missing: the one rule for every GPS indicator. */
fun gpsState(fix: Fix?, engine: SurveyEngine): meshsurvey.core.status.StatusText.Gps =
    meshsurvey.core.status.StatusText.gps(fix?.source, fix?.let { engine.logger.fixAgeMs(it) ?: 0L }, engine.logger.config.maxFixAgeMs)

/** Green fresh, blue fixed, amber stale, grey off or waiting, red when the platform refuses (no permission, location off). */
fun gpsColor(g: meshsurvey.core.status.StatusText.Gps, model: UiModel? = null): Color = when (g) {
    meshsurvey.core.status.StatusText.Gps.FRESH -> ChipColors.good
    meshsurvey.core.status.StatusText.Gps.FIXED -> ChipColors.fixed
    meshsurvey.core.status.StatusText.Gps.STALE -> ChipColors.busy
    meshsurvey.core.status.StatusText.Gps.MISSING -> {
        val st = model?.gpsStatus.orEmpty()
        if (model?.gpsOption != null && (st.contains("permission", true) || st.contains("turned off", true))) ChipColors.bad else ChipColors.idle
    }
}

/** A few characters for the phone map's status dot: "±6 m", "fixed", "stale 40 s", "no GPS". */
fun gpsTiny(fix: Fix?, engine: SurveyEngine): String = when (gpsState(fix, engine)) {
    meshsurvey.core.status.StatusText.Gps.MISSING -> "no GPS"
    meshsurvey.core.status.StatusText.Gps.STALE -> "stale " + meshsurvey.core.status.StatusText.age(engine.logger.fixAgeMs(fix) ?: 0L)
    meshsurvey.core.status.StatusText.Gps.FIXED -> "fixed"
    meshsurvey.core.status.StatusText.Gps.FRESH -> fix?.accuracyM?.let { "±${it.toInt()} m" } ?: if (fix?.source == FixSource.RADIO) "radio" else "GPS"
}

fun gpsLabel(fix: Fix?, engine: SurveyEngine, model: UiModel? = null): String {
    fix ?: return "No GPS"
    // stale = older than the logger accepts, so receptions are being logged without a position (was a fixed 10 s here)
    if (gpsState(fix, engine) == meshsurvey.core.status.StatusText.Gps.STALE)
        return "GPS stale " + meshsurvey.core.status.StatusText.age(engine.logger.fixAgeMs(fix) ?: 0L) + " · not logged"
    return when (fix.source) {
        // A stationary radio's GPS: accuracy comes only with its position broadcasts, so say what is known instead of "unknown".
        FixSource.RADIO -> {
            val g = (model?.radioGpsEngine ?: engine).radioGps
            "Radio GPS " + (g.shortAccuracy ?: fix.accuracyM?.let { "±${it.toInt()} m" } ?: g.satellites?.let { "· $it sats" } ?: "· accuracy pending")
        }
        FixSource.MANUAL -> "Fixed position" + (fix.accuracyM?.let { " ±${it.toInt()} m" } ?: "")
        else -> "GPS " + (fix.accuracyM?.let { "±${it.toInt()} m" } ?: "accuracy not reported")
    }
}

/** Always visible while a temporary preset change is open, until the radio is confirmed back on its original config. */
@Composable
fun PresetBanner(model: UiModel) {
    val engine = model.engine
    val change by engine.presetChange.collectAsState()
    val radio by engine.radioStatus.collectAsState()
    val c = change ?: return
    var msg by remember { mutableStateOf<String?>(null) }
    val thisRadio = radio.info.myNodeNum == c.nodeNum
    val pal = LocalPalette.current
    Row(Modifier.fillMaxWidth().background(pal.banner).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Temporary test preset ${c.targetPreset} (normally ${c.originalPreset ?: "?"}) on ${meshsurvey.core.proto.MeshEnums.nodeId(c.nodeNum)}: " +
            c.status.name.lowercase().replace('_', ' ') + (c.note?.let { " — $it" } ?: "") + (msg?.let { " · $it" } ?: ""),
            fontSize = 13.sp, color = pal.onBanner, modifier = Modifier.weight(1f))
        if (thisRadio && radio.state == RadioState.READY && c.status != meshsurvey.core.model.PresetChangeStatus.RESTORING)
            TextButton(onClick = { msg = engine.presets.restore() ?: "restore sent" }) { Text("Restore original preset now") }
        else if (!thisRadio) Text("Connect that radio to restore", fontSize = 12.sp, color = pal.onBanner)
    }
}

/** Short name for a radio in chips and labels: its node id, or its connection while unknown. */
fun SurveyEngine.radioLabel(): String =
    if (radio.info.protocol == MeshProtocol.MESHCORE) (radio.info.nodeName?.take(14) ?: "MeshCore") + " (MC)"
    else radio.info.myNodeNum?.let { n -> store.nodeNames()[n]?.shortName?.takeIf { it.isNotBlank() } ?: MeshEnums.nodeId(n) } ?: "radio"

/** " · 87 %", " · ⚡" (external power), " · 4.05 V" (MeshCore reports voltage only), or "". */
fun batteryShort(m: meshsurvey.core.radio.RadioMetrics?): String = when {
    m == null -> ""
    m.batteryLevel != null -> if (m.batteryLevel!! > 100) " · ⚡" else " · ${m.batteryLevel} %"
    m.voltage != null && m.voltage!! > 0 -> " · ${fmt(m.voltage!!, 2)} V"
    else -> ""
}

/** Radios in use (connected or reconnecting). The always-present first engine is left out while it has no radio. */
@Composable
fun activeReceivers(model: UiModel): List<SurveyEngine> {
    val all by model.station.receivers.collectAsState()
    // keyed per radio and both reads unconditional: the list changes while radios connect (see stoppableRunning)
    val out = ArrayList<SurveyEngine>()
    all.forEach { e -> androidx.compose.runtime.key(e) {
        val wanted = e.connectionWanted.collectAsState().value
        val state = e.radioStatus.collectAsState().value.state
        if (wanted || state != RadioState.DISCONNECTED) out += e
    } }
    return out
}

/**
 * One read of the station for status displays: each radio in use, whether this app is sending, and the overall activity
 * label (listening, sending, connection lost). Per-radio reads are keyed, because the radio list changes while radios connect.
 */
data class StationView(val radios: List<meshsurvey.core.status.StatusText.RadioView>, val sending: Boolean,
                       val activity: meshsurvey.core.status.StatusText.Activity, val label: String,
                       /** The radios this app is transmitting on (tests, beacon restart, DM answers or Active pings). */
                       val sendingOn: List<SurveyEngine> = emptyList())

/** Whether this app is transmitting on its own on [e] (read inside a key(e) group). Same rule everywhere: StatusText.appSending. */
@Composable
fun engineSending(e: SurveyEngine): Boolean {
    val ab = e.abState.collectAsState().value
    val ref = e.referenceState.collectAsState().value
    val active = e.probes.state.collectAsState().value.active
    return meshsurvey.core.status.StatusText.appSending(ab.autoRunning, ab.restartPin != null, ref.ackDms, active)
}

@Composable
fun stationView(model: UiModel): StationView {
    val all by model.station.receivers.collectAsState()
    val views = ArrayList<meshsurvey.core.status.StatusText.RadioView>()
    var sending = false
    val sendingOn = ArrayList<SurveyEngine>()
    all.forEach { e -> androidx.compose.runtime.key(e) {
        val wanted = e.connectionWanted.collectAsState().value
        val st = e.radioStatus.collectAsState().value.state
        // Active pings count as sending here too (they used to be left out, so the map showed Passive and hid its STOP
        // while Active pings went out; the top bar's Stop counted them). Ultra Lite already counted them this way.
        if (engineSending(e)) { sending = true; sendingOn += e }
        val kind = when {
            st == RadioState.READY -> meshsurvey.core.status.StatusText.RadioView.Kind.READY
            st == RadioState.CONNECTING || st == RadioState.DOWNLOADING_CONFIG -> meshsurvey.core.status.StatusText.RadioView.Kind.CONNECTING
            st == RadioState.FAILED || wanted -> meshsurvey.core.status.StatusText.RadioView.Kind.LOST
            else -> null // not in use
        }
        if (kind != null) views += meshsurvey.core.status.StatusText.RadioView(kind)
    } }
    val (a, label) = meshsurvey.core.status.StatusText.activity(views, sending)
    return StationView(views, sending, a, label, sendingOn)
}

fun activityColor(a: meshsurvey.core.status.StatusText.Activity) = when (a) {
    meshsurvey.core.status.StatusText.Activity.LISTENING -> ChipColors.good
    meshsurvey.core.status.StatusText.Activity.SENDING -> ChipColors.busy
    meshsurvey.core.status.StatusText.Activity.CONNECTION_LOST -> ChipColors.bad
    meshsurvey.core.status.StatusText.Activity.CONNECTING -> ChipColors.busy
    meshsurvey.core.status.StatusText.Activity.NO_RADIO -> ChipColors.idle
}

/** GPS in a few words: the fix (with accuracy or staleness), or why there is none (off, no permission, location off, waiting). */
@Composable
fun gpsShort(model: UiModel): String {
    val fix by model.engine.fix.collectAsState()
    val f = fix
    return if (f != null) gpsLabel(f, model.engine, model)
        else meshsurvey.core.status.StatusText.gpsWithoutFix(model.gpsOption != null, model.gpsStatus)
}

/** True in phone-width layouts (below 600 dp). */
val LocalCompact = staticCompositionLocalOf { false }

/** Simple line icons for the bottom tabs (drawn, so no icon library is needed). Uses the current content colour. */
@Composable
internal fun TabIcon(t: Tab) {
    // Field Edition: Vermin's line icons, in the theme's colour
    if (Field.on) FieldIcons.forTab(t)?.let { FieldIcon(it); return }
    val c = androidx.compose.material3.LocalContentColor.current
    androidx.compose.foundation.Canvas(Modifier.size(22.dp)) {
        val w = size.width; val h = size.height; val sw = w * 0.09f
        fun line(x0: Float, y0: Float, x1: Float, y1: Float) = drawLine(c, androidx.compose.ui.geometry.Offset(x0 * w, y0 * h),
            androidx.compose.ui.geometry.Offset(x1 * w, y1 * h), strokeWidth = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = sw)
        when (t) {
            Tab.HOME -> { // gauge: an arc with a needle
                drawArc(c, 180f, 180f, false, androidx.compose.ui.geometry.Offset(0.1f * w, 0.22f * h),
                    androidx.compose.ui.geometry.Size(0.8f * w, 0.8f * h), style = stroke)
                line(0.5f, 0.62f, 0.72f, 0.38f); drawCircle(c, w * 0.07f, androidx.compose.ui.geometry.Offset(0.5f * w, 0.62f * h))
                line(0.1f, 0.82f, 0.9f, 0.82f)
            }
            Tab.SETUP -> { // three sliders
                listOf(0.25f, 0.5f, 0.75f).forEachIndexed { i, y ->
                    line(0.1f, y, 0.9f, y)
                    drawCircle(c, w * 0.1f, androidx.compose.ui.geometry.Offset(w * listOf(0.3f, 0.68f, 0.45f)[i], h * y))
                }
            }
            Tab.MAP -> { // folded map
                val p = androidx.compose.ui.graphics.Path().apply {
                    moveTo(0.08f * w, 0.22f * h); lineTo(0.36f * w, 0.1f * h); lineTo(0.64f * w, 0.22f * h); lineTo(0.92f * w, 0.1f * h)
                    lineTo(0.92f * w, 0.78f * h); lineTo(0.64f * w, 0.9f * h); lineTo(0.36f * w, 0.78f * h); lineTo(0.08f * w, 0.9f * h); close()
                }
                drawPath(p, c, style = stroke); line(0.36f, 0.1f, 0.36f, 0.78f); line(0.64f, 0.22f, 0.64f, 0.9f)
            }
            Tab.MONITOR -> listOf(0.35f, 0.6f, 0.45f, 0.8f).forEachIndexed { i, v -> val x = 0.17f + i * 0.22f; line(x, 0.9f, x, 0.9f - v) }
            Tab.HISTORY -> { drawCircle(c, w * 0.4f, center, style = stroke); line(0.5f, 0.5f, 0.5f, 0.24f); line(0.5f, 0.5f, 0.7f, 0.6f) }
            Tab.LAB -> { // flask
                val p = androidx.compose.ui.graphics.Path().apply {
                    moveTo(0.38f * w, 0.1f * h); lineTo(0.38f * w, 0.42f * h); lineTo(0.14f * w, 0.88f * h); lineTo(0.86f * w, 0.88f * h)
                    lineTo(0.62f * w, 0.42f * h); lineTo(0.62f * w, 0.1f * h)
                }
                drawPath(p, c, style = stroke); line(0.3f, 0.1f, 0.7f, 0.1f); line(0.25f, 0.66f, 0.75f, 0.66f)
            }
            Tab.DUAL -> { // two masts
                for (x in listOf(0.28f, 0.72f)) { line(x, 0.9f, x, 0.25f); drawCircle(c, w * 0.07f, androidx.compose.ui.geometry.Offset(x * w, 0.2f * h)) }
                line(0.12f, 0.9f, 0.88f, 0.9f)
            }
            Tab.OBSERVER -> { // a fixed mast and a moving dot linked by dashes
                line(0.22f, 0.9f, 0.22f, 0.2f); line(0.1f, 0.9f, 0.34f, 0.9f); drawCircle(c, w * 0.06f, androidx.compose.ui.geometry.Offset(0.22f * w, 0.16f * h))
                drawCircle(c, w * 0.12f, androidx.compose.ui.geometry.Offset(0.76f * w, 0.66f * h), style = stroke)
                for (i in 0..2) { val a = 0.32f + i * 0.13f; line(a, 0.24f + i * 0.13f, a + 0.07f, 0.24f + i * 0.13f + 0.07f) }
            }
            Tab.PROJECTS -> { // a folder with a tick
                line(0.1f, 0.3f, 0.1f, 0.86f); line(0.1f, 0.86f, 0.9f, 0.86f); line(0.9f, 0.86f, 0.9f, 0.4f); line(0.9f, 0.4f, 0.48f, 0.4f)
                line(0.48f, 0.4f, 0.4f, 0.3f); line(0.4f, 0.3f, 0.1f, 0.3f); line(0.32f, 0.62f, 0.45f, 0.74f); line(0.45f, 0.74f, 0.68f, 0.52f)
            }
            Tab.FIRMWARE -> { // a chip with an up arrow
                drawRect(c, androidx.compose.ui.geometry.Offset(0.24f * w, 0.34f * h), androidx.compose.ui.geometry.Size(0.52f * w, 0.52f * h), style = stroke)
                for (i in 0..2) { val y = 0.46f + i * 0.14f; line(0.1f, y, 0.24f, y); line(0.76f, y, 0.9f, y) }
                line(0.5f, 0.74f, 0.5f, 0.08f); line(0.38f, 0.2f, 0.5f, 0.08f); line(0.62f, 0.2f, 0.5f, 0.08f)
            }
            Tab.NETSIM -> { // a diamond repeater joined to three nodes, one crossed out
                line(0.5f, 0.12f, 0.62f, 0.3f); line(0.62f, 0.3f, 0.5f, 0.48f); line(0.5f, 0.48f, 0.38f, 0.3f); line(0.38f, 0.3f, 0.5f, 0.12f)
                line(0.44f, 0.42f, 0.18f, 0.8f); line(0.56f, 0.42f, 0.82f, 0.8f); line(0.5f, 0.48f, 0.5f, 0.8f)
                drawCircle(c, w * 0.07f, androidx.compose.ui.geometry.Offset(0.18f * w, 0.84f * h), style = stroke)
                drawCircle(c, w * 0.07f, androidx.compose.ui.geometry.Offset(0.5f * w, 0.86f * h), style = stroke)
                line(0.74f, 0.76f, 0.9f, 0.92f); line(0.9f, 0.76f, 0.74f, 0.92f)
            }
            Tab.OFFLINE_MAPS -> { // a folded map with a down arrow
                line(0.12f, 0.24f, 0.36f, 0.14f); line(0.36f, 0.14f, 0.64f, 0.24f); line(0.64f, 0.24f, 0.88f, 0.14f)
                line(0.12f, 0.24f, 0.12f, 0.86f); line(0.88f, 0.14f, 0.88f, 0.5f); line(0.12f, 0.86f, 0.36f, 0.76f); line(0.36f, 0.14f, 0.36f, 0.76f)
                line(0.64f, 0.24f, 0.64f, 0.46f); line(0.36f, 0.76f, 0.5f, 0.82f)
                line(0.74f, 0.56f, 0.74f, 0.92f); line(0.62f, 0.8f, 0.74f, 0.92f); line(0.86f, 0.8f, 0.74f, 0.92f)
            }
            Tab.DIAGNOSTICS -> { // a page with a pulse line
                drawRect(c, androidx.compose.ui.geometry.Offset(0.18f * w, 0.1f * h), androidx.compose.ui.geometry.Size(0.64f * w, 0.8f * h), style = stroke)
                line(0.26f, 0.52f, 0.38f, 0.52f); line(0.38f, 0.52f, 0.46f, 0.32f); line(0.46f, 0.32f, 0.56f, 0.7f); line(0.56f, 0.7f, 0.62f, 0.52f); line(0.62f, 0.52f, 0.74f, 0.52f)
            }
            Tab.DEPLOYMENTS -> { // a mast with a clipboard tick
                line(0.3f, 0.92f, 0.3f, 0.12f); line(0.14f, 0.92f, 0.46f, 0.92f); drawCircle(c, w * 0.06f, androidx.compose.ui.geometry.Offset(0.3f * w, 0.1f * h))
                drawRect(c, androidx.compose.ui.geometry.Offset(0.52f * w, 0.36f * h), androidx.compose.ui.geometry.Size(0.36f * w, 0.48f * h), style = stroke)
                line(0.6f, 0.6f, 0.68f, 0.7f); line(0.68f, 0.7f, 0.82f, 0.48f)
            }
            Tab.SOLAR -> { // a sun over a battery
                drawCircle(c, w * 0.16f, androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.34f), style = stroke)
                for (k in 0 until 8) { val a = k * kotlin.math.PI / 4; val cx = 0.5f; val cy = 0.34f
                    line((cx + 0.24f * kotlin.math.cos(a)).toFloat(), (cy + 0.24f * kotlin.math.sin(a)).toFloat(),
                        (cx + 0.32f * kotlin.math.cos(a)).toFloat(), (cy + 0.32f * kotlin.math.sin(a)).toFloat()) }
                line(0.24f, 0.86f, 0.76f, 0.86f); line(0.3f, 0.78f, 0.3f, 0.94f); line(0.42f, 0.8f, 0.42f, 0.92f)
            }
            Tab.ACTIVE_PREVIEW -> { // a clock face with a dotted path
                drawCircle(c, w * 0.34f, androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.5f), style = androidx.compose.ui.graphics.drawscope.Stroke(w * 0.08f))
                line(0.5f, 0.5f, 0.5f, 0.28f); line(0.5f, 0.5f, 0.66f, 0.58f)
            }
            Tab.TOPOLOGY -> { // three nodes joined by arrows
                val pts = listOf(0.2f to 0.75f, 0.5f to 0.22f, 0.82f to 0.72f)
                line(0.24f, 0.68f, 0.46f, 0.3f); line(0.55f, 0.3f, 0.78f, 0.64f); line(0.3f, 0.75f, 0.72f, 0.72f)
                pts.forEach { (x, y) -> drawCircle(c, w * 0.09f, androidx.compose.ui.geometry.Offset(x * w, y * h)) }
            }
            Tab.ROUTES -> { // a winding route between two pins
                val p = androidx.compose.ui.graphics.Path(); p.moveTo(0.2f * w, 0.82f * h)
                p.cubicTo(0.75f * w, 0.82f * h, 0.25f * w, 0.32f * h, 0.8f * w, 0.3f * h)
                drawPath(p, c, style = stroke)
                drawCircle(c, w * 0.08f, androidx.compose.ui.geometry.Offset(0.2f * w, 0.82f * h))
                drawCircle(c, w * 0.11f, androidx.compose.ui.geometry.Offset(0.8f * w, 0.22f * h), style = stroke)
                line(0.8f, 0.33f, 0.8f, 0.42f)
            }
            Tab.FLEET -> { // three masts with a heart-beat line
                for (x in listOf(0.2f, 0.5f, 0.8f)) { line(x, 0.92f, x, 0.5f); drawCircle(c, w * 0.06f, androidx.compose.ui.geometry.Offset(x * w, 0.44f * h)) }
                line(0.06f, 0.22f, 0.3f, 0.22f); line(0.3f, 0.22f, 0.4f, 0.06f); line(0.4f, 0.06f, 0.52f, 0.34f); line(0.52f, 0.34f, 0.6f, 0.22f); line(0.6f, 0.22f, 0.94f, 0.22f)
            }
            Tab.RF -> { // a sine wave over a ruler
                val p = androidx.compose.ui.graphics.Path(); p.moveTo(0.1f * w, 0.42f * h)
                for (i in 1..20) { val x = 0.1f + 0.8f * i / 20f; p.lineTo(x * w, (0.42f - 0.22f * kotlin.math.sin(i / 20f * 2 * kotlin.math.PI.toFloat() * 2)) * h) }
                drawPath(p, c, style = stroke); line(0.1f, 0.8f, 0.9f, 0.8f)
                for (x in listOf(0.1f, 0.3f, 0.5f, 0.7f, 0.9f)) line(x, 0.8f, x, 0.7f)
            }
            Tab.ADMIN -> { // a mast with a key
                line(0.36f, 0.9f, 0.36f, 0.18f); line(0.2f, 0.9f, 0.52f, 0.9f)
                drawCircle(c, w * 0.11f, androidx.compose.ui.geometry.Offset(0.68f * w, 0.34f * h), style = stroke)
                line(0.68f, 0.45f, 0.68f, 0.82f); line(0.68f, 0.62f, 0.8f, 0.62f); line(0.68f, 0.74f, 0.78f, 0.74f)
            }
            Tab.CHAT -> { // speech bubble with a tail
                drawRoundRect(c, androidx.compose.ui.geometry.Offset(0.1f * w, 0.14f * h), androidx.compose.ui.geometry.Size(0.8f * w, 0.56f * h),
                    androidx.compose.ui.geometry.CornerRadius(0.12f * w), style = stroke)
                line(0.3f, 0.7f, 0.24f, 0.9f); line(0.24f, 0.9f, 0.46f, 0.7f)
                line(0.28f, 0.36f, 0.72f, 0.36f); line(0.28f, 0.5f, 0.58f, 0.5f)
            }
            Tab.PINGS -> { // a ping going up from a radio, with echoes
                line(0.5f, 0.9f, 0.5f, 0.55f); drawCircle(c, w * 0.06f, androidx.compose.ui.geometry.Offset(0.5f * w, 0.5f * h))
                for (r in listOf(0.18f, 0.32f)) drawArc(c, 215f, 110f, false, androidx.compose.ui.geometry.Offset(w * (0.5f - r), h * (0.5f - r)),
                    androidx.compose.ui.geometry.Size(w * 2 * r, h * 2 * r), style = stroke)
            }
            Tab.TEST -> {
                drawCircle(c, w * 0.08f, center)
                for (r in listOf(0.24f, 0.4f)) {
                    drawArc(c, -40f, 80f, false, androidx.compose.ui.geometry.Offset(w * (0.5f - r), h * (0.5f - r)),
                        androidx.compose.ui.geometry.Size(w * 2 * r, h * 2 * r), style = stroke)
                    drawArc(c, 140f, 80f, false, androidx.compose.ui.geometry.Offset(w * (0.5f - r), h * (0.5f - r)),
                        androidx.compose.ui.geometry.Size(w * 2 * r, h * 2 * r), style = stroke)
                }
            }
        }
    }
}

/**
 * The radio's battery as a small battery icon (fill = level) plus the value, so "31 %" doesn't read as a progress figure.
 * External power shows a full battery with a plug mark; voltage-only radios show the voltage.
 */
@Composable
fun BatteryBadge(m: meshsurvey.core.radio.RadioMetrics?, color: Color, textSize: androidx.compose.ui.unit.TextUnit = 12.sp) {
    val lvl = m?.batteryLevel
    val volts = m?.voltage?.takeIf { it > 0 }
    if (lvl == null && volts == null) return
    val external = lvl != null && lvl > 100
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp)) {
        androidx.compose.foundation.Canvas(Modifier.size(width = 17.dp, height = 9.dp)) {
            val bodyW = size.width * 0.86f; val sw = size.height * 0.14f
            drawRect(color, topLeft = androidx.compose.ui.geometry.Offset(sw / 2, sw / 2),
                size = androidx.compose.ui.geometry.Size(bodyW - sw, size.height - sw), style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
            drawRect(color, topLeft = androidx.compose.ui.geometry.Offset(bodyW, size.height * 0.3f),
                size = androidx.compose.ui.geometry.Size(size.width - bodyW, size.height * 0.4f))
            val frac = when { external -> 1f; lvl != null -> (lvl / 100f).coerceIn(0f, 1f); else -> 0.5f }
            val inset = sw * 1.6f
            if (frac > 0f) drawRect(if (!external && lvl != null && lvl <= 15) Color(0xFFFF8A80) else color,
                topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                size = androidx.compose.ui.geometry.Size((bodyW - 2 * inset) * frac, size.height - 2 * inset))
        }
        Text(" " + when { external -> "ext"; lvl != null -> "$lvl %"; else -> "${fmt(volts!!, 2)} V" }, color = color, fontSize = textSize, maxLines = 1)
    }
}

/** Text form for places that can't hold the icon (one-line chips listing several radios). */
fun batteryLabel(m: meshsurvey.core.radio.RadioMetrics?): String = when {
    m == null -> ""
    m.batteryLevel != null -> if (m.batteryLevel!! > 100) " · battery: external power" else " · battery ${m.batteryLevel} %"
    m.voltage != null && m.voltage!! > 0 -> " · battery ${fmt(m.voltage!!, 2)} V"
    else -> ""
}

class PinRequest(val radio: String, val answer: (String?) -> Unit)

/** "Enter the PIN shown on the radio's screen" during Bluetooth pairing. Answers exactly once. */
@Composable
private fun PinDialog(req: PinRequest, close: () -> Unit) {
    var pin by remember(req) { mutableStateOf("") }
    var answered by remember(req) { mutableStateOf(false) }
    fun answer(v: String?) { if (!answered) { answered = true; req.answer(v) }; close() }
    androidx.compose.material3.AlertDialog(onDismissRequest = { answer(null) },
        title = { Text("Bluetooth PIN for ${req.radio}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Enter the PIN the radio shows on its screen now. Radios set to a random PIN show a new one for each pairing " +
                    "attempt; radios without a screen usually use 123456 unless changed.", fontSize = 12.sp)
                androidx.compose.material3.OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(6) }, label = { Text("PIN") },
                    singleLine = true, keyboardOptions = DigitsKeyboard, keyboardActions = doneActions())
                Text("Pairing waits about a minute for this.", fontSize = 11.sp, color = Pal.muted)
            }
        },
        confirmButton = { Button(enabled = pin.length >= 4, onClick = { answer(pin) }) { Text("Pair") } },
        dismissButton = { TextButton(onClick = { answer(null) }) { Text("Cancel") } })
}

/**
 * A connected radio that has heard nothing for [SILENCE_MS] usually means a loose antenna, a wrong preset or channel, or a
 * stalled link; a quiet mesh is also possible. Shown, never acted on.
 */
@Composable
private fun SilenceNotice(model: UiModel) {
    val e = model.engine
    val st by e.radioStatus.collectAsState()
    val recent by e.recent.collectAsState()
    var now by remember { mutableStateOf(e.clock.wallMs()) }
    val readySince = remember(e, st.state) { if (st.state == RadioState.READY) e.clock.wallMs() else null }
    LaunchedEffect(e) { while (true) { delay(30_000); now = e.clock.wallMs() } }
    val since = readySince ?: return
    val last = maxOf(since, recent.firstOrNull()?.rxMs ?: 0L)
    val quiet = now - last
    if (quiet < SILENCE_MS) return
    Text("Nothing heard for ${quiet / 60_000} min on ${e.radioLabel()}. Check the antenna, that the radio is on the mesh's preset and channel, " +
        "and the connection. A quiet mesh is also possible.", fontSize = 12.sp, color = Pal.warn,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp))
}

const val SILENCE_MS = 10 * 60_000L

/**
 * Android: background logging failed to start or runs without positions (audit IND-02). Shown on every tab, because the
 * failure only shows up later, when the screen locks.
 */
@Composable
private fun BackgroundNotice(platform: PlatformServices) {
    val st by platform.backgroundStatus.collectAsState()
    if (!st.isProblem) return
    var msg by remember { mutableStateOf<String?>(null) }
    val pal = LocalPalette.current
    Row(Modifier.fillMaxWidth().background(pal.banner).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(st.summary + (msg?.let { " · $it" } ?: ""), fontSize = 12.sp, color = pal.onBanner, modifier = Modifier.weight(1f))
        if (st is meshsurvey.core.background.BackgroundStatus.Failed) TextButton(onClick = { msg = null; platform.retryBackground() }) { Text("Retry") }
        TextButton(onClick = { if (!platform.openAppSettings()) msg = "Open the app's settings from Android Settings → Apps" }) { Text("App settings") }
    }
}

/** Toolkit 4: checks the radios once a second while the app is open and plays a cue when one drops or comes back. */
@Composable
fun LinkCueWatcher(model: UiModel) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    LaunchedEffect(model) {
        val w = meshsurvey.core.toolkit.LinkCues.Watcher()
        while (true) {
            val rs = model.station.receivers.value.map { e ->
                meshsurvey.core.toolkit.LinkCues.Radio(e.hashCode().toString(), e.radioLabel(),
                    e.radioStatus.value.state == RadioState.READY, e.connectionWanted.value)
            }
            for (c in w.update(model.station.clock.wallMs(), rs)) {
                model.platform.playCue(c.kind == meshsurvey.core.toolkit.LinkCues.Kind.BACK)
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            }
            kotlinx.coroutines.delay(1000)
        }
    }
}

/** Phone redesign: on a phone, the Field Edition's Comms tab holds Messages and Live packets with a switch between them. */
@Composable
internal fun fieldPhoneComms(): Boolean = meshsurvey.core.toolkit.BuildVariant.fieldEdition && LocalUiVariant.current == UiVariant.ANDROID

/** Page titles in Astra's interface (frames 01–50). */
internal fun axTitle(t: Tab): String = when (t) {
    Tab.HOME -> "Mesh Survey"; Tab.SETUP -> "Radios"; Tab.CHAT -> "Comms"; Tab.MONITOR -> "Live packets"; Tab.HISTORY -> "Survey history"
    Tab.DUAL -> "Compare radios"; Tab.TEST -> "Link test"; Tab.FLEET -> "Fleet health"; Tab.PROJECTS -> "Project Desk"
    Tab.OFFLINE_MAPS -> "Offline maps"; else -> t.title
}
