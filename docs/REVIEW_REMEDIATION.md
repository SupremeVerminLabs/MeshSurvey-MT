# Independent code review remediation — queued (not started)

Recorded 2026-11-28 at the user's request, for a later development round. **Not started.** Each finding must be reproduced
against the then-current source before anything changes; no new features in that round.

## Brief (as given)
An independent source review identified several potential defects and implementation limitations. Review and reproduce each
finding against the latest repository before changing anything. Do not add new features during this development round.

1. Review the Android release-signing configuration. Prepare a migration to a privately controlled release key without
   unnecessarily losing existing user data.
2. Investigate null assertions in Health.paired(), particularly when one receiver has no comparable observations. Return
   insufficient evidence rather than throwing an exception.
3. Review PairCompare's time alignment. Clock disagreement must not silently produce inaccurate geographic or
   receiver-availability comparisons. Preserve uncertainty when the correct alignment cannot be established.
4. Audit configuration and protocol compatibility throughout PairCompare, EquipmentCompare and Health. Unknown or
   incompatible settings must not produce unsupported hardware-performance conclusions.
5. Remove any diagnostic fallback that treats a missing signal difference as a measured zero difference.
6. Review statistical sample requirements independently for each measurement metric.
7. Audit the GeoJSON importer for malformed files, invalid coordinates, unsupported units and incorrect interpretation of
   generic properties.
8. Review community upload consistency across interrupted spreadsheet operations. Add recovery tests for partially completed
   writes.
9. Review community aggregation terminology, including contributor counts, effective sample counts and approximate weighted
   medians.
10. Audit community privacy disclosures and contribution previews. Do not claim complete anonymity.
11. Verify that simulation provenance remains isolated across every import, export, aggregation and upload path.
12. Independently review all transmission safeguards. Keep unvalidated automated RF functions unavailable by default and do
    not weaken existing protections.
13. Review release gating so debugging artifacts cannot be mistaken for validated public releases.
14. Reconcile the README, PROJECT_STATUS.md, UNVERIFIED.md, compatibility documentation and actual implementation.

For each finding, report whether it was reproduced, the relevant source files, the correction if required, regression tests
added, and actual validation results. Do not accept these findings blindly: verify them against the current source first.
Preserve all existing working functionality and follow CLAUDE.md. No architectural rewrites, weakened tests, placeholders or
unrelated additions. The objective of this release is greater reliability and confidence in the existing functionality, not
a larger feature list.

## Notes for whoever picks this up (context, not conclusions)
* Item 12 overlaps features added 2026-11-28 (adaptive pings, beacon DM restart, observer DM answers, remote admin): these are
  user-started or opt-in today; the review must decide what "unavailable by default" means for each, with the user.
* Item 13: CI builds every push as `0.1.<run>`; tagged `v*` runs make releases. The APK is signed with a public test key.
* Item 8: the sheet script batches writes per part; withdrawal rewrites the `cells` tab (clear + set) — a partial-write case.
* Result cards (Results.pair / Results.survey) use PairCompare output, so items 2–6 affect them too.
