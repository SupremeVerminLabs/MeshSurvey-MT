# Node builder (pre-alpha)

A "build your next node" view for WisBlock and, later, other hardware. This first step is a pilot that checks part models
before any catalogue or AR work is built on them.

## What exists now

- A hardware catalog (Settings > Node builder > Catalog): WisBlock base boards, cores and modules, WisMesh repeaters and
  handhelds, Heltec, LilyGO, Seeed and Station G2 radios, development boards, LoRa transceivers, antennas, cable,
  connectors, batteries, solar panels, chargers, cases and mounts. Only well-known figures are filled in; the rest shows as
  "not filled in". See [HARDWARE_PACKS.md](HARDWARE_PACKS.md) for packs and hardware files.
- Seven visual levels per part (bare, populated, exploded, in its case, see-through, installed, simple). A pack can give
  a model for each; otherwise a plain shape is drawn from the part's size, and the screen says when that size is a guess.

- `core/.../hardware/Glb.kt`: a small glTF 2.0 binary reader (meshes, node transforms, base colour, metal and roughness).
  Anything it can't use (textures, extensions, animation, non-triangle meshes) is reported as a plain-language warning
  instead of being dropped silently. Required extensions stop the load.
- `PartCheck.kt`: reads a part's sidecar `.json` (schema 1), compares the loaded bounds with the sidecar and the CAD
  envelope (0.01 mm tolerance), flags models that look like millimetres, and places a part on RAK19007 slot A. The slot
  turn is the one of 0/90/180/270° that keeps the part on the board outline; insertion depth is not applied.
- Schema 2 sidecars (batch 1): a base sidecar (`slotType: "base"`) lists its slots, each with a 4 × 4 module-to-base
  transform in metres (row-major, applied to column vectors), its side and a status. Modules list `allowedSlots` and
  `baseSku`. A slot with no transform (RAK19007 IO for now) has no supported mate and stays empty.
- `Assembly.kt`: puts modules on a base with those transforms. A module goes only in a slot its own sidecar allows, the
  base has a transform for, of the slot's kind (core or sensor), and nothing else covers. A module's `placementBySlot`
  can reserve more than its own slot (RAK12500 in A also covers B; in C it covers only C), and those slots are blocked in
  either order. Placing a module over others takes them off and says so; a second core replaces the first. Every refusal
  has a plain reason. Placement is a visual estimate, not a collision, wiring, power or firmware check: the pack's
  "not verified" electrical and firmware states are passed on, never upgraded.
- `SoftRender.kt`: a small software renderer (orthographic, flat shaded, axis gizmo) so the same picture comes out on
  Android, Windows and CI without a GPU.
- Settings > Data and app > Node builder preview: open one or more parts' `.glb` and `.json` files from the device
  (paired by file name). With a base among them, each module gets slot chips and the picture shows them on the base;
  otherwise a part shows alone or on the RAK19007 slot A placeholder. Turn it by dragging and read sizes and warnings. Reads files only; it never talks to a radio.
- CI draws a built-in test box and a test base in the `core-tests` job (`part-preview-captures`). Real parts can be drawn locally with
  `-Dpart.dir=<folder with SKU.glb and SKU.json>` on `PartPreviewRenderTest`.

- **My builds**: a build is a list of catalog parts plus a few settings (antenna height, set output, frequency, how busy
  the node is, sun hours, measured currents, your prices). It estimates average draw, energy a day, days on a full battery,
  the darkest month's panel balance, the panel that would cover it, cable and connector loss, EIRP and parts cost, each with
  what it was worked out from and what's missing (`BuildPerformance`, reusing the solar planner and RF calculator). "Try
  another" shows which estimates change when one part is swapped. Two builds can be compared. A build can be saved as an
  equipment profile (radio, antenna, height, cable, case) for link checks and plans, or as a real-size .glb.
- **Real-size pictures**: side by side (for comparing sizes) or put together (a rough picture, not a fit check), at each
  visual level (`BuildScene`). `GlbWriter` writes any of these as glTF binary at 1 unit = 1 metre.
- **AR placement** (Android, `ArPlacementActivity` with ARCore; maths in `core/.../hardware/ArPlacement.kt`): "View in AR"
  opens the build through the camera at real size (1:1, said on screen; turning "Real size" off allows pinch resizing and
  the screen then says it isn't real size). Tap a floor, table or wall to place it, drag to move it, twist two fingers or
  use Turn left/right to turn it, "Pick up" to clear it. The surface found so far is shown as tinted dots (blue for floors,
  orange for walls). Light follows ARCore's light estimate; a soft shadow sits under the build. "Save preview" saves the
  picture with how it was placed (surface, turn, size, distance) under the app's own files; Saved previews can share a
  picture, put it in Photos (Android 10+) or delete it, and keeps the newest 60.
  Where AR can't run (Google Play Services for AR declined or missing, camera not allowed, phone not supported) the same
  screen shows a plain 3D view (drag to look around, pinch to zoom) and says why, with Try AR to ask again. "Other AR app"
  still hands the .glb to another AR or 3D viewer. AR is optional in the manifest, so phones without it install as before.
  Windows has the built-in 3D view and "Save as 3D model".
- **My radios (digital twins)**: every install record from Deployments, plus any node the user links, shown with its linked
  build in 3D and what's recorded: parts and firmware from the latest install, place, antenna and feed line, installs,
  photos and visits, battery, channel use and signal as last heard, and settings backups (`Twins`). Links are kept on the
  device under their own key; nothing is sent to a radio and install history isn't changed.
- **Catalog packs** (Astra's pack 13 and later; see HARDWARE_PACKS.md): import the pack's .zip in Packs. Its 150 parts
  join the catalog by id with direct maker links and lite models, WisBlock modules sit on RAK19007 in My builds' "Put
  together" view and in WisBlock assembly using each module's own slot matrix (C and D underneath), and the example layouts
  can be added as builds. Builds can be saved as a parts list (JSON): one record per part with its links, slots and
  assembled slot matrices. A RAK13302 without a RAK3401 core is flagged in the build and in that file. Since Dec 23 the pack also comes with the
  app (see Part files and permission), so all of this works without importing anything.
- **Packs from STEP files** (computers only; `core/.../hardware/StepImport.kt`, `ui/.../builder/StepPacks.kt`,
  `DesktopStepImport`): Packs > Make a pack from STEP files. Pick makers' .step or .stp files; each becomes a catalog part
  with a real-size model and its size measured from the model. The meshing is done by an outside converter: Python with the
  free `cascadio` package (Open CASCADE; keeps the STEP file's colours), found as `py -3`, `python` or `python3`, or any
  command the user gives with `{in}` and `{out}` that writes .glb, .obj or .stl (with Units and "Up is Z" settings, since
  those formats don't say). Programs are started directly with arguments, never through a shell, on copies in a temporary
  folder that is deleted afterwards, and stopped after 10 minutes. CAD's Z-up is turned to the builder's Y-up; a model too
  big for a pack file is meshed again more coarsely. The pack is marked device only and is never bundled or uploaded.
  No maker's STEP file or model made from one is in this repository; the tests use a made-up STEP file.

## Telemetry wiring and Solar field kit (Astra pack 13)

Two more builder tabs read pack 13's data from an installed pack (any pack holding `telemetry/profiles.json` or
`field/variants.json`) or from files picked on the device. Nothing from the pack is in this repository.

- **Telemetry wiring:** Heltec WiFi LoRa 32 V3.2 or Seeed XIAO nRF52840 Sense to one of 15 Adafruit breakouts, four wires
  (3V3, GND, SDA, SCL), drawn from the pack's pad data (core `WiringGuide`). The host's revision and orientation are in every
  view and in the saved SVG. Wired host pads show the physical pad id beside the pinout label (`41 · J3.8`, `D4 · L5`); the
  wire list keeps pad, printed label, GPIO and the board file's net name apart. Tap a pad or a wire to follow it, Show all for
  every wire. Cautions cover V3.2 vs V3.7, 3Vo never to VIN, INA219 VIN vs VIN+/VIN−, and internal "5V" net names. A second
  sensor can be picked only to compare assumed I²C addresses; it isn't drawn or saved. No live readings, bus scan or driver
  table. Default chosen: the drawing is made by MeshSurvey from pad positions, so the pack's Adafruit SVG files are not used;
  the saved SVG credits Adafruit (CC BY-SA) for the pad positions.
- **Solar field kit:** the three estimated WisMesh Repeater Mini V2 layouts (22 dBm standard, 22 dBm GNSS, 30 dBm with a plain
  RAK3401 stand-in) in the published 150 × 100 × 50 mm case (core `FieldBuilds`, positions as the pack's designer placed them).
  Lid off, separation, cell position (−42 to +42 mm), wall or pole bracket, a box-overlap check on assembled positions, the
  pack's own exported model per variant, energy with and without sun (the pack's formulas), Save model (.glb), View in AR, and
  a deployment record (JSON) with the assumptions and, when a connected radio has reported device metrics, that reading with
  its node id and time. The pack comes with the app, so its models are used without importing anything; with no pack at all
  every piece is a plain block at published sizes.
  Nothing here is approved by RAK, and the check can't show fit or weather sealing.

## Needs physical testing

- AR placement on a real phone with Google Play Services for AR: a 60 mm RAK19007 measures 60 mm against a ruler; placing on
  a table, a floor and a wall; drag, twist and Turn buttons; Save preview, Share and To Photos; turning the phone sideways.
- AR fallback: a phone without Google's AR, saying no to the AR install, and saying no to the camera each show the 3D view
  with the reason.
- Pack import on a real Android phone and Windows PC: a .zip from Astra, importing twice, a damaged pack, restart offline.
- Power estimates against a measured node: listening and sending currents for each board differ by firmware and settings.
- Solar estimates against a real panel and battery over a few weeks, including a cloudy spell.
- Digital twins: link the connected radio and an install record, and check the last-heard battery and signal match the
  radio's own screen.
- Pack 13 on a phone and a PC: import MeshSurvey-13-Claude.zip, open Weather rover from the example builds, check RAK12500
  shows under the board in "Put together", and save the parts list.
- STEP packs on a Windows PC with Python and cascadio installed: a RAK WisBlock STEP file from RAK's site comes out the right
  size and way up with its colours, a very detailed file is meshed more coarsely, and a PC without Python says how to get it.

## Not built yet
- Textured, photo-lit rendering (the AR view uses flat colours with simple lighting).

## Placeholders

With a schema 1 sidecar and no base files, the RAK19007 board in the slot view is a 30 × 60 mm box from RAK's datasheet. Its thickness, height under the socket
and the socket block are guesses until a real base model arrives. Slot positions come from the part's sidecar and are
marked unverified there.

## Slot picker (Dec 23)

WisBlock assembly opens on the pack's RAK19007 with a circle on each slot (core, A, B and IO on the top side; C and D on
the underside, with a Top side / Underside switch). Tapping a circle opens a list of every module the pack places in that
slot, grouped as the pack groups them, with a search box for long lists. A module that would clash with what is already on
the board (a slot it would also cover is in use, or another module already covers this slot) is grayed out with the
reason; the module already in the slot never blocks its replacement (`Assembly.choices`). Circles sit where the pack's
modules sit in each slot (`Assembly.slotAnchors`). Models load only when a module is placed. The 3D view is drawn at the
screen's own resolution (up to 1600 px on the long side), smoothed when still. "Open part files" keeps the older view for
loose .glb/.json files.

Pack 14 (Astra's WisBlock overlay, merged Dec 23) adds slot data for seven bases (RAK19007, RAK19001, RAK19003, RAK19009,
RAK19010, RAK19011, RAK19026), read per base: each base names its slots and sides, marker positions, a pose for every
module per slot, the slots a long board also covers, and locked placements with the reason (RAK13302 needs a RAK3401
core; RAK19003's long sensor poses wait on a board revision check; RAK19026 is look-only). The picker shows locked rows
with a padlock and the reason, Installed on the module in the slot, and "Remove" for a module in another slot that
covers this one. Ten of the 19 parts pack 13 couldn't place now have poses; RAK19012 to RAK19017 go only in POWER on
RAK19009, RAK19010 and RAK19011; RAK1921, RAK19004 and RAK19018 connect by header or cable and stay off the board.

The sharper "standard" tier (about three times the lite triangles) arrived Draco-compressed, which the app's reader
doesn't take. `tools/hardware/standard-tier.mjs` re-packs it (positions only, 14-bit quantized, meshopt compressed;
every triangle kept, checked against a reference decoder) and `tools/hardware/merge-overlay.py` folds an overlay into the
bundled pack. `core/.../hardware/Meshopt.kt` decodes it. Views use the standard tier and keep lite for low detail.

## Polish pass (Dec 30)

The node builder now opens on the WisBlock tab and draws in the redesign's colours (Standard or Bright sun; the older themes
get the matching light or dark set). The board sits on Astra's gridded panel with a "Show underside" key and a reset key over
its corners. Slot circles are outlined when free, filled when taken and dimmed when a module in another slot covers them;
each circle grows to fit its label (POWER, IO_A) at any text size, and the name tags under them move above or beside a
circle, or are left out, rather than sit on each other (`MarkerLayout`). The base is a menu in the header; Save as a build,
View in AR, Clear the board and Open part files sit in the ⋯ menu, with Details and Save build at the foot on a phone.

Tapping a module in a slot's list previews it on the board, hatched where it would sit (`Assembly.footprint`), with a bar
that says what Place will do: put it in, replace the module there, or take off what it would cover (hatched in amber). A
locked placement shows its reason and can't be placed. Picking a slot that a long module covers hatches that module in
amber and offers to take it off. On Windows (and any window 760 dp wide or more) the right side shows a slot review (every
slot, installed, covered, locked or empty) until a slot is picked; the list then takes its place, its search field has
the keyboard, and Escape closes it. The last slot closed stays ringed. Screens: `builder-*` renders (Standard, Bright sun,
130 % text, phone and desktop).

## Part files and permission

On Dec 23, 2026 Vermin asked for all of Astra's MeshSurvey 13 pack to ship ("Dont exclude anything"). Its catalog, lite
models, pictures, wiring data and drawings, Mini V2 models and credits are in `ui/src/jvmShared/resources/hardware-packs/catalog-14/` (pack 13 with Astra's pack 14 overlay merged in)
and load as a built-in pack (`BundledHardware`); the rest of the hand-off (notes, web bench, per-part records, Adafruit board
files, scripts, which are never run) is in `data/hardware/astra-13-reference/`. Importing the pack again in Packs takes the
built-in copy's place.

RAK's models are reconstructions from the STEP files RAK publishes. RAK's datasheet pages say "All rights reserved" and
publish no terms for their 3D files, and RAK hasn't yet confirmed in writing that the models may be redistributed; that
request is still open (RAK-REVIEW.md). The Adafruit breakout drawings and models are adapted from CC BY-SA 3.0 board files
and keep that licence, with the notices and licence texts in the pack's credits folder. NOTICE and Settings > About list
all of this.
