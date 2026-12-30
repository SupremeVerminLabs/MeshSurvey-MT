package meshsurvey.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import meshsurvey.core.engine.Edition
import meshsurvey.core.engine.LinkHealth
import meshsurvey.core.proto.BROADCAST
import meshsurvey.core.proto.Port
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.f
import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.LinkState
import meshsurvey.core.radio.RadioLink
import meshsurvey.core.sim.FromRadioEncoder
import meshsurvey.core.engine.Station
import meshsurvey.core.model.Fix
import meshsurvey.core.model.FixSource
import meshsurvey.core.store.JdbcSqlDriver
import meshsurvey.core.store.SqlStore
import meshsurvey.core.util.ManualClock
import meshsurvey.ui.DualRun
import meshsurvey.ui.encodePng
import meshsurvey.ui.radioLabel
import meshsurvey.ui.renderRunPng
import meshsurvey.core.analysis.DualScoring
import meshsurvey.core.analysis.LiveCompare
import meshsurvey.ui.MapFilter
import meshsurvey.ui.MeshSurveyApp
import meshsurvey.ui.PlatformServices
import meshsurvey.ui.SimSupport
import meshsurvey.ui.Tab
import meshsurvey.ui.ThemeMode
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/**
 * `--render-screens <dir>`: renders the real UI off-screen with SIMULATED data (a separate temporary database) at phone and
 * desktop sizes, in dark and light themes, so layout and contrast can be checked on every build without a radio or a display.
 * Map tiles are not fetched (plain background), so the images do not depend on the network.
 */
object Screens {
    private data class Shot(val name: String, val wDp: Int, val hDp: Int, val density: Float, val tab: Tab, val theme: ThemeMode,
                            val startOpen: Boolean = false, val prediction: Boolean = false, val heard: Boolean = false, val settings: Boolean = false,
                            val fold: String? = null, val fontScale: Float = 1f, val devicePrediction: Boolean = false,
                            /** Heading-up map turned to this many degrees (satellite background, Follow on). */
                            val headingUp: Double? = null,
                            /** Windows layout: sidebar collapsed (null = automatic), Map + live split view, a packet row to open. */
                            val sidebar: Boolean? = null, val split: Boolean = false, val selectRow: Int? = null,
                            /** Phone-sized renders use the Android layout family; desktop and narrow-window renders keep the desktop one. */
                            /** Field Edition: open the Tools list; show a site finder result (dialog open, or pins on the map only). */
                            val tools: Boolean = false, val siteFinder: Boolean = false, val siteDialog: Boolean = false, val filtered: Boolean = false,
                            val style: meshsurvey.core.map.MapStyle? = null, val inspect: Boolean = false, val distance: Boolean = false, val overlap: Boolean = false, val revisit: Boolean = false, val trip: Boolean = false, val site: Boolean = false, val sheetLevel: Int = 0, val linkPlan: Boolean = false, val ready: Boolean = false, val predCheck: Boolean = false, val predSwipe: Boolean = false, val lastPing: Boolean = false, val welcome: Boolean = false, val safeColours: Boolean = false, val network: Boolean = false, val alongTrip: Boolean = false, val compareDemo: Boolean = false, val compareOpen: Boolean = false, val intro: Float? = null, val chatDemo: Boolean = false, val chatRoom: String? = null, val adminDemo: Boolean = false,
                            /** Use the two-radio station (Dashboard with two ready radios). */
                            /** Follow one bad minute: "gap", "both" or "one" (fixed minutes drawn over the map; render only). */
                            val review: String? = null,
                            val twoRadios: Boolean = false, val fleetDemo: Boolean = false, val observerDemo: Boolean = false,
                            /** Routes and spots demo; with [routeOnMap] the demo road is drawn on the map too. */
                            val routesDemo: Boolean = false, val routeOnMap: Boolean = false, val topologyDemo: Boolean = false, val networkScope: Boolean = false, val activePreviewDemo: Boolean = false, val deploymentsDemo: Boolean = false, val diagnosticsDemo: Boolean = false, val offlineDemo: Boolean = false, val netsimDemo: Boolean = false, val firmwareDemo: Boolean = false, val ai: Boolean = false,
                            /** Map zoom after centring (null = 13). */
                            val zoom: Double? = null,
                            /** Field Edition: apply this built-in workspace (Windows). */
                            val workspace: String? = null,
                            /** Visual detail Enhanced: Show more GUI layers on Compare and Link test (not saved). */
                            val layers: Boolean = false,
                            /** Project Desk: show the made-up project, on this part of its page (home, link or replay). */
                            val projectsDemo: Boolean = false, val projectSection: String = "home",
                            /** Astra Radios tab: open this page of it (Start, Connect, Position, Recording, Sources, Receive only). */
                            val radiosPage: meshsurvey.ui.AxRadiosPage? = null,
                            val android: Boolean = name.removePrefix("ax-").removePrefix("fe-").let { n -> n.startsWith("phone") || n.startsWith("p360") || n.startsWith("p412") || n.startsWith("land") })

    fun run(out: File): Int {
        out.mkdirs()
        val tmp = File(System.getProperty("java.io.tmpdir"), "meshsurvey-screens-${System.nanoTime()}").apply { mkdirs() }
        val clock = ManualClock(System.currentTimeMillis() - 2 * 3_600_000L, 1_000_000L)
        val store = SqlStore(JdbcSqlDriver("jdbc:sqlite:" + File(tmp, "m.db").absolutePath))
        val station = Station(store, clock, Edition.LITE, "screens", simStoreFactory = { SqlStore(JdbcSqlDriver("jdbc:sqlite:" + File(tmp, "sim.db").absolutePath)) })
        val sim = station.addSimulatedReceiver()
        val world = SimSupport.world
        var fix: Fix? = null
        sim.connect(SimSupport.link(clock, { fix }, peerSendsTests = false))
        // 90 minutes of a simulated drive: two loops at different distances from the centre.
        for (i in 0 until 5400) {
            clock.advance(1000)
            val r = if (i < 2700) 0.012 else 0.028
            val a = i / 2700.0 * 2 * Math.PI
            fix = Fix(world.centerLat + r * sin(a), world.centerLon + r * 1.4 * cos(a), 6.0, null, clock.wallMs(), clock.monotonicMs(), FixSource.SIMULATED)
            station.onFix(fix!!); station.tick()
        }
        // a synthetic prediction around the simulated repeater, compared with what the drive heard from it
        val rpt = world.node(world.repeaterNum)!!
        val pid = sim.store.insertPrediction("Sim Hill Repeater (synthetic)", null, ringsGeoJson(rpt.lat, rpt.lon), clock.wallMs())
        sim.store.setPredictionTarget(pid, "mt:!" + world.repeaterNum.toString(16).padStart(8, '0'))

        val real = DesktopPlatform(tmp, station.primary)
        val platform = object : PlatformServices by real {
            override suspend fun tileBytes(url: String, offlineOnly: Boolean): ByteArray? = null
        }
        val shots = listOf(
            // Astra's MeshSurvey-MT interface (Dec 26 pack): Standard and Bright sun at the pack's 360 x 780 phone size,
            // the 780 x 360 landscape and the 1600 x 1000 Windows area.
            Shot("ax-p360-home-standard", 360, 780, 2f, Tab.HOME, ThemeMode.STANDARD, twoRadios = true),
            Shot("ax-p360-home-sun", 360, 780, 2f, Tab.HOME, ThemeMode.SUN, twoRadios = true),
            Shot("ax-p360-map-standard", 360, 780, 2f, Tab.MAP, ThemeMode.STANDARD),
            Shot("ax-p360-map-sun", 360, 780, 2f, Tab.MAP, ThemeMode.SUN),
            Shot("ax-p360-cell-standard", 360, 780, 2f, Tab.MAP, ThemeMode.STANDARD, inspect = true, sheetLevel = 1),
            Shot("ax-p360-prediction-standard", 360, 780, 2f, Tab.MAP, ThemeMode.STANDARD, prediction = true),
            Shot("ax-p360-radios-standard", 360, 780, 2f, Tab.SETUP, ThemeMode.STANDARD, twoRadios = true),
            Shot("ax-p360-radios-sun", 360, 780, 2f, Tab.SETUP, ThemeMode.SUN, twoRadios = true),
            Shot("ax-p360-comms-standard", 360, 780, 2f, Tab.CHAT, ThemeMode.STANDARD, chatDemo = true, chatRoom = "ch:0"),
            Shot("ax-p360-monitor-standard", 360, 780, 2f, Tab.MONITOR, ThemeMode.STANDARD),
            Shot("ax-p360-tools-standard", 360, 780, 2f, Tab.MAP, ThemeMode.STANDARD, tools = true),
            Shot("ax-p360-history-standard", 360, 780, 2f, Tab.HISTORY, ThemeMode.STANDARD),
            Shot("ax-p360-history-sun", 360, 780, 2f, Tab.HISTORY, ThemeMode.SUN),
            Shot("ax-p360-compare-standard", 360, 780, 2f, Tab.DUAL, ThemeMode.STANDARD, compareDemo = true),
            Shot("ax-p360-compare-sun", 360, 780, 2f, Tab.DUAL, ThemeMode.SUN, compareDemo = true),
            Shot("ax-p360-review-standard", 360, 780, 2f, Tab.MAP, ThemeMode.STANDARD, review = "gap"),
            Shot("ax-p360-review-sun", 360, 780, 2f, Tab.MAP, ThemeMode.SUN, review = "gap"),
            Shot("ax-p360-settings-standard", 360, 780, 2f, Tab.MAP, ThemeMode.STANDARD, settings = true),
            Shot("ax-p360-projects-standard", 360, 780, 2f, Tab.PROJECTS, ThemeMode.STANDARD, projectsDemo = true),
            Shot("ax-p360-fleet-standard", 360, 780, 2f, Tab.FLEET, ThemeMode.STANDARD, fleetDemo = true),
            Shot("ax-land-map-standard", 780, 360, 2f, Tab.MAP, ThemeMode.STANDARD),
            Shot("ax-land-monitor-sun", 780, 360, 2f, Tab.MONITOR, ThemeMode.SUN),
            Shot("ax-land-map-sun", 780, 360, 2f, Tab.MAP, ThemeMode.SUN, heard = true),
            Shot("ax-desktop-map-standard", 1600, 1000, 1f, Tab.MAP, ThemeMode.STANDARD, heard = true),
            Shot("ax-desktop-split-standard", 1600, 1000, 1f, Tab.MONITOR, ThemeMode.STANDARD, heard = true, split = true),
            Shot("ax-desktop-compare-sun", 1600, 1000, 1f, Tab.DUAL, ThemeMode.SUN, compareDemo = true),
            Shot("ax-desktop-history-sun", 1600, 1000, 1f, Tab.HISTORY, ThemeMode.SUN),
            Shot("ax-desktop-split-sun", 1600, 1000, 1f, Tab.MONITOR, ThemeMode.SUN, heard = true, split = true),
            Shot("ax-desktop-dashboard-standard", 1600, 1000, 1f, Tab.HOME, ThemeMode.STANDARD, heard = true),
            Shot("ax-p360-home-sim-standard", 360, 780, 2f, Tab.HOME, ThemeMode.STANDARD),
            Shot("ax-p360-offline-standard", 360, 780, 2f, Tab.OFFLINE_MAPS, ThemeMode.STANDARD, offlineDemo = true),
            Shot("ax-p360-offline-sun", 360, 780, 2f, Tab.OFFLINE_MAPS, ThemeMode.SUN, offlineDemo = true),
            Shot("ax-p360-review-history-standard", 360, 780, 2f, Tab.HISTORY, ThemeMode.STANDARD, review = "gap"),
            Shot("ax-p360-review-history-sun", 360, 780, 2f, Tab.HISTORY, ThemeMode.SUN, review = "gap"),
            Shot("ax-p360-compare-live-standard", 360, 780, 2f, Tab.DUAL, ThemeMode.STANDARD),
            Shot("ax-p360-compare-tall-standard", 360, 1800, 2f, Tab.DUAL, ThemeMode.STANDARD, compareDemo = true),
            Shot("ax-p360-comms-list-standard", 360, 780, 2f, Tab.CHAT, ThemeMode.STANDARD, chatDemo = true),
            Shot("ax-p360-comms-sun", 360, 780, 2f, Tab.CHAT, ThemeMode.SUN, chatDemo = true, chatRoom = "ch:0"),
            Shot("ax-p360-monitor-sun", 360, 780, 2f, Tab.MONITOR, ThemeMode.SUN),
            Shot("ax-p360-start-standard", 360, 780, 2f, Tab.SETUP, ThemeMode.STANDARD, twoRadios = true, radiosPage = meshsurvey.ui.AxRadiosPage.START),
            Shot("ax-p360-connect-standard", 360, 780, 2f, Tab.SETUP, ThemeMode.STANDARD, twoRadios = true, radiosPage = meshsurvey.ui.AxRadiosPage.CONNECT),
            Shot("ax-p360-position-sun", 360, 780, 2f, Tab.SETUP, ThemeMode.SUN, twoRadios = true, radiosPage = meshsurvey.ui.AxRadiosPage.POSITION),
            Shot("ax-p360-recording-standard", 360, 780, 2f, Tab.SETUP, ThemeMode.STANDARD, twoRadios = true, radiosPage = meshsurvey.ui.AxRadiosPage.RECORDING),
            Shot("ax-p360-sources-sun", 360, 780, 2f, Tab.SETUP, ThemeMode.SUN, twoRadios = true, radiosPage = meshsurvey.ui.AxRadiosPage.SOURCES),
            Shot("ax-p360-rxonly-standard", 360, 780, 2f, Tab.SETUP, ThemeMode.STANDARD, twoRadios = true, radiosPage = meshsurvey.ui.AxRadiosPage.RX_ONLY),
            Shot("ax-p360-rxonly-sun", 360, 780, 2f, Tab.SETUP, ThemeMode.SUN, twoRadios = true, radiosPage = meshsurvey.ui.AxRadiosPage.RX_ONLY),
            Shot("phone-map-dark", 412, 892, 2f, Tab.MAP, ThemeMode.DARK),
            Shot("phone-map-prediction-dark", 412, 892, 2f, Tab.MAP, ThemeMode.DARK, prediction = true),
            Shot("phone-monitor-dark", 412, 892, 2f, Tab.MONITOR, ThemeMode.DARK),
            Shot("phone-test-dark", 412, 892, 2f, Tab.TEST, ThemeMode.DARK),
            Shot("phone-lab-dark", 412, 892, 2f, Tab.LAB, ThemeMode.DARK),
            Shot("phone-pings-dark", 412, 892, 2f, Tab.PINGS, ThemeMode.DARK),
            Shot("desktop-pings-dark", 1280, 800, 1f, Tab.PINGS, ThemeMode.DARK),
            Shot("phone-setup-dark", 412, 892, 2f, Tab.SETUP, ThemeMode.DARK),
            Shot("phone-monitor-light", 412, 892, 2f, Tab.MONITOR, ThemeMode.LIGHT),
            Shot("desktop-map-dark", 1280, 800, 1f, Tab.MAP, ThemeMode.DARK, heard = true),
            Shot("desktop-map-prediction-light", 1280, 800, 1f, Tab.MAP, ThemeMode.LIGHT, prediction = true),
            Shot("desktop-monitor-dark", 1280, 800, 1f, Tab.MONITOR, ThemeMode.DARK, startOpen = true),
            Shot("narrow-monitor-dark", 760, 640, 1f, Tab.MONITOR, ThemeMode.DARK, startOpen = true),
            Shot("phone-history-dark", 412, 892, 2f, Tab.HISTORY, ThemeMode.DARK),
            Shot("desktop-history-light", 1280, 800, 1f, Tab.HISTORY, ThemeMode.LIGHT),
            Shot("phone-settings-dark", 412, 892, 2f, Tab.MAP, ThemeMode.DARK, settings = true),
            Shot("phone-radio-settings-dark", 412, 892, 2f, Tab.MAP, ThemeMode.DARK, settings = true, fold = "Radio settings"),
            Shot("phone-radio-settings-light", 412, 892, 2f, Tab.MAP, ThemeMode.LIGHT, settings = true, fold = "Radio settings"),
            Shot("phone-dual-dark", 412, 892, 2f, Tab.DUAL, ThemeMode.DARK),
            Shot("phone-dual-layers-tall-dark", 412, 2600, 1f, Tab.DUAL, ThemeMode.DARK, layers = true),
            Shot("desktop-dual-layers-light", 1280, 1500, 1f, Tab.DUAL, ThemeMode.LIGHT, layers = true),
            Shot("phone-test-layers-tall-dark", 412, 2600, 1f, Tab.TEST, ThemeMode.DARK, layers = true),
            Shot("phone-dual-light", 412, 892, 2f, Tab.DUAL, ThemeMode.LIGHT),
            Shot("phone-dual-landscape-dark", 892, 412, 2f, Tab.DUAL, ThemeMode.DARK),
            Shot("desktop-dual-dark", 1280, 800, 1f, Tab.DUAL, ThemeMode.DARK),
            // Android UI polish review: 360 dp, 412 dp light, short landscape and enlarged system text (1.3x)
            Shot("p360-map-dark", 360, 780, 2f, Tab.MAP, ThemeMode.DARK),
            Shot("p360-monitor-dark", 360, 780, 2f, Tab.MONITOR, ThemeMode.DARK),
            Shot("p360-setup-dark", 360, 780, 2f, Tab.SETUP, ThemeMode.DARK),
            Shot("p360-dual-dark", 360, 780, 2f, Tab.DUAL, ThemeMode.DARK),
            Shot("p412-map-light", 412, 892, 2f, Tab.MAP, ThemeMode.LIGHT),
            Shot("p412-setup-light", 412, 892, 2f, Tab.SETUP, ThemeMode.LIGHT),
            Shot("p412-monitor-font130-dark", 412, 892, 2f, Tab.MONITOR, ThemeMode.DARK, fontScale = 1.3f),
            Shot("p412-map-font130-dark", 412, 892, 2f, Tab.MAP, ThemeMode.DARK, fontScale = 1.3f),
            Shot("land-map-dark", 780, 360, 2f, Tab.MAP, ThemeMode.DARK),
            Shot("p360-map-heading-dark", 360, 780, 2f, Tab.MAP, ThemeMode.DARK, headingUp = 35.0),
            Shot("desktop-map-heading-light", 1280, 800, 1f, Tab.MAP, ThemeMode.LIGHT, headingUp = 35.0),
            Shot("land-monitor-dark", 780, 360, 2f, Tab.MONITOR, ThemeMode.DARK),
            Shot("p360-history-dark", 360, 780, 2f, Tab.HISTORY, ThemeMode.DARK),
            Shot("p360-lab-dark", 360, 780, 2f, Tab.LAB, ThemeMode.DARK),
            Shot("phone-device-prediction-dark", 412, 892, 2f, Tab.MAP, ThemeMode.DARK, devicePrediction = true),
            Shot("desktop-device-prediction-light", 1280, 800, 1f, Tab.MAP, ThemeMode.LIGHT, devicePrediction = true),
            // Windows layout: sidebar (expanded, collapsed), full-width table with the packet panel, split view, narrow and large text
            Shot("desktop-monitor-selected-dark", 1280, 800, 1f, Tab.MONITOR, ThemeMode.DARK, selectRow = 2),
            Shot("desktop-monitor-collapsed-light", 1280, 800, 1f, Tab.MONITOR, ThemeMode.LIGHT, sidebar = true),
            Shot("desktop-split-dark", 1440, 860, 1f, Tab.MONITOR, ThemeMode.DARK, heard = true, split = true),
            Shot("desktop-monitor-font130-dark", 1280, 800, 1f, Tab.MONITOR, ThemeMode.DARK, fontScale = 1.3f, selectRow = 0),
            Shot("desktop-setup-dark", 1280, 800, 1f, Tab.SETUP, ThemeMode.DARK),
            Shot("narrow-map-dark", 760, 640, 1f, Tab.MAP, ThemeMode.DARK),
            // Follow one bad minute (Astra 07): the three scenarios on a phone and on Windows (fixed minutes, render only)
            Shot("review-gap-phone-dark", 412, 892, 2f, Tab.MAP, ThemeMode.DARK, review = "gap"),
            Shot("review-both-phone-dark", 412, 892, 2f, Tab.MAP, ThemeMode.DARK, review = "both"),
            Shot("review-one-phone-light", 412, 892, 2f, Tab.MAP, ThemeMode.LIGHT, review = "one"),
            Shot("review-gap-desktop-dark", 1440, 900, 1f, Tab.MAP, ThemeMode.DARK, review = "gap"),
            Shot("review-both-desktop-light", 1440, 900, 1f, Tab.MAP, ThemeMode.LIGHT, review = "both"),
            Shot("review-one-desktop-dark", 1440, 900, 1f, Tab.MAP, ThemeMode.DARK, review = "one"),
            // Field Edition (toolkit pre-alpha) themes
            Shot("fe-phone-map-ranger", 412, 892, 2f, Tab.MAP, ThemeMode.RANGER),
            // phone redesign (Astra pack 14): Live packets under Comms, and the tapped square's summary sheet
            Shot("fe-phone-monitor-ranger", 412, 892, 2f, Tab.MONITOR, ThemeMode.RANGER),
            Shot("fe-phone-cell-half-ranger", 412, 892, 2f, Tab.MAP, ThemeMode.RANGER, inspect = true, sheetLevel = 1),
            Shot("fe-phone-radios-ranger", 412, 892, 2f, Tab.SETUP, ThemeMode.RANGER),
            Shot("fe-p360-radios-night", 360, 780, 2f, Tab.SETUP, ThemeMode.NIGHT),
            Shot("fe-phone-settings-coyote", 412, 892, 2f, Tab.MAP, ThemeMode.COYOTE, settings = true),
            Shot("fe-phone-dual-night", 412, 892, 2f, Tab.DUAL, ThemeMode.NIGHT),
            Shot("fe-desktop-compare-night", 1280, 800, 1f, Tab.DUAL, ThemeMode.NIGHT),
            Shot("fe-phone-compare-demo-ranger", 412, 892, 2f, Tab.DUAL, ThemeMode.RANGER, compareDemo = true),
            Shot("fe-desktop-compare-demo-ranger", 1280, 900, 1f, Tab.DUAL, ThemeMode.RANGER, compareDemo = true),
            Shot("fe-desktop-compare-demo-tall-night", 1280, 1700, 1f, Tab.DUAL, ThemeMode.NIGHT, compareDemo = true),
            Shot("fe-phone-compare-demo-tall-coyote", 412, 2600, 1f, Tab.DUAL, ThemeMode.COYOTE, compareDemo = true, compareOpen = true),
            Shot("fe-phone-intro-night", 412, 892, 2f, Tab.HOME, ThemeMode.NIGHT, intro = 0.8f),
            Shot("fe-desktop-intro-ranger", 1280, 800, 1f, Tab.HOME, ThemeMode.RANGER, intro = 0.62f),
            Shot("fe-p360-nav-night", 360, 780, 2f, Tab.MAP, ThemeMode.NIGHT),
            Shot("fe-p360-nav-font130-night", 360, 780, 2f, Tab.MAP, ThemeMode.NIGHT, fontScale = 1.3f),
            Shot("fe-desktop-sidebar-ranger", 1280, 800, 1f, Tab.MAP, ThemeMode.RANGER),
            Shot("fe-desktop-sidebar-collapsed-ranger", 1280, 800, 1f, Tab.MAP, ThemeMode.RANGER, sidebar = true),
            Shot("fe-phone-diagnostics-demo-ranger", 412, 1400, 2f, Tab.DIAGNOSTICS, ThemeMode.RANGER, diagnosticsDemo = true),
            Shot("fe-phone-chat-demo-ranger", 412, 892, 2f, Tab.CHAT, ThemeMode.RANGER, chatDemo = true),
            Shot("fe-phone-chat-open-ranger", 412, 892, 2f, Tab.CHAT, ThemeMode.RANGER, chatDemo = true, chatRoom = "ch:0"),
            Shot("fe-p360-chat-open-night", 360, 780, 2f, Tab.CHAT, ThemeMode.NIGHT, chatDemo = true, chatRoom = "ch:0"),
            Shot("fe-desktop-chat-demo-night", 1280, 800, 1f, Tab.CHAT, ThemeMode.NIGHT, chatDemo = true),
            Shot("fe-phone-admin-demo-night", 412, 892, 2f, Tab.ADMIN, ThemeMode.NIGHT, adminDemo = true),
            Shot("fe-phone-rfcalc-coyote", 412, 892, 2f, Tab.RF, ThemeMode.COYOTE),
            Shot("fe-desktop-rfcalc-night", 1280, 800, 1f, Tab.RF, ThemeMode.NIGHT),
            Shot("fe-desktop-admin-demo-ranger", 1280, 900, 1f, Tab.ADMIN, ThemeMode.RANGER, adminDemo = true),
            Shot("fe-phone-dashboard-ranger", 412, 892, 2f, Tab.HOME, ThemeMode.RANGER),
            Shot("fe-desktop-dashboard-night", 1280, 800, 1f, Tab.HOME, ThemeMode.NIGHT, twoRadios = true),
            Shot("fe-phone-fleet-demo-night", 412, 892, 2f, Tab.FLEET, ThemeMode.NIGHT, fleetDemo = true),
            Shot("fe-desktop-fleet-demo-ranger", 1280, 900, 1f, Tab.FLEET, ThemeMode.RANGER, fleetDemo = true),
            Shot("fe-phone-observer-demo-coyote", 412, 1500, 2f, Tab.OBSERVER, ThemeMode.COYOTE, observerDemo = true),
            Shot("fe-desktop-observer-demo-night", 1280, 1300, 1f, Tab.OBSERVER, ThemeMode.NIGHT, observerDemo = true),
            Shot("fe-phone-routes-demo-ranger", 412, 892, 2f, Tab.ROUTES, ThemeMode.RANGER, routesDemo = true),
            Shot("fe-desktop-routes-demo-night", 1280, 900, 1f, Tab.ROUTES, ThemeMode.NIGHT, routesDemo = true),
            Shot("fe-phone-map-route-night", 412, 892, 2f, Tab.MAP, ThemeMode.NIGHT, routesDemo = true, routeOnMap = true, zoom = 13.0),
            Shot("fe-phone-topology-demo-night", 412, 892, 2f, Tab.TOPOLOGY, ThemeMode.NIGHT, topologyDemo = true),
            Shot("fe-desktop-topology-demo-ranger", 1280, 900, 1f, Tab.TOPOLOGY, ThemeMode.RANGER, topologyDemo = true),
            // Repeater web, Network scope inside the real app: the demo, and real mode with this simulated station's own records
            Shot("fe-phone-network-demo", 412, 892, 2f, Tab.TOPOLOGY, ThemeMode.NIGHT, topologyDemo = true, networkScope = true),
            Shot("fe-desktop-network-demo", 1280, 900, 1f, Tab.TOPOLOGY, ThemeMode.RANGER, topologyDemo = true, networkScope = true),
            Shot("fe-desktop-network-live", 1280, 900, 1f, Tab.TOPOLOGY, ThemeMode.RANGER, networkScope = true),
            Shot("fe-phone-activepreview-demo-coyote", 412, 892, 2f, Tab.ACTIVE_PREVIEW, ThemeMode.COYOTE, activePreviewDemo = true),
            Shot("fe-desktop-activepreview-demo-night", 1280, 900, 1f, Tab.ACTIVE_PREVIEW, ThemeMode.NIGHT, activePreviewDemo = true),
            Shot("fe-phone-solar-ranger", 412, 892, 2f, Tab.SOLAR, ThemeMode.RANGER),
            Shot("fe-desktop-solar-coyote", 1280, 900, 1f, Tab.SOLAR, ThemeMode.COYOTE),
            Shot("fe-phone-deployments-demo-night", 412, 892, 2f, Tab.DEPLOYMENTS, ThemeMode.NIGHT, deploymentsDemo = true),
            Shot("fe-desktop-deployments-demo-ranger", 1280, 900, 1f, Tab.DEPLOYMENTS, ThemeMode.RANGER, deploymentsDemo = true),
            // Project Desk: start choices (no project yet), the demo project's home, link check and coverage replay
            Shot("fe-p360-projects-start-night", 360, 800, 2f, Tab.PROJECTS, ThemeMode.NIGHT),
            Shot("fe-p360-projects-demo-night", 360, 800, 2f, Tab.PROJECTS, ThemeMode.NIGHT, projectsDemo = true),
            Shot("fe-p360-projects-link-night", 360, 1400, 2f, Tab.PROJECTS, ThemeMode.NIGHT, projectsDemo = true, projectSection = "link"),
            Shot("fe-p360-projects-replay-night", 360, 1400, 2f, Tab.PROJECTS, ThemeMode.NIGHT, projectsDemo = true, projectSection = "replay"),
            Shot("fe-desktop-projects-link-ranger", 1280, 1100, 1f, Tab.PROJECTS, ThemeMode.RANGER, projectsDemo = true, projectSection = "link"),
            Shot("fe-desktop-projects-replay-ranger", 1280, 1100, 1f, Tab.PROJECTS, ThemeMode.RANGER, projectsDemo = true, projectSection = "replay"),
            Shot("fe-p360-solar-sunarc-night", 360, 4300, 2f, Tab.SOLAR, ThemeMode.NIGHT),
            Shot("fe-p360-passport-demo-night", 360, 1400, 2f, Tab.DEPLOYMENTS, ThemeMode.NIGHT, deploymentsDemo = true, projectsDemo = true),
            Shot("fe-phone-diagnostics-demo-coyote", 412, 892, 2f, Tab.DIAGNOSTICS, ThemeMode.COYOTE, diagnosticsDemo = true),
            Shot("fe-desktop-diagnostics-demo-night", 1280, 900, 1f, Tab.DIAGNOSTICS, ThemeMode.NIGHT, diagnosticsDemo = true),
            Shot("fe-phone-offline-maps-demo-ranger", 412, 1700, 2f, Tab.OFFLINE_MAPS, ThemeMode.RANGER, offlineDemo = true),
            Shot("fe-desktop-offline-maps-demo-coyote", 1280, 1100, 1f, Tab.OFFLINE_MAPS, ThemeMode.COYOTE, offlineDemo = true),
            Shot("fe-phone-netsim-demo-night", 412, 2000, 2f, Tab.NETSIM, ThemeMode.NIGHT, netsimDemo = true),
            Shot("fe-desktop-netsim-demo-ranger", 1280, 1500, 1f, Tab.NETSIM, ThemeMode.RANGER, netsimDemo = true),
            Shot("fe-phone-firmware-demo-coyote", 412, 1700, 2f, Tab.FIRMWARE, ThemeMode.COYOTE, firmwareDemo = true),
            Shot("fe-desktop-firmware-demo-night", 1280, 1300, 1f, Tab.FIRMWARE, ThemeMode.NIGHT, firmwareDemo = true),
            Shot("fe-phone-compare-night", 412, 892, 2f, Tab.DUAL, ThemeMode.NIGHT),
            Shot("fe-p412-monitor-font130-ranger", 412, 892, 2f, Tab.MONITOR, ThemeMode.RANGER, fontScale = 1.3f),
            Shot("fe-desktop-map-coyote", 1280, 800, 1f, Tab.MAP, ThemeMode.COYOTE, heard = true),
            Shot("fe-desktop-split-ranger", 1440, 900, 1f, Tab.MONITOR, ThemeMode.RANGER, heard = true, split = true),
            Shot("fe-phone-tools-ranger", 412, 892, 2f, Tab.MAP, ThemeMode.RANGER, tools = true),
            Shot("fe-desktop-tools-ranger", 1280, 800, 1f, Tab.MAP, ThemeMode.RANGER, tools = true),
            Shot("fe-phone-tools-night", 412, 892, 2f, Tab.MAP, ThemeMode.NIGHT, tools = true),
            Shot("fe-p360-tools-night", 360, 780, 2f, Tab.MAP, ThemeMode.NIGHT, tools = true),
            Shot("fe-p360-tools-font130-night", 360, 780, 2f, Tab.MAP, ThemeMode.NIGHT, tools = true, fontScale = 1.3f),
            Shot("fe-desktop-tools-coyote", 1280, 800, 1f, Tab.MAP, ThemeMode.COYOTE, tools = true),
            Shot("fe-phone-welcome-ranger", 412, 892, 2f, Tab.MAP, ThemeMode.RANGER, welcome = true),
            Shot("fe-phone-safecolours-ranger", 412, 892, 2f, Tab.MAP, ThemeMode.RANGER, safeColours = true),
            Shot("fe-phone-sitefinder-ranger", 412, 892, 2f, Tab.MAP, ThemeMode.RANGER, siteFinder = true, siteDialog = true),
            Shot("fe-phone-linkplan-tall-coyote", 412, 2000, 1f, Tab.MAP, ThemeMode.COYOTE, linkPlan = true),
            Shot("fe-phone-ready-tall-ranger", 412, 1500, 1f, Tab.MAP, ThemeMode.RANGER, ready = true),
            Shot("fe-phone-ai-look-over-tall-ranger", 412, 1500, 1f, Tab.MONITOR, ThemeMode.RANGER, ai = true),
            Shot("fe-desktop-ai-look-over-night", 1280, 800, 1f, Tab.DIAGNOSTICS, ThemeMode.NIGHT, ai = true),
            Shot("fe-desktop-predcheck-coyote", 1280, 900, 1f, Tab.MAP, ThemeMode.COYOTE, prediction = true, predCheck = true),
            Shot("fe-desktop-predswipe-ranger", 1280, 800, 1f, Tab.MAP, ThemeMode.RANGER, prediction = true, predSwipe = true),
            Shot("fe-desktop-lastping-ranger", 1280, 800, 1f, Tab.MAP, ThemeMode.RANGER, lastPing = true),
            Shot("fe-phone-predswipe-night", 412, 892, 2f, Tab.MAP, ThemeMode.NIGHT, prediction = true, predSwipe = true),
            Shot("fe-phone-lastping-ranger", 412, 892, 2f, Tab.MAP, ThemeMode.RANGER, lastPing = true),
            Shot("fe-phone-sitefinder-tall-ranger", 412, 2600, 1f, Tab.MAP, ThemeMode.RANGER, siteFinder = true, siteDialog = true),
            Shot("fe-phone-map-sites-night", 412, 892, 2f, Tab.MAP, ThemeMode.NIGHT, siteFinder = true),
            Shot("fe-phone-signal-distance-ranger", 412, 892, 2f, Tab.MAP, ThemeMode.RANGER, distance = true),
            Shot("fe-desktop-overlap-night", 1280, 800, 1f, Tab.MAP, ThemeMode.NIGHT, overlap = true),
            Shot("fe-desktop-network-night", 1280, 800, 1f, Tab.MAP, ThemeMode.NIGHT, network = true),
            Shot("fe-phone-revisit-coyote", 412, 892, 2f, Tab.MAP, ThemeMode.COYOTE, revisit = true),
            Shot("fe-phone-revisit-trip-tall-night", 412, 1400, 2f, Tab.MAP, ThemeMode.NIGHT, revisit = true, alongTrip = true),
            Shot("fe-phone-revisit-pred-tall-ranger", 412, 1400, 2f, Tab.MAP, ThemeMode.RANGER, prediction = true, revisit = true),
            Shot("fe-phone-trip-review-ranger", 412, 892, 2f, Tab.MAP, ThemeMode.RANGER, trip = true),
            Shot("fe-phone-site-inspector-night", 412, 892, 2f, Tab.MAP, ThemeMode.NIGHT, site = true),
            Shot("fe-phone-cell-peek-ranger", 412, 892, 2f, Tab.MAP, ThemeMode.RANGER, inspect = true),
            Shot("fe-phone-cell-half-coyote", 412, 892, 2f, Tab.MAP, ThemeMode.COYOTE, inspect = true, sheetLevel = 1),
            Shot("fe-land-cell-side-ranger", 892, 412, 2f, Tab.MAP, ThemeMode.RANGER, inspect = true, sheetLevel = 1),
            Shot("fe-phone-map-groups-night", 412, 892, 2f, Tab.MAP, ThemeMode.NIGHT, zoom = 11.0),
            Shot("fe-phone-map-chips-coyote", 412, 892, 2f, Tab.MAP, ThemeMode.COYOTE, filtered = true),
            Shot("fe-desktop-style-overlap-coyote", 1280, 800, 1f, Tab.MAP, ThemeMode.COYOTE, style = meshsurvey.core.map.MapStyle.OVERLAP),
            Shot("fe-desktop-style-age-ranger", 1280, 800, 1f, Tab.MAP, ThemeMode.RANGER, style = meshsurvey.core.map.MapStyle.AGE),
            Shot("fe-desktop-inspector-coyote", 1280, 800, 1f, Tab.MAP, ThemeMode.COYOTE, inspect = true),
            Shot("fe-desktop-workspace-review-ranger", 1280, 800, 1f, Tab.MAP, ThemeMode.RANGER, workspace = "review"),
            Shot("narrow-monitor-selected-dark", 760, 640, 1f, Tab.MONITOR, ThemeMode.DARK, selectRow = 1),
        )
        val dual = dualStation(tmp)
        val sites = syntheticSites(world.centerLat, world.centerLon)
        // the video chart the Dual tab exports, drawn from the same scripted run
        try {
            val run = dual.second(dual.first)
            val now = run.a.clock.wallMs()
            val r = LiveCompare.compare(dual.first.store, run.a.radioLabel() to run.a.radio.info.myNodeNum!!, run.b.radioLabel() to run.b.radio.info.myNodeNum!!,
                run.startMs, now, run.a.openWindow(now), run.b.openWindow(now))
            val m = androidx.compose.ui.text.TextMeasurer(androidx.compose.ui.text.font.createFontFamilyResolver(), Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr)
            val img = renderRunPng(m, DualScoring.score(r), run.startMs, now, "!1a2b3c4d (TBEAM)", "!5e6f7081 (HELTEC V3)", "LONG_FAST · 40 min · no link gaps detected")
            File(out, "export-dual-run.png").writeBytes(encodePng(img)!!)
            println("rendered export-dual-run")
        } catch (e: Throwable) { System.err.println("FAILED export-dual-run: ${e.stackTraceToString()}"); return 1 }
        var failures = 0
        // SCREENS_ONLY=a,b renders only the shots whose names contain one of those words (for a quick local look)
        val only = System.getenv("SCREENS_ONLY")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }
        for (s in shots.filter { sh -> only == null || only.any { it in sh.name } }) {
            try {
                val scene = ImageComposeScene((s.wDp * s.density).toInt(), (s.hDp * s.density).toInt(), Density(s.density, s.fontScale)) {
                    val st = if ((s.tab == Tab.DUAL && !s.compareDemo) || s.twoRadios) dual.first else station
                    MeshSurveyApp(st, platform, runTickLoop = false, initialTab = s.tab, allowAutoUpload = false, initialSettings = s.settings,
                        uiVariant = if (s.android) meshsurvey.ui.UiVariant.ANDROID else meshsurvey.ui.UiVariant.DESKTOP, introAt = s.intro) { m ->
                        m.compareDemo = s.compareDemo
                        meshsurvey.ui.axRadiosStartPage = s.radiosPage
                        m.compareDetailsOpen = s.compareOpen
                        m.chatDemo = s.chatDemo
                        m.chatRoom = s.chatRoom
                        m.adminDemo = s.adminDemo
                        m.fleetDemo = s.fleetDemo
                        m.observerDemo = s.observerDemo
                        m.topologyDemo = s.topologyDemo
                        m.networkScope = s.networkScope
                        m.activePreviewDemo = s.activePreviewDemo
                        m.deploymentsDemo = s.deploymentsDemo
                        m.projects.demo = s.projectsDemo; m.projects.section = s.projectSection
                        if (s.projectsDemo && s.tab == Tab.DEPLOYMENTS) m.passportProject = meshsurvey.ui.projects.ProjectsState.DEMO_ID
                        m.diagnosticsDemo = s.diagnosticsDemo
                        if (s.firmwareDemo) m.firmwareUpdates.showExample()
                        if (s.netsimDemo) {
                            m.netSim.demo = meshsurvey.core.toolkit.NetSim.demo(world.centerLat, world.centerLon)
                            m.netSim.includeReal = false
                            m.netSim.selectedId = 1
                            m.netSim.recompute()
                        }
                        if (s.offlineDemo) {
                            m.offlineMaps.demo = meshsurvey.ui.demoOfflineAreas(world.centerLat, world.centerLon, clock.wallMs())
                            m.mapViewPx = (s.wDp * s.density * 0.8f) to (s.hDp * s.density * 0.35f)
                        }
                        if (s.routesDemo) {
                            m.routesDemo = true; m.routesDemoAt = world.centerLat to world.centerLon
                            if (s.routeOnMap) m.shownRoute = meshsurvey.ui.demoRoutes(world.centerLat, world.centerLon).first.first()
                        }
                        if (s.tab == Tab.DUAL && !s.compareDemo) { dual.second(st).let { r -> m.dualRuns[r.a.radio.info.protocol.tag] = r }; m.dualChecklistOpen = false } else if (!s.twoRadios) m.engine = sim
                        if (s.layers) m.visual = meshsurvey.ui.instruments.VisualSettings(level = meshsurvey.ui.instruments.Detail.ENHANCED)
                        s.review?.let { kind -> reviewFixture(kind, clock.wallMs()).let { (d, at) -> m.review.showFixed(d, at, "check") } }
                        m.settingsFold = s.fold
                        m.sidebarCollapsed = s.sidebar
                        m.splitView = s.split
                        m.monitorSelectRow = s.selectRow
                        m.theme = s.theme
                        m.startOpen = s.startOpen
                        m.mapFilter = MapFilter(predictionId = if (s.prediction) pid else null, showHeard = s.heard, cellM = 250)
                        s.style?.let { m.mapFilter = m.mapFilter.copy(style = it) }
                        if (s.inspect) { m.mapSelectAt = world.centerLat + 0.012 to world.centerLon; m.mapSelectLevel = s.sheetLevel }
                        if (s.filtered) m.mapFilter = m.mapFilter.copy(range = meshsurvey.core.map.TimeRange.DAY, protocol = "meshtastic", minSnr = -5.0)
                        if (s.devicePrediction) { m.openPrediction = true; m.openDevicePrediction = true }
                        if (s.tools) m.openTools = true
                        if (s.siteFinder) {
                            m.siteFinder = sites
                            // one result saved for a field check, so the saved list and the S1 marker show
                            sites?.sites?.getOrNull(1)?.let { st -> m.savedSitesCache = listOf(meshsurvey.core.plan.SavedSites.from(sites, st, 1, 1_765_000_000_000L)) }
                        }
                        if (s.siteDialog) m.openSiteFinder = true
                        if (s.linkPlan) { m.linkPlan = syntheticLink(world.centerLat, world.centerLon); m.openLinkPlan = true }
                        if (s.ready) m.openReadiness = true
                        if (s.ai) m.aiLookOver = meshsurvey.ui.AiAsk()
                        if (s.predCheck) m.openPredCheck = true
                        m.predSwipe = s.predSwipe
                        m.showWelcome = s.welcome
                        m.signalPalette = if (s.safeColours) meshsurvey.core.map.SignalPalette.COLOUR_SAFE else meshsurvey.core.map.SignalPalette.STANDARD
                        meshsurvey.core.map.Scales.palette = m.signalPalette
                        if (s.lastPing) {
                            // Synthetic answers to one ping: two simulated repeaters, one ID the node list does not have; one local name.
                            val reps = sim.store.knownNodes().filter { meshsurvey.core.map.NodeIdentity.isRepeater(it) }
                            fun hid(n: meshsurvey.core.model.KnownNode) = if (n.protocol == "meshcore") "mc:" + meshsurvey.core.map.NodeIdentity.keyHex(n).take(4)
                                else "mt:!" + meshsurvey.core.map.NodeIdentity.keyHex(n)
                            val heard = reps.take(2).mapIndexed { i, n -> meshsurvey.core.probe.ProbeHeard(hid(n), snr = 7.25 - i * 5.5, rssi = -88 - i * 9, hops = 1) } +
                                meshsurvey.core.probe.ProbeHeard("mc:7e", snr = -6.5, rssi = -112, hops = 1)
                            val sent = 1_765_000_000_000L
                            m.lastPingDemo = listOf(meshsurvey.core.probe.ProbeResult("demo", null, null, meshsurvey.core.probe.ProbeKind.MC_PING, sent,
                                world.centerLat, world.centerLon, 5.0, null, meshsurvey.core.probe.ProbeOutcome.HEARD, null, heard, "demo"))
                            m.lastPingDemoNow = sent + 42_000
                            reps.firstOrNull()?.let { m.aliases = mapOf(it.nodeId to "Water tower") }
                        }
                        if (s.revisit) { m.revisitAlongTrip = s.alongTrip; m.openRevisit = true }
                        if (s.trip) { m.tripReviewFirst = true; m.openTripReview = true }
                        if (s.site) {
                            val top = meshsurvey.core.toolkit.ObservedOverlap.sites(sim.store.observations(meshsurvey.core.store.ObsFilter()), sim.store.knownNodes()).firstOrNull()?.first
                            if (top != null) m.inspectSite = top else System.err.println("site shot: no heard site in the simulation")
                        }
                        if (s.overlap) {
                            val known = sim.store.knownNodes(); val o = sim.store.observations(meshsurvey.core.store.ObsFilter())
                            val two = meshsurvey.core.toolkit.ObservedOverlap.sites(o, known).take(2).map { it.first }
                            if (two.size == 2) {
                                val r = meshsurvey.core.toolkit.ObservedOverlap.compute(meshsurvey.core.map.Grid(250.0), o, sim.store.track(), two[0], two[1], known)
                                m.overlap = meshsurvey.ui.OverlapShown(r, meshsurvey.ui.siteLabel(two[0]), meshsurvey.ui.siteLabel(two[1]))
                            } else System.err.println("overlap shot: fewer than two sites in the simulation")
                            m.mapFilter = m.mapFilter.copy(showGrid = false)
                        }
                        if (s.network) {
                            val known = sim.store.knownNodes(); val o = sim.store.observations(meshsurvey.core.store.ObsFilter())
                            val heard = meshsurvey.core.toolkit.ObservedOverlap.sites(o, known).map { it.first }
                            val kind = heard.groupingBy { it.protocol }.eachCount().maxByOrNull { it.value }?.key
                            val net = heard.filter { it.protocol == kind }.take(meshsurvey.core.toolkit.ObservedOverlap.MAX_SITES)
                            if (net.size >= 2) {
                                val r = meshsurvey.core.toolkit.ObservedOverlap.computeNetwork(meshsurvey.core.map.Grid(250.0), o, sim.store.track(), net, known)
                                m.overlap = meshsurvey.ui.OverlapShown(r, "", "", net.map { meshsurvey.ui.siteLabel(it) })
                            } else System.err.println("network shot: fewer than two sites of one kind in the simulation")
                            m.mapFilter = m.mapFilter.copy(showGrid = false)
                        }
                        if (s.distance) {
                            val hex = world.repeaterNum.toString(16).padStart(8, '0')
                            m.signalDistanceSite = sim.store.knownNodes().firstOrNull { meshsurvey.core.map.NodeIdentity.keyHex(it) == hex && it.lat != null }
                            m.openSignalDistance = true
                        }
                        s.workspace?.let { id -> m.applyWorkspace(meshsurvey.core.toolkit.Workspaces.BUILT_IN.first { it.id == id }) }
                        m.map.centerOn(world.centerLat, world.centerLon, s.zoom ?: 13.0)
                        m.centeredOnce = true
                        s.headingUp?.let { b -> m.tiles.use(meshsurvey.ui.BaseMap.SATELLITE); m.mapFollow = true; m.mapHeadingUp = true; m.map.bearing = b }
                    }
                }
                repeat(10) { scene.render(System.nanoTime()); Thread.sleep(400) }   // history reads and names places in the background
                val img = scene.render(System.nanoTime())
                File(out, s.name + ".png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                scene.close()
                println("rendered ${s.name}")
            } catch (e: Throwable) {
                failures++
                System.err.println("FAILED ${s.name}: ${e.stackTraceToString()}")
            }
        }
        // WisBlock slot picker in the redesign's style (Astra pack 14, frames 42/43, W07): board, picker, preview, a two-slot board
        // with the hatched cover, the Windows workspace, Bright sun, and 130 % text.
        class BuilderShot(val name: String, val phone: Boolean, val demo: meshsurvey.ui.builder.SlotDemo, val theme: ThemeMode = ThemeMode.STANDARD, val font: Float = 1f)
        val d7 = mapOf("CORE" to "RAK4631", "A" to "RAK1906")
        val builderShots = listOf(
            BuilderShot("builder-phone-board-standard", true, meshsurvey.ui.builder.SlotDemo("RAK19007", d7)),
            BuilderShot("builder-phone-picker-standard", true, meshsurvey.ui.builder.SlotDemo("RAK19007", d7, pick = "A")),
            BuilderShot("builder-phone-preview-standard", true, meshsurvey.ui.builder.SlotDemo("RAK19007", d7, pick = "B", preview = "RAK12002")),
            BuilderShot("builder-phone-span-standard", true, meshsurvey.ui.builder.SlotDemo("RAK19010", mapOf("CORE" to "RAK4631", "A" to "RAK12500"), pick = "B")),
            BuilderShot("builder-phone-board-sun", true, meshsurvey.ui.builder.SlotDemo("RAK19010", mapOf("CORE" to "RAK4631", "A" to "RAK12500", "IO" to "RAK13300")), ThemeMode.SUN),
            BuilderShot("builder-phone-picker-font130-standard", true, meshsurvey.ui.builder.SlotDemo("RAK19007", d7, pick = "A"), font = 1.3f),
            BuilderShot("builder-desktop-review-standard", false, meshsurvey.ui.builder.SlotDemo("RAK19007", d7)),
            BuilderShot("builder-desktop-picker-sun", false, meshsurvey.ui.builder.SlotDemo("RAK19010", mapOf("CORE" to "RAK4631", "A" to "RAK12500"), pick = "B"), ThemeMode.SUN),
        )
        for (sh in builderShots.filter { sh -> only == null || only.any { it in sh.name } }) {
            try {
                val (w, h, d) = if (sh.phone) Triple(412, 892, 2f) else Triple(1280, 800, 1f)
                val scene = ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d, sh.font)) {
                    meshsurvey.ui.MeshSurveyTheme(sh.theme, systemDark = sh.theme.isDark(false)) { meshsurvey.ui.builder.SlotAssemblyReview(station.store, sh.phone, sh.demo) }
                }
                repeat(16) { scene.render(System.nanoTime()); Thread.sleep(500) }   // models load and the 3D view renders in the background
                val img = scene.render(System.nanoTime())
                File(out, "${sh.name}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                scene.close()
                println("rendered ${sh.name}")
            } catch (e: Throwable) {
                failures++
                System.err.println("FAILED ${sh.name}: ${e.stackTraceToString()}")
            }
        }
        return if (failures == 0) 0 else 1
    }

    /** A radio driven by hand (no simulator): the dual-radio shots feed both radios the same packets with their own signal levels. */
    private class ScriptLink(val node: Long) : RadioLink {
        override val kind = LinkKind.SERIAL
        override val description = "screens"
        var l: RadioLink.Listener? = null
        var lastWant: Long? = null
        /** A later want_config (the app's link poll) is answered on the next tick, like a real radio. */
        var pending: Long? = null
        override fun start(listener: RadioLink.Listener) { l = listener; listener.onLinkState(LinkState.CONNECTED) }
        override fun send(toRadio: ByteArray): Boolean { Wire.parse(toRadio).f(3)?.let { lastWant = it.u32; pending = it.u32 }; return true }
        override fun tick() {
            val n = pending ?: return
            pending = null
            l?.onFromRadio(FromRadioEncoder.myInfo(node)); l?.onFromRadio(FromRadioEncoder.configComplete(n))
        }
        override fun close() { l?.onLinkState(LinkState.DISCONNECTED, "closed") }
    }

    /**
     * Two radios (distinct node numbers and hardware) hearing 40 minutes of shared traffic: most packets by both, more
     * heard by A alone than by B alone. Returns the station and the run to show (started when both were ready).
     */
    private fun dualStation(tmp: File): Pair<Station, (Station) -> DualRun> {
        val clock = ManualClock(System.currentTimeMillis() - 3_600_000L, 5_000_000L)
        val st = Station(SqlStore(JdbcSqlDriver("jdbc:sqlite:" + File(tmp, "dual.db").absolutePath)), clock, Edition.LITE, "screens")
        val ea = st.primary; val eb = st.addReceiver()
        val la = ScriptLink(0x1a2b3c4dL); val lb = ScriptLink(0x5e6f7081L)
        ea.connect(la); eb.connect(lb)
        for ((l, node, hw) in listOf(Triple(la, 0x1a2b3c4dL, 4), Triple(lb, 0x5e6f7081L, 43))) {
            l.l!!.onFromRadio(FromRadioEncoder.myInfo(node))
            l.l!!.onFromRadio(FromRadioEncoder.metadata("2.7.15", hw))
            l.l!!.onFromRadio(FromRadioEncoder.loraConfig(0, 1, 20, 3, true))
            l.l!!.onFromRadio(FromRadioEncoder.configComplete(l.lastWant!!))
            l.pending = null
        }
        val start = clock.wallMs()
        val rnd = java.util.Random(7)
        val senders = listOf(0x11110001L, 0x11110002L, 0x11110003L, 0x11110004L, 0x11110005L, 0x11110006L)
        for (i in 0 until 240) {
            clock.advance(10_000); st.tick()
            val from = senders[i % senders.size]
            val base = -95 - rnd.nextInt(25)
            val roll = rnd.nextInt(100)
            val rx = clock.wallMs() / 1000
            if (roll < 82 || roll >= 95) la.l!!.onFromRadio(FromRadioEncoder.packet(from, BROADCAST, 1000L + i, Port.TELEMETRY, byteArrayOf(),
                snr = (base + 125) / 4f, rssi = base + 2, rxTime = rx))
            if (roll < 82 || roll in 92..94) lb.l!!.onFromRadio(FromRadioEncoder.packet(from, BROADCAST, 1000L + i, Port.TELEMETRY, byteArrayOf(),
                snr = (base + 122) / 4f, rssi = base - 1, rxTime = rx))
        }
        return st to { s -> DualRun(s.primary, s.receivers.value[1], start, LinkHealth(), LinkHealth()) }
    }

    /** Concentric square-ish rings (GeoJSON, Site Planner style) of predicted dBm around a point. */
    /** A site finder result over made-up terrain (two hills on a gentle plain), so the screen and map pins can be drawn. */
    /**
     * Twenty made-up minutes for two receivers (render only, never stored): "gap" = receiver A not logging for minutes 15-16,
     * "both" = both receivers dip in minute 15, "one" = only A dips. Returns the data and the minute to select.
     */
    private fun reviewFixture(kind: String, nowMs: Long): Pair<meshsurvey.core.review.ReviewLoader.Data, Long> {
        val t0 = meshsurvey.core.review.ReviewTimeline.binStart(nowMs) - 20 * meshsurvey.core.review.ReviewTimeline.BIN_MS
        val a = meshsurvey.core.review.ReviewTimeline.Observer(meshsurvey.core.review.ReviewTimeline.observerKey(null, 0x0a1b2c3dL, "meshtastic"), "Truck roof", 0x0a1b2c3dL, null, "meshtastic")
        val b = meshsurvey.core.review.ReviewTimeline.Observer(meshsurvey.core.review.ReviewTimeline.observerKey(null, 0x0a1b2c3eL, "meshtastic"), "Dash mount", 0x0a1b2c3eL, null, "meshtastic")
        val usualA = listOf(12, 11, 13, 12, 14, 12, 11, 12, 13, 12, 12, 14, 11, 12, 13, 12, 12, 13, 11, 12)
        val usualB = listOf(10, 10, 11, 9, 10, 11, 10, 9, 10, 11, 10, 10, 9, 10, 11, 10, 10, 9, 10, 11)
        val countA = usualA.mapIndexed { i, n -> when { kind == "gap" && i in 15..16 -> 0; kind != "gap" && i == 15 -> 3; else -> n } }
        val countB = usualB.mapIndexed { i, n -> if (kind == "both" && i == 15) 2 else n }
        val act = (0 until 20).flatMap { i -> listOf(
            meshsurvey.core.review.ReviewTimeline.Activity(a.key, t0 + i * meshsurvey.core.review.ReviewTimeline.BIN_MS, countA[i], countA[i] - 2.coerceAtMost(countA[i]), 2.coerceAtMost(countA[i]), t0 + i * meshsurvey.core.review.ReviewTimeline.BIN_MS + 50_000, 6.0),
            meshsurvey.core.review.ReviewTimeline.Activity(b.key, t0 + i * meshsurvey.core.review.ReviewTimeline.BIN_MS, countB[i], countB[i] - 1.coerceAtMost(countB[i]), 1.coerceAtMost(countB[i]), t0 + i * meshsurvey.core.review.ReviewTimeline.BIN_MS + 51_000, 4.0)) }
            .filter { it.unique > 0 }
        val end = t0 + 20 * meshsurvey.core.review.ReviewTimeline.BIN_MS
        val winA = if (kind == "gap") listOf(t0 to t0 + 15 * meshsurvey.core.review.ReviewTimeline.BIN_MS + 8_000, t0 + 17 * meshsurvey.core.review.ReviewTimeline.BIN_MS to end) else listOf(t0 to end)
        val minutes = meshsurvey.core.review.ReviewTimeline.build(t0, end, listOf(a, b), act, mapOf(a.key to winA, b.key to listOf(t0 to end)), emptyList())
        return meshsurvey.core.review.ReviewLoader.Data(t0, end, listOf(a, b), minutes, emptyList()) to (t0 + 15 * meshsurvey.core.review.ReviewTimeline.BIN_MS)
    }

    private fun syntheticSites(lat0: Double, lon0: Double): meshsurvey.core.plan.SiteFinder.Result? {
        val req = meshsurvey.core.plan.SiteFinder.SiteRequest(lat0, lon0, searchRadiusM = 4_000.0, studyRadiusM = 6_000.0)
        return meshsurvey.core.plan.SiteFinder.run(req, syntheticElevation(lat0, lon0))
    }

    /** Two hills and a low rise on a gentle plain, all made up. */
    private fun syntheticElevation(lat0: Double, lon0: Double): meshsurvey.core.plan.Elevation {
        val mLat = 111_320.0; val mLon = 111_320.0 * cos(lat0 * Math.PI / 180)
        fun hill(e: Double, n: Double, ce: Double, cn: Double, h: Double, w: Double) = h * Math.exp(-((e - ce) * (e - ce) + (n - cn) * (n - cn)) / (w * w))
        return meshsurvey.core.plan.Elevation { la, lo ->
            val e = (lo - lon0) * mLon; val n = (la - lat0) * mLat
            100.0 + e * 0.002 + hill(e, n, 2600.0, 900.0, 160.0, 500.0) + hill(e, n, -2200.0, 2600.0, 120.0, 450.0) + hill(e, n, 400.0, 300.0, 18.0, 250.0)
        }
    }

    /** A planned link from the centre to a point past the low rise, over the made-up terrain. */
    private fun syntheticLink(lat0: Double, lon0: Double): meshsurvey.core.plan.LinkPlan.Result {
        val mLat = 111_320.0; val mLon = 111_320.0 * cos(lat0 * Math.PI / 180)
        val a = meshsurvey.core.plan.LinkPlan.End("Map centre", lat0, lon0, "the centre of the map")
        val b = meshsurvey.core.plan.LinkPlan.End("Site S1", lat0 + 900.0 / mLat, lon0 + 2600.0 / mLon, "a site you saved")
        return meshsurvey.core.plan.LinkPlan.run(meshsurvey.core.plan.LinkPlan.Request(a, b, 2.0, 6.0, 915.0), syntheticElevation(lat0, lon0), stepM = 15.0)
    }

    private fun ringsGeoJson(lat: Double, lon: Double): String {
        fun ring(rDeg: Double): String = (0..36).joinToString(",", "[", "]") { k ->
            val a = k / 36.0 * 2 * Math.PI
            "[${lon + rDeg * 1.4 * cos(a)},${lat + rDeg * sin(a)}]"
        }
        val bands = listOf(-125 to 0.045, -118 to 0.032, -111 to 0.021, -104 to 0.012, -97 to 0.005)
        return bands.joinToString(",", """{"type":"FeatureCollection","properties":{"name":"Sim Hill Repeater (synthetic)"},"features":[""", "]}") { (dbm, r) ->
            """{"type":"Feature","properties":{"dbm":$dbm},"geometry":{"type":"Polygon","coordinates":[${ring(r)}]}}"""
        }
    }
}
