# MeshSurvey-MT GUI and platform review

Revision 277a5ce49bc5f3e14152cec3561a724dab290b58. See [technical findings](CODEX_REVIEW.md) for platform, severity, reproduction conditions and regression targets. The Android and Windows applications share Compose screens and use separate implementations for files, native radio discovery, position, system bars and background behavior.

## Screen and control traces

| Screen | Checked interaction and result | Follow-up |
|---|---|---|
| Setup | Connection dialog resolves one link per option, then selects the new receiver. Position lists local sources and radio GPS. The fixed-position Settings prompt appears on Android even though Android has no manual provider. | GUI-03, RAD-04 to RAD-06 |
| Map | Pan, pinch, scroll and tapping are implemented. Toggles affect layers. Filters feed a database query with a 50,000-observation cap. Receiver changes, Test outcomes, reset, and the cell drill-down have inconsistent data flows. | GUI-01, GUI-02, GUI-05, GUI-08, PERF-02 |
| Prediction import and compare | JSON is read through platform file operations, normalized to bands, assigned a target and compared against positioned receptions and radio-ready tracks. Malformed rings can change footprint. A heard packet without RSSI can become a displayed miss. | GUI-04, GUI-10, MET-03, MET-10 |
| Monitor | Engine flows drive connection/header metrics and rows. The compact table uses horizontal scrolling and bounded event/packet displays. Check accessibility of the column labels and whether vertically split space remains usable in landscape. Verify receiver attribution across reconnect. | RAD-02, RAD-03, MET-11 |
| Tests and Results | Role, peer registration, single and scheduled send, reference, presets and results have real callbacks. Result cards and detailed Compare do not share adequate positive and negative evidence rules. Stop session can leave automatic replies armed. | RF-02 to RF-05, MET-01, GUI-02 |
| Dual | The tab appears with at least two ready radios and remains visible when selected. The scroll container, setup checklist, score, PNG and CSV paths exist. Compatibility warnings do not prevent all misleading comparisons. | MET-02, MET-09 |
| History | Day grouping and replay slider are wired, and replay sets an absolute window. Relative Time and Reset filters are misleading within that window. Opening or refreshing history scans old logs. | GUI-06, GUI-08, MET-07, PERF-01 |
| Lab | Each expanded analysis button dispatches actual computation. The antenna picker retains selection across receiver changes. Data and metric eligibility are more consequential than adding more sections. | GUI-07, MET-04 to MET-09 |
| Settings and connection | Folds cover appearance, radio, positioning, profiles, RX-only, logging, map tiles, community and data. Android BLE permission handling affects the whole connection list. Copy/save paths can falsely report success. | GUI-03, GUI-04, GUI-10, RAD-05 |
| Radio settings and preset review | Settings editor presents a review and a saved-copy restore action. Temporary preset and normal configuration changes remain distinct paths. Repository hardware notes record that one B6 restore failed to confirm. Rerun the current release candidate with authorized hardware before claiming restore reliability. | VER-01, REL-03, RF review |
| Community preview, preferences and receipts | Preview reads live settings. Resume uses persisted parts. Zone editor and parent hold separate settings snapshots. Receipts depend on surviving session rows. | COM-01 to COM-10 |
| Data import/export and session deletion | Shared Settings enumerates CSV, tests CSV, GeoJSON and JSON bundle for both platforms. Native errors, semantics of “full bundle”, and deleting while logging are material defects. | GUI-04, GUI-10, DAT-02 to DAT-08 |

Sources [navigation](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/App.kt#L238) · [Monitor](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/MonitorScreen.kt#L121) · [Settings](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/SettingsDialog.kt#L63) · [Radio settings](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/RadioSettingsUi.kt#L126) · [screens fixture](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/desktopApp/src/main/kotlin/meshsurvey/desktop/Screens.kt#L75).

## Theme, layout and interaction

- The Material light and dark schemes have separate surface and font colors. Status chips use intentionally shared background colors with white foregrounds. Numeric SNR and RSSI color rendering uses a separate legend and readability helper. Gray disabled connection text and small map captions warrant a rendered check against their actual composited surface. Fixed colors alone do not establish a contrast defect. [Theme.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/Theme.kt#L41)
- The compact breakpoint, wrapping groups and single-line tab labels address some earlier wrapping problems. Seven tabs still compete for width and dialogs have fixed or capped dimensions. Treat short landscape windows with the keyboard open, font scaling and 125–200% Windows scaling as validation cases. Give STOP, Settings and receiver selectors names, minimum bounds and focus behavior. [App.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/App.kt#L260)
- Map draw uses a light basemap plus alpha overlays and labels. Verify readability with light and dark themes against raster maps and at wide zoom. Scrolling inside a dialog, accessibility for canvas hit targets, rotated sheet/IME interaction, and actual TalkBack and keyboard focus require native interactive runs. [MapView.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/ui/src/commonMain/kotlin/meshsurvey/ui/MapView.kt#L120)
- Native Android edge-to-edge and rotation handling are implemented. Screen-off logging requires the foreground service to start successfully. Desktop minimization follows its own window-state callback. Background timing is an operational check and should be covered separately from static layout renders. [MainActivity.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/androidApp/src/main/kotlin/meshsurvey/android/MainActivity.kt#L98) · [desktop Main.kt](https://github.com/SupremeVerminLabs/MeshSurvey-MT/blob/277a5ce/desktopApp/src/main/kotlin/meshsurvey/desktop/Main.kt#L72)

## Platform parity acceptance matrix

| Target | Minimum coverage |
|---|---|
| Android | API 26 or 29 plus API 34 or 35. Connect with Bluetooth permission denied while USB/TCP remain available. Rotate before and during a document picker, open keyboard in landscape, run TalkBack and large font, exercise text and PNG operations with success/cancel/error, grant and deny precise location, verify foreground status and return-to-app behavior. |
| Windows | Narrow and normal window with 100%, 125% and 200% display scaling. Run keyboard-only through receiver selection, Settings and STOP. Exercise picker I/O failure and recovery, BLE PIN flow and a disposable upgrade. |
| Shared | Open each of seven tabs in both themes with empty, logging, disconnected and simulated states. Switch receiver/store on Map and Lab, inspect replay with filters and layers, and compare imported B evidence in Results, Map and export. |

## Rendered evidence

These PNGs came from the audited revision's existing headless Compose desktop fixture on Linux, using simulated data and a local TrueType font profile. Phone-sized PNGs exercise the shared Compose layout. Native Android and Windows rendering, real basemap contrast, keyboard and screen-reader interaction remain to be checked. The first local pass omitted many labels under the environment font configuration. The same source rendered readable labels with the isolated font profile. VER-04 tracks the generation check gap.

| View | PNGs |
|---|---|
| Map and prediction | [Phone map, dark](screens-readable/phone-map-dark.png) · [Phone prediction, dark](screens-readable/phone-map-prediction-dark.png) · [Desktop map, dark](screens-readable/desktop-map-dark.png) · [Desktop prediction, light](screens-readable/desktop-map-prediction-light.png) |
| Setup, Test and Lab | [Setup](screens-readable/phone-setup-dark.png) · [Test](screens-readable/phone-test-dark.png) · [Lab](screens-readable/phone-lab-dark.png) |
| Monitor | [Phone dark](screens-readable/phone-monitor-dark.png) · [Phone light](screens-readable/phone-monitor-light.png) · [Desktop dark](screens-readable/desktop-monitor-dark.png) · [Narrow desktop dark](screens-readable/narrow-monitor-dark.png) |
| History | [Phone dark](screens-readable/phone-history-dark.png) · [Desktop light](screens-readable/desktop-history-light.png) |
| Settings | [Overview](screens-readable/phone-settings-dark.png) · [Radio settings dark](screens-readable/phone-radio-settings-dark.png) · [Radio settings light](screens-readable/phone-radio-settings-light.png) |
| Dual | [Phone dark](screens-readable/phone-dual-dark.png) · [Phone light](screens-readable/phone-dual-light.png) · [Landscape dark](screens-readable/phone-dual-landscape-dark.png) · [Desktop dark](screens-readable/desktop-dual-dark.png) · [Exported chart](screens-readable/export-dual-run.png) |

The phone map shows several labels crowded over nearby node markers. The filter strip extends beyond the viewport, with the partial Nodes chip the only visible indication of more controls in that fixture. The phone radio-settings fold places the next section partly outside the scroll viewport while Done stays visible. Monitor's primary rows are readable in both sampled themes. These observations apply to the shown fixture states. [Phone map](screens-readable/phone-map-dark.png) · [Radio settings](screens-readable/phone-radio-settings-dark.png) · [Monitor dark](screens-readable/phone-monitor-dark.png) · [Monitor light](screens-readable/phone-monitor-light.png).

![Locally rendered desktop prediction view in light mode](screens-readable/desktop-map-prediction-light.png)

Light Dual receiver labels measured 2.25:1 for blue and 2.73:1 for pink against the actual rendered card fill. The short landscape frame shows the two antenna panels above the fold, with the score below in the scroll container. GUI-12 tracks the contrast defect. [Light Dual](screens-readable/phone-dual-light.png) · [Landscape Dual](screens-readable/phone-dual-landscape-dark.png) · [Contrast measurements](recovered/dual-contrast.txt).
