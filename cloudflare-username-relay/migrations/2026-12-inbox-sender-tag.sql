-- Run once on an existing database, before deploying the Worker that limits waiting messages per network:
--   npx wrangler d1 execute pulsemesh_registry --remote --file=./migrations/2026-12-inbox-sender-tag.sql
ALTER TABLE inbox ADD COLUMN sender_tag TEXT NOT NULL DEFAULT '';
