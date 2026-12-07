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
