# Phone map: fewer, smaller controls (2026-12-10)

**Why:** on a phone the map's controls cover about half the map (screenshot from Vermin, alpha 0.1.227): three wide top
buttons, a status pill, a prediction card, six labelled buttons on the right, two chip strips, two ping lines, Legend and
Settings. The map should be the main thing again, with the controls one tap away, in the spirit of MeshMapper's compact panel.

**Goals:** the same functions with far less covered map; one-tap access to what is used while driving (ping control, centre and
follow); line icons where the meaning is obvious, with the name on long press.
**Non-goals:** no change to the engine, transmit rules or desktop layout beyond the shared bottom panel; no icon library.
**Anti-goals:** a transmit control that is easier to trigger by accident; hiding that transmitting is allowed.

## Approaches considered

1. **Icon rail + one bottom panel (chosen).** Line icons drawn on a Canvas (the house style of the bottom tabs); the prediction
   card folds into the top button; the protocol and ping controls share one panel. Smallest change that removes most of the clutter.
2. Auto-hiding controls (fade after a few seconds of no touch). Cleaner still, but controls vanish while driving, when they are
   needed at a glance; left for later.
3. A collapsible drawer holding everything. One more tap for the ping control, which is used most.

## Design (phone)

- **Top row:** Layers and Filters as round icon buttons (filters shows a count badge), the prediction as a chip that carries
  its own summary ("HWY 4 V2 · +7.0 dB"; tap: a sheet with the full comparison and "Change prediction"), a status dot
  (activity colour; red ring while transmitting is allowed; tap: the full status line, tap that: Radios), and a ⚙ Settings icon.
- **Right rail:** centre (tap: centre on me; long press or a second tap within 3 s: Follow, lit while on), Hold (lock),
  Fit, Legend (info). Zoom buttons removed on phones (pinch). Desktop keeps +/−.
- **Bottom panel:** one rounded panel: a protocol button that cycles Both → MeshCore → Meshtastic ("MC+MT", "MC", "MT"), and
  Passive | Ping | Active (+ STOP while sending). Messages from the panel fade after 10 s; the large colour-coded probe result
  stays as it is (20 s), and the "last ping" reminder line is hidden while a message shows.
- **Hold** also locks the panel (buttons disabled, a lock note), so a bump cannot send a ping. STOP is never locked.
- Legend and Settings leave the bottom-left corner.

## Left to the builder

Icon drawings, exact sizes (touch targets stay ≥ 48 dp), colours from the existing theme.
