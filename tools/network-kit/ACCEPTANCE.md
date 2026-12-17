# Verification matrix for the implementing agent

Update the two platform columns independently. Record the build ID, environment and evidence paths in the last column. PASS requires observed behavior in the integrated app. Static reference images and standalone JVM checks establish the target only.

| ID | Exercise and verify | Android | Windows | Evidence |
| --- | --- | --- | --- | --- |
| 01 | Open Tools → Repeater web. My radio retains the hop map, evidence, list and existing controls. Network is reachable in the same app. | UNVERIFIED | UNVERIFIED | |
| 02 | Explicit simulated mode shows 150 nodes and 495 directed links on Web and Galaxy. Switching to real mode with no input shows an empty state. | UNVERIFIED | UNVERIFIED | |
| 03 | Web has a settled irregular network with cross-links, colored curved lines, selected arrows, role sizes, label culling and a readable legend. Pan, zoom and fit all move the graph and its hit targets together. | UNVERIFIED | UNVERIFIED | |
| 04 | Galaxy rotates through actual depth. Drag in both axes. Observe occlusion and size changes, orbit, pause, resume and fit. Colors default to eight communities. A manual color choice persists across views. | UNVERIFIED | UNVERIFIED | |
| 05 | Terrain shows 115 nodes, 329 links and 35 unplaced sources. Check stems, relief, elevated curves and alignment at 2×. Remove cached relief and verify the fallback. | UNVERIFIED | UNVERIFIED | |
| 06 | Find Redwood, choose it, switch through all views, then filter. Search a missing-fix node from Terrain and verify the explained switch to Web. A duplicate label must not merge node IDs. | UNVERIFIED | UNVERIFIED | |
| 07 | Pine Ridge shows 36 peers, 22 inbound, 14 outbound, 86% battery and 6s age. Isolate to 37 nodes and 36 links, then restore. Repeat with a different node. | UNVERIFIED | UNVERIFIED | |
| 08 | Click the North Fork → Pine Ridge curve and the matching list entry. Both show dual evidence, 214 packets, +6.5 dB and −94 dBm. Trace-only links have no invented SNR, RSSI or counts. | UNVERIFIED | UNVERIFIED | |
| 09 | Change color through Role, Battery, Last heard and Community. Change size through Peer count, Packets heard, Battery and Uniform. Verify marks and keys actually update. | UNVERIFIED | UNVERIFIED | |
| 10 | Change line color through Evidence, SNR, RSSI and Age. Check neutral missing readings, logarithmic widths, dim stale links, flow direction and paused animation. | UNVERIFIED | UNVERIFIED | |
| 11 | In 24 h Web, Neighbor yields 354 links, Traceroute 271, Both 130. With All, 1 h yields 403, 15 min 83 and 5 min 34. Reset restores 495. Check all 96 fixture combinations against reference/filters.tsv. | UNVERIFIED | UNVERIFIED | |
| 12 | Change filters, export, open saved PNG and check graph, metric key, time, selection and simulation label. Cancel a save. Repeat offline. | UNVERIFIED | UNVERIFIED | |
| 13 | Record a passive observation through the real store or its test driver. Add a second receiver and reverse link. Confirm updates and expiry without reopening. Unknown relays and conflicting prefixes never produce confirmed hops. Record zero TX calls. | UNVERIFIED | UNVERIFIED | |
| 14 | Run the six deterministic screen comparisons. Review the selector, display panel, sheet, inspector, labels, fonts, palette and spacing side by side. Test the narrow layout with larger text. | UNVERIFIED | UNVERIFIED | |
| 15 | Record 30 seconds of Galaxy with 150 nodes. Report measured frame times, device and dropped frames. Check reduced motion and backgrounding. Preserve all controls if glow is lowered. | UNVERIFIED | UNVERIFIED | |
| 16 | Build the integrated targets. Confirm the production route uses the same graph code that tests exercise. Re-run against a second topology with different IDs and counts to expose hardcoded answers. | UNVERIFIED | UNVERIFIED | |

## Evidence rules

- Keep the raw captures. Name them web-phone.png, galaxy-phone.png, terrain-phone.png, web-windows.png, galaxy-windows.png and terrain-windows.png. Supply actual test output, current commit and links to changed files.
- Do not replace live input with fixture data, ship the standalone test declarations, swap in a picture, hide an unimplemented option or weaken an assertion. Do not rely on a passing build to claim visual or functional parity.
- If the reference conflicts with the integrity of live observations, preserve the actual evidence and describe the difference. A guessed path must never appear as a measured one.
