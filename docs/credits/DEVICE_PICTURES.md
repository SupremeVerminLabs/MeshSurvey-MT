# Device pictures

The Field Edition's Compare screen shows a picture of each radio.

| Picture | Source | Licence |
|---|---|---|
| Field radio (rugged handheld with three antennas) | Drawn in code (`CompareConsole.kt`, `drawRadio`), after the owner's concept art | MIT, part of this app |
| Board and unit pictures (`ui/src/jvmShared/resources/meshsurvey/devices/*.png`) | [Meshtastic Web Flasher](https://github.com/meshtastic/web-flasher), `public/img/devices/*.svg` | GPL-3.0 (copy of the licence and a notice sit next to the files) |

How the PNG files were made: `desktopApp --rasterize-svg <svg folder> <png folder> 440` (see `Rasterize.kt`), which draws
each SVG with Skia at 440 px on its long side. Nothing else was changed.

Licence note: the board pictures are GPL-3.0 while the app's own code is MIT. They are kept as separate data files with
their notice and licence text, the usual way to ship them alongside differently licensed code. If MeshSurvey ever needs to
be entirely MIT (or is sold), replace them with drawn pictures; the Compare screen falls back to the drawn field radio
whenever a picture file is missing. Maker names and logos on the boards belong to their makers.

## Fonts (Field Edition only)

- Barlow Condensed (Medium, SemiBold, Bold) by Jeremy Tribby, SIL Open Font License 1.1, from the Google Fonts repository.
- IBM Plex Mono (Regular, Medium, SemiBold) by IBM, SIL Open Font License 1.1, from the Google Fonts repository.

The font files and their licences are in `ui/src/jvmShared/resources/meshsurvey/fonts/`.
