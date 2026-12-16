const MAX_BODY = 400000;
const MAX_SQUARES = 5000;
const CELL_METRES = 36.7;
// Daily row limits (UTC day), as docs/COMMUNITY.md promises: one script must not use up the database for everyone.
const DAY_ROWS_ALL = 60000;
const DAY_ROWS_CONTRIBUTOR = 20000;

function reply(data) {
  return Response.json(data, { headers: { "Cache-Control": "no-store" } });
}

function fail(message, retry = false) {
  return reply({ ok: false, message, retry });
}

async function sha256(value) {
  const hash = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return Array.from(new Uint8Array(hash), b => b.toString(16).padStart(2, "0")).join("");
}

function validNumber(n, min, max) {
  return typeof n === "number" && Number.isFinite(n) && n >= min && n <= max;
}

function cleanRow(row, latestDay) {
  if (!row || !validNumber(row.lat, -90, 90) || !validNumber(row.lon, -180, 180) ||
      !Number.isInteger(row.n) || !validNumber(row.n, 1, 100000) ||
      !["meshtastic", "meshcore"].includes(row.protocol) ||
      typeof row.preset !== "string" || row.preset.length > 40 ||
      typeof row.day !== "string" || !/^\d{4}-\d{2}-\d{2}$/.test(row.day) || row.day > latestDay) return null;
  const date = Date.parse(row.day + "T00:00:00Z");
  if (!Number.isFinite(date) || new Date(date).toISOString().slice(0, 10) !== row.day) return null;

  // Use the canonical square centre for public coverage.
  const latStep = CELL_METRES / 111320;
  const y = Math.floor(row.lat / latStep);
  const lat = (y + 0.5) * latStep;
  const lonStep = latStep / Math.max(0.01, Math.cos(lat * Math.PI / 180));
  const x = Math.floor(row.lon / lonStep);
  const lon = (x + 0.5) * lonStep;
  const cell = `c${y}_${x}`;
  if (cell !== row.cell_id || !validNumber(lat, -90, 90) || !validNumber(lon, -180, 180)) return null;

  const flags = typeof row.flags === "string" ? row.flags.split(";").filter(Boolean) : [];
  if (flags.includes("simulated")) return null;
  const snr = validNumber(row.snr_median, -40, 30) ? row.snr_median : null;
  const pending = flags.some(f => !["single_reception", "heard_from_ambiguous"].includes(f)) ||
    (row.snr_median != null && snr === null) ||
    (row.snr_best != null && (!validNumber(row.snr_best, -40, 30) || (snr !== null && row.snr_best < snr))) ||
    (row.rssi_median != null && !validNumber(row.rssi_median, -150, 0));

  return [cell, lat, lon, row.protocol, row.preset, row.day, row.n, snr, Number(pending)];
}

async function readBody(request) {
  const reader = request.body?.getReader();
  if (!reader) return null;
  const decoder = new TextDecoder();
  let size = 0;
  let text = "";
  for (;;) {
    const { value, done } = await reader.read();
    if (done) return text + decoder.decode();
    size += value.length;
    if (size > MAX_BODY) {
      await reader.cancel();
      return null;
    }
    text += decoder.decode(value, { stream: true });
  }
}

async function upload(db, p, body) {
  if (p.contribution_tag !== "meshsurvey-session" || p.provenance !== "local_rf" ||
      typeof p.session_key !== "string" || !/^[a-f0-9]{24}$/.test(p.session_key) ||
      typeof p.start_check !== "string" || !/^[a-f0-9]{12}$/.test(p.start_check) ||
      typeof p.delete_hash !== "string" || !/^[a-f0-9]{64}$/.test(p.delete_hash) ||
      !Number.isInteger(p.parts) || p.parts < 1 || p.parts > 50 ||
      !Number.isInteger(p.part) || p.part < 0 || p.part >= p.parts ||
      p.batch_id !== `${p.session_key}-${p.part + 1}of${p.parts}` ||
      !Array.isArray(p.rows) || p.rows.length < 1 || p.rows.length > 500) return fail("Invalid survey batch");

  const latestDay = new Date(Date.now() + 86400000).toISOString().slice(0, 10);
  const rows = p.rows.map(row => cleanRow(row, latestDay)).filter(Boolean);
  if (!rows.length) return fail("No eligible coverage rows in this batch");
  const owner = await sha256("meshsurvey:" + p.submitter);
  const today = new Date().toISOString().slice(0, 10);
  const used = await db.prepare(`SELECT
      EXISTS (SELECT 1 FROM batches WHERE batch_id = ?) AS stored,
      (SELECT COALESCE(SUM(accepted), 0) FROM batches WHERE received_utc >= ?) AS everyone,
      (SELECT COALESCE(SUM(b.accepted), 0) FROM batches b JOIN sessions s ON s.session_key = b.session_key
        WHERE b.received_utc >= ? AND s.owner_hash = ?) AS mine`)
    .bind(p.batch_id, today, today, owner).first();
  // a batch already stored is answered with its receipt whatever the limits say (an interrupted upload resuming)
  if (!used.stored) {
    if (used.mine + rows.length > DAY_ROWS_CONTRIBUTOR)
      return fail(`Daily limit reached for this contributor (${DAY_ROWS_CONTRIBUTOR} squares a day). The upload continues tomorrow.`, true);
    if (used.everyone + rows.length > DAY_ROWS_ALL)
      return fail("The community map has taken all the uploads it accepts today. The upload continues tomorrow.", true);
  }
  const digest = await sha256(body);
  const attempt = crypto.randomUUID();
  const time = new Date().toISOString();

  // Only the request that creates the receipt inserts its coverage rows.
  const results = await db.batch([
    db.prepare(`INSERT INTO sessions(session_key, owner_hash, start_check, delete_hash, parts)
      VALUES (?, ?, ?, ?, ?) ON CONFLICT(session_key) DO NOTHING`)
      .bind(p.session_key, owner, p.start_check, p.delete_hash, p.parts),
    db.prepare(`INSERT INTO batches
      SELECT ?, session_key, ?, ?, ?, ?, ?, ? FROM sessions
      WHERE session_key = ? AND owner_hash = ? AND start_check = ? AND delete_hash = ?
        AND parts = ? AND state = 'partial'
      ON CONFLICT(batch_id) DO NOTHING`)
      .bind(p.batch_id, p.part, digest, attempt, rows.length, p.rows.length - rows.length, time,
        p.session_key, owner, p.start_check, p.delete_hash, p.parts),
    db.prepare(`INSERT INTO coverage
      SELECT ?, CAST(e.key AS INTEGER), ?,
        json_extract(e.value,'$[0]'),json_extract(e.value,'$[1]'),json_extract(e.value,'$[2]'),
        json_extract(e.value,'$[3]'),json_extract(e.value,'$[4]'),json_extract(e.value,'$[5]'),
        json_extract(e.value,'$[6]'),json_extract(e.value,'$[7]'),json_extract(e.value,'$[8]')
      FROM json_each(?) AS e
      WHERE EXISTS (SELECT 1 FROM batches WHERE batch_id = ? AND attempt_id = ?)`)
      .bind(p.batch_id, p.session_key, JSON.stringify(rows), p.batch_id, attempt),
    db.prepare(`UPDATE sessions SET state = 'complete'
      WHERE session_key = ? AND state = 'partial'
        AND parts = (SELECT COUNT(*) FROM batches WHERE session_key = sessions.session_key)`).bind(p.session_key),
    db.prepare(`UPDATE revisions SET version = ?
      WHERE id = 1 AND EXISTS (SELECT 1 FROM batches WHERE batch_id = ? AND attempt_id = ?)`)
      .bind(attempt, p.batch_id, attempt),
    db.prepare(`SELECT b.request_hash, b.attempt_id, b.accepted, b.refused, b.received_utc, s.state
      FROM sessions s LEFT JOIN batches b ON b.session_key = s.session_key AND b.batch_id = ?
      WHERE s.session_key = ?`).bind(p.batch_id, p.session_key)
  ]);

  const saved = results.at(-1).results[0];
  if (saved?.state === "withdrawn") return fail("This survey was withdrawn");
  if (!saved || saved.request_hash !== digest) return fail("Survey or batch conflicts with an existing upload");
  return reply({ ok: true, receipt: {
    batch_id: p.batch_id, accepted: saved.accepted, refused: saved.refused,
    received_utc: saved.received_utc, already: saved.attempt_id !== attempt,
    complete: saved.state === "complete"
  } });
}

async function withdraw(db, p) {
  if (typeof p.session_key !== "string" || !/^[a-f0-9]{24}$/.test(p.session_key) ||
      typeof p.token !== "string" || p.token.length < 16 || p.token.length > 128) return fail("Invalid withdrawal");
  const hash = await sha256(p.token);
  const results = await db.batch([
    db.prepare(`UPDATE revisions SET version = ? WHERE id = 1 AND EXISTS (
      SELECT 1 FROM sessions WHERE session_key = ? AND delete_hash = ? AND state != 'withdrawn')`)
      .bind(crypto.randomUUID(), p.session_key, hash),
    db.prepare("UPDATE sessions SET state = 'withdrawn' WHERE session_key = ? AND delete_hash = ? AND state != 'withdrawn'")
      .bind(p.session_key, hash),
    db.prepare(`DELETE FROM coverage WHERE session_key = ? AND EXISTS (
      SELECT 1 FROM sessions WHERE session_key = ? AND delete_hash = ? AND state = 'withdrawn')`)
      .bind(p.session_key, p.session_key, hash),
    db.prepare("SELECT state FROM sessions WHERE session_key = ? AND delete_hash = ?").bind(p.session_key, hash)
  ]);
  return results.at(-1).results[0]?.state === "withdrawn"
    ? reply({ ok: true, message: "Survey withdrawn" })
    : fail("Survey or withdrawal token did not match");
}

const MAP_SQL = `
WITH area AS (
  SELECT c.*, s.owner_hash FROM coverage c JOIN sessions s USING(session_key)
  WHERE s.state = 'complete' AND c.lat BETWEEN ? AND ? AND c.lon BETWEEN ? AND ?
), weighted AS (
  SELECT *, CASE WHEN pending = 0 THEN
    n * 300.0 / max(300, SUM(CASE WHEN pending = 0 THEN n ELSE 0 END)
      OVER (PARTITION BY cell_id, protocol, preset, owner_hash, day))
    ELSE 0 END AS weight
  FROM area
), signal AS (
  SELECT cell_id, protocol, preset, snr,
    SUM(weight) OVER (PARTITION BY cell_id, protocol, preset ORDER BY snr) AS running,
    SUM(weight) OVER (PARTITION BY cell_id, protocol, preset) AS total
  FROM weighted WHERE pending = 0 AND snr IS NOT NULL
), medians AS (
  SELECT cell_id, protocol, preset, MIN(snr) AS snr_median
  FROM signal WHERE running * 2 >= total GROUP BY cell_id, protocol, preset
)
SELECT w.cell_id, MIN(w.lat) AS lat, MIN(w.lon) AS lon, w.protocol, w.preset,
  CAST(ROUND(SUM(w.weight)) AS INTEGER) AS n,
  COUNT(DISTINCT CASE WHEN w.pending = 0 THEN w.session_key END) AS contributors,
  SUM(w.pending) AS pending_review, m.snr_median
FROM weighted w LEFT JOIN medians m USING(cell_id, protocol, preset)
GROUP BY w.cell_id, w.protocol, w.preset
ORDER BY n DESC, w.cell_id, w.protocol, w.preset
LIMIT ?
`;

async function map(db, query) {
  const raw = ["lat0", "lat1", "lon0", "lon1"].map(key => query.get(key));
  const [lat0, lat1, lon0, lon1] = raw.map(Number);
  if (raw.some(v => v === null || v.trim() === "") ||
      !validNumber(lat0, -90, 90) || !validNumber(lat1, -90, 90) ||
      !validNumber(lon0, -180, 180) || !validNumber(lon1, -180, 180) ||
      lat1 < lat0 || lon1 < lon0 || lat1 - lat0 > 5 || lon1 - lon0 > 5)
    return fail("A valid map area is required");

  const versionQuery = db.prepare("SELECT version FROM revisions WHERE id = 1");
  const version = await versionQuery.first("version");
  if (query.get("since") === version) return reply({ ok: true, unchanged: true, version });
  const [current, squares] = await db.batch([
    versionQuery, db.prepare(MAP_SQL).bind(lat0, lat1, lon0, lon1, MAX_SQUARES + 1)
  ]);
  return reply({
    ok: true, version: current.results[0].version, truncated: squares.results.length > MAX_SQUARES,
    cells: squares.results.slice(0, MAX_SQUARES)
  });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    try {
      if (request.method === "GET") {
        if (url.pathname === "/health") {
          const connected = await env.DB.prepare("SELECT 1 AS ready").first("ready");
          return reply({ databaseConnected: connected === 1 });
        }
        const action = url.searchParams.get("action");
        if (action === "ping") {
          await env.DB.prepare("SELECT version FROM revisions WHERE id = 1").first("version");
          return reply({ ok: true, schema: 2 });
        }
        if (action === "aggregate") return await map(env.DB, url.searchParams);
        return new Response("MeshSurvey community API", { status: 404 });
      }
      if (request.method !== "POST") return new Response(null, { status: 405 });
      const body = await readBody(request);
      if (!body) return fail("Request is empty or too large");
      let p;
      try { p = JSON.parse(body); } catch { return fail("Invalid JSON"); }
      if (p?.schema !== 2 || typeof p.submitter !== "string" || !/^[a-zA-Z0-9]{8,64}$/.test(p.submitter))
        return fail("This endpoint requires a MeshSurvey Schema 2 request");
      if (p.type === "session_batch") return await upload(env.DB, p, body);
      if (p.type === "withdraw") return await withdraw(env.DB, p);
      return fail("This pilot endpoint accepts survey uploads and withdrawals only");
    } catch {
      return fail("Community database unavailable. Check the DB binding and schema, then retry.", true);
    }
  }
};
