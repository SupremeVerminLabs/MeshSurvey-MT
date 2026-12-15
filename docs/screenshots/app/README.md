# App screenshots (rendered, simulated data)

These are the images on the project's front page. They come from the `screens` job in GitHub Actions, which renders the real
UI off-screen with the built-in simulated radio (`--render-screens`). Nodes, positions and readings are made up; the map
background is blank because the renderer has no tile access. Taken from the main-branch run of 2026-12-15 (commit `b6dfc5b`, CI #414), in the Field Edition look.

| File | Rendered as | Screen |
|---|---|---|
| `windows-map-and-live.png` | `fe-desktop-split-ranger.png` | Windows, Map + live (map and receptions list side by side) |
| `android-map.png` | `fe-phone-map-ranger.png` | Android, Map |
| `android-chat.png` | `fe-phone-chat-open-ranger.png` | Android, Chat conversation (demo messages) |
| `android-compare-radios.png` | `fe-phone-compare-demo-ranger.png` | Android, Tools → Compare radios (demo) |
| `android-radios.png` | `fe-phone-radios-ranger.png` | Android, Radios (setup) |
| `windows-prediction-check.png` | `fe-desktop-predcheck-coyote.png` | Windows, Map → Prediction check |
| `windows-compare-radios.png` | `fe-desktop-compare-demo-ranger.png` | Windows, Compare radios (demo) |

To refresh them, download the `ui-screens` artifact from a newer green run (or run
`./gradlew :desktopApp:run --args="--render-screens <folder>"`) and copy the files above over these, under the names in the
first column.
