# Sonnet queue checkpoint

Updated after each item (one commit per item, pushed, CI checked). If a session stops, resume at **Next**.

| Item | Status | Commit |
|---|---|---|
| GUI-04 | done | cfc5fc7 |
| GUI-05 | done | aa68483 |
| GUI-06 | done | 22e7e11 |
| GUI-07 | done | 73f068c |
| GUI-08 | done | 83faa4f + fd6c238 (smart-cast fix; CI green) |
| MET-07 | done | 67a269e |
| MET-03 | done | (this commit) |
| Routine leftovers | next | |
| PERF-01..03 | paused: needs effort decision, see below | |

**Next:** routine leftovers (PERF-01..03 pending the effort decision), PERF-01..03, MET-07, MET-03, then routine leftovers (see HANDOFF.md).
Environment note: no Gradle dependency cache offline; new tests are run with the standalone Kotlin compile (see CHANGELOG), full suite only in CI. Better offline check (2026-11-30): /tmp/fio/full.sh compiles all of core with the Gradle-bundled Kotlin compiler and runs the shim runner; tests needing SQLite cannot run there (151 others pass).

PERF-01..03 are rated Sonnet *high* with measurement on 10k/200k-row stores in CODEX_REMEDIATION_PLAN.md (batch 12); the handoff said medium. Confirm the setting before starting. MET-07 and MET-03 are the smaller items and could go first.
