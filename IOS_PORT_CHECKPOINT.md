# iOS port checkpoint

Branch `experimental/ios-port` starts at `867e2a59c169bb38e57fc41b41c19712a97dfd72` on `main`. No `CLAUDE.md` or `AGENTS.md` was present at that revision.

## Foundation

Added host-gated Kotlin iOS targets, Apple SQLite integration, a UIKit host with a static Compose framework, and macOS CI under `.github/workflows/ios-experimental.yml`. The first host displays a launch placeholder while the native services are implemented. Baseline local community tests passed. Apple verification requires the macOS workflow.

## Passive app

Replaced the launch placeholder with the shared survey UI. Implemented CoreBluetooth connections, CoreLocation attribution, sandbox storage, HTTPS tiles, system file sharing and foreground pause/reconnect. The experimental build limits outbound radio commands to local protocol requests. Added an iPhone icon, SQLite reopen/rollback coverage and an app launch/database smoke check.

The foundation passed the existing GitHub core, Android, Windows and screen-render jobs. The macOS foundation run was queued when the app changes were prepared. Check the newest workflow run before personal signing.

## Apple source and workflow verification

The Kotlin/Native 2.0.21 compiler produced core, UI and test libraries for both Apple ARM64 targets using Apple platform libraries and a header-derived SQLite interop definition. It exposed Kotlin declarations that needed explicit Objective-C selectors, enum qualification and native opt-ins. Those corrections are in `e9c39b1b775a2100d89beee67adabda8337e3e2d`. The same commit corrected Xcode project syntax and checked unsigned packaging and simulator startup behavior. This was a library compile and static project check. Full macOS build and device behavior remain separate.

Remote Android, Windows, protocol, database and screen checks passed on `069b2758383456247a38f48891a190f6d3ce6adb`. The first macOS job failed to acquire a runner. `48ce254dd07c833df92cf21cbb50654894a25bdb` adds a manually selectable Intel fallback. The next checkpoint should record the first macOS build and whether the artifact contains an unsigned device app.

## Current CI

The current workflow `635bec34a7e96f0ad564a498021d04e7c6fb1073` builds the iPhone and simulator bundles and uploads their archives before executing the simulator tests. The Intel fallback acquired a runner and reached the ARM64 device build. Watch for completed Xcode steps and an artifact before pursuing signing. [Intel build](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47949723927) · [Apple Silicon build](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47949724621)

The current core, Windows, Android and screen jobs passed. A Linux native smoke fixture confirmed rollback and reopen against real SQLite with the production binding code and a POSIX lock standing in for Apple's lock. The next Apple-specific check is the first settled build/test result. [Latest regressions](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47949724652)

## First Xcode device build

The Intel build for `635bec34a7e96f0ad564a498021d04e7c6fb1073` completed the unsigned ARM64 iPhone Xcode build. The simulator build began immediately afterward. GitHub recorded the Apple Silicon attempt as a failure before setup because no runner acquired the job. [Intel build](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47949723927) · [Apple Silicon capacity failure](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47949724621)

## Xcode builds and packaging repair

The Intel run completed both the iPhone and simulator ARM64 applications. Its first package step failed because Apple's `lipo -verify_arch` consumes all trailing arguments as architectures and expects the input earlier. `691950db8f977fa63c3070ae59dac94980c77fcf` corrects the order and uploads the iPhone IPA and checksum before the simulator build. The updated packaging script passed archive and checksum checks using a Linux fixture. The maintained Intel retry is running on real Xcode. [First Xcode run](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47949723927) · [Current Intel retry](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47954957299)

## Apple-only Gradle configuration

The first packaging retry stopped before compilation because that GitHub runner could not retrieve the Android Gradle plugin. The Apple workflow and Xcode build phase now use `-PiosOnly=true` and load only the Apple build files for `:core` and `:ui`. The versions and Kotlin sources are shared with the existing build. `bash ./gradlew -PiosOnly=true projects` configured the Apple build in the Linux verification environment. [Android plugin resolution failure](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47954957299) · [Apple-only retry](https://github.com/SupremeVerminLabs/MeshSurvey-MT/actions/runs/47955720211)
