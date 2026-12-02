# Independent audit (Codex), baseline 277a5ce

Reports as received from the maintainer on 2026-11-30, in three parts. `CODEX_REVIEW.md` has RF, RAD-01 to RAD-06, DAT,
MET-01, MET-11, REL, VER, DOC, GUI-10 to GUI-12 and COM-12 in full. MET-02 to MET-10, GUI-01 to GUI-09, COM-01 to COM-11 and
PERF-01 to PERF-03 arrived later as one-line summaries (in `CODEX_REVIEW.md` where the gap was) and are backlog.
`CHECKPOINT.md` was not supplied as a file.
Findings are not accepted as fact: each is checked against the source before it is fixed.

## Status

| IDs | Status | Where |
|---|---|---|
| RF-01 to RF-06 | Confirmed in source and fixed with offline regression tests (2026-11-30). Codex review of 2b519bd found two RF-01 gaps (Windows Bluetooth helper queue, STOP NOW), fixed in b3c1952. Not hardware tested. | docs/CHANGELOG.md, `TransmitSafetyTest`, `StreamWriterPermitTest` |
| RAD-01 to RAD-03, MET-11 | Confirmed in source and fixed with offline regression tests (2026-11-30). Existing data not cleaned; track fix provenance deferred. Not hardware tested. | docs/CHANGELOG.md, `ReceiverIntegrityTest` |
| RF-01 follow-up (Codex review of 706728c and b3c1952) | Three items fixed with offline regressions (2026-11-30): Windows helper protocol 3 cancels the command it holds; queued DM answers end with their reference session; station STOP includes radios in deferred disconnect. Native helper compiled by CI only; not run on Windows Bluetooth (HV-82). STOP NOW and B5 had passed review. | docs/CHANGELOG.md, `HelperBleTest`, `TransmitSafetyTest` |
| MET-01, GUI-02 | Confirmed in source and fixed with offline regression tests (2026-11-30): one per-send evidence table from B's radio (windows and reference sessions) for Results, Compare and Map; direct-only rate and minimum use only trials B observed. Not hardware tested. | docs/CHANGELOG.md, `TrialEvidenceTest` |
| MET-02, MET-04, MET-09 | Confirmed in source and fixed with offline regression tests (2026-11-30): comparative scoring needs verified equal preset and frequency (unknown kept apart from mismatch); equipment RSSI/SNR comparisons use known direct receptions; an equipment winner needs independent co-location evidence or per-run confirmation. Not hardware tested. | docs/CHANGELOG.md, `ComparisonFairnessTest` |
| VER-01 | Confirmed in source and fixed with offline regression tests (2026-11-30): B3 counts only a reply that can answer the probe; fallback-only is INFO. Not hardware tested. | docs/CHANGELOG.md, `BenchEvidenceTest` |
| VER-02 | Confirmed in source and fixed with offline regression tests (2026-11-30): B is armed, a reception must match session, sequence, packet id and sender; refusal, ACK and reception at B are separate. Not hardware tested. | docs/CHANGELOG.md, `BenchEvidenceTest` |
| GUI-04 | Confirmed and fixed (2026-11-30): `FileIo` reports save/open/MBTiles copy success only after write and close; failures shown to the user. `SafeFileIoTest`. Not device tested. | docs/CHANGELOG.md |
| GUI-05 | Confirmed and fixed (2026-11-30): cell dialog shows the map's own cell and loaded receptions. `CellDetailTest`. UI wiring compiled by CI only. | docs/CHANGELOG.md |
| GUI-06 | Confirmed and fixed (2026-11-30): replay window shown instead of the unused relative Time control. `MapTimeTest`. UI wiring compiled by CI only. | docs/CHANGELOG.md |
| GUI-07 | Confirmed and fixed (2026-11-30): per-receiver selection, no throw when the node is absent. `LabSelectionTest`. UI wiring compiled by CI only. | docs/CHANGELOG.md |
| GUI-08 | Confirmed and fixed (2026-11-30): reset clears filter fields only. `MapFilterResetTest`. UI wiring compiled by CI only. | docs/CHANGELOG.md |
| PERF-02, PERF-03, PERF-01 (paged) | Done by Codex and reviewed (2026-11-30): bounded Map test queries, one MBTiles handle, History in seven-day pages. CI green; device and large-database measurement not run. | docs/audit/CODEX_FOLLOWUP_HANDOFF.md |
| MET-07 | Confirmed and fixed in `Results.survey` (2026-11-30): verdict needs 20 SNR samples; RSSI-only is not "nothing heard". `ResultsTest`. | docs/CHANGELOG.md |
| MET-03 | Confirmed and fixed (2026-11-30): a reception without RSSI is "heard, no RSSI to compare", not "passed through, not heard". `PredictionTest`. | docs/CHANGELOG.md |
| COM-10, COM-03 (auto-upload part) | Fixed (2026-12-01) with the community-default change: map cache and `since` per endpoint; the automatic-upload permission names its destination and sends only sessions that finish after it was given. `CommunityTest`; CI green. Bulk backlog approval by hand not built. | docs/CHANGELOG.md, docs/OPUS_TRIAGE.md |
| IND-01 (independent audit, `CODEX_INDEPENDENT_AUDIT.md`) | Confirmed in source and fixed (2026-12-01): the desktop app takes an OS lock on `<data folder>/meshsurvey.lock` before opening the database; a second copy is refused with a message and exits without touching the store. `DataDirLockTest` (child-process holder, kill, exit, other folder, path alias). Windows CI launches the installed app three times (refused second launch, start after kill). | docs/CHANGELOG.md, docs/CHECKPOINT.md |
| IND-02, IND-06 | Confirmed in source and fixed (2026-12-01): service types follow GPS source and permissions (`BackgroundPlan`), the service reports Running/Failed/stopped and the UI shows it with Retry; write statements closed. `BackgroundPlanTest`. Android code compiled by CI only; not run on a device or emulator. | docs/CHANGELOG.md |
| COM-01, COM-02, COM-08 (manual-only) | COM-01 fixed (2026-12-01): a resumed upload is checked against current zones, flagged and equipment choices before anything is sent; blocked resumes keep receipt and token. COM-02: one shared settings state in the UI (compiled by CI only). COM-08 (terminal rejection retried every minute) cannot occur while uploads are manual-only; still open if automatic uploads return. `CommunityTest`. | docs/CHANGELOG.md |
| IND-03 to IND-05, IND-07 | Received 2026-12-01; later passes (docs/CHECKPOINT.md) | CODEX_INDEPENDENT_AUDIT.md |
| MET-05, MET-06, MET-08, MET-10, GUI-01, GUI-03, GUI-09, COM-01, COM-02, COM-04 to COM-09, COM-11, PERF-01 (dense week open) | Backlog: summaries only, not yet checked against current source | CODEX_REVIEW.md (summaries), CODEX_REMEDIATION_PLAN.md |
| everything else | Not yet checked | CODEX_REMEDIATION_PLAN.md |
