# Checkpoint

## Wrap-up batch, 2026-12-08 (branch `wrapup-batch`)

**Done:** probes in CSV/GeoJSON exports; Stop during Hybrid (top bar and big button on Pings); keep-screen-on (Android); sessions
list with delete in History; CI actions on Node 24 versions; local stale branches deleted; status file refreshed.
**Owner to do:** delete these remote branches on GitHub (this session cannot): community-batch2, docs/wardrive-2026-12-02,
dual-pairs-stop, mc-ble-attempt1, mc-ble-silent-msg, review/codex-followups, rssi-zero, usb-ble-hint (its change is already in main).
**Check after merge:** the alpha and beta jobs use the new artifact/release action versions; the next alpha publish is the first run of them.

## Active probes, 2026-12-08 (branch `active-probes`, CI build #178 green)

**Done:** Tools → Pings. MeshCore TX ping / discovery / trace like MeshMapper; Meshtastic private-channel ping (implicit ACK)
and traceroute; Hybrid; map Probes layer. Owner decisions recorded in `docs/superpowers/specs/2026-12-08-active-probes-design.md`.

**Needs a hardware run (owner present; these transmit):** MeshCore: add #wardriving, TX ping heard by a nearby repeater (echo
credited), discovery answers, trace. Meshtastic: add "meshsurvey" channel (the radio may reload), channel ping repeated by a
second node, traceroute to it. Check that Stop and RX-only end Hybrid. Unverified: MeshCore MAC derivation (matching does not
depend on it), firmware 1.14+ multi-byte path hashes in echoes.

## In-app updates, 2026-12-08 (main, CI build #171)

**Done:** Settings → Updates (Android release builds, installed Windows app): Beta (default) or Alpha channel, manual
"Check for updates" only, download verified against `update.json` (HTTPS, size, SHA-256), then Android's installer or the
Windows MSI. CI publishes the rolling `alpha` pre-release from every green `main` build (first: build 171) and beta releases
from `vX.Y.0` tags. Owner guide: `docs/UPDATES.md`. Offline tests: UpdatesTest 14, UpdateFilesTest 4.

**Owner test, 2026-12-08:** build 171 found alpha 172 and updated to it in the app (owner reported "it worked").

**Still to check:** whichever platform was not tried of: install prompt and "Install unknown apps" flow on Android, msiexec upgrade and app close on
Windows. First Android install of a private-key build needs one uninstall (export data first). No beta tagged yet.

## Android release signing, 2026-12-08 (`android-release-signing`)

**Done:** release APKs sign with a private key supplied by four GitHub Actions secrets (names in `docs/SIGNING.md`). Debug APKs keep the
public test key. Tagged `v*` builds fail without the key. CI run #166 (build, branch `android-release-signing`) passed all jobs; its log
shows the release APK signed with a private key (SHA-256 `46ebef4d...23801`) and the debug APK with the test key.

**Not done / unverified:** not installed on a device. The first build signed with the new key cannot update an APK signed with the old
test key, so each phone needs one uninstall (export data first). Windows MSI is not code-signed. There is still no in-app updater.
No release, tag or Worker/D1 change.

## Android UI polish, 2026-12-07 (merged to main 2026-12-08)

Branch commits `0b0b46d`..`eb0968e` on top of main `867e2a5`; CI run 47944122420 (#153) green; debug APK artifact
`MeshSurvey-Android-debug-APK`. Before/after: `docs/screenshots/android-ui-polish-before-after.png`. Merged to main on 2026-12-08 at the owner's request,
after in-app updates; the device checks below are still open and reach testers through the alpha channel.

**Needs a real Android device (none of this is shown by renders):**
1. System Back and the predictive back gesture: child screen → origin, tab → Map, Map → exit; map sheets and packet details close first.
2. Insets: status bar, gesture bar, display cutout, keyboard over the Settings page and filters; landscape with the nav bar at the side.
3. System font size at the largest setting and display size Large: phone bar labels, map entry buttons, packet rows.
4. Tools menu opening and closing; Settings page scroll; map sheet scroll while panning the map behind it.
5. The map keeps its position and zoom across tab switches and after Back.
6. With radios: no radio, one, two (Compare), a reconnect (pill says Connection lost, then Listening), GPS denied (pill says GPS: no
   permission), location off, and an active test (pill says Sending, Stop strip visible with a sheet open; Stop ends sending and
   logging continues). Active tests need your explicit go-ahead.

## Dual page per protocol pair, Stop, A/B and Android basics, 2026-12-02: 0.1.138 (`b59ea95`)

**Shipped:** `d302ac8` (Dual: one comparison per protocol pair via `DualPairing.sections`; a large Stop per pair that freezes the run
and stops that pair's transmit tests via `Station.stopPair`; a compact red "Stop" first in the top bar's status chip row on every tab,
thin strip on the Map tab, shown only while a Dual run is live or the app is sending). CI run #136 green, main fast-forwarded.
0.1.136 **crashed** as radios connected (unkeyed `collectAsState` loops in `stoppableRunning`); fixed in `b59ea95`, CI run #138 green
(https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/46928284438), main fast-forwarded. Attempt 1 of 3.

* **Windows, four radios, 0.1.138 (owner's report):** both sections counting; one pair's Stop freezes it while the other runs; a MeshCore
  disconnect/reconnect leaves the Meshtastic run alone; top-bar Stop from Monitor stops both runs. Top-bar Stop seen missing once on
  Monitor with one run live, not reproduced (screen capture showed it). Section screenshots not taken.
* **A/B transmit test (owner-requested, Meshtastic COM4 → COM8):** run 1 inconclusive (COM4's link stalled 09:08:07–09:09:57, session
  ended "radio connection lost", 0 of 2 heard; cause unknown); run 2 **5 of 5 delivered and logged by B**. RSSI null for pings 2–5.
* **Android 13 (S20 FE SM-G781U), Meshtastic "SVA1" over Bluetooth, 0.1.138:** logging, foreground service and notification correct;
  logging continued with the screen off and locked for ~13 min (333 → 385), **but the phone was charging over USB**, so Doze was not
  exercised. Not run: the 308c334 denied-permission checks (all permissions already granted); Dual (one radio on the phone).
  Android 14/15 foreground-service rules still need a newer phone. MeshCore over Bluetooth on Android: n.a. (MM-01).
* **IND-01 pass:** a second launch was refused with the "already running" dialog; the running copy was unaffected.
* **PC → Android A/B (owner-requested):** T-Beam on the PC → "SVA1" on the phone: ping 1 rejected `PKI_UNKNOWN_PUBKEY` (first DM
  between the nodes), pings 2–5 delivered; the phone's Device B recorded 4 of 4 (first hardware run of the Android B role).
* **Top-bar Stop on the phone:** first chip in the status row (wraps to two rows); shown only while something stoppable ran.
* **Two-phone wardrive (not confirmed):** S20 FE locked, OnePlus screen on and charging, one node each, ~10–20 miles listen-only;
  both uploaded. Community server returned data for the area; today's two uploads not individually confirmed (the public aggregate
  has no upload times or sessions; it holds MEDIUM_FAST and LONG_FAST squares from all uploads). Still needed: each phone's preset,
  upload receipts (accepted parts) and session details (duration, observations, nodes heard, gaps on the locked S20 FE).
  Privacy-zone question for the busiest (likely stationary) square is with the owner.
* **Quick pass (explained):** the COM4 stall was the T-Beam dropping off USB (Windows "surprise removed" 09:09:47), not the app;
  the missing RSSI was 0 dBm omitted by protobuf (decoder fixed, `ProtocolTest.snrZeroVsUnknown`); 3 Bluetooth helpers = keep-awake
  + 2 MeshCore links (correct). No new crash on either device.
* **Open:** test pings are still written (and marked SENT) while the link is flagged silent; the once-missing top-bar Stop.
* adb: Google platform-tools 37.0.3 in `%LOCALAPPDATA%\platform-tools` (outside the repo, not on PATH).
* Details: `HARDWARE_VALIDATION.md`, 2026-12-02 rows.

## 4-radio passive RX smoke test, 2026-12-01: 0.1.133 (`06ad307`)

Two USB Meshtastic radios (COM4 T-Beam, COM8 Heltec) and two Bluetooth MeshCore radios (RAK "SVA4", Heltec "SVA2", both v1.18.0)
in one MeshSurvey, RX-only on, Community off, 5 minutes, then each MeshCore radio disconnected and reconnected.

* **Works:** independent sessions and logging per radio; 0 attribution mismatches in 371 observations; Meshtastic A/B 18 of 18 matched
  (20 of 20 during the reconnects); MeshCore A/B 78 both / 17 / 4; CPU about 0%, memory flat, database +72 KB; Bluetooth helpers stable,
  one per radio, replaced on reconnect; MeshCore reconnects did not interrupt Meshtastic logging.
* **Not checked:** displayed counts against the database, live against retrospective graphs (the owner confirmed the Monitor shows all
  four radios). Too little traffic for decoded-MeshCore or load conclusions.
* **Note:** RX-only stops the app sending, not the radios' own relaying: COM8 heard COM4 relay a packet at -1 dBm.
* No app defect found. Docs fix: MEDIUM_FAST is 913.125 MHz (slot 44), not 903.125 MHz as first written in the USB smoke-test record.

## Windows MeshCore Bluetooth, 2026-12-01: attempt 1 `b2dbb41`, version 0.1.131-dev-untested

| Radio | Result | Why |
|---|---|---|
| RAK4631 "MeshCore-SVA4", `companion_radio_ble` v1.18.0 | **connects** with 0.1.131 (owner's report), alongside a USB Meshtastic radio | the helper's two uncached per-UUID characteristic lookups hung (15 s timeout, 5 of 5); attempt 1 reads them with one `GetCharacteristicsAsync` (as Bleak does), after a bounded session-active wait, MeshCore path only |
| Heltec V3 "MeshCore-SVA2", v1.15.0-dee3e26 (ESP32-S3) | answers **only on the connection where pairing happened**; every bonded reconnect is silent (same with meshcore_py) | radio firmware: upstream issue #2963, fixed by PR #3005 (21 Jul 2026), after 1.15.0. Not an app defect. Fix: update the radio's firmware (needs the owner's go-ahead); short-term, remove the Windows pairing and connect again (works for one connection) |
| Heltec V3 "MeshCore-SVA2" after the owner updated it to **v1.18.0-81dbae5** | **bonded reconnects answer** (2 of 2); one rapid reconnect 3 s after a disconnect failed with `could not read services (status 1)`, the retry 12 s later passed | upstream fix PR #3005 by Alexander Hoffer (GitHub axhoff), merged 21 Jul 2026. MeshSurvey now names the reconnect issue as a possible cause when a Bluetooth MeshCore radio connects but never answers |

* Meshtastic Bluetooth and USB paths unchanged. Attempt 1 passed CI (run 131); merged to main after the RAK connected.
* USB: the RAK has no USB companion interface; 0.1.130 says so when a USB radio answers nothing.
* Details per radio: `HARDWARE_VALIDATION.md`, 2026-12-01 MeshCore rows.

## Community batch 2 (ultrareview findings 1–4), 2026-12-01: candidate `7aa99f8`, version 0.1.126-dev-untested

**CI on main:** https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/46809690119 (core-tests, android, screens, windows:
success; release skipped). Artifacts: `MeshSurvey-Windows-Installer`, `MeshSurvey-Android-APK`, `core-test-report`,
`windows-self-test-report`, `ui-screens`. The same commit passed first on branch `community-batch2` (run 46809178111) before `main`
was fast-forwarded. No release, tag or signing change.

| Item | Status | Evidence |
|---|---|---|
| #2 Withdraw for partial/failed uploads, also when Resume is blocked; failed withdrawal keeps receipt and token | done | `CommunityTest` (CI) |
| #1 Resume check by privacy/sharing choices, not a rebuilt summary (no refusal after unplugging a radio or a time-zone change; newly excluded square still blocks) | done | `CommunityTest` (CI) |
| #3 No fresh restart after a blocked resume; UI explains; Withdraw stays | done (safe-fallback path) | `CommunityTest` lost-reply cases (CI) |
| #4 "will resume" wording | done | `CommunityTest` (CI) |
| #5 revoke an old auto-upload permission (consent cleanup) | open | OPUS_TRIAGE |
| #6 Android 14+: Location switched on does not re-plan the service (screen-off positions) | open, needs a device | OPUS_TRIAGE |
| #7 phone GPS re-select restarts the service twice | deferred | OPUS_TRIAGE |

**Evidence kinds.** Automated only: CI `:core:desktopTest` (real SQLite) with a fake server that follows `tools/community/Code.gs`
(mocked HTTP, disposable stores; no production upload or withdrawal). The development machine has no JDK, so nothing ran locally
this time. UI change (Withdraw next to Resume) compiled by CI, not seen on screen.

**Why #3 has no restart path.** Zero local acknowledgements do not prove the server holds nothing (a reply can be lost after
acceptance). The script recognises parts by batch id only (a changed part under the same id is answered "already accepted" and
dropped), keeps the first accepted part's withdrawal hash, has no status query, and refuses a withdrawn session for good. A safe
restart would need a server-side status or reconciliation call; the D1 Worker's source is not in this repo, so its behaviour is
unverified either way.

**Device checks for this candidate:** Settings → Data → Community upload status with a partial or failed upload shows **Withdraw**
next to **Resume…**; a blocked Resume message mentions Withdraw. Use a throwaway session and a custom test endpoint, not the
community server, until withdrawal against the Worker is confirmed (open migration case 1 below).

## Hardware session, 2026-12-01 evening: Meshtastic USB smoke test (installed 0.1.122)

First physical evidence for the passive candidate. Details and the full results rows: docs/HARDWARE_VALIDATION.md
("2026-12-01 USB smoke test"). No code changed in this session.

- **Build:** installed MeshSurvey **0.1.122** (MSI, Windows 11). Bench: `--bench --ports COM4,COM8 --allow-tx`, `--allow-config` off.
- **Radios:** A = COM4, LilyGO T-Beam S3 Core `!33601b74`; B = COM8, Heltec V3 `!b03bce2c`. Both firmware 2.7.26.54e0d8d,
  US, MEDIUM_FAST, 913.125 MHz (slot 44 of 104, 0-based, default primary channel "MediumFast"; corrected 2026-12-01 from a wrong 903.125 MHz / slot 5), tx_power 30. Settings read only; nothing changed.
- **COM4 → COM8 (B5), one ping:** sent: DELIVERED; ACK: destination ACK; receiver log: B logged the matching test, RSSI -3 dBm,
  SNR 10.5 dB. B1–B4 and B8 also passed (B8: 18 packets heard by both radios, 0 by one only).
- **COM8 → COM4 (B5, roles reversed: `--ports COM8,COM4 --allow-tx`), one ping:** sent: DELIVERED; ACK: destination ACK;
  matching reception: A logged the matching test, RSSI -6 dBm, SNR 10.5 dB. B1, B2, B4 and B8 passed (B8: 20 heard by both);
  B3.2 INFO: COM4's heartbeat was not answered within 10 s this run (about 10 s in run 1), the own-info fallback was.
- **Limitation:** close range. RSSI -3 / -6 dBm means the receivers were near saturation, so this proves the send / ACK /
  receiver-log path in both directions only, not range, sensitivity or link margin. One ping each way is a smoke test, not a
  delivery ratio.
- **Observation:** the Heltec V3 (CP2102) was identified as Meshtastic only after the MeshCore probe's fallback (3 s) in both
  runs; the T-Beam S3 at 0 s in run 1 but also after the 3 s fallback in run 2. Relevant to MM-02 (a longer probe would slow
  these radios). The probe code was left alone.
- **MeshCore: paused** at the user's request. Before the pause, a raw probe of the RAK (MeshCore BLE-companion firmware, USB
  `239A:8029`) got 0 of 5 writes accepted (Windows write timeout) and 0 bytes back. Just before, the first open was refused ("Access to the port 'COM5' is denied") while a MeshSurvey
  instance was running; it had closed by the retry.
  A reset test to tell a full unread USB buffer from a stuck USB stack was not run. No conclusion about MM-02 yet.

## Opus batch 1 (session integrity, Android background, Community), 2026-12-01

Resumed from candidate `37994c1` (0.1.114-dev-untested). HEAD before this batch: `27a4577`; the commits after the candidate
changed docs, screenshots and one README link only. Brief: the Codex reconciliation prompt and `docs/audit/CODEX_INDEPENDENT_AUDIT.md`.

| Item | Status | Commit | Evidence |
|---|---|---|---|
| IND-01 Windows duplicate launch | done | `07f4f53` | `DataDirLockTest` 6/6 offline; CI run 46793315976 all green; the installed Windows app was launched for real: launch 2 refused in about 1 s with launch 1 still running, launch 3 started after launch 1 was killed |
| IND-02 + IND-06 Android service and statements | done | `51021ae` | `BackgroundPlanTest` 9/9 offline; CI run 46798707130 all green (Android APK and unit tests built; Windows launch check passed again) |
| Community manual-only, retry recheck, offline mode | done | `e6eeabe` | `CommunityTest` 24/24 offline on real SQLite; whole core suite 352/352 offline; CI run 46800347537 all green |

### Passive candidate: `e6eeabe`, version 0.1.122-dev-untested

**CI:** https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/46800347537 (core-tests, screens, android, windows: success;
release skipped). Artifacts in that run: `MeshSurvey-Windows-Installer`, `MeshSurvey-Android-APK`. Not downloaded or installed by me.
No release, tag, signing or deployment change.

| Evidence | What it covers |
|---|---|
| **Source** (read and changed) | IND-01 lock before store open; IND-02 service types and status; IND-06 statement closing; manual-only uploads, resume recheck, offline mode, shared settings state |
| **Automated** | Core suite offline (352 tests, real SQLite through the Python bridge) and in CI (`:core:desktopTest`, sqlite-jdbc). Android: CI compiles the app and runs the JDBC-backed unit tests only. Windows: CI installs the MSI, runs the self-test, then launches the installed app for real three times (second launch refused in about 1 s with the first still running; a launch after killing the first starts) |
| **Physical** | **None from this batch.** The earlier screenshots are from an older build |

**Ready for a passive candidate:** IND-01, IND-02/06 (pending the device checks below), manual-only community, offline mode.
Nothing in this batch changes transmit paths, RF measurement or A/B verdicts.

**Device checks for this candidate (none done yet)**
1. Windows: open the app, start the shortcut again: "already running" message, first window keeps recording. Kill it in Task Manager, start again: opens normally.
2. Android 14/15: Bluetooth radio, phone GPS, location **denied**: the top bar says logging runs without positions; lock the screen 10+ min; receptions are logged. Grant location, return to the app: bar clears; notification text mentions positions.
3. Android: USB or TCP radio with Bluetooth permission denied: background logging still starts.
4. Fresh install: community layer visible (view only); Settings → Community says manual-only; no upload without pressing Upload.
5. Upgrade an install that had automatic upload on: Settings says the permission is kept but unused; no upload happens over an hour with a finished session.
6. Offline mode on: map shows cached tiles and saved community squares; no community request (airplane mode not needed to tell; a proxy log or router log would show it); turn it off and the layer refreshes.
7. Then the earlier checklist in "Hardware candidate, 2026-12-01" below (passive single/dual, MeshCore cold connects, long GPS run, exports).

**Later passes (not started):** passive evidence isolation (bundled simulated samples in the live store); map reliability
(IND-05 tile retry, IND-04 truncated flag, IND-07 antimeridian); D1 evidence (deployed Worker identity, withdrawal end to end,
COM-12 contributor count; how the Worker counts squares that show 0 receptions with pending-review entries, 66 seen in the
aggregate on 2026-12-02; the Worker source is not in this repo); transmit safety (Opus batch 1); measurement integrity (Opus
batch 2 and IND-03); credits entry and attribution. An Android instrumented test plus emulator CI job would give native SQLite and
service evidence for IND-02/IND-06; it needs new test dependencies, so it is your call.

**Offline test harness (correction).** Earlier checkpoints said SQLite-backed tests run only in CI. They also run offline: the core
and its tests compile with the Gradle-bundled Kotlin compiler and `tools/testshim/PythonSqlDriver.kt` talks to real SQLite through
`tools/sqlite_bridge.py`. This batch ran all 56 core test classes that way (352 tests, 0 failed; `ConcurrentReadTest` left out because
it needs sqlite-jdbc). CI still runs the real `:core:desktopTest`.

**IND-02 device checks still needed (Android 14 or 15):** Bluetooth granted + location denied + phone GPS selected → service runs,
bar says "without positions", screen-off log still has receptions; location granted → bar clears; deny Bluetooth with a USB radio →
service still runs; a forced failure shows Retry. **IND-06:** no native Android test exists. A native write/migration fixture needs an
instrumented test and an emulator CI job (new test dependencies); not added in this batch, so the real Android SQLite path is still
verified only by use.

**Not verified by a person:** a real second launch on a Windows desktop; behaviour when the data folder is on a network drive.

## Hardware candidate, 2026-12-01 (Sonnet 5.5 medium run)

**Candidate commit:** `37994c1` on `main`. **CI run:** https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/46700731593
(core-tests, screens, android, windows: all success; release job skipped). Version `0.1.114`, file suffix `-dev-untested`, no release tag.

**Installable artifacts** (GitHub Actions artifacts of that run; sign in to GitHub to download): `MeshSurvey-Windows-Installer`
(about 105 MB), `MeshSurvey-Android-APK` (about 9.6 MB). The Windows installed-app self-test report and the UI screenshots are in the
same run. I could not download them from this environment (blocked host), so **I have not opened or installed either file.**

**Commits this run:** `bfc35c0` community default is the Cloudflare Worker; `04d7d48` MeshMapper comparison (docs only); `37994c1`
automatic upload only for sessions after consent, plus docs/OPUS_TRIAGE.md. Earlier today: GUI-04..08, MET-07, MET-03, Codex follow-ups
(`a5f9db9`).

**Test counts.** Automated: CI `:core:desktopTest` passed (real SQLite). Gradle prints no total in the log; by static count of
`@Test` there are 333 test functions (321 at `a5f9db9`, +12 this run). The Node community-script tests passed too. Offline here the
core compiles with the bundled Kotlin compiler; SQLite-backed tests (all of `CommunityTest`) ran **only in CI**.

**What each result means**
| Kind | Covered |
|---|---|
| Automated (CI) | core tests; Android APK builds; Windows MSI builds and the installed-app self-test; screenshots from a *simulated* bench |
| Simulated | the screenshot bench and fake-sheet/fake-helper tests. Not RF evidence |
| Physically verified | **nothing from this work.** No radio, phone or Windows Bluetooth run has happened |

**Part 1 summary (community default).** Fresh installs: community server preselected, Map shows the Community layer (view only),
automatic upload off, privacy zones still required, no upload without a user action. Saved Off/Custom kept. Legacy sheet kept only
where records or a standing permission name it. See docs/COMMUNITY.md ("Upgrading") and docs/CHANGELOG.md.

**Open migration cases (for Opus; no known failure, none could be verified here)**
1. **Withdrawal against the Worker.** The app sends `type:"withdraw"` with the private token to the destination's address. The
   Worker's source is not in this repo and I did not contact it, so whether it implements withdrawal is unverified. A user who
   uploads to the community server today could be unable to withdraw. Check before encouraging uploads; test with a throwaway session.
2. **Schema/API assumptions.** The app assumes the Worker accepts the same POST parts and `GET ?action=aggregate&…&since=` replies
   (including `unchanged`) as the Apps Script. You confirmed an Android upload and a Windows map view; `unchanged` and withdrawal
   are not confirmed.
3. A saved choice of the old built-in sheet with no records and no standing permission moves to the community server, and then the map
   layer opens on at launch. That sends a map-view request to Cloudflare where before nothing was shown by default. Intended, but
   it is the one place an upgrade changes what is contacted.
4. A *Custom* address that is the Worker's address with a trailing slash or different case is a different destination key
   (separate receipts). Harmless; not normalised.
5. Old unscoped `community_cache` rows are ignored and not deleted (small).
6. A permission saved by an older version has no cutoff date, so it still covers older unsent sessions on its own destination.

**Unresolved blockers**
| For | Blocker |
|---|---|
| Passive single/dual-radio surveying | None found in source. Hardware unknowns: MM-02 probe, Android background behaviour, BLE reconnect |
| MeshCore on Android over Bluetooth | MM-01: not implemented (USB OTG, TCP and Windows work in code) |
| Active transmit testing | Opus batch 1 (Windows BLE write-before-STOP, DM reauthorisation) |
| Trustworthy A/B or equipment verdicts | Opus batch 2 (MET-02, MET-09, direct-only trial eligibility, MeshCore sender eligibility) |
| Community uploads at scale | Opus batch 3, and the Worker source for server-side items |
Details and the Opus prompt: docs/OPUS_TRIAGE.md. MeshMapper findings: docs/MESHMAPPER_COMPARISON.md.

**Physical checklist (nothing below has been done)**
1. Clean Windows install of the MSI, and clean Android install of the APK (uninstall any older build first; I did not check whether the signing key matches earlier dev builds, and a mismatch blocks an in-place update).
2. First launch: community server selected, Map shows the Community layer; Settings → Community says Cloudflare and the viewed-area wording. No upload happens.
3. Community **off** (Settings → Off): map opens with no community request; **offline** (airplane mode): map opens, local data intact; failed refresh message only.
4. Custom pointing at the Worker keeps its receipts after an update; a user who used the legacy sheet still sees it as "Legacy sheet".
5. Passive reception, one radio: Meshtastic and MeshCore (USB on Windows and Android; Bluetooth on Windows). Dual radio: both logging, no cross-talk.
6. MM-02: cold-connect each MeshCore radio five times (USB and BLE); each must be identified as MeshCore.
7. Zero-coverage scenario (no community data) and an established-network scenario: counts, SNR/RSSI close to the vendor app's.
8. Extended Bluetooth and GPS session (screen locked, 60+ min): continuous logging, fix ages, reconnect after a deliberate range loss.
9. Exports (CSV/bundle) against what the Map and History show; privacy-zone preview before any upload.
10. Not before the above: any `--allow-tx`/`--allow-config` run, HV-82 on Windows Bluetooth, A/B verdict checks.

# Sonnet queue checkpoint (earlier)

Updated after each item (one commit per item, pushed, CI checked). If a session stops, resume at **Next**.

| Item | Status | Commit |
|---|---|---|
| GUI-04 | done | cfc5fc7 |
| GUI-05 | done | aa68483 |
| GUI-06 | done | 22e7e11 |
| GUI-07 | done | 73f068c |
| GUI-08 | done | 83faa4f + fd6c238 (smart-cast fix; CI green) |
| MET-07 | done | 67a269e |
| MET-03 | done | (this commit) |
| Routine leftovers | next | |
| PERF-01 | partly done (Codex): History loads seven local days per page; a dense week still loads all its rows | 3086b9f |
| PERF-02 | done (Codex): Map tests and ping senders queried with bounds and caps in SQLite, independent of the receiver selector | 3086b9f, e6a7382 |
| PERF-03 | done (Codex): one shared MBTiles handle; Android Settings can remove unused private map copies | 3086b9f, e6a7382 |

**Next:** routine leftovers (diagnostics export, doc mismatches, Lab leftovers; reconnect jitter and TCP wake bytes only with you present), PERF-01..03, MET-07, MET-03, then routine leftovers (see HANDOFF.md).
Environment note: no Gradle dependency cache offline; new tests are run with the standalone Kotlin compile (see CHANGELOG), full suite only in CI. Better offline check (2026-11-30): /tmp/fio/full.sh compiles all of core with the Gradle-bundled Kotlin compiler and runs the shim runner; tests needing SQLite cannot run there (151 others pass).

PERF-01..03 are rated Sonnet *high* with measurement on 10k/200k-row stores in CODEX_REMEDIATION_PLAN.md (batch 12); the handoff said medium. Confirm the setting before starting. MET-07 and MET-03 are the smaller items and could go first.

Open from the Codex review (not in these commits): Android activity recreation other than ordinary rotation can lose a Save/Open result (separate lifecycle issue); PERF-01 dense-week memory; direct-only trial eligibility and the transmit-safety findings in HANDOFF.md.
