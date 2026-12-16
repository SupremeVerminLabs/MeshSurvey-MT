// Runs worker.js against a local SQLite database standing in for Cloudflare D1: node tools/community/test-worker.mjs
// This checks the Worker's logic and SQL only; it is not a test against Cloudflare's servers.
import assert from "node:assert";
import fs from "node:fs";
import { DatabaseSync } from "node:sqlite";

const here = new URL(".", import.meta.url);
const source = fs.readFileSync(new URL("worker.js", here), "utf8");
const worker = (await import("data:text/javascript;base64," + Buffer.from(source).toString("base64"))).default;

// The parts of the D1 API worker.js uses: prepare().bind().first()/all()/run() and batch() (one transaction).
function fakeD1() {
  const sql = new DatabaseSync(":memory:");
  sql.exec(fs.readFileSync(new URL("schema.sql", here), "utf8"));
  const statement = (text, args = []) => ({
    text, args,
    bind: (...values) => statement(text, values),
    first: async column => { const row = sql.prepare(text).get(...args); return column ? row?.[column] ?? null : row ?? null; },
    all: async () => ({ results: sql.prepare(text).all(...args) }),
    run: async () => { sql.prepare(text).run(...args); return { success: true }; },
  });
  return {
    sql,
    prepare: text => statement(text),
    batch: async list => {
      sql.exec("BEGIN");
      try {
        const out = list.map(s => ({ results: sql.prepare(s.text).all(...s.args) }));
        sql.exec("COMMIT");
        return out;
      } catch (e) { sql.exec("ROLLBACK"); throw e; }
    },
  };
}

const CELL_METRES = 36.7;
function row(i) {
  const latStep = CELL_METRES / 111320;
  const lat = 45 + i * latStep * 2, y = Math.floor(lat / latStep), centre = (y + 0.5) * latStep;
  const lonStep = latStep / Math.cos(centre * Math.PI / 180), lon = -122.5, x = Math.floor(lon / lonStep);
  return { cell_id: `c${y}_${x}`, lat, lon, protocol: "meshtastic", preset: "LONG_FAST", n: 3,
    day: new Date().toISOString().slice(0, 10), snr_median: 4 };
}
const hex = (n, len) => n.toString(16).padStart(len, "0");
let sessions = 0;
function batch(submitter, count, part = 0, parts = 1) {
  const key = hex(++sessions, 24);
  return { schema: 2, type: "session_batch", submitter, contribution_tag: "meshsurvey-session", provenance: "local_rf",
    session_key: key, start_check: hex(sessions, 12), delete_hash: hex(sessions, 64), parts, part,
    batch_id: `${key}-${part + 1}of${parts}`, rows: Array.from({ length: count }, (_, i) => row(i)) };
}
async function post(db, body) {
  const res = await worker.fetch(new Request("https://example.test/", { method: "POST", body: JSON.stringify(body) }), { DB: db });
  return res.json();
}
async function ownerOf(submitter) {
  const hash = await crypto.subtle.digest("SHA-256", new TextEncoder().encode("meshsurvey:" + submitter));
  return Array.from(new Uint8Array(hash), b => b.toString(16).padStart(2, "0")).join("");
}
// rows a contributor already sent, received at the given time
async function seed(db, submitter, accepted, receivedUtc) {
  const key = hex(++sessions, 24);
  db.sql.prepare("INSERT INTO sessions VALUES (?, ?, 'x', 'x', 1, 'complete')").run(key, await ownerOf(submitter));
  db.sql.prepare("INSERT INTO batches VALUES (?, ?, 0, 'x', 'x', ?, 0, ?)").run(key + "-1of1", key, accepted, receivedUtc);
}
const now = new Date().toISOString();
const yesterday = new Date(Date.now() - 86400000).toISOString().slice(0, 10) + "T23:59:59.000Z";

// an ordinary upload is stored and shows on the map
{
  const db = fakeD1();
  const r = await post(db, batch("alice12345", 3));
  assert.equal(r.ok, true, JSON.stringify(r));
  assert.equal(r.receipt.accepted, 3);
  assert.equal(r.receipt.complete, true);
  const map = await (await worker.fetch(new Request("https://example.test/?action=aggregate&lat0=44&lat1=46&lon0=-123&lon1=-122"), { DB: db })).json();
  assert.equal(map.cells.length, 3);
}

// one contributor: 20 000 rows a day, then a retryable refusal; yesterday's rows don't count
{
  const db = fakeD1();
  await seed(db, "alice12345", 19900, now);
  const over = await post(db, batch("alice12345", 101));
  assert.equal(over.ok, false);
  assert.equal(over.retry, true);
  assert.match(over.message, /Daily limit/);
  assert.equal(db.sql.prepare("SELECT COUNT(*) AS n FROM coverage").get().n, 0);
  assert.equal((await post(db, batch("alice12345", 100))).ok, true, "exactly at the limit is allowed");
  assert.equal((await post(db, batch("bob1234567", 200))).ok, true, "another contributor is not affected");

  const fresh = fakeD1();
  await seed(fresh, "alice12345", 20000, yesterday);
  assert.equal((await post(fresh, batch("alice12345", 50))).ok, true, "yesterday's rows don't count");
}

// everyone together: 60 000 rows a day
{
  const db = fakeD1();
  await seed(db, "carol12345", 19990, now);
  await seed(db, "dave123456", 19990, now);
  await seed(db, "erin123456", 19990, now);
  const over = await post(db, batch("frank12345", 31));
  assert.equal(over.ok, false);
  assert.equal(over.retry, true);
  assert.match(over.message, /community map/);
  assert.equal((await post(db, batch("frank12345", 30))).ok, true);
}

// a part already stored still gets its receipt after the limit is reached (an interrupted upload resuming)
{
  const db = fakeD1();
  const first = batch("alice12345", 10);
  assert.equal((await post(db, first)).ok, true);
  await seed(db, "alice12345", 19995, now);
  const again = await post(db, first);
  assert.equal(again.ok, true, JSON.stringify(again));
  assert.equal(again.receipt.already, true);
}

console.log("worker.js tests passed");
