# On-device coverage prediction (option 3): plan

Status: **planned, not started.** Decided 2026-12-09: Site Planner import stays the main route (button added); an on-device
prediction is wanted as an option, tested first on the CA Bay Area, then all of California.

## Facts checked
* Site Planner (site.meshtastic.org) has no server API; it runs in the browser, ITM / Longley-Rice, NASA SRTM terrain
  (docs say about 90 m accuracy). The repo (meshtastic/meshtastic-site-planner) is a static site with golden-parity, terrain and engine tests.
* SRTM tile files (USGS): about 25 MB per 1°×1° tile at 1 arc-second (US data is 1 arc-second), about 3 MB at 3 arc-second.
  California is roughly 100 tiles: about 2.5 GB at 1 arc-second, about 300 MB at 3 arc-second. Bay Area test set: about 4 tiles.
* The build sandbox cannot reach terrain hosts, so tiles cannot be bundled or tested from here. The app must download them on the
  user's device, only on request (never bulk or background).

## Plan
1. Read the Site Planner engine and its golden tests; copy its inputs (power, gains, heights, clutter, sensitivity) and its output (dBm bands).
2. Core (pure Kotlin, offline-testable): `Terrain` (HGT reader, bilinear lookup, tile cache), `Itm` (point-to-point Longley-Rice),
   `CoveragePredictor` (grid around one node → `PredictionMap` bands, so the existing map, compare and import code is reused unchanged).
3. Accept only when it matches the Site Planner's golden cases within a stated dB tolerance; publish that tolerance in the docs.
4. UI: Map → Predictions → "Predict here" with a terrain-area manager ("Download Bay Area", "Download California", size shown before download,
   delete). Radius capped (50 km first); runs only when asked, cancelable.
5. Tile source decision needed before step 4 (user): 3 arc-second (small, matches Site Planner's ~90 m) vs 1 arc-second (9× larger).

## Risks
* ITM is long and numerically fiddly: wrong constants give plausible but wrong maps. Golden tests against the Site Planner are mandatory.
* Phone CPU/memory on a 100 km radius grid; start with a coarse grid and progress display.
* GPL-3.0: the Site Planner repo is GPL-3.0; check licence compatibility before copying any code (writing from the published ITM spec avoids it).
