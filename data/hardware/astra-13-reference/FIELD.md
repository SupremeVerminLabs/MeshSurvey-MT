# MeshSurvey 13 • Deployment

Extract the archive before opening the HTML files. In the complete edition start with MeshSurvey-13-Bench.html and select Solar & AR. Deployment.html is self-contained. In the compact edition open Deployment.html directly or run python source/build.py for the full interactive catalog. The underlying 150 product IDs remain unchanged. The 8 new accessory and proxy meshes are design parts with no assigned retail SKU.

## Demonstration

1. Select the GPS version. Remove the lid, separate the layers and orbit underneath. The case follows the published 150 × 100 × 50 mm envelope. The panel sits on top. Internal placement, cable paths, fasteners, antenna length, cell shape and mounting details are provisional. This model cannot establish weather sealing or physical fit.
2. Move the cell offset to −15 mm to trigger a bounding-box warning, then back to +23 mm. The check uses the assembled positions even in exploded view. It compares the cell against board bounds and checks the estimated rectangular cavity. It excludes wiring, posts, screw travel, lid deflection and connector mating. It does not check all board pairs.
3. Try both mounts. Save GLB exports the current visible state including separation and mount. Reset separation and replace the lid before exporting an assembled model. GLB units are meters. Export deployment records the assembled bounds, assumptions and last telemetry sample if any. The download may contain a node identifier.
4. For AR serve Deployment.html over HTTPS on a compatible Android browser. Use a horizontal surface and tap the reticle. The WebXR path uses a hit test, not an image overlay. Wall and pole brackets are tabletop previews. There is no real-world obstruction detection, persistent anchor, vertical alignment or native Android/Windows AR integration. Exit AR with the browser controls. Live USB data stays on the local computer.
5. Compare energy use with and without sun. Enter battery-side currents including all accessories. Average current equals idle plus the current difference times active fraction. Daily load in Wh equals nominal volts × average mA × 24 / 1000. Harvest equals panel watts × peak sun hours × yield fraction. Usable energy equals Ah × nominal volts × usable fraction. Break-even panel wattage assumes the same solar yield. Only the 3200 mAh nominal capacity comes from the listed battery specification. Other starting values are illustrative, including panel watts. Changing variants does not change those assumptions. The calculation cannot validate charging, peak currents or cold-weather performance.

## Radio bridge

Use Python 3.10+ with a dedicated virtual environment on the USB host. Close other clients using that serial port.

```sh
python -m pip install meshtastic==2.7.11
python bridge.py --sample
```

Open the localhost URL printed in the terminal and click Listen locally. The sample is explicitly labeled. Stop with Ctrl+C. For a real Meshtastic device use python bridge.py to try single-device detection or python bridge.py --port COM5 with the correct serial port. The client opens a standard Meshtastic connection and listens for received telemetry. It does not send a custom mesh test packet or write device settings. It displays the last numeric fields from one incoming packet in firmware-native units with receive age and source. It cannot detect physically attached sensors by inspection. Missing fields are unknown. No history is persisted. The bridge binds only to loopback. Do not publish it or share its random URL. This release does not include a MeshCore or BLE radio adapter. Use [Meshtastic Python](https://github.com/meshtastic/python) for upstream details.

## RAK constraints and approval boundary

The standard and GPS builds use RAK19003 with RAK4631. GPS adds RAK12501. The 30 dBm build uses RAK19007, RAK3401 and RAK13302. CoreProxy is an approximate block for RAK3401. The catalog builder allows inspection of mechanical placements, warns when RAK13302 lacks its required core and flags this in exported JSON. It does not certify a valid electrical combination. Check the actual RAK13302 board revision, especially VC versus VD, with the manufacturer. Request mechanical drawings, approved assembly coordinates, pin and current limits, actual hardware tests and redistribution rights before publishing. No vendor approval or physical test is implied.

- [RAK Mini V2 product and variant specifications](https://store.rakwireless.com/products/wismesh-repeater-mini-v2)
- [RAK13302 installation and core restriction](https://docs.rakwireless.com/product-categories/wisblock/rak13302/installation-guide/)
- [RAK19003](https://docs.rakwireless.com/product-categories/wisblock/rak19003/datasheet/) and [RAK19007](https://docs.rakwireless.com/product-categories/wisblock/rak19007/datasheet/) base references

## Rebuild

The prior viewer source filenames remain stable. With Three.js 0.177.0 and esbuild installed, run npx esbuild source/field.js --bundle --minify --outfile=source/field-bundle.js then python source/build_field.py. Keep the field directory and the hardware lite models. Source paths are relative to the extracted root. Verify.py checks the original hardware and wire catalog. The new accessories are separate from the catalog. See credits/SOURCES.md for design provenance.

The assemblies folder contains pre-exported GLBs for the three default variants. To regenerate the eight approximate accessory shapes, install trimesh, numpy, shapely 2 and mapbox-earcut, then run python source/geometry.py. Rebuild the field page and use Save GLB for each variant.
