-- Listening history per account, copied from PostHog so each sync asks only for reports received since the last one.
-- One row per daily_listening_report event (id = the event's uuid), or per estimated day before reports began
-- (id = 'est:<day>', from song_played). PostHog drops events after 12 months, so this outlives the source.
-- hours: JSON [ms x 24]. songs: JSON [[title, [artists], spotify_id, album_id, ms, plays], ...].
CREATE TABLE activity_reports (
    user_id   TEXT NOT NULL,
    id        TEXT NOT NULL,
    day       TEXT NOT NULL,
    estimated INTEGER NOT NULL,
    ms        INTEGER NOT NULL,
    plays     INTEGER NOT NULL,
    skips     INTEGER NOT NULL,
    hours     TEXT NOT NULL,
    songs     TEXT NOT NULL,
    PRIMARY KEY (user_id, id)
);
CREATE INDEX activity_reports_day ON activity_reports (user_id, estimated, day);
-- How far each account's copy goes. cursor_us: the newest PostHog arrival time stored, in microseconds.
-- page_us/page_id: set while a long list is being read page by page. est_through: estimated days before this are in.
-- rev: bumped when the account gains an install id, so a sync already running cannot undo the restart.
CREATE TABLE activity_sync (
    user_id     TEXT PRIMARY KEY,
    cursor_us   INTEGER NOT NULL DEFAULT 0,
    page_us     INTEGER,
    page_id     TEXT,
    est_through TEXT,
    tz          TEXT,
    checked_at  INTEGER NOT NULL DEFAULT 0,
    rev         INTEGER NOT NULL DEFAULT 0
);
-- Album names and covers from Spotify, shared by every account.
CREATE TABLE album_names (
    id    TEXT PRIMARY KEY,
    name  TEXT NOT NULL,
    image TEXT
);
