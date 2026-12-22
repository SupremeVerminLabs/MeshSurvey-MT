# Capability matrix (by source, platform and transport)

What MeshSurvey can do with each kind of source today. The app reads the same table from
`core/src/commonMain/kotlin/meshsurvey/core/radio/Capabilities.kt` (Settings > Radios and sources); change both together.
Hardware detail by device and firmware stays in [COMPATIBILITY.md](COMPATIBILITY.md).

States:
- **Unavailable**: nothing in the app. A protocol name alone never enables a control.
- **File import**: reads a saved file. No radio, network, broker or login is touched.
- **Live receive**: a live link is built and covered by tests, but no run on real hardware has been recorded.
- **Device verified**: a run on real hardware was recorded by the user (PROJECT_STATUS.md, "Validation status").

| Source | Platform | USB serial | Bluetooth LE | TCP / Wi-Fi (and UDP) | Saved file |
|---|---|---|---|---|---|
| Meshtastic | Windows | Device verified (T-Echo, T-Beam Supreme) | Device verified (T-Beam Supreme) | Live receive | File import (MeshSurvey bundle) |
| Meshtastic | Android | Live receive | Live receive (not re-checked after the BLE fixes) | Live receive | File import (MeshSurvey bundle) |
| MeshCore | Windows | Live receive | Live receive (known stall before connect) | Live receive (USB code path, never tried) | File import (MeshSurvey bundle) |
| MeshCore | Android | Live receive | Live receive | Live receive (USB code path, never tried) | File import (MeshSurvey bundle) |
| Reticulum / RNode | both | Live receive (RNode in TNC mode) | Android: live receive (Nordic UART); Windows: unavailable | Unavailable | File import (MeshSurvey's own v1 event export; see [RETICULUM_IMPORT.md](RETICULUM_IMPORT.md)) |
| APRS | both | Live receive (KISS TNC) | Android: live receive (BLE KISS or Nordic UART); Windows: unavailable (use a Bluetooth COM port) | Live receive (KISS TCP, e.g. Dire Wolf) | File import (your own Dire Wolf log; APRS-IS not read) |
| LoRaWAN | both | Unavailable | Unavailable | Live receive over UDP (your gateway's Semtech forwarder) | File import (ChirpStack v4 uplink events; forwarder JSON lines) |
| ATAK / TAK | both | Unavailable | Unavailable | Live receive (plain TCP CoT; UDP SA multicast) | File import (.cot / XML) |
| SDR receivers | both | Unavailable | Unavailable | Live receive (rtl_433 over TCP or UDP syslog; rtl_power over TCP) | File import (rtl_433 JSON, rtl_power CSV) |
| External GPS | both | Live receive (NMEA) | Unavailable | Live receive (NMEA over TCP or UDP) | Unavailable |
| Custom LoRa boards | both | Live receive ("msl" JSON lines) | Android: live receive (Nordic UART); Windows: unavailable | Live receive (TCP or UDP) | File import ("msl" JSON lines) |

UDP is a column of its own in the app (Settings > Radios and sources); it is folded into "TCP / Wi-Fi" here. Every source
below the Meshtastic and MeshCore rows is listen-only by construction: its transport has no send method (docs/SOURCES.md).
Passive Bluetooth LE is Android only: on Windows the Bluetooth helper serves Meshtastic and MeshCore. Live receive here means built and covered by tests, never run on hardware.

Several radios can run at once on one device, two of each protocol or more (each radio keeps its own session, logging
windows and gaps; `FourRadioRunTest`). Radios of different protocols share the map but never a comparison pair or a delivery
denominator.

## Rules for new sources
- Receive or file import only. No new sending path, automatic probe, firmware change or network join. No MQTT in core;
  any live feed is off by default. New sources go through the common adapter layer (docs/SOURCES.md), whose transports cannot send.
- An internet report, a network-server reception, a local radio observation, a prediction and a test fixture are different
  sources and stay labelled as such. Missing RSSI, SNR, hop count, delivery and location stay empty, never guessed.
- A row moves to "File import" only when its importer lands with tests, and to "Device verified" only after a recorded run.
