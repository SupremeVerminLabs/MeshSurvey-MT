# Sonnet queue checkpoint

Updated after each item (one commit per item, pushed, CI checked). If a session stops, resume at **Next**.

| Item | Status | Commit |
|---|---|---|
| GUI-04 | done | cfc5fc7 |
| GUI-05 | done | aa68483 |
| GUI-06 | done | 22e7e11 |
| GUI-07 | done | 73f068c |
| GUI-08 | done | (this commit) |
| PERF-01 | next | |

**Next after PERF-01:** PERF-02, PERF-03, PERF-01..03, MET-07, MET-03, then routine leftovers (see HANDOFF.md).
Environment note: no Gradle dependency cache offline; new tests are run with the standalone Kotlin compile (see CHANGELOG), full suite only in CI.
