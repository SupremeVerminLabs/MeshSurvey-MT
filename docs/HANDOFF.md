# Handoff: 2026-11-30 evening (Opus 5.5 high, after the Fable batch)

All work is on `main`. Core tests: 285 pass offline (`tools/verify-core.sh`). CI (core, screens with a simulated bench,
Android, Windows) was green for every push today. **Nothing in today's work has run on a radio.**

## State of the Codex audit (details: docs/audit/README.md)
| Done today (offline tests, not hardware) | Commit |
|---|---|
| RF-01..06 transmit safety, plus three Codex follow-ups (STOP NOW, Windows helper protocol 3, DM answers end with their session, STOP covers closing radios) | 2b519bd, b3c1952, 0d71225 |
| RAD-01..03, MET-11 receiver integrity | 181a628 |
| VER-01, VER-02 bench evidence | 706728c |
| MET-01, GUI-02 trial evidence and Map | 9d611ac |
| MET-02, MET-04, MET-09 fair comparisons (Fable), plus the Opus review fixes below | 69f7ee8, this commit |

Under review by Codex when this was written: 0d71225 (safety follow-up) and 69f7ee8 (fair comparisons). Apply its findings
before building on those areas.

## Next for Sonnet 5.5 medium (routine; no design decisions, no transmit-path changes)
Check each finding against current source first; one focused commit per group; offline test per fix; keep docs current.
1. **GUI-05..08** (GUI-04 done) (summaries in docs/audit/CODEX_REVIEW.md): cell details reuse the Map's filtered data; Replay hides the relative Time control; Lab antenna plot drops a node the new
   radio lacks; Reset filters resets only filter fields.
2. **PERF-01..03**: page or aggregate History; push Map time bounds and limits into the test-row query; bound MBTiles
   handles and retire Android copies.
3. **MET-07** (History counts samples per metric) and **MET-03** (missing RSSI is reception evidence, not "not heard").
4. Earlier routine list, still open: diagnostics export (no payloads, keys, positions or names), reconnect backoff jitter
   ±20 %, TCP wake bytes (confirm against the protocol first), doc mismatches, Lab leftovers.

## Not for Sonnet
- **COM-01..11** community upload consent and Sheets atomicity: Fable medium or Opus high (privacy, idempotency).
- **MET-05, MET-06, MET-08, MET-10, GUI-01, GUI-03, GUI-09**: Opus or Fable; they change what results claim.
- Anything in the transmit path (RadioClient permits, links, AbTesting send/stop, the Windows helper): Opus high only.
- Signing-key migration: needs the user's keys.

## Known limits to keep in mind
- Two radios on one app share the station position, so a Dual leader needs the user's per-run "side by side" confirmation.
  Per-radio GPS positions recorded on the same device are also treated as shared (conservative).
- Older firmware without hop_start, and MeshCore routed (non-flood) packets, never count as direct receptions.
- Logs without a recorded frequency drop out of two-radio scoring as "settings not known".

## Hardware day (user present; Opus 5.5 high or Sonnet 5.5 medium following the script)
docs/HARDWARE_SESSION.md, both radios on the same preset and frequency. Listen-only bench first; `--allow-tx` /
`--allow-config` only with the user's OK. New since the last session: rerun B3 (now matches real probe replies), B5 (arms B,
exact match), B8 (reports unknown settings), HV-82 (Windows Bluetooth helper protocol 3 STOP), settings Restore (B6).
Record every result in docs/HARDWARE_VALIDATION.md with date, firmware and hardware.

## External repos (licences checked)
- meshtastic/meshtastic-sdk: GPL-3.0-or-later. **Do not copy code.** Its docs/protocol.md is a source of protocol facts.
- darthnut/lorakeet: GPL-3.0, Python. Ideas only.
- Yeraze/meshmonitor: BSD-3-Clause; nothing worth porting yet.

## Codex findings kept in the Opus queue (reviewed 0d71225, 69f7ee8, f32aa88; 285 offline tests passed; not yet applied)
* `0d71225`: Windows BLE can still start a write before the helper processes STOP cancellation; older helpers lack native
  cancellation; turning DM replies off and on can reauthorize a queued reply in the same session; expiry and receiver identity
  still depend on the next tick. (Matters for Windows BLE transmit validation, HV-82.)
* `69f7ee8`: MET-02 can borrow a frequency across a retune or accept two CUSTOM configurations without comparing modem
  parameters. MET-09 can apply a current side-by-side confirmation to earlier data; tie confirmation to radio IDs and the
  interval it covers. (MET-04 passed for the original relay issue.)
* `f32aa88`: MeshCore direct receptions with an unknown or short-hash sender are still eligible for equipment grouping; keep
  them in descriptive counts and require an identified sender for a matched comparison.
