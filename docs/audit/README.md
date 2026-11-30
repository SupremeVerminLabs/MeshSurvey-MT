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
| VER-01 | Confirmed in source (bench B3 counts any frame from the radio as a heartbeat answer). Not fixed yet. | HARDWARE_VALIDATION.md note |
| VER-02 | Plausible from the earlier bench code (B5 matched B's row by destination only); not yet re-checked against current code. | |
| everything else | Not yet checked | CODEX_REMEDIATION_PLAN.md |
