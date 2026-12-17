# MeshSurvey native network view · implementation request

Implement this in the current MeshSurvey Android and Windows app. Work from the current branch, inspect its actual API and preserve unrelated changes. Keep the existing radio-centered hop map and link list accessible. Add **Network** beside **My radio** on the existing topology destination. Do not create a second disconnected tools page.

**Completion requires visual and behavioral parity with the supplied interactive HTML.** The Kotlin in this kit is a working renderer and graph model. You still own the surrounding app UI, live data, lifecycle, map projection, PNG saving, platform builds and in-app verification. Finish those pieces before reporting completion. A screenshot, demo-only screen, simplified graph, circular arrangement, static 3D-looking drawing, WebView, browser launch or HTML bundled into production does not satisfy this request.

## First steps

1. Read this file and IMPLEMENTATION.md. Open reference/MeshSurvey-Network.html and exercise its controls. Compare all six reference/frames PNGs. The movie is a motion reference. For conflicts use the HTML for the UI and this document for evidence integrity and native integration.
2. Inspect TopologyScreen, Tab.TOPOLOGY, Topology.build, ObsFilter, the app’s chart export code and terrain cache on the current branch. Resolve package or signature changes there. Do not pin the project to an old checkout or replace a newer screen wholesale.
3. Start with src/Network.kt, src/NetworkCanvas.kt and integration/TopologyBridge.kt in the shared Compose UI source set. Port the surrounding controls using app components styled to match the reference. Run tests against the copies actually invoked from the app. Keep test fixtures and the standalone type declarations out of production.
4. Track each row of ACCEPTANCE.md with affected paths, test names and evidence. If a task fails, fix and retest. Report unverified items explicitly. A passing renderer test alone cannot close an app-level requirement.

## Deliver back to me

- Commit or diff, exact build variant and commit ID. Identify the route from Tools into Network and back to My radio.
- Android and Windows build results, tests executed and original logs. Give exact commands and exit status. Distinguish an emulator, desktop host and physical device.
- Six app captures in the supplied filenames, plus a short continuous recording on each platform showing search, mode changes, orbit and pause, isolation, a changed filter, link details and opening a real saved PNG. Keep the same selection when it has a fix. Include a second recording or test where injected observations change the graph without reopening it.
- Return the completed acceptance table with PASS, FAIL or UNVERIFIED per platform. State which values are unavailable from real data. Never fabricate metrics, hide required controls or auto-switch a quiet network to demo.
- Keep the original fixtures, hashes, thresholds and baseline tests unchanged. Add regression cases separately. Do not use captures from this kit as app evidence. If you cannot run a platform, return the verified portions and the exact blocker. Do not characterize that platform as done.
