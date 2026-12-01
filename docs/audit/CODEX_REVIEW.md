# MeshSurvey-MT independent engineering audit

**Revision** main at 277a5ce49bc5f3e14152cec3561a724dab290b58, the default remote head verified for this audit. The checkout contains 186 tracked files and 91 reachable commits. See the [pinned source](https://github.com/SupremeVerminLabs/MeshSurvey-MT/tree/277a5ce49bc5f3e14152cec3561a724dab290b58) and [CI run](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/46297853594).

Start with **RX-only and unattended transmissions**, then consent and withdrawal, Android storage compatibility, and the measurement denominator. GUI screen-by-screen notes and runtime validation live in [CODEX_GUI_REVIEW.md](CODEX_GUI_REVIEW.md) and [CODEX_TEST_REVIEW.md](CODEX_TEST_REVIEW.md). This report uses P1 for substantial safety, privacy, data-integrity, or engineering-decision impact, P2 for contained workflow or verification defects, and P3 for lower-impact risks. No P0 is asserted. “Confirmed” means the path and triggering condition were established from source or a named check. Reproduction conditions are regression specifications for Claude. Findings require independent review before remediation.

## Baseline and capability reconciliation

| Component | Source and observed scope |
|---|---|
| Core | KMP models, protocol codecs and links, station and receiver controllers, A/B, GPS, SQLite drivers, measurement analysis, mapping and formats. Station shares a position and real store across real receivers and places simulated receivers on another store. |
| UI | Seven Compose tabs plus configuration, connection, prediction, community, session and export dialogs. Android and desktop use the same layout sources. Native services provide platform GPS, transport discovery, files and background behavior. |
| Desktop | Windows helper supplies BLE and location. JVM desktop can render the shared UI on Linux. Only MSI is configured as a distribution format. Windows validation in the repository covers particular devices and operations. |
| Android | Native BLE, USB and phone GPS, document pickers and foreground logging service. Android BLE uses the Meshtastic service path. MeshCore companion BLE discovery and support are specific to the Windows helper. Desktop fixed positioning is implemented, with the Android discrepancy in GUI-03. |
| Measurement | Passive point/track collections, prediction, history, equipment comparisons and A/B results have production callers. The Health rules library has tests but no application caller. Dual overlap and controlled test delivery use distinct models and views, with the eligibility defects below. |
| Community | Optional client uploads, receipts, privacy zones and aggregate maps are implemented. Apps Script lives under tools/community. The deployment and live spreadsheet were outside scope. |
| Build and sample assets | CI, Android SDK target 35, Compose desktop MSI, an in-memory community harness, an isolated offline core verifier, sample bundles/CSV/GeoJSON and an offline screen fixture. |

Read PROJECT_STATUS, ARCHITECTURE, LIMITATIONS, BUILDING, WINDOWS_BUILD, HANDOFF, relevant hardware notes and workflow definitions. The tracked tree has no CLAUDE.md. History clarified that 277a5ce updates bench reattachment and result text after a Windows restore went unconfirmed. Earlier commits added edge-to-edge and rotation handling, Dual and sender squares, and heartbeat-first monitoring. These are implementation changes, while the hardware reruns remain distinct requirements. [PROJECT_STATUS.md](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/PROJECT_STATUS.md) · [HANDOFF.md](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/docs/HANDOFF.md) · [hardware table](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/docs/HARDWARE_VALIDATION.md#L127).

## Product direction and deeper review

- The distinctive workflows are a provenance-aware survey log, a measured-versus-predicted field check, and multi-radio comparisons with explicit evidence and denominators. Prioritize their correctness over additional charts, remote workflows, or community engagement. Preserve the Android field-capture workflow and Windows multi-radio analysis and native helper advantages.
- Keep the passive default and separate testing workflow. Consolidate result calculations used by Results, Map and Lab, and keep successful-link evidence separate from overlap. Run cross-store and mixed-protocol fixtures through a normal UI path. Preserve raw rows, labels, and sample counts for investigation.
- RF Health rules use minimums, matched evidence, effect sizes and caveats about antenna/SWR diagnosis. The interval mismatch and unavailable user path limit present value. Fix those before exposing a diagnostic recommendation. An Astra review should evaluate dependence across repeat packets, cells and drive segments, effective sample size, receiver-selection bias, and how the 2,000-resample interval behaves on realistic repeat drives. Confirm calibration assumptions with known-signal datasets before applying directional or hardware verdicts.
- The Meshtastic decoder explicitly interprets absent SNR as 0 dB if RSSI is present, using a proto3 firmware assumption. MeshCore uses signed byte decoding and quarter-dB SNR scaling. Most current analysis drops nulls per metric. Use firmware captures to validate zero-versus-unknown semantics across versions and transports. Keep the inference visible in provenance if it cannot be verified. [MeshProto.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/core/src/commonMain/kotlin/meshsurvey/core/proto/MeshProto.kt#L174) · [MeshCore.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/core/src/commonMain/kotlin/meshsurvey/core/radio/MeshCore.kt#L187).
- A future iOS build has a reasonable common-source boundary, but Gradle currently targets Android and desktop JVM. JVM-shared TCP/stream, file, image and HTTP services, SQLite driver integration and radio-specific BLE work need native equivalents. Define platform contracts when fixing current parity problems. Defer a new target until radio lifecycle and persistence contracts stabilize. [core/build.gradle.kts](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/core/build.gradle.kts#L6) · [ui/build.gradle.kts](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/build.gradle.kts#L8).
- The workflow and declared dependency versions were reviewed for release controls. The exact resolved transitive dependency vulnerability inventory and byte-for-byte reproducibility remain unverified. The wrapper URL pins a version but supplies no distribution hash. Version inputs depend on CI run metadata, runners are floating labels, and actions use version tags. These are provenance and reproducibility gaps, separate from any actual dependency vulnerability. No app-side network listener was found in the production-source search. [wrapper properties](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/gradle/wrapper/gradle-wrapper.properties) · [dependency catalog](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/gradle/libs.versions.toml) · [workflow](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/.github/workflows/build.yml).

## RX-only and unattended transmissions

All findings below are confirmed by static control-flow inspection at `277a5ce`. Reproduction conditions describe offline fixtures for Claude. Hardware transmission, configuration changes, and live endpoint actions were outside this review. Source citations below use unique repository filenames and exact line numbers.

**RF-01 · P1 · Windows and Android · The RX-only switch leaves previously accepted sends in transport queues.** RadioClient.kt:226–233,241–248,256–263 checks the flag before the link accepts a command. StreamLinks.kt:75–80 submits the actual write to another thread. BleLink.kt:82–85,100–110 queues writes and retries rejected submissions. Station.kt:112–115 stops active schedules but cannot invalidate a pending write. A busy transport can consequently pass a test or reply to the device after the UI has switched to RX-only. Actual radio airtime depends on firmware. Carry an operation category and authorization generation into the writer, drop pending transmitting operations at lock/STOP, and preserve receive-side operations and explicit restoration. Regression: suspend a fake writer, enqueue a test, enable RX-only, release writer, and assert zero downstream packet writes. Test both transports and two engines. Previously delivered firmware commands need separate UI wording.

**RF-02 · P1 · Both · Timed automated sessions continue on a busy channel.** README.md:73–74 promises a 25% pause for automated tests. AbTesting.kt:213,345–350 permits a fixed session to start at up to 40% reported use. Its recurring branch at 480–492 sends without rechecking channel use or queue capacity. Only the adaptive scheduler checks 25% per decision (AdaptivePings.kt:136–139). A session can keep requesting packets during sustained congestion. Apply the documented busy and queue checks before each timed send, surface the pause reason, and resume only when eligible. Regression: fake metrics start low, rise to 30%, then fall below threshold. Verify zero writes over the busy interval.

**RF-03 · P1 · Both · Replacing an adaptive session resets its rolling airtime limits.** AbTesting.kt:383–396 temporarily clears the last-send timestamp for admission and constructs a new scheduler. AdaptivePings.kt:123–133,147–159 keeps spacing, ten-minute airtime and hourly counts inside that scheduler. Stop and immediately restart a mobile run, or naturally transition between eligible modes, and the previous sends no longer count. The resulting rate can exceed the advertised rolling limits (docs/ADAPTIVE_PINGS.md:14–16). Maintain recent accepted sends at receiver level across manual, timed, adaptive, and restarted sessions, with a defined conservative restart policy. Regression: exercise a session boundary near each cap with a manual clock, and check the next eligible timestamp across the boundary.

**RF-04 · P1 · Both · Ending a reference session can leave automatic DM replies armed.** The visible Stop session control calls reference.stop() (TestScreen.kt:379). AbTesting.kt:714–718 clears the session but preserves ackDms. A later incoming survey packet auto-starts a new session at 729–737, start() copies the old flag at 710, and onText sends at 751–758. A session that ended or was stopped can therefore authorize replies again without a fresh operator choice. Reset the per-session authorization on stop/expiry and identity change, and initialize auto-started receiving sessions with replies off. Regression: enable replies, stop the session, deliver a test and an ordinary DM in a fake link, and assert logging resumes with zero replies.

**RF-05 · P2 · Both · Blocking RX-only does not disarm all standby send modes.** Station.kt:112–115 stops only engines with autoRunning; an already expired beacon retains its restart credential (AbTesting.kt:430–442), and an armed observer retains its reply flag. Turning RX-only back off can reactivate those modes without a new arm action. The low-level guards do block new requests while RX-only remains enabled. Reuse the explicit stop/disarm logic at Station.kt:125–129 when engaging the lock. Regression: finish a restartable beacon and arm observer replies on a second receiver, toggle RX-only on/off, then assert neither path responds without new authorization.

**RF-06 · P2 · Both · Confirmed in source. Background transmission grace is hidden by the main instructions.** Settings and the user guide tell the operator that tests stop when the app leaves the screen. Automated sessions and optional DM replies remain eligible for up to 15 minutes off-screen. Minimize Windows or background Android during an offline active-session fixture and advance its clock. The discrepancy matters when the operator relies on leaving the screen to stop a run. Document the grace and STOP semantics wherever the prompt appears, or make leaving the screen stop immediately if that is the intended contract. Add a fake-clock matrix covering both schedulers, DM responses and return before the deadline. Sources [SettingsDialog.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/SettingsDialog.kt#L129) · [USER_GUIDE.md](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/docs/USER_GUIDE.md#L24) · [AbTesting.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/core/src/commonMain/kotlin/meshsurvey/core/abtest/AbTesting.kt#L448).

## Receiver isolation, attribution and connectivity

**RAD-01 · P1 · Both · Reference-test evidence accepts non-RF and buffered packets as present RF receptions.** ReceptionLogger.kt:117–126 filters MQTT and withholds positions for delayed receptions. SurveyEngine.kt:518–521 passes the same packet independently to ReferenceController, which at AbTesting.kt:729–747 neither checks viaMqtt nor handles setup/delay. It records phone receipt time, current fix and source() as RF. SessionCompare at AbTesting.kt:796–812 gives a matching RX row precedence as measured delivery. A matching survey packet delivered by MQTT can be counted as proof of an RF link, and a buffered test can appear at the wrong location. Centralize packet provenance/freshness classification for both loggers, keep imported legacy evidence distinguishable, and exclude MQTT from RF confirmation. Regression: feed MQTT, setup-buffered and live versions through SurveyEngine, then compare and export their results.

**RAD-02 · P1 · Both · Reusing an engine can attribute the next radio to the previous equipment profile.** SurveyEngine.kt:337–341 resets the transport and radio GPS, but on READY at 447–449 only updates activeProfileId if a stored value exists. Connect radio A with a saved antenna profile, disconnect, then use the primary slot for radio B with no saved profile. B's new session inherits A's profile, contaminating hardware comparisons. Resolve profile anew on every identity change, using a documented legacy default only on the appropriate migration path. Regression: one engine, two node IDs, one configured profile; inspect both persisted sessions.

**RAD-03 · P2 · Both · Quality from a previous radio can be attached to the next radio's GPS.** RadioGps.kt:84–95,108–113 resets held position but keeps lastDopX100, lastSats and lastQualityWallMs. SurveyEngine.kt:337–340,478 reuses the instance and tries to restore quality from storage for the new node; an absent or older record leaves the previous node's quality active. Unknown accuracy can be reported as a fresh estimate and enter filtering. Clear quality on identity changes, then restore only matching-node values. Regression: A reports a DOP, then B on the same slot reports a position without a DOP. Assert B starts with unknown quality.

**RAD-04 · P2 · Both · TCP connections are keyed only by transport.** Connect.kt:86–87,103–106 disables an option once its ID is in use. AndroidPlatform.kt:95 and DesktopPlatform.kt's TCP discovery entry both give every host the ID `tcp`. With one network radio connected, entering a second host leaves Connect disabled. Use normalized host plus port as the TCP identity; prevent only a duplicate connection to the same endpoint. Regression: connect two different fake endpoints, reject a duplicate, disconnect one, and verify the other keeps logging.

## Storage, durability and interchange

Paths below are relative to main at `277a5ce49bc5f3e14152cec3561a724dab290b58`. File aliases in this section resolve as follows.

- `SqlStore.kt`, `Store.kt` — `core/src/commonMain/kotlin/meshsurvey/core/store/`
- `Exporters.kt` — `core/src/commonMain/kotlin/meshsurvey/core/export/`
- `Station.kt`, `SurveyEngine.kt` — `core/src/commonMain/kotlin/meshsurvey/core/engine/`
- `ReceptionLogger.kt` — `core/src/commonMain/kotlin/meshsurvey/core/log/`
- `JdbcSqlDriver.kt` — `core/src/desktopMain/kotlin/meshsurvey/core/store/`
- `AndroidSqlDriver.kt` — `core/src/androidMain/kotlin/meshsurvey/core/store/`
- Shared screen files — `ui/src/commonMain/kotlin/meshsurvey/ui/`

**DAT-01 · P1 · Android API 26–29 · Confirmed by static code and platform specifications. Node updates require an unavailable SQL feature.** The installer supports API 26. A named Meshtastic node or a MeshCore contact reaches `ON CONFLICT … DO UPDATE` in the platform database. Stock API 26/27/28–29 ship SQLite 3.18/3.19/3.22. UPSERT arrived in 3.24. Node synchronization therefore raises a SQL syntax error on the advertised versions. Use a transactional update/insert sequence compatible with API 26 that retains absent fields. Exercise two successive real-driver updates with complementary fields on API 26 and 29. Sources: `androidApp/build.gradle.kts:17`, `AndroidSqlDriver.kt:10`, `SqlStore.kt:340,578`, `SurveyEngine.kt:505,508,536`. [Android SQLite versions](https://developer.android.com/reference/android/database/sqlite/package-summary) · [SQLite UPSERT history](https://www.sqlite.org/lang_upsert.html#history)

**DAT-02 · P1 · Both · Confirmed in source. Bulk deletion while logging creates orphan readings.** Confirm “Delete all logged data” with a receiver logging. The UI directly clears the database, including every session, while each running logger retains its in-memory session ID. The next reception or track point writes that ID without a parent row. Session-based reporting and comparisons can no longer find those readings. Refuse bulk deletion while any engine using that database is active, or quiesce all producers and create valid sessions when resuming. Test two active receivers sharing a database and assert every subsequent reading resolves to a session. Sources: `SettingsDialog.kt:228–231`, `SqlStore.kt:57–64,620–624`, `ReceptionLogger.kt:101–108,115–129`.

**DAT-03 · P1 · Both · Confirmed in source. The “full bundle” cannot serve as the advertised backup.** Import a peer survey, export the full bundle, then import it on a third device. Every imported observation, test row and survey session is filtered out during export. After clearing records on the original install, it also refuses its own bundle. This is deliberate interchange behavior, but the interface promises “everything” and the schema guide calls it a backup. Separate export-for-transfer from backup semantics in the UI/docs. If retaining the backup claim, implement a restorable format preserving ownership and imported records, with an explicit restore action. Test A→B→C with mixed origins and restore after local clearing. Keep community withdrawal tokens out of casual share files. Sources: `SettingsDialog.kt:208`, `Exporters.kt:130–136,150–160,170,186–194,218`, `SqlStore.kt:620–624`, `docs/SCHEMA.md:58–70`.

**DAT-04 · P1 · Both · Confirmed in source. Overlapping bundles preserve stale test outcomes and session state.** Import while a send is pending or a survey is active. Import a later export from the same source after ACK or closure. The newer file passes the checksum check, but existing sends and survey/test sessions use INSERT OR IGNORE, so the earlier status and end time win forever. Reports can continue to show an open session or an undecided send. Merge mutable fields by source identity, status evidence and revision time, preserving terminal states on reverse-order reimport. Regression: ingest early/final snapshots in both orders, then repeat the final file. Verify one row and the final outcome/end time. Sources: `Exporters.kt:207–208,237–246,262–281`, `SqlStore.kt:235,482,525`.

**DAT-05 · P1 · Both · Confirmed in source. Import discards one of two receivers’ collocated tracks.** A station distributes the same fix to each logger and stores both points under different session IDs. The imported-track unique index uses only origin, timestamp, latitude and longitude. INSERT OR IGNORE drops one track when importing the two simultaneous sessions, biasing a per-receiver coverage comparison. Include session identity in imported-point deduplication and define legacy null-session handling. Test a two-receiver export with shared fixes, then an overlapping export; require both session tracks exactly once. Sources: `Station.kt:106`, `ReceptionLogger.kt:105–109`, `SqlStore.kt:72,445–448`, `Exporters.kt:251–256`.

**DAT-06 · P1 · Windows · Confirmed conditional code defect. A failed JDBC commit poisons later transactions.** At outermost depth 1, the success path decrements depth to 0 before committing. A commit exception enters catch, decrements again to −1 and skips rollback and autocommit restoration. Subsequent transactions can return successfully without ever committing. Handle outermost begin/commit/rollback separately and restore bookkeeping in a single finally path, closing the connection if its state cannot be recovered. Test an injected commit failure, then a successful transaction verified by a second connection. Sources: `JdbcSqlDriver.kt:70–79`. Failure handling inspected statically.

**DAT-07 · P2 · Both · Confirmed in source. Bundle transfer drops ping positions and clock-integrity records.** Export a session with v3 test receptions and a recorded clock jump. The SQLite driver reads/writes sender coordinates, but both interchange directions omit them. The exporter emits clock_events and the importer never reads that array. The other device loses sender squares and timing evidence. Round-trip nullable sender coordinates and origin-scoped clock events, with stable deduplication and older-bundle support. Test a two-device transfer plus overlapping re-import and a v1 file lacking both. Sources: `SqlStore.kt:497–505,553–569`, `Exporters.kt:174–177,194–200,220–295`, `MapScreen.kt:422–423`.

**DAT-08 · P2 · Both · Confirmed in source. Import can silently accept incomplete data and mark the file processed.** A row with an invalid enum, for example, is swallowed along with database exceptions and counted as skipped. The file fingerprint still commits, and Settings reports only inserted counts. A retry of the same file says already imported. Validate records distinctly from storage writes, propagate write failures to roll back, show malformed and duplicate counts separately, and support correction/retry. Test a mixed-validity import and a failing storage write; require informative counters and retryable storage failure. Sources: `Exporters.kt:220–235,271–296`, `SettingsDialog.kt:217–220`.

**DAT-09 · P2 · Both · Confirmed in source. Crash recovery can truncate a survey at its last packet.** If GPS track points continue after the last reception, COALESCE selects the packet timestamp even though a later track timestamp exists. Recovered session duration and date-range overlap no longer cover its own track. Take the maximum of both nullable latest timestamps with a start-time fallback. Test a quiet tail and a track spanning a midnight boundary. Source: `SqlStore.kt:271–276`.

**DAT-10 · P1 · Windows · Confirmed in source. Starting a second app instance marks the first one's sessions interrupted.** Normal launches open the same file and construct a primary engine, whose startup recovery globally closes locally owned active sessions and marks pending sends unknown. No process-level ownership check guards this path. A second launch during an active survey changes live records. Acquire a per-database instance lock before recovery or track recoverable writer ownership; serialize initial migration under the same policy. Test two processes opening the same sandbox home while the first records. Sources: `desktopApp/src/main/kotlin/meshsurvey/desktop/Main.kt:37–50`, `SurveyEngine.kt:70`, `SqlStore.kt:271–286`. Concurrent processes were not launched.

## Measurement integrity and statistical inference

All platforms below means the shared Android and desktop production paths. Conditions in this section are deterministic source traces unless specifically identified as executed. The suggested fixtures are regression specifications.

### MET-01 · P1 · A direct-only run can report the wrong delivery denominator · Both · Confirmed

The summary requires at least one received row to consider B's evidence. With a complete imported B reference session and logging windows covering every transmission, zero receptions still displays “unknown”. Conversely, with one received row and no windows, the fallback divides by *all* sends. With one eligible success and nine sends outside any eligible window, the minimum-sample check can label 1/1 “Good” because it checks ten sends. The detailed Compare action derives B's origins and eligible reference sessions from receptions, so a fully missed run cannot select its own evidence there either. Build one eligibility table from the identified peer, its reference sessions, connected intervals and positive reception evidence. Use eligible trials for the minimum and denominator and show excluded trials separately. Test complete 0/10, 1/1 with nine uncovered, partial imports, and a connected peer without an active reference session. [Results.kt 119–151](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/core/src/commonMain/kotlin/meshsurvey/core/analysis/Results.kt#L119-L151) · [ResultsUi.kt 110–114](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/ResultsUi.kt#L110-L114) · [TestScreen.kt 436–442](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/TestScreen.kt#L436-L442)

### MET-02 · P1 · Radios on different frequencies contribute to the same equipment score · Both · Confirmed

> **Gap in the received copy:** the full text from MET-02 through PERF-03 was not received. The maintainer later supplied the
> one-line summaries below (same baseline 277a5ce). They are **backlog**: each is to be checked against current main before any
> edit. The sources line that follows belongs to a finding whose opening is missing.

**Measurement**
- MET-02: Dual can score radios on different frequencies as comparable when preset and region match. Check resolved frequency and modem compatibility.
- MET-03: A target reception with missing RSSI can count as "passed through, not heard". Separate reception evidence from usable RSSI.
- MET-04: Equipment comparisons match by origin node even when a relay was the physical transmitter. Use identified direct transmitters.
- MET-05: Historical Health can attach an RSSI confidence interval to an SNR change. Keep metric, paired sample count, estimate and interval together.
- MET-06: RF Health is advertised but its rules have no production caller. Align documentation with the available workflow before exposing it.
- MET-07: History can say "nothing heard" for RSSI-only data, or give a "Good" SNR verdict from one SNR sample. Count samples per metric.
- MET-08: Site scout can treat two visits hours apart as one stop. Split on logging gaps; scope track and observations to the same receiver.
- MET-09: Side-by-side results can declare a winner with unknown receiver separation. Require co-location evidence for an equipment verdict.
- MET-10: Dropping malformed GeoJSON rings can promote a hole to the exterior or fill an excluded area. Preserve ring roles; report rejected polygons.

**GUI**
- GUI-01: The map refresh effect watches the old receiver after a switch. Key refresh and displayed data on the selected engine.
- GUI-02: Map markers and cells ignore B-side outcomes. Use the same per-send evidence as Results.
- GUI-03: Android logs fixed-reference confirmation without changing the GPS source. Implement the manual provider or hide the action.
- GUI-04: Android save and MBTiles copy can report success on a null stream. Route I/O failures to the UI; confirm success after the stream closes.
- GUI-05: Cell details recompute counts with different filters from the map. Reuse the map's filtered data or computed cell statistics.
- GUI-06: Replay's absolute window overrides the visible relative Time control. Hide that control during replay and show the effective interval.
- GUI-07: Lab's antenna plot keeps its selected node across radio switches and can throw when the new receiver lacks that node.
- GUI-08: Reset filters changes unrelated layer preferences and clears the replay window. Reset only the filter fields.
- GUI-09: Compact receiver, mode, STOP and Settings actions need accessible names, usable target sizes and keyboard checks.

**Community**
- COM-01: Retry sends frozen rows that newer privacy settings may exclude. Revalidate approval before resuming a changed payload.
- COM-02: The zone editor can overwrite newer settings and turn auto-upload back on. Update zone fields against current settings.
- COM-03: Changing destination carries auto-upload permission to a new endpoint and can include historical or imported sessions. Scope consent to the endpoint; require explicit approval for backlog uploads.
- COM-04: Historical uploads can reveal another owned radio's full ID when that radio is disconnected. Persist ownership or mask locally.
- COM-05: Withdrawal clears the whole cells tab before rewriting survivors. Use a durable withdrawal marker and selective, recoverable cleanup.
- COM-06: Cell writes, ledger updates and receipts can disagree after an interruption. Make retries idempotent; test failures between writes.
- COM-07: Partial uploads and locally deleted sessions lose the withdrawal UI. Surface remote receipts independently of local history.
- COM-08: Terminal rejections can retry every minute and block later uploads. Distinguish terminal failures from scheduled retries.
- COM-09: The client can advance on an unverified receipt; a lost final response can undercount accepted rows. Validate identity and totals; return the original receipt on retry.
- COM-10: The map cache is keyed by area alone, so data can survive a destination change. Include destination in cache and refresh keys.
- COM-11: Rejected rows and oddity reports consume storage and write calls outside quota accounting. Meter total work and retained storage.

**Performance**
- PERF-01: History materializes all observations and tracks on each refresh. Page or aggregate day summaries, keeping timezone behaviour.
- PERF-02: Map loads all test rows before filtering by time and applying limits. Push those bounds into the query.
- PERF-03: MBTiles handles stay open across source changes, and Android copies accumulate. Bound open handles and manage retired copies.

Sources [JvmSupport.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/jvmShared/kotlin/meshsurvey/ui/JvmSupport.kt#L26) · [SettingsDialog.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/SettingsDialog.kt#L152) · [AndroidPlatform.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/androidApp/src/main/kotlin/meshsurvey/android/AndroidPlatform.kt#L168).

## Release integrity, verification and documentation

### REL-01 · P1 · The public Android signing key signs normal releases

**Platform** Android. **Status** Confirmed in build configuration. **Evidence and reproduction** The same tracked test keystore signs debug and release variants for application ID meshsurvey.lite. A matching signing identity cannot distinguish an official APK from another APK signed with that key. An installed app trusts this identity for update continuity. This weakens the authenticity of releases distributed to users. Inspect the signing configuration and release artifact inputs.

**Correction** Reserve the public key and application ID for development builds. Establish a distinct controlled production signing identity. Plan explicit migration or export/import for existing public-key installations before changing package/signing identity. **Regression** Verify protected release CI fails without production signing and checks the expected certificate and package. Exercise the migration against a disposable existing installation with data.

Sources [androidApp/build.gradle.kts](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/androidApp/build.gradle.kts#L16) · [build.yml](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/.github/workflows/build.yml#L148).

### REL-02 · P2 · Tag publication can proceed despite failed screenshot and simulator bench checks

**Platform** Releases. **Status** Confirmed by workflow dependency inspection. **Evidence and reproduction** The release job depends on core, Android and Windows. The separate screens job runs both rendering and the simulator bench. A failed screens job leaves release dependencies satisfied if the three named jobs pass.

**Correction** Gate publication on required UI and simulation checks, explicitly configure read-only default token permissions and keep write scope on the release job. **Regression** Validate the job graph in a workflow test or disposable tag simulation that fails a required check and observes release skipped.

Sources [build.yml screens](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/.github/workflows/build.yml#L34) · [build.yml release](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/.github/workflows/build.yml#L131).

### REL-03 · P2 · Windows upgrade and database retention are advertised without an upgrade test

**Platform** Windows. **Status** Confirmed verification gap. **Evidence and reproduction** The workflow installs one current MSI, runs a self-test in a temporary home, and uninstalls. The docs promise replacement and preservation. The fixed upgrade UUID and data folder separate from binaries support that design, but neither validates WiX upgrade behavior, app startup migration, or profile/measurement retention.

**Correction** Exercise an upgrade from a supported predecessor using a standard user and a disposable populated data directory. Verify migrations and launch after upgrade. **Regression** Check that one installed product remains and that the same surveys, profiles and settings open after the transition.

Sources [build.yml](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/.github/workflows/build.yml#L99) · [desktopApp/build.gradle.kts](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/desktopApp/build.gradle.kts#L43) · [GET_THE_APP.md](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/docs/GET_THE_APP.md#L39).

### VER-01 · P2 · The hardware bench attributes unrelated traffic to probe responses

**Platform** Windows bench and desktop simulator. **Status** Confirmed source assertion gap. **Evidence and reproduction** B3 checks only whether the latest inbound frame timestamp moved after sending a heartbeat or fallback request. Any mesh reception or other inbound frame satisfies the check. A busy stock radio can be labeled heartbeat-responsive without the expected reply. The published hardware observations remain evidence of frame arrival under those conditions.

**Correction** Distinguish a correlated probe response from ordinary liveness. Label fallback evidence and unavailable correlation explicitly. **Regression** A fake link should deliver unrelated traffic without answering, then a matching response in a separate case. Only the matching response qualifies as a probe pass.

Source [Bench.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/desktopApp/src/main/kotlin/meshsurvey/desktop/Bench.kt#L130).

### VER-02 · P2 · The hardware bench does not prove delivery of its own test ping

**Platform** Windows bench and desktop simulator. **Status** Confirmed source assertion gap. **Evidence and reproduction** B5 matches a B row by destination only and accepts any Tx status other than SENT. It does not explicitly arm B to record this run. A terminal refusal can satisfy the sender condition in simulation, and an unrelated B reception can satisfy the receiver condition on the bench. Therefore the check can both miss a successful link that lacked B logging and report false success with unrelated evidence.

**Correction** Arm the intended B reference workflow and correlate on the exact test-session and sequence or packet identity. Report request refusal, ACK and B-side receipt as distinct results. **Regression** Run simulated success, immediate local refusal, and an unrelated B reception. Verify only the matching delivery satisfies the delivery criterion.

Source [Bench.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/desktopApp/src/main/kotlin/meshsurvey/desktop/Bench.kt#L157).

### VER-03 · P2 · The offline verifier can obscure compile failures

**Platform** Developer tooling. **Status** Confirmed by shell source. **Evidence and reproduction** Both compile pipelines end with an unconditional success fallback. Source compiler failures first surface to automation as a later missing-class or JUnit problem. A partial test compile can be undercounted if JUnit discovers only the emitted classes. The script also depends on a specific compiler distro and a Python SQLite bridge, and excludes ConcurrentReadTest.

**Correction** Preserve compiler exit status, explicitly assert discovery succeeded and label the fallback driver in the summary. **Regression** Invoke through an isolated fake compiler that prints a diagnostic and fails, and check the script exits before test discovery.

Source [verify-core.sh](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/tools/verify-core.sh#L13).

### DOC-01 · P2 · Status pages disagree on features, builds and hardware validation

**Platform** Both and documentation. **Status** Confirmed. **Evidence and reproduction** LIMITATIONS says the UI has never built, hardware has never been tested, and profiles, multi-radio and community are unavailable. These conflict with the checked-in implementations, the exact-revision green CI run and the dated Windows bench results. PROJECT_STATUS still lists the Dual view and ping sender position in its pending section despite code and the later handoff documenting them. Its foreground and airtime language needs alignment with the RF findings.

**Correction** Maintain one capability matrix with platform, exercised environment and latest date. Archive historical limitations or give them a stated version. **Regression** At each tag, check capability claims against the current CI artifacts and named hardware evidence.

Sources [LIMITATIONS.md](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/docs/LIMITATIONS.md#L17) · [PROJECT_STATUS.md](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/PROJECT_STATUS.md#L49) · [HARDWARE_VALIDATION.md](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/docs/HARDWARE_VALIDATION.md#L127).

## Additional cross-platform checks

### RAD-05 · P1 · Denied Bluetooth permission can hide USB and TCP

**Platform** Android 12+. **Status** Confirmed source exception path. **Evidence and reproduction** Deny nearby-device permissions during first launch and open connection discovery. Bluetooth adapter properties and paired devices are accessed outside the guarded scanner block. A permission exception reaches the shared UI catch, which substitutes an empty list, so it never lists the independent transports.

**Correction** Guard the full Bluetooth discovery block and return a permission-specific Bluetooth row while completing USB and TCP discovery. **Regression** With Bluetooth permission denied on an API 31+ fixture, verify USB and TCP remain selectable.

Sources [AndroidPlatform.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/androidApp/src/main/kotlin/meshsurvey/android/AndroidPlatform.kt#L66) · [Connect.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/Connect.kt#L53).

### RAD-06 · P2 · USB index changes can select a different radio

**Platform** Android. **Status** Confirmed source identity defect. **Evidence and reproduction** Discover two USB adapters and change the attachment list before pressing Connect. The selected index is resolved against a freshly probed driver list. The app can select another attached device at the same index.

**Correction** Use the Android USB device identity for connection selection, and reject attachment changes where continuity cannot be established. **Regression** Reorder and remove synthetic drivers between discovery and connect. Require the selected adapter or a clear disconnect error.

Source [AndroidPlatform.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/androidApp/src/main/kotlin/meshsurvey/android/AndroidPlatform.kt#L90).

### MET-11 · P1 · Simulator GPS attaches synthetic coordinates to real receiver logs

**Platform** Both. **Status** Confirmed in source. **Evidence and reproduction** With a real receiver logging, choose Simulated position in shared Settings. Simulated fix callbacks go to the whole station. The real logger stores track points with its session source and attaches the simulated position to live observations. A quality rule and the community builder reject observations explicitly tagged with simulated positions, but the map includes these positioned real observations and TrackPoint has no fix-source field. The separate simulator database therefore protects simulated radios while real maps and tracks can still show invented positions.

**Correction** Route simulated position only to simulated engines, clear previous fixes on source switches, and preserve position provenance on track as well as observations. **Regression** In a fake station use one real-path engine and one simulator. Start simulated position, generate live-path and simulated receptions, export, and assert real data never receives synthetic coordinates.

Sources [SettingsDialog.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/SettingsDialog.kt#L80) · [App.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/App.kt#L128) · [Station.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/core/src/commonMain/kotlin/meshsurvey/core/engine/Station.kt#L105) · [ReceptionLogger.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/core/src/commonMain/kotlin/meshsurvey/core/log/ReceptionLogger.kt#L106).

### GUI-10 · P2 · Windows I/O errors can strand the file workflow

**Platform** Windows desktop. **Status** Confirmed source exception path. **Evidence and reproduction** Choose a destination whose write fails after selection. The worker exception exits before invoking done, so Settings can remain on “Preparing”. Open a slow or unreadable file, and openText performs the blocking read and lets an I/O exception escape on the UI thread.

**Correction** Complete every result path on the UI thread with success, cancellation or explained failure, and perform document reads off-thread. **Regression** Exercise read and write failure, cancellation and success with injected platform file operations on both platforms.

Sources [DesktopPlatform.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/desktopApp/src/main/kotlin/meshsurvey/desktop/DesktopPlatform.kt#L180) · [SettingsDialog.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/SettingsDialog.kt#L184).

### COM-12 · P2 · Public aggregate counts conflate sessions, contributors and sample weight

**Platform** Apps Script and both clients. **Status** Confirmed in source. **Evidence and reproduction** Two sessions from one contributor in one cell produce two in the contributor field. The exported n is a rounded, capped sum rather than the number of receptions. The map calls its weighted median of submitted medians “trusted median SNR”. A weighted median of summaries cannot recover a pooled per-reception median in general. Under repeat sampling, these labels can overstate independence and understate the actual sample size.

**Correction** Expose accurately named session count, unique submitting pseudonyms, uncapped contributing reception count and capped weight. Label the numeric summary a weighted median of submitted cell medians. **Regression** Use two sessions from one contributor and one session from another, include enough samples to reach the cap, and verify every field and label.

The default destination is the project sheet. Session prompts and downloads are enabled in baseline preferences, but community map layers and auto-upload start disabled. Manual consent and privacy confirmation normally precede first upload. Aggregation rebuilds the full summary table and every bounded GET scans aggregate rows in sheet order until 5,000 matches, which can omit later cells without a truncation indicator. Profile these paths in a staging or local adapter before growth. Public GET does not return receipt tokens or submitter identifiers. Posted coarse location, day and radio metadata remain sensitive when combined with other records.

Sources [Code.gs aggregate](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/tools/community/Code.gs#L304) · [MapScreen.kt legend](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/MapScreen.kt#L539) · [Community.kt defaults](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/core/src/commonMain/kotlin/meshsurvey/core/community/Community.kt#L30).

### GUI-11 · P3 · Nearby map labels overlap at normal phone zoom

**Platform** Both. **Status** Reproduced in the shared Compose phone-width render. **Evidence and reproduction** In the 412 dp wide map fixture, the Hill Repeater and Foxtrot labels crowd the same cluster and the Foxtrot marker sits against the adjacent label. Each label is placed to the right of its marker with a fixed offset. There is no collision handling, and the right-edge check tests only the start position. With dense nodes or long names, labels or neighboring markers can become hard to identify.

**Correction** Reserve bounds for displayed labels, keep the chosen node's label visible, and show crowded labels on selection or at higher zoom. **Regression** Render clustered nodes and a long name on the right edge at phone width. Verify selected labels remain legible and labels avoid markers and the canvas edge.

Sources [MapScreen.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/MapScreen.kt#L314) · [local phone map](screens-readable/phone-map-dark.png).

### VER-04 · P3 · Successful screenshot jobs can produce unreadable artifacts

**Platform** Headless Linux fixture. **Status** Reproduced locally. **Evidence and reproduction** The first render wrote PNGs and logged individual success despite missing most text. With the same application and fixture, a controlled TrueType Fontconfig configuration produced readable controls. The runner treats file encoding as success, so a green image-generation step alone cannot detect missing text or other layout regressions.

**Correction** Pin a CI font profile and add a known-text raster sanity check or controlled screenshot comparison. **Regression** Render a label-bearing screen in the supported headless environment and fail the check if the expected text region is blank.

Sources [Screens.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/desktopApp/src/main/kotlin/meshsurvey/desktop/Screens.kt#L124) · [first render](screens/phone-map-dark.png) · [controlled-font render](screens-readable/phone-map-dark.png).

### GUI-12 · P2 · Dual receiver names have low contrast in Light mode

**Platform** Both. **Status** Reproduced in the shared phone-width light render and measured against the panel fill. **Evidence and reproduction** Dual uses fixed blue and pink for 13 sp bold receiver names in both themes. Against the rendered light panel fill, the two foregrounds have contrast ratios of 2.25:1 and 2.73:1, below the 4.5:1 criterion for these labels. Open Light mode and compare two radios to see the affected names.

**Correction** Define light-theme text variants for A and B. Keep the A/B text association and use distinct chart styling where needed. **Regression** Verify semantic foreground/background combinations at 4.5:1 in both themes and render the light Dual panel.

Sources [DualScreen.kt colors](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/DualScreen.kt#L71) · [DualScreen.kt label](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/DualScreen.kt#L225) · [render](screens-readable/phone-dual-light.png) · [measurements](recovered/dual-contrast.txt).