# Hardware validation checklist (gate before Advanced / community work)

Run with **two radios you control** (A and B), stock firmware, and if possible a third
"bystander" node running the official app to watch for unintended traffic. Record firmware
version, hardware, transport and OS for every run. A check passes only when the stated evidence is
recorded. Copy the results table at the bottom into an issue or `docs/validation-results/`.

**Equipment:** 2 × Meshtastic radios (ideally one ESP32 and one nRF52), an Android phone, a
Windows PC, USB data cables. Optional: an SDR (RTL-SDR covers 433/868/915 MHz) for HV-40, and a
USB GPS receiver with NMEA output.

## A. Build and launch
| ID | Check | Pass evidence |
|---|---|---|
| HV-01 | `gradlew.bat :core:desktopTest` passes on Windows | Test report, 0 failures |
| HV-02 | `gradlew.bat :desktopApp:run` opens the window | Screenshot |
| HV-03 | `:desktopApp:packageMsi` produces an installer that installs and starts | MSI file + screenshot |
| HV-04 | `:androidApp:assembleDebug` builds; APK installs and starts on Android 8+ and 14+ | Device models + screenshots |
| HV-05 | Simulated radio: logging, map, A/B session and preset change all run; everything shows SIMULATED | Screenshot of red SIMULATED chip |
| HV-06 | **Clean Windows PC** (no Java, no Android Studio, standard user): MSI from GitHub installs without admin rights, starts from Start menu, upgrades over itself, uninstalls | Screenshots; `java -version` showing "not recognized" |
| HV-07 | APK from GitHub installs on a phone that never had developer tools; a newer CI APK installs over it and keeps data | Screenshots |
| HV-08 | First-run flow: a person who has not read the docs connects a radio, chooses a role and starts logging/testing | Observer notes, time taken |

## B. Connection and passive logging (per transport: Windows USB, Windows TCP, Android BLE, Android USB, Android TCP)
| ID | Check | Pass evidence |
|---|---|---|
| HV-10 | Connects; status reaches **Logging**; node id, firmware, preset, region shown | Screenshot |
| HV-11 | Receptions appear with RSSI/SNR matching the official app's values for the same packets (±1 dB SNR, ±2 dBm RSSI) | Side-by-side screenshots |
| HV-12 | **Passivity**: 30 min logging on a busy channel → bystander node sees **zero** packets from the survey radio beyond its own normal NodeInfo/telemetry schedule | Bystander packet log |
| HV-13 | Heartbeat (serial/TCP): leave connected 15 min; no NodeInfo broadcast is caused by the app (compare with the radio's broadcast interval) | Bystander log |
| HV-14 | Unplug/replug USB, walk out of BLE range and back: reconnects automatically; logging session closes and reopens | Event log |
| HV-15 | Kill the app mid-session, restart: previous session marked INTERRUPTED | Session list / export |
| HV-16 | Disconnect for 2 min while packets are received, reconnect: queued packets are marked **late** with no position | Monitor screenshot |
| HV-17 | Encrypted traffic (channel A doesn't have) appears as ENCRYPTED, if the firmware forwards it | Monitor screenshot, or "not forwarded" noted |
| HV-18 | Duplicate suppression: with B and a relay in range, one packet heard directly and via relay appears **once** | Monitor + firmware debug log |
| HV-19 | **Screen locked, Android:** connect over BLE, lock the phone for 30 min while walking/driving. Afterwards: receptions and track continued (compare reception count with the official app on another phone, or the node's own packet counters); Monitor shows "app suspended" count/longest gap — must be 0 or short | Screenshots of Monitor + export; phone model/Android version; battery-optimisation setting used |
| HV-19b | Same with the phone's battery saver ON and with "Optimised" battery setting: record the gaps the app reports | Monitor timing line |
| HV-19c | Force-stop or swipe away the app mid-session; reopen: all rows logged up to that moment are present, session marked interrupted | Export before/after |

## C. GPS
| ID | Check | Pass evidence |
|---|---|---|
| HV-20 | Android GPS: positions and accuracy shown; fix age goes stale when GPS is blocked; receptions then have no position | Screenshots |
| HV-20b | Android mock-location app: fixes are tagged MOCK in the export | CSV excerpt |
| HV-20c | Change the phone/PC clock by 5 min while logging: a clock-change event appears and is exported | Monitor + bundle `clock_events` |
| HV-21 | Windows NMEA GPS: fix detected; accuracy from GST if supported, otherwise "unknown" | Screenshot + receiver model |
| HV-22 | Drive test: track recorded, grey "surveyed, nothing heard" cells appear where nothing was heard | Map screenshot + GeoJSON |

## D. Controlled tests (A/B)
| ID | Check | Pass evidence |
|---|---|---|
| HV-30 | ACK mode, B in range: status **DELIVERED**; routing report sender = B | Test list + firmware debug log |
| HV-31 | ACK mode, B powered off: **RELAY_OBSERVED** (if relays exist) then **NO_ACK (MAX_RETRANSMIT)**, never DELIVERED | Test list |
| HV-32 | Direct-only mode: B's MeshSurvey logs the test with `hop_start = 0`; bystander/relays do **not** rebroadcast it; A shows UNKNOWN | B log, bystander log |
| HV-33 | B on a different channel/PSK: NAK → **REJECTED** (or NO_ACK if no NAK), documented which | Test list |
| HV-34 | Spacing: Send is disabled until the computed minimum spacing has passed; timed session interval is raised to the preset minimum | Screenshot |
| HV-35 | Timed session stops on its own at duration, on STOP, on BLE drop, and when the Android app is backgrounded | Event log |
| HV-36 | B running **no app** (stock node only), "stock radio I control" mode, ACK mode: DELIVERED still works; direct-only is refused | Test list |
| HV-36b | **Participation:** B not in a reference session → B records nothing (ignored count rises); wrong code → ignored; correct code → recorded; after B's session ends → ignored again | B screenshots |
| HV-36c | **Late ACK:** A sends to B at the edge of range / while B is briefly off; an ACK arriving after 90 s, or after A reconnects, turns the test into DELIVERED (marked late) | Test list |
| HV-36d | **Queued transmission:** on a busy channel or near the EU duty-cycle limit, record whether QueueStatus rejections occur and appear as NOT_TRANSMITTED | Test list + firmware log |
| HV-36e | **Airtime:** compare the app's *estimated* per-test airtime with an SDR burst length, and note the radio-*reported* air_util_tx before/after a session | SDR capture + session export |
| HV-37 | Export B log → import on A → Compare: received-at-B rows match B's list; measured delivery ratio shown | Screenshot + both bundles |
| HV-38 | EU regions: tests eventually hit DUTY_CYCLE_LIMIT if forced; recorded as NOT_TRANSMITTED | Test list (only if legally possible) |

## E. Temporary preset change
| ID | Check | Pass evidence |
|---|---|---|
| HV-39 | Review dialog lists before/after preset, frequency and warnings; **nothing is sent until Apply** (bystander and radio unchanged after Cancel) | Screenshot |
| HV-40 | Apply SHORT_TURBO (where legal): radio reboots, app reconnects, banner says **ACTIVE**; device screen/official app shows the new preset; **SDR shows a carrier at the calculated frequency** (±10 kHz) | Screenshots + SDR waterfall |
| HV-40b | Refusals: radio with custom LoRa settings (use_preset off), with a frequency override, and on EU_868 with SHORT_TURBO → each refused with an explanation, nothing sent (official app shows unchanged config) | Screenshots |
| HV-40c | Kill the app and reboot the PC/phone while a temporary preset is ACTIVE; reopen: banner reappears; backup file present in app storage contains manual restore instructions | Screenshots + backup file |
| HV-41 | Restore: radio back on the original preset; **every LoRa setting** (tx power, boosted gain, ignore list, slot, override) identical in the official app/CLI (`meshtastic --get lora`) before vs after | CLI output before/after |
| HV-42 | Kill the app while ACTIVE, restart and reconnect: banner reappears and Restore works | Screenshots |
| HV-43 | Admin from the local client works with no session passkey error on the tested firmware versions | Event log |
| HV-44 | Measurements taken during the temporary preset are tagged with it in the CSV export | CSV excerpt |

## F. Maps
| ID | Check | Pass evidence |
|---|---|---|
| HV-50 | Online tiles cached; in offline-only mode cached tiles still show | Screenshot |
| HV-51 | Raster MBTiles (PNG and JPEG) displays correctly aligned (TMS flip) on Windows and Android | Screenshot over a known landmark |
| HV-52 | Vector MBTiles is refused with a clear message | Screenshot |

## G. Bluetooth (Windows helper; Android fix)
| ID | Check | Evidence |
|---|---|---|
| HV-60 | Windows: Connect → Search again lists the radio by name (and "paired" if Windows already paired it); with Bluetooth off, the reason is shown instead | Screenshot of both states |
| HV-61 | Windows: first connection with the correct PIN pairs and connects; a wrong PIN fails with the PIN hint; the radio appears in Windows' Bluetooth list afterwards | Screenshots |
| HV-62 | Windows: status reaches "Logging"; packets appear in Monitor with RSSI/SNR matching the official app within a few dB; switching the radio off shows "link lost" and reconnects when it returns; no test is resumed automatically | Screenshot + export |
| HV-63 | Android: a radio that previously stalled at "Syncing…" (T-Echo) now shows "N items received" and reaches "Logging", or fails with the 3-try message instead of hanging | Screenshot of the status line |

## H. Position sources (radio GPS, Windows location)
| ID | Check | Evidence |
|---|---|---|
| HV-64 | Windows base, radio with GPS fix (or a fixed position set in the radio), no other position source chosen: the app switches to "Radio's own GPS" by itself, shows "assumed stationary" and the position age, and receptions get the radio's full-precision position, **also on the default public channel** (it is read from the radio, not from its blurred broadcasts). Export shows source RADIO and position_age_ms | Screenshot of the status line; CSV columns fix_source, position_age_ms |
| HV-65 | Windows laptop: "Windows location" gives positions with plausible accuracy while driving; with location turned off for desktop apps, the clear refusal message appears | Screenshot + exported track |

## I. MeshCore (listen-only)
| ID | Procedure | Evidence |
|---|---|---|
| HV-66 | MeshCore companion radio (USB firmware) on Windows: Connect → status "MeshCore radio; reading its settings" → "Logging"; top bar shows its name with "(MC)" and voltage; Monitor shows receptions tagged "MC <freq>/BW/SF" with SNR/RSSI close to the MeshCore app's; the MeshCore phone app still receives its messages afterwards | Screenshots |
| HV-67 | Meshtastic radio over USB after this change still reaches "Logging" (a few seconds slower: probe first) | Screenshot of the status line |
| HV-68 | MeshCore Bluetooth companion radio on Windows: listed as "MeshCore" in Connect, pairs with its PIN, reaches "Logging" | Screenshots |
| HV-69 | Map with MeshCore data: Known nodes shows repeaters at their advertised positions; Heard from colours points per repeater; picking one repeater in Nodes filters the tiles and draws lines to it | Screenshot |

## J. Coverage prediction
| ID | Procedure | Evidence |
|---|---|---|
| HV-70 | Run a Site Planner prediction for one of your nodes, Export → GeoJSON, import it under Map → Prediction…, choose that node as transmitter after a drive or walk: bands line up with the planner's map; cells show agree/stronger/weaker; the summary's counts match the map | Screenshot of map + summary |
| HV-72 | Two radios: A in the car with *Adaptive (moving)*, B at home in a reference session. Drive 15 min, park 10 min, drive on: pings at new squares, gaps 30/45/60/90… while parked, an immediate ping when moving again; the Test card's "next ping" note matches | Screenshot + exported bundle |
| HV-73 | Beacon on the fixed node (60 s, 10 min): ends on its own; a DM "restart <PIN>" from the target restarts it; the same text from another node does not | Screenshots of both phones |
| HV-74 | Device B with *Answer direct messages* on: a DM "ping test 42" from a stock app gets "st 42" back; a DM "ok" gets nothing | Screenshot of the stock app |
| HV-75 | Remote admin: add this radio's public key to a second node's Admin keys; Read status shows its preset/role/firmware; Reboot… restarts it; a node without the key shows "does not list this radio's public key" | Screenshots |
| HV-78 | Settings → Radio settings on a T-Beam over USB: Save current settings; change role to CLIENT_MUTE and hops to 4; radio restarts and the line shows "Confirmed"; check in the official app; Restore last save; official app shows the original values. Repeat over Bluetooth | Screenshots of both apps |
| HV-80 | Two radios, Device A on the phone with GPS outside any privacy zone: send one test ping to B; B's map shows a square at A's ≈37 m square under "Pings heard (sender squares)". Repeat inside a privacy zone: no square | Screenshots |
| HV-81 | Android phone over ADB: portrait/landscape, dark/light screenshots of Map, Setup, Settings, Dual; rotate during a session (tab and dialogs stay); status-bar icons readable; keyboard does not cover fields; auto-upload sends a finished session with the permission on | Screenshots, logcat |
| HV-82 | Windows Bluetooth helper protocol 3 (STOP inside the helper). Needs `--allow-tx`/the user's OK, a second radio (or the official app on a phone) logging the target, both on the same preset. (a) Connect over Bluetooth; the debug log shows the helper's "ready meshsurvey-ble 3". (b) Start a timed session at the minimum interval and press STOP right after a ping is sent; repeat 5 times: the receiving side logs no ping after STOP except one already shown as sent before it. (c) RX-only on during a session: same. (d) B side over Bluetooth with DM answers on: stop the reference session right after a DM arrives; no answer arrives at the sender. (e) Remove the helper override / install an older build's helper: connection still works (protocol 1 or 2). Pass = no transmission after STOP beyond the one write already started | Debug log, receiving side's log, screenshots |
| HV-79 | Windows Bluetooth with a radio in random-PIN mode, not yet paired (remove it from Windows Bluetooth devices first), PIN box empty: the PIN dialog appears while the radio shows a PIN; entering it pairs and connects. Cancel: clear failure message. Fixed-PIN radio with the PIN typed in advance: no dialog | Screenshots |
| HV-77 | Dual tab with two radios (one USB, one Bluetooth), same preset, 30 cm apart, 30 min: score moves, PNG and CSV save; turn the Bluetooth radio's phone link off for 2 min without disconnecting (or walk it out of range): "link silent" appears and the badge leaves "No link gaps detected"; swap antennas and repeat: the lead follows the antenna | Screenshots, PNG, CSV |
| HV-76 | Test preset SHORT_TURBO with automatic restore, then Disconnect: radio comes back on LONG_FAST on its own (check its screen or the Meshtastic app); unplug mid-test and reconnect: app restores it | Screenshot / photo of the radio screen |

## K. Active probes, updates and the December 2026 batch
Run in the order and with the safety notes of `docs/HARDWARE_TEST_SCRIPT.md` (owner present; steps marked TX transmit).
| ID | Check | Pass evidence |
|---|---|---|
| HV-83 | Keep the screen on (Android) holds the screen only while switched on; survives a restart | Owner note |
| HV-84 | History → Sessions deletes one session (and its probes); the running session cannot be deleted | Screenshots before/after |
| HV-85 | Probes (CSV) and GeoJSON exports open in a spreadsheet / GIS viewer with the session's probes | Saved files |
| HV-86 | In-app update on the platform not yet tried (Android unknown-apps prompt or Windows MSI upgrade); data kept | About before/after |
| HV-87 | MeshCore: #wardriving added to the empty slot only | Channel list before/after |
| HV-88 | MeshCore TX ping echoed by a repeater; echo credited to its key prefix; nothing else sent | Pings result, event log |
| HV-89 | MeshCore discovery lists nearby repeaters with SNR both ways | Pings result |
| HV-90 | MeshCore trace through one repeater | Pings result |
| HV-91 | CARpeater filter (single-hop dropped, longer path credits the hop before) and −30 dBm filter on/off | Pings results |
| HV-92 | Meshtastic: private "meshsurvey" channel added to a free slot only; radio reconnects | Channel list before/after |
| HV-93 | Meshtastic channel ping: repeated with a neighbour on, not repeated with it off | Pings results |
| HV-94 | Meshtastic traceroute to a picked node: route and SNR both ways; 30 s gap enforced | Pings result |
| HV-95 | Map STOP, top-bar Stop, Pings "Stop sending" and RX-only each end Active at once; nothing sent after | Event log |
| HV-96 | MeshCore Active drive from the Map tab, Liberal (ping/discovery alternating every 15 s) then Conservative (30 s, 25 m, heard squares deferred); #wardriving was added on connect; map Probes layer matches | Probes CSV, map screenshot |
| HV-97 | Meshtastic Active drive: channel pings never closer than 30 s; traceroutes ≥ 30 s apart | Probes CSV |

## Results table
| ID | Date | Firmware | Hardware | Transport/OS | Result (pass/fail/n.a.) | Evidence link | Notes |
|---|---|---|---|---|---|---|---|
| HV-10 (partial) | 2026-11-27 | not recorded | LilyGO T-Echo | USB / Windows | pass (connect + packets logged) | user report | RSSI/SNR not yet compared with the official app |
| HV-64 (partial) | 2026-11-27 | not recorded | LilyGO T-Echo (built-in GPS) | USB / Windows | pass (radio GPS used as position) | user report | build before the full-precision NodeInfo polling; re-test with current build |
| Bench B1/B2, COM3 | 2026-11-29 | 2.7.26.54e0d8d | LilyGO T-Beam S3 Core, LONG_FAST, US | USB / Windows | pass | local bench report (not committed) | role CLIENT; listen-only |
| Bench B1/B2, COM5 | 2026-11-29 | 2.7.26.54e0d8d | LilyGO T-Echo, MEDIUM_FAST, US | USB / Windows | pass | local bench report | role CLIENT; preset differs from COM3 |
| Bench B3 / U-83, COM3 | 2026-11-29 | 2.7.26.54e0d8d | LilyGO T-Beam S3 Core | USB / Windows | heartbeat NOT answered within 10 s; own-info fallback answered (runner prints PASS because the fallback works). The fallback answer has the same weakness as COM5's (any frame counts, VER-01) | local bench report | Bluetooth not tested |
| Bench B3 / U-83, COM5 | 2026-11-29 | 2.7.26.54e0d8d | LilyGO T-Echo | USB / Windows | WEAK EVIDENCE: "answered in about 1 s" means *some* frame arrived within 10 s; the bench (277a5ce) did not check that it was a reply to the heartbeat (audit VER-01, confirmed in source 2026-11-30). Unrelated mesh traffic could explain it. Rerun with the build that has the VER-01 fix (2026-11-30); until then this stays weak evidence | local bench report | the COM3/COM5 difference is not established until then |
| Bench B4 (two radios, 2 min) | 2026-11-29 | 2.7.26.54e0d8d | T-Beam S3 Core + T-Echo | USB x2 / Windows | pass: 0 stalls, 0 drops on both | local bench report | |
| Bench B8 / Dual tab (5 min listening) | 2026-11-29 | 2.7.26.54e0d8d | T-Beam S3 Core + T-Echo | USB x2 / Windows | info only: nothing heard by either radio | local bench report | different presets, so no shared traffic expected; not scored. Re-run on one preset (HV-77) |
| Bench B5, B6, B7 (listen-only runs) | 2026-11-29 | - | - | - | not run | - | B5 needs --allow-tx; B6/B7 need --allow-config |
| Bench B5 (--allow-tx), COM3 → COM5 | 2026-11-29 | 2.7.26.54e0d8d | T-Beam S3 Core → T-Echo | USB x2 / Windows | fail: NOT_TRANSMITTED, queueStatus res 39 = PKI_SEND_FAIL_PUBLIC_KEY; nothing went on air | bench DB (local) | expected with the radios on different presets: COM3 had never heard COM5's node info, so firmware 2.7 refuses the DM. App now names the error and explains it. Re-test on one preset |
| HV-78 / bench B6 (--allow-config), COM3 | 2026-11-29 | 2.7.26.54e0d8d | T-Beam S3 Core | USB / Windows | fail: hop limit 3 → 4 CONFIRMED; Restore last save UNCONFIRMED (no config reported within 180 s); radio never came back to READY in the remaining ~5.5 min | bench DB (local) | the bench used a single-use connection (no reconnect) and logged no radio states; most likely the connection was lost while the radio restarted after the restore commit. Hop limit on COM3 afterwards: not verified (original value 3). Bench now reconnects, logs radio states and skips B7 after an unconfirmed restore |
| Bench B7 / B8 (same run) | 2026-11-29 | - | - | - | not recorded | - | run stopped by hand after B6; B7 had printed no result |
| HV-79 (Bluetooth PIN pairing) | 2026-11-29 | - | - | - | not tested | - | |
| Bench B1/B2, COM4 (0.1.122) | 2026-12-01 | 2.7.26.54e0d8d | LilyGO T-Beam S3 Core `!33601b74`, US, MEDIUM_FAST | USB / Windows 11 | pass | local bench report (not committed) | role CLIENT; config download READY at 7 s (245 items) |
| Bench B1/B2, COM8 (0.1.122) | 2026-12-01 | 2.7.26.54e0d8d | Heltec V3 `!b03bce2c`, US, MEDIUM_FAST | USB (CP2102) / Windows 11 | pass | local bench report | role CLIENT; READY at 5 s (156 items), but identified as Meshtastic only after the MeshCore probe timed out (see the 2026-12-01 note below) |
| Bench B3 / U-83, COM4 and COM8 (0.1.122, VER-01 fix) | 2026-12-01 | 2.7.26.54e0d8d | T-Beam S3 Core; Heltec V3 | USB x2 / Windows 11 | pass: queue-status reply to the heartbeat, COM4 in about 10 s, COM8 in about 1 s | local bench report | the reply type is checked now, but the firmware does not echo the nonce, so this shows *a* heartbeat reply arrived, not which one. COM4's 10 s is at the edge of the window |
| Bench B4 (two radios, 2 min, 0.1.122) | 2026-12-01 | 2.7.26.54e0d8d | T-Beam S3 Core + Heltec V3 | USB x2 / Windows 11 | pass: 0 stalls, 0 drops on both | local bench report | |
| **Bench B5 (--allow-tx), COM4 → COM8** (HV-30 partial) | 2026-12-01 | 2.7.26.54e0d8d | T-Beam S3 Core → Heltec V3 | USB x2 / Windows 11 | **pass**: sent — sender status DELIVERED; ACK — destination ACK; receiver log — COM8 logged this test (session, sequence and packet id matched), RSSI -3 dBm, SNR 10.5 dB | local bench report | one ping only. **Close range:** RSSI -3 dBm with both radios at tx_power 30 means the receiver was near saturation (distance not measured). This proves the send / ACK / receiver-log path, nothing about range, sensitivity or link margin. HV-30 also asks for the firmware's routing report naming B; not captured |
| Bench B8 / Dual tab (5 min, 0.1.122) | 2026-12-01 | 2.7.26.54e0d8d | T-Beam S3 Core + Heltec V3, same preset and frequency | USB x2 / Windows 11 | pass (counts only): 18 heard by both, 0 only A, 0 only B, 0 excluded | local bench report | first scored Dual run on one preset; close range, so no leader is meaningful |
| Bench B6 / B7 (0.1.122) | 2026-12-01 | - | - | - | not run | - | `--allow-config` deliberately off; no radio settings were changed |
| Bench run 2, roles reversed: B1–B4, B8 (0.1.122) | 2026-12-01 | 2.7.26.54e0d8d | Heltec V3 (COM8, first) + T-Beam S3 Core (COM4) | USB x2 / Windows 11 | pass, with B3.2 INFO: COM4's heartbeat was **not** answered within 10 s this time; the own-info fallback was (config_complete with the request's id). COM8 heartbeat in about 1 s. B4 0 stalls/drops on both. B8: 20 heard by both, 0 by one only, 0 excluded | local bench report | same settings as run 1, unchanged. COM4 answered the heartbeat at about 10 s in run 1 and not within 10 s in run 2: its heartbeat reply time sits at the edge of the window (compare the 2026-11-29 COM3 row, same model) |
| **Bench B5 (--allow-tx), COM8 → COM4** (HV-30 partial) | 2026-12-01 | 2.7.26.54e0d8d | Heltec V3 → T-Beam S3 Core | USB x2 / Windows 11 | **pass**: sent — sender status DELIVERED; ACK — destination ACK; matching reception — COM4 logged this test (session, sequence and packet id matched), RSSI -6 dBm, SNR 10.5 dB | local bench report | one ping only, same close-range limitation as COM4 → COM8. Both directions now pass at close range |
| MeshCore USB, COM5 (installed 0.1.122) | 2026-12-01 | RAK4631 `companion_radio_ble` v1.18.0 | RAK4631 (RAK 3401 kit) "SVA4" | USB / Windows 11 | fail, explained: writes accepted, no MeshCore reply | local probe log | owner confirmed `RAK_4631_companion_radio_ble`, which has no USB companion interface. Not an app fault; 0.1.130 now says a silent USB radio may run Bluetooth-only MeshCore firmware |
| MeshCore BLE, RAK4631, helper before attempt 1 (0.1.122) | 2026-12-01 | v1.18.0-81dbae5 (15-Oct-2026) | RAK4631 "MeshCore-SVA4" `D3:C9:5A:6E:87:66` | BLE / Windows 11 | fail: `reading characteristics timed out after 15 s`, 5 of 5, also after unpair and re-pair (PIN 123456) | session log | the two uncached per-UUID characteristic lookups hung |
| MeshCore BLE, RAK4631, meshcore_py 2.3.22 / Bleak 3.1.0 (reference) | 2026-12-01 | v1.18.0-81dbae5 | RAK4631 "SVA4" | BLE / Windows 11 | pass: APP_START, DEVICE_QUERY and battery answered in 1.6 s | session log | upstream client in an isolated venv outside the repo; local requests only |
| **MeshCore BLE, RAK4631, attempt 1 (0.1.131, `b2dbb41`)** | 2026-12-01 | v1.18.0-81dbae5 | RAK4631 "SVA4" | BLE / Windows 11, with Meshtastic on USB at the same time | **pass** (reported by the owner: connects in MeshSurvey alongside the USB Meshtastic radio) | owner's report; Monitor lines not pasted | one GetCharacteristicsAsync per service, session-active wait, step log |
| MeshCore BLE, Heltec V3, bonded reconnect (meshcore_py x3; helper 0.1.122 and 0.1.131) | 2026-12-01 | v1.15.0-dee3e26 (19-Apr-2026), Bluetooth companion | Heltec V3 (ESP32-S3) "MeshCore-SVA2" `48:CA:43:3B:48:71` | BLE / Windows 11 | fail, firmware: connects, discovers, subscribes (`connected 23 meshcore`), writes accepted, **no reply** | session log | matches upstream MeshCore issue #2963 (ESP32-S3: replies stop after a bonded reconnect), fixed by PR #3005 (merged 21 Jul 2026, after 1.15.0) |
| **MeshCore BLE, Heltec V3, fresh pairing (helper 0.1.131)** | 2026-12-01 | v1.15.0-dee3e26 | Heltec V3 "SVA2" | BLE / Windows 11 | **pass on the pairing connection**: DEVICE_INFO in 31 ms, SELF_INFO (910.525 MHz / BW 62.5 / SF7 / CR5), 0x88 receive-log pushes; the next (bonded) connection was silent again | session log | Windows pairing removed with the owner's approval, then pair (PIN on the radio's screen) and connect at once. The radio did not restart (same PIN all day). The official iOS app connects to it (owner) |
| **MeshCore BLE, Heltec V3 after the owner's firmware update, bonded reconnects (helper 0.1.131)** | 2026-12-01 | **v1.18.0-81dbae5** (15-Oct-2026) | Heltec V3 "SVA2" | BLE / Windows 11 | **pass, 2 of 2**: existing Windows bond kept by the update; DEVICE_INFO in 1–2 ms after the write, SELF_INFO after APP_START, connected in about 1.1 s | session log | the 1.15.0 reconnect silence is gone. Upstream fix: MeshCore PR #3005 "fix: preserve bonded BLE reconnects" by Alexander Hoffer (GitHub axhoff), merged by ripplebiz on 21 Jul 2026; it addresses issue #2963. Thanks to them. Which release first shipped it was not checked |
| MeshCore BLE, Heltec V3 v1.18.0, rapid reconnect (3 s after a disconnect) | 2026-12-01 | v1.18.0-81dbae5 | Heltec V3 "SVA2" | BLE / Windows 11 | fail, once: `error connect could not read services (status 1)` (Unreachable) 115 ms into the connect; the next connect 12 s later passed | session log | seen once; cause not determined (likely the radio not yet advertising again, or Windows still closing the previous link). Not reproduced, no change made. Waiting about 10 s before reconnecting avoided it |
| **4-radio passive RX smoke test (0.1.133, `06ad307`)**, 5 min 22:09:14–22:14:14, then MeshCore reconnects | 2026-12-01 | Meshtastic 2.7.26.54e0d8d; MeshCore v1.18.0-81dbae5 | T-Beam S3 Core COM4 `!33601b74` + Heltec V3 COM8 `!b03bce2c` (Meshtastic, US MEDIUM_FAST 913.125 MHz); RAK4631 "SVA4" + Heltec V3 "SVA2" (MeshCore, 910.525 / BW62.5 / SF7) | USB x2 + BLE x2 / Windows 11, one MeshSurvey | **pass (smoke)**: four separate sessions; observations 18 / 18 / 95 / 82, 0 attribution mismatches (protocol, receiver, preset, frequency); Meshtastic A/B 18 both, 0 one-only; MeshCore A/B 78 both, 17 RAK-only, 4 Heltec-only; CPU about 0%, app memory flat (about 310 MB working set, 484–492 MB private), handles about 1,075; database +72 KB, WAL steady 4 MB; helpers about 13 MB each, no restarts. Reconnect (Meshtastic left connected): RAK session ended 22:16:26, new 22:16:52; Heltec ended 22:16:54, new 22:17:29; new helper process per reconnect; both Meshtastic sessions kept their ids and logged every minute (A/B 20 of 20) | consistent database snapshot (SQLite backup API, read only) + process samples every 15 s | RX-only on, Community uploads off; the app sent nothing (`test_tx` empty). The Meshtastic firmware still relays: COM8 logged a packet at -1 dBm relayed by COM4 (relay byte 0x74). The same packet reached the two USB radios up to 1.8 s apart. Monitor showed packets from all four radios (owner). **Not checked:** displayed counts against the database, and retrospective against live graphs. Traffic: only 4 decoded MeshCore packets per radio (rest encrypted channel traffic); Meshtastic about 4 per minute, so no load conclusion |
| Dual page per protocol pair + Stop: 0.1.136 (`d302ac8`) | 2026-12-02 | as 2026-12-01 | same four radios | USB x2 + BLE x2 / Windows 11 | **fail: crash** while radios connected (`ClassCastException: RadioStatus cannot be cast to AbState` in `stoppableRunning`, the new top-bar Stop) | `~/.meshsurvey/crash.log` 2026-12-02T16:43:00Z | unkeyed `collectAsState` calls in two loops; the radio list grew while connecting and Compose's slots shifted. Fixed in 0.1.138 (`b59ea95`): one loop, one `key(radio)` group per radio. Attempt 1 of 3 |
| **Dual page per protocol pair + Stop: 0.1.138 (`b59ea95`)** | 2026-12-02 | as 2026-12-01 | T-Beam COM4 + Heltec COM8 (Meshtastic), RAK "SVA4" + Heltec "SVA2" (MeshCore) | USB x2 + BLE x2 / Windows 11 | **pass (owner's report)**: no crash; two sections (Meshtastic, MeshCore) each counting; a pair's Stop froze that pair while the other kept counting; SVA2 disconnected and reconnected without restarting the Meshtastic run; top-bar Stop pressed on Monitor stopped both runs ("Stopped at …" on Dual) | owner's report; screen capture 09:01 (top-bar "■ Stop" first in the status chip row on Monitor, one run live, all four radios Logging) | once, the top-bar Stop was not shown on Monitor with one run live; not reproduced on a deliberate retry. Section screenshots not taken. Bluetooth errors on the SVA2 disconnect were expected. RX-only was found off ("TX allowed · exp") during the test; no test ran then |
| A/B transmit test, Meshtastic, owner-requested: run 1 | 2026-12-02 09:08 | 2.7.26.54e0d8d | A: T-Beam COM4 `!33601b74` → B: Heltec COM8 `!b03bce2c`, side by side | USB x2 / Windows 11, 0.1.138 | **inconclusive**: 2 pings written (09:08:19, 09:09:19), no ACK, B logged neither (not even as an ordinary packet); session ended 09:09:47 "radio connection lost" | consistent database snapshot (read only) | COM4 sent its last frame at 09:08:07 (12 s before the first ping); the app flagged the link silent after 45 s; Windows then logged the T-Beam `USB\VID_303A&PID_1001\64E833601B74` "surprise removed … missing on the bus" at 09:09:47 (Kernel-PnP/Device Management, event 1010); it re-enumerated and the app reconnected by itself at 09:09:57. Radio hang/reset or a USB power/cable glitch, not an app defect. App weakness: ping 2 was written and marked SENT while the link was already flagged silent |
| **A/B transmit test, Meshtastic, owner-requested: run 2** | 2026-12-02 09:14–09:19 | 2.7.26.54e0d8d | same; ACK requested, fixed 60 s × 5 min, MEDIUM_FAST 913.125 MHz, code participation | USB x2 / Windows 11, 0.1.138 | **pass: 5 of 5 delivered** (destination ACK 4–18 s after send); B logged 5 of 5 test receptions, SNR 10.0–10.75; each also logged once as an ordinary packet; session ended 09:19:04 "duration reached" | read-only watcher on the live database | RSSI recorded for ping 1 only (−2 dBm), null for 2–5 (SNR present): the radio reported 0 dBm, which protobuf omits, and the decoder read the omission as unknown (24 of 7,971 observations, all with SNR 5.5–11 dB). Fixed in the next build (absent RSSI with SNR present = 0 dBm, as already done for SNR). Owner asked to turn RX-only back on and stop B's session afterwards; not confirmed in this record |
| **Android basics, Meshtastic over Bluetooth (0.1.138)** | 2026-12-02 10:15–10:32 | not read | Meshtastic node "SVA1" `!a4c62e61`, MEDIUM_FAST; phone Samsung Galaxy S20 FE 5G (SM-G781U), **Android 13** (SDK 33) | BLE / Android 13 | **pass (basic)**: connected and logging (config 127 items); foreground service `SurveyService` running, notification "MeshSurvey is logging receptions / Passive logging continues with the screen locked. Disconnect in the app to stop."; screen off and locked 10:18:42 → ~10:31: same process, still foreground, logged 333 → 385 with receptions listed throughout | adb `dumpsys`, screencaps, logcat | **phone was charging over USB (adb)**, so Doze/app standby were not exercised: repeat on battery. Permissions were all already granted (Nearby Devices, Location, Notifications), so the 308c334 denied-permission checks were **not run**; Dual not available with one radio; top-bar Stop placement: see the row below. Android 14/15 foreground-service rules need a newer phone. MeshCore over Bluetooth on Android: n.a. (MM-01). RX-only was off on the phone ("TX on · exp"); no test ran |
| **IND-01: second launch while the first records (0.1.138)** | 2026-12-02 10:35 | - | PC with four radios logging | Windows 11 | **pass**: second `MeshSurvey.exe` refused ("MeshSurvey is already running" dialog seen by the owner; `launch.log` "launch refused"), exited; first copy unaffected (same process, four radios Logging, no crash entry) | `~/.meshsurvey/launch.log` 18:35:00Z; screen capture | 3 Bluetooth helper processes for 2 MeshCore radios is correct: the first (08:50:54) is the keep-awake helper (`DesktopPlatform.onSurveyActive`), the other two are the radios' links |
| **PC → Android A/B test, Meshtastic (owner-requested)** | 2026-12-02 10:46–10:51 | Meshtastic 2.7.26 (A); SVA1 not read | A: T-Beam COM4 `!33601b74` on the PC (0.1.138) → B: "SVA1" `!a4c62e61` on the S20 FE (0.1.138, Android 13); ACK requested, 60 s × 5 min, MEDIUM_FAST, code participation | USB (A) / Windows 11 → BLE (B) / Android 13 | **pass (4 of 5)**: ping 1 **REJECTED `PKI_UNKNOWN_PUBKEY`** after 17 s (first DM between these two nodes; the error was named, not a silent loss); pings 2–5 **DELIVERED** (ACK 6–19 s); the phone's Device B **recorded 4**, with "ignored: 0 outside a session, 0 with another code", RSSI −33 / −53 dBm, SNR 10.8–11.0, hops 0 | PC database (read only, live watcher); phone screencaps | first hardware use of the Android Device B (receive tests) role. The phone recorded RSSI, unlike the PC Heltec in the morning run. The phone's "Answer direct messages" was on at first (owner unticked it during the run); whether it sent a reply to ping 2 was not checked |
| **Top-bar Stop on a narrow screen (Android, 0.1.138)** | 2026-12-02 10:44 | - | S20 FE, 1080×2400 | Android 13 | **pass**: shown as the **first chip** of the top bar's status chip row ("■ Stop", red); "TX on · exp" wraps onto a second row; shown while "Answer direct messages" was on (something stoppable), hidden again after it was turned off | phone screencaps 10:44, 10:51 | not pressed on the phone |
| **Two-phone listen-only wardrive, Meshtastic (owner, 0.1.138)** | 2026-12-02 (times not recorded here) | not read | Samsung Galaxy S20 FE (Android 13), **screen locked**; OnePlus phone (model and Android version not recorded), **screen on, charging**; one Meshtastic node over Bluetooth per phone; preset of each phone not recorded | BLE / Android | **not confirmed**: about 10–20 miles, listen only; the owner uploaded both sessions. Community server returned data for the area; today's two uploads not individually confirmed. Public aggregate (read-only, one query each by this session and a web Claude session, ~16:20): ok, not truncated, ~414 squares, ~1,166 receptions (approximate, read by a page reader), Meshtastic only, MEDIUM_FAST and LONG_FAST, max 4 "contributors" in a square (sessions, not people: COM-12). The aggregate has no upload times and no per-session breakdown, so no square can be attributed to today's drives; if both phones ran one preset, the other preset's squares are from earlier uploads. 66 squares show 0 receptions with pending-review entries (Worker counting unverified: open D1 question). The busiest square looks like a long stationary spot (base or home), not drive data: privacy-zone question put to the owner; coordinates deliberately not recorded in this public repo. To confirm: each session's upload receipt (accepted parts) and each phone's session details (duration, observations, nodes heard); an S20 FE session screenshot would also show whether the locked phone on battery logged without gaps (Doze) |

### 2026-12-01 USB smoke test (installed MeshSurvey 0.1.122)

Installed build: MeshSurvey **0.1.122** (MSI, Windows 11 Home), run as `MeshSurvey.exe --bench --ports COM4,COM8 --allow-tx`
(own temporary database; `--allow-config` off). Exit code 0, 467 s, no failures. Run 2 swapped the roles
(`--ports COM8,COM4 --allow-tx`, the bench sends from the first port listed): exit code 0, 460 s, no failures.

| | Radio A: COM4 | Radio B: COM8 |
|---|---|---|
| Node | `!33601b74` "QuickBeam" | `!b03bce2c` "Meshtastic ce2c" |
| Hardware / USB | LilyGO T-Beam S3 Core, ESP32-S3 native USB (`303A:1001`) | Heltec V3, CP2102 bridge (`10C4:EA60`) |
| Firmware | 2.7.26.54e0d8d | 2.7.26.54e0d8d |
| Region / preset | US / MEDIUM_FAST (use_preset) | US / MEDIUM_FAST (use_preset) |
| Frequency | 913.125 MHz, slot 44 of 104 (0-based; djb2("MediumFast") % 104; default primary channel, channel_num 0, no override). Corrected 2026-12-01: first recorded as 903.125 MHz / slot 5 by a wrong calculation in a scratch script; MeshSurvey itself records 913.125 | same |
| Channel | primary, unnamed, default key | same |
| TX | enabled, tx_power 30, hop_limit 3 | enabled, tx_power 30, hop_limit 4 |

Settings were read before the run with a read-only `want_config` (config-only nonce) on each port; the bench's own B1 matched.

**Observation (not acted on): Meshtastic radios often wait for the MeshCore probe's fallback.** The Heltec V3 (COM8) logged
"no MeshCore reply; requesting Meshtastic configuration" at 3 s in **both** runs, i.e. it got the Meshtastic request only after the
probe's 2.5 s fallback. The T-Beam S3 (COM4) was identified at 0 s in run 1 ("Meshtastic radio; requesting configuration") but
also took the 3 s fallback in run 2, so this is not specific to the Heltec. A separate read-only config read on COM8 the same
evening caught a fresh boot in its log at port open (`rst:0x1 (POWERON)`, boot count 1); whether opening the CP2102 port reboots
it was not established. Time to READY: COM8 5 s in both runs; COM4 7 s (run 1) and 12 s (run 2; larger config, 245 items).
This matters for MM-02: a longer MeshCore probe window would delay these radios unless Meshtastic output can end the probe
early. The probe code was not changed.

**Gate:** HV-01…08, HV-10…16, HV-19, HV-19c, HV-20, HV-30…37 (incl. 36b, 36c), HV-39…44 (incl. 40b, 40c) must pass on at least one ESP32 and one
nRF52 radio, on Windows and on Android, before Advanced or community features begin.
