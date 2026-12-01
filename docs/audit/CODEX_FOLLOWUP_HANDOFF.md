# Codex follow-up handoff

The review branch is `codex/follow-up-fixes`. It is based on `788763e` and contains the original six UI follow-ups, the History paging patch, two more performance fixes, and the History clock-change regression. The branch is local until published.

## History review

- The complete UI wiring is in [HistoryScreen.kt](../ui/src/commonMain/kotlin/meshsurvey/ui/HistoryScreen.kt). Its effect calls `store.historyPage` with the current cursor and the platform's local calendar functions. The “Load older days” button passes the exclusive cursor back into that effect and appends the result to the days already shown.
- [Platform.kt](../ui/src/commonMain/kotlin/meshsurvey/ui/Platform.kt) declares the calendar function. Android and desktop both delegate to [JvmSupport.kt](../ui/src/jvmShared/kotlin/meshsurvey/ui/JvmSupport.kt). The implementation subtracts calendar days in the system time zone:

```kotlin
val zone = java.time.ZoneId.systemDefault()
return java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().minusDays(daysBack)
    .atStartOfDay(zone).toInstant().toEpochMilli()
```

- [HistoryTest.kt](../core/src/commonTest/kotlin/meshsurvey/core/HistoryTest.kt) covers the 200,000 older-row fixture and the exclusive cursor.
- [HistoryClockChangeTest.kt](../core/src/desktopTest/kotlin/meshsurvey/core/HistoryClockChangeTest.kt) compares every paged day with the original full-input calculation over a simulated survey spanning the Los Angeles fall-back transition. It checks 25 receptions and 25 track points on the 25-hour day.
- PERF-01 still has a dense-week memory case. Each page loads every row in its calendar range to preserve complete daily totals, place samples, and replay ranges.

## Additional performance changes

- `667457c` pushes Map test selection into SQLite with time bounds and indices, receiver selection, and limits. It keeps chronological display order, shows a notice if the 50,000 transmit-row cap is reached, and keeps up to 5,000 positioned ping-sender rows. The cap applies to the Map only.
- `d42ea03` bounds the shared MBTiles cache to one open database and synchronizes reads with retirement. Android Settings can remove inactive private copies with confirmation. Original documents and the active copy are preserved.

The direct-only trial eligibility and transmit-safety findings are outside this branch.

## Verification and branch import

The full core suite passed locally with 320 tests, zero failures, and zero skips. Desktop and Android debug Kotlin compilation passed. The MBTiles test holds a SQLite read open, requests a source switch, and checks that both reads succeed and the first handle closes. Android copy cleanup was inspected in source and compiled. Device testing and GitHub CI remain unverified.

With the complete Git bundle available in a checkout containing `788763e`, import the branch and open this file:

```sh
git fetch /path/to/MeshSurvey-codex-review.bundle refs/heads/codex/follow-up-fixes:refs/heads/review/codex-followups
git switch review/codex-followups
```
