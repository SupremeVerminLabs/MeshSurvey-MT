# Handoff — 2026-11-29 morning

Written at the end of an unattended Opus session. Nothing was transmitted and no hardware was used.
All work is on `main`; core tests: 227 pass (`tools/verify-core.sh`); CI builds core, screens (incl. a simulated bench
run), Android and Windows.

## Done overnight (see docs/CHANGELOG.md, "Hardware-readiness pass")
Bench runner, link-reliability fixes (heartbeat nonce/interval, heartbeat-first link watch), managed-mode refusal,
ping location (v3 payload, schema v11, map layer), Android GUI-04/16/17, result-card extras, framer property tests.

## External repos (licences checked)
- meshtastic/meshtastic-sdk — GPL-3.0-or-later. **Do not copy code.** Its docs/protocol.md is a good source of protocol
  facts (framing, heartbeat, handshake, quirks); facts already used are listed in the changelog.
- darthnut/lorakeet — GPL-3.0, Python. Ideas only (we already show logging gaps and a silence notice).
- Yeraze/meshmonitor — BSD-3-Clause (MIT-compatible with notice), TypeScript; nothing worth porting yet.

## Next steps, in order, with the model to use
1. **Hardware session (user present; Opus 5.5 high or Sonnet 5 medium).** Follow docs/HARDWARE_SESSION.md: listen-only
   bench first, then `--allow-tx` / `--allow-config` only with the user's OK. Record results in HARDWARE_VALIDATION.md.
   Watch especially: B3 (does firmware answer heartbeats? U-83), B4 (no false stalls), B6/B7 (restores confirmed).
2. **Sonnet 5, medium — routine items, no design decisions needed:**
   a. Diagnostics export ("Save diagnostics" in Settings → Data): last ~2000 engine events (`engine.events`), link state
      changes, reconnect counts, link health per radio, firmware/model/preset per radio, app version, OS. Must NOT include
      message payloads, keys, channel PSKs, positions or node names. Plain text file via `platform.saveText`.
   b. Reconnect backoff jitter (SurveyEngine `backoffMs`, ±20 %) — avoids two radios reconnecting in lockstep.
   c. TCP links: write four 0x94 wake bytes in `TcpLink.afterOpen` (serial already sends 32 × 0xC3).
   d. README/ADAPTIVE_PINGS/COMMUNITY doc mismatches from the audit (pause-above-25 % claim, DM airtime claim, "home by
      default").
   e. Round B leftovers: hop-count breakdown, noise-floor plot, time-of-day heatmap (Lab tab).
3. **Back to Opus 5.5 high only for:** statistics rework (MI-01, 03, 07–09), signing-key migration (needs the user's key
   in CI secrets), community sheet hardening (PS-01..04, 07..10, 13), LAN transfer — or any hardware finding that touches
   transmit safety, config writes or the over-the-air format.

## Things to know
- v3 pings: older MeshSurvey builds ignore them. Install this build on both devices before ping tests.
- The link watch only runs with two or more radios ready; single-radio logging is unchanged apart from the 30 s heartbeat.
- `ROUTER_LATE` / `CLIENT_BASE` roles are not offered (numbers unverified); REPEATER is deprecated from firmware 2.7.11.
