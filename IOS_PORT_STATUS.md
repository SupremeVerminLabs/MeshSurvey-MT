# Experimental iOS status

| Surface | Implementation | Verification |
| --- | --- | --- |
| Build, app launch and icon | UIKit host, iPhone and Apple Silicon simulator frameworks, shared Compose app | Both Xcode builds passed. Application launch verification is pending. |
| BLE | CoreBluetooth discovery, native pairing, separate peripheral links, Meshtastic and MeshCore protocol adapters | Owner iPhone validation required |
| GPS | CoreLocation While Using and Precise Location status; radio position still available | Owner iPhone validation required |
| Persistence | Apple SQLite, shared migrations and logging, sandbox Application Support | Simulator database startup and reopen/rollback tests configured |
| Map, Monitor and History | Existing coverage, RSSI/SNR, history and dual comparison | Simulator launch and owner UI walkthrough pending |
| CSV and GeoJSON | Existing exporters and UIKit share sheet | Owner validation required |
| Lifecycle | Foreground-only recording, session boundary and shared reconnect backoff | Owner background/lock/reconnect validation required |
| IPA | ARM64 device packaging, simulator zip and SHA-256 manifest | macOS CI and subsequent owner signing required |

Current app-code SHA `e9c39b1b775a2100d89beee67adabda8337e3e2d`. Current Apple build configuration SHA `d46bd1fe8ec856140a88e0d7e22166920f95b90e`. Core, Compose UI and test sources compiled to Kotlin/Native libraries for both Apple ARM64 targets using the Apple platform libraries and a header-derived SQLite binding. Xcode project parsing, workflow lint and shell checks passed. These checks did not execute the iOS binaries, test the Apple SDK linkage or produce an IPA.

The first macOS run was cancelled before setup because GitHub could not assign a hosted runner. GitHub reported Apple Silicon capacity constraints. The optional Intel builder cross-compiles the same ARM64 apps and runs the shared tests on an Intel iOS simulator. [First macOS run](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47944221664)

[Foundation GitHub regression run](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47944221574) passed the core SQLite/protocol suite, Android APK and unit tests, Linux screen renders and simulated bench, and Windows MSI installation/self-test. Local Linux Gradle dependency resolution failed after the distribution was downloaded and verified. Local community script tests passed.

The [passive app regression run](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47945315709) passed the same core, Android, Windows, render and simulated-bench jobs.

The latest branch [regression run](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47949724652) passed. The Intel fallback built both ARM64 applications. Packaging then failed because the input file followed the architecture list in Apple's `lipo` command. The repaired workflow places the input first and uploads the iPhone IPA before starting the simulator build. [Successful Xcode steps and packaging error](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47949723927) · [Packaging retry](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47954957299)

The first packaging retry stopped while resolving the unrelated Android Gradle plugin. The Apple-only Gradle configuration passed locally with only `:core` and `:ui`. The currently running Intel job uses that configuration. [Apple-only retry](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47955720211)
