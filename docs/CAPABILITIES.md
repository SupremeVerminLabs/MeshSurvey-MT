# Capability matrix (by source, platform and transport)

What MeshSurvey can do with each kind of source today. The app reads the same table from
`core/src/commonMain/kotlin/meshsurvey/core/radio/Capabilities.kt` (Settings > Radios and sources); change both together.
Hardware detail by device and firmware stays in [COMPATIBILITY.md](COMPATIBILITY.md).

States:
- **Unavailable**: nothing in the app. A protocol name alone never enables a control.
- **File import**: reads a saved file. No radio, network, broker or login is touched.
- **Live receive**: a live link is built and covered by tests, but no run on real hardware has been recorded.
- **Device verified**: a run on real hardware was recorded by the user (PROJECT_STATUS.md, "Validation status").

| Source | Platform | USB serial | Bluetooth LE | TCP / Wi-Fi | Saved file |
|---|---|---|---|---|---|
| Meshtastic | Windows | Device verified (T-Echo, T-Beam Supreme) | Device verified (T-Beam Supreme) | Live receive | File import (MeshSurvey bundle) |
| Meshtastic | Android | Live receive | Live receive (not re-checked after the BLE fixes) | Live receive | File import (MeshSurvey bundle) |
| MeshCore | Windows | Live receive | Live receive (known stall before connect) | Live receive (USB code path, never tried) | File import (MeshSurvey bundle) |
| MeshCore | Android | Live receive | Live receive | Live receive (USB code path, never tried) | File import (MeshSurvey bundle) |
| Reticulum / RNode | both | Unavailable | Unavailable | Unavailable | File import (MeshSurvey's own v1 event export; see [RETICULUM_IMPORT.md](RETICULUM_IMPORT.md)) |
| APRS | both | Unavailable | Unavailable | Unavailable | File import (your own Dire Wolf log; APRS-IS not read) |
| LoRaWAN (ChirpStack) | both | Unavailable | Unavailable | Unavailable | File import (ChirpStack v4 uplink events) |

Several radios can run at once on one device, two of each protocol or more (each radio keeps its own session, logging
windows and gaps; `FourRadioRunTest`). Radios of different protocols share the map but never a comparison pair or a delivery
denominator.

## Rules for new sources
- Receive or file import only. No new sending path, automatic probe, firmware change or network join. No MQTT in core;
  any live feed is off by default.
- An internet report, a network-server reception, a local radio observation, a prediction and a test fixture are different
  sources and stay labelled as such. Missing RSSI, SNR, hop count, delivery and location stay empty, never guessed.
- A row moves to "File import" only when its importer lands with tests, and to "Device verified" only after a recorded run.
