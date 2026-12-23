# Phone redesign (2026-12-23)

Vermin: "mesh needs more work on mobile, too crowded and convoluted … the GUI is very important". This branch
(`phone-redesign`) holds the phone layout changes. It doesn't merge to main until Vermin has looked at the preview APK.
The desktop layout is unchanged.

## Audit of build 832 (phone screenshots from CI's screens job)

| Screen | Crowded or confusing |
|---|---|
| Bottom bar | Six tabs (Home, Map, Comms, Radios, Tools, History) squeeze the labels on a 360 dp phone. History repeats Tools > Past surveys. |
| Map | Top row: Layers, Filters, Prediction chip, status dot, Settings. Under it, a status line (No radio, Both protocols, GPS, Logging, TX allowed) that repeats the dot. Right edge: six buttons (Centre, North, Hold, Fit, Legend, 3D). Then the protocol/mode bar, then a strip with Live/Reviewing, time, receivers, GPS again and Timeline. |
| Home | Four large dials take the whole first screen; Favourites and Radios are below the fold. |
| Radios | The stable theme shows Settings twice (gear in the status bar and a Settings button in the header). |
| Compare | Two Stop controls (status bar pill and the red button). The status bar Stop is the always-reachable stop for every transmission, so it stays. |
| Live packets | Five view chips in two rows (Packets, Events, Signal chart, Waterfall, HUD). |
| Tools | Every row has three icons (needs, info, star). |
| Pings | A long explanation before the first control. |

## New structure

- **Tabs:** Home, Map, Comms, Radios, Tools. Past surveys (History) opens from Tools and Home as a child screen (Back returns).
- **Map, top row:** Layers, Filters, status dot (GPS accuracy, red ring while TX is allowed), Settings. The prediction chip
  shows only while a prediction is on; adding one is the first row of the Layers sheet.
- **Map, status line:** only its warnings and alerts (for example "No radio"); tap the dot for the whole line.
- **Map, right edge:** Centre/Follow, North, 3D, More. More opens Hold, Fit and Legend, and stays lit while Hold or the legend is on.
- **Map strip:** Live/Reviewing switch, time, receivers, Timeline (GPS is on the dot).
- **Home:** the dials as one compact row of four on a phone, so Favourites and Radios show on the first screen.
- **Radios:** Settings only from the gear.
- **Live packets:** Packets, Events, Chart; Waterfall, HUD (and Status on a short screen) behind "More views".
- **Home:** a Past surveys button next to Ready to survey and Live packets.

Every feature stays reachable; rarely used ones move one tap deeper. Concept frames for a fuller pass are requested
from Astra (prompt in the project files, `meshsurvey-phone-redesign/astra-prompt.md`).

## Next, after Vermin's look

- Tools rows: one badge and the star; the info sheet on a tap of the row.
- Pings: the explanation folded under "How pings work".
