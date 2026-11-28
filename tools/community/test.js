// Runs Code.gs against an in-memory stand-in for Google Sheets: node tools/community/test.js
// This checks the script's logic only; it is not a test against Google's servers.
const assert = require('assert');
const crypto = require('crypto');
const fs = require('fs');

function makeSheet() {
  const rows = [];
  return { rows,
    getLastRow: () => rows.length, appendRow: r => rows.push(r.slice()), setFrozenRows: () => {}, setName: n => {},
    getRange: (r, c, nr, nc) => ({
      getValues: () => rows.slice(r - 1, r - 1 + nr).map(x => { const y = x.slice(c - 1, c - 1 + nc); while (y.length < nc) y.push(''); return y; }),
      setValues: v => v.forEach((row, i) => { const t = rows[r - 1 + i] || (rows[r - 1 + i] = []); row.forEach((x, j) => { t[c - 1 + j] = x; }); }),
      clearContent: () => { for (let i = r - 1; i < r - 1 + nr; i++) rows[i] = []; while (rows.length && rows[rows.length - 1].length === 0) rows.pop(); },
    }) };
}
const sheets = {};
let lockFree = true;
global.SpreadsheetApp = { getActiveSpreadsheet: () => ({ getSheetByName: n => sheets[n] || null, insertSheet: n => (sheets[n] = makeSheet()) }) };
// a schema-1 sheet from the first version: setup() keeps it aside and starts fresh tabs
sheets.cells = makeSheet(); sheets.cells.appendRow(['received_utc', 'submitter_hash', 'batch']); sheets.cells.setName = n => { sheets[n] = sheets.cells; delete sheets.cells; };
global.LockService = { getScriptLock: () => ({ tryLock() { return lockFree; }, releaseLock() {} }) };
global.ContentService = { MimeType: { JSON: 'json' }, createTextOutput: s => ({ text: s, setMimeType() { return this; } }) };
global.Utilities = { DigestAlgorithm: { SHA_256: 1 }, computeDigest: (_, s) => Array.from(crypto.createHash('sha256').update(s).digest()).map(b => b > 127 ? b - 256 : b) };
const mod = { exports: {} };
new Function('module', fs.readFileSync(__dirname + '/Code.gs', 'utf8'))(mod);
const gs = mod.exports;
const post = o => JSON.parse(gs.doPost({ postData: { contents: JSON.stringify(o) } }).text);
const get = q => JSON.parse(gs.doGet({ parameter: q }).text);
const sha = s => crypto.createHash('sha256').update(s).digest('hex');

gs.setup();
assert.ok(Object.keys(sheets).some(n => n.startsWith('cells_old_'))); assert.strictEqual(sheets.cells.rows[0][0], 'row_id');
const CELL = gs.cellOf_(37.97, -122.03);
const row = (snr, n, flags, extra) => Object.assign({ cell_id: CELL, lat: 37.97, lon: -122.03, day: '2026-11-27', protocol: 'meshtastic',
  preset: 'LONG_FAST', heard_from: 'mt:!1234abcd', n, n_direct: 1, snr_median: snr, snr_best: snr + 2, rssi_median: -100, flags }, extra || {});
const key = 'a'.repeat(24), token = 'secret-token-1';
const batch = (part, parts, rows, k) => ({ schema: 2, type: 'session_batch', contribution_tag: 'meshsurvey-session', provenance: 'local_rf',
  submitter: 'abcdef0123', app: 't', session_key: k || key, start_check: 'abc123', batch_id: (k || key) + '-' + (part + 1) + 'of' + parts,
  part, parts, delete_hash: sha(token), equipment: { radio_model: 'TBEAM', callsign: 'K1ABC' }, rows });

// part 1 of 2: one good row, one outlier (kept, flagged), one structurally invalid (refused, original kept in oddities)
let r = post(batch(0, 2, [row(-3, 4, ''), row(55, 1, 'single_reception'), row(0, 1, '', { lat: 999 })]));
assert.strictEqual(r.ok, true); assert.strictEqual(r.receipt.accepted, 2); assert.strictEqual(r.receipt.complete, false);
assert.strictEqual(sheets.cells.rows.length, 3);
assert.match(sheets.cells.rows[2][17], /script_snr_out_of_range/);
assert.strictEqual(sheets.cells.rows[2][14], 55);                                 // original value preserved
assert.strictEqual(sheets.cells.rows[1][18], 'radio_model=TBEAM');                 // only allowed equipment fields
assert.match(sheets.oddities.rows[1][7], /999/);
// the same part again (interrupted upload resumed): no duplicate
r = post(batch(0, 2, [row(-3, 4, '')]));
assert.strictEqual(r.receipt.already, true); assert.strictEqual(sheets.cells.rows.length, 3);
// part 2 completes the session
r = post(batch(1, 2, [row(-5, 3, '')]));
assert.strictEqual(r.receipt.complete, true);
assert.strictEqual(sheets.contributions.rows[1][7], 'complete');
// the session imported on another device and uploaded again (different submitter, different split): already accepted
r = post(Object.assign(batch(0, 1, [row(-3, 4, '')]), { submitter: 'otherdevice9' }));
assert.strictEqual(r.ok, true); assert.strictEqual(r.receipt.already, true); assert.strictEqual(sheets.cells.rows.length, 4);
// two sessions started at the same moment are different sessions
r = post(Object.assign(batch(0, 1, [row(1, 2, '')], 'b'.repeat(24))));
assert.strictEqual(r.receipt.accepted, 1);
// refusals
assert.strictEqual(post(Object.assign(batch(0, 1, [row(1, 1, '')], 'c'.repeat(24)), { provenance: 'simulated' })).ok, false);
assert.strictEqual(post(batch(0, 1, [row(1, 1, 'simulated')], 'd'.repeat(24))).receipt.accepted, 0);
assert.strictEqual(post(Object.assign(batch(0, 1, [row(1, 1, '')]), { schema: 1 })).code, 'schema_unsupported');
assert.strictEqual(post(Object.assign(batch(0, 1, [row(1, 1, '')], 'e'.repeat(24)), { batch_id: 'x' })).ok, false);
lockFree = false; assert.strictEqual(post(batch(0, 1, [row(1, 1, '')], 'f'.repeat(24))).retry, true); lockFree = true;
assert.strictEqual(post({ schema: 2, type: 'oddity', provenance: 'user_report', submitter: 'abcdef0123', text: 'RSSI -20 at 5 km?', day: '2026-11-27' }).ok, true);

// aggregate: flagged row only counts as pending review; public answer has no session keys or hashes
gs.rebuildAggregate();
let g = get({ action: 'aggregate', lat0: 37, lat1: 38, lon0: -123, lon1: -122 });
assert.strictEqual(g.cells.length, 1);
assert.strictEqual(g.cells[0].n, 9); assert.strictEqual(g.cells[0].pending_review, 1); assert.strictEqual(g.cells[0].contributors, 2);
assert.ok(!JSON.stringify(g).includes('aaaa') && !JSON.stringify(g).includes(sha(token)));
assert.strictEqual(get({ action: 'aggregate', lat0: 37, lat1: 38, lon0: -123, lon1: -122, since: g.version }).unchanged, true);
// a review accepting the outlier with a corrected value: originals untouched, aggregate uses the correction
sheets.reviews.appendRow([sheets.cells.rows[2][0], 'ok', 'real: hilltop line of sight', 12, '', 'reviewer', '2026-11-28']);
gs.rebuildAggregate();
g = get({ action: 'aggregate', lat0: 37, lat1: 38, lon0: -123, lon1: -122 });
assert.strictEqual(g.cells[0].pending_review, 0); assert.strictEqual(g.cells[0].n, 10);
assert.strictEqual(sheets.cells.rows[2][14], 55);

// withdrawal needs the private token
assert.strictEqual(post({ schema: 2, type: 'withdraw', submitter: 'abcdef0123', session_key: key, token: 'wrong' }).ok, false);
r = post({ schema: 2, type: 'withdraw', submitter: 'abcdef0123', session_key: key, token });
assert.strictEqual(r.ok, true); assert.match(r.message, /3 rows removed/);
assert.strictEqual(post(batch(0, 2, [row(-3, 4, '')])).ok, false);                // withdrawn sessions are not re-added
gs.rebuildAggregate();
assert.strictEqual(get({ action: 'aggregate', lat0: 37, lat1: 38, lon0: -123, lon1: -122 }).cells[0].n, 2);
assert.strictEqual(gs.median_([[1, 1], [5, 3], [9, 1]]), 5);

// ---- hardening ----
// same squares as the app (values checked by GridCompatTest in the Kotlin tests)
assert.strictEqual(gs.cellOf_(37.97, -122.03), 'c115172_-291799'); assert.strictEqual(gs.cellOf_(-33.8688, 151.2093), 'c-102733_380827');
assert.strictEqual(gs.cellOf_(51.5, -0.12), 'c156211_-227');
// formula injection: text that Sheets would run is stored as text
assert.strictEqual(gs.str_('=IMPORTXML("http://x","//a")', 100), '\'=IMPORTXML("http://x","//a")');
['+1', '-SUM(A1)', '@x'].forEach(t => assert.strictEqual(gs.str_(t, 10)[0], "'"));
assert.strictEqual(gs.str_('mt:!1234abcd', 40), 'mt:!1234abcd');
post({ schema: 2, type: 'oddity', provenance: 'user_report', submitter: 'abcdef0123', text: '=HYPERLINK("http://evil")', day: '2026-11-27' });
assert.strictEqual(sheets.oddities.rows[sheets.oddities.rows.length - 1][6][0], "'");
r = post(Object.assign(batch(0, 1, [row(1, 1, '', { preset: '=1+1', heard_from: '@evil' })], '1'.repeat(24)), { equipment: { antenna: '=cmd' } }));
let last = sheets.cells.rows[sheets.cells.rows.length - 1];
assert.strictEqual(last[10], "'=1+1"); assert.strictEqual(last[11], "'@evil"); assert.ok(!/(^|;)antenna==/.test(last[18]));
// made-up squares and future days are refused; best below median is flagged
r = post(batch(0, 1, [row(1, 1, '', { cell_id: 'c1_1' }), row(1, 1, '', { day: '2099-01-01' }), row(1, 1, '', { snr_best: -9 })], '2'.repeat(24)));
assert.strictEqual(r.receipt.accepted, 1); assert.strictEqual(r.receipt.refused, 2);
assert.match(sheets.cells.rows[sheets.cells.rows.length - 1][17], /script_best_below_median/);
// a part spanning ~10° is held for review
const far = { lat: 47.6, lon: -122.33 }; far.cell_id = gs.cellOf_(far.lat, far.lon);
r = post(batch(0, 1, [row(1, 1, ''), row(1, 1, '', far)], '3'.repeat(24)));
assert.ok(sheets.cells.rows.slice(-2).every(x => /script_session_spread/.test(x[17])));
// public aggregate never names another person's node in full
assert.strictEqual(gs.publicHeard_('mt:!1234abcd'), 'mt:~cd'); assert.strictEqual(gs.publicHeard_('mc:ab'), 'mc:ab');
gs.rebuildAggregate();
g = get({ action: 'aggregate', lat0: 37, lat1: 38, lon0: -123, lon1: -122 });
assert.ok(!JSON.stringify(g).includes('1234abcd')); assert.strictEqual(g.cells[0].heard_from_top, 'mt:~cd');

// one contributor alone publishes a square; heavy one-day volume is capped; a disagreeing contributor is held
for (const n in sheets) if (['cells', 'aggregate', 'reviews'].includes(n)) sheets[n].rows.splice(1);
const S2 = { lat: 38.5, lon: -121.5 }; S2.cell_id = gs.cellOf_(S2.lat, S2.lon);
const solo = (k, who, snr, n) => post(Object.assign(batch(0, 1, [row(snr, n, '', S2)], k), { submitter: who }));
solo('4'.repeat(24), 'soloperson1', -5, 2);
gs.rebuildAggregate();
g = get({ action: 'aggregate', lat0: 38, lat1: 39, lon0: -122, lon1: -121 });
assert.strictEqual(g.cells.length, 1); assert.strictEqual(g.cells[0].n, 2); assert.strictEqual(g.cells[0].snr_median, -5);
solo('5'.repeat(24), 'floodperson', -6, 3000);
gs.rebuildAggregate();
g = get({ action: 'aggregate', lat0: 38, lat1: 39, lon0: -122, lon1: -121 });
assert.strictEqual(g.cells[0].n, 302);
solo('6'.repeat(24), 'thirdperson', -4, 5);
solo('7'.repeat(24), 'poisoner999', 25, 50);                     // +25 dB where three others measured about -5
gs.rebuildAggregate();
g = get({ action: 'aggregate', lat0: 38, lat1: 39, lon0: -122, lon1: -121 });
assert.strictEqual(g.cells[0].pending_review, 1); assert.ok(g.cells[0].snr_median < 0);
// the daily all-contributor cap and the sheet-full guard ask the app to retry later
sheets.meta.rows.find(x => x[0] === 'rows_day')[1] = new Date().toISOString().slice(0, 10) + ':59999';
r = post(batch(0, 1, [row(1, 2, ''), row(1, 1, '')], '8'.repeat(24)));
assert.strictEqual(r.ok, false); assert.strictEqual(r.retry, true);
sheets.meta.rows.find(x => x[0] === 'rows_day')[1] = '';
const realLast = sheets.cells.getLastRow; sheets.cells.getLastRow = () => 399999;
r = post(batch(0, 1, [row(1, 2, ''), row(1, 1, '')], '9'.repeat(24)));
assert.strictEqual(r.ok, false); assert.match(r.message, /full/); sheets.cells.getLastRow = realLast;
console.log('community script tests passed');
