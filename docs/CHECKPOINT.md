# Sonnet queue checkpoint

Updated after each item (one commit per item, pushed, CI checked). If a session stops, resume at **Next**.

| Item | Status | Commit |
|---|---|---|
| GUI-04 | done | cfc5fc7 |
| GUI-05 | done | aa68483 |
| GUI-06 | done | 22e7e11 |
| GUI-07 | done | 73f068c |
| GUI-08 | done | 83faa4f + fd6c238 (smart-cast fix; CI green) |
| PERF-01 | next (paused: needs effort decision, see below) | |

**Next after PERF-01:** PERF-02, PERF-03, PERF-01..03, MET-07, MET-03, then routine leftovers (see HANDOFF.md).
Environment note: no Gradle dependency cache offline; new tests are run with the standalone Kotlin compile (see CHANGELOG), full suite only in CI.

PERF-01..03 are rated Sonnet *high* with measurement on 10k/200k-row stores in CODEX_REMEDIATION_PLAN.md (batch 12); the handoff said medium. Confirm the setting before starting. MET-07 and MET-03 are the smaller items and could go first.
