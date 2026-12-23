# Project status — MeshSurvey Lite

Compact handoff file (kept current; details in `docs/`). Last updated 2026-12-20 (see the dated sections at the end for what changed since 2026-11-28).

## Version and build
* Versions come from CI: `0.1.<run number>` on `main`, tags `v*` make releases. Unsigned MSI (decision: stay unsigned for now).
* CI (`.github/workflows/build.yml`): core tests (Gradle, real SQLite), Android APK, Windows MSI + installed-app self-test,
  **screens** (renders the real UI with simulated data at phone/desktop sizes, dark/light; PNGs as artifact and base64 in the log).
* Local quick check: `tools/verify-core.sh` (kotlinc + Python SQLite bridge) — 816 tests (2026-12-20); `node tools/community/test.js` for the sheet script.

## Implemented
* Passive logging (Meshtastic phone API) over USB serial, TCP, Android BLE, Windows BLE (own C++/WinRT helper); several radios
  at once, each its own engine/session; station position shared.
* Position: phone GPS, NMEA USB GPS, Windows location, manual, radio's own GPS (stationary).
* A/B tests (Meshtastic only) with RX-only switch, airtime limits, participation codes; temporary preset change with byte-exact restore.
* Analysis: confidence classes, pair/equipment comparison, RF health rules; exports CSV/JSON bundle (v2) with import.
* MeshCore (listen-only): protocol probe on USB, NUS service on Windows BLE, PUSH_LOG_RX_DATA logging, contacts/adverts → known nodes.
* Map: coverage tiles (SNR/RSSI), points, track, tests, known nodes, heard-from per node, node picker, filters dialog, layers menu.
* Coverage prediction: Site Planner GeoJSON import, per-cell measured vs predicted (agree/stronger/weaker/heard-not-predicted/
  passed-not-heard), summary with denominators.
* History tab: days named by date + main place (offline GeoNames, CC BY 4.0); a day opens the map limited to that day.
* Community sharing v2 (docs/COMMUNITY.md): per-session explicit contributions to a Google Sheet (default destination built in),
  statuses/receipts/withdrawal, privacy zones, review-safe sheet layout, cached community map layer. Not yet run against the live sheet.
* Result cards, side-by-side live view, guided test, drive replay, logo + FDE tan theme, map loading off the UI thread (2026-11-28).
* Remote admin (read status, reboot) for own nodes; temporary test preset restores on Disconnect / next connect. Not hardware tested.
* Adaptive pings (docs/ADAPTIVE_PINGS.md): moving and beacon modes, DM restart, observer DM answers. Not hardware tested.
* Community hardening (2026-11-28): see docs/COMMUNITY.md "Protection against bad data". Script must be redeployed.
* Radio GPS accuracy: last broadcast DOP kept 24 h, persisted per radio, also taken from a second radio hearing the broadcast.
* UI: dark theme default, Light/System in Settings; phone-width layout below 600 dp (wrapping top bar, compact monitor columns,
  collapsible panels).

## Validation status (hardware)
* Verified by the user: Windows app runs; T-Echo USB + radio GPS; T-Beam Supreme (fw 2.7.15) USB and BLE; two radios at once.
* Not yet verified: Android after the BLE fixes; A/B ACK tests and preset restore on real radios; keep-awake; MeshCore
  (Windows BLE connect to a MeshCore companion stalls — parked at the user's request); prediction comparison with a real export;
  the new layouts on a real phone (only CI renders so far).

## Known issues / limits
* MeshCore BLE on Windows: connection stalls before "connected" (needs a log from the helper's new step messages).
* Packet ids/"heard from" for relayed packets are 1-byte prefixes and may be ambiguous; shown as "possibly".

## Pending (agreed order)
1. Live two-radio comparison view. 2. Drive workflow (QR pairing, Start drive, optional Google Sheet sharing with opt-in,
   oddity tags, never simulated data). 3. Real-radio guided test session. Then compare workspace, replay, HTML reports.
* Done 2026-11-28: battery icon on the radio chip; Enter/tap-outside closes the keyboard; map mode bar (Passive / Send ping /
  STOP; STOP also in the top bar while sending). Hybrid wired 2026-11-28 (adaptive pings, experimental, default 15–60 s, 2 h).
* Queued (user, 2026-11-28): **sender position in pings** — add the sender's position (phone/station GPS, ~8 bytes: lat/lon
  as scaled int32, coarsened to the ≈37 m square for privacy) to the test payload (v3, airtime +8 bytes, airtime budget updated),
  so Device B can paint live "heard a ping from an emitter here" tiles on its map without a bundle import. Older receivers
  must keep decoding v2. Respect privacy zones (no position inside a zone). Later, for normal use: watching the PC remotely.
* **Pre-test hardening done (2026-11-28)** — audit steps 1–3 (see CHANGELOG). Still open from the audit: signing-key migration
  (PS-05), community sheet atomicity/retries/privacy (PS-01…04, 07–10), statistics rework (MI-01, 03, 07–09), Android lifecycle
  (GUI-04, 16, 17), remaining P2/P3.
* **Independent code review remediation** (docs/REVIEW_REMEDIATION.md): first pass done (2, 5, 7, 12, 13 fixed); 1, 3, 4, 6, 8, 9,
  10, 11, 14 open for the higher-effort pass.
* Lab tab (2026-11-28): before/after, link margin advisor, A/B/A experiment, antenna pattern, site scout, mesh doctor, group
  compare, HTML report — experimental, not hardware tested.
* Requested for a later major update (not started): optional username to tag uploads + a basic top-5 contributor leaderboard
  (opt-in; needs a schema change in the sheet script and a public, privacy-safe leaderboard response).
* Done 2026-11-28: community security hardening (except a 2-submitter threshold: the user decided one contributor may publish
  valid-looking data) and adaptive pings.
* Sidelined: SHORT_TURBO test default, multi-preset listen scan, TX power control, Site Planner auto-run.
  (Done 2026-12-08: keep-screen-on, session list with delete in History, GitHub Actions bumped to Node 24 versions.)

## Decisions
* Passive-first; app transmits only on explicit user action; RX-only enforced in `RadioClient`. MeshCore: local commands only.
* Simulated data in a separate database; never uploaded.
* Adaptive pings (user-designed 2026-11-28): fastest 15 s only into new squares; 30 s → fixed 2 h back-off; beacon ≥ 60 s, ≤ 1 h,
  DM restart from its target only; caps 3 %/10 min, 240/h, pause > 25 % busy. The only text the app sends: ≤ 5-character DM
  answers, opt-in, during a reference session. Community tiles: one contributor may publish valid-looking data.
* Remote admin limited to read + reboot (user decision 2026-11-28); remote preset changes over the mesh: not now (stranding risk).
* Protocol tag on every session and reception; comparisons stay within one protocol.

## Queued work and model plan (2026-11-28)
Round A, Opus 5.5 at high effort, one item per request:
1. Field-test fixes and Android lifecycle (GUI-04, GUI-16, GUI-17/FN-14).
2. ~~Dual-radio tab with setup checklist and link-gap exclusion~~ — done 2026-11-28 (core tests pass; UI compiled in CI; hardware unverified, HV-77).
3. Sender position in ping payload (v3, +8 bytes, coarsened, none inside privacy zones).
4. Statistics rework (MI-01, 03, 07-09), then signing-key migration and community sheet hardening (PS-01..05, 07-10, 13).
5. LAN transfer to the PC (mDNS discovery, pairing code, receive switch off by default), later live remote view.
Done 2026-11-28 (user request): radio settings editor with per-radio saved copy and Restore last save; Bluetooth PIN asked for during pairing (HV-78, HV-79 pending).
Round B, Sonnet 5 at medium effort: shareable result card, farthest heard, silence alert, hop breakdown, noise-floor plot, time-of-day heatmap, antenna notes on the card.
Optional before a tagged release: one independent review on Fable 5.2 (needs usage credits).

## 2026-11-29 overnight checkpoint
See docs/HANDOFF.md for what was done, what is next and which model to use for each item.

## Status 2026-12-08
* **Versions and updates:** CI run number = Android version code. Every green push to `main` replaces the rolling `alpha` pre-release;
  a tag `vX.Y.0` publishes a beta. The app (Android release builds, installed Windows app) updates itself from Settings → Updates
  (Alpha or Beta channel, manual check; SHA-256 verified). Owner confirmed an in-app update 171 → 172. See docs/UPDATES.md.
* **Signing:** Android release APKs use a private key from GitHub secrets (docs/SIGNING.md); debug builds keep the public test key.
  Windows MSI still unsigned (SignPath decision pending).
* **Hardware-verified:** MeshCore over Bluetooth on Android connects (alpha 175). Everything else in "Not yet verified" above stands.
* **New and unverified on hardware:** active probes (Tools → Pings): MeshCore TX ping/discovery/trace like MeshMapper, Meshtastic
  private-channel ping and traceroute, Hybrid, map Probes layer, probes in CSV/GeoJSON exports (docs/superpowers/specs/2026-12-08-active-probes-design.md).
  These transmit, so a hardware session needs the owner present.
* **Open:** Windows signing, statistics rework,
  review items #3/#4/#6, community sheet redeploy, LAN transfer, Ultra Lite ports, leaderboard.
* **iOS (decided 2026-12-10):** not part of this repository. Branch `experimental/ios-port` (Codex, launch crash never diagnosed) stays unmerged as reference; a port would be a new repository based on this one's common code.

## Status 2026-12-20
* **In main since 2026-12-08 (PRs 11-40):** audit fixes from 2026-12-15 (all 14), Field Edition tools on in every build
  (chat, Node admin for MeshCore, remote admin and radio settings editor for Meshtastic, fleet, observer, routes, offline maps,
  RF calculators, network simulator), Repeater web / Network view (Web, Galaxy, Terrain; "Fill the map" guesses drawn dashed),
  up to 4 radios from one search with a connect progress bar, network clips (GIF, MP4), moving studies, Quick checks, Layers on
  Compare and Link test, hardware view, position and route gap checks, community squares layer on by default, the WisBlock node
  builder (pre-alpha; RAK part files are not in the repo), and the Supreme Vermin Labs Community License 1.0.
* **MeshCore is no longer listen-only:** it sends chat messages you type, and with experimental transmit on also #wardriving
  pings, discovery, traces and remote admin requests; README "Network etiquette" lists every radio write.
* **Not yet run on real hardware:** everything above except what HARDWARE_VALIDATION.md records. The newest alpha has had no
  phone or radio run.
* **Audit 2026-12-20:** a Meshtastic channel is only added when the radio listed all 8 slots (a lost entry could hide a channel
  in use); `tools/verify-core.sh` runs again (816 tests, no Android SDK).
* **Next (Astra 07 pack):** follow one bad minute across map, receivers and topology (one shared playhead, evidence, incident
  bookmarks); then connected tools; then read-only protocol imports one adapter at a time (Reticulum/RNode, APRS, ChirpStack),
  no new sending path.

## To do at the next major push
* **Fix the author on commit `277a5ce` (2026-11-29).** It was recorded as `Vermin <vermin@users.noreply.github.com>`, which
  GitHub credits to an unrelated account. Change it to the project's own author. This rewrites every commit since then and
  needs a force push of `main`, so: finish or merge open branches first, save a backup branch, check tags and releases
  afterwards, and get the owner's OK just before pushing. A `.mailmap` file does not change GitHub's contributor list.
* **Commit identity, every session and tool:** `git config user.name Claude` and `git config user.email noreply@anthropic.com`
  (or the owner's own GitHub no-reply address). Never a guessed `name@users.noreply.github.com`: GitHub credits it to
  whoever owns that name. CI's core-tests job now fails a push or PR that adds a commit under any other identity
  (`tools/ci/check-authors.sh`), and `.mailmap` maps the old commit to the owner in `git log`.
