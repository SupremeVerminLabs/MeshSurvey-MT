# Screenshots from real hardware

Captured by the maintainer on **2026-12-01** from the Windows app with two real radios connected (a LilyGO T-Echo "SVA1" and a
T-Beam S3 Core "Beam", both Bluetooth, Meshtastic 2.7.26). Build number not recorded; these predate the community-default change
(the Settings list still shows the community server as a "custom server"). They are live-use evidence of the screens, **not** a
hardware validation result: the checks in [HARDWARE_VALIDATION.md](../HARDWARE_VALIDATION.md) still need their own recorded runs.
Node IDs and names shown are those other nodes broadcast on the public mesh.

| File | Screen | What it shows |
|---|---|---|
| `map-cell-detail.png` | Map → cell detail | Per-cell stats and the receptions inside one cell (hops, relay byte, position-accuracy warning). The map background and the cell coordinates are blurred to hide the survey location |
| `map-prediction-overlay.png` | Map → Prediction | Predicted-coverage overlay for one chosen transmitter (bands, legend text) over the survey map, with Passive/Send ping/Hybrid mode switch. The recorded GPS track and current-position marker are blurred; the map is shown at regional scale |
| `monitor-live-receptions.png` | Monitor | Live receptions table: time, preset, sender, packet type, RSSI, SNR (colour scale), hops, relay byte |
| `dual-run-cards.png` | Dual | Two-radio run: per-radio scores, "heard alone / missed", the side-by-side confirmation button, and a verdict withheld ("Too early to call") |
| `dual-run-left-out.png` | Dual | Packets left out because the radios were on different settings; link-gap statement |
| `dual-fair-comparison-setup.png` | Dual | "Setup for a fair comparison" checklist (preset mismatch MEDIUM_FAST vs LONG_FAST, unknown frequency slot, both on Bluetooth) |
| `dual-chart-export.png` | Dual → Chart (PNG) | The exported chart for the same run (score and per-packet RSSI plots, empty because nothing was heard by both) |
| `test-whats-around-me.png` | Test | Test goals; Device B selection |
| `test-timed-session-link-test.png` | Test | Timed session controls and a link-test result with "Not enough data" and a lower-bound delivery rate |
| `test-more-options.png` | Test → More options | Test preset, remote admin, and compare-with-Device-B-log |
| `lab-overview.png` | Lab | Experimental analyses and the Mesh doctor result |
| `settings-list.png` | Settings | Section list including Transmissions (RX-only), Background logging and Community |
| `settings-community-privacy-zones.png` | Settings → Community | Auto-upload switch (off), privacy zone editor, optional detail switches (all off) |
