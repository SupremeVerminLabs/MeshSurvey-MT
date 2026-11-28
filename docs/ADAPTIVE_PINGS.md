# Adaptive pings

**Implemented 2026-11-28** (Test tab → Device A → *Adaptive (moving)* / *Beacon (fixed node)*; Device B → *Answer direct
messages*). Logic and engine tests pass locally (`AdaptivePingsTest`, `AdaptiveEngineTest`); **not yet tested with real radios**
(HV-72…HV-74). Implementation notes are at the end.

Recorded 2026-11-28 from the user's decisions. Part of the "test suite" direction (solo → busy mesh, every test ends in a verdict).

## Rules
1. **Fastest interval 15 s**, and only when the sender has moved into a **new ≈37 m (⅓ acre) grid square** in this session.
   A ping fires **immediately on entering an untested square**, so slow traffic still gets pinged, but sitting at a red light
   does not.
2. **US mode first** (EU duty-cycle mode later). The interval drops with **low channel activity** and with **movement into
   untested squares**. Cap (my pick, adjustable later): the app's own test airtime ≤ **3 % of any rolling 10 minutes** and
   **≤ 240 pings per hour**, whichever is stricter; plus the existing rules (RX-only blocks all, finite sessions, tests paused
   above 25 % channel use, no relaying unless the channel is quiet).
3. **Observer / survey node** can receive data and pings from **any** node (not only MeshSurvey peers). As a manual
   acknowledgement for stock senders it may **reply by DM with the last 5 characters of the received DM**, so the sender can
   match the reply to its ping. (User-approved transmission, counted against the same airtime cap.)
4. **Settings:** "Adaptive pings" on/off, with user-set **minimum and maximum interval**.
   * Moving into untested squares: down to the minimum (15 s at the fastest) if allowed.
   * **Not moving, or in a square already tested this session:** never faster than **30 s**, and the interval grows by
     **+50 % per ping** while it stays there, rounded to friendly values (30 s → 45 s → 1 min → 1.5 min → 2.5 min → 4 min →
     6 min → 10 min → 15 min → 20 min → 30 min → 45 min → 1 h → 1.5 h → 2 h), up to a **fixed 2-hour cap that the user cannot
     change**, so a node someone forgot to switch off sends almost nothing. The user's min/max settings apply only to the
     moving / new-square case.
   * Entering a new square resets to an immediate ping.
   * **"Stationary" for a mobile node** = it has slowed to a stop or stopped moving (not just "in a tested square").
5. **Fixed / stationary beacon node** (a node set as a fixed position): **never faster than 60 s**, and a beacon session runs
   for **at most 1 hour**, then stops on its own. Idea to confirm: the session can be **restarted by a DM** from the survey
   node (only from a node the user has approved; still subject to the airtime cap and RX-only lockout).

## Also agreed in discussion
* Two-way results from one ping (forward delivery via ACK or the other end's log; return-link SNR/RSSI from the ACK).
* Either end can be the beacon: fixed home node or the mobile node.
* Activity = max(app-estimated airtime of heard packets, radio-reported channel utilisation).

## Implementation notes (2026-11-28)
* Code: `core/abtest/AdaptivePings.kt` (scheduler, activity meter, beacon restart, observer ack rules) and
  `AbTestController.startAdaptive`. Pings are the existing A/B test packets to a confirmed target (participation code or
  "I control this radio"), with ACK or direct-only as chosen; every existing block still applies (RX-only, radio refuses
  broadcasts, preset change in progress, full transmit queue, background → stop after 15 min, disconnect → stop).
* **Moving** = more than 25 m from where the node was 30 s earlier (parked GPS jitter does not count). Leaving a square while
  stationary-jittering does not trigger "new square" pings; the first square of a session does.
* **Moving interval:** unknown activity or the first 5 minutes → no faster than 30 s; activity ≤ 10 % → your minimum;
  10–25 % → scaled towards your maximum; > 25 % → paused (re-checked every 30 s).
* **Activity** = the higher of the app's estimate (airtime of the packets this radio heard in the last 10 minutes, by preset)
  and the radio's own reported channel use (if reported in the last 20 minutes). The app's estimate needs a full 10 minutes.
* **Caps** are worst-case: with *ACK requested* the firmware may transmit 3 times, so on LONG_FAST (~2 s per ping worst case)
  3 % of 10 minutes allows about 9 pings per 10 minutes; *direct only* allows about three times more.
* **Session length:** sessions stay finite. Adaptive (moving): 2 h by default, up to 8 h (a forgotten node backs off to one ping
  per 2 h and then stops). Beacon: up to 1 h per session.
* **Beacon restart:** "restart <PIN>" (6 digits, shown on the beacon) as a direct message from the node the beacon pings; each
  packet once; up to 6 restarts within 24 h of starting it by hand. Meshtastic direct messages between nodes with current
  firmware are end-to-end encrypted and authenticated (PKI), which is what makes "from the approved node" meaningful.
* **Observer acknowledgement:** Device B's *Answer direct messages* (off by default; only during a reference session): a direct
  text message longer than 5 characters is answered with its last 5 characters; ≥ 30 s apart per sender, ≥ 15 s overall,
  ≤ 60 per hour. Messages of 5 characters or fewer are never answered, so two observers cannot answer each other in a loop.
  This is the only text the app can send (`RadioClient.sendAckText`: ≤ 5 characters, one node, never broadcast).
* Not done: "no relaying unless the channel is quiet" (the app does not relay at all); EU duty-cycle mode.
