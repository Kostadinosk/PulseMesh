-- Run once on an existing database, before deploying the Worker that remembers deleted names:
--   npx wrangler d1 execute pulsemesh_registry --remote --file=./migrations/2026-12-deleted-names.sql
-- Keyed hash of a deleted name, kept 400 days so that its old public record cannot claim it again.
CREATE TABLE IF NOT EXISTS deleted_names (
    name_hash TEXT PRIMARY KEY,
    claimed_at INTEGER NOT NULL,
    deleted_at INTEGER NOT NULL
);
