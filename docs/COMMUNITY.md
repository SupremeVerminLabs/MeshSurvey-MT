# Community sharing (optional)

Everything you log is saved on your device. Sharing is a separate, explicit choice per survey session.

## How contributions work
* **Destination** (Settings → Community): *MeshSurvey community* (the project's public server, a Cloudflare Worker with a D1
  database, built in and the default on a fresh install), *Custom* (a compatible server you run) or *Off* (no uploads, no
  downloads). Choosing a destination is **not** permission to upload. Only the public address is built in; no credentials.
* **Fresh install:** the community server is preselected, **Show community coverage on the map** is on (download only), and
  nothing can be uploaded until you set up privacy zones and choose to upload a session.
* **Manual-only (current test versions):** every upload is a session you approve with **Upload** after its preview. There is no
  automatic upload and no retry in the background. A standing automatic-upload permission saved by an earlier version is kept,
  still tied to the destination it was given for, but not used; failed or partial uploads keep their records, receipts and
  withdrawal tokens and wait for you to press **Resume…** (Settings → Community lists how many are waiting).
* **Upgrading:** a saved *Off* or *Custom* choice is kept exactly as it was, with map-download and privacy settings. The earlier
  Google Apps Script sheet remains selectable as *Legacy sheet* **only** if this installation has upload records for it (receipts,
  retries, withdrawal tokens, stored under the key `default`) or a saved upload permission that names it; those records and that
  permission keep pointing at the sheet. A saved choice of the old built-in sheet with no records and no standing permission moves
  to the community server (nothing was ever sent to the sheet). A *Custom* address equal to the community server's address shares
  its receipts with the *MeshSurvey community* choice.
* **Switching destination** never carries a saved permission, upload history or withdrawal token over: each is recorded for one
  destination. Records stay with the destination they were made for, are never retried against another one, and the community map
  cache (squares and the `since` version) is kept per server.
* **Resuming** sends the parts exactly as first prepared (so the server can recognise parts it already has), but only after
  checking them against your current privacy zones, flagged-square choice and equipment choices. If any unsent part now contains a
  square with a reception inside a zone, a flagged square you no longer share, or an equipment category you stopped sharing,
  nothing more is sent: the session says *not resumed* and why, and the receipt, token and prepared parts are kept. Which radios
  are connected now and your time zone do not matter to this check.
* **No fresh restart after a blocked resume.** The app does not prepare a different upload for the session, even if it never got an
  acknowledgement: a reply can be lost after the server accepted a part, the server recognises parts by batch id only, and it has
  no way to ask what it holds. Restore the earlier setting to resume, or **Withdraw**.
* **Withdraw** is offered for uploaded, partially uploaded and failed sessions (a failed attempt may still have reached the server),
  also when Resume is blocked. It goes to the destination the upload was made for. If it fails, nothing changes locally and it can
  be tried again. A withdrawn session is not uploaded again.
* **When a session ends** the app can show a summary (duration, receptions, eligible squares, what is left out and why,
  quality-flagged squares, equipment details you chose to share, destination) with **Upload**, **Keep local only** and
  **Don't ask again**. Declining changes nothing locally.
* **Older sessions**: Settings → Data → *Community upload status…* or History → a day → *Sessions*: each session shows
  *Not uploaded / Pending / Uploading / Partially uploaded / Uploaded / Failed / Excluded / Withdrawn* for the current
  destination, with date and accepted squares, and **Upload… / Resume… / Withdraw**.
* **Offline mode** (Settings → Map tiles) makes no community request at all: no map download, upload, withdrawal or report. Map
  tiles come only from the cache or a local MBTiles file or folder. Squares saved earlier stay on the map. Radio connections,
  including TCP, are not affected. **Off** (destination) also makes no community request and hides the community layer.
* **Viewing** community coverage (map → Layers → Community squares) does not require contributing. It does contact the selected
  server: the request carries the approximate area on screen (about 70 km around the map centre, centre rounded to 0.2°), and the
  provider (Cloudflare for the community server, Google for the legacy sheet, the operator for a custom address) sees your
  connection's network address. Settings says which, per destination. With no community data, offline, or after a failed refresh
  the local map is unchanged; cached squares for the selected server are shown instead.
* **Report something odd** is offered only where the server supports it (the legacy sheet and unknown custom servers; the community
  Worker has no such endpoint yet).

## What is shared
Per session, one row per **≈37 m square (⅓ acre)** × **day** × **preset** × **node heard from**: square id and centre, local
date, protocol, preset, heard-from node (`mt:!…`, `mc:…`; your own radios appear as `own_radio`), packets, direct packets,
SNR median/best, RSSI median, flags. Optional categories (off by default): radio model as reported, antenna gain category,
internal/external antenna, installation (indoor/outdoor, vehicle/fixed…), configured transmit power.

**Never shared:** the session's UUID (only a one-way hash of it), exact times or positions, travel paths, device ID, your
radios' IDs, names, callsigns, profile notes, message contents, encryption keys, simulated or unknown-provenance data,
mock-location data, anything inside a **privacy zone**. Zones (several, 250/500/1000 m) are set up before the first
contribution; filtering happens before the upload is built.

### Flags (`flags` column, `;`-separated)
| Code | Meaning |
|---|---|
| `gps_poor` | position accuracy worse than 30 m |
| `gps_accuracy_unknown` | GPS did not report accuracy |
| `gps_stationary_stale` | radio's own position, determined more than 30 min earlier |
| `snr_implausible` / `rssi_implausible` | values outside physical limits (kept as flag, excluded from the medians) |
| `near_noise` | median SNR below −5 dB (RSSI reads high there) |
| `single_reception` | only one packet (descriptive, not a doubt) |
| `heard_from_ambiguous` | only a relay byte / short key prefix is known (descriptive) |
| `script_*` | added by the sheet (e.g. `script_snr_out_of_range`) |

**Outliers vs invalid data.** Rows that are structurally impossible (bad position, date, count, protocol, simulated) are
refused and recorded in `oddities` with their original JSON; they never reach `cells` or the map. Unusual but possible values
are stored with flags; they stay out of the trusted map statistics until reviewed and are counted as *awaiting review*.

## Reliability and duplicates
* Each session has a permanent random UUID (kept through export/import between devices); the sheet knows it only as
  `session_key` = hash of the UUID. Parts carry a stable `batch_id` (`<key>-<n>of<N>`).
* Parts are prepared once and resent unchanged; the sheet answers *already accepted* for parts or sessions it has, under a
  script lock, so retries, resumed uploads and the same session uploaded from another device never double-count. A session
  is *Uploaded* only when every part is acknowledged. Status is tracked per destination.
* Failures are recorded with a suggested wait (30 min, doubling to 24 h) for when automatic retries return; in the current
  manual-only versions nothing retries by itself and **Resume…** is the only way to continue. Without a server, surveying works normally.
* Every accepted part returns a receipt (batch id, accepted/refused counts), stored with the session.
* **Withdrawal:** with each contribution the app keeps a private random token and sends only its SHA-256. *Withdraw* sends the
  token; the sheet removes that session's rows and marks it withdrawn. No account needed; nothing public reveals the token.

## Review
`cells` holds the original submitted values and is never edited by scripts. Reviews go to the `reviews` tab
(`row_id`, `review` = ok / suspect / rejected, `reason`, optional corrected SNR/RSSI, reviewer, time); the latest review of a row
decides how `rebuildAggregate` uses it. This suits scheduled or AI-assisted review without overwriting measurements.

## Public responses
`GET ?action=aggregate&lat0&lat1&lon0&lon1[&since=version]` returns only combined squares (protocol, preset, effective
reception count, approximate SNR/RSSI medians, best SNR, days, most-heard node, contributed sessions, awaiting-review count).
What the numbers mean (the field names stay as they are, because the app and the community server use the same schema):
* `n`, **effective receptions:** receptions from trusted rows after the per-contributor cap (300 per square per day, more
  are scaled down), rounded. It is not a raw count of packets.
* `contributors`, **contributed sessions:** the number of uploaded survey sessions with trusted rows in the square. One person
  can upload several sessions, so this does not count people.
* `snr_median`, `rssi_median`, **approximate weighted medians:** each shared row already carries a median for its square,
  node and day; the square's value is the row value where half the effective receptions are reached, with no interpolation.
  It approximates the median over all receptions, which the server never receives.
* `pending_review`: rows held for review, not counted in the numbers above.

The most-heard
node of another person is published only as its last byte (`mt:~cd`, like a relay byte), never as a full node id. No session keys,
contributor hashes, batch ids or tokens. The app caches the result per area, refreshes at most hourly (or on *Refresh*), and
asks with `since`, so an unchanged aggregate is not downloaded again.

## Set-up or update of the sheet (owner)
1. Google Sheet (private) → Extensions → Apps Script → replace everything with `tools/community/Code.gs` → save.
2. Run **setup** (allow permissions). It creates `contributions, uploads, cells, reviews, oddities, aggregate, meta`; tabs in an
   older layout are kept as `<name>_old_<time>`.
3. Run **installTrigger** once (hourly aggregate; run `rebuildAggregate` by hand any time).
4. Deploy → **New deployment** (first time) or **Manage deployments → edit → Version: New version** (updates keep the URL):
   *Execute as* **Me**, *Who has access* **Anyone**.
This sheet is the **legacy** destination (see *Upgrading* above). The community server (Worker + D1) speaks the same schema-2
requests (`POST` parts, `GET ?action=aggregate`). Its source, as deployed on Cloudflare (Worker `meshsurvey-community`, D1
database bound as `DB`), is `tools/community/worker.js`, and its D1 table definitions are `tools/community/schema.sql`.
The Worker accepts at most 20 000 rows per contributor and 60 000 rows in all per UTC day; past either, it answers with a
retryable refusal and the app tries again later (a part already stored still gets its receipt).

## Privacy: pseudonymous, not anonymous
Public answers carry only combined squares. But the sharing is **pseudonymous**, not anonymous: the provider (Cloudflare, or
Google for the legacy sheet) and the server's owner can see the network address an upload or a map request came from, and the private `cells` tab links one installation's sessions through a
contributor hash. Day-level squares from one person can outline routes they drive regularly; privacy zones cover the places
you choose (home by default). Turn sharing off, or add zones, if that matters to you.

## Protection against bad data
One contributor is enough to publish a square, as long as the rows look valid. The script:
* refuses rows whose position does not match the square id (the script recomputes the square with the app's grid), days in
  the future, impossible counts and simulated data;
* stores any text that Sheets would treat as a formula (`=`, `+`, `-`, `@` first) as plain text;
* flags (holds for review) out-of-range SNR/RSSI, a best SNR below the median, and one upload part spread over more than ~4°;
* counts at most 300 receptions per contributor per square per day (more are scaled down), so one flood cannot dominate;
* where several contributors measured a square, holds a contributor whose median SNR is more than 20 dB from the others';
* caps all uploads together at 60 000 rows a day and refuses new rows when the `cells` tab nears 400 000 rows (the app backs
  off and retries later), protecting the Apps Script quota and the Sheet's size limit.

## Limits
An open endpoint cannot prove that a submission came from real hardware: the app refuses simulated data at the
interface, serialiser and sheet, but a modified client could still submit fabricated rows. Review flags and the
"awaiting review" separation limit their effect. Rate limit: 20 000 rows per contributor per day; 500 rows per part; 50 parts
per session.

## Tested
Client logic: Kotlin unit tests (`CommunityTest`) with a stand-in sheet. Script logic: `tools/community/test.js` (Node, in-memory
stand-in for Google Sheets) in CI. Worker logic and SQL: `tools/community/test-worker.mjs` (Node, local SQLite standing in for D1) in CI. **Not yet verified against the live Google deployment.**
