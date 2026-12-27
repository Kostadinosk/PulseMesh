-- Run once on an existing database, before deploying the Worker that limits waiting messages per network:
--   npx wrangler d1 execute pulsemesh_registry --remote --file=./migrations/2026-12-inbox-sender-tag.sql
ALTER TABLE inbox ADD COLUMN sender_tag TEXT NOT NULL DEFAULT '';
CREATE INDEX IF NOT EXISTS idx_inbox_recipient_sender ON inbox (recipient, sender_tag);
-- Keyed hash of a deleted name, kept 400 days so that its old public record cannot claim it again.
CREATE TABLE IF NOT EXISTS deleted_names (
    name_hash TEXT PRIMARY KEY,
    claimed_at INTEGER NOT NULL,
    deleted_at INTEGER NOT NULL
);
