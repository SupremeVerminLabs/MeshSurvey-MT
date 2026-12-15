# MeshSurvey Toolkit · PRE-ALPHA — checkpoint

Read this first when resuming (plain-language overview, demo script and rollback: `HANDOFF.md`). Then: `git status`, `git log --oneline -15`, compare with `origin/main`, run the smoke check
below, and start at the first unfinished item.

```text
PRE-ALPHA | upstream main 326c41d | branch experimental/toolkit-prealpha | last green SHA: (see latest entry) | build IDs: (see latest entry)
```

## How this build is kept apart from the stable app (milestone 0)

| What | Stable | Pre-alpha toolkit |
|---|---|---|
| Switch | — | `meshsurvey.toolkitPrealpha=true` in `gradle.properties` (this branch only; never merge that line) |
| Android application id / label | `meshsurvey.lite` / MeshSurvey Lite | `meshsurvey.lite.toolkit` / MeshSurvey Toolkit PRE-ALPHA |
| Android signing | private release key (CI secrets) | public test key only; CI never decodes the release key and fails if a toolkit APK carries anything else |
| Windows data folder | `~/.meshsurvey` | `~/.meshsurvey-toolkit` (own database, lock, settings, logs) |
| Windows installer | `MeshSurvey`, upgrade code 6f1d1c2e-… | `MeshSurveyToolkit`, upgrade code b3a1e7d4-…, plus a portable zip |
| In-app updates | Settings → Updates | refused (`BuildVariant.updatesBlocked`) in both platforms and `AppUpdater` |
| Community uploads, withdrawals, reports | on request | refused in `Contributions` before any network call (`BuildVariant.communityWritesBlocked`) |
| Releases | tags `v*`, rolling `alpha` from main | `release` and `alpha` jobs refuse when the switch is set; `REQUIRE_RELEASE_KEY` + toolkit fails the Gradle build |
| Labels | — | amber ribbon on every screen, About, window title, Lab report footer, app version suffix `-toolkit-prealpha` (also in exports) |
| CI artifacts | `MeshSurvey-*` | `Toolkit-PREALPHA-*-test-only` |

The toolkit never opens the stable database: on Android the separate application id gives it separate app storage; on Windows
the separate home folder gives it a separate database and lock. Test with synthetic fixtures or explicit imports of copies.

## Smoke check

CI (GitHub Actions, every push to this branch) runs everything below. Locally in the sandbox only the desktop parts run, because
the Android SDK host is not reachable there (see "Local build" in the decision log).

```sh
git diff --check
bash ./gradlew :core:desktopTest :ui:desktopTest
bash ./gradlew :core:testDebugUnitTest :androidApp:assembleDebug
bash ./gradlew :desktopApp:run --args="--render-screens build/toolkit-screens"
```

## Status

| Milestone | State | Notes |
|---|---|---|
| 0 · Protect stable, save progress | done; first CI: core, screens, Windows green, Android failed on a CI parse bug (fixed in the M1 commit) | see table above |
| 1 · Evidence and identity | done; CI green at 0799690; needs a two-radio field check | shared evidence scope; echo is not a delivery; observed-bytes identity; 1-byte trace only |
| 2 · Field Edition theme + map layout | mostly done | themes, radios line, top line, Tools groups, filter chips, colour choice, Windows inspector, phone three-position sheet, node names without pile-ups, packet-to-map link, numbered marker groups with a stack picker, Windows named workspaces and a remembered Map + live divider, sideways-phone side panel done; map-to-table and replay links not started (the cell panel already lists a square's packets) |
| 2A · Repeater site finder | quick scan and radio refinement done | engine, screen, pins, coverage overlay, save for a field check (kept across restarts), scan again; check radio link both ways (ITM) with backfill, filled from the connected radio; taller-mast what-if; modelled two-way handheld reach; "scout this site first" line; ground profile per site |
| 2/3 survey interactions | done in simulation | signal vs distance, observed overlap (two sites and whole network up to 7), go-back list (ranks prediction disagreement; on screen or along a trip), trip review, repeater inspector |
| R · Remote admin (owner's request, Dec 14) | done in simulation | Meshtastic info pulls, battery, reboot, settings changes (current values first, confirm by node); MeshCore admin: login, status, telemetry, CLI console with confirmed changes |
| T · More test options (owner's request, Dec 14) | before and after; aim an antenna | more in the plan below |
| 5 · Plan a link and test the prediction | parts 1 and 2 done | Plan a link (two points, heights, frequency, ground profile, crosshair); "How far off is it?" histogram and a test on a withheld visit; "Side by side" divider on the map |
| 4 · Ready to survey? | done (checklist and radio snapshot diff) | one checklist: radio, firmware, packets heard, same settings, GPS, saving, sending, map, terrain; changes on each radio since a saved reference; noise floor: reply reader built on test data, reading from a radio still off; last ping's top three on the map with local names; optional sound when a radio drops or comes back |
| Compare console, chat, noise floor (owner, Dec 14 afternoon) | done in simulation | reference-frame Compare with board pictures; chat room; live MeshCore noise floor |
| Astra's ideas, part 1 (owner, Dec 14 evening) | done in simulation | RF calculators; Dashboard, six-item phone bar, favourites; fleet health; settings backups (compare, reviewed restore) |
| Later experiments | done in simulation except active modes | observer and rover; route planning (GPX/KML, spots, offline check, route focus, existing network); network links view; Active preview (live-versus-preview test, decision log, recency window). |
| Astra's ideas, part 2 (owner, Dec 14 late) | done in simulation | solar and battery planner; deployment records; packet inspector details; diagnostics report |
| Backlog | next | Astra's remaining ideas (telemetry history, coverage confidence, survey route generator, offline map downloads, network simulation, fuller multi-radio chat, Windows always-on observer); firmware identify and compatibility only |

## Log

### 2026-12-14 · milestone 0
- Branch made from main 326c41d (README screenshots, PR 10). No earlier toolkit branch or checkpoint existed.
- Files: `gradle.properties`, `androidApp/build.gradle.kts`, `androidApp/src/main/AndroidManifest.xml`, `MainActivity.kt`,
  `AndroidPlatform.kt`, `desktopApp/build.gradle.kts`, `Main.kt`, `DesktopPlatform.kt`, `AppUpdater.kt`, `Contributions.kt`,
  `App.kt` (ribbon), `SettingsDialog.kt` (About), `Lab.kt` (report footer), `.github/workflows/build.yml`,
  new `core/.../toolkit/BuildVariant.kt` + `BuildVariantTest.kt`.
- Local: `:core:desktopTest` (toolkit tests) and `:desktopApp:compileKotlin` pass.
- CI run 49225969242 on 0768d88: core-tests, screens and windows green. android failed only at the new application-id check:
  the sed took the last `name='…'` of aapt's line (`platformBuildVersionName`). Fixed by anchoring on `^package: name=`.
- Device checks pending: install the pre-alpha APK next to the stable app on a phone; install the MSI or portable zip next to the
  stable Windows app and confirm `~/.meshsurvey` is untouched.

### 2026-12-14 · milestone 1, items 1 and 4
- Item 1 (one evidence query): new `core/.../map/Evidence.kt` (`EvidenceScope`, `Evidence.matchesProbe`, `probeRadio`) and
  `SqlStore.mapProbes`, which applies receiver (probe radio, else its session's receiver), protocol, position and accuracy in SQL
  before the LIMIT and re-checks each row with the shared rule. A probe whose radio and session disagree is excluded; under a
  receiver filter an unattributed probe is excluded. `mapTestTx` and `mapPingSenders` take the receiver too (unknown sender or
  receiver is left out under the filter). MapScreen.load uses one scope, shows a probe-truncation note, and keeps the
  MeshCore/Meshtastic split when a prediction is loaded (it was dropped before).
- Item 4 (legend): CellStats now counts txDelivered (B's ACK/log), txAnswered (discovery/trace reply), txRepeated (echo or
  implicit ACK, delivery unknown), txNoReply, txNotReceived, txSendError. New cell classes SEND_ANSWERED and SEND_REPEATED; only B's
  own evidence is TEST_REACHED_B. Corner marks and the cell dialog name each kind; "nothing came back" says it isn't a dead zone.
- Tests: `toolkit/EvidenceScopeTest.kt` (A receives, B probes, select A; selection before cap; echo is not delivery),
  `CoverageTxTest` updated. Not audited yet: node counts, prediction-target lists, export filters.

### 2026-12-14 · milestone 1, items 2 and 3
- Item 2: new `core/.../map/NodeIdentity.kt` resolves a heard ID from the bytes observed (keeps prefix length, full key vs
  prefix, Meshtastic relay byte vs full number): CONFIRMED (full key, one match), CANDIDATE (one match in the partial local list),
  AMBIGUOUS (several), UNKNOWN. `search` finds every known node by name, ID or alias (alias map supported; no alias editor yet).
  `Heard` one-byte groups stay for old filters; a single match now reads "likely X". The map legend counts receptions from shared
  first bytes, and the single-node site line still needs a unique node.
- Item 3: `TraceInput.meshCore` accepts exactly one byte (the trace is sent with 1-byte hashes); longer input is refused with the
  reason, never shortened. ProbeController uses it. The trace picker lists every known repeater with search (no first-byte dedupe,
  no 12 cut), says when a byte is shared, and greys out Trace for refused input. Picking a chip only stages the target.
- Tests: `toolkit/NodeIdentityTest.kt` (A3F1/A3F2 share A3), `ProbeControllerTest.meshCoreTraceRefusesAWiderKeyAndSendsNothing`.
- Wider trace encodings (2-3 byte hashes) not added: needs firmware fixtures first (spec).

### 2026-12-14 · milestone 2, part 1
- Field Edition themes Ranger (default), Night and Coyote with the spec's colours, squared controls (2-8 dp radii) and tabular
  digits; Classic Dark/Light/System stay in Settings > Appearance. Stored in the toolkit's own settings. Outside the toolkit build
  a stored Field Edition name falls back to Dark, so stable never shows one. Map meaning colours are not in the theme.
- Radios: "Connect up to 4 radios at once · N of 4 connected" with what mixing and Compare do; warns (does not block) past 4.
  `Station.SUGGESTED_RADIOS = 4` explains the number. Nothing in the code caps radios.
- Tests: `ui/.../FieldThemeTest.kt` (spec colours, 4.5:1 contrast for every text colour on background and panel, restore rules).
- Map top line (phone, toolkit only): "Showing all 4 radios · Both protocols · GPS ±5 m · Logging · RX only", each part in words
  with a matching colour and a mark for warnings; the sending radio is named apart from the map filter. Tap opens Radios.
  `core/.../toolkit/FieldTopLine.kt` + test.
- Tools (phone, toolkit only): full-screen, searchable list grouped Survey / Compare / Plan / Diagnose, pinned and recent first,
  each tool saying Offline, RX only or Sends and the one step that fixes a missing need. Only working tools are listed.
  `core/.../toolkit/ToolCatalog.kt` + test, `ui/.../ToolsSheet.kt`. No render of the sheet yet.

### 2026-12-14 · milestone 2A, scan engine
- `core/.../plan/Clearance.kt`: first Fresnel zone, earth bulge (k=4/3) and a path verdict Clear / Fresnel intrusion /
  Obstructed / Unknown. A missing elevation anywhere makes the path Unknown, never clear. Spec fixture (10 km, 915 MHz) passes:
  r about 28.62 m, bulge about 1.47 m.
- `core/.../plan/Reach.kt`: the spec's added / overlap / excluded counting, word for word. Spec fixture passes.
- `core/.../plan/SiteFinder.kt`: quick scan around an origin. Baseline radial viewshed from the origin; candidate local highs on a
  coarse lattice; a site is kept only if the origin can reach it at mast height (Obstructed and Unknown are dropped); candidates
  spread over 8 bearings, up to 24 cast; every result is scored over the same valid cells (inside the study circle, terrain known
  for the origin and every candidate); top 5 by added area, then link margin. Says Partial when more than 10 % of the study area
  had no terrain, and gives a reason when nothing is found. Cancellable and deterministic.
- `TerrainTile.nearestKnown` / `TerrainSet.known`: elevation with voids kept as unknown. The existing coverage prediction still
  counts voids as sea level (see DECISIONS).
- Tests: `core/.../plan/ClearanceReachTest.kt`, `SiteFinderTest.kt` (ridge found, void band makes Partial, flat and no-terrain
  give a reason, cancel, refuses bad input).

### 2026-12-14 · milestone 2A, screen
- Tools > Plan > "Find a repeater site" (`ui/.../SiteFinderDialog.kt`): start from GPS (when within 50 m) or the map centre; your
  antenna, mast, search and study radius; says which terrain tiles are needed and which are missing; Scan with progress and Cancel;
  results ranked with distance and direction, ground height, new area, area you already reach, and your link to the site in words.
  Partial and empty results say why. "Show on map" centres the map on a site; "Clear" removes the results.
- Map: the study circle, your start point and gold numbered diamonds for the ranked sites, with a thin line from you to each.
- Renders: `fe-phone-tools-ranger`, `fe-phone-sitefinder-ranger`, `fe-phone-map-sites-night` (synthetic terrain). The earlier
  `fe-phone-*` renders were drawn with the Windows layout; they now use the phone layout.

### 2026-12-14 · milestone R, part 1 (admin info pulls)
- `core/.../admin/RemoteAdmin.kt`: a node's info is split into parts, each exactly one standard Meshtastic admin read: Radio
  settings (get_config LORA), Firmware and board (get_device_metadata), Position settings (get_config POSITION), Device settings
  (get_config DEVICE, now also rebroadcast mode and node info interval). Battery and channel use are never asked for: they come
  from the node's own device telemetry broadcasts (or the radio's node list at connect), so they cost no airtime.
- "Ask for first pull" requests the parts ticked (default: battery + radio settings = 1 request); each part has its own Ask
  button; "Ask for everything" sends the 4 reads. The 60 s spacing is now per part, so asking for one part does not block the
  others. The choice is kept in the toolkit's own settings (`admin_first_pull`).
- The card shows what is already known first (battery line, then answered settings), then the ask buttons. Reboot still needs a
  fresh session key, a confirm screen naming the node, and 10 minutes between reboots. The radio gate is unchanged (fields 5, 12,
  97, 101 only).
- Tools > Diagnose > "Remote admin (your own nodes)" opens it directly (it was behind More on Link test).
- Tests: `RemoteAdminTest` (first pull sends only the LoRa read; battery shows with nothing sent; per-part spacing; node-list
  battery never replaces a heard one; stored choice).

### 2026-12-14 · milestone T, part 1 (before and after)
- Tools > Compare > "Before and after (one radio)" (`ui/.../BeforeAfterDialog.kt`, `core/.../toolkit/BeforeAfter.kt`): listen,
  change one thing (antenna, height, cable, spot), listen again. Transmitters heard 3+ times in both windows are compared by
  median SNR and RSSI, per transmitter heard on the air (a relayed packet counts for its relay). Verdict Better / Worse / About the
  same (±1 dB) needs 3 such transmitters and a majority moving the same way. Warns on windows under 10 minutes and on traffic
  that changed a lot; lists transmitters heard only before or only after. RX only. The windows are kept in the toolkit's
  settings, so closing the screen or the app does not lose the test.
- Who it is for: someone with only their own radio (no second node needed), and the costly-antenna tester as a quick first look
  before a proper two-radio Compare run.
- Tests: `core/.../toolkit/BeforeAfterTest.kt`. No render yet (the screenshot build has only a simulated radio, which the
  screen leaves out).

### 2026-12-14 · milestone 2, part 2 (filter chips)
- Phone map (toolkit only): every active filter shows under the top line as a chip in words ("Radio …", "MeshCore only",
  "Last 24 h", "Preset …", "SNR ≥ -5 dB", "GPS within 20 m", "My devices only", "2 nodes"); tapping one removes only it; Reset shows
  with two or more and clears every filter (layers and display choices stay). `core/.../toolkit/FilterChips.kt` + test.
- Render: `fe-phone-map-chips-coyote`.

### 2026-12-14 · milestone 2, part 3 (map colour choice)
- Map (toolkit only): "Colour squares by" Signal (as before, SNR or RSSI), Age (how long since anything was heard), Evidence
  (how many receptions back the square), Overlap (how many different transmitters were heard), and Prediction error while a
  prediction is loaded (the existing measured-vs-predicted view). Test, probe and "nothing heard" squares keep their own colours
  in every style. Phone: Settings sheet chips with the style's question underneath; Windows: "Colour:" menu in the map bar.
  Legend follows the style. `core/.../map/MapStyle.kt` + test; `CellStats` gained newest time and distinct transmitters.
- Stable build: the style is always Signal, so squares look exactly as before.
- Renders: `fe-desktop-style-overlap-coyote`, `fe-desktop-style-age-ranger`.

### 2026-12-14 · milestone 2, part 4 (Windows inspector)
- Windows (toolkit only, map at least 900 dp wide): a tapped square opens in an inspector on the right instead of a dialog. Drag its
  left edge to resize (280 to 640 dp; the width is kept). Arrow keys step to the nearest square with data in that direction, Esc
  closes. The open square gets a white frame on the map. Narrower windows and phones keep the dialog.
- `CellDetails` is shared by the dialog and the inspector, so both always show the same figures. `ui/.../InspectorPanel.kt`;
  `core/.../toolkit/CellNav.kt` + test. `UiModel.mapSelectAt` selects the square nearest a point (first step of linked selection).
- Not yet: linking the inspector to Live and History rows and to replay, named workspaces, the phone three-position sheet.
- Render: `fe-desktop-inspector-coyote`.

### 2026-12-14 · milestone 2A, part 4 (site coverage overlay)
- Map: the picked site finder result (best by default; "Show on map" picks another) shades the study area: mint = new area the
  site would add, blue = area you already reach, grey checkerboard = terrain unknown (never counted). Drawn from one bitmap built
  when the result or pick changes, not per frame, so panning stays smooth. Legend explains it.
- `SiteFinder.gains` + test: the overlay's mint area equals the "added" figure in the results list exactly.
- Render: `fe-phone-map-sites-night` now shows the overlay.

### 2026-12-14 · milestone 2A, part 5 (save for a field check)
- Each result has "Save for a field check". Saved sites are written to the local database at once (meta `site_plans`), so
  killing and reopening the app keeps them (first demo). The site finder lists them with Show on map, Scan again (rebuilds the
  full result from the saved origin and assumptions), Mark checked and Remove. The map shows them as hollow diamonds S1, S2…,
  green once checked. Saved on the device only; nothing is uploaded.
- `core/.../plan/SavedSites.kt` + test (restart round trip, scan again gives the same best site, damaged lines skipped).
- Renders: `fe-phone-sitefinder-ranger` (saved list), `fe-phone-map-sites-night` (S1 marker).

### 2026-12-14 · more test options, part 2 (aim an antenna)
- Tools > Compare > "Aim an antenna" (RX only): pick a node heard directly in the last 15 minutes, then turn a directional
  antenna. Large newest SNR, median of the last 10, peak hold, packet count and age of the last packet; warns under 5 packets and
  after 2 minutes of silence. Optional: note readings per direction (N…NW or a name), and it names the best direction only when
  each has 5+ packets and the gap is over 1 dB. Relayed copies never count. For the costly-antenna tester and the solo user alike.
- `core/.../toolkit/AntennaAim.kt` + test. Not rendered (needs a real radio; the screenshot build has only the simulator).

### 2026-12-14 afternoon · owner lifted the gates; Compare, chat, admin, noise floor
- 6de4f3b remote Meshtastic settings changes; d141195 + b07bdf9 Compare console after the owner's reference frames with 15
  web-flasher board pictures (GPL-3.0 data files, credited); 0430bf4 Compare sizing + CI check that the pictures are in the APK
  (run 49348985326: "Board pictures in the APK: 15").
- f1556ea chat core (Chat.kt, 8 tests) and 9d5ed9a chat screen; messages memory only.
- 6127a6d MeshCore admin (MeshCoreAdminProto, MeshCoreAdmin), waiting-message sync, NoiseMonitor (radio stats every 10 s,
  local only). 6 tests; 661 core tests pass.
- Node admin screen (NodeAdminScreen.kt, Tab.ADMIN, Tools entries "Noise floor" and "MeshCore node admin", demo, two shots).
- Needs a real radio: listed in HANDOFF.md checkpoint.

### 2026-12-14 evening · Astra's ideas part 1 and the later experiments
- 6218b30 Compare demo line; 3362048 RF calculators (`plan/RfCalc.kt`, 5 tests) and shared equipment-panel helpers.
- 0d9a43f Dashboard, six-item phone bar, favourites; 8034c5b idle radio slots hidden.
- 5aab2b4 fleet health and settings backups (`FleetTest`); Windows waits up to 8 s for a crashed copy's data-folder lock.
- 38fd27c observer and rover comparison (`ObserverRoverTest`): clocks calibrated from shared packets; a miss only when the
  rover was listening with a fresh position.
- 3532abe phone layout fixes (Fleet, RF calculators, Observer).
- 1f8750f route planning: `plan/Routes.kt` (GPX/KML import, saved routes and spots, offline readiness), `plan/RoutePlan.kt`
  (route focus, existing network, gains per site); Routes and spots screen; route and spots drawn on the map (11 tests).
- a38dcbb network links (`topology/Topology.kt`, 5 tests): observed, reported and inferred links; one-byte relays drawn only
  when exactly one known radio fits; message text never read. 4353c2d sidebar keeps the open screen in view.
- 1dc6e5c network links radial layout. 001257a Active preview (`probe/ActivePreview.kt`, 5 tests) plus 4 checks in
  ProbeControllerTest that drive the live controller: deferrals logged once, never failed; a held ping holds the following
  discovery too (kept: no extra airtime); recency window; preview and live send and hold the same on one drive.
- 703 core tests pass. Needs a real radio or real files: listed in HANDOFF.md checkpoint.

### 2026-12-15 · Astra's ideas part 2
- 32afd8a network links: names on a dark plate so link lines don't cross them.
- a9fdbed solar and battery planner (`plan/SolarPlan.kt`, 7 tests): rough board currents, airtime from the preset, month-by-month
  sun, cloudy runs, smallest panel and battery that would do.
- bcb8ca8 deployment records (`fleet/Deployments.kt`, 6 tests): kept on the device, reminders, save as text, demo.
- 2757059 packet inspector lines in Live packets (`toolkit/PacketInspect.kt`, 4 tests).
- 166a4f1 diagnostics report (`toolkit/Diagnostics.kt`, 5 tests): positions and keys scrubbed; IDs only when switched on.
- 725 core tests pass.

### 2026-12-15 · redesign and the rest of Astra's list
- Redesign: caadcc6 to 35adcd4 (themes, Compare, dashboard, Setup cards, chat identity, diagnostics graphs, map terrain/topo
  and packet paths, startup), 9ae70b9, 2163256, e9b6b83 (screenshot fixes).
- 107c26c offline map manager. b4b2323 + deabeeb network simulator (`toolkit/NetSim.kt`, 5 tests). 8a6f950 chat across radios
  and MeshCore direct messages (`ChatMerge`, 3 tests). e2a25dd always-on observer (`toolkit/ObserverWatch.kt`, 3 tests).
  afc9102 firmware updates (`toolkit/Firmware.kt`, 5 tests: versions, release list, zip entry, UF2 blocks and chip, names).
- Hardware-only checks are listed in HANDOFF.md under the Dec 15 checkpoint.

## Rollback

Nothing outside this branch changes. To drop the experiment: delete branch `experimental/toolkit-prealpha`, uninstall
"MeshSurvey Toolkit PRE-ALPHA" (Android app `meshsurvey.lite.toolkit`, Windows "MeshSurveyToolkit") and delete
`~/.meshsurvey-toolkit`. The stable app and its data are not touched by any of this.

### 2026-12-14 · survey interactions, part 1: signal vs distance
- New `core/.../toolkit/SignalDistance.kt` + `SignalDistanceTest` (3 tests): direct packets only, receiver position within
  100 m accuracy, site tied only when one known node fits (ambiguous prefixes never count), bins of 100 m–20 km chosen for at
  most 24 bins, median and 25–75 % band only with 5+ readings, trend breaks across thin bins, left-out counts by reason.
- New `ui/.../SignalDistanceDialog.kt`: Tools > Survey > Signal vs distance. Site list (heard directly, with a position), SNR or
  RSSI, 7 days / 30 days / all, per radio and per visit, plot with dots, band and median, tappable distance bands, "Show this band
  on the map" (gold ring, legend row with Hide). Offline; reads the map's store. Screen `fe-phone-signal-distance-ranger`.
- Not yet: percentile band by antenna (needs equipment per session), responder-side measurements shown separately (only local
  ones are used now, said on screen).

### 2026-12-14 · survey interactions, part 2: where is a repeater adding coverage?
- New `core/.../toolkit/ObservedOverlap.kt` + `ObservedOverlapTest` (3 tests): squares split into A only / both / B only /
  visited with neither (track with radio ready, or other nodes heard); same grid, time span, radio and one shared preset (the
  one both were heard on most); IDs another known node shares are counted apart and never for a site; different kinds or no
  shared preset are refused with the reason. Unvisited squares are not listed.
- New `ui/.../OverlapDialog.kt`: Tools > Compare. Time span, radio, site A and B chips, counts, "Show on the map": blue A,
  purple B, gold both (letters A / B / AB when the square is big enough), grey outline neither; legend with Hide.
  Screen `fe-desktop-overlap-night`.
- Limiting to a route: see "Along a trip" below. The seven-site view: see below.

### 2026-12-14 · survey interactions, part 3: where should I go back?
- New `core/.../toolkit/Revisit.kt` + `RevisitTest` (3 tests): squares within 2 / 5 / 20 km of the map centre ranked by one
  visit only, nothing heard, heard long ago, not visited for long (old = older than 7 / 30 / 90 days). A visit is one session
  (or one day) with the radio ready, so parking counts once. Last visit and last reception kept apart. Well-covered squares
  (3+ visits, heard recently) and never-visited squares are left out; nothing is interpolated, no road access is claimed.
- New `ui/.../RevisitDialog.kt`: Tools > Plan. Ranked list with distance and direction from the map centre, tap to centre the
  map, save the top 10 as a revisit list (local setting `revisit_list`), shown as blue rings R1… with a Clear in the legend.
  Screen `fe-phone-revisit-coyote`.
- Not yet: prediction-disagreement ranking, a drawn area or planned route instead of a circle.

### 2026-12-14 · survey interactions, part 4: trip review
- New `core/.../toolkit/TripReview.kt` + `TripReviewTest` (2 tests): time, distance from fixes good to 30 m (GPS jumps over
  ~250 km/h counted and skipped, measured on from the last good fix), share of good fixes, radio gaps of 2 min or more,
  squares and new squares (never visited before the trip), packets and node IDs, plain notes on anything that weakens it.
- New `ui/.../TripReviewDialog.kt`: Tools > Survey > Trip review. Pick one of the last 20 trips; read-only; "Export or back up
  in Past surveys" sends you to the existing exports, so export stays a separate explicit action. Screen `fe-phone-trip-review-ranger`.
- The app has no Finish button (logging runs while a radio is connected), so the review opens from Tools rather than at Finish.
  `tripReviewFirst` opens it on the newest trip. Not yet: redacted annotations and equipment in the review, saving it as a file.

### Survey interactions, part 5: repeater inspector (Dec 14)
- Tap a known node's marker on the map (Field Edition, known nodes shown) to open what this device observed from it: identity confidence, direct and relayed counts, visits, first and last heard, median SNR and RSSI of direct packets, which radios and presets heard it, and how old its advertised position is.
- Receptions from a short ID that other known nodes share are left out and counted separately.
- Buttons jump to Signal vs distance and to the overlap comparison with this node as site A.
- Core: `toolkit/SiteInspector.kt`, test `SiteInspectorTest`. UI: `SiteInspectorDialog.kt`. Screenshot `fe-phone-site-inspector-night`.

### M2: phone sheet for a tapped square (Dec 14)
- Field Edition on phones: a tapped square opens in a sheet over the map, not a dialog. Three heights: a one-line summary
  (heard count, best SNR, newest), half height with the figures, nearly full with the receptions list. Tap the handle or More/Less
  to change height; Back steps down one level, then closes. The map stays usable under the summary.
- When the tapped square is in the lower part of the map, the map moves so the square stays visible above the sheet.
- A tool sheet (Layers, Filters, Prediction) opened on top hides the square's sheet until it closes. Stable app keeps the dialog.
- Screenshots `fe-phone-cell-peek-ranger`, `fe-phone-cell-half-coyote`. Landscape side panel not done yet.

### M2: linked selection, part 1 (Dec 14)
- Field Edition, Windows live table: a selected packet's panel has "On map" (the dialog has "Show on map"). It centres the map on
  where the packet was heard and selects that square, so the inspector opens on it. In the Map + live split view the map half
  updates in place; otherwise the app switches to the Map tab. Packets without a position have no button.
- Not yet: map to table (selecting a square highlights its rows), replay linking, persisted pane widths.

### M2: node names without pile-ups (Dec 14)
- Field Edition map: node names are placed after all markers, in screen pixels after heading-up turning. Each name tries right,
  left, above, then below its marker and is skipped if every spot covers another name or marker. Order: the node picked in
  the filter, then heard nodes, then newest. Same view gives the same names, so they don't jump around.
- Core `map/LabelPlacer.kt`, test `LabelPlacerTest` (3). Stable app keeps its old labels.
- Not yet: clustering dense markers with a count, and picking from a stack.

### 2A radio refinement, part 1: check radio link (Dec 14)
- After a site scan, "Check radio link" works out whether your radio and a repeater on each site can hear each other, both
  ways, over the real terrain profile, using the app's Irregular Terrain Model with the same settings as Coverage prediction.
  Inputs: each end's power and antenna gain, the repeater's cable loss, the preset (sets an estimated receiver limit: thermal
  noise + 6 dB noise figure + LoRa demodulation limit; Long Fast about -131 dBm) and how much signal to spare (default 10 dB).
- The weaker direction decides. Passing sites are ranked by the new area a mast there can see, ties by the weaker margin.
  Sites that don't pass are listed with why; passing sites further down the scan's shortlist fill their places
  (`SiteFinder.Result.shortlist`). Missing terrain anywhere on the path makes the link "Can't tell", never a pass.
- Typical values are marked as such until edited. "Use this order on the map" redraws the pins in the checked order.
- Core `plan/LinkCheck.kt`, test `LinkCheckTest` (5). UI `LinkCheckSection.kt` under the site finder results.
- Not yet: modelled reach from each site to handhelds (ranking still uses terrain view), two-way handheld reach, the
  "above ideal" mast preview, filling inputs from the connected radio and saved equipment.

### 2A radio refinement, part 2: taller-mast what-if (Dec 14)
- Site finder, under the radio link check: "What if the mast were taller?" with 10, 15, 20 and 30 m chips above the planned height.
- Re-runs the same scan with only the mast height changed. Marks sites that appear only with the taller mast, says how many planned sites drop out, and switches the map between planned and what-if.
- Wording says plainly it's optimistic: terrain only, no extra power, trees and buildings ignored.
- Core: `SiteFinder.compareMasts` (matched within 300 m), test `tallerMastMatchesPlannedSitesAndAddsArea`.
- Fix: the radio link check and this section now show only in the pre-alpha build; the stable app's site finder is unchanged.

### 2A radio refinement, part 3: fill from my radio (Dec 14)
- Radio link check: "Fill from my radio and equipment profile" fills your power and preset from what the connected radio reports, and antenna gain from the active equipment profile.
- It never guesses: power set to "firmware default", a custom LoRa setting, or a preset not offered here leaves the typed value and says why. Reads only what the app already has; sends nothing to the radio.
- Core: `LinkCheck.fillFrom`, test `fillTakesOnlyWhatIsKnown`.

### M2: numbered marker groups (Dec 14)
- Known-node markers that would overlap on screen become one dark circle with a count. Its ring takes the colour of a heard node in it, grey if none was heard.
- Tap a group to zoom in two steps. From zoom 17, where the nodes still sit on top of each other, a list opens instead: pick one to open its inspector.
- Names are drawn only for single markers. The stable app draws every marker as before.
- Core: `map/MarkerGroups.kt` (greedy, most important marker first, deterministic), 4 tests. Screenshot `fe-phone-map-groups-night`.

### 2A radio refinement, part 4: handheld reach both ways (Dec 14)
- After "Check radio link": "Model handheld reach" runs the terrain model (ITM, same settings) both ways between a handheld in the study area and you, then each passing site.
- A square counts only when both directions keep the reserve. One-way reach is shown apart and never counted. Every source is scored on one shared mask.
- Sites are re-ranked by added two-way reach, ties by the weaker link margin; "Use this order on the map" applies it.
- Samples every Nth square each way so a run stays near 2,500 model runs per source; the screen says the sampling.
- Core: `plan/ModelledReach.kt`, 3 tests (ridge adds reach behind it; impossible reserve reaches nothing on the same mask; one mask and one-way kept apart).

### 2A field readout, part 1: scout-first line (Dec 14)
- Site finder results open with one plain sentence: which site to scout first, its distance and direction in words, whether it sees your spot, and the new area its mast sees.
- Only the best site's own gain is quoted; the five alternatives are never added together.
- Core: `SiteFinder.leadSentence`, test `leadSentenceNamesOneSiteAndOnlyItsOwnGain`. Pre-alpha build only.

### M2: Windows workspaces and a remembered divider (Dec 14)
- Map + live: the divider between the map and the packet list can be dragged (map share 35–75 %); the share is kept between sessions. The stable app keeps its fixed split.
- Sidebar "Workspace" menu: Field collection, Repeater planning and Review built in, plus up to six of your own ("Save this layout…", Delete). A workspace sets the open tab, Map + live and its divider, map colours and known nodes. It never starts or stops a radio, recording or test.
- Core: `toolkit/Workspaces.kt`, 3 tests. Screenshot `fe-desktop-workspace-review-ranger`.

### M2: tapped square in a side panel on a sideways phone (Dec 14)
- When the phone is turned sideways, a tapped square opens in a full-height panel on the right (up to 400 dp wide) instead of the bottom sheet, which would cover most of a short screen. Back or Close shuts it; it always shows the full details.
- If the tapped square would sit under the panel, the map slides left so the square stays in view.
- Upright phones keep the three-position sheet. Screenshot `fe-land-cell-side-ranger`.

### 2A: ground profile for each site (Dec 14)
- Each site in the site finder results has a small ground profile from you to the site: the ground with the earth's curve, the
  straight path from your antenna to the mast top, the lower edge of the space the signal needs (60 % of the first Fresnel
  zone, dashed) and a dot at the tightest point. The first site's profile is open; the others open with "Ground profile".
- Core: `Clearance.chart` thins long paths to about 160 points but always keeps the point closest to the radio path, so one
  peak is never lost; it agrees with `Clearance.analyze` on the tightest point. `SiteFinder.Site` now keeps its terrain profile.
- `ProfileChartTest`, 3 tests. Screenshot `fe-phone-sitefinder-tall-ranger` (the whole dialog on one tall image).

### 5: Plan a link (Dec 14)
- Tools > Plan > Plan a link. Pick each end from your GPS, the map centre, a saved site, a nearby known node (advertised
  position, marked approximate) or typed coordinates; each end says where its position came from. Set both antenna heights
  and the frequency; changes recalculate at once from the profile already read (no second terrain read).
- Shows distance and true bearing, then two separate answers: does the straight line clear the ground (by how much, where),
  and is 60 % of the first Fresnel zone clear (margin, where). A profile with any point lacking terrain is "incomplete" and
  is never called clear. Drag on the profile, or use the slider, to read ground, line clearance and margin at any point.
- Great-circle path, k = 4/3 applied once, sampling at half the terrain spacing (at most 4000 points), up to 200 km.
- Core: `plan/LinkPlan.kt` (5 tests, including the spec's 10 km fixture). The last result is kept while the app runs.
  Screenshot `fe-phone-linkplan-tall-coyote` (synthetic terrain).

### 4: Ready to survey? (Dec 14)
- Tools > Diagnose > Ready to survey? One screen with a bold first line ("Ready to survey" or "N things to look at before
  you go") and a row each for radio, firmware, hearing the mesh, same settings (only when two radios of one protocol
  differ), position, saving receptions, sending, map and terrain. Each row that needs something says the one step that
  fixes it; "Open Radios" appears while no radio is ready.
- Read-only: it uses what the app already knows and asks the radios nothing. Firmware is shown, not judged (no trusted
  list of good versions). Free storage is not checked, and the screen says so. Experimental transmit and missing terrain
  are notes, not problems; terrain counts tiles within 20 km of the map centre.
- Core: `toolkit/Readiness.kt` (4 tests). Screenshot `fe-phone-ready-tall-ranger`.

### 5 part 2: how far off is the prediction? (Dec 14)
- With a prediction loaded, its panel on the map has "How far off is it?" beside "Colour tiles by comparison". It opens one screen:
  a bold first line (how many square visits, what share is within the ±6 dB allowance), the typical difference, then a
  test on a visit it never saw: one offset is learned from the earlier days and tried on the newest day, with the fit
  before and after. The answer says whether the offset holds up, makes things worse, or barely matters.
- Histogram of measured minus predicted in 6 dB bars, with "inside the band" in the middle (a band is a range, so inside
  counts as 0). One number per square per visit, so one parked spot does not outweigh a drive.
- Left out and counted: relayed receptions, near-noise (SNR below −5 dB), no RSSI, no position, outside the prediction,
  and where the prediction shows no coverage. Missing receptions never supply a number. The bands are never changed.
- Needs at least 10 squares to learn from and 5 to check on two different days; otherwise it says what is missing.
- Core: `map/PredictionCheck.kt` (3 tests). Screenshot `fe-desktop-predcheck-coyote` (the simulated drive is one day,
  so it shows the "needs a second visit" line). Swipe added afterwards (below).

### 4: changes on your radio (read-only snapshot diff) (Dec 14)
- At the bottom of Ready to survey?, each ready radio is compared with a reference saved on this device: firmware, region,
  preset, frequency slot and overrides, custom bandwidth / spreading factor / coding rate, transmit power setting,
  transmit allowed, hop limit, primary channel name and advertised name. "Remember these settings" saves the first
  reference; after a change, the list shows before → after and "Use these as the new reference".
- Uses only what the radio already reported on connect; asks it nothing. Keys, raw config bytes and positions are never
  saved. The reference lives in this app's own settings table on this device.
- Core: `toolkit/RadioSnapshot.kt` (3 tests).

### 5 part 2: side by side on the map (Dec 14)
- With a prediction loaded, "Side by side" in its panel splits the map with a white divider: predicted bands on the left,
  measured squares from the same transmitter on the right, both on the same dBm colours. Drag the round handle sideways.
  Squares passed through without hearing it are grey outlines. Labels "Predicted" and "Measured" sit at the divider.
- Screenshots `fe-desktop-predswipe-ranger`, `fe-phone-predswipe-night`.

### 4: noise floor, reader only (Dec 14)
- `radio/NoiseFloor.kt` reads the MeshCore companion "radio stats" reply as the spec describes it (code 24, type 1,
  int16 floor, int8 last RSSI, int8 quarter-dB SNR, two uint32 airtime counters, little-endian), refuses short, error and
  other replies, treats 0 and implausible levels as "no reading", learns a per-radio baseline (10th percentile of 30 valid
  readings, never pooled across radios) and drops airtime when a counter goes backwards. 6 tests on made-up bytes.
- Reading from a radio is OFF: the request (56, 1) is not in MeshCore's allowed-command list, and that list was not
  touched (a test checks this). Before turning it on: capture a real reply from the companion firmware in use, confirm
  length and byte order against these tests, then add one narrowly typed, read-only request at 5 to 10 s on an idle
  connection, paused during setup and reconnects, and measure packet loss and battery with it on and off.
- No Meshtastic floor is invented. No screen yet, because there is nothing real to show.

### 4: last ping's top three (Dec 14)
- `toolkit/LastPing.kt` (3 tests): newest finished ping or discovery (traces are routes, left on the Pings screen), its three
  strongest answers by best SNR, age, "old" after 2 min, gone after 30 min, and a note when a newer ping is still waiting.
- Names: your alias, else the node's name, else the ID as received. Aliases are stored on this device only
  (`toolkit.aliases` in the local metadata table, no schema change). An ID several known nodes share gets no name and no
  alias; an unknown short ID can take an alias, with a warning that another node may share it.
- Map card (toolkit only), Move cycles left, right, bottom; Hide, and a switch on the Pings screen to bring it back.
- Colour-blind signal colours: see below.

### 4: sound when a radio drops or comes back (Dec 14)
- `toolkit/LinkCues.kt` (3 tests): a cue only after 5 s without a link that was up, one "back" cue when it returns,
  nothing for the first connection or when you disconnect it yourself, and at most one "lost" cue per radio every 10 s.
- Settings > Radios switch, off by default. Android plays a system tone on the notification stream (no new permission)
  plus a vibration through the normal touch feedback; Windows/desktop beeps once for lost, twice for back.
- Only while the app is open; a phone in the background stays quiet. Not tried on a phone yet.

### 2/3: "Where should I go back?" ranks prediction disagreement (Dec 14)
- With a prediction loaded on the map (same square size), squares measured stronger or weaker than it, or heard where it
  predicted nothing, get the reason "Measured differs from the prediction" and rank higher; the row names how it differs.
  "Passed through, not heard" is weak evidence and does not count. Squares never visited are still never listed.
- `Revisit.rank(compared = …)` + 1 new test. Shot `fe-phone-revisit-pred-tall-ranger`.
- Area can now be "On screen" (the part of the map behind the dialog; when the map is turned heading-up, the circle around
  the screen) besides 2, 5 or 20 km. Drawing an area or choosing a planned route is still not built. +1 test (`Revisit.Box`).

### Windows: Tools in the sidebar (Dec 14)
- Found while checking: on Windows the grouped Tools list (Ready to survey?, Plan a link, Where should I go back?, Aim an
  antenna and the rest) could only be opened from the phone bar, so Windows users had no way in. The sidebar now has
  "Tools" (Field Edition only) that opens the same list. Shot `fe-desktop-tools-ranger`.

### First-run welcome (Dec 14)
- Four short pages the first time the Field Edition opens: what this build is (own data, nothing shared, nothing sent
  until a button says it sends), where to connect radios (up to 4), how to read the map, and where Tools are (start with
  Diagnose > Ready to survey?). Phone and Windows wording differ where the buttons are. Skip at any time; Settings > About
  has "Show the welcome again". Kept as seen in local metadata (`toolkit.welcome`). Shot `fe-phone-welcome-ranger`.

### Colour-blind friendly signal colours (Dec 14)
- Settings > Appearance, Field Edition only: "Colour-blind friendly signal colours". Strong to weak runs yellow, green,
  teal, blue, indigo (viridis steps) instead of green to red. Same SNR and RSSI bands, same meaning; every band is clearly
  darker than the one above, so it also reads in greyscale. Squares, dots, the legend and the live packet list follow it.
- Kept on this device (`toolkit.palette` in local metadata, no schema change). Other map colours (tests, answered sends,
  overlap, site finder) are unchanged; they are told apart by legend words as well as colour.
- `ScalesTest` (3): standard colours unchanged, the safe palette keeps exactly the same bands, each safe band is darker.
- Shot `fe-phone-safecolours-ranger`. Not yet checked with a colour-vision simulator or outdoors.

### Whole network overlap, up to 7 sites (Dec 14)
- Tools > Compare > "Where is a repeater adding coverage?" now has "Two sites" and "Whole network (up to 7)". The network
  view takes 2 to 7 sites of one kind and splits squares into heard at only one site (mint, with that site's number), heard
  at two or more (gold, "2+") and visited with none heard (grey outline), plus a per-site count of squares it alone reached.
- Same rules as the two-site view: one known node must fit an ID (shared IDs counted apart), one preset (the one the chosen
  sites were heard on most), and the line says how many chosen sites were not heard on it. Observed only.
- `ObservedOverlap.computeNetwork`; `ObservedOverlapTest` now 6 tests. Shot `fe-desktop-network-night`.

### "Along a trip": a defined route for the go-back list and the overlap comparison (Dec 14)
- Spec 2/3 asks for an optional defined route. Drawing a line on a phone map is fiddly and easy to get wrong, so the route is
  a trip you already recorded: the squares it passed through with the radio ready, plus one square either side. Gaps between
  far-apart GPS points are filled in a straight line; jumps over about 5 km are treated as a new start.
- "Where should I go back?" has an "Along a trip" area; the overlap comparison (two sites and whole network) has
  "Anywhere / Along a trip". Both start on the newest trip and list the latest ten.
- `toolkit/Corridor.kt` + `CorridorTest` (3). Shot `fe-phone-revisit-trip-tall-night`.
- Not built: drawing a free-hand area or a planned route that was never driven.

### Checkpoint (Dec 14, end of overnight run)
```text
PRE-ALPHA | upstream main 326c41d | experimental/toolkit-prealpha | last green 6d8bd3f | run 49284464749 (all jobs green)
Completed: 0, 1, 2 (incl. welcome, colour-blind colours, Windows Tools), 2A, 2/3, 4 (noise floor on test data only), 5, R part 1, T
Deferred: live noise floor (needs a captured reply), remote setting changes and MeshCore admin (gates stay as they are),
  free-hand areas, later experiments | reason: hardware, gates, spec ordering
Device checks pending: every screen on a real phone and Windows PC with real radios
Data: no schema change; toolkit settings live in local metadata (toolkit.*) | rollback: see HANDOFF.md
Next smallest action: install the two test-only artifacts and run the HANDOFF demo script on real hardware.
```
