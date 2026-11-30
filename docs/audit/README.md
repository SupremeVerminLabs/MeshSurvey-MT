# Independent audit (Codex), baseline 277a5ce

Reports as received from the maintainer on 2026-11-30. `CODEX_REVIEW.md` arrived truncated after the MET-01 section
(MET-02 onward, GUI-, PERF-, REL-, VER- and DOC- details are missing here); `CHECKPOINT.md` was not supplied as a file.
Findings are not accepted as fact: each is checked against the source before it is fixed.

## Status

| IDs | Status | Where |
|---|---|---|
| RF-01 to RF-06 | Confirmed in source and fixed with offline regression tests (2026-11-30). Not hardware tested. | docs/CHANGELOG.md, `TransmitSafetyTest`, `StreamWriterPermitTest` |
| VER-01 | Confirmed in source (bench B3 counts any frame from the radio as a heartbeat answer). Not fixed yet. | HARDWARE_VALIDATION.md note |
| everything else | Not yet checked | CODEX_REMEDIATION_PLAN.md |
