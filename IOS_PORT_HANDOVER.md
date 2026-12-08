# MeshSurvey iOS handover

## Branch and verification

- Repository `SupremeVerminLabs/MeshSurvey-MT`, branch `experimental/ios-port`.
- Starting SHA `867e2a59c169bb38e57fc41b41c19712a97dfd72`.
- Foundation SHA `ff81ceae31a9baa14733d380ac358b221b8cfbc2`.
- First passive app SHA `069b2758383456247a38f48891a190f6d3ce6adb`.
- Latest app-code SHA `e9c39b1b775a2100d89beee67adabda8337e3e2d`. Current Apple build configuration SHA `d46bd1fe8ec856140a88e0d7e22166920f95b90e`. Use `git rev-parse HEAD` for the checked-out branch tip after documentation commits.
- The foundation's remote core tests, Android APK/unit tests, Windows MSI/self-test, and Linux screen and simulated-bench jobs passed. [Foundation regressions](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47944221574)
- The passive app commit also passed the remote core, Android, Windows and screen/simulated-bench jobs. [Passive app regressions](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47945315709)
- Local Kotlin/Native 2.0.21 compiled the core, Compose UI, and test sources to libraries for both iOS ARM64 targets using published Apple platform libraries and a header-derived SQLite binding for type checking. The Apple linker, actual SDK cinterop, simulator execution, and IPA still depend on macOS CI. Local checks also passed for workflow lint, the Xcode project parser, the community script tests, shell syntax, plist parsing and `git diff --check`. The verified Gradle 8.11.1 distribution started, but local dependency resolution could not retrieve the Kotlin Gradle plugin. The selected Linux computer has no Xcode.
- The current workflow revision passed the Windows, Android, core and screen-render jobs. The core report at `e6c0169` records 372 tests and zero failures or skipped tests. A Linux smoke fixture also ran the Kotlin SQLite adapter against SQLite with a host lock stand-in and checked transaction rollback and exact values after reopen. [Latest regressions](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47949724652) · [Core test report](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47947451624/artifacts/16116687722)
- Xcode 16.4 built both ARM64 applications on the Intel workflow. Packaging then failed on the order of the `lipo -verify_arch` arguments. The current workflow fixes the order and publishes the device and simulator artifacts individually. The earlier Intel run compiled Apple SQLite cinterop and the iOS test code before cancellation. [Xcode builds and packaging failure](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47949723927) · [Earlier Intel diagnostics](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47947451729)
- The Apple-only Gradle entry point passed local configuration with just `:core` and `:ui`. It was added after a macOS runner failed to resolve the Android plugin on an Apple-only task. The Apple-only retry builds and uploads the device IPA before compiling the simulator app.
- GitHub accepted both push and manual runs. The foundation's macOS check ended before job setup, reporting insufficient Apple Silicon runner capacity. An Intel macOS fallback builds both ARM64 apps and runs the core iOS tests on an Intel simulator. App launch smoke testing of the ARM64 simulator app requires an Apple Silicon runner. [Foundation macOS run](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47944221664) · [Current Apple Silicon run](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47949724621) · [Current Intel dispatch](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47955720211)

## Architecture and exact source references

| Area | Entry points and decisions |
| --- | --- |
| Build | `settings.gradle.kts` selects the Apple build files when `-PiosOnly=true` is set. `core/build.ios.gradle.kts` and `ui/build.ios.gradle.kts` register `iosArm64` and `iosSimulatorArm64`. `ui` produces a static `MeshSurveyShared` framework. The Apple entry point avoids resolving the Android Gradle plugin. Existing Kotlin/Compose/AGP versions are retained. |
| Native host | `iosApp/MeshSurvey/MeshSurveyApp.swift` owns the application window. `iosApp/MeshSurvey.xcconfig` configures the framework, iOS 16 deployment target and experimental bundle ID. `Info.plist` contains Bluetooth and When In Use location purposes and enables both landscape orientations. The icon is derived from the existing MeshSurvey asset. |
| Application | `ui/src/iosMain/kotlin/meshsurvey/ui/MainViewController.kt` opens the Application Support database, restores or sets theme, enforces RX-only, starts the shared app, and observes iOS background and active notifications. Native status and callbacks enter the existing `PlatformServices` interface. |
| Transport | `ui/src/iosMain/kotlin/meshsurvey/ui/IosBle.kt` routes a single main-queue central to one link per peripheral. Meshtastic uses FromNum and drains FromRadio with a timed idle poll. MeshCore uses the Windows helper's Nordic UART profile and the shared decoder. Only local app-config/heartbeat/disconnect and MeshCore's existing local allowlist pass the transport. |
| Protocol and sessions | `core/src/commonMain/kotlin/meshsurvey/core/radio/RadioClient.kt`, `proto/MeshProto.kt`, `radio/MeshCore.kt`, `engine/Station.kt`, `engine/SurveyEngine.kt` and `log/ReceptionLogger.kt` retain identity, link recovery, attribution, and observation/session behavior. The foreground lifecycle closes current links, clears the phone fix, and lets Station retry on return. |
| Persistence | `core/src/iosMain/kotlin/meshsurvey/core/store/IosSqlDriver.kt` adapts Apple SQLite. The shared `SqlStore` handles migrations and crash recovery. The driver serializes access and keeps the recursive lock for transactions. Shared tests bind to the in-memory native driver and the Apple-only test checks rollback and reopen. |
| Phone services | `ui/src/iosMain/kotlin/meshsurvey/ui/IosLocation.kt` uses CoreLocation with a freshness gate, accuracy, a measured timestamp and visible permission state. `IosPlatform.kt` supplies Apple clocks, calendar day boundaries, the HTTPS tile cache and app settings. `IosFiles.kt` supplies UIKit sharing and a document importer. |
| UI and analysis | Shared `App.kt`, `SetupScreen.kt`, `MapScreen.kt`, `MonitorScreen.kt`, `HistoryScreen.kt` and `SettingsDialog.kt`. iOS uses the existing safe-drawing insets, compact navigation, theme support and scrollable settings, with passive navigation and separate radio state. Shared map cell statistics, replay, pairing comparisons, and `Csv`/`GeoJson` exports remain available. |
| Tests and packaging | `.github/workflows/ios-experimental.yml` selects Xcode 16.4 and iOS 18.5. `iosApp/smoke-simulator.sh` installs and launches the simulator bundle and checks its SQLite database. `iosApp/package-ci.sh` checks the Mach-O platforms, stages the device Payload directory, and writes the checksum manifest. |

## Build another IPA from Windows

1. Push code to `experimental/ios-port`. The experimental workflow runs automatically for Apple/shared source changes. A manual run is also available through the existing **build** workflow. Select branch `experimental/ios-port` and enable **Run only the experimental iOS workflow**. The equivalent CLI command is below.
2. Open the Actions run. Download **MeshSurvey-iPhone-unsigned** and extract the IPA and its `SHA256SUMS.txt`. The separate **MeshSurvey-iOS-Simulator** artifact contains the simulator app zip and its checksum. The device artifact uploads first. Check the run's test and smoke-test steps when assessing the build. **MeshSurvey-iOS-diagnostics** contains build logs, tests and the simulator screenshot when those steps execute.
3. Verify the downloaded IPA against the manifest with `Get-FileHash .\MeshSurvey-iPhone-unsigned.ipa -Algorithm SHA256` in PowerShell. The simulator zip is for Apple Silicon Simulator. Use the unsigned iPhone IPA as input to personal signing.
4. Install AltStore Classic using its current Windows instructions and use the owner's personal Apple Account on the owner's computer. Import the IPA in AltStore. iOS may require Developer Mode. Keep the signing identity consistent across updates and check AltStore's refresh requirements. Personal signing/provisioning, AltStore's acceptance of this exact IPA, and iPhone installation remain device-side validation. [AltStore Classic on Windows](https://faq.altstore.io/altstore-classic/how-to-install-altstore-classic/altstore-classic-windows) · [Apple Developer Mode](https://developer.apple.com/documentation/xcode/enabling-developer-mode-on-a-device)

```sh
gh workflow run build.yml --ref experimental/ios-port -f ios_only=true
```

When GitHub reports Apple Silicon runner capacity problems, enable **Use an Intel macOS runner for the experimental iOS build** on the same manual workflow. The device and simulator artifacts remain ARM64. The test binary runs on the runner's native simulator architecture.

```sh
gh workflow run build.yml --ref experimental/ios-port -f ios_only=true -f ios_intel_builder=true
```

CI disables code signing for the generic device build. The IPA contains the app binary and resources in `Payload/MeshSurvey.app`; the signing tool must provide a valid identity, provisioning profile and matching application identifier. The app declares neither custom entitlements nor background modes.

## Remaining work

| Priority | Task and code correction | Suggested Claude model / reasoning |
| --- | --- | --- |
| 1 | Read the first settled macOS run. Fix any Kotlin/Native import, commonization, simulator selection or Xcode linking errors before trusting the artifacts. Inspect `ios-out/*.log`, the full Gradle failure, and the SDK in the runner image. | Sonnet / high |
| 2 | Personally sign the device IPA and complete `IOS_DEVICE_TEST_CHECKLIST.md`. Confirm iOS pairing and two simultaneous links, Meshtastic poll/drain, MeshCore one-notification framing, SQLite persistence, and GPS/permission recovery. Capture protocol, firmware, app build and exact outcome. | Sonnet / medium |
| 3 | If a link fails, distinguish advertising/discovery, GATT setup, pairing, and the shared protocol handshake. Add stage diagnostics in `IosBle.kt` and reproduce against the failing firmware without changing the user's RF configuration. MeshCore firmware with older bonded reconnect behavior is documented in `docs/HARDWARE_VALIDATION.md`. | Opus / high |
| 4 | Check compact landscape, cutouts and accessibility at larger text sizes on the iPhone. Adjust navigation or status-label wrapping based on observed clipping. Verify the share sheet saves file contents and that permission changes refresh the UI. | Sonnet / medium |
| 5 | Consider version-specific UX improvements after the phone baseline. MBTiles alongside HTTPS caching, offline place labels, and a two-receiver test fixture fit the existing abstractions. Background operation, USB/TCP, community uploads and active RF remain outside this milestone. | Sonnet / medium |

The first field build intentionally uses a single main-queue BLE central, native HTTPS tile transport, and foreground collection. Suspending the app splits the logging session. Confirm radio advertisement behavior, iOS pairing prompts and notification lengths on real devices before widening support. Drawing and text scaling have not been reviewed on the owner's iPhone.
