-- PulseMesh Free Atomic & Zero-Knowledge Encrypted Username Relay (Cloudflare D1 / SQLite)

CREATE TABLE IF NOT EXISTS users (
    username TEXT PRIMARY KEY,
    node_id TEXT NOT NULL,
    display_name TEXT NOT NULL,
    public_key_b64 TEXT NOT NULL,
    salt_hex TEXT NOT NULL,
    pin_vault TEXT NOT NULL,
    recovery_vault TEXT NOT NULL,
    auth_verifier_hash TEXT NOT NULL,
    unlock_verifier_hash TEXT NOT NULL DEFAULT '',
    signature_b64 TEXT NOT NULL,
    claimed_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL,
    backup_blob TEXT NOT NULL DEFAULT '',
    backup_updated_at INTEGER NOT NULL DEFAULT 0,
    recovery_verifier_hash TEXT NOT NULL DEFAULT ''
);

CREATE TABLE IF NOT EXISTS inbox (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    recipient TEXT NOT NULL,
    envelope TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    -- Keyed hash of the sender's network, different for every recipient. Existing databases: see migrations/.
    sender_tag TEXT NOT NULL DEFAULT ''
);

CREATE INDEX IF NOT EXISTS idx_inbox_recipient_id ON inbox (recipient, id);
CREATE INDEX IF NOT EXISTS idx_inbox_created_at ON inbox (created_at);

-- Keyed hash of a deleted name, kept 400 days so that its old public record cannot claim it again.
CREATE TABLE IF NOT EXISTS deleted_names (
    name_hash TEXT PRIMARY KEY,
    claimed_at INTEGER NOT NULL,
    deleted_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS rate_limits (
    bucket TEXT PRIMARY KEY,
    hits INTEGER NOT NULL,
    window_start INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS auth_challenges (
    nonce TEXT PRIMARY KEY,
    username TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_auth_challenges_expires_at ON auth_challenges (expires_at);

CREATE TABLE IF NOT EXISTS vault_lockouts (
    username TEXT PRIMARY KEY,
    failed_attempts INTEGER NOT NULL DEFAULT 0,
    locked_until INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS push_subscriptions (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    username TEXT NOT NULL,
    endpoint TEXT NOT NULL UNIQUE,
    p256dh TEXT NOT NULL,
    auth TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_push_subscriptions_username ON push_subscriptions (username);

-- Lets the per network limit be counted without reading the envelopes. On a database made before sender_tag existed
-- this line fails: run the files in migrations/ first.
CREATE INDEX IF NOT EXISTS idx_inbox_recipient_sender ON inbox (recipient, sender_tag);

-- Upgrading a registry created before unlock_verifier_hash existed (CREATE TABLE IF NOT EXISTS does not add
-- columns, and registration fails with a 500 without it). Run once, then run this file:
--   ALTER TABLE users ADD COLUMN unlock_verifier_hash TEXT NOT NULL DEFAULT '';
