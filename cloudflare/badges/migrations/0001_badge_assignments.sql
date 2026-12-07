CREATE TABLE badge_assignments (
    telegram_user_id TEXT NOT NULL CHECK (
        length(telegram_user_id) BETWEEN 1 AND 16
        AND telegram_user_id NOT GLOB '*[^0-9]*'
        AND substr(telegram_user_id, 1, 1) BETWEEN '1' AND '9'
        AND (
            length(telegram_user_id) < 16
            OR telegram_user_id <= '4503599627370495'
        )
    ),
    badge_id TEXT NOT NULL CHECK (
        length(badge_id) BETWEEN 1 AND 32
        AND substr(badge_id, 1, 1) BETWEEN 'a' AND 'z'
        AND badge_id NOT GLOB '*[^a-z0-9_-]*'
    ),
    label TEXT NOT NULL CHECK (
        length(label) BETWEEN 1 AND 64
        AND length(trim(label)) > 0
    ),
    color TEXT NOT NULL CHECK (
        length(color) = 7
        AND substr(color, 1, 1) = '#'
        AND substr(color, 2) NOT GLOB '*[^0-9a-fA-F]*'
    ),
    is_public INTEGER NOT NULL DEFAULT 1 CHECK (is_public IN (0, 1)),
    expires_at INTEGER CHECK (
        expires_at IS NULL
        OR (typeof(expires_at) = 'integer' AND expires_at > 0)
    ),
    assigned_at INTEGER NOT NULL DEFAULT (unixepoch()),
    updated_at INTEGER NOT NULL DEFAULT (unixepoch()),
    PRIMARY KEY (telegram_user_id, badge_id)
) WITHOUT ROWID;

CREATE INDEX badge_assignments_public_by_user
    ON badge_assignments (telegram_user_id, badge_id)
    WHERE is_public = 1;
