# On-device coverage prediction

Map → Predictions → **Predict on this device**. A coverage map for one transmitter, computed in the app from SRTM terrain, stored
and shown exactly like an imported Meshtastic Site Planner prediction (same map bands, same measured-vs-predicted comparison).

Status (2026-12-09): **engine Simulator tested**, **app Compiled** (CI #209; screens rendered). Not yet run on a phone, not yet
checked against a live Site Planner export of the same node (HV-99, HV-100).

## What it does
1. **Terrain** — 1°×1° SRTM tiles, kept gzipped at 3 arc-seconds (≈90 m, 1–1.5 MB each) in the app's own folder.
   * Download on request from the public AWS terrain tiles (`elevation-tiles-prod`, skadi layout: the source the Site Planner
     uses), about 11 MB per land tile; all-ocean tiles answer "no data" and are remembered. Offline mode blocks downloads.
   * One-tap areas: Bay Area (4 tiles, ≈45 MB download, ≈6 MB kept), California (60 tiles from an approximate outline, ≈660 MB
     download, ≈90 MB kept). Both areas ask for confirmation first.
   * Import (works offline): USGS EarthExplorer GeoTIFF ("SRTM 1 Arc-Second Global"), `.hgt`, `.hgt.gz`, or a `.zip` of them.
     1 arc-second tiles are averaged to 3 (area-weighted, voids skipped). Your four Bay Area GeoTIFFs import as N37W122,
     N37W123, N38W122, N38W123.
2. **Model** — NTIA's Irregular Terrain Model (Longley-Rice), point-to-point, translated to Kotlin from NTIA's reference C++
   (github.com/NTIA/itm, public domain in the US; derivative work notice in `Itm.kt`). Mobile variability (mdvar 12), location
   50 %, situation and time as set (defaults 50 % / 90 %, as the Site Planner).
3. **Sweep** — radials from the transmitter to the radius (one step ≈ one terrain sample, enough radials that neighbours are at most
   one step apart at the edge); ITM from the transmitter to every sample along each radial; each grid cell (centred on a terrain
   sample) takes the sample nearest its centre; terrain read from the nearest sample. Received power = power + TX gain + RX gain
   − cable loss − path loss. Clutter is added to land samples between the ends; the receiver stands on the ground among it.
4. **Bands** — the grid is traced into nested GeoJSON bands (≥ X dBm, 5 dB steps from the lowest band), islands and holes
   under 6 cells dropped, edges straightened within 0.9 cell. Stored with the inputs in its properties.

## Checks (all offline, in this repository's sandbox)
| What | Against | Result |
|---|---|---|
| ITM port | NTIA's 5 published point-to-point cases | all within the published 0.01 dB |
| ITM port | NTIA C++ compiled natively, 9,000 random cases on real Bay Area profiles (heights, frequencies 10 MHz–6 GHz, all climates, polarisations, ground, every mdvar) | 6,103 valid: max difference 5e-11 dB; error codes, warnings and propagation mode identical on all 9,000 |
| ITM version | SPLAT!'s ITM 1.2.2 (what the Site Planner runs) vs NTIA 1.4, 3,000 LoRa-style paths | median 0.005 dB, 90th percentile 0.012 dB |
| GeoTIFF reader | Vermin's 4 USGS tiles vs tifffile | identical, sample for sample |
| 1"→3" averaging | independent numpy implementation | identical on two tiles |
| Whole map | Site Planner engine (SPLAT! driver, built natively) on the same terrain and link budget, 30 km, 3 sites | below |

Whole-map comparison, 400,000 cells per site, cells within 30 km:

| Site | Mean (ours − SPLAT!) | Median \|Δ\| | Within 6 dB | Coverage at −130 dBm agrees |
|---|---|---|---|---|
| Mount Diablo summit, 2 m | −0.75 dB | 0.50 dB | 77.6 % | 92.7 % |
| Walnut Creek valley, 5 m | −0.29 dB | 1.16 dB | 81.7 % | 96.9 % |
| Twin Peaks SF, 10 m | −0.29 dB | 0.41 dB | 86.3 % | 96.1 % |
| Walnut Creek, 1 m clutter | −0.77 dB | 1.29 dB | 80.0 % | 96.3 % |
| Twin Peaks, 1 m clutter | −0.87 dB | 0.42 dB | 84.7 % | 95.8 % |

The 10 % of cells that differ by 9–17 dB sit at shadow edges, where neighbouring cells of SPLAT!'s *own* map differ by 8–12 dB at
the 90th percentile (11–17 % of neighbouring pairs differ by more than 6 dB): sampling jitter, not a model difference. With clutter
the maps are a little weaker than the Site Planner's because SPLAT! puts the receiver on top of the clutter.

How the gap was closed: interpolating terrain put a summit transmitter between samples (+4.4 dB at Diablo); nearest-sample terrain
and the nearest-to-centre cell rule brought every site within 1 dB on average. Lining the grid up with the samples made no difference.

Band fidelity (Diablo 30 km): 94.5 % of cells read back in exactly their 5 dB band, 2.3 % one band off; file 2.0 MB.

## Speed and size (sandbox, 2 cores)
30 km at 90 m: ≈5–6 s (2,575 radials, 823×650 cells). 100 km: ≈18 s (grid coarsened to stay ≤1,600 cells north-south; east-west has more cells away from the equator, ≈2,000 at 38° N).
Android uses up to 6 threads (cores − 1), the PC up to 8; expect similar or a few times slower. Band files: 0.6–2 MB at 30 km (valley to summit), 3.4 MB for a summit at 100 km.

## Not done / limits
* 30 m (1 arc-second) runs: tiles are kept at 90 m. The Site Planner's HD mode is the reference for 30 m.
* Antenna patterns, per-cell land cover, buildings: not modelled (the Site Planner does not either).
* Tiles outside 60° S–60° N: SRTM has none.
* The test-only comparison tools (SPLAT! page builder, native drivers) live in the session sandbox, not in this repository.
