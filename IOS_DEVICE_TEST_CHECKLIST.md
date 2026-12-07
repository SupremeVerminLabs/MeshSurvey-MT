# Physical iPhone validation

Run this checklist after macOS CI produces a successful device artifact and the IPA has been personally signed. Use existing radio configurations and ordinary traffic already present. Record results separately for Meshtastic and MeshCore.

## Record the setup

- [ ] Save the GitHub Actions run link, commit SHA, IPA SHA-256, signing tool/version, iPhone model, iOS version, and each radio's model and firmware.
- [ ] Confirm the installed app is named MeshSurvey and opens to Setup. Open Map, Monitor, History, and Settings. The app should show Passive or Logging where applicable.

## Bluetooth and reconnection

- [ ] Open Connect radio with Bluetooth off. Verify the explanation is legible and the app remains usable.
- [ ] Enable Bluetooth and search. On a fresh permission state, deny Bluetooth first and confirm the app explains how to restore access. In iOS Settings, grant access, go back, and search again.
- [ ] Connect to a Meshtastic radio advertising BLE. If iOS asks for a PIN, use the one already displayed or documented for that radio. Confirm Setup changes from Connecting to Logging.
- [ ] Repeat with a MeshCore companion radio. Check the protocol label, available radio identity, and battery or radio status where supported.
- [ ] Connect both radios if available. Switch between them in Setup or Monitor and check that each keeps its own identity and session.
- [ ] Temporarily move the iPhone out of Bluetooth range, then return. Check that the affected session ends, a reconnect is indicated, and a new session starts on recovery. Check that the other radio is unaffected if it stayed in range.
- [ ] Lock the screen or switch apps. Return to MeshSurvey and confirm foreground reconnection starts a new session and the gap remains visible in the recorded history.

## Location, passive receptions and history

- [ ] Deny location while connecting or selecting iPhone location. Check that permission status appears and that ambient receptions can still log with missing coordinates.
- [ ] Allow While Using the App, with Precise Location off. Verify approximate-location status when a fix arrives. Enable Precise Location and verify the displayed accuracy and position after a fresh fix.
- [ ] With each radio in Logging state, wait for ordinary ambient traffic. Check that Monitor updates, RSSI and SNR appear when provided, and Protocol/radio attribution matches the connected radio.
- [ ] On Map, inspect coverage cells or points, switch the RSSI/SNR metric, pan, zoom, and open a cell. Confirm the positionless receptions remain visible in Monitor/history even if they have no map point.
- [ ] Disconnect, quit and reopen. Confirm session and observation counts persist. Compare timestamps and per-radio IDs against the earlier observations.
- [ ] Optional recovery check. With a disposable survey, end the process while it is logging and reopen. Confirm that the previous session is marked interrupted and remains in history.

## Exports and layout

- [ ] In Settings → Data → Export, save Observations (CSV) and Map data (GeoJSON) to Files via the share sheet. Confirm meaningful names, non-empty contents, and that the expected rows and coordinates are present.
- [ ] Cancel a share sheet and reopen Export. Confirm that the app reports the cancellation and remains usable.
- [ ] Repeat navigation and map gestures in portrait and landscape. Check controls near the safe areas, keyboard dismissal when editing the tile URL, and scrolling through settings.
- [ ] Check light/dark appearance and larger text. Check at least Setup, connection/permission messages, Map controls and the export selector with VoiceOver or Accessibility Inspector if available.

Record the exact screen, expected behavior, actual behavior, and reproduction steps for each failure. Share only redacted screenshots or exports if they contain sensitive coordinates or node identifiers.
