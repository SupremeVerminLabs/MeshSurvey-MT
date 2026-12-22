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

## Not built yet

- Saved builds (lists of catalog parts) with power, solar, antenna and cost estimates.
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
