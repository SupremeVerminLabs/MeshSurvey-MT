# In-app updates

Settings → **Updates** in the Android and Windows apps. The app contacts GitHub **only when you tap Check for updates**,
and downloads only when you tap **Download and install**. Offline mode disables both.

## Channels

| Channel | What it offers | Published by |
|---|---|---|
| **Beta** (default) | the newest build the owner tagged `vX.Y.0` | the `release` job, as a normal GitHub release |
| **Alpha** | the newest green build of `main`, or a beta if that is newer | the `alpha` job, replacing the single pre-release tagged `alpha` |

Each release carries an `update.json` (channel, tag, version, build number, commit, and the APK and MSI names, sizes and
SHA-256). The app reads two fixed addresses, so no GitHub API is involved:

* alpha: `https://github.com/SupremeVerminLabs/MeshSurvey-MT/releases/download/alpha/update.json`
* beta: `https://github.com/SupremeVerminLabs/MeshSurvey-MT/releases/latest/download/update.json` (GitHub's "latest" never
  points at a pre-release)

A build is offered only if its **build number** (the CI run number) is higher than the installed one.

## Tagging a beta

Tag a commit on `main` that already passed CI: `git tag v0.2.0 && git push origin v0.2.0`.

* Tags must be **`vX.Y.0`** and raise X or Y every time. CI refuses other tags.
* Why: Windows installers only upgrade to a higher `MAJOR.MINOR.BUILD`. Alpha builds are numbered `<latest beta X.Y>.<run>`
  (for example `0.2.183` after `v0.2.0`), so the next beta has to be `0.3.0` to sort above them.

## What the app checks

* update.json must parse, name plain file names (`.apk` for Android, `.msi` for Windows) and give a 64-digit SHA-256.
* The download must be HTTPS, no larger than update.json says, and match its size and SHA-256; otherwise it is deleted.
* Android additionally refuses an APK whose signing key differs from the installed app (see `docs/SIGNING.md`). The APK is
  installed through a PackageInstaller session (since alpha 0.1.23x; before, the file was handed to the installer screen with
  ACTION_VIEW, which could hang at "Installing…" on a Samsung S20 FE). On Android 12+ an app updating itself may install
  without a confirm screen; otherwise Android shows one. A refusal or a cancel is reported in Settings. The user allows
  "Install unknown apps" for MeshSurvey once.
* Windows starts the MSI (per-user install, no administrator rights) and closes MeshSurvey the normal way. The MSI is not
  code-signed, so the HTTPS address and the checksum in update.json are the only protection on Windows.

## When updates are not offered

* Android **debug** builds (public test key): they cannot be updated by a release build, so the section says so.
* Builds without a CI build number (local builds), and the desktop app run from source.
* iOS: not implemented.
