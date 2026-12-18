# Node builder (pre-alpha)

A "build your next node" view for WisBlock and, later, other hardware. This first step is a pilot that checks part models
before any catalogue or AR work is built on them.

## What exists now

- `core/.../hardware/Glb.kt`: a small glTF 2.0 binary reader (meshes, node transforms, base colour, metal and roughness).
  Anything it can't use (textures, extensions, animation, non-triangle meshes) is reported as a plain-language warning
  instead of being dropped silently. Required extensions stop the load.
- `PartCheck.kt`: reads a part's sidecar `.json` (schema 1), compares the loaded bounds with the sidecar and the CAD
  envelope (0.01 mm tolerance), flags models that look like millimetres, and places a part on RAK19007 slot A. The slot
  turn is the one of 0/90/180/270° that keeps the part on the board outline; insertion depth is not applied.
- `SoftRender.kt`: a small software renderer (orthographic, flat shaded, axis gizmo) so the same picture comes out on
  Android, Windows and CI without a GPU.
- Settings > Data and app > Node builder preview: open a `.glb` and `.json` from the device, turn the part, switch
  between Alone and On RAK19007 slot A, and read the sizes and warnings. Reads files only; it never talks to a radio.
- CI draws a built-in test box in the `core-tests` job (`part-preview-captures`). Real parts can be drawn locally with
  `-Dpart.dir=<folder with SKU.glb and SKU.json>` on `PartPreviewRenderTest`.

## Placeholders

The RAK19007 board in the slot view is a 30 × 60 mm box from RAK's datasheet. Its thickness, height under the socket
and the socket block are guesses until a real base model arrives. Slot positions come from the part's sidecar and are
marked unverified there.

## Part files and permission

Part models derived from manufacturers' STEP files are **not stored in this repository** and do not ship with the app
until the manufacturer has confirmed in writing that they may be redistributed. RAK's datasheet pages say "All rights
reserved" and publish no terms for their 3D files. Once permission is confirmed, the files need their own entry in
NOTICE, as the community licence can't cover them.
