# App screenshots (rendered, simulated data)

These are the images on the project's front page. They come from the `screens` job in GitHub Actions, which renders the real
UI off-screen with the built-in simulated radio (`--render-screens`). Nodes, positions and readings are made up; the map
background is blank because the renderer has no tile access. Taken from the main-branch run of 2026-12-12 (commit `418e9d4`).

| File | Rendered as | Screen |
|---|---|---|
| `windows-map-and-live.png` | `desktop-split-dark.png` | Windows, Map + live (map and receptions list side by side) |
| `android-map.png` | `phone-map-dark.png` | Android, Map |
| `android-live.png` | `phone-monitor-dark.png` | Android, Live |
| `android-compare-radios.png` | `phone-dual-dark.png` | Android, Tools → Compare radios |
| `android-radios.png` | `phone-setup-dark.png` | Android, Radios (setup) |
| `windows-prediction-check.png` | `desktop-map-prediction-light.png` | Windows, Map → Prediction |
| `windows-compare-radios.png` | `desktop-dual-dark.png` | Windows, Dual |

To refresh them, download the `ui-screens` artifact from a newer green run (or run
`./gradlew :desktopApp:run --args="--render-screens <folder>"`) and copy the files above over these, under the names in the
first column.
