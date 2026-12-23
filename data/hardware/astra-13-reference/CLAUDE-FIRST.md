# MeshSurvey 13 • Node Builder handoff

Read FIELD.md for the new solar assembly, WebXR, telemetry and validation scope. Start with the offline bench in the complete archive or open the standalone HTML. The compact Claude archive contains the same catalog and working builder source. Use it for implementation. The full archive supplies higher resolution assets. This delivery is a reference implementation. The Android and Windows apps have not been patched.

## Demo for RAK

1. Open Weather rover. Rotate the RAK19007, flip it to reveal the RAK12500 in slot D and move Explode. Show the RAK4631 and RAK1906 on the other face. Export the build and open any part directly at RAK.
2. Open Telemetry wiring. Select the Heltec V3.2 and Adafruit BME680. Tap SDA and follow J3 pin 8 to SDI. Tap Show all. Compare the assumed address with the BME280 to demonstrate a possible conflict.
3. Select Explore RAK1906. The same sensor family is now represented by a WisBlock sensor on a base and core. Inspect slot A and the part links. Use Weather rover to add GNSS again. This comparison concerns the sensor, not overall device size, power or cost.
4. Try the INA219 and its RAK16000 counterpart. The demo does not model a load circuit. End with a short list of revisions, physical measurements and permissions for RAK to confirm in RAK-REVIEW.md.

## Implementation priorities

- Merge hardware/index.json by id, replacing overlapping metadata from packs 10 and 11. Keep 150 IDs. Never add another copy of a previous SKU. Resolve filenames relative to hardware. Keep direct productUrl links on the part cards and BOM. Do not inject affiliate, analytics or redirect URLs. Treat stock, prices and revisions as unknown.
- Use the lite GLB first. Load heavier tiers only when present and needed. Some SKUs share a detail hash. Cache meshes by hash while preserving separate product IDs. Compute normals where absent. Thumbnail paths are per-record. Use SVG or a transparent image for fallback. Release GPU buffers on replacement.
- Place the RAK19007 at identity. Set each child root to mounts[slot]. Matrices are row-major 4 by 4 acting on column vectors in meters. Use Matrix4.set(...rows.flat()) in Three.js. The original STEP transforms are already baked into the meshes. Keep the entire assembly at 1 unit per meter in AR. Center as one object for review. The browser converts meters to millimeters for its 10 mm grid. Display X, Z, Y from sourceDimensionsXYZmm as width, depth, height.
- Store slot selections separately from exploded offsets. CORE, A, B and IO face up. C and D face down. Only the RAK19007 has placement transforms. They use approximate connector engagement. The six other bases remain inspectable. Missing slots mean unknown. Do not infer electrical fit, pin availability, physical clearance or firmware compatibility. Read telemetry/builds.json for the four illustrative layouts.
- Implement route highlighting from telemetry/profiles.json. The 30 drawings use two hosts and 15 modules. The diagram filenames resolve under telemetry. Header coordinates in telemetry.header are millimeters from the upper left of the breakout viewed from the component side. Ports contain the pad ID, label, drawing column and zero-based row from the top. Use host revision and orientation in every view and export. Preserve the distinction between a physical pad position, Arduino label, GPIO number and internal net.
- Export build JSON with a single record per selected SKU, links, slots and un-exploded matrices. Export the active diagram as SVG. The optional second sensor only compares assumed I²C addresses. It is excluded from the wiring export. A genuine bus scan and a firmware-specific driver table are future features.
- Preserve Windows and Android transport independence. A part list does not identify a Meshtastic or MeshCore driver, BLE profile, ATAK integration or radio link. Do not simulate live readings. On future connected devices distinguish reported values, derived quantities, estimates and missing measurements. Include source ID and timestamp on every sample.

## Wiring constraints

The V3.2 diagram follows Heltec's V3.2 PDF, pages 6–8. View the display with USB at the bottom. Use the left J3 row. J3.1 is GND, J3.2 is 3V3, J3.7 is GPIO42 SCL and J3.8 is GPIO41 SDA in the referenced external bus configuration. OLED pins 17 and 18 are separate. The inherited V3 CAD identifies V3.7. Never project V3.2 pins onto it automatically.

The Seeed XIAO nRF52840 Sense is a controller, and needs a separate radio for mesh. View it with USB at the top. L and R count the side pads from top to bottom. D4 is SDA and D5 is SCL. Both host diagrams show a single 3.3 V logic connection. Disconnect power before changing wires. Confirm revision, rail headroom, common ground, pull-ups, address straps and the target firmware. Leave unshown pins alone. Never tie a regulator output such as 3Vo to VIN. For the INA219 board the supply pad says VIN. VIN+ and VIN− are measurement terminals. No load measurement path is shown for either INA model.

The four leads use verified header nets from the selected EAGLE layouts. An internal net such as 5.0V on the older BME280 file is an identifier, not a direction to apply 5 V. Follow the 3.3 V profile and confirm the exact breakout. Adafruit #2652 is the original layout in the referenced file. Newer store revisions can look different. Sensor addresses in the UI are assumptions. Confirm with a scan. Multi-sensor operation can still fail due to driver or electrical conflicts.

## Rebuild and verify

Use Python 3.10+ with Pillow, NumPy and trimesh 4. Run from the extracted folder. The bundled JavaScript can be used as is.

```sh
python verify.py
python source/build.py
python source/build_field.py
```

After editing the viewer JavaScript, bundle it again before running build.py.

```sh
npm install --no-save three@0.177.0 esbuild
npx esbuild source/viewer12.js --bundle --minify --outfile=source/app12.js
python source/build.py
python source/build_field.py
```

The standalone bench embeds the lite geometry and smaller thumbnails. Use a recent WebGL browser with DecompressionStream. On small screens pan the drawing horizontally. No network connection is needed for the bench. Product and source links require internet. Read credits/SOURCES.md for rights, design basis and known omissions before publication.
