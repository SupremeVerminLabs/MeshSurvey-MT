# Toolkit pre-alpha decision log

Short entries, newest last. Each says what was decided and why.

- **2026-12-14 · One build switch.** `meshsurvey.toolkitPrealpha=true` in `gradle.properties` drives the Android id, label,
  signing, the Windows home folder and installer identity, and `BuildVariant` at run time. One line to find, one line that must
  never reach main.
- **2026-12-14 · MSI kept, portable zip added.** The spec prefers a portable build; the MSI is kept with its own name and upgrade
  code so the existing install/launch/lock smoke test keeps running against the pre-alpha, and a portable zip is uploaded too.
- **2026-12-14 · Gates in shared code, not just UI.** Community writes are refused inside `Contributions` and updates inside both
  platforms and `AppUpdater`, so no screen (old or new) can reach them by another path.
- **2026-12-14 · Local build.** The sandbox cannot reach the Android SDK host or Google's Maven, so local checks run a copy of the
  repo with the Android targets stripped (core tests and desktop compile). UI tests, renders, the APK and the MSI are proven by CI.
- **2026-12-14 · Design reference.** `MeshSurvey_Field_Edition.html` named by the spec was not handed over; the Field Edition look
  is built from the spec's written description and palette table.
- **2026-12-14 · Four radios.** The owner asked for a "connect up to X" line. Nothing in the code limits radios; four was chosen
  because it fills both Compare pairs (one MeshCore pair and one Meshtastic pair), Android phones hold about four Bluetooth LE
  links steadily, and Windows runs one Bluetooth helper process per radio. USB radios avoid Bluetooth, so the app warns past four
  instead of blocking.
- **2026-12-14 · Heading font.** Barlow Condensed is not bundled yet: its font files and licence could not be fetched from this
  sandbox. Headings use the platform sans in bold with tabular digits until the file and its OFL licence are added to the repo.
- **2026-12-14 · Remote admin and more tests (owner's request).** Added as milestones R and T. Remote admin shows read-only state
  first; every change is started by the user, confirmed on a screen that names the node and the change, and goes through the
  existing transmit gates. Nothing is sent to a real radio while developing.
- **2026-12-14 · Terrain voids.** The coverage prediction reads a terrain void as 0 m, which can open a false path. The site finder
  uses a separate known-only lookup, so a void makes a path or a cell unknown. The prediction itself is unchanged in this milestone
  so its numbers still match the Site Planner comparison; changing it is listed for milestone 4.
- **2026-12-14 · Site finder candidates.** Candidates are local highs on a lattice twice the cell size, clustered and spread over 8
  bearings, at most 24 cast. Line-of-sight viewsheds (not ITM) keep a scan to seconds on a phone; the result says it is a quick
  line-of-sight scan, not a coverage prediction.
- **2026-12-14 · Admin info pulls.** Parts follow the firmware's own requests, one read per part; nothing new is invented on the
  air. Battery is taken from telemetry the node already broadcasts instead of asking (Meshtastic has no admin read for battery).
- **2026-12-14 · Remote admin changes deferred.** Changing a remote node's settings (set_config) needs its own confirm design,
  a before/after screen and a way back; the radio gate stays at reads and reboot until that exists. MeshCore remote admin
  (login, status, telemetry requests) is deferred until firmware fixtures are captured, as the spec asks for trace widths.

## Dec 14 2026: owner lifted the handoff's extra limits
Vermin said the handoff file's development gates were never requested: build everything, use simulated data and
automated checks, flag what truly needs hardware. Still not part of the ask: merge to main, tags, releases, deploys.

- **Remote settings changes (Meshtastic).** `MeshProto.REMOTE_ADMIN_FIELDS` now includes set_config (34). The radio gate
  (`MeshProto.remoteAdminAllowed`) takes a change only when it carries the node's session key, holds exactly one device,
  position or LoRa section, and is not combined with a reboot. A change patches only the chosen numbers into the section
  bytes the node itself sent this session (`RemoteConfig.payloads`), so settings the app does not show are kept. Every
  value comes from a fixed list; the screen shows current values first and the confirmation names the node and each
  before → after value, with a red warning on a preset change (can leave the node unreachable). The next read reports
  which changes took. Not offered: region, transmit on/off, channels, owner names, MeshCore (separate item).
  Needs a real node: firmware acceptance of a keyed remote set_config and which changes restart the node.
- **Compare console.** Field Edition only; the stable app keeps its Dual page. Demo uses made-up packets, sends nothing.
