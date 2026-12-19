-- MeloPair D1 schema (binding: DB, database: melopair_db)
-- Apply with:  npm run db:init
-- Safe to re-run: every statement is IF NOT EXISTS.
-- Column sets match the queries in index.js exactly.

PRAGMA foreign_keys = ON;

-- ---------------------------------------------------------------- accounts ---

CREATE TABLE IF NOT EXISTS users (
  uid         TEXT PRIMARY KEY,
  email       TEXT NOT NULL DEFAULT '',
  name        TEXT NOT NULL DEFAULT 'MeloPair User',
  avatar_url  TEXT NOT NULL DEFAULT '',
  updated_at  INTEGER NOT NULL DEFAULT 0
);

-- Email/password accounts. Passwords are stored as pbkdf2$<iters>$<salt>$<hash>.
CREATE TABLE IF NOT EXISTS email_accounts (
  uid           TEXT PRIMARY KEY,
  email         TEXT NOT NULL UNIQUE,
  name          TEXT NOT NULL DEFAULT 'MeloPair User',
  password_hash TEXT NOT NULL,
  created_at    INTEGER NOT NULL,
  updated_at    INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_email_accounts_email ON email_accounts (email);

-- Rotating refresh tokens, stored only as SHA-256 hashes.
CREATE TABLE IF NOT EXISTS refresh_tokens (
  token_hash  TEXT PRIMARY KEY,
  uid         TEXT NOT NULL,
  expires_at  INTEGER NOT NULL,
  created_at  INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_refresh_tokens_uid ON refresh_tokens (uid);

-- ------------------------------------------------------------------- sync ---

CREATE TABLE IF NOT EXISTS liked_songs (
  uid         TEXT NOT NULL,
  track_id    TEXT NOT NULL,
  title       TEXT NOT NULL DEFAULT '',
  artist      TEXT NOT NULL DEFAULT '',
  artwork_url TEXT NOT NULL DEFAULT '',
  duration_ms INTEGER NOT NULL DEFAULT 0,
  source      TEXT NOT NULL DEFAULT 'youtube',
  added_at    INTEGER NOT NULL DEFAULT 0,
  deleted     INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (uid, track_id)
);
CREATE INDEX IF NOT EXISTS idx_liked_songs_uid_added ON liked_songs (uid, added_at);

CREATE TABLE IF NOT EXISTS playlists (
  uid         TEXT NOT NULL,
  playlist_id TEXT NOT NULL,
  name        TEXT NOT NULL DEFAULT '',
  tracks_json TEXT NOT NULL DEFAULT '[]',
  updated_at  INTEGER NOT NULL DEFAULT 0,
  deleted     INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (uid, playlist_id)
);
CREATE INDEX IF NOT EXISTS idx_playlists_uid_updated ON playlists (uid, updated_at);

CREATE TABLE IF NOT EXISTS lyric_offsets (
  uid        TEXT NOT NULL,
  track_id   TEXT NOT NULL,
  offset_ms  INTEGER NOT NULL DEFAULT 0,
  updated_at INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (uid, track_id)
);
CREATE INDEX IF NOT EXISTS idx_lyric_offsets_uid_updated ON lyric_offsets (uid, updated_at);

CREATE TABLE IF NOT EXISTS handoff (
  uid         TEXT PRIMARY KEY,
  track_json  TEXT NOT NULL DEFAULT '{}',
  queue_json  TEXT NOT NULL DEFAULT '[]',
  position_ms INTEGER NOT NULL DEFAULT 0,
  device_name TEXT NOT NULL DEFAULT '',
  updated_at  INTEGER NOT NULL DEFAULT 0
);

-- ------------------------------------------------------- Phase 1-4 features ---

CREATE TABLE IF NOT EXISTS context_profiles (
  id         TEXT NOT NULL,
  user_id    TEXT NOT NULL,
  name       TEXT NOT NULL,
  state_json TEXT NOT NULL DEFAULT '{}',
  updated_at INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (user_id, id)
);

CREATE TABLE IF NOT EXISTS track_trims (
  track_id      TEXT PRIMARY KEY,
  intro_end_ms  INTEGER NOT NULL DEFAULT 0,
  outro_start_ms INTEGER NOT NULL DEFAULT 0,
  votes         INTEGER NOT NULL DEFAULT 1,
  updated_at    INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS smart_playlists (
  id         TEXT NOT NULL,
  user_id    TEXT NOT NULL,
  name       TEXT NOT NULL,
  rules_json TEXT NOT NULL DEFAULT '{}',
  updated_at INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (user_id, id)
);

CREATE TABLE IF NOT EXISTS user_library_tracks (
  user_id        TEXT NOT NULL,
  track_id       TEXT NOT NULL,
  bpm            REAL NOT NULL DEFAULT 0,
  energy         REAL NOT NULL DEFAULT 0.5,
  release_year   INTEGER NOT NULL DEFAULT 0,
  play_count     INTEGER NOT NULL DEFAULT 0,
  skip_count     INTEGER NOT NULL DEFAULT 0,
  added_at       INTEGER NOT NULL DEFAULT 0,
  last_played_at INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (user_id, track_id)
);

CREATE TABLE IF NOT EXISTS track_lineage (
  track_id     TEXT PRIMARY KEY,
  lineage_json TEXT NOT NULL DEFAULT '{}',
  cached_at    INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS lyric_translations (
  track_id    TEXT NOT NULL,
  target_lang TEXT NOT NULL,
  lines_json  TEXT NOT NULL DEFAULT '[]',
  cached_at   INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (track_id, target_lang)
);

CREATE TABLE IF NOT EXISTS music_postcards (
  id            TEXT PRIMARY KEY,
  sender_id     TEXT NOT NULL,
  track_id      TEXT NOT NULL,
  start_ms      INTEGER NOT NULL DEFAULT 0,
  end_ms        INTEGER NOT NULL DEFAULT 0,
  lyric_snippet TEXT NOT NULL DEFAULT '',
  note          TEXT NOT NULL DEFAULT '',
  created_at    INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS track_pockets (
  id             TEXT PRIMARY KEY,
  video_id       TEXT NOT NULL,
  title          TEXT NOT NULL,
  artist         TEXT NOT NULL,
  thumbnail_url  TEXT DEFAULT '',
  start_ms       INTEGER NOT NULL,
  bpm            REAL NOT NULL,
  signature_json TEXT NOT NULL,
  hit_count      INTEGER DEFAULT 1,
  created_at     INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_track_pockets_bpm ON track_pockets (bpm);
CREATE INDEX IF NOT EXISTS idx_track_pockets_video ON track_pockets (video_id, start_ms);
