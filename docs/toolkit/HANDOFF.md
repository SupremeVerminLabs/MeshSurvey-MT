# MeshSurvey Toolkit · PRE-ALPHA — hand-off

Plain-language guide to what this branch holds, how to try it, and how to remove it. Technical detail and the running log are
in `PRE_ALPHA.md`; design choices are in `DECISIONS.md`.

## Resume (for whoever picks this up)

1. `git fetch && git checkout experimental/toolkit-prealpha && git log --oneline -20`
2. Read the checkpoint just below, then `PRE_ALPHA.md` (status table, newest log entry) and `DECISIONS.md`.
3. Push a commit, or re-run the last workflow, and wait for all jobs on GitHub Actions to go green.
4. Carry on from "Next" in the checkpoint.
Never merge this branch, tag it, publish a release, or change `tools/community/worker.js`. The `meshsurvey.toolkitPrealpha=true`
line in `gradle.properties` must never reach main.

### Checkpoint (Dec 15)

Dec 15, owner asked for a full visual redesign (rugged field gear look) and then "all the pending features too". Done since the
Dec 14 checkpoint, all on this branch: Ranger, Night and Coyote each with their own fonts, textures and panels; square field
controls; startup animation and SVL branding; Compare rebuilt (big board pictures, live waves, LEDs, meters, history); dashboard
gauges; device cards on Radios; diagnostics graphs; map terrain shading, topo layer, packet paths and compact field keys;
offline map manager; network simulator; chat across several radios (one timeline, "heard on" badges, send from any radio,
MeshCore direct messages with delivery confirmation); Windows always-on observer (tray, start with Windows, reconnect the last
USB radio); firmware updates (version check, file checks, install over USB after a confirm).

**Next:** keep polishing from the screenshots; the owner tries the builds; then field testing when the owner decides.

**Needs a real radio, added Dec 15:** MeshCore direct message and delivery confirmation bytes; the 1200-baud restart and the
board's USB drive appearing (RAK4631, T-Echo, Pico) and the board names matching real release zips; the tray icon and Startup
folder on a real Windows PC; reconnecting the last USB radio after sign-in.

### Checkpoint (Dec 14, evening UTC)

Since Dec 14 morning the owner has lifted the original hand-off's hardware gates: this is a pre-alpha playground, priorities
are GUI, features and reliable downloadable builds; anything that truly needs a radio is listed under "Needs a real radio" and
work goes on around it. Still never: merge, tag, release, deploy, touch the community Worker, or send to a real radio from CI.

**Done (all on this branch, CI green):** remote Meshtastic settings changes (current values first, confirm naming the node);
Compare console rebuilt after the owner's four reference frames, with 15 board pictures from the Meshtastic web flasher
(GPL-3.0, kept as separate files with their licence in `ui/src/jvmShared/resources/meshsurvey/devices/`, credit in
`docs/credits/DEVICE_PICTURES.md`; CI checks all 15 are inside the APK); chat room (channels per radio, Meshtastic direct
messages, delivery ticks, memory only); MeshCore remote admin (log in, status, sensors, CLI console, changes confirmed by node
name, password/radio/erase/OTA not offered); waiting-message sync for MeshCore; live noise floor for MeshCore radios; Node admin
screen with a demo. Then: RF calculators; Dashboard with a six-item phone bar (Home, Map, Comms, Radios, Tools, History) and
favourites; fleet health; settings backups with compare and restore (restore is the same reviewed, confirmed change list);
observer and rover comparison; route planning (GPX/KML routes, map spots, "ready offline?" check, route focus and existing
network in the site finder); network links view (heard, reported and guessed links); solar and battery planner; deployment records; packet inspector details; diagnostics report; Active preview, with Active's decisions kept as their own
events and a choice of how long a heard square stays covered. Windows: a crashed copy's data-folder
lock no longer blocks starting again straight away.

**In flight:** nothing half-built. If the newest commit's CI is not green, fix that first.

**Next, in order:**
1. Astra's remaining ideas (owner: "consider these", not must-do): telemetry history, packet inspector, coverage confidence,
   survey route generator, solar planner, offline map downloads, deployment records, Windows always-on observer. Firmware:
   identify and check compatibility only, no flashing.
2. Observer and rover: draw the rover's track on the real map (today it is a plot on its own screen).
3. Keep polishing; check every new screenshot on a phone size and on Windows.

**Needs a real radio (flag, don't block):** MeshCore admin, status, telemetry and CLI byte layouts; MeshCore radio stats
(noise floor) layout; MeshCore synced message layouts; Meshtastic chat delivery ticks; remote settings changes on a real node;
board pictures on a real phone screen; GPX and KML files exported by real apps (CalTopo, Gaia, Google Earth, OsmAnd); MeshCore
discovery and trace answers feeding the network links view; Active preview against a real Active run on the same drive. All were written from the firmware sources and tested on simulated bytes.

## Getting the test builds

Every push to the branch builds on GitHub Actions. On the run's page, under Artifacts:
- `Toolkit-PREALPHA-android-test-only`: an APK signed with a public test key. It installs next to MeshSurvey Lite as
  "MeshSurvey Toolkit PRE-ALPHA" and has its own storage.
- `Toolkit-PREALPHA-windows-test-only`: installer and portable zip. It keeps its data in `%USERPROFILE%\.meshsurvey-toolkit`.
- `ui-screens`: the screenshots listed below (simulated data, marked SIMULATED where it shows).

## Enter and leave the experiment

- **Enter:** install the toolkit build next to the stable app. Nothing is shared: separate app id, data folder, database and
  settings. Uploads, updates and releases are switched off inside it.
- **Classic look:** Settings > Appearance > Dark or Light gives the old colours; Ranger, Night and Coyote are the Field Edition themes.
- **Leave:** uninstall "MeshSurvey Toolkit PRE-ALPHA" and delete `.meshsurvey-toolkit` on Windows. The stable app is untouched.

## What is in it

| Area | What works | Needs a real-world check |
|---|---|---|
| Safety (M0) | separate app id, data, installer; uploads, updates, releases refused | install next to the stable app on a phone and on Windows |
| Evidence (M1) | one filter rule for map, lists and exports; echo is "repeated", never "delivered"; node identity from observed bytes | two radios in one square |
| Look (M2) | three themes, "connect up to 4 radios" line, map status line, grouped Tools, filter chips with Reset, colour by signal / age / evidence / overlap / prediction error, Windows side inspector with arrow keys; phone sheet for a tapped square (summary, half, full); node names that don't pile up; nearby nodes drawn as one numbered circle (tap to zoom in or list them); "On map" from a live packet; on a sideways phone a tapped square opens in a side panel; on Windows a draggable, remembered divider in Map + live and named workspaces (Field collection, Repeater planning, Review, or your own) | readability outdoors, phone sizes, a busy mesh |
| Site finder (M2A) | ranks high ground by new area for handhelds; pins, coverage overlay, save for a field check that survives restarts, scan again; a one-line "scout this site first" answer; check radio link both ways with your power, gain and preset (or fill them from your radio and equipment profile); model where a handheld could reach each site both ways; a ground profile from you to each site; try a taller mast (10 to 30 m) and see which sites only work with it | real terrain tiles in your area; visit a site; a real handheld at a modelled spot |
| Plan a link (5) | two points from GPS, map centre, saved sites, known nodes or typed; heights and frequency; ground profile, straight path, Fresnel zone, movable crosshair; incomplete terrain never called clear | a real link you know works, and one you know doesn't |
| Along a trip | go-back list and overlap limited to a recorded trip's route (one square either side) | comparing two repeaters on your usual commute only |
| Whole network overlap | up to 7 sites: squares only one site reaches (numbered), two or more, none | someone running several repeaters deciding which one matters most |
| Colour-blind signal colours | Settings > Appearance switch; yellow to indigo instead of green to red, same bands | someone with red-green colour blindness, or reading in harsh sun |
| Welcome (new users) | four short pages on first open: what this build is, connect a radio, read the map, find a tool; Skip; Settings > About shows it again | someone who has never used MeshSurvey |
| Last ping (4) | card on the map: the three strongest answers to your newest ping or discovery, how long ago, your own names for nodes (tap one), a short ID that several nodes share is never named; Move cycles left, right, bottom; Pings screen switch to show or hide | a MeshCore radio and a few pings past repeaters you know |
| Link cues (4) | Settings > Radios: "Sound when a radio drops or comes back" (off by default); tone plus vibration on Android, beep on desktop | unplug or walk away from a connected radio for over 5 s, then come back |
| Test the prediction (5) | "How far off is it?" from the prediction panel: histogram of measured minus predicted, what was left out, and one offset learned on earlier days tested on the newest day; "Side by side" divider on the map (predicted left, measured right) | two drives on different days past a repeater you have a prediction for |
| Ready to survey? (4) | one checklist before you go: radio, firmware, packets heard, matching settings, GPS, saving, sending, map, terrain, each with the step that fixes it; then what changed on each radio since a saved reference; asks the radios nothing | a real radio just connected; a phone with location off |
| Remote admin (R) | battery from broadcasts; choose what the first pull asks for; ask part by part or all; reboot with confirmation | your own Meshtastic node, remote admin key set up |
| Tests (T) | before and after with one radio; aim an antenna (live signal, peak hold, best direction) | a real antenna swap; a directional antenna |
| Compare console | two radio cards with real board pictures (or a drawn radio), animated waves, RSSI and SNR, a sentence per packet, modes Both RX / A only / B only / A TX to B RX, auto replay demo | two real radios side by side |
| Chat room | each connected radio's channels; Meshtastic direct messages; sent / heard / delivered / failed; unread counts; demo conversation; nothing saved to disk | a real chat with a friend's node |
| Remote settings (R2) | Meshtastic: current values first, change one section, review, confirm naming the node | your own node |
| MeshCore node admin | log in to your repeater, room server or sensor (password never saved); status, sensors, command console; reading commands go at once, changes ask first; password, radio, erase and firmware update not offered | your own MeshCore repeater |
| Noise floor | MeshCore radio's own noise level every 10 s, its usual quiet level, a chart and a plain sentence; firmware without it is asked once | a MeshCore radio near a noisy charger, then away from it |
| Survey tools (2/3) | signal vs distance for one repeater; where two repeaters each add coverage (from what you actually heard); a go-back list of squares worth a second visit; a review of each trip (gaps, GPS jumps, new squares); tap a node on the map to see everything heard from it | a few real drives near one or two repeaters |
| RF calculators | link budget, airtime and duty cycle, Fresnel zone and radio horizon, cable loss, power and VSWR; shared frequency and preset; offline | figures you already trust from a datasheet or another calculator |
| Dashboard and favourites | phone bar Home, Map, Comms, Radios, Tools, History; one card per connected radio (state, battery, channel use, logged, noise, unread chat); your own pinned tools, or four suggestions | a radio connected for a while; pin and reorder a few tools |
| Fleet health | every node the radio knows, problems first (silent, low battery, busy channel), routers and repeaters or everyone; from the node list only, nothing sent | a mesh with a few of your own repeaters |
| Settings backups | keep a node's remotely changeable settings in the app; compare with now or another backup; restore is the same reviewed list, confirmed by node name | back up your own node, change one thing, compare, restore |
| Observer and rover | lines up a fixed receiver's recording with a drive; matches the same packet in both, works out the clock difference, calls a packet missed only when the rover was really listening and had a fresh position; everything else listed as can't-judge with the reason | a home receiver recording while you drive |
| Routes and spots | GPX or KML routes and points (up to 20 routes, 4000 points each); show a route on the map; saved map spots; "Ready offline?" for terrain and the offline map around a route or spot; plan repeater sites along a route, counting what your existing network (saved sites or repeaters your radio knows) already covers | a route exported from your usual GPS app; plan along your commute |
| Network links | who hears whom from packet headers, traceroutes and MeshCore discovery or trace answers; heard directly (solid), reported (dashed), guessed from a relay byte (dotted, only when exactly one radio fits); direction, counts, times; tap a radio for its links; never reads message text | a few traceroutes on a real mesh |
| Active preview | what Active would send on a recorded trip or planned route, with the same rules as Active itself (checked by a test that runs both on one drive); held and skipped probes, where (the real ~300 m squares) and when; Liberal, Conservative or your own settings; how long a heard square stays covered (6 h to 7 days, 24 h default) and an opt-in switch to Conservative; Active's own decisions listed as they happen, holds never counted as failed pings | one real drive with Active on, then the preview of that same drive |
| Solar and battery | will a node on its own keep going all year: board (rough typical currents, or your own measured figure), GPS, how busy, radio preset, battery, panel, sun hours, charger, cold, hemisphere; month-by-month bars, a run of cloudy days, and the smallest panel and battery that would do | measure your board with a USB power meter and type that in |
| Deployment records | your installs kept on this device: site, height, antenna, power, position, notes, visits, retired; linked to a radio it has heard; reminders for silent, low battery, visit due and never heard; save as text | log your real installs |
| Packet inspector (in Live packets) | for a selected packet: who it was for, hops used, which radios could have relayed it (a guess from one byte), copies heard, time on the air, distance from the sender | a busy real mesh |
| Diagnostics report | a check-up of radio settings, logging, GPS, noise and nearby nodes with a verdict on each; written up as text to copy or save; positions and keys never in it, names and IDs only when switched on | one real radio connected |
| Offline maps | save the area on the map (topo, USGS imagery and topo, terrain shading) for use without signal; pause, resume, delete; OpenStreetMap is never bulk-downloaded | a drive with mobile data off |
| Network simulator | place made-up repeaters beside nodes you've heard; mast, power, antenna and role; links over saved terrain (smooth ground where none is saved, and it says so); animated test message; what breaks if one node goes down | plan one repeater you then install, and compare |
| Chat across radios | "All radios" joins every connected radio's channels into one timeline; each message shows which radios heard it and how well; pick which radio sends; MeshCore direct messages with a delivered mark when the other radio confirms | two radios, one Meshtastic and one MeshCore |
| Always-on observer (Windows) | "Keep running when closed" puts it in the tray and keeps listening; "Start with Windows" opens it hidden at sign-in and reconnects the USB radio you last connected; running time, radio up time, packets per hour for 24 hours, quiet warnings | leave a radio on a PC overnight |
| Firmware updates | the radio's version, board and chip; newest stable (and alpha if you ask) from the Meshtastic release list; a downloaded release or a .uf2 you pick is checked block by block for the right chip before anything happens; on Windows the install (restart into the board's USB drive and copy) runs only after you confirm it by the radio's name; ESP32 boards and MeshCore get a link to their own flasher | a RAK4631 or T-Echo you don't mind re-flashing |

Not built yet: see "Next" in the checkpoint above.

## Demo script (about 10 minutes, Windows or phone)

1. Open the toolkit build. Check the amber PRE-ALPHA ribbon and that Settings > About says pre-alpha.
2. Radios: read the "connect up to 4 radios" line. Connect one radio and press Listen.
3. Map: note the status line (radio, protocol, GPS, logging, RX only or TX armed). Open Filters, set Last 24 h and a signal
   floor, then remove one chip and press Reset.
4. Map settings: colour squares by Age, then Overlap; read the legend. On Windows, click a square: the inspector opens on the
   right; drag its edge, use the arrow keys, press Esc.
5. Tools > Plan > Find a repeater site: start from the map centre in an area whose terrain you have downloaded (Tools > Coverage
   prediction). Scan, open site 1 on the map (mint = new area, blue = already reached, grey checks = unknown). Back in the site
   finder, press "Save for a field check" on one site. Close the app completely, reopen it, open the site finder: the saved site
   is listed and shown as S1 on the map. Press Scan again.
6. Tools > Compare > Aim an antenna: pick a node heard directly, turn the antenna, note two directions.
7. Tools > Compare > Before and after: listen, change one thing, listen again, read the verdict.
8. Tools > Diagnose > Remote admin (needs RX only off and experimental transmit on, your own node): read the battery line, pick
   the first pull, ask for it. Reboot only if you mean it.
9. Survey tools: with known nodes shown, tap a repeater's marker to open its page, then press Signal vs distance. Back on the map, open Tools > Plan > Where should I go back? and save the top 10; open Tools > Survey > Trip review and pick the newest trip.
10. Site finder again: read the bold first line. Press "Fill from my radio and equipment profile", then "Check radio link", then
    "Model handheld reach". Under the results, press a taller mast chip (for example 20 m) and switch the map between planned and what-if.
11. Zoom the map out until nodes merge into numbered circles; tap one. On a phone, turn it sideways and tap a square. On Windows,
    drag the Map + live divider, then open the sidebar's Workspace entry, pick Review, and try Save this layout….
12. Tools > Plan > Plan a link: A = Map centre, B = a saved site or a node; Check this link. Drag on the profile; change
    a height and watch the answer change.
13. Tools > Diagnose > Ready to survey?: read the first line; disconnect the radio or turn location off and watch the rows change.
14. Load a prediction (Map > Prediction…), and press "How far off is it?" in its panel on the map, then "Side by side" and drag the round handle.
15. Send a ping or discovery (Pings). The last ping card on the map shows the top three; tap a name to give it your own, press Move to put it elsewhere.
16. Tools > Compare > Compare radios with no second radio: press the demo, then Auto replay; pick Bare PCB or Complete unit under each picture.
17. Tools > Talk > Chat room: with no radio, press "Show a demo conversation"; with a radio, pick a channel and send one line.
18. Tools > Diagnose > Noise floor (MeshCore radio): watch the quiet level fill in. Below it, pick one of your own repeaters,
    log in, press Ask for status, then a reading command such as "get radio". Type "set tx 20" and read the confirmation
    (Cancel unless you mean it). With no MeshCore radio, press Show a demo.

19. Tools > Plan > RF calculators: change the frequency and preset, read the link budget verdict, then try Airtime.
20. Home: read each radio's card; open Tools, pin two tools with the star and see them appear on Home.
21. Tools > Diagnose > Fleet health: press Show a demo (or use your radio's node list); switch between routers and everyone.
22. Tools > Compare > Observer and rover: press Show a demo; read the result and the can't-judge reasons under it.
23. Tools > Plan > Routes and spots: press Show a demo (or import a GPX or KML file). Show a route on the map, press
    "Ready offline?", then "Plan repeater sites along it" and, in the site finder, "Rank sites for this"; pick one.
    Save the map centre as a spot and press Go there.
24. Tools > Diagnose > Network links: press Show a demo; turn "Guessed" off and on; tap a radio to list only its links.
25. Tools > Plan > Active preview: press Show a demo; switch between Liberal and Conservative and read how many probes each
    sends; change "A square counts as covered for"; read the decisions list. With a recorded trip, pick it and compare.
26. Tools > Plan > Solar and battery: pick Heltec V3 and see it fall short; switch to RAK WisBlock or a bigger panel; read
    "What would be enough".
27. Tools > Diagnose > Deployment records: press Show a demo; open an install, log a visit, then Save as text.
28. Live packets: pick a row and read the new lines under it (To, Hops used, Relay could be, Copies heard, On the air).
29. Tools > Diagnose > Diagnostics report: press Show a demo; switch names and IDs on and off and watch the report change; Copy.

## Screenshots (in `ui-screens`)

`fe-phone-map-ranger`, `fe-phone-radios-ranger`, `fe-phone-settings-coyote`, `fe-phone-dual-night`, `fe-desktop-map-coyote`,
`fe-desktop-split-ranger`, `fe-phone-tools-ranger`, `fe-phone-sitefinder-ranger`, `fe-phone-map-sites-night`,
`fe-phone-map-chips-coyote`, `fe-desktop-style-overlap-coyote`, `fe-desktop-style-age-ranger`, `fe-desktop-inspector-coyote`, `fe-p360-radios-night` (small phone),
`fe-p412-monitor-font130-ranger` (large text), `fe-phone-signal-distance-ranger`, `fe-desktop-overlap-night`, `fe-phone-revisit-coyote`, `fe-phone-trip-review-ranger`, `fe-phone-site-inspector-night`, `fe-phone-cell-peek-ranger`, `fe-phone-cell-half-coyote`, `fe-land-cell-side-ranger` (sideways phone),
`fe-phone-map-groups-night` (numbered node circles), `fe-desktop-workspace-review-ranger`, `fe-phone-sitefinder-tall-ranger` (whole site finder with ground profiles), `fe-phone-linkplan-tall-coyote`, `fe-phone-ready-tall-ranger`, `fe-desktop-predcheck-coyote`, `fe-desktop-predswipe-ranger`, `fe-phone-predswipe-night`, `fe-desktop-lastping-ranger`, `fe-phone-lastping-ranger`, `fe-phone-revisit-pred-tall-ranger`, `fe-desktop-tools-ranger`, `fe-phone-welcome-ranger`, `fe-phone-safecolours-ranger`, `fe-desktop-network-night`, `fe-phone-revisit-trip-tall-night`, `fe-phone-compare-demo-ranger`, `fe-desktop-compare-demo-ranger`, `fe-phone-compare-night`, `fe-phone-chat-demo-ranger`, `fe-desktop-chat-demo-night`, `fe-phone-admin-demo-night`, `fe-desktop-admin-demo-ranger`, `fe-phone-rfcalc-coyote`, `fe-desktop-rfcalc-night`, `fe-phone-dashboard-ranger`, `fe-desktop-dashboard-night`, `fe-phone-fleet-demo-night`, `fe-desktop-fleet-demo-ranger`, `fe-phone-observer-demo-coyote`, `fe-desktop-observer-demo-night`, `fe-phone-routes-demo-ranger`, `fe-desktop-routes-demo-night`, `fe-phone-map-route-night`, `fe-phone-topology-demo-night`, `fe-desktop-topology-demo-ranger`, `fe-phone-activepreview-demo-coyote`, `fe-desktop-activepreview-demo-night`, `fe-phone-solar-ranger`, `fe-desktop-solar-coyote`, `fe-phone-deployments-demo-night`, `fe-desktop-deployments-demo-ranger`, `fe-phone-diagnostics-demo-coyote`, `fe-desktop-diagnostics-demo-night`.

## Tests

Core unit tests run on every push (`:core:desktopTest`), including the toolkit's own: BuildVariant, EvidenceScope, NodeIdentity,
FieldTopLine, ToolCatalog, FilterChips, MapStyle, CellNav, BeforeAfter, AntennaAim, Clearance/Reach, SiteFinder, SavedSites,
RemoteAdmin, LinkCheck, ModelledReach, MarkerGroups, Workspaces, ProfileChart, LinkPlan, Readiness, PredictionCheck, RadioSnapshot, NoiseFloor, LastPing, LinkCues, Revisit, Corridor, SignalDistance, SiteInspector, TripReview, ObservedOverlap (two sites and whole network), Scales (signal colours), RemoteConfig, Chat, MeshCoreAdmin (login, status, telemetry, commands, synced messages, noise floor), RfCalc, Fleet (health and backups), ObserverRover, Routes (GPX/KML, saved routes and spots, offline check), RoutePlan, Topology, SolarPlan, Deployments, PacketInspect, Diagnostics, ActivePreview (plus live-versus-preview checks in ProbeControllerTest). The stable app's tests run unchanged in the same job.

## Risks

- Nothing here has run on a real radio or phone yet; all screenshots are simulated.
- The site finder is line of sight only (no trees, buildings, access). Missing terrain is shown and never counted.
- Link check and handheld reach are models built on that same terrain and a simple link budget. They are a reason to go and
  look, not a promise; the screens say "modelled" and leave out anything only one way works for.
- "Fill from my radio" only copies what the radio reports; a firmware-default power (0) or a custom LoRa setting stays as typed.
- The noise floor, MeshCore admin and synced-message layouts are tested on made-up bytes only; a first real radio may show a
  layout difference. The screens say what they got and never guess at a short reply.
- MeshCore admin and remote settings send to a real node when used, only with experimental transmit on; changes are confirmed
  by node name and risky commands are not offered.
- Route planning is terrain line of sight only, like the site finder. GPX and KML import is tested on hand-written files, not
  yet on files exported by real apps.
- The network links view draws only what packets and probes show; a quiet link can exist without appearing. Relay bytes that fit
  several radios are counted, never drawn.
- Observer and rover needs both recordings on one device and compatible radio settings; it says can't-judge rather than guess.
- Active preview assumes the radio stays ready and every send goes through; Meshtastic pings may finish listening early when
  a neighbour repeats them, so real runs can send a little more often than the preview shows.
- Solar and battery uses rough typical board currents; real boards and firmware settings differ a lot. Measure yours.
- The packet inspector's "Relay could be" is a guess from one byte of the packet; several radios can fit, and it says so.
- Deployment records live on this device only; positions in them are yours and are never uploaded.
- The diagnostics report leaves out positions and keys; node names and IDs go in only when switched on. Read it before sending.
- Chat messages live in memory only and vanish when the app closes (on purpose, for privacy).
- The drop and back sounds, the colour-blind colours and the welcome have only been seen in simulated screenshots, not
  heard on a phone or checked with a colour-vision simulator or outdoors.
- Firmware installs copy a file to the board's own USB drive; a wrong file is stopped by the chip check, but a file for a similar
  board with the same chip would still be accepted. The confirm step shows the exact file name.
- The network simulator is a model: smooth ground where no terrain is saved, rough ground clutter, no buildings.
- The always-on observer keeps the computer listening only; it never sends. Closing to the tray stops any automated test.
- Aim an antenna and before-and-after depend on how often other nodes transmit; quiet meshes give slow, uncertain answers, and
  the screens say so.

## Rollback

Delete the branch `experimental/toolkit-prealpha`, uninstall the toolkit app, delete `.meshsurvey-toolkit`. Main and the stable
app never changed. To undo one step instead, `git revert` its commit on the branch (every step is its own small commit).
