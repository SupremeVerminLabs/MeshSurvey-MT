# MeshSurvey Lite — LoRa mesh coverage validation and hardware comparison

<p align="center">
  <a href="../../releases/tag/alpha"><b>⬇ Download for Android (.apk)</b></a>
  &nbsp;·&nbsp;
  <a href="../../releases/tag/alpha"><b>⬇ Download for Windows (.msi)</b></a>
  <br>
  <sub>Latest alpha build, updated on every change. Open the page, then pick the file under <b>Assets</b>.
  Install help: <a href="docs/GET_THE_APP.md">GET_THE_APP.md</a></sub>
</p>

<p align="center">
  <img src="docs/screenshots/app/windows-map-and-live.png" alt="MeshSurvey on Windows: the coverage map with SNR squares and the live receptions list side by side" width="100%">
  <br>
  <em>Windows: coverage map and live receptions side by side (Map + live view)</em>
</p>

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/app/android-map.png" alt="Android coverage map" width="100%"><br><b>Map</b><br><sub>Coverage squares, nodes and your track</sub></td>
    <td align="center" width="25%"><img src="docs/screenshots/app/android-chat.png" alt="Android chat conversation" width="100%"><br><b>Chat</b><br><sub>Channels and direct messages, several messages per screen</sub></td>
    <td align="center" width="25%"><img src="docs/screenshots/app/android-compare-radios.png" alt="Android two-radio comparison" width="100%"><br><b>Compare radios</b><br><sub>Two radios, one honest verdict</sub></td>
    <td align="center" width="25%"><img src="docs/screenshots/app/android-radios.png" alt="Android radio and position setup" width="100%"><br><b>Radios</b><br><sub>Connect, pick a position source, listen</sub></td>
  </tr>
</table>

<table>
  <tr>
    <td align="center" width="50%"><img src="docs/screenshots/app/windows-prediction-check.png" alt="Windows prediction overlay compared with measured coverage" width="100%"><br><b>Prediction check</b><br><sub>Measured coverage against a propagation prediction</sub></td>
    <td align="center" width="50%"><img src="docs/screenshots/app/windows-compare-radios.png" alt="Windows two-radio comparison" width="100%"><br><b>Compare radios (Windows)</b><br><sub>Per-radio scores and link-gap check</sub></td>
  </tr>
</table>

<sub>Rendered from the current code with the built-in simulated radio (made-up nodes, no real location); the map background
is blank because the renderer runs offline. Photos of the app with real radios: [docs/screenshots](docs/screenshots/README.md).</sub>

**Wardriving software, but aimed at answering questions:** *Does my coverage match the prediction? Is this antenna better
than that one? Which preset is busy here? Did that repeater move the needle?* MeshSurvey logs what your radios hear,
maps it, and puts it side by side with propagation predictions, other radios, other antennas and other days.

For **stock Meshtastic radios** (MeshCore listen-only support is in progress). Windows and Android. Free and source-available: use, change and share it, but not sell it (see [License](#license)).

> "Meshtastic" is a trademark of Meshtastic LLC and "MeshCore" belongs to its authors; this project is not affiliated with
> either.

## Why another mapping app?
Other apps map mesh coverage too. MeshSurvey is built around **validation and hardware testing**, with wardriving as one way
to collect evidence rather than the only point:

* **Compare, don't just collect** — several radios logging at once (each its own session, preset and equipment profile),
  measured coverage vs. a **Meshtastic Site Planner** prediction, per-node "heard from" maps, equipment comparison and RF
  health checks with explicit sample counts. Comparing *software* (firmware versions, MeshCore vs Meshtastic side by side) is
  the next step.
* **No admin rights, no accounts, no server needed** — the Windows installer is per-user (no administrator approval needed); the
  Android app installs as an APK. Nothing to sign up for.
* **Completely offline if you want** — all data stays in a local database; maps work from cached or MBTiles tiles; place
  names come from a bundled offline gazetteer. Uploading to the community is optional and happens only when you approve a
  session after a preview. A fresh install shows the community coverage layer (view only; viewing contacts the community
  server). **Offline mode** (Settings → Map tiles) or Community → **Off** keeps the app fully local.
* **Passive first** — listening never transmits. Tests are explicit, finite and rate-limited, with an RX-only switch that
  blocks every transmission the app could cause.
* **Honest data** — measured values are never interpolated or invented; unknowns stay unknown; simulated data lives in a
  separate database and can never be shared; questionable values are kept and flagged, not silently dropped.

## What it does
| Area | Features |
|---|---|
| **Logging** | Every reception with time, position (GPS accuracy and age), RSSI/SNR, hops, relay, preset, frequency, protocol. USB serial, Bluetooth (Windows helper and Android), TCP. Several radios at once. Message contents are never stored. |
| **Position** | Phone GPS, USB NMEA GPS, Windows location, the radio's own GPS (stationary), or a fixed position. |
| **Map** | SNR/RSSI tiles (37 m to 2 km), points, tracks, known nodes, per-node "heard from" layers, filters by protocol, preset, time, signal, receiver. |
| **Validation** | Import a Site Planner GeoJSON prediction; per cell: agrees / stronger / weaker / heard where nothing was predicted / passed through without hearing it, with denominators. |
| **Hardware testing** | Consent-based A/B link tests between radios you control (participation codes, ACK vs direct-only), temporary test presets with byte-exact restore, equipment profiles, two-radio comparison, RF health rules. |
| **Adaptive pings** | Test pings that follow you: one on entering each untested ≈37 m square, backing off (30 s → 2 h) when you stop; a beacon mode for a fixed node (≥ 60 s, ≤ 1 h, restartable by DM); optional 5-character DM answers for senders without MeshSurvey. Airtime-capped. See [ADAPTIVE_PINGS.md](docs/ADAPTIVE_PINGS.md). |
| **History** | Every survey day named by date and place (offline), opens the map for just that day. |
| **Community (optional)** | Per-session, explicitly approved (manual-only), pseudonymous contributions of ≈37 m squares to the project's community server (Cloudflare Worker + D1) or a compatible server you run; privacy zones, rechecked before a resumed upload; receipts and withdrawal; a community coverage layer you can view without contributing. See [COMMUNITY.md](docs/COMMUNITY.md). |
| **Export** | CSV, GeoJSON, JSON bundle (import on another device without duplicates). |

## Status
**An AI-assisted hobby prototype with early hardware evidence.** It does not claim calibrated accuracy, validated privacy or
superiority to other tools. Builds come from GitHub Actions on every push (tests, Android APK, Windows MSI, and rendered
screenshots of the UI); files from ordinary pushes are named `-dev-untested` until a recorded hardware run in
[HARDWARE_VALIDATION.md](docs/HARDWARE_VALIDATION.md) covers them.
Screenshots from real hardware are in [docs/screenshots](docs/screenshots/README.md).

* Checked on hardware so far: Windows with a LilyGO T-Echo (USB, radio GPS) and a T-Beam Supreme (USB and Bluetooth), two
  radios at once. Android and many newer features are **not yet hardware-validated**; see
  [HARDWARE_VALIDATION.md](docs/HARDWARE_VALIDATION.md) and the open items in [UNVERIFIED.md](docs/UNVERIFIED.md).
* The Windows build is not code-signed yet, so SmartScreen may warn on first run (More info → Run anyway). Tagged releases
  include `SHA256SUMS.txt` to check the downloads.
* Your survey database stays on your device and is **not encrypted** (it holds your tracks). Android backups are turned off for
  it; protect the device, and delete sessions you don't want kept (Settings → Data).
* Current state, decisions and pending work: [PROJECT_STATUS.md](PROJECT_STATUS.md). Changes: [CHANGELOG](docs/CHANGELOG.md).

## Get it
**[Download the latest alpha](../../releases/tag/alpha)** — under **Assets** pick the Android `.apk` or the Windows `.msi`
(plus `SHA256SUMS.txt` to check them). No build tools and no GitHub sign-in needed. Install steps:
[GET_THE_APP.md](docs/GET_THE_APP.md). Alpha builds are not yet hardware-validated (see Status).

Build yourself:
```bash
./gradlew :desktopApp:run            # desktop
./gradlew :androidApp:assembleDebug  # Android APK
tools/verify-core.sh                 # core tests without an Android SDK
node tools/community/test.js         # community sheet script tests
```
First use: **Setup** tab → connect a radio → choose a position source → *Just listen*. Try the **Simulated radio** without
hardware. Guide: [USER_GUIDE.md](docs/USER_GUIDE.md).

## Network etiquette (enforced in code)
Listening sends nothing. The app transmits only what you start, and **RX-only** (the chip in the top bar) blocks every
transmission from the app. RX-only is off by default; experimental transmit features are on unless switched off.
* **A/B tests:** test payloads only to a target you confirmed; finite runs, at most 2 % airtime in any 10 minutes (the interval
  is raised to fit), paused while the channel is over 25 % busy. Optional coarse position: the ≈37 m square, never inside a
  privacy zone.
* **Adaptive pings:** never faster than 15 s, at most 3 % airtime in any 10 minutes, paused over 25 % busy.
* **Reference answers (optional):** ≤ 5-character answers to direct messages during a reference session, paused over 25 % busy.
* **Active probes (Map → Active, experimental):** MeshCore pings on the public #wardriving channel, discovery and trace;
  Meshtastic traceroute and private-channel pings. They are spaced by the chosen profile (fastest: every 15 s, also when
  standing still), at least 5 s apart, and have **no airtime budget or busy-channel pause**. With "share coordinates" on, a
  MeshCore ping carries your exact position (privacy zones are not applied). Both are deliberate choices (2026-12-09).
* **Chat (Chat tab):** only the text you type and send, on a channel the radio already has or to one node.

**Changes to radios.** Nothing is written to a radio unless you start it and confirm it. These are all the writes:
* **Temporary test preset:** a user-approved LoRa preset for a test, restored byte-for-byte.
* **Radio settings (Settings → Radio settings, Meshtastic 2.3–2.7):** preset, region, power, hops, role and position
  broadcast of the connected radio. You review the change first; the current settings are saved before the first write and
  can be written back. Managed radios are not edited.
* **Remote admin, Meshtastic (Test → Remote admin):** reads, reboot, and changes to role, rebroadcast, node-info and position
  intervals, GPS mode, hop limit, TX power and preset on a node that lists this radio as an admin. Each change is shown
  before it is sent; the rest of the node's settings stay as they were.
* **Remote admin, MeshCore (Node admin, needs experimental transmit):** log in with the node's password (never stored), read
  status and telemetry, and send CLI commands. Commands that change the node (name, TX power, repeat, flood and advert
  settings, delays, position, clock, reboot) need a second confirmation that names the node. Password, radio and frequency
  changes, erase and firmware updates are refused.
* **Channels:** Meshtastic: the private "meshsurvey" channel for channel pings, added to an empty slot when you confirm, and
  only when the radio listed all 8 slots. MeshCore: the public #wardriving channel, added to a slot the radio reports empty
  when you press Add under Pings (adding it on connect is there as a switch, off by default). A used slot is never replaced.
* Never: MQTT, node-info requests, firmware updates, password or frequency changes on another node.

## Documentation
| | |
|---|---|
| [User guide](docs/USER_GUIDE.md) · [Get the app](docs/GET_THE_APP.md) | Using the app; downloading builds |
| [Community sharing](docs/COMMUNITY.md) | What is shared, privacy, the community server, the legacy sheet script |
| [Compatibility](docs/COMPATIBILITY.md) · [Hardware validation](docs/HARDWARE_VALIDATION.md) · [Unverified](docs/UNVERIFIED.md) | What is tested and what is not |
| [Architecture](docs/ARCHITECTURE.md) · [Schema](docs/SCHEMA.md) · [Building](docs/BUILDING.md) · [Windows build](docs/WINDOWS_BUILD.md) | Internals |
| [API capabilities](docs/API_CAPABILITIES.md) · [Firmware verification](docs/FIRMWARE_VERIFICATION.md) · [Frequency](docs/FREQUENCY.md) · [Health rules](docs/HEALTH_RULES.md) | Background and method |
| [Limitations](docs/LIMITATIONS.md) | Known limits |

## Credits
Map tiles © OpenStreetMap contributors. Offline place names: GeoNames (CC BY 4.0). Prediction import: Meshtastic Site Planner
GeoJSON. On-device prediction: NTIA Irregular Terrain Model (github.com/NTIA/itm, translated to Kotlin; public domain in the
US) over NASA SRTM terrain (AWS Open Data terrain tiles or USGS EarthExplorer). Inspired by MeshMapper for MeshCore.

## License
MeshSurvey is under the **Supreme Vermin Labs Community License 1.0** ([LICENSE](LICENSE)). In short:

* Free to download and use, at home or at work, with no time limit.
* The source code is open to read, learn from, change and reuse.
* You may share it and your changed versions free of charge, keeping the licence and credit to Supreme Vermin Labs with a
  link back here. Changed versions need their own name and icon.
* Selling the app or a changed version (including paid downloads, subscriptions, paid features or ads) needs written
  permission from Supreme Vermin Labs. Charging for your own work with it, such as installing radios or surveying, is fine.
* The MeshSurvey name, logo and artwork are reserved to Supreme Vermin Labs.
* Parts made by others keep their own licences; [NOTICE](NOTICE) lists them.

This is a source-available licence, not an OSI-approved open source licence. Versions released before this change were
published under the MIT licence and stay MIT for anyone who got them. To ask about commercial use, open an issue here.
Contributions to this repository are accepted on the terms in section 6 of the licence.
