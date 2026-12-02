<!-- Received from the maintainer on 2026-12-01 (Codex independent audit, baseline 27a4577). Paths under MeshSurvey-D1/ refer to the maintainer's local Worker source, which is not in this repository. Kept as received; status of each finding is tracked in docs/audit/README.md. -->

# MeshSurvey-MT independent audit handoff

Baseline: `27a457717e428488e68c234eea9ecca2eecb5ebc`. This was the latest locally available public-main revision from prior work. GitHub's current HEAD could not be rechecked because the execution environment's network proxy was unavailable. Reviewed files directly from this Git object. Prior reports and the Opus queue were used to avoid duplication. The interrupted auditor's checkpoint was absent from the shared audit directories.

## Findings ranked by impact

### IND-01 — A second Windows instance interrupts the first instance's sessions

**P1 · High confidence · Source and two-connection SQLite fixture · Medium effort.**

Both normal launches use the same data directory and database, with no single-instance guard in the entry point. The new primary engine runs recovery on startup. Recovery marks all local ACTIVE surveys interrupted, ends still-open test sessions and changes pending test sends to UNKNOWN. The first process retains its in-memory session and continues logging into it. This can corrupt survey and comparison evidence while the original window still appears to be recording.

Evidence: `desktopApp/src/main/kotlin/meshsurvey/desktop/Main.kt:37–50`, `core/src/commonMain/kotlin/meshsurvey/core/engine/SurveyEngine.kt:71`, `core/src/commonMain/kotlin/meshsurvey/core/store/SqlStore.kt:278–293`, `core/src/commonMain/kotlin/meshsurvey/core/log/ReceptionLogger.kt:117–132,201–203`.

Verification: a disposable SQLite fixture used the actual recovery UPDATE across two connections. Connection B changed A's active session to INTERRUPTED with end time 110. A then wrote a reception at 120. The resulting row had end time 110 with a reception at 120. Full Windows launch behavior awaits a device check.

Correction: acquire an exclusive per-data-directory process lock before database open, migration and recovery. Give the second launch a clear message or focus the existing window. Test a concurrent launch while the first instance is recording plus lock release after process death.

### IND-02 — Android can continue displaying a connected radio after background logging failed to start

**P1 · High confidence in failure handling · Source only · Medium effort.**

Android always promotes the service with both LOCATION and CONNECTED_DEVICE types. A BLE user can grant Nearby Devices and deny location, yet the location service type still requires location permission on current Android. When promotion throws, the service stops itself without reporting the failure to the app. When the outer start throws, the application records an event. In both paths the Compose loop has already committed to the new desired state and has no success signal or retry while the desired state remains true. Logging may appear fine until the screen locks or the OS suspends the process.

Evidence: `androidApp/src/main/AndroidManifest.xml:7–13,38`, `androidApp/src/main/kotlin/meshsurvey/android/MainActivity.kt:108–112,158–176`, `androidApp/src/main/kotlin/meshsurvey/android/AndroidPlatform.kt:201–206`, `ui/src/commonMain/kotlin/meshsurvey/ui/App.kt:201–209`. The prior audit called for a screen-off test. This identifies a concrete permission and recovery path to exercise.

Correction: select the foreground service types required by the active transports and GPS mode and their granted permissions. Expose actual promotion success or failure and a user recovery action. Verify on Android 14 or 15 with BLE permission granted and location denied, then with location granted. Check that the status reflects failures and that a screen-off log contains the expected receptions.

### IND-03 — The live Dual verdict can overstate evidence from correlated bursts

**P2 · Confirmed statistical assumption, field effect unverified · Moderate to high effort.**

Dual treats discordant packets as independent trials, rechecks the nominal p-value every three seconds and names a leader below 0.05. Its single-sender check only looks for a lead that disappears when the largest contributor is removed. Two short one-sided bursts from two senders can pass. With 10 A-only packets per sender and 10 ties, the packet-level p is about 0.0000019 and removing either sender preserves the lead. If the two bursts are the independent units, a two-sided sign test on those two signs gives 0.5. That is an illustrative correlation structure, rather than measured RF behavior. Repeatedly checking live results also changes the interpretation of the nominal threshold.

Evidence: `core/src/commonMain/kotlin/meshsurvey/core/analysis/DualScore.kt:74–106,117–130`, `ui/src/commonMain/kotlin/meshsurvey/ui/DualScreen.kt:138–152`.

Correction: keep live counts descriptive. For inference, choose a prespecified completed run and a defensible unit such as independent time blocks, or design a sequential rule that accounts for repeated looks and dependence. Include a regression fixture where clustered traffic can describe a lead but cannot provide a confident equipment conclusion. Route statistical design to the higher-effort comparison pass.

### IND-04 — The Community Map silently drops cells when the Worker caps a response

**P2 · High confidence in the local Worker/client contract · Source plus offline SQL · Low to medium effort.**

The local Worker returns at most 5,000 groups and sends `truncated: true`. The Kotlin cache saves the raw response but only hands the Map decoded cells and fetch time. The Map says the area was updated normally. At scale, areas with fewer observations can look empty because the SQL sorts by descending weight first. The app also sends a fixed-size area around the rounded center, so zoom alone does not make the query smaller.

Evidence: sibling `MeshSurvey-D1/worker.mjs:149–175,187–195`, `core/src/commonMain/kotlin/meshsurvey/core/community/Contributions.kt:263–287`, `ui/src/commonMain/kotlin/meshsurvey/ui/MapScreen.kt:138–152`. The aggregate SQL was run locally with a reduced cap and dropped the lower-ranked cell. The deployed Worker revision is unknown.

Correction: propagate the cap flag through fresh, cached and unchanged responses and label the layer as partial. For completeness, implement smaller viewport queries or a stable paging/tile contract with an explicit cap. Test reload from the cache and an unchanged response.

### IND-05 — A temporary basemap failure can leave tiles blank after connectivity returns

**P2 · High confidence in retry behavior · Source only · Low effort.**

TileLoader counts failed fetches per URL. At two failures it returns early for the rest of the loader's lifetime, unless the user changes a setting that clears memory or restarts. Normal radio or network reconnect does not clear that count, and there is no retry expiry. This affects map use after intermittent connectivity, including field surveys that open the map before data service is available.

Evidence: `ui/src/commonMain/kotlin/meshsurvey/ui/MapView.kt:91–115`, `ui/src/commonMain/kotlin/meshsurvey/ui/SettingsDialog.kt:152–182`, `ui/src/jvmShared/kotlin/meshsurvey/ui/JvmSupport.kt:42–59`.

Correction: add expiring negative entries or bounded backoff for transient failures and an explicit refresh. Keep request concurrency limited. Test two temporary failures on an uncached tile followed by connectivity recovery.

### IND-06 — Native Android SQLite writes leave compiled statements open

**P2 · High confidence in the resource-management omission · Runtime impact unmeasured · Low effort.**

The driver compiles a statement for every normal write and insert, then returns without closing it. High-rate logging leaves cleanup to garbage collection and finalization. The Android unit tests run the shared queries through SQLite JDBC, so their success does not exercise this implementation.

Evidence: `core/src/androidMain/kotlin/meshsurvey/core/store/AndroidSqlDriver.kt:25–39`, `core/src/androidUnitTest/kotlin/meshsurvey/core/testsupport/TestDriver.kt:6`, `.github/workflows/build.yml:59–74`.

Correction: close each statement deterministically even when binding or execution throws. Run a native Android large-write fixture against a disposable database spanning migration, reopen and recording. Look at allocation, failure logs and write throughput.

### IND-07 — Community queries can fail near the antimeridian

**P3 · High confidence in request arithmetic and Worker validation · Source only · Low to medium effort.**

The client rounds the center and adds fixed offsets. A longitude center of 179.8 produces an upper bound of 180.2, which the local Worker rejects. Simply clipping longitude loses the other side of the date line.

Evidence: `ui/src/commonMain/kotlin/meshsurvey/ui/MapScreen.kt:138–151`, sibling `MeshSurvey-D1/worker.mjs:178–185`. Deployment identity is unknown. The antimeridian case follows directly from accepted legal viewport centers.

Correction: split wrapped longitude intervals or add explicit antimeridian support to the server. Merge, deduplicate and cache the wrapped view consistently. Add ±179.8 fixtures.

## Prior findings with new evidence

- **COM-12 persists in the local D1 query.** `worker.mjs:151–171` uses owner hash for sample weighting but counts distinct session keys as contributors. A SQLite fixture with one owner and two eligible sessions returned two contributors. Rename the field to sessions or count distinct owner hashes. The existing audit already records the semantic issue.
- **Android native migration and durability remain unverified.** The Android CI unit task uses its JDBC shim. The Android package job assembles an APK without native or lifecycle execution. The Windows install smoke test runs a headless self-test using a new temporary database and a helper adapter query. It gives strong package/runtime evidence and leaves populated upgrade, standard GUI launch and actual Bluetooth behavior open. See `.github/workflows/build.yml:59–126`, `SelfTest.kt:16–59`, and the pre-existing REL-03.
- **Release inputs and attribution.** The Gradle version catalog pins direct versions, and the gazetteer has upstream provenance in `data/resources/places/README.md` and credit in History. The wrapper has a pinned version but no `distributionSha256Sum` at `gradle/wrapper/gradle-wrapper.properties:1–6`. Confirm the effective Gradle validation and resolved transitive inventory separately. No specific license violation or vulnerable version was established. Public-test-key distribution remains REL-01.
- **Offline and zero coverage.** The earlier separate pass already records the Community requests under Offline only and simulated samples visible in a normal Map. This pass adds basemap recovery after transient loss. A fresh zero-infrastructure field workflow remains unverified.

## What to do with this handoff

Address IND-01 before using a second Windows instance for a controlled run. Include IND-02 in the first Android screen-off evidence pass. Bring IND-03 to the higher-effort inferential review. Treat the local D1 source as an unversioned deployment candidate until the deployed version can be matched to it.

Tests actually run here: temporary SQLite fixtures for Windows recovery, local Worker aggregate and cap, plus arithmetic for the correlated-burst example. Scope was read-only static inspection with no application builds, native runtime tests, RF or production requests. Worker source SHA-256 `537cd41cbbb6a4c78f73a8ec1f29c56b3f9772d80a142a3ab4951d7191cea522`, schema SHA-256 `6ddcae1e116917100bd5514ff52fa6bcd3a324cbfb7962d13ac6659d1fdd64fa`.

Remaining depth: native Android permissions and process recreation, Windows live multi-instance and populated upgrade checks, Worker deployment identity and withdrawal, resolved dependencies and packaged notices, dense-week memory measurement, and a clean offline setup with no existing mesh. The known transmit and comparison findings in Opus triage remain separate.
