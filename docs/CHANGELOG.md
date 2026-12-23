# Change log

Verification status keys: **Implemented** · **Compiled** (by a real compiler; says where) · **Simulator tested** ·
**Integration tested** · **Hardware tested** (physical radio; says which) · **Unverified**.

## Unreleased: telemetry wiring and solar field kit, 2026-12-23 (branch field-wiring-pack13)

Core implemented and unit tested (offline compiler, WiringFieldTest 10 tests; tried on Astra's real pack 13 on a computer:
all 30 wiring drawings, three variants' fit checks). The UI is compiled by CI. **Unverified on a phone, a PC screen and hardware.**
* **Node builder > Telemetry wiring:** Heltec V3.2 or XIAO nRF52840 Sense to 15 sensor breakouts; tap a wire to follow it,
  Show all, cautions, assumed-address comparison with a second sensor (not saved), Save drawing (SVG).
* **Node builder > Solar field kit:** estimated Mini V2 layouts with lid, separation, cell position, brackets, fit check,
  energy estimate, model export, AR and a deployment record. Plain blocks when the pack isn't on the device.

## Unreleased: other radios and receivers, listen only, 2026-12-22

Implemented and unit tested on the core (offline run: 952 tests); the UI and both apps are compiled by CI. **Unverified on hardware.**
* **One adapter layer for every source** (docs/SOURCES.md): Meshtastic and MeshCore keep their engine; APRS, LoRaWAN, TAK,
  Reticulum, SDRs, external GPS and custom LoRa boards plug in as receive-only adapters. A source's transport has no way to
  send, so none of them can transmit, command a TNC or RNode, or change a device.
* **Settings > Radios and sources > Other sources:** start and stop any number of sources at once over TCP, UDP or serial
  (Windows: USB and Bluetooth COM ports; Android: USB OTG), see what each one actually delivers, and read their saved files.
* **New live sources:** APRS from a KISS TNC (Dire Wolf, hardware TNCs, KISS handhelds; Mic-E included), LoRaWAN from your own
  gateway's packet forwarder (UDP 1700, no acknowledgements or downlinks), ATAK/TAK positions (SA multicast, kept as network
  reports), RNodes in TNC mode, rtl_433 sensors, rtl_power sweeps, NMEA GPS and boards printing MeshSurvey's "msl" JSON lines.
* Map > Imported from other networks also shows TAK positions (hollow blue circles) and positions sent by SDR-decoded devices
  or custom boards (green). Rows heard by a receiver with you carry where you were; a fixed gateway carries its own position.

## Unreleased: audit fixes, 2026-12-21 (branch audit-fixes-2)

Each was reproduced or traced in the code first; regression tests cover the ones in the core.
* **Projects:** a wrong device clock no longer hides (and two saves later deletes) projects; an entry the app can't read is
  written back, not dropped. Opening an older project file keeps installs, visits, photos, link runs and surveys recorded since;
  the preview names the installs that stay. One missing photo no longer blocks a file, photos are stored and saved as JPEG,
  and a file too big to open again isn't saved.
* **Passport:** Save in the edit form keeps visits, photos and installs recorded while it was open, and an untouched "days ago"
  doesn't move the install date. A receiver gap reads CAN'T TELL (was VISIT DUE), also in the saved text list.
* **Radio swap:** chat and pings forget the last radio's channels, contacts and messages; nothing goes to a guessed slot.
* **#wardriving is no longer added on connect** unless you turn that on under Pings (it was on by default). The Add button stays.
* **Link check:** direct-only tests are counted from the other end's log, or not at all; they used to count as 0 received.
* **Android:** values over the 2 MB row window (photos, large predictions, community tiles) are read in pieces.
* **Camera and skyline:** a tap is no longer cancelled by hand movement; chart edits keep working after Save.
* Minute review with one receiver no longer mentions "the others"; coverage cells billions apart are refused.
* Verification: core **Compiled** and tested; camera taps and the Android big-value read are **Unverified** on a phone.

## Unreleased: Project Desk (branch project-desk)

* **Projects:** one record per goal across the app, with a start (I'm new / I have a radio / I run a mesh / Resume), one
  suggested next step, surveys linked by id, and a private project file checked before it replaces anything.
* **Repeater Passport** (Deployment records): planned versus installed revisions, tags with QR codes, tasks, spares, photos,
  service runs, maintenance and marked-down states. Silence only counts while your receiver listened the whole time.
* **Two-way link check** and **coverage replay** (before and after), with the handoff's checks as tests.
* **Sun arc and skyline** on the Solar page, and candidate sites in the camera (Android), using FieldSurveyCamera's math.
* No new tables (key-value records). Alphas before 604 can't open the current database: see docs/PROJECT_DESK.md.
  **Unit tested offline and in CI; screens rendered by CI; camera views not yet tried on a phone.**

## Unreleased: bundle preview and redacted export (branch bundle-preview, Astra 07 protocol roadmap P3)

* **Look before you import:** Import JSON bundle now reads the file first without storing anything and says what it would add,
  how many rows are already here, how many can't be read, and any session or test whose id is already here with different
  contents (the copy already here is kept). Then Import it or Cancel. A file imported before is recognised in the preview.
* **Unknown fields and tables are ignored**, so a bundle from a newer app still imports the history this app understands.
* **Redacted bundle for sharing:** Export > Redacted bundle leaves out notes, packet summaries and equipment descriptions, and
  removes every position inside your privacy zones (receptions keep their signal values without the position; track points
  inside a zone are left out). The header marks it as redacted. Message texts were never stored, so none can leak.
* **Unit tested (BundlePreviewTest); UI compiled in CI only; not tried on a phone.**

## Unreleased: Reticulum event import (branch import-reticulum, Astra 07 protocol roadmap P1)

* **Import a Reticulum event export:** Settings > Data > Import Reticulum event export reads MeshSurvey's own versioned format
  (docs/RETICULUM_IMPORT.md): a header with the instance's interfaces and their configured types, then one announce per line.
  Reticulum has no standard export; the exporter that writes this file is a separate piece of work and is not built. The app
  never opens an RNode or serial port, and claims no USB, Android radio control or LXMF support.
* **RF only from a radio interface:** an announce counts as heard over the air only on an interface the header declares as an
  RNode or KISS radio. TCP, UDP, AutoInterface and undeclared interfaces are kept as "not over the air", with RSSI and SNR
  dropped, and never reach the map. A radio announce is placed on your own track when a point lies within 30 seconds.
* Newer export versions are refused with a message; unknown fields are ignored. The map's imported layer shows Reticulum
  announces your radio heard as teal circles.
* **Unit tested (ReticulumImportTest, hand-written exports, not from a real Reticulum instance); UI compiled in CI only.**

## Unreleased: APRS station-log import (branch import-aprs, Astra 07 protocol roadmap P2)

* **Import your own APRS station log:** Settings > Data > Import APRS station log reads the CSV log Dire Wolf writes (columns
  found by their header names). No APRS-IS connection, no live feed.
* **Heard on air vs internet:** packets your station decoded are your-radio receptions of the station it heard (0 hops when the
  sender itself was heard; unknown when a digipeater was). Third-party packets that came through an internet gateway are kept as
  internet reports, never as local radio hits; APRS-IS lines are counted and not imported.
* **Repeats and stale positions:** the same packet heard again within 30 seconds (direct and through a digipeater) is one
  packet with one reception per copy. A position a station already reported earlier is marked with its first time, so its real
  age shows. Object and item reports place the named object, not the sender.
* **Map layer (off by default):** Map > Layers > Imported from other networks draws APRS stations (filled diamond = heard on
  air, hollow = internet report) and ChirpStack gateways (square), each labelled with source and position age. These are never
  counted as your radio's coverage.
* **Unit tested (AprsImportTest, ImportedLayerTest with hand-written lines in Dire Wolf's documented columns; not captured from a
  real station); UI compiled in CI only; not tried on a phone.**

## Unreleased: ChirpStack uplink import (branch import-chirpstack, Astra 07 protocol roadmap P2)

* **Import saved ChirpStack uplinks:** Settings > Data > Import ChirpStack uplinks reads ChirpStack v4 uplink event JSON (one
  event, an array, or one event per line; MQTT captures with the payload wrapped are read too). No broker, server or login.
* **One uplink, one event:** an uplink heard by three gateways becomes one event and three gateway receptions, each with its own
  RSSI, SNR and gateway location (empty when the server gave none), zero hops (one when the event names a LoRaWAN relay). The
  device's own position stays unknown. Repeated events and repeated files add nothing. Join and other events are skipped and
  counted; ChirpStack v3 events are recognised and skipped with a note.
* **Kept apart:** imported rows go to a new table (schema v14) with technology, provenance, identity, observer, source and
  receive time fields, never into MeshSurvey's own receptions, so they never mix with mesh coverage or delivery figures.
* The capability matrix now lists LoRaWAN (ChirpStack) as "File import" on both platforms.
* **Unit tested (ChirpStackImportTest with hand-written events in ChirpStack's documented field names; not captured from a real
  ChirpStack server); UI compiled in CI only; not tried on a phone.**

## Unreleased: protocol P0 (branch protocol-p0, Astra 07 protocol roadmap)

* **Four radios in one run:** an acceptance test runs two Meshtastic and two MeshCore radios at once, pulls one cable and lets
  it reconnect. The other three keep their one open session and unbroken logging windows; the dropped radio shows a gap in the
  timeline, never zeros. Every reception stays tagged with its own radio and protocol.
* **Mixed protocols never share a denominator:** delivery windows from a sender's log come back empty when the two receivers
  use different protocols (they can never hear the same send). Pairs on the Dual page were already per protocol.
* **Capability matrix:** docs/CAPABILITIES.md and Settings > Radios and sources show, per platform and transport, whether a
  source is unavailable, a file import, live receive, or verified on a device. Only the two Windows Meshtastic links the user
  recorded count as verified. Reticulum, APRS and ChirpStack are listed as not available until their importers land.
* **Unit tested (FourRadioRunTest, CapabilitiesTest, ReviewTimelineTest); UI compiled in CI only; not tried on a phone or radio.**

## Unreleased: connected tools (branch connected-tools, Astra 07 PR 2)

* **Radio rack:** each radio card says plainly whether it is receiving (last valid packet so many seconds ago), connected but
  quiet, connected with a silent link, or paused, and Details opens transport, protocol, last valid reception, link drops and
  silent stretches, position source and recording state. Queue drops say "not measured" rather than a made-up zero.
* **Field use:** with the timeline open, one large Bookmark button (the last minute, with a note) and a glove-sized Pause /
  Resume capture. Paused keeps the radio connected, records nothing and closes the logging window, so the paused minutes are a
  gap, never zeros; the strip shows PAUSED. Recording, Reviewing history and Paused are named apart.
* **Repeater web follows the playhead:** while reviewing, My radio builds the web from the review range up to the selected
  minute; a picked node stays picked while you scrub.
* **One search:** the Tools search also finds your own records (nicknames, nodes, spots, routes, sessions, equipment profiles,
  workspaces, incident bookmarks), searched on the device only; a hit opens that exact record.
* **Learn:** Fleet health has an example, marked as made-up, of why one unplugged receiver looks like three broken repeaters.
  It is computed in memory and never enters your history.
* **Unit tested (CapturePauseTest, ConnectedToolsTest); UI compiled in CI only; not tried on a phone or radio.**
* Not in this PR (left for later): map comparison hatching of untested ground, Repeater Passport outage overlay, builder
  "pin a prior build", and the camera survey candidate view (needs the Field Survey Camera code).

## Unreleased: one scroll per page (branch one-scroll)

Page lengths were measured in CI on a phone-width canvas (real content height, not the cropped screenshots) and the longest
pages shortened, so a menu or tool page needs about one scroll to reach its end. Nothing was removed: secondary sections start
folded with a one-line summary, and open on a tap.

* **Folding panels:** the shared panel (`GearPanel`) takes an optional one-line summary; given one it starts folded with an arrow.
  Panels without it are unchanged.
* **Tools:** on a phone the groups (Survey, Talk, Compare, Plan, Diagnose) are an accordion, one open at a time, under Favourites
  and recent. Searching, and wide windows, show everything as before.
* **Network simulator:** Radio settings and How it works fold. **Solar and battery:** Battery and panel, Through the year,
  The shortest day and A run of cloudy days fold (the cloudy-days answer is in the summary line).
* **Diagnostics:** problems first; the checks that are fine sit behind one line; the report folds. **Active preview:** Settings
  to try, Where and Decisions in order fold. **Offline maps:** once something is saved, the new-area form folds, as do the route
  check and How it works (which now also holds the map-source note).
* **Compare (live):** the running-score chart and the packet split are behind toggles. **Site finder:** link check, above ideal and
  route planning sit behind one toggle under the results.
* **Second pass:** Solar's board/role inputs fold to a summary line; the Network simulator's "If one goes down" folds (the count is
  in the summary), its map is shorter on a phone and it lists three best links, not five; the Site finder's scan settings fold to
  one line once there are results; Observer's missed-packet list folds.
* **Also fixed (found while checking):** Solar's "Panel / Battery … or more" and "Sending … % of the time" readouts were cut off
  mid-sentence on a phone; they now read "Panel, at least 1.1 W", "Battery, at least 1100 mAh" and "Time sending 0.6 %".
* Not changed on purpose: Link test (transmit controls and their safety text), the map, Monitor, Settings.
* Verification: **Compiled and rendered in CI only; not tried on a phone.** Lengths are re-measured after the change (see the
  PR notes).

## Unreleased: follow one bad minute (branch timeline-bad-minute, Astra 07 PR 1)

* **Review strip under the map:** time, receivers logging, GPS age and an explicit Live / Reviewing history switch. Drag it up
  (or tap Timeline) for the minute timeline; on a wide Windows window it docks beside the map. Back to live is always a tap;
  live logging keeps running while you review. The map camera, the selected square and the filters stay as they were.
* **One playhead:** the selected minute is drawn on the map (its track and receptions), and shown on Compare radios and the
  Repeater web with step buttons and a way back to the map. Arrow keys move one minute (Shift: ten), the chart can be swapped
  for a table with the same actions, and every control is a 48 dp target.
* **What should I check? / Show evidence:** plain English first (a receiver gap, every receiver dipped, or one struggled), then
  confidence, each receiver's source, last reception, observation window, sample counts and why it is left out, GPS age and
  clock events. A minute a receiver wasn't logging is hatched and never counted as zero; silence is never called a fault.
* **Bookmarks:** "Bookmark this minute" keeps the minute, the selected square, the filters and a note, pointing at the
  recording. Opened later it says which build saved it, and if the recording was deleted it keeps the note and says why.
* **Fleet health:** when one of your receivers stopped logging, the routers and repeaters only it hears are grouped under that
  one receiver incident as unknown, not down (WatchReview; Astra's seven-site case is a test).
* **Entry points:** History day "Follow a minute", a map square's "Follow these minutes on the timeline", or the strip.
* Core: `meshsurvey.core.review` (ReviewTimeline, PairReview from Astra's contract, WatchReview, IncidentBookmarks,
  ReviewLoader) and `SqlStore.minuteActivity` (aggregated in the database). **Unit tested (24 tests); UI compiled and rendered
  in CI only (screens review-*); not tried on a phone or with real radios.**

## Unreleased: audit 2026-12-20 fixes (branch audit-fixes-dec20)

* **Meshtastic private channel:** the "meshsurvey" channel for channel pings was written into the first slot with no entry
  from the radio. A slot whose entry was lost on the way (a dropped or undecodable frame) looked empty, so a channel in use
  there, and its key, could be replaced. A slot is now offered only when the radio listed all 8 slots; otherwise the Pings
  screen says how many it listed and asks to reconnect. **Unit tested (ProbeControllerTest); no radio needed to show it.**
* **Observer card:** "Last hour" counted the current and the whole previous clock hour (up to two hours). It now counts the
  last 60 minutes. **Unit tested (ObserverWatchTest).**
* **README:** "Network etiquette" now lists every write the app can make to a radio (settings editor, remote admin for
  Meshtastic and MeshCore, channels, chat) and the confirmation each needs; it no longer says remote admin is read and reboot
  only. **Docs only.**
* **tools/verify-core.sh** runs again without an Android SDK (shim gained `assertIs`, `assertContentEquals`, `BeforeTest`,
  `AfterTest`; tests may use internal code; desktop-only `DataDirLockTest` left out): 817 tests pass.

## Unreleased: big logs export and import without running out of memory (branch fix/streamed-bundles)

* **Full bundle (JSON):** export built the whole log in memory first (about 450 MB for 100 000 receptions, more than many
  phones give an app), and import read the whole file at once. Bundles are now version 3, written and read one row per line
  ("JSON lines"), a page of rows at a time from the database. Older bundles (version 1 and 2) still import. An older app
  cannot import a version 3 bundle, so update both devices before moving a log between them.
  **Unit tested (BundleStreamTest: 4 500 rows across pages, duplicate file, v2 import); not yet tried on a phone with a big log.**

## Unreleased: privacy zone edge (branch fix/privacy-zone-edge)

* **Community upload:** a square on the edge of a privacy zone was shared when any reception in it was outside the zone, and
  its shared centre could sit inside the zone. Resuming an interrupted upload then refused that same square, so an upload that
  started at home could never finish. Now a square is left out whole when any reception in it, or its shared centre, is
  inside a zone (one rule for preparing and resuming); "something looks wrong" reports use the same centre rule.
  **Unit tested (CommunityTest); no hardware needed.**

## Unreleased: MeshCore chat no longer shows repeated copies (branch mc-chat-echo)

* **MeshCore chat:** repeaters echo every channel message, and the radio logs each copy. Your own message coming back was
  shown as a new message from you (seen on hardware, 2026-12-15), and a message from someone else arriving along a second
  path showed twice. Now your echo marks your message "a neighbour repeated it", and later copies are dropped. Hop counts
  read from the radio's sync were the raw path byte (for example "70 hops" for 6 hops with 2-byte hashes); now decoded.
  **Test reproduces the hardware case and passes; not yet re-checked on the radio.**

## Unreleased: terrain downloads itself when a tool needs it (branch terrain-auto)

* **Terrain on demand:** prediction, site finder, link plan and check, route plan, network simulator and the other terrain
  tools now fetch a missing 1° tile from the public AWS terrain tiles the moment they need it (any land area, all of the USA
  included; about 11 MB to download, kept at 90 m, about 1.5 MB). A one-line note shows while it downloads; ocean tiles are
  remembered, and a tile that fails is not retried until the app restarts (the note says which and why). Settings → Map
  tiles has the switch; offline mode turns it off. The download and file-import buttons stay for preparing an area before
  going out of signal. **Tested offline (download once, ocean and failure not retried, switch off); app built by CI.**

## Unreleased: chat like the Meshtastic and MeshCore apps; slim phone top bar (branch chat-conversations, merged)

* **Chat:** a conversation list (channels, then direct messages, then "+ New direct message") and a full-screen
  conversation with a slim header, compact bubbles and a round send button; 5 to 6 messages fit on a phone. The radio is a
  small menu in the header; "All radios" keeps the one timeline. Wide windows show list and conversation side by side.
* **Phone top bar:** one slim row (mark, lamps for each radio, GPS, transmit and simulated, Stop, gear); tap the lamps for
  the full status, to switch radio or change transmit. Numbered kicker lines are hidden on phones.

## Unreleased: status, comparison safety and the Windows layout (GUI pass, branch gui-status-dual-windows)

* **Active/Passive status:** the map's Passive/Active panel and its STOP left Active pings out of "this app is sending", so
  during Active the map said Passive and hid STOP (the top bar's Stop did count them). Every status display now uses one rule,
  `StatusText.appSending` (tests, beacon restart, DM answers, Active pings), as Ultra Lite does. The map names what is
  sending when it is not this radio's Active pings; the Pings tab's Stop shows whenever anything is sending. On the map the
  slim top Stop now appears only for a live Dual run, since the mode bar has its own big STOP.
* **GPS indicators:** fresh (green, accuracy), fixed (blue, typed-in position), stale (amber, with its age and "not logged",
  using the logger's own age limit rather than a separate 10 s) and missing (grey; red when location permission is missing or
  location is off). The top-bar chip and the phone map's status dot both follow `StatusText.gps`.
* **Dual comparisons:** picking the radio already chosen does nothing (it is ticked in the menu); replacing a run that has
  counted packets (another radio, or New run) asks first; a counted run whose radio dropped out (with a third radio still
  connected) is kept as paused instead of silently restarting with the other radio. Empty runs restart as before.
  New `DualRunGuard` with tests.
* **Windows layout** (Android unchanged): a collapsible left sidebar replaces the bottom tab row (remembered; starts
  collapsed below 900 dp; tooltips when collapsed; Settings and the split view toggle live there). The packet table fills
  the window, dropping the least important columns as it narrows instead of scrolling sideways; rows can be selected, and the
  selected packet's fields show in a panel beside the table (a dialog in narrow windows), selectable and copyable. A compact
  strip of live statistics (logged, with position, encrypted, direct share, median SNR, packets per minute). Optional
  "Map + live" split view (map left, receptions right) when the window is wide enough. New `TableLayout` and `LiveStats`
  with tests; new render shots for the sidebar, panel, split view, narrow window and 1.3x text.
  **Implemented; compiled and rendered by CI (Linux, Android, Windows); core tests pass locally. Not tried on hardware:
  see "Needs hardware" in the pull request.**

## Unreleased: community server source in the repo (branch community-worker-source)

* **Community server:** the Cloudflare Worker behind the default community destination (`meshsurvey-community`) is now in
  the repository as `tools/community/worker.js`, copied unchanged from the deployed Worker on 2026-12-11. Nothing was changed
  or deployed on Cloudflare. docs/COMMUNITY.md and docs/OPUS_TRIAGE.md point to it. The D1 table definitions are not included.
  **No behaviour change; not deployed from this file. Syntax checked with Node.**

## Unreleased: mesh doctor relayed share counts only known hop counts (audit, branch audit-doctor-relayed)

* **Lab, mesh doctor:** the "Relayed share" line counted packets with no hop count (MeshCore direct routes, older Meshtastic
  firmware) as heard directly, so the share of relayed packets read too low. It now counts only packets that report a hop
  count, says how many had none, and says "unknown" when none did. New test in LabTest.
  **Implemented; the common core tests pass locally.**

## Unreleased: community numbers described as what they are (review item 9, branch review-9-terms)

* **Community squares, wording only:** `n` is now described as the effective reception count (after the per-contributor cap,
  not a raw packet count), `contributors` as contributed sessions (one person can upload several), and the SNR/RSSI medians as
  approximate weighted medians of the shared rows' own medians. Changed in docs/COMMUNITY.md, the sheet script's comments and
  the app's community model (`CommunityCell.sessions`). Field names on the wire are unchanged, so the app, the sheet and the
  community server still work together. Nothing on screen changes.
  **Implemented; no behaviour change; the sheet script test (node) and the common core tests pass locally.**

## Unreleased: comparisons only on matching radio settings (review item 4, branch review-4-settings)

* **Equipment comparisons, before/after and A/B experiments (Lab) and the "earlier measurements" health check** now match only
  receptions made on the same radio settings: same preset, same region and the same frequency (to 10 kHz). Before, a preset
  change only added a warning while the numbers were still compared, so a switch from MEDIUM_FAST to LONG_FAST could read as
  "reception is weaker than before" or as one antenna beating another. Receptions whose preset or frequency is not known (also
  from their own session) are left out, as in the two-receiver comparison since MET-02; the counts left out are shown as limits.
  Older sessions recorded before the radio reported its settings may therefore give "not enough data" where they gave a number.
* **Health, variable reception:** a fixed receiver's per-sender spread is now measured within one radio setting, so switching
  presets is no longer reported as unusually variable reception.
  **Implemented; 5 new core tests (4 failed on the old code) and all 416 common core tests pass locally; CI runs the rest.**

## Unreleased: heading-up map and satellite background (branch map-heading-satellite)

* **Heading up (map):** a new compass button on the phone map rail and a "Heading up" button on Windows turn the map so the way
  you are going points up. Turning it on also turns Follow on. While moving (at least 1.5 m/s, fixes at least 8 m apart and
  30 m accurate or better) the direction comes from the GPS track. When you stop, that direction is kept for 10 seconds, then
  the phone compass takes over (Android rotation sensor with magnetic declination, works flat or in a dash mount). Windows has no
  compass, so the map keeps the last travel direction. The button's needle shows where north is; tap it again for north up.
  Turning Follow off also turns heading up off. Your own dot gets a pointer showing the heading; node names stay upright.
* **Satellite background:** the map's background can be Streets (OpenStreetMap, as before), Satellite (USGS The National Map
  aerial photos, about 1 m detail across the lower 48 US states including California) or Satellite + roads (the same photos with
  USGS roads and names). Chosen in the phone Layers sheet or the Windows "Map:" menu, and remembered. Public-domain USGS service,
  no key. Photos go to zoom 16 and are enlarged past that. Dark theme does not dim the photos.
  **Implemented; heading logic has 14 new core tests that pass locally; UI and Android not compiled locally (no Android SDK
  here); CI builds and renders the screens, including two new heading-up shots.**

## Unreleased: receiver clock offset in pair comparisons (branch pair-clock-skew)

* **Pair comparisons with clocks that disagree** (remediation item 3): a packet only one receiver heard is now checked against
  the other receiver's logging time, settings and track after correcting for the clock offset measured from the packets both
  heard. Before, a phone clock a minute off put reference-only packets on the wrong part of the drive (about 800 m at 50 km/h)
  and could count a packet as missed while the other receiver had already stopped logging. When no packet was heard by both, the
  offset is unknown and the clocks are taken as agreeing, as before.
  **Implemented; core tests pass locally (397, commonTest); two new regression tests failed on the old code.**
## Unreleased: remaining GUI review fixes (branch gui-remaining-fixes)

* **Map text:** the small text on the map, legend and map sheets is 12 sp instead of 10–11 sp (the GPS accuracy in the status
  pill is 11 sp so it still fits on one line).
* **Map rail and scale bar (phones):** the right-hand icon rail now starts just under the top bar, measured, so it no longer sits
  on the status line when that opens, and it stops above the bottom panel (scrolling if the screen is short, as in landscape).
  The scale bar sits above the bottom panel instead of behind it on 360 dp phones.
* **Dark theme map:** street tiles are dimmed so they do not glare at night; survey colours on top keep full strength.
* **Number fields** (seconds, minutes, PINs, codes, antenna height, feedline length, position accuracy) open the number pad.
  Latitude, longitude and antenna gain keep the full keyboard because some phone number pads have no minus key.
* **Dual:** A and B names and the verdict use deeper blue and pink in the light theme so they pass 4.5:1 contrast (GUI-12);
  the dark theme is unchanged.
* **Windows:** the window cannot be shrunk below 640 × 520, and Settings opens wider (520–680 dp) and taller.
* **Settings buttons** draw a gear icon instead of the ⚙ character, which some fonts show as an empty box or a colour emoji.
  **Implemented; not compiled locally (no Android SDK here); CI builds and renders the screens.**

## Unreleased: GUI sizing fixes (branch gui-top-three-fixes)

* **Map STOP:** while this app is sending, STOP now gets its own full-width red row above the map panel (56 dp tall). It used to
  sit last in the panel row, where it was squeezed to a sliver on 360 dp phones or with large system text. Hold never locks it.
* **Map markers:** points, cells, nodes, repeaters, probe lines, labels and your own position are now sized in dp instead of
  raw pixels, so they keep the same size on every screen (on a typical phone they were about a third of the intended size).
  Your own position is a slightly bigger blue dot with a white ring.
* **Top bar on phones:** the radio chips and the RX-only/TX chip get a 48 dp tap area (the chips look the same), and the top bar
  Stop is 40 dp tall instead of 30 dp. The desktop bar is unchanged.
  **Implemented; not compiled locally (no Android SDK here); CI builds and renders the screens.**

## Unreleased: Android updates install through a PackageInstaller session (branch android-installer-session)

* **In-app update on Android:** the verified APK now goes through a PackageInstaller session instead of being handed to the
  installer screen (ACTION_VIEW). On a Samsung S20 FE the old way sat at "Installing…" with no progress and needed several
  tries. Android 12+ may install an app's own update without a confirm screen; when it wants one, its screen opens. A refusal
  (another signing key, no storage, cancelled) is now shown in Settings in words. The bar fills to 90 % while downloading and
  the last 10 % while handing the file over. The FileProvider for updates is gone.
  **Built by CI; the wording of each installer result is tested offline. Not yet tried on a phone (needs the next alpha
  installed the old way once, then the one after to test the new path).**

## Unreleased: phone map declutter (branch map-declutter)

* **Phone map** (design: docs/superpowers/specs/2026-12-10-map-declutter-design.md): one top row of round icons (Layers,
  Filters with a count, Settings) with the prediction as a chip carrying its own summary (tap: details and "Change…") and a
  status dot (activity colour, GPS accuracy, red ring while this app may transmit; tap: the full status line). Right rail:
  centre (tap again within 3 s or long press: Follow), Hold, Fit, Legend; zoom by pinch (desktop keeps +/−). Bottom: one panel
  with a protocol button that cycles MC+MT → MC → MT and Passive | Ping | Active (+ STOP). Long press on an icon shows its name.
* **Hold** now locks the bottom panel too (STOP stays usable), so a bump cannot send a ping. Panel messages fade after 10 s;
  the "last ping" line goes after 2 min.
  **Built by CI (#228) and checked in the CI phone and desktop screenshots; not tried on a phone yet.**

## Unreleased: fixes from the 2026-12-10 audit (branch audit-fixes)

* **Community privacy:** your own MeshCore radios are now shown as `own_radio` in uploads, as COMMUNITY.md promised (own ids were
  only built in the Meshtastic form, so a MeshCore radio of yours heard by another could be named); a frozen part naming one
  blocks Resume too.
* **Transmit safety (RF-01):** MeshCore pings, discovery and traces sent over USB, TCP or the Windows Bluetooth helper now carry
  their permit to the writer, so STOP or RX-only drops one that is still queued (protocol 3 helpers cancel it inside the helper).
  Only Android Bluetooth did this before.
* **Uploads:** an upload interrupted mid-way (app closed after a part was accepted) stays withdrawable after its session is
  deleted; it is shown as partly uploaded or failed.
* **Delete all** is refused while a session or an A/B test is recording (it said deleted while the logger kept writing under
  session ids that no screen could reach). Heard node names are written again when the radio replays them after Delete all.
* **Bundles** keep the squares test pings were sent from (the "ping heard from here" layer) on the importing device.
* **Export/import** of a log too big for the phone's memory now says so instead of closing the app (a streaming export is
  still to do).
* Upload status no longer reads every session once per upload record.
  **Compiled offline; all 395 common tests passed offline against real SQLite (Python bridge); each new test fails when its
  fix is undone. The Windows helper's MeshCore path has no automated test (the fake helper speaks Meshtastic only). Desktop and
  Android by CI. Hardware: not tested.**

## Unreleased: iOS moved out of scope (branch ios-shed)

* **Decision:** iOS is not a target of this repository; a later port would be a new repository built from the common code. The
  unmerged `experimental/ios-port` branch stays as reference. Docs say so (ARCHITECTURE, COMPATIBILITY, PROJECT_STATUS).
* **Lean:** the `Store` interface (one implementation) is gone; `SqlStore` is the type everywhere and carries the default
  arguments. No behaviour change. **Compiled offline (core and all common tests); the rest by CI. Hardware: not applicable.**

## Unreleased: Sonnet batch, queued items from the 2026-12-09 audit (branch sonnet-batch)

* **Terrain:** two tiles for the same degree square are refused with a message instead of the later one silently replacing the
  first; a point exactly on a tile corner (whole-degree latitude and longitude) now finds the diagonal neighbour tile when only
  that one is stored (found by a new south/west edge test). A GeoTIFF's name is not compared with its content: its own geodata
  decides the tile, and the "Saved N38W122" line shows it; an HGT file carries no location, so its name is all there is.
* **Prediction dialog:** a typed number that is NaN or infinite is now "no number" (the field turns red and the dialog says
  "Fill in every number"); before, the values were refused later by the parameter check. The input rules moved out of the
  composable into `PredictInput.kt` and have tests.
* **Tests:** terrain edge cases (south/west rounding and corners, HGT files of the wrong length, flat and ramp ground at other
  downsample sizes), `Sha256Test` (every length 0..300 and HMAC key sizes against the JDK), `PredictInputTest`.
* **Lean:** one SHA-256 (`util.Sha256`, was two copies) and one hex helper (`util.toHex`, was four copies). Android unit tests
  now compile the production `JdbcSqlDriver` (moved to `core/src/jdbcShared`) instead of a stale copy that lacked the write
  lock and the read-only connection.
  **Compiled offline (core and the dialog's input rules, tests passed); the Gradle change for the Android unit tests is checked
  by CI only. Hardware: not applicable.**

## Unreleased: Opus batch from the 2026-12-09 audit (branch opus-batch)

* **Deletion:** Delete session also removes that session's test pings, reference receptions, test sessions and logging windows;
  Delete all also clears probes, heard nodes and names, predictions, the community map cache and finished preset changes (a
  preset change whose restore is unconfirmed is kept). Upload records keep only what a withdrawal needs (the uploaded squares
  are dropped); deleted sessions that are still on the server get a Withdraw button under Community upload status.
* **Uploads:** rows are sent ordered by square, not in travel order; every radio that recorded a session here, and the
  registered test devices, are shown as "own_radio" even when not connected (a frozen part naming one blocks Resume).
* **Link watch:** a single radio is now watched for silent stalls too (it was two or more), so a stalled link is not logged as
  "heard nothing here".
* **Prediction:** the grid cap applies to the wider (east-west) side; worker buffers are kept under 100 MB together; Cancel is
  checked every 4 radials; unsupported tile sizes and damaged TIFFs are refused in words; the result message reports refused
  points and warns when over 20 % of the area had no terrain. Android terrain import refuses files over 120 MB.
* **Community HTTP:** relative redirects resolved; https→http and body re-send to another host refused.
* **Release job:** published with the GitHub CLI instead of a third-party action (runs only on a tag; not exercised yet).
* **README:** network etiquette rewritten from the code, including the active probes (no airtime budget, exact MeshCore position
  when sharing coordinates; kept by user decision).
* **Responsiveness on big logs (desktop):** reads from a thread outside a transaction (map reload, History) use a second,
  read-only SQLite connection, so they no longer hold up the radio loop's writes. Measured on a 300,000-reception copy of the
  table: the map's reads take ≈200 ms (newest 50,001 rows) + ≈80 ms (heard groups) every 3 s while data changes; before, the
  writer waited for all of it. Android's driver already reads in parallel (WAL connection pool).
* **Connect on a big mesh:** the node database the radio replays on every connect is no longer written row by row; unchanged
  nodes are skipped and changed ones are written together once a second (one commit instead of one per node).
* **Tests:** the `ui` module has its first tests (desktopTest, run in CI): the terrain store (damaged zip, in-place replace,
  the S3-only 403 rule, relative redirect) and community HTTP redirects. Predictor: merging worker buffers keeps the sample
  nearest each cell centre in any order (mutation-checked); the ITM fixture must contain refused cases. Desktop driver: a
  background read does not wait for an open transaction and sees only committed rows.
* Verification: core compiled offline; CoveragePredictorTest 10, TerrainTest 9, ItmTest 3 pass offline; new CommunityTest
  ordering test passes offline and failed with the sort removed. SQLite tests (deletion, masking, link watch) run in CI only.

## Unreleased: fixes from the 0.1.211 review and a repo audit, 2026-12-09

Source: a multi-agent review of the on-device prediction work and a whole-repo audit; each finding below was re-read in the code
first. Held back for an Opus run (they touch transmit, privacy or the engine): `docs/OPUS_TRIAGE.md`, section "Review and audit of 2026-12-09".

* **Predict on this device:** Cancel during a terrain download or import no longer leaves the dialog stuck (it always releases,
  keeps finished tiles, says "Cancelled"); an unexpected error during download/import is shown instead of ending the job.
  The transmitter shown in the list when Predict is pressed is the one the result is stored and linked under, even if the list is
  changed while it runs.
* **Terrain store:** a damaged or truncated zip, or an oversized entry, is reported per file instead of throwing (tiles stored from
  earlier entries are kept). A 403 now counts as "no land data" only when it comes from S3 itself (x-amz header); a proxy, captive
  portal or firewall 403 is reported as an error and no longer marks the tile as ocean for good. Relative redirects work;
  https→http redirects are refused. Saving replaces a tile in one step, removes its `.part` file when writing fails, and failing
  to update `no-data.txt` no longer turns a stored tile into a failure. Offline: unreachable network and timeout messages are
  plain words.
* **Inputs:** NaN, infinity and out-of-range values (longitude, power, gains, cable loss, lowest band, clutter, ground constants)
  are refused; the band list is capped at 256 levels (typing -Infinity as the lowest band used to loop without end).
* **Map scale bar:** the imperial label shows the bar's real length (1 km reads 3300 ft; it read "2000 ft").
* **Community upload:** a session imported from another device is no longer offered for upload (it would have gone out under
  this device's submitter id and privacy zones). The existing test that expected such an upload to be "recognised by the sheet"
  now expects "Not uploaded".
* **Engine tick:** one failing radio no longer ends the 1 Hz tick for every radio (`Station.tick` isolates each receiver and
  counts failures in `tickErrors` / `lastTickError`; the UI loop has a last backstop).
* Docs: grid cap is north-south only; Bay Area kept size ≈6 MB; both areas confirm; thread counts.
* Verification: **Compiled and tested offline** (core harness): MapViewMathTest 7, CoveragePredictorTest 9 incl. the new
  input and level-cap tests, each mutation-checked; a throwaway offline check of the terrain store (damaged zips, the 403 rule,
  relative redirect, in-place replace). **Not run here:** the dialog and tick changes (compiled by CI only), CommunityTest and
  any desktopTest (CI), anything on a phone or PC.

## Unreleased: Predict on this device (terrain + ITM), 2026-12-09

* Map → Predictions → **Predict on this device**: coverage for a transmitter (your GPS position, the map centre or a known node)
  from terrain kept on the device, with the Site Planner's model (NTIA ITM / Longley-Rice) and defaults. Settings: antenna
  height, power, gains, frequency, radius (to 100 km), receiver height, cable loss, clutter, climate, lowest band. Progress and
  Cancel. The result is a normal prediction (bands, comparison, export) and is linked to the node when one was chosen.
* Terrain: download on request (AWS terrain tiles; Bay Area and California one-tap with a size estimate) or import USGS
  GeoTIFF / .hgt / .hgt.gz / .zip; kept at 90 m, 1–1.5 MB per tile; list and delete.
* Engine in core (`meshsurvey.core.predict`): ITM port matches NTIA's reference to 5e-11 dB on 6,103 real profiles; whole maps
  within 1 dB on average of the Site Planner's own engine on the same Bay Area terrain (details: `docs/TERRAIN_PREDICTION.md`).
  **Simulator tested** (ItmTest, TerrainTest, CoveragePredictorTest; each mutation-checked). App part **Compiled** (CI #209) and
  rendered by the screens job; not yet run on a phone (HV-99, HV-100).

## Unreleased: Open Site Planner button, terrain prediction plan, 2026-12-09

* Map → Predictions: **Open Site Planner** opens site.meshtastic.org in the browser; import its GeoJSON export as before.
  **Compiled** only after CI; not hardware relevant.
* New `docs/TERRAIN_PREDICTION_PLAN.md` (since replaced by `docs/TERRAIN_PREDICTION.md`): plan for an on-device prediction.

## Unreleased: map Follow, Hold, Fit and scale bar, 2026-12-09

* Map buttons (top right), taken from what MeshMapper's map offers:
  * **Follow**: keeps your position in the middle at the current zoom (MeshMapper's "Follow My Location"). Dragging the map by hand
    turns it off; the button reads "Following" while on.
  * **Hold**: locks the view so a bump or stray touch cannot pan or zoom it (taps on squares still open them). Reads "Held" while on.
  * **Fit**: frames every logged reception, track point, probe, test and your position in one view.
  * A **scale bar** (metric and imperial) above the attribution.
* The frame and scale maths is `MapViewMath` in core, with 6 tests (**Simulator tested**; mutation-checked). The buttons and bar
  are **Compiled** only after CI; not yet seen on a screen or on hardware (HV-98).
* Not taken: base-map styles (dark, satellite), coverage modes, line-of-sight and 3D tools, URL sharing. Those are larger.

## Unreleased: connect list puts usable radios first, 2026-12-09

* Connect a radio: **Ready to connect** (seen in this Bluetooth search, USB radio plugged in, serial port present) comes first,
  then **Connected**, then **Other options** (paired radios not seen now, network node, simulated). Nothing is hidden. A paired
  Android radio that was not seen says so. If nothing is ready, the list says what to check.

## Unreleased: Settings button everywhere, 2026-12-09

* **⚙ Settings** is now a real button on the top bar of every tab on phones too (it was only in the Radios header there), and the
  Map, which has no top bar, has its own **⚙ Settings** button next to Legend.

## Unreleased: TX marks and MeshCore / Meshtastic split on the map, 2026-12-09

* Square fill stays what you **received** (best SNR/RSSI). New corner marks show what your **sends** got there, one corner each so
  all can show at once: cyan top-left = heard back two-way (probe answered, test reached B), orange top-right = sent but ACK failed
  (Meshtastic test with no ACK, channel ping nobody repeated), purple bottom-right = failed (no echo/answer, not received, refused).
  They count every probe in the time range, with or without the Probes layer.
* **Both · MeshCore · Meshtastic** switch above the map's mode bar. With Both, a square holding data from both protocols is split
  diagonally: MeshCore top-left half, Meshtastic bottom-right half, each coloured by its own signal.
* Square details list the send counts. Tests: CoverageTxTest (2).

## Unreleased: obvious ping results on the map, 2026-12-09

* Tap the result card on the Map (or any row in Tools → Pings) for the full list: every repeater that answered, strongest first,
  by name where the key prefix matches one known repeater ("possibly A or B" when it is shared), with SNR, RSSI, their SNR of us
  and hops.
* Tapping a map square (with the Probes layer on) lists the probes sent there and its three strongest repeaters by name.
* Owner hardware note: a MeshCore Active ping got a repeater echo on the phone (alpha 0.1.191).

* The Map tab shows the newest probe as a large colour-coded card: blue **LISTENING n s** while it waits, then green **✓ HEARD**
  (repeaters and SNR), orange **✗ NOT HEARD** or red **✗ FAILED**, with "n s ago" so back-to-back results are told apart even in a
  square that is already green. It stays large for 20 s after the result, then shrinks to one line.
* Windows test fixes from the owner's PC run (Store python stub; lock release timing); bench explains a silent USB radio.

## Unreleased: Active mode and #wardriving on connect (MeshMapper flow), 2026-12-09

* **"Hybrid" is now "Active"** and works like MeshMapper's Hybrid: each interval sends one probe, a MeshCore TX ping and a discovery
  alternating (Meshtastic: channel ping; traceroute every other interval when a target is set; never faster than 30 s).
* **Liberal** (default: every 15 s, also while stopped, no square skipped) and **Conservative** (30 s, after moving 25 m, squares heard
  in 24 h deferred) presets; interval 15/30/60 s, minimum distance none/25/50/100 m and skipping can each be changed (Custom).
* Stops after 2 h, after 30 min without leaving a 150 m circle, after 1000 probes, on Stop / RX-only.
* **#wardriving is added automatically** when a MeshCore radio connects (first empty slot only, kept on the radio; an existing one is
  reused; not while RX-only or experimental transmit is off; switch in Pings).
* **Map tab mode bar:** Passive / Send ping / Active / STOP now use the radio's own probes (one radio is enough), with a status line
  ("Next ping 12 s", "Listening 5 s", "Deferred…", "Skipped…", last result). The older target-device adaptive pings stay in the Test tab.
* Tests: ProbeControllerTest 17 (Active, presets, idle stop, auto channel), each checked against a deliberately broken build.
  **Unverified on hardware.**

## Unreleased: MeshMapper parity for Hybrid and echoes; hardware test script, 2026-12-08

* **Skip squares already heard** (Pings → Hybrid, on by default): Hybrid sends nothing in a 300 m square where a ping or
  discovery of the same protocol was heard in the last 24 h (from this device's own results; MeshMapper uses its online
  coverage). Manual pings are never skipped. With no stored result the ping goes out as before.
* **CARpeater filter** (MeshCore, Pings): pick your own vehicle repeater from the known repeaters. An echo only through it is
  ignored; a longer path credits the repeater before it, without SNR/RSSI; its discovery answers are ignored.
* **Ignore very strong signals** (MeshCore, on by default): echoes and discovery answers at −30 dBm or stronger are dropped,
  as MeshMapper does (skipped for an echo whose CARpeater hop was removed).
* Already in place and checked: firmware 1.14+ multi-byte path hashes are read from the path-length byte; the map links an
  answer to a known repeater only when exactly one repeater matches the prefix. Not added: setting the radio's own TX path-hash
  size (a radio setting; left to the MeshCore app).
* **`docs/HARDWARE_TEST_SCRIPT.md`**: the order, safety notes and pass criteria for the hardware session (HV-83 to HV-97).
* Tests: ProbeControllerTest +4 (14), each checked against a deliberately broken build. **Unverified on hardware.**

## Unreleased: Wrap-up batch (exports, Stop, screen-on, sessions, CI), 2026-12-08

* **Exports include probes:** Settings → Data → Export has **Probes (CSV)** (one row per probe: kind, outcome, position, number heard,
  best SNR, who answered with SNR/RSSI/hops), and the **GeoJSON** map file carries probes with a position as `kind: "probe"` features.
  Probes are not in the full JSON bundle and are never uploaded.
* **Stop:** the top-bar Stop now also appears while **Hybrid** is running (it did not before; the Stop itself already ended Hybrid);
  the Pings screen shows a large full-width **Stop sending** button while Hybrid runs.
* **Keep the screen on** (Android; Settings → Appearance, off by default): holds the screen on while MeshSurvey is in front, for drives
  with the phone on a mount.
* **History → Sessions:** list every session with confirm-to-delete (same list as Settings → Data → Sessions; deleting also removes the
  session's probes; a running session cannot be deleted).
* **CI:** actions moved to Node 24 versions: upload-artifact v7, download-artifact v8, setup-gradle v6, action-gh-release v3.
* Tests: ProbeExportTest (3). UI parts compile in CI only; **not tried on a device**.

## Unreleased: Active probes — MeshCore TX ping / discovery / trace, Meshtastic traceroute and channel ping, 2026-12-08

* **Tools → Pings** (desktop: Pings tab), for the radio selected in the top bar. Nothing transmits until a button is pressed.
* **MeshCore, modelled on MeshMapper:** TX ping on `#wardriving` (added to an empty channel slot after you confirm; text is an
  anonymous random tag, coordinates optional and off by default), echo matching by decrypting repeaters' copies (1-hop credited
  to that repeater, multi-hop to the last one, best SNR kept); zero-hop **discovery** (repeaters and room servers answer with
  SNR both ways); zero-hop **trace** through one repeater.
* **Meshtastic:** **channel ping** on the app's own private channel `meshsurvey` (random key, added to a free slot after you
  confirm), reporting whether a neighbour repeated it (implicit ACK; the firmware does not say which neighbour); **traceroute**
  to a node picked from the list, with route and SNR both ways.
* **Hybrid:** a ping per new 300 m square (≥ 30 s apart), then a MeshCore discovery or a Meshtastic traceroute (if a target is
  set). Ends after 2 h, 30 min without a new square, 1000 probes, Stop or RX-only.
* **Map:** new "Probes" layer, coloured by outcome, with dashed lines to answering nodes whose position is known.
* **Safety:** each kind of frame is whitelisted in `RadioClient`; every send carries a transmit permit (RX-only/Stop drop queued
  sends); 5 s between probes, 30 s between traceroutes. Results stored locally (schema v13 `probe` table, deleted with the session).
* Tests: ProbeProtocolTest (14), ProbeControllerTest (10). **Unverified on hardware.** Design: `docs/superpowers/specs/2026-12-08-active-probes-design.md`.

## Unreleased: MeshCore over Bluetooth on Android, 2026-12-08

* Android's Bluetooth link was Meshtastic-only: a paired MeshCore radio was listed but failed with "Not a Meshtastic device".
  `BleLink` now picks the protocol from the services the radio offers. MeshCore companion radios use the Nordic UART service
  (write RX, notify TX, one companion frame per write/notification, no serial framing). Listen-only as on Windows: only the
  core's allowlisted local requests are sent (`RadioClient.sendMc`).
* MeshCore radios require pairing: the link reports Connected only after notifications are enabled, retrying every 3 s (up to
  15 tries) while Android's PIN dialog is open. The scan now also finds MeshCore radios and labels them.
* **Unverified:** compiled in CI only; not yet tried with a MeshCore radio on a phone.

## Unreleased: In-app updates (Alpha and Beta channels), 2026-12-08

* **Settings → Updates** (Android release builds and the installed Windows app): choose **Beta** (default) or **Alpha**, tap
  **Check for updates**, then **Download and install**. Nothing is contacted until you tap; offline mode disables it.
* The download is checked against the build's `update.json` (HTTPS only, size and SHA-256) and handed to the system installer:
  Android asks you to confirm (and once, to allow installs from MeshSurvey); Windows runs the MSI and MeshSurvey closes.
* CI: every green push to `main` replaces the rolling `alpha` pre-release; a tag `vX.Y.0` publishes a beta release. Both carry
  `update.json`. Alpha versions now follow the latest beta (`<X.Y>.<run>`, `0.1.<run>` before the first beta) so Windows always
  upgrades; tags that are not `vX.Y.0` fail. Releases no longer pick up the debug APK.
* Tests: `UpdatesTest` (14), `UpdateFilesTest` (4), run offline against real code. App, Android and Windows parts are
  **unverified** until CI and a device run. See `docs/UPDATES.md`.

## Unreleased: Android release signing with a private key, 2026-12-08

* Release APKs are signed with a private key supplied only through GitHub Actions secrets
  (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`). Debug APKs keep the
  public test key. Forks and pull requests have no secrets and fall back to the test key with a warning.
* Tagged `v*` builds set `REQUIRE_RELEASE_KEY=true`: the build fails instead of signing with the public test key.
* CI prints which key signed each APK (certificate SHA-256) and fails if a configured private key did not sign the release APK.
* **One-time effect:** the first build signed with the new key cannot update an APK signed with the old test key.
  Export data, uninstall once, install the new build. See `docs/SIGNING.md`.
* **Unverified** until the CI run for this change finishes: nothing here was compiled or run locally. Windows is not code-signed.

## Unreleased: Android UI polish, direction A "Survey", 2026-12-07 (merged 2026-12-08)

Presentation and navigation only: engine, database, protocols, permissions, RX-only and transmit gates and community defaults unchanged.
* **Phone bar** (Android only, `UiVariant.ANDROID`; a narrow Windows window keeps the desktop tabs): Map, Live, History, Radios, Tools.
  Tools opens Compare radios, Link test and Lab; a child screen highlights Tools. Internal tab requests and shortcuts still name
  the old routes. **Back:** sheets and dialogs close first; a child screen returns to where it was opened; another tab returns to
  the Map; Back on the Map leaves the app. Settings moves to the Radios header.
* **Tokens:** 16 dp gutters, 48 dp touch targets, one typography scale (14–16 sp rows).
* **Map (phone):** Layers, Filters and Prediction buttons over the map replace the scrolling strip; Layers and Filters open a
  scrollable sheet inside the map (max 70 %) built from the same `MapFilter` state and handlers as the desktop strip. Status pill:
  listening / sending / connection lost (`StatusText`, tested) and GPS accuracy, stale, waiting, no permission, location off or
  off. 48 dp zoom and recenter; attribution clear of overlays. The Stop strip above the map stays reachable with a sheet open.
* **Live (phone):** one packet per row (name; RSSI and signed SNR; type, time, hops, receiving radio, hardware); tap for a details
  sheet with every stored field. Packets / Events and receiving-radio chips; on short screens the status card folds behind Status.
  Desktop keeps the table.
* **Compare radios:** with fewer than two radios, a card and a Connect another radio button (opens Radios with the connect dialog);
  on phones the pair and prerequisites lead, then the result and match quality, then the per-radio panels. Rules, verdicts,
  exclusions, exports and Stop unchanged.
* **Settings:** grouped (General; Radios and position; Logging; Map and sharing; Data and app) with summaries; full-screen page on
  phones, dialog on desktop.
* **Robustness:** per-radio state reads in the top bar, nav bar, `activeReceivers`, map mode bar, Monitor and Compare are keyed
  (unkeyed and conditional reads in loops are the class of the 0.1.136 crash).
* **Verification:** core suite including `StatusTextTest` (3) offline; CI run 47944122420 (#153) green on `eb0968e` (core, screens,
  Android debug and release APKs, Windows MSI with installed self-test and real launches). Renders reviewed at 360 and 412 dp
  portrait, short landscape, light and dark, 1.3× text, desktop and a narrow desktop window. Not run on an Android device.

## Unreleased: RSSI of 0 dBm no longer recorded as unknown, 2026-12-02

* A Meshtastic packet received at exactly 0 dBm (two radios side by side) has no RSSI field on the wire (protobuf omits zeros);
  MeshSurvey recorded it as "RSSI unknown". Like SNR already, an absent RSSI with SNR present is now read as 0 dBm
  (`MeshProto.decodePacket`; test `ProtocolTest.snrZeroVsUnknown`). Found in the 2026-12-02 A/B test: 24 of 7,971 receptions.

## Unreleased: Dual page per protocol pair, and a prominent Stop, 2026-12-02

* **Dual page with four radios.** One comparison section per protocol (Meshtastic A vs B, MeshCore A vs B), each with its own run,
  score, A/B pickers and New run. Only radios of the same protocol are paired, since packets cannot match across protocols
  (`DualPairing.sections`, core). A radio without a partner is named. A radio of one pair connecting, dropping out or
  coming back never restarts the other pair's run. Two radios of one protocol: one section, as before. Change: two radios of
  *different* protocols are no longer compared with each other (they could never match a packet).
* **Stop.** A large red Stop at the top of each pair section ends that pair's run and freezes its result (score, chart, export
  end at the stop time; New run starts again), and stops that pair's two radios' transmit tests like STOP NOW
  (`Station.stopPair`). A compact red **Stop** in the top bar, first in the status chip row (so on narrow screens it leads the
  wrapped chip row), appears on every tab only while a Dual run is live or the app is sending, and stops all Dual runs and all
  of this app's transmissions on every radio. On the Map tab, where the top bar is hidden, it shows as a thin strip above the
  map. It replaces the small STOP chip that was there. STOP NOW on the Test tab is unchanged.
* **Tests:** `DualPairingTest` (2, 3 and 4 radios, mixed protocols, a radio dropping out mid-run keeps the other pair),
  `TransmitSafetyTest.dualStopForOnePairStopsThatPairsTestsButNotTheOtherPairs` (fake transports). CI only.

## Unreleased: message for a silent Bluetooth MeshCore radio, 2026-12-01

* **MeshCore over Bluetooth that connects but never answers.** After three unanswered settings requests on a Bluetooth link, with
  no MeshCore frame at all from the radio, the failure now names a possible cause: some ESP32 MeshCore firmware stops answering
  after reconnecting to a device it is already paired with (MeshCore issue #2963; fixed upstream by PR #3005 by Alexander Hoffer).
  It suggests updating the radio's firmware or removing the pairing and connecting again. It names no firmware version. A radio
  that sent anything keeps the general message, and USB is unchanged (`RadioClient.MESHCORE_SILENT_ON_BLE`). Seen on a Heltec V3
  with 1.15.0 (silent on every bonded reconnect); after the owner updated it to 1.18.0, bonded reconnects answered. Tests:
  `MeshCoreTest.silentBluetoothMeshCoreRadioSuggestsTheEsp32ReconnectIssueAsAPossibleCause`,
  `bluetoothMeshCoreRadioThatAnsweredSomethingKeepsTheGeneralMessage` (CI only).

## Unreleased: Windows MeshCore Bluetooth, attempt 1, 2026-12-01

* **Windows helper, MeshCore path only** (`meshsurvey-ble.cpp`). After the shared steps (device, session, Meshtastic service check),
  a MeshCore radio now: logs each step with elapsed time (`log meshcore: ...` in the Monitor); waits up to 10 s for the GATT session
  to report Active before its own service request (and continues, logged, if it does not, as Bleak notes activation can need a
  request); reads the Nordic UART characteristics with one `GetCharacteristicsAsync` call (cached, then uncached only if that finds
  nothing or does not finish) instead of two uncached per-UUID lookups. The Meshtastic path is unchanged. Reason: on a RAK4631
  (`companion_radio_ble`, v1.18.0) the per-UUID uncached lookup timed out after 15 s every time, while meshcore_py 2.3.22 / Bleak 3.1.0
  (which reads all characteristics in one call, default cache mode) connected and got APP_START, DEVICE_QUERY and battery replies in
  1.6 s. **Compiled** in CI only; **Unverified** on hardware until the installer is tested.

## Unreleased: USB warning for Bluetooth-only MeshCore firmware, 2026-12-01

* **USB probe message.** When a USB radio answers neither the MeshCore identity request nor three Meshtastic config requests, the
  failure now says it may be a MeshCore radio running Bluetooth-only companion firmware (a `companion_radio_ble` build has no USB
  companion interface) and suggests Bluetooth (`RadioClient.NO_REPLY_ON_USB`). Nothing else changed: same requests, same timing.
  Prompted by the RAK4631 bench (COM5): its firmware is `RAK_4631_companion_radio_ble`, confirmed by the owner, and it never
  answered over USB. **Implemented**, test `MeshCoreTest.silentUsbRadioIsReportedAsPossiblyBluetoothOnlyMeshCoreFirmware`
  (compiled and run in CI only; no local JDK). The MM-02 probe-timing change is dropped for now: the silent USB radio is explained
  by its firmware, not by probe timing.

## Unreleased: Community batch 2 (ultrareview findings 1–4), 2026-12-01

* **Withdraw for partial and failed uploads (finding 2, COM-07 partial half).** Withdraw is offered for Uploaded, Partially uploaded
  and Failed sessions whenever the record holds its session key, its private token and an address for the destination it was made
  for (`Contributions.canWithdraw`), including when the current privacy settings block Resume. Zero local acknowledgements do not
  prove the server holds nothing, so a failed attempt counts. Withdrawal goes to the record's own destination (`endpointFor`). If it
  fails or is refused, status, receipt, token and frozen parts stay as they were and the error is shown; it can be tried again.
* **Resume check without false refusals (finding 1).** The check on frozen parts no longer compares them with a freshly built summary,
  whose own-radio names (connected radios) and local days (time zone) can legitimately differ. It now checks what privacy and sharing
  choices decide: a square holding any reception now inside a privacy zone, or no longer built from the session, blocks; a
  quality-flagged square blocks while flagged squares are not shared; an equipment detail blocks when its category is no longer
  shared (a changed value of a still-shared category does not). Eligible retries resend the original parts byte for byte.
* **No unsafe restart (finding 3).** A blocked resume never prepares a new upload, even with zero local acknowledgements: a reply can be
  lost after the server accepted a part, and the server contract (`tools/community/Code.gs`) recognises parts by batch id only,
  keeps the first accepted part's withdrawal hash and has no status query, so the app cannot establish that nothing was accepted, and
  a changed part under the same batch id would be answered "already accepted" and dropped. The message says so and points to
  Withdraw; restoring the earlier setting lets Resume continue. A record left Uploading by an interrupted attempt is shown as
  Failed/Partial when blocked, so it can be withdrawn.
* **Wording (finding 4).** A failed manual upload no longer says "will resume without duplicating"; it says to press Resume.
* **Tests:** `CommunityTest` 24 → 32, against a fake server with the script's rules (batch-id dedupe, delete hash from the first accepted
  part, token-checked withdrawal, "unknown session", no re-adding after withdrawal) plus replies lost after acceptance. New: a partial
  upload blocked by a new zone is withdrawn from the server; a failed withdrawal keeps receipt and token and can be retried;
  withdrawal goes to the record's destination and needs its token; unplugging a radio or changing time zone does not block a resume
  and the remaining parts go byte for byte; a newly excluded square (also one only partly covered by a zone) still blocks; a changed
  equipment value does not block but a stopped category does; a lost reply is resumed unchanged and not counted twice; a lost reply
  after acceptance is never replaced by a changed upload and is withdrawn with the original token. **Verification:** no JDK on the
  development machine, so these ran in CI only (see CHECKPOINT for the run).
* **Tracked, not changed:** #5 old auto-upload permission cannot be revoked (consent cleanup); #6 Android 14+ does not re-plan the
  foreground service when Location is switched back on (device follow-up: screen-off position logging); #7 re-selecting phone GPS
  restarts the service twice (deferred).

## Unreleased: manual-only community uploads, rechecked resumes, offline mode, 2026-12-01

* **Manual-only.** Every upload is a session the user approves with Upload after its preview. `ShareSettings.AUTOMATIC_UPLOADS_ENABLED`
  is false: `autoUploadActive` is always false, `autoCandidates` is always empty and the app's background upload loop is not started,
  so a standing permission saved by an earlier version and scheduled retries make no request. The saved permission keeps its
  destination and cutoff (`autoUploadGranted`) and is never carried to another destination; records, receipts, frozen parts and
  withdrawal tokens are untouched. Settings → Community says so and lists unfinished uploads waiting for **Resume…**.
* **Resume rechecks privacy (COM-01).** A resumed upload still sends the parts exactly as first prepared, but first checks every unsent
  part against the current privacy zones, flagged-square choice and equipment choices. If anything is no longer allowed, nothing is
  sent, the record keeps its receipt, token and parts, and the session says *not resumed* and why (withdrawal still works).
* **Offline mode** (Settings → Map tiles, persisted) replaces "Offline only", which stopped tile downloads but not community requests.
  It uses cached or local tiles only and makes no community request (map download, upload, withdrawal, report); saved community
  squares stay on the map. Radio connections are not affected. Community → Off now says it makes no community request.
* **COM-02:** the community settings views share one observable copy (`UiModel.shareSettings`) instead of separate remembered copies
  that could overwrite each other's newer choices.
* README: community server instead of "Google Sheet", manual-only and offline wording, status as an AI-assisted hobby prototype with
  early hardware evidence. COMMUNITY.md and USER_GUIDE.md updated.
* **Tests:** `CommunityTest` 19 → 24: permission kept per destination but unused; old consent and a due retry make zero posts (records
  unchanged); manual upload after preview sends only that session; a new zone over an unsent part blocks the resume (no request,
  receipt and token kept, withdraw still works); a still-allowed resume completes; equipment or flagged sharing switched off blocks the
  resume; offline mode makes no request and keeps saved squares. Three older assertions changed to the manual-only policy.
  RED: the zone case uploaded all 700 squares ("Uploaded: 700 of 700"); the equipment case posted; the consent cases sent.
  **Verification:** all core tests run offline against real SQLite (Python bridge, `tools/sqlite_bridge.py`): 56 classes, 352 tests,
  0 failed (`ConcurrentReadTest` excluded: needs sqlite-jdbc). UI changes compiled by CI only. Tile offline path checked by reading
  `TileDiskCache.bytes` (no automated UI test).

## Unreleased: Android background logging reports what really started (IND-02, IND-06), 2026-12-01

* The foreground service always asked for both the `location` and `connectedDevice` types. On Android 14+ a missing prerequisite for
  either type makes Android refuse the whole service, so a Bluetooth user who denied location lost background logging; the
  service then stopped silently and the app still showed the radio as logging until the screen locked.
* The types are now chosen per start by `BackgroundPlan` (core): `location` only while phone GPS is the selected source and location
  is granted and switched on; `connectedDevice` whenever a radio is connected. The manifest adds the install-time
  `CHANGE_NETWORK_STATE` permission, which Android 14 accepts as the `connectedDevice` prerequisite, so USB and TCP radios qualify
  with Bluetooth denied. Switching GPS source re-promotes the service with the new types (only while the app is on screen).
* The service now reports back: Running (with or without phone location), Failed with Android's reason, no confirmation within
  15 s, or stopped by Android. A bar on every tab shows a failure or "logging without positions", with **Retry** and **App settings**;
  Settings → Background logging shows the status. Coming back to the app re-checks permissions and retries a failed start.
* IND-06: `AndroidSqlDriver` closes each compiled write/insert statement on success and on failure.
* **Tests:** `BackgroundPlanTest` (9) for the type choice, including Bluetooth granted / location denied. RED: missing symbols.
  **Verification:** core tests pass offline. The Android service, status reporting and statement closing are compiled by CI only;
  no native Android test or device run (there is no instrumented-test setup; see docs/CHECKPOINT.md).

## Unreleased: one app per data folder on Windows (IND-01), 2026-12-01

* A second normal launch of the desktop app used the same database and ran startup recovery against it, marking the first copy's live
  survey interrupted and ending its test sessions while that copy kept writing. The app now takes an OS file lock on
  `<data folder>/meshsurvey.lock` **before** the database is opened, migrated or recovered. A second copy writes a line to
  `launch.log`, shows "MeshSurvey is already running" and exits (code 3) without touching the store. The OS drops the lock when the
  holder exits or is killed. If the lock cannot be taken at all, the app refuses to open the database and says why.
  `--self-test`, `--render-screens` and `--bench` are unchanged (they do not use the normal data folder).
* **Tests:** `DataDirLockTest` (6): a child process holding the lock while writing blocks a second acquisition before any store
  open; lock reacquired after the holder is force-killed and after a normal release; different folders independent; `dir/sub/..`
  is the same lock; a missing folder is created. RED: with a shared (non-exclusive) lock the two cross-process cases failed.
  **Verification:** passed offline on Linux (standalone compile). Windows CI now launches the installed app normally, checks a second
  launch is refused while the first keeps running, kills the first and checks a third launch starts. Not run by a person on Windows.

## Unreleased: Community server (Cloudflare D1) is the default, 2026-12-01

* New destination `COMMUNITY` = the public Worker `https://meshsurvey-community.grz259p9jg.workers.dev` (public address only). Fresh installs
  start on it with the map's Community layer on (view only), automatic upload off, and privacy zones still required before any upload.
* The earlier Apps Script sheet is `DEFAULT` ("Legacy sheet"): kept for installs that have records under the `default` key or a standing
  upload permission that names it. Saved Off and Custom choices are untouched. A Custom address equal to the Worker shares receipts with
  `COMMUNITY` (same destination key). Rules are in docs/COMMUNITY.md ("Upgrading").
* The automatic-upload permission now names the destination it was given for (`auto_dest`); another destination asks again. Old saved
  permissions are stamped with the destination saved beside them. Community map cache rows and `since` versions are per endpoint.
* Automatic upload also records when it was allowed (`auto_since`): sessions that ended earlier are never sent automatically, only by
  the Upload button (audit COM-03, auto-upload part). Failed or partial uploads of older sessions keep their retries.
* The "report something odd" action is hidden/refused where the destination lacks it (the Worker). Settings text names the provider
  (Cloudflare / Google / operator) and says that viewing the layer sends the approximate viewed area.
* **Tests:** eleven new cases in `CommunityTest` (fresh defaults, Off/Custom/legacy upgrades, receipts, consent, per-endpoint cache, offline,
  oddity gating). RED was a compile failure (new symbols missing). **Verification:** core compiles offline; these tests need SQLite, so
  they have **not been run** outside CI. UI compiled by CI only. Not run on a device or against the live Worker.

## Unreleased: Missing RSSI is reception evidence (MET-03), 2026-11-30 (offline only)

Checked against source first: confirmed in `PredictionCompare.compare`. A reception with a position but no RSSI was skipped
completely, so a cell where the transmitter was heard could be drawn as "Passed through, not heard" when the track crossed it.

* New cell class "Heard, no RSSI to compare": reception evidence that is kept out of the agree/stronger/weaker comparison and
  out of the heard-cell denominators; the summary reports it separately (`heardNoRssiCells`), and the Map's prediction card and
  legend show it. A cell with both kinds of receptions keeps its RSSI comparison.
* **Tests:** two new cases in `PredictionTest`; the first fails with the old skip restored. The offline run showed no other new
  failures (SQLite-dependent tests cannot run there). UI wiring compiled by CI only. Not run on a device.

## Unreleased: Survey verdict counts SNR samples (MET-07), 2026-11-30 (offline only)

Checked against source first: confirmed in `Results.survey` (the audit said "History"; the History list itself only shows a best SNR).
The survey card counted every reception with any signal field, so a session of RSSI-only receptions said "Nothing heard yet",
and one SNR sample among 20 or more receptions could produce a "Good" verdict.

* The verdict now needs at least 20 SNR samples. "Nothing heard yet" appears only when nothing was received; RSSI-only data says
  "Heard N nodes ... no SNR values recorded"; a caveat states how many receptions carried an SNR.
* **Tests:** three new cases in `ResultsTest`; two fail without the fix. **Verification:** this offline environment now compiles all
  of core with the bundled Kotlin compiler; 151 test cases ran with no failures other than those needing SQLite (which this
  environment lacks), and CI remains the full check. Not run on a device.

## Unreleased: Reset filters resets only filters (GUI-08), 2026-11-30 (offline only)

Checked against source first: confirmed. "Reset filters" rebuilt the Map settings from a short list of fields, so it also turned
off the ping-sender and community layers, and cleared an active replay window (History).

* `MapFilter.withFiltersCleared()` clears only time range, preset, signal, GPS accuracy, own devices, receiver, protocol and the
  node selection. `MapFilter`, `Metric` and `TimeRange` moved to core (`meshsurvey.core.map`) so this is testable; the UI keeps
  the same names through type aliases.
* **Tests:** `MapFilterResetTest` (2 cases; clearing the window makes one fail). Standalone Kotlin compile run; full Gradle suite not
  re-run here; the UI wiring (type aliases, button) is compiled by CI only. Not run on a device.

## Unreleased: Lab antenna plot survives a receiver switch (GUI-07), 2026-11-30 (offline only)

Checked against source first: confirmed. The plot kept its chosen node across radio switches, and Plot ran
`located.first { it.num == node }`, which throws when the new receiver does not know that node.

* The choice and the old plot are now reset per receiver, and a chosen node the current receiver lacks is treated as "nothing
  chosen" (`Selection.stillAvailable`), so the Plot button is disabled instead of throwing.
* **Tests:** `LabSelectionTest` (3 cases; the throwing behaviour fails it). Standalone Kotlin compile run; full Gradle suite not
  re-run here; `LabScreen` wiring compiled by CI only. Not run on a device.

## Unreleased: Replay window and the Time control (GUI-06), 2026-11-30 (offline only)

Checked against source first: confirmed. While History replay set an absolute window, the Map filter still showed an active
relative Time menu (and counted it in "Filters (n)") although the window overrode it.

* One rule, `MapTime.interval`, now gives the effective interval for the Map's query, track and cell loading. During replay the
  filter dialog replaces the Time menu with the replay window's start and end, and the active-filter count ignores the unused control.
* **Tests:** `MapTimeTest` (4 cases). Run with a standalone Kotlin compile; full Gradle suite not re-run here (no dependency cache);
  `MapScreen` wiring compiled by CI only. Not run on a device.

## Unreleased: Map cell details match the map (GUI-05), 2026-11-30 (offline only)

Checked against source first: confirmed. The cell dialog re-queried receptions with its own limit (2,000, not the map's 50,000)
and recomputed track and tests without the map's rules (accuracy limit, receiver/protocol sessions, one track point per second,
no track when a signal or device filter is on, no tests for MeshCore or heard-group filters), so a cell could show other counts
than the colour it had on the map.

* The dialog now shows the map's own computed cell and lists receptions from the set the map loaded (`Coverage.cellObservations`).
  When the map was truncated to the newest 50,000 receptions the dialog says so.
* **Tests:** `CellDetailTest` (3 cases; two fail with the cell filter and ordering removed). **Verification:** the new test and
  `Coverage` compiled and run offline with a standalone Kotlin 2.0.21 compile (no Gradle dependency cache here, so the full
  suite was NOT re-run); the `MapScreen` change is compiled by CI only. Not run on a device.

## Unreleased: Android file saves report failure honestly (GUI-04), 2026-11-30 (offline only)

Checked against source first: confirmed. Save, open and the MBTiles copy used `?.use`, so a provider that returned no stream
reported "Saved" (save) or a copied map that did not exist (MBTiles); open treated it as a cancelled pick; an exception
(provider error, revoked permission, disk full) crashed or was swallowed.

* New `FileIo` (core, shared by Android and desktop JVM): save reports success only after the write, flush and close
  complete; a null stream, an open/write/close error is a failure with a plain reason; the MBTiles copy goes through a
  `.part` file renamed into place, so a failed copy leaves no partial map; open distinguishes failure from cancel.
* `MainActivity` uses it and shows the reason as a message; the callback gets null, so no screen reports success.
* **Tests:** `SafeFileIoTest` (11 cases). The null-stream test fails with the old behaviour restored.
* **Verification:** compiled and run offline with a standalone Kotlin 2.0.21 compile (the Gradle dependency cache is not
  available in this environment, so the full Gradle suite was NOT re-run); `MainActivity` is compiled by CI only.
  **Hardware/device: not run** (no Android device or document provider exercised).

## Unreleased: Receiver identity and position provenance (audit batch 6), 2026-11-30 (offline only)

Checked against the source first; all four confirmed. **Unit tested** (245 core tests, `ReceiverIntegrityTest`; each new test
fails with its fix removed). **Hardware: not run.**

* **RAD-01: only real RF receptions count as test evidence on Device B.** Test packets that arrived through MQTT are ignored
  (they no longer start a reference session or count as delivered). Tests the radio queued while the app was away are kept
  but without a position, using the same lateness rule as the passive log. DM answers ignore messages that came via MQTT.
* **RAD-02: equipment profile per radio.** A second radio on the same slot no longer inherits the first radio's profile. A
  profile picked before any radio connects (or the old single setting) goes to the first radio and is remembered for it.
* **RAD-03: GPS quality per radio.** The DOP/satellite estimate is cleared when the connection changes; a radio only gets its
  own saved estimate back.
* **MET-11: a simulated position never reaches a real radio.** The engine drops simulated fixes unless the radio itself is
  simulated, and the last fix is cleared when the position source changes or stops.
* **Not done:** existing databases are not cleaned. Older MQTT-derived test rows can't be told apart. Real observations that
  got a simulated position can be found by `fix_source = SIMULATED`; track points have no fix-source column (adding one is a
  schema change, deferred).

## Unreleased: Transmit-safety fixes from the independent audit, 2026-11-30 (offline only; nothing transmitted)

Audit reports: docs/audit/. Each finding was checked against the source first. **Simulator/unit tested** (239 core tests,
`TransmitSafetyTest`, `StreamWriterPermitTest`; each new test fails with its fix removed). **Hardware: not run.**

* **RF-01: RX-only and STOP now cancel sends still waiting in the app.** Every radiating send (test packet, DM answer, remote
  admin) carries a permit that the stream writer thread and the Android Bluetooth queue check again right before writing.
  RX-only or STOP withdraws it; dropped tests are recorded as *not transmitted* (`CANCELLED_BEFORE_RADIO`) and the app's
  transmission count is corrected. Settings restores, config reads and heartbeats are not affected. A packet already handed to
  the radio, or to the Windows Bluetooth helper, can still go out; the RX-only text now says so. Android BLE path: compiled in
  CI only, not unit tested.
* **RF-02: timed sessions pause above 25 % channel use** (reported or estimated) or with a full radio queue, before every
  test including the first, as the README already promised. Starting is still refused above 40 %.
* **RF-03: adaptive ping limits survive session changes and app restarts.** A new scheduler is seeded with this radio's tests
  from the last hour (from the database), so the 15 s floor, 3 %/10 min and 240/hour caps count earlier sessions.
* **RF-04: DM answers end with the reference session.** Stop or expiry turns them off; a session started automatically by an
  incoming test never answers; a different radio on the same slot ends the session.
* **RF-05: RX-only is a full STOP**: it also disarms a finished beacon's DM restart and DM answers on every radio, so turning
  RX-only off again revives nothing.
* **RF-06: background behaviour documented as it is**: automated sessions and DM answers continue up to 15 minutes after the
  app leaves the screen (Settings, Test tab, user guide previously said they stop at once). Behaviour unchanged.
* **VER-01 noted**: bench B3 evidence from 2026-11-29 is weaker than labelled (any frame counts as an answer). Not fixed yet.

## Unreleased: Fair two-radio and equipment comparisons (audit MET-02, MET-04, MET-09), 2026-11-30 (offline only)

All three confirmed in source at 0d71225 before editing. **Unit tested** (284 core tests, `ComparisonFairnessTest`, 10 new; with
the rules removed 8 tests fail). Dual tab and Results card changes are compiled by CI only. **Hardware: not run.**

* **MET-02: verified settings.** Two radios are scored against each other only when preset and resolved frequency are known
  and equal on both sides (10 kHz tolerance). A known difference (preset, region or frequency) is "different settings"; a
  missing preset or frequency is the new "settings not known" (`PairClass.UNKNOWN_CONFIG`, `excludedUnknownConfig`), counted
  apart. For a packet only one radio heard, the other radio's settings come from its session, then from its own reception
  nearest in time (5 min). Before, only preset and region were compared and a missing value counted as compatible.
* **MET-04: direct receptions for signal comparisons.** Equipment comparisons (Lab experiment, before/after, historical) match
  only receptions known to be direct (`hop_start == hop_limit`); relayed or unknown-path ones are counted and reported. The
  side-by-side SNR/RSSI difference and its chart use only packets both radios heard directly. Heard/not-heard counts keep
  relayed packets.
* **MET-09: no equipment winner without co-location.** A Dual leader and a side-by-side verdict need positions each receiver's
  own device recorded (within 100 m), or the user's per-run confirmation ("Radios are side by side"). One station position
  logged for both radios is not evidence. Measured separation over 100 m is never overridden. Counts, score, p-value and
  signal readings stay visible, with the reason no verdict is given.
* **Behaviour change:** a live two-radio run names no leader until confirmed. Older or imported logs without a frequency drop
  out of two-radio scoring as "settings not known".
* Older test fixtures now carry a frequency and, where a verdict is expected, co-location evidence.
* **Opus review of this batch (same day):** MeshCore receptions have no hop_start, so none could count as direct; a flood
  packet with no repeaters in its path (hops_away 0) now does (`meshCoreDirectFloodPacketsCountAsDirect`). Bench B8 now
  reports packets left out for different or unknown settings instead of calling it a quiet mesh, and says it names no leader.

## Unreleased: Safety follow-up (Codex review of 706728c and b3c1952), 2026-11-30 (offline only)

All three confirmed in source first. **Unit tested** (274 core tests; each of the 5 new regressions fails with its fix removed).
The native helper change (C++) is compiled by CI only and has **not** run on Windows Bluetooth. **Hardware: not run** (HV-82).

* **Windows Bluetooth: nothing waits inside the helper after STOP.** Helper protocol 3 reads stdin on its own thread, tags sends
  that make the radio transmit (`txr <id> <hex>`) and applies `cancel <id>` at once, even while its command thread is busy; the
  last check is made right before the Bluetooth write. The app sends the cancel on STOP, RX-only, and (via a once-a-second
  check) when a sender's own condition ends. Only a write the helper has already started can still reach the radio. Protocol 2
  and 1 helpers still work, with their known limits (2: the one held command can still go out). Regressions:
  `HelperBleTest.revokedTestPacketsNeverReachTheRadioThroughTheHelper`, `aDmAnswerWhoseSessionEndedIsCancelledInsideTheHelper`,
  `aProtocol2HelperStillDropsAllButTheOneItHolds` (fake helper, not Windows Bluetooth).
* **Reference session: queued DM answers are dropped when it ends.** Each DM answer's permit now also asks that its session
  still runs and DM answers are still on, on every link (stream writer, Android Bluetooth queue, Windows helper). Ending the
  session or turning answers off no longer leaves an answer to be written. Regressions: `TransmitSafetyTest.endingTheReference
  SessionDropsItsQueuedDmAnswer`, `turningDmAnswersOffDropsAQueuedAnswer`.
* **Station STOP reaches a radio whose disconnect is deferred.** A receiver removed while its test preset is restored stays
  connected for about 2 s; STOP and RX-only now include it. Regression: `TransmitSafetyTest.stationStopReachesAReceiverWhose
  DisconnectIsDeferred`.

## Unreleased: Trial evidence and Map agreement (audit MET-01, GUI-02), 2026-11-30 (offline only)

Both confirmed in source first. **Unit tested** (268 core tests, `TrialEvidenceTest`; the result-card and evidence tests failed
before the fix). The screen wiring (Results card, Compare, Map) is compiled by CI only. **Hardware: not run.**

* **One evidence table for every view.** `SessionCompare.forTests` finds Device B's evidence from B's radio (the test's
  destination): its logging windows and its reference sessions, imported or on a second radio of this app. It used to be found
  only through B's receptions, so a run B fully missed could never be judged, and the result card's lookup saw only this
  device's own windows, never an imported B log (new `Store.allWindows`).
* **MET-01, direct-only rate.** Only trials B observed count (B logged it, or B's radio was logging with a reference session
  covering it), for the rate *and* the minimum of 5. A complete 0/10 is now Poor, not "unknown"; 1/1 with nine uncovered is
  "Not enough data"; tests sent while B was not logging are shown as left out. Without B's evidence the rate is unknown (it
  used to divide receptions by every send). A connected B with no reference session leaves its tests unknown. ACK mode is
  unchanged: a lower bound, with missing ACKs unknown.
* **GUI-02, Map.** Test diamonds, cell counts and cell details now use the same per-send evidence, so tests in B's log show
  blue and tests B was logging but missed show purple.

## Unreleased: RF-01 follow-up (Codex review of 2b519bd), 2026-11-30 (offline only)

Both gaps confirmed in source. **Unit tested** (259 core tests; each new test fails with its fix removed). The Windows helper
change (C++) is compiled by CI only. **Hardware: not run.**

* **STOP NOW now cancels queued pings.** The Test tab's STOP NOW buttons and the Map's Hybrid stop called the session stop
  directly, which did not withdraw that radio's queued sends. Every session stop (by hand or automatic) now does, for that
  radio only. Regression: `TransmitSafetyTest.stopNowOnOneRadioDropsItsQueuedSessionPingButNotTheOtherRadios`.
* **Windows Bluetooth: revoked sends no longer reach the helper.** The helper handles one command at a time and waits for each
  Bluetooth write, so "tx" lines the app had written queued up in its input and went out after RX-only or STOP. Helper
  protocol 2 answers every "tx" with "txdone"; the app keeps at most one "tx" with the helper, holds the rest and asks each
  radiating send's permit again before writing it. Held sends are reported as cancelled when the link closes. A protocol 1
  helper (older build) is still written to directly. Regression: `HelperBleTest.revokedTestPacketsNeverReachTheHelper`
  (fake helper, not Windows Bluetooth).
* What one radio already received (or the one "tx" the helper is writing) can still be transmitted; nothing recalls it.

## Unreleased: Bench evidence (audit VER-01, VER-02), 2026-11-30

Offline tests only; nothing was run on a radio, and Bench.kt itself is compiled by CI, not by the offline script.

* **VER-01: B3 counts only a real reply.** It used to pass when *any* frame arrived after the probe, so mesh traffic could pass it.
  `RadioClient` now counts heartbeat replies (a queue-status frame that refers to no packet; the firmware does not echo the
  heartbeat nonce, so this proves a reply arrived, not which heartbeat) and own-info replies (config_complete with the request's
  own id). Answering only the own-info fallback is now **INFO**, not PASS. The simulated radio now answers a heartbeat.
* **VER-02: B5 proves delivery of its own ping.** The second radio's logging is armed first. A reception counts only with the
  same test session, sequence, packet id and sender. The result separates "first radio refused it", "destination ACK" and
  "second radio logged it"; ACK without a log at an armed B is a FAIL, and a refused send never passes.
* The rules live in `BenchEvidence` (core) with `BenchEvidenceTest` (11 tests; the three that guard against unrelated traffic fail if the matching is removed).
* Earlier B3 results (2026-11-29) stay weak evidence until rerun; see HARDWARE_VALIDATION.md.

## Unreleased: Hardware-readiness pass, 2026-11-29 (overnight, unattended; nothing transmitted, no hardware used)

* **Bench runner** (`MeshSurvey --bench --ports COM3,COM5`, see docs/HARDWARE_SESSION.md): listen-only checks by default;
  `--allow-tx` sends one test ping A → B; `--allow-config` runs settings and test-preset round trips and restores them.
  Own temporary database. **Simulated run passes in CI (proves the runner only); Hardware: not run.**
* **Link reliability** (protocol facts from meshtastic-sdk docs/protocol.md, GPL-3.0 — facts only, no code copied):
  heartbeat nonce changes every time and is never 1 (1 makes the firmware broadcast NodeInfo); serial/TCP heartbeat every
  30 s (was 300 s); the two-radio link watch probes with a heartbeat (one queue-status frame back) and falls back to the
  own-info config dump only when unanswered (the dump every 20 s could itself congest Bluetooth). **U-83, bench B3.**
* **Managed-mode radios** (DeviceConfig.is_managed = 9, checked against the published config.proto) are refused up front by
  the settings editor and test presets: the firmware would silently ignore the changes.
* **Ping location:** v3 test payload (30 B) carries the sender's ≈37 m square (never inside privacy zones, nothing with a
  poor fix or unreadable zones; switch on the Test screen). Receiver stores it (schema v11) and the map has a
  "Pings heard (sender squares)" layer. Decoder is now forward compatible. **Builds before this ignore v3 tests: update
  both devices. U-84, HV-80.**
* **Android:** community auto-upload now runs on Android (GUI-04); edge-to-edge with system-bar/keyboard insets and
  status-bar icons matched to the app theme (GUI-16); rotation, keyboard and theme changes no longer recreate the screen
  (GUI-17/FN-14). **Compiled in CI; device: unverified (HV-81).**
* **Result cards:** "Farthest heard directly" (direct receptions to the node's advertised position, ≤ 400 km), "Save as
  image" (PNG of the card text only); a notice when a connected radio has heard nothing for 10 minutes.
* **Tests:** serial framer property test (random frames, noise, random splits), oversized header, heartbeat nonce,
  managed mode, ping position (6), farthest heard. 227 core tests pass.

## Unreleased: Radio settings editor and Bluetooth PIN prompt, 2026-11-28

* **Settings → Radio settings** (selected radio, Meshtastic 2.3–2.7): shows preset, region, transmit power, hop limit,
  role and position broadcast; **Save current settings** keeps one copy per radio (by node number, in the app database);
  **Restore last save** writes the saved LoRa, device and position sections back byte for byte; **Edit settings** changes
  only those fields. **Implemented; core tests pass against the simulator (verify-core); Hardware: unverified (U-81, HV-78).**
* Safety rules as for test presets: every write is reviewed first (changes, warnings, reasons it cannot be done); the
  current settings are saved automatically before the first edit of a radio with no saved copy; all changed sections go in
  one edit transaction (begin_edit_settings → set_config… → commit_edit_settings: one save, one restart); every other
  byte of each section is kept; the result is confirmed by reading the radio back (field by field for edits, exact bytes
  for restores) and shown as confirmed / different / not confirmed. A plan is refused if the radio's settings changed
  since it was reviewed.
* Refused when: RX-only is on, a temporary test preset is open, an automated test is running, firmware is outside
  2.3–2.7 or unknown, the radio uses a custom LoRa setup or a frequency override (preset not offered), the preset does not
  fit the region, power is above the region limit, or a frequency slot would not exist. Roles offered: CLIENT, CLIENT_MUTE,
  CLIENT_HIDDEN, TRACKER, SENSOR, ROUTER (values checked against the published DeviceConfig.Role enum). Channels, keys
  and other settings are not edited.
* **Bluetooth PIN (Windows) is asked for, not pre-filled.** The PIN box is empty; if the radio wants a PIN while pairing,
  a dialog asks for the one on its screen and the answer goes into the same pairing attempt (radios in random-PIN mode
  show a new PIN for every attempt, so the old pre-filled 123456 always failed for them). A PIN typed in advance is still
  used directly. MeshCore radios no longer get 123456 by default. **Helper compiled in CI; fake-helper tests pass;
  Hardware: unverified (U-82, HV-79).**

## Unreleased: Dual radio tab, 2026-11-28

* **Dual tab** (appears while two or more radios are connected): both radios side by side with device model, antenna
  pulses (green in = packet heard, amber out = packet this app sent), and a game-style score: a packet only one radio
  heard is +1 for it and −1 for the other. Packets neither heard cannot be counted. **Implemented, core tests pass
  (verify-core); UI compiled in CI; Hardware: unverified (U-80, HV-77).**
* **No winner is called early or by chance:** under 30 comparable packets it says "too early"; otherwise an exact sign
  test (p < 0.05, at least 10 one-sided packets) is needed, and a lead that disappears without its single best sender is
  "too close to call". Packets are treated as independent, which bursts from one sender can violate.
* **Silent links are excluded, not scored:** while two radios are ready, each link is asked for the radio's own info
  every 20 s (local phone API, no RF). A Meshtastic link silent for 45 s (MeshCore 150 s) ends that radio's logging
  window at its last frame; packets the other radio heard meanwhile are left out. A badge shows "No link gaps
  detected" / "Some link gaps" / "Unreliable link" — never "no losses". Single-radio logging is unchanged.
* **Setup checklist** with automatic checks (preset, region, frequency slot, transmit power, firmware, Bluetooth on one
  or both) and things to confirm (antennas matched, spacing, battery setting, nothing else connected), plus the warning
  that missed packets can be this app's fault.
* **Exports:** 1920×1080 PNG chart (running score and per-packet RSSI) for videos, and CSV of every scored packet.
* Live comparisons (side-by-side card and Dual tab) now include the still-open logging window, so the newest packets
  are not left out for up to 30 s.

## Unreleased: Simpler pinging for field tests, 2026-11-28 (user decisions)

* **Device B records every test addressed to it**, with or without a participation code; if no reference session is running,
  the first test starts one (B only listens). The code is optional on Device A; direct-only no longer needs a code.
* **Experimental transmit switch removed from the Lab tab; those features are on by default.** RX-only remains the master switch.
* **Windows: no stationary ramp-up** for Hybrid/adaptive pings — a steady interval (≥ 30 s, by channel activity) while parked.
  Phones keep the 30 s → 2 h back-off.
* Adaptive pings now say why they wait ("LoRa settings not known yet", "transmit queue full") instead of stalling silently.
* Airtime caps (3 % per 10 min, 240/h), the 15 s floor and the busy-channel pause are kept: they were not what stopped pings.

## Unreleased: Map mode bar, battery icon, keyboard, 2026-11-28

* **Map mode bar:** Passive · Send ping (one test to the Test-tab target, usual checks) · **Hybrid** (passive logging + adaptive
  pings to that target: a ping on each new ≈37 m square, backing off when stopped; experimental, default 15–60 s, 2 h; all
  adaptive-ping checks apply) · red **STOP** whenever the app is sending or has a beacon restart armed (also in the top bar).
  STOP ends sessions, beacon restarts and DM answers on every radio; radios stay connected and logging (`Station.stopAllTransmissions`).
* **Screen off / app in the background:** automated sessions (timed, adaptive, Hybrid, beacon) and DM answers now keep running
  for 15 minutes, then stop; returning to the app cancels the countdown (was: stop immediately). Beacon DM restarts are still
  refused while the app is in the background. (User decision 2026-11-28.)
* Radio chips show a drawn battery icon with the level; Enter or tapping outside closes the on-screen keyboard.
* Tests: MapBarTest (Hybrid gating, STOP on every radio incl. an armed beacon restart). UI itself compiled and rendered by CI only.

## Unreleased: Pre-test hardening (from the 2026-11-28 audit), 2026-11-28

**193 Kotlin unit tests pass locally (kotlinc); CI compiles and renders. Not tested on real radios.** Audit IDs refer to the
read-only audit doc of 2026-11-28.

* **Crash / transmit safety:** side-by-side no longer crashes while a radio reconnects (FN-01); beacon DM restart disarmed by
  STOP, background and lost radio, and only accepted as an end-to-end encrypted DM (TX-01, TX-03); automatic preset restore
  only from the exact test configuration and never under RX-only (TX-02, TX-11); switching experimental features off stops
  running sessions and DM answers, which also stop in the background and pause on a busy channel (TX-04, TX-05); turning RX-only
  off asks first and blocked send/start buttons are greyed out (TX-06, TX-10).
* **Test data:** map loads the newest 50k receptions and says when it is capped (GUI-01); track limited to the filtered radio or
  protocol and de-duplicated (FN-03); cell dialog counts (GUI-02); Lab A/B/A times (GUI-03); side-by-side verdict only when the
  radios were together and most packets agree (MI-02); direct-only and ACK delivery denominators (MI-05, MI-06).
* **Long sessions:** reconnect after an immediate link failure (FN-04); removed radios close properly (FN-05); GPS source hands
  over when its radio disconnects (FN-09); database indices, schema v10 (FN-12); malformed bundles no longer crash the import
  (FN-07); exports/import off the UI thread (GUI-08); window close waits for a pending preset restore (GUI-14).

## Unreleased: Lab tab (experimental) and first review fixes, 2026-11-28

**182 Kotlin unit tests pass locally; CI builds/renders. Not tested on real radios.**

* **Lab tab** (experimental; analyses read the log only): before/after (matched by place and sender, 95 % interval, squares
  gained/lost); link margin and preset advisor (margin above the decode limit, estimated margin on other presets); A/B/A
  experiment with a 95 % range; antenna pattern (polar plot around a fixed node); site scout (ranks stops); mesh doctor
  (chatty nodes, large hop limits, frequent positions); compare by firmware / protocol / preset / receiver; HTML report.
* **Experimental transmit features off by default**: adaptive pings, beacon + DM restart, DM answers and remote admin need
  the switch in the Lab tab (enforced in core). RX-only still blocks everything.
* Review fixes (docs/REVIEW_REMEDIATION.md): Health.paired crash, missing difference read as 0 dB, GeoJSON importer crash /
  generic values, push builds named `-dev-untested`.

## Unreleased: Result cards, side by side, guided tests, replay, new look, 2026-11-28

**Kotlin unit tests (171 local; plus a desktop concurrency test in CI) pass; UI compiled and rendered by CI. Not tested on
real radios.**

* **Result cards**: a verdict (Good / Mixed / Poor / About the same / Not enough data), a headline, the numbers with their
  denominators and the caveats, with *Copy result*. For link tests (Test tab, after a session), for every logging session
  (History → day → Sessions) and for side-by-side comparisons. "No ACK" is never counted as lost.
* **Side by side** (Test tab, with two radios connected): which radio hears better and by how many dB (median over packets
  both heard), packets only one heard, and a live chart of the SNR difference; 10 min / 30 min / 2 h.
* **Guided test** (Test tab): "What do you want to know?" — radio/antenna, coverage, one link, prediction, just listen —
  with the steps for each; it prepares the right controls but never transmits by itself.
* **Drive replay** (History → day): Replay / Pause and a time slider; idle gaps are skipped; 30×/120×/600×.
* **Look**: app icon from the MeshSurvey logo (Windows window + installer, Android adaptive icon); Flat Dark Earth tan
  theme with signal green; drawn tab icons; shorter top bar; compact guided-test picker.
* **Map housekeeping**: map data is read and built off the UI thread; the desktop database driver serialises callers so a
  background read never interleaves with a write transaction (`ConcurrentReadTest`).

## Unreleased: Remote admin (read + reboot) and a test preset that goes back on its own, 2026-11-28

**Kotlin unit tests (168) pass locally; UI compiled by CI. Not tested with real radios.**

* **Remote admin** (Test → More options): for your own nodes that list this radio's public key as an admin key (Meshtastic
  ≥ 2.5): *Read status* (firmware, hardware, role, preset, region, hop limit, TX power, position settings) and *Reboot…* with a
  confirmation. Only get-config/metadata requests and reboot can be sent (enforced in `RadioClient.sendAdminRemote`);
  PKI-encrypted; reads ≥ 60 s apart per node, reboots ≥ 10 min apart and only with the node's fresh session key.
* **Temporary test preset** with automatic restore now also goes back to the radio's own preset when you press Disconnect,
  and when you next connect if the radio was unplugged while still on the test preset. (Meshtastic stores every preset change
  in the radio; there is no "RAM only" preset, so this is the closest equivalent.)
* Remote preset changes over the mesh: deliberately not added (user decision).

## Unreleased: Adaptive pings and community hardening, 2026-11-28

**Kotlin unit tests (162) and Node script tests pass locally. UI compiled by CI only. Not tested with real radios; the new
sheet script is not yet deployed.**

* **Adaptive pings** (docs/ADAPTIVE_PINGS.md): *Adaptive (moving)* — a ping on entering each untested ≈37 m square, between
  your min (≥ 15 s) and max depending on channel activity, backing off 30 s → 2 h when stopped or in tested squares; *Beacon* —
  a fixed node every ≥ 60 s for ≤ 1 h, restartable by a "restart <PIN>" DM from its target only. Paused above 25 % channel use;
  ≤ 3 % of any 10 minutes; ≤ 240 per hour.
* Device B can answer direct messages with their last 5 characters (manual ACK for stock senders); off by default.
* Community sheet script: formula-injection fix; rows whose position doesn't match their square or with future days are
  refused; best-below-median and widely spread upload parts held for review; per-contributor/square/day weight cap; a
  contributor far from the others' median held for review; other people's node ids published only as their last byte;
  global daily row cap and sheet-full guard. One contributor still publishes a square. "Anonymous" → "pseudonymous".
* Releases carry `SHA256SUMS.txt`; Connect warns when the factory Bluetooth PIN 123456 is in use; README notes the local
  database is not encrypted.

## Unreleased: Community sharing v2 — per-session contributions, receipts, review, 2026-11-27

**Kotlin unit tests (149) and Node script tests pass locally; compiled by CI. Not verified against the live Google deployment.**

* Sharing is per survey session with explicit consent: end-of-session summary prompt (Upload / Keep local only / Don't ask
  again), Upload/Resume/Withdraw for older sessions (Settings → Data, History → Sessions), persistent per-destination status
  (Not uploaded … Withdrawn) with date, accepted squares and receipts. Automatic upload is a separate permission, off by default.
* Default destination = the project's sheet (built in); Custom or Off. Map download is independent of contributing; cached per
  area, hourly refresh or manual Refresh, `since` version avoids re-downloading.
* Session UUIDs (v4) for new sessions; older ids kept. Server-side key = hash of the UUID; stable batch ids; frozen parts;
  duplicate-safe resume and cross-device import; script lock; size and rate limits; backoff 30 min → 24 h.
* Multiple privacy zones (250/500/1000 m), required before the first contribution; optional coarse equipment categories.
* Script schema 2: `contributions`, `reviews` tabs; invalid rows refused to `oddities` with original JSON; flagged rows kept
  with original values and excluded from trusted statistics until reviewed; corrections recorded separately; withdrawal by
  private token (hash only uploaded); public GET returns aggregates only. `setup()` keeps older-layout tabs aside.

## Unreleased: Community sharing (Google Sheet), roomier phone Monitor, 2026-11-27

**Unit tested (145 Kotlin tests + script tests in Node); compiled by CI; not yet run against a real Google Sheet.**

* Opt-in anonymous sharing to a Google Sheet through `tools/community/Code.gs` (Apps Script web app). Rows: ~37 m square ×
  day × preset × heard-from node with counts, SNR/RSSI medians and machine-readable flags; home privacy zone (250 m, on by
  default); never simulated/imported/mock data or IDs of the user's own radios. Manual or automatic (30 min) upload with
  watermark-based retry and duplicate-safe batches; oddity reports; combined squares as a map layer. See docs/COMMUNITY.md.
* Phone Monitor: start panel closes itself once a radio is logging; tighter status card and chips; more rows visible.
* Map cell size option 37 m (⅓ acre).

## Unreleased: GPS accuracy, History tab, tidier Settings, 2026-11-27

**Unit tested (142 local tests), compiled and rendered by CI; not yet checked on hardware.**

* **Radio GPS accuracy:** the radio reports DOP/satellites only in its own position broadcasts (its NodeInfo carries none —
  confirmed in firmware `TypeConversions::ConvertToPosition`), which with default settings come every 15 min to hours. Now the
  last report is kept for 24 h (was 1 h) with its age shown, saved per radio so a restart doesn't lose it, and filled in by a
  second connected radio that hears the broadcast over the air. The top bar says "Radio GPS ≈±8 m", "Radio GPS · 7 sats",
  "Fixed position" or "accuracy pending" instead of "accuracy unknown". Recorded accuracy stays null until a real report exists.
* **History tab:** one entry per local calendar day, named by date and the place mostly covered (offline GeoNames extract,
  CC BY 4.0, `data/resources/places`), with time span, receptions, nodes, best SNR, distance, presets, radios. Opening a day shows
  the map for that day only (all layers, filters and prediction comparison).
* **Settings:** collapsible groups with a one-line summary each; only the active position source shows its explanation.
* **Monitor details:** label/value lines (Radio, Channel, Frequency, Position, Logged, Airtime, Power).

## Unreleased: Dark theme, phone-width layout, map crash fix, 2026-11-27

**Compiled and rendered by CI (screens job, simulated data); not yet checked on a real phone.**

* **Crash fix:** zooming the map could close the app ("maxWidth must be >= minWidth"): node labels near the right edge were drawn
  with a negative width limit. Labels are now measured first and drawn only where they fit; any future drawing error in a map
  layer is written to the event log and that layer skipped for the frame instead of closing the app.
* **Dark theme by default**; Light and System in Settings → Appearance (stored). Text colours chosen for ≥ 4.5:1 contrast; SNR
  badges pick black or white text by background.
* **Phone-width layout below 600 dp:** top-bar chips wrap, idle radio chip hidden, Monitor shows a compact column set (time, from,
  type, RSSI, SNR, hops) and a collapsible status card, wide tables scroll sideways instead of running off screen, map controls
  regrouped (Layers menu, Filters dialog), legend and prediction summary collapsible.
* **Prediction cells** with no reception are drawn as outlines (weak evidence).
* **Sessions…** in Settings: list of recent sessions with per-session delete (active session refused).
* CI **screens** job renders the real UI (phone/desktop, dark/light) with simulated data on every push.

## Unreleased: Coverage prediction vs measurement, 2026-11-27

**Implemented, unit tested (136 local tests); compiled by CI; not yet tried with a real Site Planner export.**

* Map → **Prediction…**: import a Meshtastic Site Planner **GeoJSON** export (nested iso-bands, `dbm` property; other GeoJSON
  polygons with `dbm`/`rssi`/`signal_dbm`/`value` work too). PNG/KML exports are refused with the reason (colours only).
  Predictions are stored in the database (schema v8) and listed for show/hide/delete.
* Choose the **transmitter** the prediction is for, from nodes heard directly (Meshtastic: exact node at zero hops; MeshCore:
  key-prefix group). Only direct receptions are compared: relayed copies say nothing about that transmitter's own signal.
* Per cell: predicted range [band, next band) vs median measured RSSI → agrees (± tolerance, default 6 dB), stronger, weaker,
  heard where nothing was predicted, passed through predicted coverage without hearing it (labelled weak evidence), passed
  through with neither. Cells with median SNR < −5 dB are outlined (RSSI there reads high).
* Summary card with explicit denominators and the median difference; bands drawn on the map; cell details show predicted vs measured.

## Unreleased: MeshCore listening and map layers, 2026-11-27

**Implemented, unit tested (local `tools/verify-core.sh`, 132 tests); compiled by CI; not hardware tested.**

* **MeshCore radios, listen-only.** USB serial: the app first sends a MeshCore DEVICE_QUERY (a Meshtastic radio ignores it) and only
  continues with Meshtastic if no MeshCore reply comes within 2.5 s (waiting out ESP32 boot output). Windows Bluetooth: the helper
  looks for the Meshtastic service, then the Nordic UART service MeshCore uses, and reports which it found. MeshCore radios get
  APP_START, DEVICE_QUERY, GET_CONTACTS and GET_BATT_AND_STORAGE only (all local; enforced in `RadioClient.sendMc`); messages are
  never synced, so they stay for the user's MeshCore app. Every received packet (PUSH_LOG_RX_DATA) is logged with SNR/RSSI, route,
  payload type and path; contents are never decrypted.
* **Protocol tag** on every session and reception (`protocol`), shown in the top bar, Monitor preset column ("MC 910.525/BW62.5/SF7")
  and map cell details. Map "Both protocols / Meshtastic / MeshCore" selector; mixed views are labelled coverage-only.
* **Heard from** (`heard_id`): the node each reception was heard from directly (MeshCore: last repeater in the flood path, or the
  sender at zero hops; Meshtastic: the sender at zero hops, else the relay byte). Existing Meshtastic rows are back-filled.
* **Known nodes**: positions from MeshCore contacts and adverts, and from the Meshtastic node database.
* **Map layers**: Tile colours (on/off), Known nodes (▲ repeaters, ■ others, coloured once heard), Heard from (one colour per node;
  with one node chosen, lines from each place it was heard to its advertised position), and a Nodes picker that filters tiles,
  points and layers to chosen repeaters.
* Tests and preset changes stay Meshtastic-only; the Test tab explains this for a MeshCore radio.
* Schema v7, bundle and CSV carry `protocol` and `heard_id`.

## Unreleased: Phase A (regression audit), 2026-11-27

### Repository state vs. working copy
| Item | Repo (`main` @ f97c4a8) | Working copy | Action |
|---|---|---|---|
| Bluetooth sync fix (`BleLink.kt`, `RadioClient.kt`, `ProtocolTest.kt`) | Uploaded to the **repo root** by mistake, so not compiled; the real files are unchanged | In place | Move into their folders, delete the root copies |
| `.gitignore`, `.gitattributes` | Missing (the web uploader skips dot-files) | Present | Add |
| CI hardening (`build.yml`: time limits, installer uploaded before smoke test) | Old version | New | Replace |
| Windows crash log (`desktopApp/.../Main.kt`) | Missing | Present | Add |
| Map clipping fix (`MapView.kt`) | Present | Present (plus a comment) | none |
| Compile fixes from first CI runs (`TestScreen.kt`, `AndroidSqlDriver.kt`) | Present | Present | none |

### Tests that actually ran (this phase)
* Core tests, compiled with kotlinc 2.0.21 on Linux against a local test shim and real SQLite:
  repo code **76/76 pass**; working copy **77/77 pass** (adds `stalledHandshakeIsRetriedThenFails`).
* Not run here: Android unit tests, UI compilation, MSI packaging. These only run on GitHub Actions.

### Status of the last build reports
| Component | Compiled | Simulator tested | Hardware tested |
|---|---|---|---|
| core | Yes (local + GitHub Actions, 2026-11-25) | Yes (unit tests + CI self-test) | No |
| Windows app + MSI | Yes (GitHub Actions run on b3e1993, reported green by user) | CI self-test PASS on Windows Server 2025 | Opens on user's Windows PC; no radio connected yet |
| Android app + APK | Yes (GitHub Actions, reported green by user) | No | Installs and opens; BLE connects to a LilyGO T-Echo but stalls at "Syncing…" (unresolved) |
| RAK4631 (target hardware) | — | — | Not tested |
| Latest commit f97c4a8 | **Unknown**: the stray root files do not affect the build, but no result has been seen | | |

### Known open defects
1. Android BLE: stuck at "Syncing…" with a T-Echo. A fix exists in the working copy and is not yet in the repo. **Unverified.**
2. Windows: no Bluetooth (USB serial and TCP only). Planned for Phase B.

## Unreleased: Phase B (Windows Bluetooth LE), 2026-11-27

**Approved approach:** our own small helper program (`meshsurvey-ble.exe`, MIT, C++/WinRT), which the desktop app
runs as a child process and talks to over stdin/stdout. No new libraries; only Windows' built-in Bluetooth API.

### Added
* `desktopApp/native/windows-ble/meshsurvey-ble.cpp` + `build.ps1`: the helper. Scan (Meshtastic service UUID + already-paired
  radios), PIN pairing, connect, FromNum notifications plus a 2 s poll fallback, read-until-empty, write-with-response, link-loss events.
  Static C runtime, no console window, exits when the app does.
* `core/src/jvmShared/.../radio/HelperBle.kt`: `BleHelperProcess`, `BleHelperScan`, `HelperBleLink` (a normal `RadioLink`, so the same
  transmission rules apply as for USB/TCP/Android).
* `desktopApp/.../WindowsBle.kt`: finds the bundled helper; clear reasons when unavailable (not Windows, adapter off/missing, helper missing).
* Connect screen: radios found over Bluetooth on Windows, plus a **Bluetooth PIN** field (default 123456) shown only when needed.
* Installed-app self-test: new `ble_helper` check (helper starts without extra runtimes and answers; CI runners have no adapter → "adapter none").
* CI: builds the helper before packaging the MSI.
* Tests: `HelperBleTest` (7 tests) against `tools/fake-ble-helper.py`, which tests the app side of the protocol only.

### Also included (from Phase A)
* Android BLE "Syncing…" fix: progress count, FromRadio polling, 3 config retries, connect retry on status 133 (`BleLink.kt`, `RadioClient.kt`), with test.
* Windows crash log (`%USERPROFILE%\.meshsurvey\crash.log`), hardened CI workflow, `.gitignore`/`.gitattributes`.

### Preserved
USB serial, TCP, Android BLE, simulator, all safeguards. No defaults changed (Bluetooth is only used if you pick a Bluetooth radio).

### Tests that actually ran
* Core + protocol tests locally (kotlinc 2.0.21, Linux): **84/84 pass** (77 before + 7 new).
* GitHub Actions run 46087213884 (commit after b84f256): **all jobs green**. The C++ helper compiled (first attempt failed: needed C++20,
  fixed), the desktop and Android apps compiled, the MSI was built, and the installed app's self-test passed on Windows Server 2025, including
  `ble_helper: helper runs; adapter none` (the runner has no Bluetooth adapter). Helper size 426 KB.
* **Not yet tested:** Windows Bluetooth with a real adapter and radio; the Android sync fix on the T-Echo.

### Unverified
U-60 … U-64 (see UNVERIFIED.md); checks HV-60 … HV-63 added to HARDWARE_VALIDATION.md.

### New dependencies
None at runtime. At build time: MSVC + Windows SDK on the GitHub Windows runner (already present).

## Unreleased: position sources (user request, 2026-11-27)
* **Radio's own GPS** (Windows and Android): uses the position the connected radio reports about itself (its GPS, or a
  fixed position set in the radio). Held while the radio is stationary; nothing is asserted while it moves; positions
  blurred beyond ~100 m (e.g. default public-channel precision) and stored GPS positions more than 2 h old at connect
  are refused. **Chosen automatically** when no other position source is active (the Windows base-station case);
  Android keeps the phone GPS by default. New fix source `RADIO`.
* **Windows location** (desktop, Windows): Windows' location service through the existing helper (satellite if the
  PC has GPS, else Wi-Fi). IP-address/obfuscated positions and fixes older than 10 s are refused. New fix source `OS_LOCATION`.
  Lets the Windows app go mobile (secondary use) without extra hardware; a USB NMEA GPS also still works.
* Firmware basis checked in source: 2.7.26 `Router::sendLocal` loops locally sent broadcasts back to the phone;
  `Default.h` smart-broadcast minimum 5 min, broadcast default 60 min. Master (2.8) adds `sendOurPositionToPhone` every 60 s.
* Tests: `RadioGpsTest` (7) and `OsLocationTest` (1). Local core suite **92/92 pass**.
* Unverified: U-65, U-66; hardware checks HV-64, HV-65.

## Unreleased: spec round 5, steps 1–2 (audit; equipment profiles and position confidence), 2026-11-27

### Step 1: audit
Baseline: GitHub Actions run 46090544108 green (core-tests, android, windows incl. installed-app self-test). Local core suite 92/92.

### Step 2: implemented
* **Radio GPS without changing channel settings** (spec §15): firmware 2.7.26 source shows `want_config_id = 69420` (config only)
  returns the radio's own NodeInfo with the full-precision position from its node database and no other nodes. While radio GPS is
  the active source the app sends it once a minute (phone API only, no LoRa). Blurred over-the-air broadcasts are now ignored and
  never replace a good position. Status says "assumed stationary" and shows how long ago the position was determined; each
  observation stores `position_age_ms`. It never claims movement, only that "the position changed between reports".
* **Confirm as fixed reference position**: copies the radio's current position into a user-confirmed fixed position (source
  MANUAL), logged in the event log.
* **Equipment profiles** (optional): all user-entered, unknown stays empty; one profile per session (changing it starts a new
  session); radio-reported model/firmware/region/preset/configured TX power/frequency recorded per session, separately. Soft delete.
  Included in export bundles (v2) and imported with their origin device.
* **Measurement confidence** (derived, never alters data): Valid / Limited / Insufficient / Possibly misconfigured / Invalid for
  aggregation, each with reasons; shown per reception in the map cell list and exported in CSV (`confidence`, `confidence_reasons`).
* Schema v4 (see SCHEMA.md). CSV gains columns at the end (existing column order unchanged).

### Tests that ran
Local core suite (kotlinc, real SQLite incl. v4 migration): **102/102 pass**: new `EquipmentTest` (4), `ConfidenceTest` (4), 3 new radio GPS tests.
UI compiled only on GitHub Actions: run 46093944819 **all jobs green** (core-tests, android, windows incl. installed-app self-test).

### Deviations / not yet done
* Sessions themselves are exported but not yet imported from other devices (needed for multi-device consolidation; step 4).
* Transmit-power control (spec §7) is not started; only the configured value is read and recorded.

## Unreleased: hardware-first round (T-Beam Supreme prep), 2026-11-27
* Recorded first user hardware report: T-Echo on Windows over USB logs packets and supplies radio GPS (COMPATIBILITY.md, HARDWARE_VALIDATION.md).
* ESP32 USB: checked against the official Python client: it opens the port with DTR/RTS asserted on Windows, which is
  also jSerialComm's default, so no change to port handling. New: if the radio prints boot messages before answering
  (many ESP32 boards restart when the port opens), the app re-requests its configuration 3 s after the output stops instead
  of waiting 20 s. Test `radioThatRebootsOnPortOpenIsAskedAgainAfterBootOutput`. Core suite 103/103.
* Windows signing: user chose to stay unsigned for now (options documented in WINDOWS_BUILD.md).

## Unreleased: comparison + RF health engine (additional spec, step 1 of 4), 2026-11-27
Order agreed with the user: engine → Windows Compare workspace (map, replay) → HTML reports → themes (with CI-rendered screenshots).
Data path: files first (export/import), live sync later.
* **Sessions import from other devices** (schema v5: `survey_session.origin_device`); crash recovery and session ending
  only touch this device's own sessions.
* **Paired comparison** (`PairCompare`): matches by sender + packet id; classes Both / Reference only / Mobile only /
  Other receiver unavailable / Incompatible settings / Ambiguous; explicit denominators; positions only from recorded
  track points within 10 s; clock offset estimate; receiver separation.
* **Equipment comparison** (`EquipmentCompare`): same-sender, same-100 m-cell strata; medians, percentiles, IQR; dB
  differences with deterministic 95% intervals; automatic limitations.
* **RF health** (`Health`): solo, historical and paired rules with evidence, baseline, sample count, confidence,
  alternatives, inspection and caveats. Rules documented in HEALTH_RULES.md.
* Tests: `AnalysisTest` (11) + session import checks. Core suite 114/114.
* Not yet: UI for any of this (next step), HTML report, themes.

## Unreleased: several radios at once + radio GPS accuracy, 2026-11-27
User reports recorded: T-Beam Supreme (!33601b74, ESP32-S3, firmware 2.7.15) on Windows over **USB** and **Bluetooth**
(PIN from its screen): connects, logs, radio GPS used (accuracy unknown). See COMPATIBILITY.md.
* **Multiple radios**: `Station` holds one `SurveyEngine` per connected radio; each logs as its own receiver (own
  sessions, logging windows, preset, equipment profile), so radios on different presets survey side by side.
  The station position (GPS / Windows location / fixed / one radio's GPS) applies to all. Only the first engine does
  crash recovery, backup reconciliation and suspension records. Schema v6: logging windows per receiver.
  UI: "Connect another", one chip per radio in the top bar (tap to view it), per-radio Disconnect, receiver filter on the map;
  the same connection cannot be opened twice.
* **Radio GPS accuracy**: the precise position comes from the radio's stored copy; the accuracy is estimated from the PDOP
  and satellite count in the radio's latest position broadcast (default firmware flags send PDOP, not HDOP), used for up to 1 h.
* Tests: `StationTest` (3), new radio GPS accuracy test. Core suite 119/119.
* Not yet: a live two-radio comparison view (the engine exists: PairCompare/EquipmentCompare; the screen comes next).

## Unreleased: base-station essentials, 2026-11-27
Decisions (user): build base essentials → live two-radio comparison → seamless drive workflow → real-radio test session;
Google Sheet + Apps Script for optional sharing (opt-in checkboxes, local saves kept, odd readings shared with a tag);
simulation in its own database; ACK tests kept with a spam warning; base station: keep PC awake only.
* **RX-only mode** (Settings switch + always-visible top-bar chip, remembered): blocks every app transmission on every radio,
  enforced in `RadioClient.sendData` (lowest level), A/B controller and preset apply; turning it on stops running test sessions.
  Restoring a radio's original configuration stays allowed. Firmware's own transmissions are explained as not the app's.
* **App transmission counter** per radio with estimated airtime (top bar + Settings).
* **Keep PC awake while logging** (Windows): helper `awake on|off` (SetThreadExecutionState), only while a radio is connected.
* **Simulation isolated**: simulated radios write to `simulation.db`, never to the survey database; real exports report
  `contains_simulated: false`.
* Test screen: spam warning for active tests.
* Tests: RxOnlyTest (2), SimulationIsolationTest (1). Core suite 122/122.
