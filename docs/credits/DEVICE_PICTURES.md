# Device pictures

The Field Edition's Compare screen shows a picture of each radio.

| Picture | Source | Licence |
|---|---|---|
| Field radio (rugged handheld with three antennas) | Drawn in code (`CompareConsole.kt`, `drawRadio`), after the owner's concept art | Supreme Vermin Labs Community License 1.0, part of this app |
| Field radio, bare PCB and complete unit in the Field Edition themes (`devices/concept/*.png`) | Cut from the project owner's own concept artwork (supplied Dec 14, 2026): black background made transparent, scaled to 640 px tall | Branding reserved to Supreme Vermin Labs (see NOTICE); ask the owner before reusing elsewhere |
| Board and unit pictures (`ui/src/jvmShared/resources/meshsurvey/devices/*.png`) | [Meshtastic Web Flasher](https://github.com/meshtastic/web-flasher), `public/img/devices/*.svg` | GPL-3.0 (copy of the licence and a notice sit next to the files) |

How the PNG files were made: `desktopApp --rasterize-svg <svg folder> <png folder> 440` (see `Rasterize.kt`), which draws
each SVG with Skia at 440 px on its long side. Nothing else was changed.

Licence note: the board pictures are GPL-3.0 while the app's own code is under the Supreme Vermin Labs Community License
1.0 (free to share, no resale without permission). They are kept as separate data files with their notice and licence
text, the usual way to ship them alongside differently licensed code, and the no-resale term does not apply to them. If
MeshSurvey is ever sold or needs one licence throughout, replace them with drawn pictures; the Compare screen falls back to
the drawn field radio whenever a picture file is missing. Maker names and logos on the boards belong to their makers.

Your own photo: on Compare, "Use your own photo…" in a radio's picture menu keeps a small copy (at most 420 px) in the
app's own survey database on that device, per radio. It never leaves the device.

## Fonts (Field Edition only)

- Barlow Condensed (Medium, SemiBold, Bold) by Jeremy Tribby, SIL Open Font License 1.1, from the Google Fonts repository.
- IBM Plex Mono (Regular, Medium, SemiBold) by IBM, SIL Open Font License 1.1, from the Google Fonts repository.

The font files and their licences are in `ui/src/jvmShared/resources/meshsurvey/fonts/`.
