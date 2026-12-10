# Hardware test script — probes, updates and the December 2026 batch

The order to run the features that have only been compiled and unit-tested. It is written for one session with the owner
present: **nothing here runs with the owner away**, and every step marked **TX** needs the owner's go-ahead for that step.
Results go into `docs/HARDWARE_VALIDATION.md` (checks HV-83 to HV-97) with the build number, radios, transport and evidence.

## Before starting

* **Build:** the newest alpha (Settings → About shows the build number). Same build on the PC and the phone.
* **Radios** (as on 2026-12-01): Meshtastic T-Beam `!33601b74` (USB) and Heltec V3 `!b03bce2c` (USB), US MEDIUM_FAST;
  MeshCore RAK4631 "SVA4" and Heltec V3 "SVA2" (Bluetooth companion firmware). Android phone with phone GPS.
* **MeshCore echoes need a MeshCore repeater in range** (one of yours or a local one). Companion radios do not repeat, so
  with no repeater the MeshCore TX ping can only show "no repeater echoed it".
* **Back up first:** Settings → Data → Export → Full bundle on each device. Note each radio's channel list (official app or
  the Pings screen's "Check again"), so a channel added by the test can be compared and removed afterwards if wanted.
* **Evidence for each step:** screenshot of the screen named, the event log line, and for exports the saved file.
* **Stop rule:** anything unexpected on air (a send you did not press, a send after Stop/RX-only, a changed channel slot other
  than the empty one): press Stop, turn RX-only on, write down the time, and stop the session there.

## Part 1 — no transmissions

| Step | Check | TX? | Pass when |
|---|---|---|---|
| HV-83 | Phone: Settings → Appearance → **Keep the screen on** on; leave the app in front 5 min; turn it off; screen dims as usual | No | Screen stays on only while the switch is on; the setting survives an app restart |
| HV-84 | **History → Sessions**: delete one short test session (not the running one); its day updates or disappears; the running session shows "logging" and has no Delete | No | Deleted session gone from History and Settings → Data → Sessions; its probes gone from the map |
| HV-85 | **Exports:** Settings → Data → Export → Probes (CSV) and Map data (GeoJSON), after Part 3 has made some probes | No | CSV opens in a spreadsheet, one row per probe; GeoJSON opens in a GIS viewer (e.g. geojson.io) with `kind: probe` points |
| HV-86 | **In-app update** on the platform not tried yet (Android "Install unknown apps" prompt, or the Windows MSI upgrade): be one alpha behind, Settings → Updates → Alpha → Check → Download and install | No (download only) | Installs over the old build, data kept, About shows the new build |

## Part 2 — MeshCore probes (RAK "SVA4" over Bluetooth; one radio is enough)

| Step | Check | TX? | Pass when |
|---|---|---|---|
| HV-87 | Turn RX-only off with the MeshCore radio connected (Pings → "Add it automatically" on) | Config write, no RF | #wardriving appears in the first empty slot by itself (or an existing #wardriving is reused); no other slot changed |
| HV-88 | **TX ping**, anonymous (coordinates off), near a repeater | **TX: 1 channel message** | Result "N repeaters"; the echoing repeater's id matches its key prefix; nothing else sent (event log) |
| HV-89 | **Discover repeaters** | **TX: 1 zero-hop request** | Nearby repeaters listed with SNR both ways within 7 s |
| HV-90 | **Trace** one repeater picked from the list | **TX: 1 trace** | "via xx: … dB there, … dB back" |
| HV-91 | **CARpeater filter:** pick the nearest repeater as "my CARpeater", TX ping again; then "Ignore very strong signals" with the radio next to a repeater (≥ −30 dBm), ping once with the filter on and once off | **TX: 3 channel messages** | Echo only through the CARpeater is not credited; strong echo dropped with the filter on, credited with it off |

## Part 3 — Meshtastic probes (T-Beam + Heltec on the PC, the second radio as the neighbour)

| Step | Check | TX? | Pass when |
|---|---|---|---|
| HV-92 | Pings → **Add the channel to slot N** ("meshsurvey", random key) on the T-Beam | Config write (radio reloads) | Only slot N added; the radio reconnects by itself; no other setting changed |
| HV-93 | **Channel ping** with the Heltec powered and nearby; then with the Heltec off | **TX: 2 broadcasts on the private channel** | Heltec on: "repeated by a neighbour"; Heltec off: "not repeated" / "no neighbour repeated it" |
| HV-94 | **Traceroute** to the Heltec picked from the list | **TX: 1 traceroute (+ reply)** | Route and SNR both ways shown; a second traceroute within 30 s is refused |

## Part 4 — Active and Stop (phone, owner drives; RX-only off only for this part)

| Step | Check | TX? | Pass when |
|---|---|---|---|
| HV-95 | Before driving: Active on, then **top-bar Stop**; Active on again, then the big **Stop sending** on Pings; Active on again, then RX-only on | **TX: up to 3 pings** | Each one ends Active at once (switch off, note "Active stopped: …"); no send after it (event log) |
| HV-96 | **Short drive** (10–15 min) from the **Map tab**, MeshCore radio on the phone: Active on Liberal for half, Conservative for the rest, through new squares and back over two heard ones | **TX: Liberal one probe every 15 s (ping and discovery alternating); Conservative every 30 s after 25 m** | Map status shows "Next ping / Listening / Deferred / Skipped" as expected; heard squares show "Deferred"; map Probes layer matches the route |
| HV-97 | Same with a Meshtastic radio (channel ping each interval; traceroute every other interval if a target is set) | **TX: one broadcast every ≥ 30 s** | Never closer than 30 s, even on Liberal; traceroutes ≥ 30 s apart |
| HV-98 | Map tab, GPS on: **Follow** while walking or driving, then drag the map; **Hold** then try to pan and pinch; **Fit** | none (RX only) | Follow keeps the dot in the middle and switches off on a drag; Hold blocks pan and zoom but a tap on a square still opens it; Fit shows all data; scale bar reads sensibly |
| HV-99 | Phone and PC: Map → Predictions → Predict on this device. **Import** the 4 USGS GeoTIFFs on the PC; on the phone **Download Bay Area**; then predict 30 km from a known node | none (RX only; downloads ≈45 MB on the phone) | Tiles listed (about 1–1.5 MB each); prediction finishes with progress, Cancel works; bands appear on the map and the node is already chosen as transmitter |
| HV-100 | Same node in the Site Planner (same height, power, gains, 50 % / 90 %), Export → GeoJSON, import it next to the on-device one | none | Bands look alike; drive comparison (if any) gives a similar median difference for both |

## Afterwards

* Turn RX-only back on if that is how the radios normally run. Remove the added channels if not wanted (official app).
* Export Probes (CSV) from each device (HV-85) and keep the files with the session notes.
* Fill in the HV-83 to HV-100 rows in `docs/HARDWARE_VALIDATION.md`, and move each covered item off `docs/UNVERIFIED.md`.
