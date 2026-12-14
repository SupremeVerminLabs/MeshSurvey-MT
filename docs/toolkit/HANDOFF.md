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

### Checkpoint (Dec 14, ~18:00 UTC)

Since Dec 14 morning the owner has lifted the original hand-off's hardware gates: this is a pre-alpha playground, priorities
are GUI, features and reliable downloadable builds; anything that truly needs a radio is listed under "Needs a real radio" and
work goes on around it. Still never: merge, tag, release, deploy, touch the community Worker, or send to a real radio from CI.

**Done since then (all on this branch, CI green):** remote Meshtastic settings changes (current values first, confirm naming
the node); Compare console rebuilt after the owner's four reference frames, with 15 board pictures from the Meshtastic web
flasher (GPL-3.0, kept as separate files with their licence in `ui/src/jvmShared/resources/meshsurvey/devices/`, credit in
`docs/credits/DEVICE_PICTURES.md`; CI checks all 15 are inside the APK); chat room (channels per radio, Meshtastic direct
messages, delivery ticks, memory only); MeshCore remote admin (log in, status, sensors, CLI console, changes confirmed by node
name, password/radio/erase/OTA not offered); waiting-message sync for MeshCore; live noise floor for MeshCore radios (local
question, nothing on air, learns the radio's own quiet level); Node admin screen with a demo.

**In flight:** nothing half-built. If the newest commit's CI is not green, fix that first.

**Next, in order:**
1. Polish pass in the equipment look (Compare's "one radio connected" card is long in demo mode on phones; the rest of the
   screens to the Compare / Chat / Node admin style).
2. Deferred experiments: observer/rover mode, route planning (GPX/KML import, corridors, bookmarks), network topology view,
   active-modes preview.
3. Astra's ideas (owner: "consider these", not must-do), in this order: six-destination layout (Dashboard, Map, Comms,
   Radios, Tools, History) with a favourites bar; RF calculator suite; fleet and repeater health dashboard; configuration
   backup, compare and restore; then telemetry history, packet inspector, live topology, coverage confidence, survey route
   generator, solar planner, offline maps, deployment records, Windows always-on observer. Firmware: identify and check
   compatibility only, no flashing.

**Needs a real radio (flag, don't block):** MeshCore admin, status, telemetry and CLI byte layouts; MeshCore radio stats
(noise floor) layout; MeshCore synced message layouts; Meshtastic chat delivery ticks; remote settings changes on a real node;
board pictures on a real phone screen. All were written from the firmware sources and tested on simulated bytes.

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

## Screenshots (in `ui-screens`)

`fe-phone-map-ranger`, `fe-phone-radios-ranger`, `fe-phone-settings-coyote`, `fe-phone-dual-night`, `fe-desktop-map-coyote`,
`fe-desktop-split-ranger`, `fe-phone-tools-ranger`, `fe-phone-sitefinder-ranger`, `fe-phone-map-sites-night`,
`fe-phone-map-chips-coyote`, `fe-desktop-style-overlap-coyote`, `fe-desktop-style-age-ranger`, `fe-desktop-inspector-coyote`, `fe-p360-radios-night` (small phone),
`fe-p412-monitor-font130-ranger` (large text), `fe-phone-signal-distance-ranger`, `fe-desktop-overlap-night`, `fe-phone-revisit-coyote`, `fe-phone-trip-review-ranger`, `fe-phone-site-inspector-night`, `fe-phone-cell-peek-ranger`, `fe-phone-cell-half-coyote`, `fe-land-cell-side-ranger` (sideways phone),
`fe-phone-map-groups-night` (numbered node circles), `fe-desktop-workspace-review-ranger`, `fe-phone-sitefinder-tall-ranger` (whole site finder with ground profiles), `fe-phone-linkplan-tall-coyote`, `fe-phone-ready-tall-ranger`, `fe-desktop-predcheck-coyote`, `fe-desktop-predswipe-ranger`, `fe-phone-predswipe-night`, `fe-desktop-lastping-ranger`, `fe-phone-lastping-ranger`, `fe-phone-revisit-pred-tall-ranger`, `fe-desktop-tools-ranger`, `fe-phone-welcome-ranger`, `fe-phone-safecolours-ranger`, `fe-desktop-network-night`, `fe-phone-revisit-trip-tall-night`, `fe-phone-compare-demo-ranger`, `fe-desktop-compare-demo-ranger`, `fe-phone-compare-night`, `fe-phone-chat-demo-ranger`, `fe-desktop-chat-demo-night`, `fe-phone-admin-demo-night`, `fe-desktop-admin-demo-ranger`.

## Tests

Core unit tests run on every push (`:core:desktopTest`), including the toolkit's own: BuildVariant, EvidenceScope, NodeIdentity,
FieldTopLine, ToolCatalog, FilterChips, MapStyle, CellNav, BeforeAfter, AntennaAim, Clearance/Reach, SiteFinder, SavedSites,
RemoteAdmin, LinkCheck, ModelledReach, MarkerGroups, Workspaces, ProfileChart, LinkPlan, Readiness, PredictionCheck, RadioSnapshot, NoiseFloor, LastPing, LinkCues, Revisit, Corridor, SignalDistance, SiteInspector, TripReview, ObservedOverlap (two sites and whole network), Scales (signal colours), RemoteConfig, Chat, MeshCoreAdmin (login, status, telemetry, commands, synced messages, noise floor). The stable app's tests run unchanged in the same job.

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
- Chat messages live in memory only and vanish when the app closes (on purpose, for privacy).
- The drop and back sounds, the colour-blind colours and the welcome have only been seen in simulated screenshots, not
  heard on a phone or checked with a colour-vision simulator or outdoors.
- Aim an antenna and before-and-after depend on how often other nodes transmit; quiet meshes give slow, uncertain answers, and
  the screens say so.

## Rollback

Delete the branch `experimental/toolkit-prealpha`, uninstall the toolkit app, delete `.meshsurvey-toolkit`. Main and the stable
app never changed. To undo one step instead, `git revert` its commit on the branch (every step is its own small commit).
