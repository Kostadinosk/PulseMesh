-- Run once on an existing database, so that a new device can sign in with the Recovery Key alone:
--   npx wrangler d1 execute pulsemesh_registry --remote --file=./migrations/2026-12-recovery-verifier.sql
ALTER TABLE users ADD COLUMN recovery_verifier_hash TEXT NOT NULL DEFAULT '';
