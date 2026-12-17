# Verification matrix for the implementing agent

Update the two platform columns independently. Record the build ID, environment and evidence paths in the last column. PASS requires observed behavior in the integrated app. Static reference images and standalone JVM checks establish the target only.

## Results, branch network-view, commit 41e2254 (CI run 50004266328, all four jobs green)

How to read the cells:

- **PASS (CI host)** means the row was observed in the app's own Network view (the same `NetworkView` the Windows and Android apps open), driven by real mouse, keyboard and text input, on a GitHub Windows Server 2025 runner with the Windows build's JVM. It is an offscreen render, not the installed MSI on someone's desktop. The same tests also pass on the Linux runner.
- **UNVERIFIED** means nobody has seen it yet on that platform. The Android column has a successful APK build only: no emulator or phone has run it.
- Tests: `ui/src/desktopTest/kotlin/meshsurvey/ui/network/` (NetworkUiTest, NetworkStateTest, NetworkDataTest, NetworkFeedTest). Their notes print in the CI log as `NETWORK-UI` lines. Captures are in the `network-captures` artifact and printed in the log as base64.
- The kit's own `verify.py` and `check_screens.py` pass on every run. Those set the target; they are not counted as PASS on their own.

| ID | Exercise and verify | Android | Windows | Evidence |
| --- | --- | --- | --- | --- |
| 01 | Open Tools → Repeater web. My radio retains the hop map, evidence, list and existing controls. Network is reachable in the same app. | UNVERIFIED | UNVERIFIED | The My radio / Network switch is built into Repeater web and both renders are captured (screens job: fe-phone-topology-demo-night.png keeps the hop map, Heard directly / Reported / Guessed and the list; fe-desktop-network-live.png). No test clicks through Tools → Repeater web → Network and back yet. |
| 02 | Explicit simulated mode shows 150 nodes and 495 directed links on Web and Galaxy. Switching to real mode with no input shows an empty state. | UNVERIFIED | PASS (CI host) | demoNetworkIsTheKitSample (150 / 495); on screen, Reset shows 495 links. emptyStoreGivesARealReasonNotTheDemo; fe-desktop-network-live.png shows "No receiver yet" and "Nothing to draw yet" with its reason, and the demo opens only from its button. |
| 03 | Web layout, cross-links, colored curves, arrows, role sizes, label culling, legend. Pan, zoom and fit move the graph and its hit targets together. | UNVERIFIED | PASS (CI host) | desktopInteractionRecording: wheel zoom 1.49, drag dx 120 / dy 60, then a click selects Pine Ridge at its moved position. escapeAndZoomBehave (fit). web-windows.png, web-phone.png. |
| 04 | Galaxy depth, drag in both axes, occlusion and size, orbit, pause, resume, fit. Eight communities by default. Manual color persists across views. | UNVERIFIED | PASS (CI host) | Drag yaw 0.26→0.99, pitch 0.12→0.57; orbit turned +0.15 in about 1 s; pause / resume in NetworkStateTest; Battery color kept after switching to Web; galaxyOrbitsWithCommunityColoursUnlessMotionIsReduced. galaxy-windows.png, galaxy-phone.png. Found and fixed: orbit used to undo a click made between frames (view change, phone sheet). |
| 05 | Terrain 115 nodes, 329 links, 35 unplaced. Stems, relief, elevated curves, alignment at 2×. Fallback without relief. | UNVERIFIED | PASS (CI host) | terrainCountsAndFallback: 115 / 329 / 35, flat-grid fallback labelled. terrain-windows.png, terrain-phone.png. Alignment at 2× is checked by verify.py only, not in the app. |
| 06 | Find Redwood, switch through all views, filter. Missing-fix node from Terrain switches to Web with an explanation. Duplicate labels keep separate IDs. | UNVERIFIED | PASS (CI host) | Redwood stays selected through Galaxy, Terrain and Web; West Knoll from Terrain switches to Web with "No shared position. Showing Web."; searchFindsByNameOrIdAndCentresTheNode. |
| 07 | Pine Ridge 36 peers, 22 in, 14 out, 86 %, 6 s. Isolate 37 / 36 and restore. Repeat with another node. | UNVERIFIED | PASS (CI host) | Shown on screen as listed; isolate 37 nodes / 36 links and back; Redwood isolate 27 / 26. |
| 08 | North Fork → Pine Ridge from the curve and the list: dual evidence, 214 packets, +6.5 dB, −94 dBm. Trace-only links invent nothing. | UNVERIFIED | PASS (CI host) | The list entry and a click on the drawn curve pick the same link; both show 214, 6.5 dB, −94 dBm. A trace-only link shows "No signal measurement" and —. |
| 09 | Node color: Role, Battery, Last heard, Community. Size: Peer count, Packets heard, Battery, Uniform. Marks and keys update. | UNVERIFIED | PASS (CI host) | Every option picked through its dropdown; the color keys in the legend follow each pick, and each size choice takes effect (recording interaction-windows.gif). |
| 10 | Line color: Evidence, SNR, RSSI, Age. Neutral missing readings, log widths, dim stale links, flow direction, paused animation. | UNVERIFIED | PASS (CI host) | Every line color picked through its dropdown; Pause flow / Show flow pressed. Missing readings, widths and stale dimming are checked by verify.py and the captures. |
| 11 | 24 h Web: Neighbor 354, Traceroute 271, Both 130. All: 1 h 403, 15 min 83, 5 min 34. Reset 495. All 96 combinations. | UNVERIFIED | PASS (CI host) | On screen: 354 / 271 / 130, 403 / 83 / 34, Reset 495. filtersAndWindowsMatchTheReferenceAndResetRestoresThem and verify.py cover all 96. |
| 12 | Export after changing filters, open the PNG, check graph, key, time, selection, simulation label. Cancel. Repeat offline. | UNVERIFIED | PASS (CI host), offline UNVERIFIED | Saved PNG 1948×1568 reopened; header shows SIMULATED, counts, selection, filter and time, legend at the bottom. Cancel shows "Not saved." and writes nothing. Saving makes no network call, but no run had the network switched off. |
| 13 | Passive observation through the real store, second receiver, reverse link, updates and expiry without reopening, unknown relays never confirmed, zero TX. | UNVERIFIED | PASS (CI host) | NetworkFeedTest drives the app's real store: passiveReceptionsBuildTheGraphAndNewOnesChangeItWithoutReopening, twoReceiversStayApartAndAReverseLinkIsItsOwnDirection, oldRecordsExpireAsTheWindowMoves, guessesShortPrefixesAndOtherSourcesNeverBecomeLinks, readingTheGraphSendsNothing (0 TX). Not tried with real radios. |
| 14 | Six screen comparisons, side-by-side review, narrow layout with larger text. | UNVERIFIED | PASS (CI host) | check_screens.py passes all six (color match 0.976 to 0.999). narrowLayoutWithLargerText at 360×780 and 130 % text: every control inside the window (it found the phone Save button squeezed to 5 px, now fixed). narrow-large-text-phone.png, narrow-large-text-sheet.png. |
| 15 | 30 s Galaxy, 150 nodes: frame times, device, dropped frames. Reduced motion, backgrounding. Controls kept if glow is lowered. | UNVERIFIED | UNVERIFIED | Measured offscreen on CPU, no graphics card: Linux runner mean 33 to 45 ms; Windows runner mean 234 ms, p95 250 ms. Neither says how a phone or PC with a GPU runs. Reduced motion turns orbit off (Android reads the system animation setting). Backgrounding not tried. |
| 16 | Integrated builds, same graph code as the tests, second topology. | Build PASS, run UNVERIFIED | PASS (CI host) | Android APK and Windows MSI build in CI; the MSI self-test passes. Tests open the same `NetworkView` the apps use. secondTopologyHasItsOwnAnswers: 41 nodes, 63 links, Site A0 has 3 peers, isolate shows 4, labelled LIVE. second-topology-windows.png. |

### Still needed for a full PASS

1. Android: run on an emulator or phone (all rows).
2. Windows: click through the installed MSI on a real PC, including Tools → Repeater web → Network and back (row 01), one save with the network off (row 12) and frame times on real graphics (row 15).
3. Real radios feeding the live view (row 13 in the field).

## Evidence rules

- Keep the raw captures. Name them web-phone.png, galaxy-phone.png, terrain-phone.png, web-windows.png, galaxy-windows.png and terrain-windows.png. Supply actual test output, current commit and links to changed files.
- Do not replace live input with fixture data, ship the standalone test declarations, swap in a picture, hide an unimplemented option or weaken an assertion. Do not rely on a passing build to claim visual or functional parity.
- If the reference conflicts with the integrity of live observations, preserve the actual evidence and describe the difference. A guessed path must never appear as a measured one.
