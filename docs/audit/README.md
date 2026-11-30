# Independent audit (Codex), baseline 277a5ce

Reports as received from the maintainer on 2026-11-30, in two parts. `CODEX_REVIEW.md` has RF, RAD-01 to RAD-06, DAT,
MET-01, MET-11, REL, VER, DOC, GUI-10 to GUI-12 and COM-12. Still missing: MET-02 to MET-10, GUI-01 to GUI-09, COM-01 to
COM-11, PERF-01 to PERF-03. `CHECKPOINT.md` was not supplied as a file.
Findings are not accepted as fact: each is checked against the source before it is fixed.

## Status

| IDs | Status | Where |
|---|---|---|
| RF-01 to RF-06 | Confirmed in source and fixed with offline regression tests (2026-11-30). Not hardware tested. | docs/CHANGELOG.md, `TransmitSafetyTest`, `StreamWriterPermitTest` |
| RAD-01 to RAD-03, MET-11 | Confirmed in source and fixed with offline regression tests (2026-11-30). Existing data not cleaned; track fix provenance deferred. Not hardware tested. | docs/CHANGELOG.md, `ReceiverIntegrityTest` |
| VER-01 | Confirmed in source and fixed with offline regression tests (2026-11-30): B3 counts only a reply that can answer the probe; fallback-only is INFO. Not hardware tested. | docs/CHANGELOG.md, `BenchEvidenceTest` |
| VER-02 | Confirmed in source and fixed with offline regression tests (2026-11-30): B is armed, a reception must match session, sequence, packet id and sender; refusal, ACK and reception at B are separate. Not hardware tested. | docs/CHANGELOG.md, `BenchEvidenceTest` |
| everything else | Not yet checked | CODEX_REMEDIATION_PLAN.md |
