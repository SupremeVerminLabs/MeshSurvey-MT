# Implementation notes

## Project-specific entry points

The inspected default branch of [MeshSurvey-MT](https://github.com/SupremeVerminLabs/MeshSurvey-MT) used Kotlin 2.0.21 and Compose Multiplatform 1.7.3. Recheck the target branch. Use its versions.

| Location relative to repository root | Work |
| --- | --- |
| ui/src/commonMain/kotlin/meshsurvey/ui/App.kt | Keep Tab.TOPOLOGY routed to TopologyScreen(model). Use the existing topologyDemo switch for explicit demo mode. |
| ui/src/commonMain/kotlin/meshsurvey/ui/TopologyScreen.kt | Put the scope switch above the existing scroll container. Give Network a bounded viewport. Keep the current hop view, evidence filters, date ranges and node list in My radio. |
| ui/src/commonMain/kotlin/meshsurvey/ui/network/ | Place the three Kotlin production files here. Build NetworkPanel, metric selectors, legend, responsive inspector, search, camera controls and export around NetworkCanvas. |
| core/src/commonMain/kotlin/meshsurvey/core/topology/Topology.kt | Reuse Graph, Node, Link and source evidence. Extend data at aggregation time for missing attributes. Do not add UI state here. |
| ui/src/desktopTest/ | Port the tests to the repository test runner. Call the actual production functions. Use the real :core dependency. Exclude tests/TopologyTypes.kt, which only reproduces data signatures for standalone compilation. |

### State and drawing

Hoist Settings, Camera, selection, playback, search and per-view camera state. Render on a bounded Canvas. Avoid nesting the graph in the existing vertical scroll area. The following is a wiring example inside a composable with a Network value named network and a Boolean named phone. The surrounding controls own settings and camera. Keep the render clock separate from radio timestamps.

~~~kotlin
var settings by remember { mutableStateOf(Settings()) }
var camera by remember { mutableStateOf(Camera()) }
var orbit by remember { mutableStateOf(false) }
var flow by remember { mutableStateOf(false) }
var elapsed by remember { mutableFloatStateOf(0f) }
val visible = remember(network, settings) { network.visible(settings) }
LaunchedEffect(orbit, flow, settings.view) {
    if (!orbit && !flow) return@LaunchedEffect
    var last = withFrameNanos { it }
    while (isActive) {
        val next = withFrameNanos { it }
        val dt = ((next - last) / 1_000_000_000f).coerceIn(0f, .06f)
        last = next
        if (flow) elapsed += dt
        if (orbit && settings.view == View.GALAXY)
            camera = camera.copy(yaw = camera.yaw + .21f * dt)
    }
}
NetworkCanvas(
    data = visible, settings = settings, camera = camera, phone = phone,
    seconds = elapsed, showFlow = flow, modifier = Modifier.fillMaxSize(),
    onPick = { id, edge ->
        settings = when {
            id != null -> settings.choose(network.byId.getValue(id))
            edge != null -> settings.copy(
                selected = settings.selected?.takeIf { it == edge.from || it == edge.to } ?: edge.to,
                picked = edge)
            else -> settings.copy(picked = null)
        }
    },
    onDrag = { x, y ->
        val rotate = settings.view == View.GALAXY
        if (rotate) orbit = false
        camera = camera.drag(x, y, rotate)
    }
)
~~~

Supply the relief callback from the cached map renderer for Terrain. The example omits the callback so the Canvas falls back to a grid. Add lifecycle and reduced-motion checks to the animation loop. Import kotlinx.coroutines.isActive. On entering Galaxy start orbit and flow unless reduced motion or the user's saved pause is active. The pause action freezes camera and markers. Keep frozen markers visible with a constant elapsed value if desired. On desktop feed Shift-drag into pan and wheel into Camera.scale. For touch support one-finger drag, zoom buttons and recenter. Update gesture handlers without cancelling a drag on every new camera angle. Do not run settle(), database queries or terrain generation inside draw.

### Visual contract

Use the actual HTML CSS and canvas as the design source. The following measurements are logical dp at density 1. Match at the reference sizes, adapting insets and font scaling instead of stretching screenshots.

| Area | Desktop 1280 × 800 | Phone 412 × 892 |
| --- | --- | --- |
| Header | 70 high, brand and title at left, centered mode strip, simulation lamp and export at right | 111 high across two rows, three equal-width modes |
| Graph | 974 × 664 | 412 × 641 |
| Controls | Counts and visible window top left, search top right, playback lower left, zoom and fit lower right | Same order with thumb-sized hit areas |
| Legend | 66 high under canvas, node and line keys | Two rows above selection strip |
| Details | Fixed 306-wide right pane, independently scrollable | Bottom selection strip and sliders button open a scrollable sheet at details or controls respectively |

Use deep navy #08101B, panel #121E2B, header #101A25, divider #2B3A49, cream #F2EEDC, muted #A6B5BF and active lime #C3E97E. Use the app’s condensed bold heading face, mono readouts and 7 dp clipped corners. Keep six distinct role states including unknown. The swatches, widths, quadratic curves, projection constants, blend mode, label limits, arrowheads and glow are in the Kotlin files. Keep the label collision pass enabled. Reserve screen space for floating UI when placing labels. Preserve the current app’s other themes. The PNG reference is for this palette.

### Live data rules

- Read model.station.store.observations(ObsFilter(...)), store.probes(sinceMs = since) and store.knownNodes() off the UI thread like the existing screen. Use model.station.clock.wallMs(). Scope input by compatible protocol, network, source and receiver before aggregation. Do not accidentally blend demo, imported and local receptions or treat two generic radio:meshcore IDs as one receiver. Preserve separate receiver identities upstream.
- Recompute Topology.build from the active time window on filter changes, receipt of new data and expiry. The inspected screen keyed its load on demo and range. Add refresh while visible, cancelling obsolete jobs and retaining selection by ID. Never keep a fixture in a catch block. Use an empty state with the real reason when no links qualify.
- Call asNetwork on the worker. Its default settle function handles live positioning. For the deterministic visual test use the frozen XY/XYZ fixture, independent of the live solver. Cache by stable ID and reuse previous positions across updates. Keep the full graph available to search when limiting the visible canvas to 150, and surface the count omitted. The simple adapter is a starting point for this cap.
- Never infer an RF edge from similar metrics. Partition by protocol and use validated directed endpoints. Only split trace hops when the sequence is unambiguous. Reject missing hops and ambiguous IDs before aggregation. Check that the current traceroute parser never bridges an unknown hop by dropping it. Preserve guessed and unresolved relays separately in My radio. Keep discovery distinct from traceroute. Label a real observed link as observed when no neighbor report exists. The demo’s Neighbor key groups first-hand adjacencies for visual comparison.
- The inspected Graph supplies bestSnr, count, firstMs, lastMs and sources. Show **Best SNR** when reading bestSnr. Do not call it last SNR. A count of probe results is not a packet count. The adapter accepts measured RSSI and battery as separate maps. Join only matching endpoint, receiver, network and time. Unknown is grey and shown as an em dash. Provide a short explanation for unavailable data. Keep all display options usable on the complete fixture.
- The example bridge aggregates evidence per pair. For live source-specific filters preserve each source’s timestamp, count and measurements separately through filtering. Recompute Both from the two qualifying sets. Resolve reciprocal edges separately, including a visible offset for coincident Terrain arcs. Highlight incoming and outgoing arrows and count distinct peers.
- Use normalized coordinates from the same projected map plane as the cached terrain image. Align marker stems and hillshade when zooming or panning. Only the demo may use the supplied synthetic ground. Use a labeled grid fallback if relief is missing. Count and list nodes with no shared fix. A searched unplaced node should open Web with an explanation.
- Keep listening passive. No automatic probe, network request or location upload. Animate measured activity only. Make the distinction between illustrative flow and timestamped packet replay clear.
- Render the PNG from the current graph state through the same paintNetwork path. Include labels, receiver/filter, evidence or metric key, units, timestamp, demo status and selection. Use the existing platform save/share implementation. Verify the saved file by decoding and opening it after a filter change. Handle cancel and failure without claiming a save.

## Running this kit

Use a clean extraction. The standalone checker needs Python 3, Java 17 or 21, and Maven Central and Google Maven access once for pinned, checksum-verified compiler libraries. No app signing credentials or device are needed. The offscreen Skia smoke test uses Linux x86-64. Other hosts can run the data checks and use the actual application for graphics testing.

~~~sh
python tools/verify.py
python tools/verify.py --sources /path/to/repo/ui/src/commonMain/kotlin/meshsurvey/ui/network
python tools/check_screens.py /path/to/native-captures
~~~

The screenshot script requires Pillow and NumPy. Use the exact six filenames from reference/frames at the given logical sizes, excluding only OS and window decoration. Set density 1, normal font scale, the sample selection Pine Ridge, yaw 0.48, pitch 0.12, time 4 seconds, zoom 1, zero pan and the default view metrics. Freeze the render clock while keeping the playing state. The checker rejects pixel-identical copies and gross mismatches. It is a smoke test. Inspect text, clipping, labels and the recording separately. The --self-test option uses reference chrome around native graph renders to calibrate geometry only. Never submit self-test images as app screenshots.

tools/reference.py records the browser measurements using Python Playwright. It is supplied for provenance. Do not regenerate approval baselines when the app disagrees. The expected.json manifest protects the frozen fixtures and tests against accidental changes. The fixed bundle is the external reference. The checks are not tamper-proof.

Standalone signature checks use a test-only subset of Topology declarations. The real project build must compile against :core and run app-level tests. If the integration needs additional module dependencies, port these checks to Gradle tests exercising production code directly. The inspected project has :ui, :core, :androidApp and :desktopApp. Run the equivalent tasks on the actual branch.

~~~sh
./gradlew :core:desktopTest :ui:desktopTest :desktopApp:compileKotlin :androidApp:assembleDebug
~~~

Check task names on the target branch. A desktop compile on Linux does not prove Windows behavior. Run a Windows desktop build and an Android app in addition to JVM tests.
