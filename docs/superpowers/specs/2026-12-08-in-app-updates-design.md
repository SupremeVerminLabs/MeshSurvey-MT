# In-app updates: design (short)

**Why:** the owner installs every build by hand from GitHub Actions. They want Android and Windows to update from inside the app.

**Decided by the owner:** two channels, Beta (builds the owner tags) and Alpha (the latest build). The app checks only when
the user taps "Check for updates". Report back with a CI run number when it is ready to test.

**Approaches considered:**
1. Fixed-URL `update.json` per channel on GitHub Releases (chosen): no API, no rate limit, works for a public repo.
2. GitHub REST API release listing: rate-limited (60 requests/hour per IP without a token), more parsing.
3. A separate update server or signed manifest with an embedded public key: more secrets and infrastructure; not needed
   while Android verifies the APK signature and Windows relies on HTTPS plus SHA-256.

**Claude's calls (correctable):** Beta is the default channel; Alpha also offers a newer beta; a build is newer if its CI run
number is higher; betas are tagged `vX.Y.0`, and alpha versions follow the latest beta's X.Y so Windows installers always
upgrade; one rolling `alpha` pre-release replaces itself on every green push to `main`; offline mode disables checking;
Android debug builds report that they cannot be updated; Windows closes the app after starting the installer.

**Non-goals:** silent or automatic updates, background checks, iOS, Windows code signing.

Owner guide: `docs/UPDATES.md`.
