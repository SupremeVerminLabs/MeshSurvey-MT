# Signing

## Android

* **Debug APKs:** signed with the public test key `androidApp/ci-test.keystore` (password in `androidApp/build.gradle.kts`).
  Anyone can sign with it, so it proves nothing about who built an APK.
* **Release APKs:** signed with the private release key when CI has the secrets below; otherwise (forks, pull requests,
  local builds) they fall back to the test key and CI prints a warning.
* **Tagged `v*` builds** fail if the private key is missing (`REQUIRE_RELEASE_KEY=true`).
* The package name is `meshsurvey.lite`. Android installs an update only if the package name and the signing key both match.

### Secrets (repository Settings → Secrets and variables → Actions)

| Name | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | the `.jks` file as base64 text |
| `ANDROID_KEYSTORE_PASSWORD` | keystore password |
| `ANDROID_KEY_ALIAS` | key alias |
| `ANDROID_KEY_PASSWORD` | key password |

The keystore and passwords are never committed. Keep the `.jks` and passwords backed up in two places: if the key is lost,
no build can update an installed app and everyone must uninstall first.

### Checking which key signed an APK

CI prints each APK's certificate SHA-256 in the "Show which key signed each APK" step. Locally:
`apksigner verify --print-certs <apk>`.

### Moving from the test key (one time)

Android refuses an update signed with a different key. Export logs, uninstall the old app once, install the new build.
After that, updates work normally as long as the key never changes.

## Windows

The MSI keeps a fixed `upgradeUuid`, so a newer MSI replaces an older install. It is **not code-signed**, so SmartScreen
warns about an unknown publisher. Code signing (for example SignPath Foundation for open-source projects, Azure Trusted
Signing, or a purchased certificate) is not set up. Eligibility and prices have not been checked.

In-app updates (Settings → Updates) rely on this: see `docs/UPDATES.md`.
