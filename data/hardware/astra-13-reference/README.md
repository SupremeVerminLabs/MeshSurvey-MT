# Astra's MeshSurvey 13 pack: reference files

The parts of Astra's MeshSurvey 13 hand-off that the app doesn't read at run time, kept here so nothing from the pack is left
out (Vermin, Dec 23, 2026: "Dont exclude anything"). What the app uses is in
`ui/src/jvmShared/resources/hardware-packs/catalog-13/` (catalog, lite models, pictures, wiring data and drawings, Mini V2
models, credits).

- `CLAUDE-FIRST.md`, `FIELD.md`, `RAK-REVIEW.md`: Astra's hand-off notes and the review list for RAK.
- `Deployment.html` and `source/`: Astra's offline web bench (Three.js, MIT; see `source/THREE-LICENSE.txt`).
- `hardware/*.json`: one record per part (the same records are in the bundled `hardware/index.json`).
- `catalog.csv`: the pack's machine-readable inventory.
- `credits/adafruit/*.brd`: Adafruit's original EAGLE board files, Creative Commons Attribution-ShareAlike 3.0, kept with the
  derived drawings and models as their licence asks.
- `verify.py`, `bridge.py`, `source/*.py`: Astra's scripts. They are data here: the app and CI never run them.

Rights and model fidelity: see `credits/SOURCES.md` in the bundled folder and NOTICE at the repository root. RAK has not yet
given written permission to redistribute models made from its STEP files.
