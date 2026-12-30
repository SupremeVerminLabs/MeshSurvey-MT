> **Rolled back on Dec 30, 2026.** Vermin preferred the look of build 859 ("890 made the map too busy, 859 was a much better look"), so the phone, landscape and Windows layouts and the Standard and Bright sun themes from PR #102 were taken out again. Ranger is the default once more. The code stays in git history (commit fb504df). AstraUi.kt and its icons stay because the WisBlock node builder draws with them.

# Astra's MeshSurvey-MT interface (Dec 26, 2026)

Astra's UI pack (50 phone frames, 6 landscape, 8 Windows, 6 component sheets, 72 icons, tokens) built into the app. The pack is
a static proposal with fictional data; everything here shows real data only. Where a frame shows something the app doesn't record
or can't do, the nearest honest version is built and noted below.

## What changed
- **Themes:** Standard (olive panels, pale lime actions) and Bright sun (ivory ground, white panels, dark text, heavier type),
  from `tokens-meshsurvey.json`, in `ui/.../AstraUi.kt` (`AxStandard`, `AxSun`). They are Field themes with flat rounded panels.
  Every install opens once in Standard (meta `theme.astra`); any theme can be picked again in Settings.
- **Phone shell:** the 40 dp status strip (receivers logging or which one has a gap, GPS accuracy, RX ONLY / TX REVIEW / STOP NOW;
  SAVED RUN · minute · LOCAL while reviewing), the page header, a recording-gap notice on every page (frame 07) and six tabs
  (Home, Map, Comms, Radios, Tools, History, as in the pack). Sub-pages show their title in the shell header.
- **Landscape (L01):** one header row, the map beside live packets, destinations in the ⋯ menu.
- **Windows:** grouped sidebar (Field, Review, Plan, Library), context header, Map + live packets (W01).
- **Screens:** Home 01, Radios and setup 02–09, Map 10–18, Live packets 19–21, Comms 22–23, Tools 24, Compare 25–27,
  History and replay 31–37, Fleet health 38. Files: `Astra*.kt`, `review/AstraReview.kt`.
- **Signal colours:** the pack's five colours on the app's existing band edges (SNR −12 / −7 / 0 / +5 dB), so older maps,
  exports and the community layer keep their meaning (`SignalPalette.SURVEY`; Colour-safe still wins when chosen).

## Not built yet
Frames 28–30 (link test review / running / results), 39–44 (Project Desk, Passport, two-way link, node builder, slot conflict,
skyline), 45–50 (privacy, zones, contribution preview, receipt, export, simulator) and Windows W02–W08 keep their current layouts
in the new colours. No code here writes to a radio; receive only works as before.

## Test build
Pushes to `astra-*` branches publish a pre-release `test-<branch>` with an APK that installs beside the stable app as
"MeshSurvey Redesign test" (application id `meshsurvey.lite.redesign`, its own data, public test key). It never replaces
`alpha`, is never marked latest, and the in-app updater doesn't read it.
