-- SAVTE Field gateway schema, version 2. All times are UTC epoch milliseconds.
CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL) STRICT;

CREATE TABLE users (
  id TEXT PRIMARY KEY,
  username TEXT NOT NULL UNIQUE COLLATE NOCASE,
  display_name TEXT NOT NULL,
  role TEXT NOT NULL CHECK (role IN ('OPERATOR','OFFICER')),
  badge TEXT NOT NULL,
  unit TEXT NOT NULL,
  password_hash TEXT NOT NULL,
  active INTEGER NOT NULL DEFAULT 1 CHECK (active IN (0,1))
) STRICT;

CREATE TABLE refresh_tokens (
  token_hash TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  device TEXT NOT NULL DEFAULT '',
  expires_at INTEGER NOT NULL,
  revoked_at INTEGER
) STRICT;
CREATE INDEX idx_refresh_user ON refresh_tokens(user_id);

CREATE TABLE cameras (
  id TEXT PRIMARY KEY, name TEXT NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL,
  online INTEGER NOT NULL DEFAULT 1 CHECK (online IN (0,1))
) STRICT;

CREATE TABLE roads (
  id TEXT PRIMARY KEY,
  camera_a TEXT NOT NULL REFERENCES cameras(id),
  camera_b TEXT NOT NULL REFERENCES cameras(id),
  distance_m REAL NOT NULL CHECK (distance_m > 0),
  speed_limit_kmh REAL NOT NULL CHECK (speed_limit_kmh > 0),
  CHECK (camera_a <> camera_b), UNIQUE (camera_a, camera_b)
) STRICT;

CREATE TABLE targets (
  id TEXT PRIMARY KEY,
  label TEXT NOT NULL CHECK (length(label) BETWEEN 1 AND 60),
  plate TEXT NOT NULL DEFAULT '',
  plate_reliable INTEGER NOT NULL DEFAULT 1 CHECK (plate_reliable IN (0,1)),
  make TEXT NOT NULL DEFAULT '', model TEXT NOT NULL DEFAULT '',
  color TEXT NOT NULL DEFAULT 'UNKNOWN', body TEXT NOT NULL DEFAULT 'UNKNOWN',
  marks TEXT NOT NULL DEFAULT '',
  priority TEXT NOT NULL DEFAULT 'NORMAL' CHECK (priority IN ('LOW','NORMAL','HIGH')),
  status TEXT NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','PAUSED','CLOSED')),
  photo TEXT,
  last_camera TEXT REFERENCES cameras(id), last_seen_at INTEGER,
  created_by TEXT NOT NULL REFERENCES users(id),
  created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL
) STRICT;
CREATE INDEX idx_targets_status ON targets(status);

CREATE TABLE sightings (
  id TEXT PRIMARY KEY,
  target_id TEXT NOT NULL REFERENCES targets(id),
  camera_id TEXT NOT NULL REFERENCES cameras(id),
  seen_at INTEGER NOT NULL,
  plate_guess TEXT NOT NULL DEFAULT '',
  body TEXT NOT NULL, color TEXT NOT NULL, heading_deg REAL NOT NULL,
  s_appearance REAL NOT NULL CHECK (s_appearance BETWEEN 0 AND 1),
  s_plate REAL CHECK (s_plate BETWEEN 0 AND 1),
  s_type REAL NOT NULL CHECK (s_type BETWEEN 0 AND 1),
  s_timing REAL CHECK (s_timing BETWEEN 0 AND 1),
  threshold REAL NOT NULL, confidence REAL NOT NULL CHECK (confidence BETWEEN 0 AND 1),
  within_window INTEGER NOT NULL CHECK (within_window IN (0,1)),
  evidence TEXT NOT NULL DEFAULT '[]' CHECK (json_valid(evidence)),
  status TEXT NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','CONFIRMED','REJECTED','FLAGGED')),
  decided_by TEXT REFERENCES users(id), decided_at INTEGER, note TEXT NOT NULL DEFAULT '',
  automatic INTEGER NOT NULL DEFAULT 0 CHECK (automatic IN (0,1))   -- confirmed by the rule, not by a person
) STRICT;
CREATE INDEX idx_sightings_time ON sightings(seen_at DESC);
CREATE INDEX idx_sightings_target ON sightings(target_id, seen_at DESC);
CREATE INDEX idx_sightings_pending ON sightings(seen_at DESC) WHERE status = 'PENDING';

CREATE TABLE windows (
  id TEXT PRIMARY KEY,
  target_id TEXT NOT NULL REFERENCES targets(id),
  sighting_id TEXT NOT NULL REFERENCES sightings(id),
  road_id TEXT NOT NULL REFERENCES roads(id),
  from_camera TEXT NOT NULL REFERENCES cameras(id),
  to_camera TEXT NOT NULL REFERENCES cameras(id),
  departed_at INTEGER NOT NULL, start_at INTEGER NOT NULL, end_at INTEGER NOT NULL,
  probability REAL NOT NULL CHECK (probability BETWEEN 0 AND 1),
  state TEXT NOT NULL DEFAULT 'ARMED' CHECK (state IN ('ARMED','HIT','EXPIRED','CANCELLED')),
  CHECK (end_at > start_at)
) STRICT;
CREATE INDEX idx_windows_live ON windows(target_id, to_camera) WHERE state = 'ARMED';

CREATE TABLE decisions (
  id TEXT PRIMARY KEY,                       -- made on the phone, so a retry cannot apply twice
  sighting_id TEXT NOT NULL REFERENCES sightings(id),
  user_id TEXT NOT NULL REFERENCES users(id),
  verdict TEXT NOT NULL CHECK (verdict IN ('CONFIRMED','REJECTED','FLAGGED')),
  note TEXT NOT NULL DEFAULT '',
  decided_at INTEGER NOT NULL, received_at INTEGER NOT NULL,
  lat REAL, lon REAL,
  overrides TEXT                              -- verdict this one replaced, if any
) STRICT;
CREATE INDEX idx_decisions_sighting ON decisions(sighting_id, received_at);

CREATE TABLE audit_log (
  seq INTEGER PRIMARY KEY AUTOINCREMENT,
  at INTEGER NOT NULL, user_id TEXT NOT NULL, actor TEXT NOT NULL, role TEXT NOT NULL,
  action TEXT NOT NULL, entity TEXT NOT NULL, entity_id TEXT NOT NULL,
  detail TEXT NOT NULL DEFAULT '', prev_hash TEXT NOT NULL, hash TEXT NOT NULL UNIQUE
) STRICT;

CREATE TABLE events (
  seq INTEGER PRIMARY KEY AUTOINCREMENT, at INTEGER NOT NULL,
  type TEXT NOT NULL, data TEXT NOT NULL CHECK (json_valid(data))
) STRICT;

-- The log is append-only: the database itself refuses edits, not only the code.
CREATE TRIGGER audit_no_update BEFORE UPDATE ON audit_log BEGIN SELECT RAISE(ABORT, 'audit log is append-only'); END;
CREATE TRIGGER audit_no_delete BEFORE DELETE ON audit_log BEGIN SELECT RAISE(ABORT, 'audit log is append-only'); END;
CREATE TRIGGER decisions_no_update BEFORE UPDATE ON decisions BEGIN SELECT RAISE(ABORT, 'decisions are append-only'); END;
CREATE TRIGGER decisions_no_delete BEFORE DELETE ON decisions BEGIN SELECT RAISE(ABORT, 'decisions are append-only'); END;
