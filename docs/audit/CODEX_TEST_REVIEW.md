# MeshSurvey-MT test and build review

Revision 277a5ce49bc5f3e14152cec3561a724dab290b58.

## Execution and evidence

| Check | Result | Evidence |
|---|---|---|
| Google Sheets script harness | Passed locally | Ran `node tools/community/test.js` from the pinned checkout. Output was `community script tests passed`. The harness injects an in-memory Sheets implementation. |
| Query scaling probe | Completed locally | Python SQLite fixture seeded from the bundled simulation. History query scans and returns all observations. The SQLite result is neither a Compose nor a hardware benchmark. [Output](recovered/sqlite-sample.txt) |
| Exact-revision GitHub Actions | Successful upstream run | The public run metadata matches the audited commit. The release job is skipped on the main branch. [Run 46297853594](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/46297853594) · [Recorded metadata](recovered/ci-metadata.txt) |
| Local Gradle setup | Multiple environment blockers investigated | Prior attempt could not reach the wrapper. The resumed audit obtained Gradle 8.11.1 with the environment proxy, redirected Android settings to writable space, and obtained checksum-verified Temurin 17. The downloaded JDK needed the environment CA store. |

## What the suite exercises

- Core tests parse concrete byte patterns, test zero SNR versus unknown under the decoder assumption, and run a noisy and randomly split framer fixture. The handshake test checks a matching nonce. Radio test doubles record calls, so passing packet guard tests do not establish authorization when an asynchronous transport drains a queued command. [ProtocolTest.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/core/src/commonTest/kotlin/meshsurvey/core/ProtocolTest.kt#L176)
- The desktop Gradle target uses production sqlite-jdbc. Durability forks a writer and kills it after a commit and includes a file-backup round trip. ConcurrentReadTest exercises serialized concurrent access. These checks leave commit failures, two application processes, destructive-operation coordination and interrupted imports uncovered. [DurabilityTest.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/core/src/desktopTest/kotlin/meshsurvey/core/DurabilityTest.kt#L35) · [ConcurrentReadTest.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/core/src/desktopTest/kotlin/meshsurvey/core/ConcurrentReadTest.kt#L15)
- The Android JVM unit tests use a copied desktop JDBC implementation. This lets core scenarios execute without Android, while the installed app uses Android SQLite. Successful JVM runs cannot validate the SQL dialect on API 26–29, Android bindings, WAL behavior or permissions. Replace drift-prone duplicate driver coverage where practical and add Android instrumentation on a supported minimum API. [JdbcSqlDriverCopy.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/core/src/androidUnitTest/kotlin/meshsurvey/core/testsupport/JdbcSqlDriverCopy.kt#L1)
- The Sheets harness directly calls doPost/doGet. Assertions cover partial upload, replay after a completed database step, coarse public ID masking, invalid row handling, locked submissions and single happy-path withdrawal. Its mock writes complete synchronously, the lock is a Boolean, and there are no service interruptions between mutations. Add failures at each write boundary plus client receipt and consent fixtures. [test.js](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/tools/community/test.js#L7)
- Rendering is an offline shared UI fixture. The platform fixture supplies no tiles. It renders named states and exports a chart, with job success based on completing render. This tests Compose layout viability for covered states and provides images for review. It does not exercise clicks, settings persistence, keyboard, SAF, Android lifecycle or native Windows controls. Add tests that drive Setup → Map → History, receiver switching, settings I/O flows and privacy permission transitions. [Screens.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/desktopApp/src/main/kotlin/meshsurvey/desktop/Screens.kt#L71)
- Installed Windows smoke tests load dependencies, exercise a helper adapter query, record a simulated survey and round-trip simulated configuration. Its Tx assertion allows any non-SENT outcome, while adapter query success does not validate live pairing. Bench B3/B5 can also pass with weaker evidence than their labels indicate. [SelfTest.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/desktopApp/src/main/kotlin/meshsurvey/desktop/SelfTest.kt#L47) · [VER-01 and VER-02](CODEX_REVIEW.md#ver-01--p2--the-hardware-bench-attributes-unrelated-traffic-to-probe-responses)

## Required validation by risk

| Risk | Regression evidence |
|---|---|
| Unintended transmit | Suspended-writer tests on stream and BLE paths, release the writer after lock or STOP, assert zero downstream commands for pending sends. Include two receivers and restart or standby state. |
| Measurement meaning | Fixtures with zero successes plus full peer evidence, one eligible and several uncovered attempts, mixed frequencies, missing positions, direct versus relayed origin, and malformed prediction geometry. Assert both numerical summaries and displayed wording. |
| Storage and imports | Actual Android SQLite instrumentation, subprocess ownership, failures at commit, active-session deletion, mixed-origin transfer, stale and new test states in both import orders, and v3 fields round-trip. |
| UI and platform | Screenshot comparison plus interaction tests on the native parity matrix. Cover app recreation, large fonts, screen-off service, document provider failures, approved round trips, and accessible controls. |
| Community | Local client and Sheets fault-injection tests at all write and approval boundaries. Verify withdrawal after local deletion, stable receipts, privacy zones and endpoint changes. |
| Release | Verify signing identity and upgrade paths on disposable environments. Retain historical data and check the installer against the expected predecessor. |

Hardware validation during this audit was limited to reading the repository's recorded evidence. The reported B6 restore was unconfirmed, and the newer reconnect logic has simulator coverage but no independently observed hardware rerun here. Keep verification states separate when updating the release documentation.

## Local Gradle results

The isolated Linux build ran Gradle 8.11.1 with a checksum-verified JDK 17 and the environment trust store. The real desktop JUnit result files record **231 tests in 42 suites, 0 failures, 0 errors, 0 skipped**, including the concurrent SQLite read check, subprocess durability, fake Windows helper, and TCP loopback. The compile emitted an Android Gradle Plugin compatibility notice and a Kotlin condition-always-true warning in the desktop UI. Android device instrumentation and native Windows validation remain open. [Suite totals](recovered/desktop-tests.txt) · [Gradle output](recovered/verified-gradle.log)

The same local invocation compiled the desktop application and its screenshot task, and Gradle returned success. The initial local PNGs omitted text with the environment fonts. A controlled TrueType Fontconfig profile was used to repeat rendering offline for image inspection. See [GUI render evidence](CODEX_GUI_REVIEW.md#rendered-evidence) and VER-04.
