-- Apply the same migration directory independently to DB_0, DB_1 and DB_2.
-- Never silently discard assignments from the previously deployed plaintext DB.
-- D1 applies each migration transactionally; this CHECK stops a nonempty upgrade.
CREATE TABLE legacy_badges_must_be_migrated (
    empty INTEGER NOT NULL CHECK (empty = 1)
);
INSERT INTO legacy_badges_must_be_migrated (empty)
    SELECT CASE WHEN EXISTS (SELECT 1 FROM badge_assignments) THEN 0 ELSE 1 END;
DROP TABLE legacy_badges_must_be_migrated;
DROP TABLE badge_assignments;

-- No Telegram IDs, badge IDs, display fields, visibility or request status in SQL.
-- Keys are domain-separated HMAC-SHA-256 digests; payloads are AES-256-GCM envelopes.
CREATE TABLE storage_metadata (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    payload TEXT NOT NULL CHECK (length(payload) BETWEEN 42 AND 16384 AND payload GLOB '1.*.*')
);

CREATE TABLE badge_records (
    user_key TEXT NOT NULL CHECK (length(user_key) = 64 AND user_key NOT GLOB '*[^0-9a-f]*'),
    badge_key TEXT NOT NULL CHECK (length(badge_key) = 64 AND badge_key NOT GLOB '*[^0-9a-f]*'),
    payload TEXT NOT NULL CHECK (length(payload) BETWEEN 42 AND 16384 AND payload GLOB '1.*.*'),
    PRIMARY KEY (user_key, badge_key)
) WITHOUT ROWID;

CREATE TABLE badge_requests (
    user_key TEXT PRIMARY KEY CHECK (length(user_key) = 64 AND user_key NOT GLOB '*[^0-9a-f]*'),
    payload TEXT NOT NULL CHECK (length(payload) BETWEEN 42 AND 16384 AND payload GLOB '1.*.*'),
    -- NULL means pending: no public submission can replace it. Reviews allow a
    -- new request after a further 24 hours, without exposing that state publicly.
    next_allowed_at INTEGER CHECK (next_allowed_at IS NULL OR (typeof(next_allowed_at) = 'integer' AND next_allowed_at > 0))
) WITHOUT ROWID;

CREATE TABLE badge_audit (
    seq INTEGER PRIMARY KEY AUTOINCREMENT,
    event_key TEXT NOT NULL UNIQUE CHECK (length(event_key) = 64 AND event_key NOT GLOB '*[^0-9a-f]*'),
    payload TEXT NOT NULL CHECK (length(payload) BETWEEN 42 AND 16384 AND payload GLOB '1.*.*')
);

-- Only pseudonymous keyed sources, time windows and counters are unencrypted.
CREATE TABLE request_rate_limits (
    source_key TEXT PRIMARY KEY CHECK (length(source_key) = 64 AND source_key NOT GLOB '*[^0-9a-f]*'),
    hour_start INTEGER NOT NULL CHECK (typeof(hour_start) = 'integer' AND hour_start >= 0),
    hour_count INTEGER NOT NULL CHECK (hour_count BETWEEN 1 AND 5),
    day_start INTEGER NOT NULL CHECK (typeof(day_start) = 'integer' AND day_start >= 0),
    day_count INTEGER NOT NULL CHECK (day_count BETWEEN 1 AND 20),
    expires_at INTEGER NOT NULL CHECK (typeof(expires_at) = 'integer' AND expires_at > 0)
) WITHOUT ROWID;

CREATE INDEX request_rate_limits_expiry ON request_rate_limits (expires_at);
