# MeshMapper_Flutter_App vs MeshSurvey's MeshCore code (investigation, 2026-12-01)

**Status:** source reading only. Nothing here was run on a radio. No code was copied or ported in this pass.

## What was compared
* Upstream: github.com/MeshMapper/MeshMapper_Flutter_App at `bc1b8d6` (shallow clone, latest commits are server-setting and upload fixes; none touch the MeshCore parsing). **License: MIT, (c) 2026 MeshMapper.** `THIRD_PARTY_LICENSES` adds MIT notices for meshcore-open (USB serial code, Android) and `third_party/maplibre_gl` has its own LICENSE. Dependencies are separate licences: check each one's file before copying anything from it.
* Firmware reference: meshcore-dev/MeshCore `examples/companion_radio/MyMesh.cpp` at `75b04ef` (2026-11-14), read to settle disputed points.
* Ours: `core/.../radio/MeshCore.kt`, `RadioClient.kt` (MeshCore section), `log/ReceptionLogger.kt` (`onMeshCore`), `androidApp/.../BleLink.kt`, `AndroidPlatform.kt`, `jvmShared/.../HelperBle.kt`, `StreamLinks.kt`.
* Not examined: the Windows BLE helper (`desktopApp/native/windows-ble`) against upstream (upstream has no equivalent), iOS paths, upstream's server/portal code.
* If code is copied later: keep the MIT notice with the copied files and add upstream to our third-party notices.

## Confirmed to match (no action)
| Area | Upstream | Ours | Firmware check |
|---|---|---|---|
| `PUSH_LOG_RX_DATA` (0x88) | `connection.dart _onLogRxDataPush`: snr = int8/4, rssi = int8, raw rest | `MeshCore.decodeRx` | `MyMesh.cpp:291` agrees |
| Transport-code offset (route 0 and 3: +4 bytes) | `packet_metadata.dart` | `decodeRx` | n/a |
| Path length byte: low 6 bits count, high 2 bits hash size−1 | same | same | n/a |
| Direct-routed packets give no "heard from" | `rx_logger.dart` skips them | `heardPrefix` null unless flood | n/a |
| SELF_INFO layout, freq in kHz, bandwidth in Hz | `_onSelfInfoResponse` | `decodeSelfInfo` | `MyMesh.cpp:1076-1110` agrees |
| DEVICE_INFO offsets (build 8, model 20, version 60) | `_onDeviceInfoResponse` | `decodeDeviceInfo` | `MyMesh.cpp:1056` agrees |
| Advert flags incl. feature bytes (0x20/0x40) | upstream skips only lat/lon | ours handles both | ours is the more complete |
| GPS provenance | position read without an age check at RX | fix age ≤ 10 s, accuracy, source and position age stored | ours is stricter |

## Gaps
Blocks = blocks the first hardware session. "Passive" = affects only listening; "active" = would matter only for transmit testing.

| ID | Gap | Upstream file | Our file | Check on hardware | Blocks? |
|---|---|---|---|---|---|
| MM-01 | **No MeshCore over Bluetooth on Android.** The Android scan filters on the Meshtastic service UUID only and `BleLink` rejects anything else ("Not a Meshtastic device"), so a MeshCore companion radio never appears in the Android list. USB OTG and TCP on Android use the shared stream link and do support MeshCore, as does Windows BLE (Nordic UART in the helper). | `services/bluetooth/mobile_bluetooth.dart`, `BleUuids` in `meshcore/protocol_constants.dart` (NUS `6E400001/2/3`) | `BleLink.kt:34-37,~82`, `AndroidPlatform.kt:81` | Android, MeshCore radio powered, Bluetooth scan: not listed. | **Yes for Android-BLE MeshCore.** No for Android USB/TCP and Windows. Needs a new NUS link and hardware to verify. |
| MM-02 | **Protocol probe is one shot.** Sends DEVICE_QUERY, waits 2.5 s, then falls back to Meshtastic. Upstream waits 500 ms after connect and sends APP_START straight after DEVICE_QUERY ("some devices won't respond otherwise"). The firmware at `75b04ef` has **no precondition** for DEVICE_QUERY (`MyMesh.cpp:1056`), so the upstream comment is not confirmed for current firmware. A reply lost during BLE/USB start-up would misidentify a MeshCore radio as Meshtastic. | `connection.dart connect/deviceQuery` | `RadioClient.kt startProbe/tickProbe` | Cold-connect each MeshCore radio (USB and BLE) five times; each must read "MeshCore radio; reading its settings". | Unconfirmed. Treat as a first-session check; patch (second DEVICE_QUERY and APP_START in the probe, both already allowed) only if it fails. 2026-12-01: the one silent USB radio (RAK4631) runs `companion_radio_ble` firmware with no USB companion interface, so it is not evidence for this gap; no probe change. Silent USB radios now get a "may be Bluetooth-only MeshCore firmware" message. |
| MM-03 | **No noise floor / radio stats.** `CMD_GET_STATS` (56) type 1 returns noise floor (int16), last RSSI/SNR, TX/RX airtime (`MyMesh.cpp:1914-1940`); upstream polls it every 5 s and treats 0 as an AGC reset. It is local (no transmission) but not in `MeshCore.ALLOWED_COMMANDS`. | `connection.dart getStats/_onStatsResponse` | `MeshCore.kt ALLOWED_COMMANDS` | MeshCore radio idle: noise floor around −110 to −100 dBm; 0 right after an AGC reset must be ignored. | No (passive). Changing the allowed-command list is a transmit-safeguard file: ask first. |
| MM-04 | Adverts become known nodes with no sanity check (printable name, name present). Upstream drops names under 60 % printable. Neither side verifies the advert signature. | `meshcore/packet_validator.dart parseAdvertName` | `SurveyEngine.onMeshCoreNode` | Heard-nodes list after a long drive: look for names of garbage characters. | No. Backlog. |
| MM-05 | Co-located strong signals are not flagged. Upstream drops RSSI ≥ −30 dBm as a nearby repeater ("carpeater"). A survey next to an own repeater would add very high RSSI cells. Flagging (not dropping) fits our evidence rules. | `packet_validator.dart maxRssiThreshold` | `ReceptionLogger` / community flags | Run next to a second radio; check the cell and community flags. | No. Opus/backlog (statistics). |
| MM-06 | DEVICE_INFO trailing fields not decoded: "repeat enabled" (v9+) and path hash mode (v10+). Useful context for reports, not for logging. | `_onDeviceInfoResponse` | `decodeDeviceInfo` | Compare with the MeshCore app's radio settings. | No. |
| MM-07 | Announced versions differ (we send app target 3 / APP_START version 3; upstream 4 / 1). The firmware only stores them and uses the target for message formats we never request (`MyMesh.cpp:443,561`). | `supportedCompanionProtocolVersion` | `MeshCore.APP_TARGET_VER` | none | No. |

## Intentionally not taken from upstream
Upstream is an **active** wardriving app: it sets the radio clock, creates a channel, transmits pings with GPS and tracks repeater echoes (`tx_tracker.dart`), uses flood scopes and path-hash mode, and signs requests. MeshSurvey is passive-first and its MeshCore client is limited to four local commands. So the "repeater response handling/correlation" and ping-timing logic have no counterpart here and were not ported. Their methodology, for the record: a ping needs GPS within 60 s and 100 m accuracy, pings are spaced at least 25 m apart, and an RX observation per repeater is the best SNR in a 25 m / 30 s batch.

## Recommendation
No code was ported: no gap is both confirmed and small. MM-01 is confirmed but is a new transport needing a radio to verify. MM-02 is the one to test first. If it fails on hardware it is a few lines in `startProbe`.
