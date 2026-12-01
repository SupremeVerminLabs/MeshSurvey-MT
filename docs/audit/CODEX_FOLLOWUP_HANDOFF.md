# Codex follow-up handoff

The original changes are on `review/codex-followups` at `3086b9f`, based on `788763e`. The review corrections are prepared locally on `codex/review-follow-up`.

## History review

- The complete UI wiring is in [HistoryScreen.kt](../../ui/src/commonMain/kotlin/meshsurvey/ui/HistoryScreen.kt). Its effect calls `store.historyPage` with the current cursor and the platform's local calendar functions. The “Load older days” button passes the exclusive cursor back into that effect and appends the result to the days already shown.
- [Platform.kt](../../ui/src/commonMain/kotlin/meshsurvey/ui/Platform.kt) declares the calendar function. Android and desktop both delegate to [JvmSupport.kt](../../ui/src/jvmShared/kotlin/meshsurvey/ui/JvmSupport.kt). The implementation subtracts calendar days in the system time zone:

```kotlin
val zone = java.time.ZoneId.systemDefault()
return java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().minusDays(daysBack)
    .atStartOfDay(zone).toInstant().toEpochMilli()
```

- [HistoryTest.kt](../../core/src/commonTest/kotlin/meshsurvey/core/HistoryTest.kt) covers the 200,000 older-row fixture and the exclusive cursor.
- [HistoryClockChangeTest.kt](../../core/src/desktopTest/kotlin/meshsurvey/core/HistoryClockChangeTest.kt) compares every paged day with the original full-input calculation over a simulated survey spanning the Los Angeles fall-back transition. It checks 25 receptions and 25 track points on the 25-hour day.
- PERF-01 still has a dense-week memory case. Each page loads every row in its calendar range to preserve complete daily totals, place samples, and replay ranges.

## Additional performance changes

- `667457c` pushes Map test selection into SQLite with time bounds, indices, and limits. It keeps chronological display order, shows a notice if the 50,000 transmit-row cap is reached, and keeps up to 5,000 positioned ping-sender rows. The cap applies to the Map only. The Map receiver selector retains its original scope and does not filter either test layer.
- `d42ea03` bounds the shared MBTiles cache to one open database and synchronizes reads with retirement. Android Settings can remove inactive private copies with confirmation. Original documents and the active copy are preserved.

The direct-only trial eligibility and transmit-safety findings are outside this branch.

## Review follow-ups

- **Applied here:** the Map's two test layers no longer use the receiver selector (time bounds and caps stay), the tile cache change, and the cleanup of the first review's receiver-filter wording. **Not applied here:** the parts of the next sentence that change the reference controller and bundle import; the pasted patch began partway through its first part, so those hunks were not available (the reference controller already stores the packet destination in `TestRx.toNode`).
- The reference controller stores the packet destination in `TestRx.toNode`. It checks that destination against the local node when the local identity is known. Bundle import restores the saved destination and leaves sender coordinates empty. The Map keeps both test layers independent of the receiver selector, with time bounds and caps applied in SQLite.
- The Android manifest handles ordinary rotation as an in-place configuration change. Other activity recreation can still cancel the result callback for a document operation in progress.
- The tile cache remembers a failed open until the source is retired, and compares canonical paths before closing a handle for deletion.

## Verification and branch import

Codex reports that on its own branch the full core suite passed locally with 321 tests, zero failures, and zero skips. Desktop and Android debug Kotlin compilation passed. The MBTiles test holds a SQLite read open, requests a source switch, and checks that both reads succeed and the first handle closes. Android copy cleanup was inspected in source and compiled. Device testing and GitHub CI remain unverified.
