# Toolkit pre-alpha decision log

Short entries, newest last. Each says what was decided and why.

- **2026-12-14 · One build switch.** `meshsurvey.toolkitPrealpha=true` in `gradle.properties` drives the Android id, label,
  signing, the Windows home folder and installer identity, and `BuildVariant` at run time. One line to find, one line that must
  never reach main.
- **2026-12-14 · MSI kept, portable zip added.** The spec prefers a portable build; the MSI is kept with its own name and upgrade
  code so the existing install/launch/lock smoke test keeps running against the pre-alpha, and a portable zip is uploaded too.
- **2026-12-14 · Gates in shared code, not just UI.** Community writes are refused inside `Contributions` and updates inside both
  platforms and `AppUpdater`, so no screen (old or new) can reach them by another path.
- **2026-12-14 · Local build.** The sandbox cannot reach the Android SDK host or Google's Maven, so local checks run a copy of the
  repo with the Android targets stripped (core tests and desktop compile). UI tests, renders, the APK and the MSI are proven by CI.
- **2026-12-14 · Design reference.** `MeshSurvey_Field_Edition.html` named by the spec was not handed over; the Field Edition look
  is built from the spec's written description and palette table.
