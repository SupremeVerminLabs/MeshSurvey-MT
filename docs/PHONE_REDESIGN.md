> **Rolled back on Dec 30, 2026.** Vermin preferred the look of build 859 ("890 made the map too busy, 859 was a much better look"), so the phone, landscape and Windows layouts and the Standard and Bright sun themes from PR #102 were taken out again. Ranger is the default once more. The code stays in git history (commit fb504df). AstraUi.kt and its icons stay because the WisBlock node builder draws with them.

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

## Astra pack 14 pass (phone only; desktop and tablet keep their layout)

- **Home:** four small dials in one framed strip (the third is channel use, or the noise floor when only MeshCore radios
  report), a big Start survey key (opens the map with the ready check; passive, nothing is sent), Favourites as two tiles
  to a row, Radios ready as rows (tap opens Radios, Manage opens Radios), Last survey as one row with Past surveys beside it.
  The Status panel is left out on a phone; GPS and sending state are on the status bar, Live packets is in Comms and Tools.
- **Map:** worded Layers and Filters keys, one-line GPS pill, the strip under the map is one line: lamp with LIVE and the
  time (or the minute under review), receivers, Review / Live, Timeline.
- **Radios:** "N LINKED" beside the title, Cards / Rack and a Pair key on one line, one short card per radio (picture, model,
  protocol and link, a ⋯ menu with Use this one, Details, Disconnect, and a foot line with state, latest signal and
  battery; preset, channel use, packets logged and noise floor below it). Position is one row that opens the choices;
  What to do is a list: Open live map, Compare radios, Send tests (A), Receive tests (B).
- **Tools:** each row has the name, one badge and the star; a long press opens the info.

## Pack 14 leftovers (phone only)

- **Square sheet (frame 3):** the tapped square opens one sheet: size, protocol and place, three figures (packets, median
  RSSI in dBm, median SNR in dB, from the same cell the map coloured), a bar per recent packet, the receiver and when it
  last heard something there, then Packets (the full receptions list, as before) and Timeline (follows those minutes).
- **Live packets under Comms (frame 6):** Comms has a Messages / Live packets switch; Live packets is also still in Tools
  and the Home favourites. Back from Live packets returns to where it was opened from.
- **Freeze list:** stops the packet list moving so a row can be read or tapped. Recording goes on; the key counts the
  packets that arrived meanwhile and Resume jumps back to the newest. It never stops a survey.
- **Live packets status:** the status card folds away on a phone (the status bar shows logging and GPS); More views →
  Status opens it with Details.

## Next, after Vermin's look

- Pings: the explanation folded under "How pings work".
