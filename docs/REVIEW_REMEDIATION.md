# Independent code review remediation — first pass done 2026-11-28 (medium effort); higher-effort pass pending

Recorded 2026-11-28. A first, partial pass was made the same day (status table below); a higher-effort review pass is to follow. Each finding must be reproduced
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

## Status after the first pass (2026-11-28)
Validation = `tools/verify-core.sh` (182 tests) locally, plus CI (Gradle core tests incl. desktop-only tests, Android + Windows
builds, rendered screens). "Reproduced" means a test failed (or crashed) on the code before the fix.

| # | Finding | Reproduced? | Files | Correction | Regression test | Status |
|---|---|---|---|---|---|---|
| 1 | Android release signing | Confirmed by inspection: APK signed with a public test key | androidApp/build.gradle.kts, .github/workflows/build.yml | Release APKs sign with a private key from GitHub Actions secrets; debug keeps the test key; tagged builds fail without the key; CI prints the signing fingerprint | CI run #166 on `android-release-signing`: release APK signed with a private key, debug with the test key (log fingerprints) | **Fixed in CI, not yet on a device.** One-time uninstall needed when moving a phone from the test key (export data first). Windows MSI is still not code-signed. See docs/SIGNING.md |
| 2 | Null assertions in Health.paired() | **Yes** — NullPointerException when one receiver has ≥ 50 comparable packets and the other none | analysis/Health.kt | Returns an "insufficient" finding | RemediationTest.pairedHealthWithOneSidedDataIsInsufficientNotACrash | Fixed |
| 3 | PairCompare time alignment | **Yes** (2026-12-10) — one-sided packets were checked against the other receiver's logging windows, settings and track in their own clock: with the phone clock 60 s ahead, a reference-only packet was placed about 6 track points off and a packet heard after the mobile stopped logging was counted as missed | analysis/PairCompare.kt | The measured offset (median over matched packets, already reported as clock skew) converts each one-sided time to the other receiver's clock; no matched packets: clocks taken as agreeing, offset reported as unknown (as before) | ComparisonFairnessTest.referenceOnlyPacketsArePlacedOnTheMobileTrackInTheMobilesOwnClock, …aPacketAfterTheMobileStoppedLoggingIsNotCountedAsMissed | Fixed (branch pair-clock-skew). Dual's chart still plots one-sided points on the observing radio's clock (two radios on one phone share a clock) |
| 4 | Config/protocol compatibility in PairCompare, EquipmentCompare, Health | **Yes** (2026-12-11) — EquipmentCompare matched receptions across presets and unknown settings (only a warning), so Health.historical reported a 6 dB "decline" across a preset change; Health.solo pooled presets when judging per-sender variability. PairCompare already excluded different and unknown settings (MET-02) | analysis/EquipmentCompare.kt, analysis/Health.kt | Strata are place + sender + settings (preset, region, frequency to 10 kHz, missing values taken from the reception's session); unknown preset or frequency left out; counts of left-out receptions reported as limits; solo variability per sender and setting | RemediationTest.equipmentComparisonDoesNotMatchReceptionsOnDifferentPresets, …LeavesOutReceptionsWithUnknownSettings, …TakesMissingSettingsFromTheReceptionsOwnSession, historicalHealthReportsNoTrendAcrossAPresetChange, soloVariabilityIsMeasuredWithinOneRadioSetting | Fixed (branch review-4-settings). Protocol needs no separate key: MeshCore presets are labelled "MC freq/BW/SF" (RadioClient), never equal to a Meshtastic preset |
| 5 | Missing difference treated as 0 dB | **Yes** — Health.historical reported "Reception unchanged" when no metric was present in both surveys | analysis/Health.kt | Returns "No signal difference could be measured" (insufficient) | RemediationTest.missingDifferenceIsNotReadAsZero | Fixed (other `?: 0` fallbacks in analysis/ not yet audited) |
| 6 | Per-metric sample requirements | Not reviewed in this pass | analysis/* | – | – | **Open** |
| 7 | GeoJSON importer | **Yes** — malformed points threw IllegalArgumentException; generic `value` was read as dBm; no coordinate or dBm range checks | map/Prediction.kt | Malformed rings dropped, coordinates and dBm range checked, `value` no longer accepted | RemediationTest.geoJsonImporterRejectsMalformedAndGenericInput | Fixed |
| 8 | Community upload consistency on interrupted writes | Not reviewed in this pass | tools/community/Code.gs | – | – | **Open** (withdrawal rewrites the cells tab: clear + set) |
| 9 | Aggregation terminology | **Yes** (2026-12-11) — the docs called the weighted, capped `n` a "trusted count", `contributors` counts sessions, not people, and the medians are weighted medians of per-row medians without interpolation; none of this was stated | tools/community/Code.gs, docs/COMMUNITY.md, community/Community.kt, community/Contributions.kt | Wording only: `n` = effective receptions, `contributors` = contributed sessions, medians = approximate weighted medians, in the script, COMMUNITY.md and the app's model (`CommunityCell.sessions`). Wire field names unchanged, because the app and the community server share the schema | none (no behaviour change); script test.js and core tests still pass | Fixed for the sheet script and the app (branch review-9-terms). The community server's source is not in this repo, so its own wording is not checked |
| 10 | Privacy disclosures | Partly done earlier the same day ("pseudonymous", Google sees IPs) | CommunityUi.kt, COMMUNITY.md, README | Wording changed earlier | – | Review previews in the higher-effort pass |
| 11 | Simulation isolation | Existing SimulationIsolationTest; new Lab/Results code reads only the active engine's store (simulated radios use a separate database) | – | – | existing | Not re-audited end to end |
| 12 | Transmission safeguards | Design issue confirmed: adaptive pings, beacon + DM restart, observer DM answers and remote admin were available without hardware validation | engine/Station.kt (SharedState.experimentalTx), abtest/AbTesting.kt, admin/RemoteAdmin.kt, engine/SurveyEngine.kt | Gated in core behind "Experimental transmit features" (Lab tab), **off by default**; RX-only still blocks all | AdaptiveEngineTest.experimentalTransmitFeaturesAreOffByDefault | Fixed (existing safeguards unchanged) |
| 13 | Release gating | Confirmed: push builds were named like releases (MeshSurvey-Lite-0.1.N.msi) | .github/workflows/build.yml | Push builds now end in `-dev-untested`; tagged releases unchanged | CI | Fixed (signing: see 1) |
| 14 | Docs vs implementation | Partly: CHANGELOG/PROJECT_STATUS/UNVERIFIED updated for this round | docs | – | – | **Open**: full reconciliation in the higher-effort pass |
