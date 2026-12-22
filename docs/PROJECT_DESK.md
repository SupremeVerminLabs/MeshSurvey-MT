# Project Desk (projects, Repeater Passport, link check, coverage replay, Sun arc)

Built from Vermin's MeshSurvey Suite handoff (packages 01 to 06, revision 2) on branch `project-desk`. The browser Desk in
the handoff is an interaction reference only; none of its HTML, demo data, RAK models or renders are in this repository.

## What it does

| Part | Where | What |
| --- | --- | --- |
| Projects | Tools → Projects (Windows: sidebar) | One record per goal. Start choices (I'm new / I have a radio / I run a mesh / Resume), three of ten interests ordering short lessons, exactly one suggested next step computed from what is missing. Surveys are linked by id only ("Unfiled" when in no project); removing one never deletes it. Private project file (JSON) with a preview before anything is replaced. |
| Repeater Passport | Tools → Deployment records (now titled Repeater Passport) | The record's fields are the plan; confirmed installs are kept as revisions R1, R2… (append-only). A new record with a plan records R1. "Copy to plan" restores an old install as the plan without moving the install pointer. Tags (random id + QR, unlocks nothing), tasks, spares, photos (kept on this device), maintenance and marked-down states, service notes, "Plan visits" service run (private text). |
| Receiver-aware status | Passport and project overview | An install only counts as silent (or overdue for its own check-in time) when your receiver listened the whole time; an unplugged receiver gives "can't tell", never an outage (pack `ProjectEvidence`). |
| Two-way link check | Projects → Link check, Tools → Two-way link check | Three private place names; the direct pair and four relay legs judged separately. A direction passes only with at least two qualifying runs that all reach the goal. Runs come from recorded link tests (known sends and confirmed receipts) or are typed in (marked as typed). One controlled experiment = identical protocol, setup and placement labels; protocols never mix. A made-up example shows until the first real run and never joins the project. The shareable report holds counts, thresholds and states only. |
| Coverage replay | Projects → Coverage replay, Tools → Coverage replay | Strict CSV import (`date,series,x,y,sent,received`), Before / After / Change on a fixed grid, play and scrub dates, tap a square, "Show as table", aggregate-only summary. The handoff fixture gives 3 pairs, 2 missing, 1 thin, +5.0 pp. |
| Sun arc and skyline | Solar and battery → Sun arc and skyline | The calculated Sun path for any day (Today, equinoxes, solstices, ± day, time scrubber) at your fix or a typed spot. A skyline traced by true azimuth (2° bins) splits the day into clear, behind the skyline and not traced; blank directions stay unknown and a trace applies only within 30 m of where it was taken. Edit on the chart (both platforms) or, on Android, point the camera and tap the treetops. |
| Sites in the camera | Map → Site finder → View sites in the camera (Android) | Ranked candidates pinned at true bearing and mast-top look angle. Heights only when you stand at the scan spot (within 150 m); elsewhere pins are direction-only. Selection shared with the result list. |

## Storage, migration and rollback

* Project Desk itself adds no database tables. Projects are JSON in the key-value table under `projects` (the copy before each save is kept
  under `projects.prev`; a damaged save opens the previous copy and says so), the open project under `project.current`,
  site photos under `deploy.photo.<id>`, skylines under `skylines`. Passport fields are optional additions to the existing
  `deployments` record, so older records read unchanged.
* **Rollback:** go back no further than alpha 604. That build moved the database to version 14 (records imported from other
  networks), and an alpha from before it (603 and earlier) refuses the newer database and closes at start. From 604 to 616 the
  same database works (the new keys are ignored), and updating again brings everything back. One catch: editing any install in an older app saves the whole install list without the Passport
  additions (revisions, tags, tasks, spares, photos list), for every install. Save a project file first if you go back.

## Camera math

`core/src/commonMain/kotlin/meshsurvey/core/sky/CameraMath.kt` is extracted from FieldSurveyCamera
(github.com/SupremeVerminLabs/FieldSurveyCamera, commit `0d1f293bfc7c8d4c48addfeb76993ca8e4ce20ab`): rotation-vector
quaternion, `CameraPose.compute`, `ViewGeometry.direction/project/screenFov`, `PoseFilter`, the Sun part of `Celestial`,
`LensMath.fovDeg`, `Declination` and `MarkerMath.lookAngle`. Formulas unchanged; java.lang.Math replaced. Android uses CameraX
(4:3 preview, whole frame shown, so no crop to correct), field of view from the lens focal length and sensor size, the
rotation vector for pose and `GeomagneticField` for declination, applied once. Camera and sensors run only while a camera
view is open.

## Status

| Item | Implemented | Simulated / example | Verified | Deferred |
| --- | --- | --- | --- | --- |
| Projects, file, recovery | yes | demo project | unit tests (round trip, damaged entry, recovery, refused files), CI renders | real phone and Windows file pickers |
| Passport revisions, tags, service run | yes | demo installs | unit tests (append-only, copy to plan, tags, spares grouping) | printing; QR scanning in-app (paste the id from any QR reader) |
| Receiver-aware status | yes | — | unit test: 7 installs, unplugged receiver → 0 outages | with a real receiver |
| Link check | yes | example runs | handoff DirectionSmoke as tests; report has no labels | stable configuration fingerprints from radio settings (labels are typed) |
| Coverage replay | yes | example rows | handoff GridSmoke as tests; fixture +5.0 pp | building windows from recorded sessions (CSV only for now) |
| Sun arc and skyline chart | yes | — | Sun position matches FieldSurveyCamera's checks; exposure tests | — |
| Camera views (Android) | yes | — | compiles in CI | **on a phone:** alignment with a known landmark, portrait/landscape, roll, permission refusal, compass accuracy warning |
| Builder assemblies in revisions | no | — | — | the node builder doesn't save builds yet, so revisions keep parts as text |

Not done from the handoff: deep links that keep the map viewport, a draft-recovery switch for unsaved form text, ads or
affiliate links (none added), and anything that transmits (nothing here sends).
