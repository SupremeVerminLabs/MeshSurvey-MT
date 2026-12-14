# MeshSurvey Toolkit · PRE-ALPHA — checkpoint

Read this first when resuming. Then: `git status`, `git log --oneline -15`, compare with `origin/main`, run the smoke check
below, and start at the first unfinished item.

```text
PRE-ALPHA | upstream main 326c41d | branch experimental/toolkit-prealpha | last green SHA: (see latest entry) | build IDs: (see latest entry)
```

## How this build is kept apart from the stable app (milestone 0)

| What | Stable | Pre-alpha toolkit |
|---|---|---|
| Switch | — | `meshsurvey.toolkitPrealpha=true` in `gradle.properties` (this branch only; never merge that line) |
| Android application id / label | `meshsurvey.lite` / MeshSurvey Lite | `meshsurvey.lite.toolkit` / MeshSurvey Toolkit PRE-ALPHA |
| Android signing | private release key (CI secrets) | public test key only; CI never decodes the release key and fails if a toolkit APK carries anything else |
| Windows data folder | `~/.meshsurvey` | `~/.meshsurvey-toolkit` (own database, lock, settings, logs) |
| Windows installer | `MeshSurvey`, upgrade code 6f1d1c2e-… | `MeshSurveyToolkit`, upgrade code b3a1e7d4-…, plus a portable zip |
| In-app updates | Settings → Updates | refused (`BuildVariant.updatesBlocked`) in both platforms and `AppUpdater` |
| Community uploads, withdrawals, reports | on request | refused in `Contributions` before any network call (`BuildVariant.communityWritesBlocked`) |
| Releases | tags `v*`, rolling `alpha` from main | `release` and `alpha` jobs refuse when the switch is set; `REQUIRE_RELEASE_KEY` + toolkit fails the Gradle build |
| Labels | — | amber ribbon on every screen, About, window title, Lab report footer, app version suffix `-toolkit-prealpha` (also in exports) |
| CI artifacts | `MeshSurvey-*` | `Toolkit-PREALPHA-*-test-only` |

The toolkit never opens the stable database: on Android the separate application id gives it separate app storage; on Windows
the separate home folder gives it a separate database and lock. Test with synthetic fixtures or explicit imports of copies.

## Smoke check

CI (GitHub Actions, every push to this branch) runs everything below. Locally in the sandbox only the desktop parts run, because
the Android SDK host is not reachable there (see "Local build" in the decision log).

```sh
git diff --check
bash ./gradlew :core:desktopTest :ui:desktopTest
bash ./gradlew :core:testDebugUnitTest :androidApp:assembleDebug
bash ./gradlew :desktopApp:run --args="--render-screens build/toolkit-screens"
```

## Status

| Milestone | State | Notes |
|---|---|---|
| 0 · Protect stable, save progress | done (pending first CI run) | see table above |
| 1 · Evidence and identity | not started | |
| 2 · Field Edition theme + map layout | not started | |
| 2A · Repeater site finder quick scan | not started | |
| 2/3 survey interactions | not started | |
| 4, 5 remainder, backlog | deferred | after the above |

## Log

### 2026-12-14 · milestone 0
- Branch made from main 326c41d (README screenshots, PR 10). No earlier toolkit branch or checkpoint existed.
- Files: `gradle.properties`, `androidApp/build.gradle.kts`, `androidApp/src/main/AndroidManifest.xml`, `MainActivity.kt`,
  `AndroidPlatform.kt`, `desktopApp/build.gradle.kts`, `Main.kt`, `DesktopPlatform.kt`, `AppUpdater.kt`, `Contributions.kt`,
  `App.kt` (ribbon), `SettingsDialog.kt` (About), `Lab.kt` (report footer), `.github/workflows/build.yml`,
  new `core/.../toolkit/BuildVariant.kt` + `BuildVariantTest.kt`.
- Local: `:core:desktopTest` (toolkit tests) and `:desktopApp:compileKotlin` pass. CI result: pending.
- Device checks pending: install the pre-alpha APK next to the stable app on a phone; install the MSI or portable zip next to the
  stable Windows app and confirm `~/.meshsurvey` is untouched.

## Rollback

Nothing outside this branch changes. To drop the experiment: delete branch `experimental/toolkit-prealpha`, uninstall
"MeshSurvey Toolkit PRE-ALPHA" (Android app `meshsurvey.lite.toolkit`, Windows "MeshSurveyToolkit") and delete
`~/.meshsurvey-toolkit`. The stable app and its data are not touched by any of this.
