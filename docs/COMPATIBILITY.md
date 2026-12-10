# Hardware and firmware compatibility

**Status: first user reports received (2026-11-27), see "Verified so far". Everything else is targeted, not verified.**
Please report results (device, firmware, transport, OS) so the table fills with measured entries.

## Verified so far (user reports, informal; full HV checks still pending)
| Date | Device | Host / transport | App build | What worked | Not yet checked |
|---|---|---|---|---|---|
| 2026-11-27 | LilyGO T-Echo (nRF52), firmware not recorded | Windows, USB | run 46090544108 ("Position sources…") | Connects, receives and logs packets; **radio's own GPS** used as receiver position | Firmware version; full-precision radio GPS (newer build); Bluetooth; RSSI/SNR vs official app (HV-10/11) |
| 2026-11-25 | not recorded | Windows (earlier build) | — | Connected and showed packets | device/transport not recorded |
| 2026-11-27 | LilyGO T-Beam Supreme (ESP32-S3), !33601b74, firmware 2.7.15 | Windows, USB | run 46099687849 | Connects (175 config items), logs packets with RSSI/SNR, radio GPS used as position (6 satellites; accuracy unknown) | connect time; HV-10/11 comparison |
| 2026-11-27 | LilyGO T-Beam Supreme (ESP32-S3), firmware 2.7.15 | Windows, **Bluetooth** (helper; PIN from screen) | run 46099687849 | Found, paired, connected, logging | reconnect after link loss (HV-62) |

Levels used below: **verified** (a user tested it), **expected** (same chip family *and* connection path as a verified device),
**targeted** (implemented with the official API, untested).

## Firmware
| Firmware | Targeted | Why |
|---|---|---|
| 2.8.x | Partial (targeted) | New regions (EU_866, EU_N_868, ITU…) and presets (LITE/NARROW/TINY/MEDIUM_TURBO): labelled, but frequency/airtime UNKNOWN and not offered for test switching |
| 2.6.x – 2.7.x | Targeted | `hop_start` and `relay_node` present; next-hop routing; routing ACKs; behaviour read from master source |
| 2.3 – 2.5 | Works; relay byte unknown | `relay_node` (#19) added in 2.6 → stored as NULL |
| < 2.3 | Works; hops unknown | No `hop_start` → hops stored as NULL |
| Custom/modified firmware | Not required, not assumed | |

## Radios (by connection path)
| Hardware family | USB serial chip | Desktop USB | Android USB | Android BLE | TCP |
|---|---|---|---|---|---|
| Heltec V3/V4, T-Beam, T-LoRa (ESP32-S3) | CP210x / CH9102 / native USB | targeted | targeted | targeted | if Wi-Fi enabled |
| RAK4631 (nRF52) | native USB CDC | targeted | targeted | targeted | with RAK13800 Ethernet |
| T-Echo, Heltec T114 (nRF52) | native USB CDC | targeted | targeted | targeted | — |
| Station G2 | CH9102 | targeted | targeted | targeted | if Wi-Fi enabled |
| Linux-native (meshtasticd) | — | — | — | — | targeted |

**No hardware is listed as compatible.** "Targeted" means the transport is implemented with the
same API the official clients use; it does not mean it works. Entries change to "verified (firmware
x.y, date, report link)" only after the matching hardware checks pass.

## Host platforms
| Platform | Minimum | Transports |
|---|---|---|
| Android | 8.0 (API 26) | BLE, USB-OTG serial, TCP |
| Windows 10/11 | Bundled Java runtime (MSI) | USB serial, TCP, BLE (BLE: implemented, unverified) |
| macOS / Linux | JDK 17 (no packaged build) | USB serial, TCP. No BLE |
| iOS | Not supported. A possible later port would be a separate repository built from this one's common code (see docs/ARCHITECTURE.md) | |
