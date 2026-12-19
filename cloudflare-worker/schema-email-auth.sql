-- MeloPair email authentication schema (Cloudflare D1)
--
-- The Worker module creates these lazily on first use, so running this file is
-- optional. It is here for reproducible deployments:
--
--   wrangler d1 execute melopair --remote --file=./schema-email-auth.sql

CREATE TABLE IF NOT EXISTS email_accounts (
  uid           TEXT PRIMARY KEY,
  email         TEXT NOT NULL UNIQUE,
  name          TEXT NOT NULL DEFAULT '',
  password_hash TEXT NOT NULL,
  created_at    INTEGER NOT NULL,
  updated_at    INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS refresh_tokens (
  token_hash TEXT PRIMARY KEY,
  uid        TEXT NOT NULL,
  expires_at INTEGER NOT NULL,
  created_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_refresh_tokens_uid ON refresh_tokens (uid);
