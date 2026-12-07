# iOS port checkpoint

Branch `experimental/ios-port` starts at `867e2a59c169bb38e57fc41b41c19712a97dfd72` on `main`. No `CLAUDE.md` or `AGENTS.md` was present at that revision.

## Foundation

Added host-gated Kotlin iOS targets, Apple SQLite integration, a UIKit host with a static Compose framework, and macOS CI under `.github/workflows/ios-experimental.yml`. The first host displays a launch placeholder while the native services are implemented. Baseline local community tests passed. Apple verification requires the macOS workflow.

## Passive app

Replaced the launch placeholder with the shared survey UI. Implemented CoreBluetooth connections, CoreLocation attribution, sandbox storage, HTTPS tiles, system file sharing and foreground pause/reconnect. The experimental build limits outbound radio commands to local protocol requests. Added an iPhone icon, SQLite reopen/rollback coverage and an app launch/database smoke check.

The foundation passed the existing GitHub core, Android, Windows and screen-render jobs. The macOS foundation run was queued when the app changes were prepared. Check the newest workflow run before personal signing.
