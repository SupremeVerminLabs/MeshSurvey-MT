# Radio and sensor sources (common adapter layer)

MeshSurvey listens to more than Meshtastic and MeshCore. Every kind of source is described one way
(`core/src/commonMain/kotlin/meshsurvey/core/sources/`), so the map, survey, history and analysis code reads the same
`ExternalObservation` rows whatever protocol they came from, and a new protocol is one new adapter file.

## How it fits together

| Piece | What it does |
|---|---|
| `ReceiveTransport` | Moves bytes in from USB serial, TCP, UDP, Bluetooth LE or a saved file. **It has no send method**, so a passive source cannot transmit, change a radio's settings or answer anything. |
| `SourceAdapter` | Turns one protocol's bytes into rows, receiver fixes and spectrum readings. Stateless; `decoder()` makes the per-device state. |
| `SourceDecoder.discovered` | Capability discovery: what this one device has actually delivered (RSSI, SNR, positions, sensors…), a subset of what the adapter declares. The app shows and offers only that. |
| `SourceHub` | Runs any number of sources at once, of any protocol, beside the radios. Writes in one transaction per tick, stops a source that throws without affecting anything else, stamps the station position only on rows the user's own nearby receiver heard. Off until the user starts a source. |
| `SourceRegistry` | The one list of everything MeshSurvey knows. Meshtastic and MeshCore are listed as mesh radios that keep their own engine (A/B tests, fenced test sends, presets); everything else is passive. |
| `Capabilities` | Still decides what the UI may enable per platform and transport. A protocol name alone enables nothing. |

Rules carried over from [CAPABILITIES.md](CAPABILITIES.md): receive or file import only, no automatic probe, no firmware or
config change, no network join, no MQTT in core, every live feed off by default, provenance always kept (own radio, network
server, internet report, not over the air), missing values stay empty.

## Implementation checklist

Legend: ✅ done and unit-tested · 🟡 built, needs real hardware · ⏳ next · ✖ not pursued (reason given)

| Source | Decoder | Live transport | Notes |
|---|---|---|---|
| Meshtastic, MeshCore | existing engine | existing (USB, BLE, TCP) | Listed in the registry; unchanged. |
| APRS from a KISS TNC (Dire Wolf, hardware TNC, KISS handheld) | ✅ AX.25 + APRS positions (uncompressed, compressed, objects, items, Mic-E) | 🟡 TCP, serial, BLE (Android) | Sends no KISS commands. |
| BLE / serial HT radios with a KISS TNC (Mobilinkd, Kenwood TH-D74/D75 over BT serial, Benshi-family BLE HTs) | ✅ same APRS decoder | 🟡 serial (Windows: Bluetooth COM ports too), BLE KISS (Android) | Classic Bluetooth serial appears as a COM port on Windows. |
| LoRaWAN from your own gateway (Semtech UDP forwarder) | ✅ rxpk + MAC header (DevAddr, DevEUI, frame count) | 🟡 UDP 1700 | Never acknowledges, never sends downlinks; payloads are not decrypted. |
| LoRaWAN from ChirpStack | file import (existing) | ✖ live | No MQTT in core. |
| ATAK / TAK | ✅ CoT XML and TAK protocol v1 mesh protobuf | 🟡 UDP multicast 239.2.3.1:6969, plain TCP | Network positions, never RF. TLS TAK servers need certificates: not supported. |
| Reticulum / RNode | ✅ RNode KISS (RSSI, SNR reports) + Reticulum header | 🟡 serial, BLE (Android, Nordic UART) | Only RNodes in **TNC mode** (`rnodeconf --tnc`): host mode needs radio commands, which MeshSurvey never sends. Announces' app data and LXMF are not read. |
| Reticulum file | file import (existing) | | |
| SDR sensors (rtl_433) | ✅ JSON lines, syslog wrapper, environment values | 🟡 TCP, UDP | RSSI/SNR are relative dB. |
| SDR spectrum (rtl_power, hackrf_sweep) | ✅ CSV bins | 🟡 TCP | Relative dB, in memory only. |
| External GPS (NMEA) | ✅ GGA + GST, measured fixes only | 🟡 serial, TCP, UDP | Fixes show in the source's status; using them as the station position is ⏳ (Windows serial NMEA already is a position source). |
| Environmental sensors | ✅ via rtl_433 and custom boards | | Meshtastic telemetry stays in the radio engine. |
| Custom LoRa boards | ✅ "msl" v1 JSON lines (below), Meshtastic header decode | 🟡 serial, TCP, UDP, BLE (Android, Nordic UART) | |
| Third-party logs | ✅ rtl_433, rtl_power, CoT, forwarder JSON through the same decoders | file replay | Plus the existing Dire Wolf, ChirpStack and Reticulum importers. |
| DMR | ✖ | | No documented open receive interface on common radios; programming cables write to the radio. Revisit for an SDR decoder (dsd-fme) output format if asked. |
| APRS-IS | ✖ | | Internet, not radio; live internet feeds stay out of core. |

## Using it

Settings > Radios and sources > Other sources. Pick the kind of source, the connection (TCP, UDP or serial), the address or
port, and press Start. Several can run at once, next to the radios. Each row shows what that device has actually delivered so
far ("Delivers: …") and any hint (for example "is the TNC in KISS mode?"). "Read a saved file" replays a capture through the
same decoder. Rows appear under Map > Layers > Imported from other networks and in Settings > Data.

## Custom LoRa boards: the "msl" line format, version 1

A receive-only sketch prints one JSON object per received packet on its serial port (any other lines are ignored):

```json
{"msl":1,"rssi":-101.5,"snr":6.25,"freq":906.875,"sf":11,"bw":250,"cr":5,"hex":"FFFFFFFF4D3C2B1A4200000061080000DEADBEEF","proto":"meshtastic"}
```

| Field | Meaning |
|---|---|
| `msl` | Must be 1. |
| `rssi`, `snr` | dBm and dB as the radio reports them. |
| `freq`, `sf`, `bw`, `cr` | MHz, spreading factor, kHz, coding rate denominator. |
| `hex` | The received bytes. |
| `proto` | Optional. `"meshtastic"` decodes the unencrypted 16-byte header: sender and hop count. |
| `id` | Optional sender name if the sketch knows it. |
| `t` | Optional Unix time in milliseconds. |
| `lat`, `lon` | Optional position carried in the packet. |
| `temp_c`, `hum`, `press_hpa`, `batt_v` | Optional sensor values. |

The sketch must only listen. MeshSurvey never writes to the board.

## Needs real hardware

- APRS: Dire Wolf KISS TCP; a USB TNC; a KISS handheld over Bluetooth serial (Windows COM port); a BLE KISS TNC or handheld on Android (pairing dialog, notifications).
- LoRaWAN: a RAK (or other) gateway with a second server address pointed at MeshSurvey; check the forwarder keeps running without acknowledgements.
- TAK: ATAK on the same Wi-Fi as the phone or PC (multicast must reach it; Android needs a multicast lock).
- RNode in TNC mode on USB and BLE.
- rtl_433 and rtl_power on a desktop with an RTL-SDR.
- A USB or Bluetooth NMEA GPS.
- A custom board printing "msl" lines.
