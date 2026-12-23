# MeshSurvey 14 · WisBlock builder

Private design and integration handoff for Claude. This data overlay uses the 150 IDs in the Pack 13 phone catalog. Keep the original lite GLBs, card WebPs, telemetry, builds and other Pack 13 assets. Merge metadata by ID and add hardware/*-standard.glb beside lite. Preserve any app-specific manifest keys and local settings. The credits folder travels with derived models. No scripts or runtime libraries are included.

## What changed

- Ten of the 19 requested records gain 13 direct RAK19007 poses. RAK11200 goes on CORE. RAK12047 fits short sensor positions A through D. RAK12022, RAK12029, RAK13102, RAK13600, RAK14003, RAK5801, RAK5802 and RAK5804 use IO.
- RAK19012 through RAK19017 use POWER on RAK19009, RAK19010 and RAK19011. Do not offer them on RAK19007. Allow for the long overhang of RAK19017 when fitting the camera.
- Show RAK1921 under displays with an I²C header connection, RAK19004 under external wired power, and RAK19018 as a header accessory for RAK13800. Each has an explanatory notes field and no direct base placement.
- placement-review.json lists these records and all seven bases with manufacturer references. tier.csv compares every standard file to lite.

## Loading and placement

1. Read hardware/index.json. The matching per-ID JSON files contain the same records. The legacy mounts field and manifest.slots always mean RAK19007. For any other base read manifest.bases[baseId], a path to bases/<baseId>.json. A missing pose never falls back to another base.
2. Each base lists candidate IDs in slots[slot]. Draw the current face using sides and slotMarkerPositionsMm. Marker coordinates are millimetres. The original IO marker lies beyond the naked PCB at the center of an installed IO board. When it is empty use the socket origin or clamp its projected marker to the viewport.
3. Check previewOnly, then disabled entries matching slot and id. Locked poses support inspection only. Apply the app's existing compatibility checks as well. Candidate lists identify connector families. They cannot certify firmware, bus routing, addressing, radio support, standoff clearance or simultaneous fit.
4. Evaluate covers in both directions. If a new choice reserves an occupied slot, disable that choice and name the occupant. If an installed module reserves the tapped slot, select the owner and show the reason. Clear its reservations on removal. Count one physical module once. RAK13102 masks original sockets. The carrier's replacement sockets need their own parent transform and are outside this base-only set. The dual-board coverage masks are conservative estimates.
5. Use base.mounts[childId][slot] or the identical child.mountsByBase[baseId][slot]. These are nested row-major 4 by 4 matrices acting on column vectors in metres, with translation in the last column. Apply once to the catalog GLB root, then apply the base world pose. No additional scale, source conversion or underside flip is needed. socketFrames are engineering reference poses, not another transform to apply.

All 1,459 candidate poses, including locked candidates, are estimates. No assembly was checked against physical hardware. Pack 13 RAK19007 transforms are preserved. New poses use modeled connector centers and nominal seating planes, with slot rotations inferred from mounting posts. For a new module the socket origin minus the rotated plugEstimateMm gives the translation in millimetres. Other placements transfer the old module pose between socket frames. Treat connector heights as provisional, especially the tall RAK12022 plug. Check underside orientation, screw alignment, enclosure clearance and neighboring modules on the correct board revision.

## Board checks

| Board | Top | Underside | Long-module behavior |
|---|---|---|---|
| RAK19007 | CORE, A, B, IO | C, D | D only |
| RAK19001 | CORE, A, B, E, IO_A, IO_B | C, D, F | E and F inferred from posts |
| RAK19003 | CORE | C, D | Both 23 mm options locked |
| RAK19009 | CORE, POWER | C, D | C |
| RAK19010 | CORE, A, B, IO, POWER | C, D | A reserves B, D independent |
| RAK19011 | CORE, A, B, E, IO_A, IO_B, POWER | C, D, F | E and F inferred from posts |
| RAK19026 VB | A, IO | C, D | CAD preview only, all choices locked |

The [RAK19003 datasheet](https://docs.rakwireless.com/product-categories/wisblock/rak19003/datasheet/) text assigns the 23 mm position to D. Its labeled underside drawing and the VC/VD/VE CAD place the distant post at C. Check the silkscreen and post on a real unit before enabling the matching long pose.

The [RAK19026 VB model](https://downloads.rakwireless.com/3D_File/WisBlock/3D_RAK19026_VB.step) has three sensor connector shapes. A, C and D are provisional identifiers. The [store listing](https://store.rakwireless.com/products/wismesh-baseboard-rak19026) describes two sensors and shows a VC board with C and D on the IO face. Do not apply VB coordinates to VC. The processor is integrated.

## Standard download

150 GLBs total 15,858,600 bytes and 7,917,932 triangles against 2,630,688 lite triangles. Load only visible parts. The tier requires KHR_draco_mesh_compression. Use a Draco-capable glTF loader with flat-normal generation for missing NORMAL attributes. Keep lite active until decoding succeeds and swap only the mesh at the same root pose. If the client cannot decode Draco, keep lite. No Android or Windows build was run.

135 models were simplified or retained from the higher-resolution sources. Fifteen Adafruit layouts have only lite source geometry and keep their triangle counts. Detail varies by SKU. Existing modeled legends survive where the source supports them. Some chips have blank or generic markings. Use catalog names for identification. No new vendor markings were fabricated. Source file names and SHA-256 values are provenance, not download paths. The old complete-edition credits in credits/SOURCES.md describe the parent archive. Only the standard GLBs and data here are new. Confirm redistribution rights before release.

## Concept frames

01 shows the RAK19007 with RAK4631 installed. An outlined circle means available and a filled circle means occupied. Keep a 48 dp minimum touch area. The top-side selector and Underside key both change face. Consider keeping just the lower key and turning the upper one into a readout.

02 pans the selected RAK1906 above a 60% sheet. Keep the search field and current part pinned, with the rows scrolling underneath. A gray locked row states the obstacle. Selecting a replacement should preview it before committing.

03 uses [RAK19010](https://docs.rakwireless.com/product-categories/wisblock/rak19010/datasheet/) for the A+B example. The hatched footprint identifies the space the RAK12500 occupies. Tapping B explains which module to remove. On [RAK19007](https://docs.rakwireless.com/product-categories/wisblock/rak19007/datasheet/) suggest D instead.

04 uses the same picker at the right of a Windows workspace. Keep keyboard focus in search and restore the selected marker on close. All board views use decoded standard geometry. Thumbnails use the parent catalog renders. Frames are static and include no app code.
