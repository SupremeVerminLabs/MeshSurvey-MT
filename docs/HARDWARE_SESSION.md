# Hardware session runbook

For a session where Claude runs locally on a laptop with radios on USB (and optionally an Android phone on ADB).
Goal: turn the unverified list (docs/UNVERIFIED.md, docs/HARDWARE_VALIDATION.md) into verified or fixed, cheaply.

**For the probes / updates / December 2026 features, follow `docs/HARDWARE_TEST_SCRIPT.md`** (step order, what transmits,
pass criteria). The bench below does not cover probes.

## Setup (once)

1. Two Meshtastic radios on USB, same preset and region, about 30 cm apart, antennas attached. Note their COM ports
   (Device Manager → Ports, or run the bench without `--ports` to list them).
2. Close the official Meshtastic apps and web clients: a radio accepts one connection at a time.
3. Optional phone: Settings → About → tap Build number 7× → Developer options → USB debugging on; install Android
   platform-tools on the laptop; plug in and accept the "Allow USB debugging" prompt. `adb devices` should list it.

## Run order

1. Listen-only bench (sends nothing, changes nothing):
   `gradlew :desktopApp:run --args="--bench --ports COM3,COM5"`
   Covers: connect, config sections, link-check answers (U-80), two-radio stall check, 5-minute Dual tab score.
2. With the user's OK, transmit: add `--allow-tx` (one test ping A → B).
3. With the user's OK, settings: add `--allow-config` (hop limit edit + Restore last save, U-81; test preset + restore, U-79).
   Every change is restored before the run ends; the report says if a restore could not be confirmed.
4. Android over ADB: install the CI APK (`adb install -r app.apk`), screenshots with `adb exec-out screencap -p > shot.png`
   (portrait, landscape, dark, light), and `adb logcat` while connecting, locking the screen 3 min, rotating, exporting.
5. Still by hand: Bluetooth PIN pairing (HV-79, someone must read the PIN off the screen) and a drive.

The report (`meshsurvey-bench-<time>.md`) is the evidence for HARDWARE_VALIDATION.md. The bench uses its own temporary
database, never the user's survey data.
