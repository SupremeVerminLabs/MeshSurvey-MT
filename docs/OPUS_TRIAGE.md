# What to hold for the next Opus run (triage 2026-12-01)

Sources: docs/audit/README.md (status), docs/HANDOFF.md (Opus queue), docs/audit/CODEX_REVIEW.md (one-line summaries),
docs/MESHMAPPER_COMPARISON.md. Resolved findings stay resolved unless new evidence appears. Items marked *summary only* were
**not** re-checked against source in this triage (only COM-03 and COM-10 were, because the community work touched them).

## Short answers
* **Passive first hardware session:** nothing needs Opus first. The listen-only path has no open transmit item and no open
  receiver-integrity item. Remaining risk there is hardware-only (see CHECKPOINT.md) and the MeshCore items in MESHMAPPER_COMPARISON.md.
* **Active transmit testing:** batch 1 must be done first if Windows Bluetooth is the transmit link.
* **Trustworthy A/B verdicts:** batch 2 must be done first; until then treat A/B and equipment verdicts as indicative.
* Opus can wait for the first passive results.

## Closed in this run (do not reopen without new evidence)
COM-10 (map cache and `since` per endpoint) and the auto-upload part of COM-03 (permission names its destination; sessions that
ended before the permission was given are not sent automatically). Offline tests: `CommunityTest`; CI green on `bfc35c0`.
Still open under COM-03: *imported sessions are already excluded (LOCAL_RF only); the explicit-approval step for a bulk backlog
upload by hand is not built.*
**Update 2026-12-01 (Opus batch 1):** uploads are manual-only (no automatic upload, no background retry; saved permissions kept,
unused). COM-01 fixed (resume rechecks privacy). COM-02 addressed in the UI (shared settings state). COM-08 cannot occur while
manual-only. See CHANGELOG.

**Ultrareview of `27a4577..e6eeabe` (2026-12-01):** findings 1–4 fixed in Community batch 2 (see CHANGELOG): false resume
refusals, Withdraw for partial/failed uploads (closes the partial half of COM-07; deleted sessions still open), no unsafe restart
after a blocked resume, stale "will resume" text. Still open: **#5 consent cleanup** (an old auto-upload permission is shown as
kept but has no revoke control; it would become active again if `AUTOMATIC_UPLOADS_ENABLED` were turned back on; fix with a Revoke
action or by clearing it on upgrade). **#6 Android device follow-up** (Android 14+: Location switched on from quick settings does not
re-plan the foreground service, so screen-off phone positions stay off until the next `onStart`; needs a provider/mode-change
receiver and a device check). **#7 deferred** (re-selecting phone GPS restarts the foreground service twice).

## Batch 1: transmit safeguards (Opus high; touches RadioClient permits, links, Windows helper)
| Item | Priority | Evidence | Why Opus | Blocks | Closes when |
|---|---|---|---|---|---|
| Windows BLE write can start before the helper processes STOP | P1 | `0d71225` review; `HelperBle.kt` queue, `meshsurvey-ble.cpp` | Transmit path; native helper protocol | Active tests over Windows BLE; HV-82 | Test where STOP arrives while a write is in flight shows no radiating write after STOP; HV-82 passes on hardware |
| Older helpers lack native cancellation | P1 | same | Protocol-version policy | same | Older helper refused for radiating sends, or documented limit |
| DM reply off/on re-authorises a queued reply in the same session | P2 | `0d71225` review; `TransmitSafety` | Authorisation model | Active DM tests | Test: off then on does not revive a queued reply |
| Expiry and receiver identity depend on the next tick | P2 | same | Permit semantics | Active tests | Permit checks expiry and identity at write time |
Plus, from the original list: transmit cancellation / airtime safeguards (review RF-01 coverage of the Android BLE and TCP queues
against the Windows fix), configuration restoration (B6, hardware), Windows BLE STOP (HV-82).

## Batch 2: comparison and evidence validity (Opus high; changes what results claim)
| Item | Priority | Evidence | Blocks | Closes when |
|---|---|---|---|---|
| MET-02: frequency borrowed across a retune; two CUSTOM configs not compared on modem parameters | P1 | `69f7ee8` review | A/B verdicts | Test: retune mid-session and two CUSTOM configs give "settings differ/unknown" |
| MET-09: side-by-side confirmation applies to earlier data | P1 | same | A/B and equipment winners | Confirmation stored with radio IDs and interval; test |
| Direct-only trial eligibility; B's logging window and origin matching | P1 | `CODEX_CHECKUP_cfc5fc7.md` (**not in the repo: user to attach**) | A/B verdicts | Test per the checkup's cases |
| MeshCore direct receptions with unknown or short-hash sender eligible for grouping | P2 | `f32aa88` review; `ReceptionLogger.onMeshCore`, `MeshCoreIds` | MeshCore equipment comparison (not passive logging) | Descriptive counts kept; matched comparison needs an identified sender |
| MET-05 (RSSI interval on an SNR change), MET-06 (RF Health no production caller), MET-08 (site scout visits), MET-10 (GeoJSON ring roles) | P3 | CODEX_REVIEW.md, *summary only* | Not first session | Each verified against source, then fixed or closed |
| GUI-01 (map refresh watches old receiver); GUI-03 (Android fixed-reference confirmation does not change GPS source) | P3 | *summary only* | GUI-03 touches A/B reference position, so decide with MET-09 | Verified, fixed or action hidden |
| MQTT contamination (data arriving via MQTT counted as local RF) | P2 | not in any file with a code reference: Opus to locate | Passive data trust if MQTT is enabled on the radio | Evidence located; test that MQTT-origin packets are not local RF receptions |
| MeshCore sender identity (1-byte hashes ambiguous) | P2 | `MeshCoreIds`, same as above | MeshCore comparisons | Folded into the MeshCore row above |

## Batch 3: community consent and server (Opus high or Fable medium)
| Item | Priority | Evidence | Why Opus | Blocks | Closes when |
|---|---|---|---|---|---|
| COM-01 retry sends frozen rows newer privacy settings may exclude | P1 | CODEX_REVIEW.md; `Contributions.upload` resends frozen parts | Privacy and idempotency | Any contribution after zones change | Resume revalidates approval against current zones; test |
| COM-02 zone editor can overwrite newer settings and re-enable auto-upload | P1 | `ZoneEditor(model) { s = it }` in `CommunityUi.kt`; *summary only, plausible* | Settings race | Same | Test: zone edit never changes upload permission |
| COM-04 historical upload can expose another owned radio's full ID | P2 | `ownNodes()` uses connected radios only | Privacy | Same | Ownership persisted or IDs masked; test |
| COM-07 withdrawal UI lost for partial or deleted sessions | P2 | *summary only* | Consent/withdrawal | Same | Receipts listed independent of local sessions |
| COM-08 terminal rejection retried every minute | P2 | `Contributions.fail`/`autoCandidates` | Retry semantics | Auto-upload | Terminal vs scheduled failures; test |
| COM-05, 06, 09 (server half), 11, 12 | P1 for first community uploads at scale | The legacy sheet (`tools/community/Code.gs`); **the D1 Worker source is not in this repo** | Server atomicity and quotas | Community uploads from many devices | **User to add the Worker source (or say it is audited elsewhere).** Then interruption tests per write |
| COM-09 client half | P2 | `Contributions.parseReply` trusts `ok` | Receipt validation | Same | Identity and totals validated |
Migration cases **not** verified this run (need Opus review, no known failure): see "Open migration cases" in CHECKPOINT.md.

## Not Opus (assigned elsewhere)
| Item | Owner |
|---|---|
| MM-01 MeshCore over Android Bluetooth (new Nordic UART link) | Sonnet medium with a radio present |
| MM-02 probe check, MM-03 noise floor (safeguard change: ask), MM-04..07 | Physical test, then Sonnet |
| GUI-09 accessibility names and targets | Ordinary backlog (Sonnet) |
| PERF-01 dense-week memory; diagnostics export; reconnect jitter ±20 %; TCP wake bytes; doc mismatches; Lab leftovers | Ordinary backlog (user present for the reconnect and TCP items) |
| Android Save/Open callback loss on non-rotation activity recreation | Ordinary backlog (separate lifecycle issue) |
| GPS provenance of the track (RAD), Android background reliability, BLE reconnect behaviour | Physical testing first; upstream's flap guard (`reconnect_flap_guard.dart`) and background policy are references |
| Signing-key migration | User's keys |

## Ready-to-paste prompt for ONE Opus run
```
You are Opus 5.5 high, continuing MeshSurvey-MT (github.com/SupremeVerminLabs/MeshSurvey-MT, main). Read docs/CHECKPOINT.md,
docs/OPUS_TRIAGE.md, docs/HANDOFF.md, docs/audit/README.md and docs/MESHMAPPER_COMPARISON.md first. Passive-first stays: never
weaken a transmit safeguard without asking; no hardware or radio tests in my absence; no live-endpoint contact; simulated data is
never uploaded; no telemetry; no secrets in commits. Verify each finding against current source before changing anything, one
focused commit per group, a failing test first for each fix, docs current, no claim of a test or build result you did not run
(offline harness limits are in CHECKPOINT.md; CI is the full check). Push to main is authorised; check CI after each push.
Order of work:
1. Batch 1 (transmit): Windows BLE write-before-STOP, older helpers without cancellation, DM reply off/on reauthorisation,
   expiry and receiver identity at write time. Also review RF-01 coverage of the Android BLE and TCP queues.
2. Batch 2 (evidence): MET-02 retune and CUSTOM modem parameters; MET-09 confirmation bound to radio IDs and interval; direct-only
   trial eligibility and B's window/origin matching (I will attach CODEX_CHECKUP_cfc5fc7.md); MeshCore unknown/short-hash sender
   eligibility; locate and fix MQTT contamination if real; then MET-05/06/08/10 and GUI-01/03 if verified.
3. Batch 3 (community): COM-01, COM-02, COM-04, COM-07, COM-08, COM-09 client half. Server-side COM-05/06/09/11/12 only if I have
   attached the D1 Worker source. Review the "Open migration cases" in CHECKPOINT.md.
Stop after each batch with: commits, tests added (RED seen), CI state, and anything that now needs a radio. Do not start batch N+1
if batch N left a failing test. End with an updated CHECKPOINT.md and a list of hardware checks the changes created.
```
