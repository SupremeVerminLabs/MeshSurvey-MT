# iOS port checkpoint

Branch `experimental/ios-port` starts at `867e2a59c169bb38e57fc41b41c19712a97dfd72` on `main`. No `CLAUDE.md` or `AGENTS.md` was present at that revision.

## Foundation

Added host-gated Kotlin iOS targets, Apple SQLite integration, a UIKit host with a static Compose framework, and macOS CI under `.github/workflows/ios-experimental.yml`. The first host displays a launch placeholder while the native services are implemented. Baseline local community tests passed. Apple verification requires the macOS workflow.
