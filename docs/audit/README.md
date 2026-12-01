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
| RF-01 follow-up, still open (Codex review of 706728c and b3c1952) | (1) Windows Bluetooth: one "tx" can still wait inside the native helper and be written after STOP; b3c1952 holds the rest in the app but not that one. (2) Reference-session (B side) DM answers: not yet cancelled the same way. (3) Station STOP while a radio's disconnect is deferred: not yet covered. STOP NOW and B5 passed review. Next safety batch; listen-only checks may proceed. | this file |
| MET-01, GUI-02 | Confirmed in source and fixed with offline regression tests (2026-11-30): one per-send evidence table from B's radio (windows and reference sessions) for Results, Compare and Map; direct-only rate and minimum use only trials B observed. Not hardware tested. | docs/CHANGELOG.md, `TrialEvidenceTest` |
| VER-01 | Confirmed in source and fixed with offline regression tests (2026-11-30): B3 counts only a reply that can answer the probe; fallback-only is INFO. Not hardware tested. | docs/CHANGELOG.md, `BenchEvidenceTest` |
| VER-02 | Confirmed in source and fixed with offline regression tests (2026-11-30): B is armed, a reception must match session, sequence, packet id and sender; refusal, ACK and reception at B are separate. Not hardware tested. | docs/CHANGELOG.md, `BenchEvidenceTest` |
| MET-02 to MET-10, GUI-01, GUI-03 to GUI-09, COM-01 to COM-11, PERF-01 to PERF-03 | Backlog: summaries only, not yet checked against current source | CODEX_REVIEW.md (summaries), CODEX_REMEDIATION_PLAN.md |
| everything else | Not yet checked | CODEX_REMEDIATION_PLAN.md |
