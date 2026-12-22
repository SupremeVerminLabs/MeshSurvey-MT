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
- **AR**: on Android, "View in AR" hands the real-size .glb to an AR or 3D viewer the user picks (shared from the app's cache
  through a FileProvider; nothing is uploaded). Where no viewer is installed, or on Windows, the built-in 3D view and
  "Save as 3D model" are the fallback.
- **My radios (digital twins)**: every install record from Deployments, plus any node the user links, shown with its linked
  build in 3D and what's recorded: parts and firmware from the latest install, place, antenna and feed line, installs,
  photos and visits, battery, channel use and signal as last heard, and settings backups (`Twins`). Links are kept on the
  device under their own key; nothing is sent to a radio and install history isn't changed.

## Needs physical testing

- AR: that an AR viewer on a real phone opens the .glb and shows a 60 mm RAK19007 as 60 mm (check against a ruler).
- Pack import on a real Android phone and Windows PC: a .zip from Astra, importing twice, a damaged pack, restart offline.
- Power estimates against a measured node: listening and sending currents for each board differ by firmware and settings.
- Solar estimates against a real panel and battery over a few weeks, including a cloudy spell.
- Digital twins: link the connected radio and an install record, and check the last-heard battery and signal match the
  radio's own screen.

## Not built yet
- AR and the realistic lit view.

## Placeholders

With a schema 1 sidecar and no base files, the RAK19007 board in the slot view is a 30 × 60 mm box from RAK's datasheet. Its thickness, height under the socket
and the socket block are guesses until a real base model arrives. Slot positions come from the part's sidecar and are
marked unverified there.

## Part files and permission

Part models derived from manufacturers' STEP files are **not stored in this repository** and do not ship with the app
until the manufacturer has confirmed in writing that they may be redistributed. RAK's datasheet pages say "All rights
reserved" and publish no terms for their 3D files. Once permission is confirmed, the files need their own entry in
NOTICE, as the community licence can't cover them.
