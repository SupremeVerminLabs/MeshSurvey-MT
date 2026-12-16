-- D1 schema of the live "meshsurvey-community" database, as read on 2026-12-16 (sqlite_master).
-- Everything above "Added" exists on the live database. The index below it is new: apply it once, before or with
-- the Worker that counts daily rows (wrangler d1 execute meshsurvey-community --remote --command "<that line>").

CREATE TABLE sessions (
  session_key TEXT PRIMARY KEY,
  owner_hash TEXT NOT NULL,
  start_check TEXT NOT NULL,
  delete_hash TEXT NOT NULL,
  parts INTEGER NOT NULL CHECK (parts BETWEEN 1 AND 50),
  state TEXT NOT NULL DEFAULT 'partial' CHECK (state IN ('partial', 'complete', 'withdrawn'))
);

CREATE TABLE batches (
  batch_id TEXT PRIMARY KEY,
  session_key TEXT NOT NULL REFERENCES sessions(session_key),
  part INTEGER NOT NULL,
  request_hash TEXT NOT NULL,
  attempt_id TEXT NOT NULL,
  accepted INTEGER NOT NULL,
  refused INTEGER NOT NULL,
  received_utc TEXT NOT NULL,
  UNIQUE (session_key, part)
);

CREATE TABLE coverage (
  batch_id TEXT NOT NULL REFERENCES batches(batch_id),
  row_number INTEGER NOT NULL,
  session_key TEXT NOT NULL REFERENCES sessions(session_key),
  cell_id TEXT NOT NULL,
  lat REAL NOT NULL,
  lon REAL NOT NULL,
  protocol TEXT NOT NULL,
  preset TEXT NOT NULL,
  day TEXT NOT NULL,
  n INTEGER NOT NULL,
  snr REAL,
  pending INTEGER NOT NULL,
  PRIMARY KEY (batch_id, row_number)
);

CREATE TABLE revisions (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  version TEXT NOT NULL
);
INSERT INTO revisions(id, version) VALUES (1, 'initial'); -- the one row the Worker updates (a new database needs it)

CREATE INDEX coverage_map ON coverage(lat, lon);
CREATE INDEX coverage_session ON coverage(session_key);

-- Added 2026-12-16 (not yet on the live database): the daily limits count today's batches.
CREATE INDEX batches_received ON batches(received_utc);
