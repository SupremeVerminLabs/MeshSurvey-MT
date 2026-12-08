# iOS compatibility inventory

| Component | Repository implementation | iOS path |
| --- | --- | --- |
| Protocols and reception | Shared `RadioClient`, `MeshProto`, `MeshCore`, `Station`, `SurveyEngine` and `ReceptionLogger` | Reuse; supply whole messages at the native BLE boundary. |
| Bluetooth | Android GATT Meshtastic and Windows WinRT Meshtastic plus MeshCore NUS | CoreBluetooth scan, connect, subscribe, read and write; retain a separate link per peripheral. |
| Database | Shared `SqlStore` migrations and queries over `SqlDriver`; JDBC and Android SQLite adapters | Apple system SQLite behind the same interface and shared tests. |
| Location and clocks | Shared `Fix`, radio GPS, freshness and logging models; Android location and JVM clock | CoreLocation and Foundation. |
| Maps and images | Shared Compose coverage rendering and tile loader; JVM tile IO; Android bitmap or desktop Skia codecs | Native HTTPS tile fetching and Compose Skia codec. |
| Exports and files | Shared CSV/GeoJSON/bundle and settings; Java file code and Android document picker | Sandbox files and a UIKit share sheet. |
| Networking | JVM TCP, HTTP and tile cache | HTTPS basemap only in the initial port. |
| Navigation/measurement | Shared Compose Setup, Map, Monitor, History and analysis | Reuse passive surfaces with iPhone navigation and system insets. |
| Dependencies and configuration | Kotlin 2.0.21, Compose 1.7.3, Gradle 8.11.1, JVM 17; platform signing | Preserve versions; Apple targets are macOS-gated. Bundle ID `com.supremeverminlabs.meshsurvey.ios.experimental`, minimum iOS 16. |

## Apple integration details

- Meshtastic uses FromNum as a wakeup, reads FromRadio until empty, and polls an idle read as a fallback. MeshCore uses unframed Nordic UART characteristic writes and notifications. The UUIDs match the existing Android link and Windows helper and the upstream transport sources. [Meshtastic client API](https://meshtastic.org/docs/development/device/client-api/) · [MeshCore companion protocol](https://github.com/meshcore-dev/MeshCore/blob/main/docs/companion_protocol.md) · [MeshCore BLE firmware](https://github.com/meshcore-dev/MeshCore/blob/main/src/helpers/nrf52/SerialBLEInterface.cpp)
- The iOS app requests Bluetooth and When In Use location. The build uses the default iOS app sandbox and has no custom entitlements, background modes, App Groups, iCloud or Network Extension. Online basemaps use HTTPS and the native HTTP cache. Offline mode uses cached tiles and draws local survey data.
- Device signing for a personal Team may change the bundle identifier and create a separate data container. Keep the same signing identity and derived ID between installs to preserve that container. Export important data before reinstalling. [AltStore Classic on Windows](https://faq.altstore.io/altstore-classic/how-to-install-altstore-classic/altstore-classic-windows) · [Apple Developer Mode](https://developer.apple.com/documentation/xcode/enabling-developer-mode-on-a-device)
- Follow-up platform work includes MBTiles and local tile folders, bundled place names, USB/TCP links, community integrations and background collection. These are outside the first foreground field build.

Kotlin 2.0.21 reports Xcode 16.0 as its latest tested release. The macOS runner supplies Xcode 16.4 with the matching iOS 18.5 Simulator. The app keeps the repository's Kotlin and Compose versions. The Intel job's device build succeeded with Xcode 16.4. [Device build](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47949723927)
