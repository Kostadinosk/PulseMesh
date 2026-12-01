# PulseMesh Blind Relay Protocol Specification (`docs/RELAY_PROTOCOL.md`)

> **Protocol Version**: `/v1` (wire-compatible with shipped PulseMesh `v2.1.4` through `v2.1.8+` Android and Web PWA clients).
> **License & Governance**: Implementation-independent specification. Any operator may self-host a compliant server with zero dependence on Cloudflare, `ntfy.sh`, GitHub, or any single infrastructure provider.

---

## 1. Design Principles

1. **Implementation Independence**: This specification defines the HTTP/JSON and WebSocket wire contract independently of any cloud runtime. Storage is abstracted behind a minimal repository interface so SQLite, PostgreSQL, and Cloudflare D1 adapters are drop-in equivalents verified by one shared contract test suite.
2. **Blind Relay Property**: A compliant relay stores and forwards **only opaque ciphertext** (`pinVault`, `recoveryVault`, `envelope`, `backupBlob`) plus the minimum routing metadata needed for delivery and abuse prevention. The relay never receives plaintext messages, private identity keys, or vault passphrases.
3. **Zero Silent Default Operator**: Clients in `v2.1.8+` maintain a user-editable list of relays (configured via Settings or QR/link import) with optional TLS certificate/public-key pinning and explicit active-relay display. `ntfy.sh` is removed from claims and channels.
4. **Backward Wire Compatibility**: Shipped `v2.1.4` to `v2.1.6` clients continue to interoperate with `/v1` servers without breaking existing accounts or inboxes.

---

## 2. Common Wire Conventions

- **Transport**: HTTPS (TLS 1.2+) and WSS in production. Local development/testing may bind loopback HTTP.
- **Encoding**: JSON UTF-8 (`Content-Type: application/json; charset=utf-8`), `Cache-Control: no-store` on all dynamic responses.
- **Timestamps**: Unix epoch milliseconds (`int64`).
- **Username Normalization & Scoping**:
  - Local username part MUST match `^[a-z0-9_-]{3,24}$` after trimming, stripping any leading `@`, lowercasing, and filtering disallowed characters.
  - **Relay-Scoped Names (`v2.1.8+`)**: Clients address users as `name@relay-host` (for example `alice@relay.example.org`), eliminating any single global username registry. On the wire, a relay host serves its local `name` partition on `/v1/users/:username` and `/v1/inbox/:username`. Legacy bare `@name` identifiers stored by pre-`v2.1.8` clients are migrated locally to `name@<configured-relay-host>`.
- **ECDSA P-256 Signatures**:
  - Public keys are NIST `P-256` (`secp256r1`) X.509 `SubjectPublicKeyInfo` (SPKI) DER, standard Base64.
  - Signatures are `ECDSA` with `SHA-256` over UTF-8 canonical transcripts, Base64-encoded.
  - Compliant servers MUST accept **both** ASN.1 DER `(r, s)` signatures (Android JCA) and 64-byte IEEE P1363 `r || s` signatures (WebCrypto).

---

## 3. Authentication Schemes

Authenticated endpoints accept either a bearer auth token or a single-use ECDSA challenge signature:

### 3.1 Auth Token (`token` mode)
- Supplied via header `X-PulseMesh-Auth` or `X-PM-Auth`, JSON field `authToken`, or WebSocket query parameter `token`.
- Server computes `lowercase_hex(SHA-256("PM_AUTH_V2:" + authToken))` and compares in constant time against the stored `auth_verifier_hash`.

### 3.2 Single-Use ECDSA Challenge (`ecdsa_challenge` mode)
- Client first calls `POST /v1/users/:username/challenge` to obtain a 32-byte random hex `nonce` valid for `60,000 ms`.
- Client supplies `X-PM-Nonce` (or JSON `nonce` / WS query `nonce`) and `X-PM-Signature` (or JSON `sig` / WS query `sig`).
- Server verifies `ECDSA_P256_SHA256(public_key_b64, "PM_AUTH_CHALLENGE|" + username + "|" + nonce, sig)` and atomically consumes the non-expired nonce (deleting it so it cannot be replayed).

### 3.3 Vault Unlock Proof (`POST /v1/users/:username/vault` only)
- Supplied via header `X-PulseMesh-Unlock-Proof` or JSON `unlockProof` (derived client-side via `600,000`-iteration `PBKDF2-HMAC-SHA256`), plus optional `legacyUnlockProof` (`100,000`-iteration legacy proof for pre-`v2.1.6` account recovery).
- Server computes `lowercase_hex(SHA-256("PM_VAULT_PROOF_V3:" + proof))` and compares in constant time against `unlock_verifier_hash`.
- Also accepts `ECDSA_P256_SHA256(public_key_b64, "PM_VAULT_CHALLENGE|" + username + "|" + nonce, sig)` with a consumed challenge nonce.
- Protected by per-username failure tracking: after `5` failed attempts, the server locks vault retrieval for `15 min * 2^min(4, failures - 5)` (up to 4 hours) and returns `HTTP 423 Locked` with `retryAfterMs`.

---

## 4. HTTP and WebSocket Endpoint Reference (`/v1`)

### 4.1 `GET /v1/health` (alias `GET /health`)
Returns relay liveness and optional capabilities.
- **Auth**: None.
- **Response `200 OK`**:
  ```json
  {
    "ok": true,
    "service": "pulsemesh-e2ee-relay",
    "version": 3,
    "realtimeWs": true,
    "turnConfigured": true,
    "unifiedPushSupported": true
  }
  ```

### 4.2 `POST /v1/users/claim`
Atomic first-come-first-serve username registration.
- **Auth**: Self-signed ECDSA claim proof.
- **Rate Limit**: `30` requests / `60 min` per client IP (`429` when exceeded).
- **Request Body**:
  ```json
  {
    "username": "alice",
    "nodeId": "0x4F2A...",
    "displayName": "Alice",
    "publicKeyBase64": "<Base64 P-256 SPKI>",
    "saltHex": "<hex salt>",
    "pinVault": "PV3:<opaque ciphertext>",
    "recoveryVault": "PV3:<opaque ciphertext>",
    "authVerifierHash": "<64-hex SHA-256>",
    "unlockVerifierHash": "<64-hex SHA-256>",
    "sig": "<Base64 ECDSA signature>",
    "claimedAt": 1764500000000
  }
  ```
- **Verification**: Server MUST verify `ECDSA(publicKeyBase64, "PM_CLAIM_V2|" + username + "|" + nodeId + "|" + publicKeyBase64 + "|" + claimedAt, sig)` and insert atomically with a unique constraint on `username`.
- **Responses**:
  - `201 Created`: `{"ok": true, "username": "alice", "claimedAt": 1764500000000}`
  - `409 Conflict`: `{"error": "Username already claimed", "code": "ALREADY_CLAIMED"}`
  - `400 Bad Request` on invalid fields or invalid signature.

### 4.3 `POST /v1/users/:username/challenge`
Issues a single-use 60-second authentication nonce.
- **Auth**: None.
- **Rate Limit**: `60` requests / `1 min` per client IP.
- **Responses**:
  - `200 OK`: `{"ok": true, "username": "alice", "nonce": "<64-hex>", "expiresAt": 1764500060000}`
  - `404 Not Found` if username does not exist.

### 4.4 `POST /v1/users/:username/vault`
Retrieves the user's encrypted identity vault under rate-limiting and exponential lockout.
- **Auth**: Auth token, `PM_AUTH_CHALLENGE` signature, `PM_VAULT_CHALLENGE` signature, or `unlockProof` (`legacyUnlockProof`).
- **Rate Limit**: `30` requests / `15 min` per client IP, plus `5`-failure exponential lockout per username (`HTTP 423`).
- **Responses**:
  - `200 OK` (clears lockout counter):
    ```json
    {
      "ok": true,
      "v": 3,
      "username": "alice",
      "saltHex": "<hex>",
      "pinVault": "PV3:...",
      "recoveryVault": "PV3:..."
    }
    ```
  - `401 Unauthorized`: `{"error": "Unauthorized vault unlock", "remainingAttempts": 4}`
  - `423 Locked`: `{"error": "Vault temporarily locked due to failed unlock attempts", "retryAfterMs": 900000}`

### 4.5 `GET /v1/users/:username`
Public identity directory lookup.
- **Auth**: None.
- **Rate Limit**: `180` requests / `1 min` per client IP.
- **Security Requirement**: MUST return **ONLY** public identity fields. MUST NEVER return `pinVault`, `recoveryVault`, `saltHex`, `authVerifierHash`, `unlockVerifierHash`, or `backupBlob`.
- **Response `200 OK`**:
  ```json
  {
    "v": 3,
    "username": "alice",
    "nodeId": "0x4F2A...",
    "displayName": "Alice",
    "publicKeyBase64": "<Base64 P-256 SPKI>",
    "sig": "<Base64 ECDSA claim sig>",
    "claimedAt": 1764500000000
  }
  ```

### 4.6 `PUT /v1/users/:username`
Authenticated account update (display name, rotated identity key, or `v2.1.8` `PV3:` 12-character passphrase upgrade).
- **Auth**: Auth token, `ecdsa_challenge`, OR `X-PM-Signature` signed by the existing `public_key_b64` over `PM_CLAIM_V2|<username>|<newNodeId>|<newPubKey>|<existing.claimedAt>`.
- **Verification**: Body `sig` MUST also verify under `newPubKey` over the same `PM_CLAIM_V2` transcript. Optional `pinVault`, `recoveryVault`, and `unlockVerifierHash` update non-empty fields atomically.
- **Response `200 OK`**: `{"ok": true, "username": "alice"}` (or `403` / `400` / `404`).

### 4.7 `DELETE /v1/users/:username`
Permanent account deletion.
- **Auth**: Auth token, `ecdsa_challenge`, OR `X-PM-Signature` over `"DELETE|" + username` verified against stored `public_key_b64`.
- **Behavior**: Deletes user record, all queued inbox envelopes, vault lockout state, challenges, and push subscriptions.
- **Response `200 OK`**: `{"ok": true, "username": "alice", "deleted": true}` (or `alreadyDeleted: true`).

### 4.8 `POST /v1/inbox/:username`
Deposits an opaque encrypted message envelope into the recipient's mailbox.
- **Auth**: None (open blind dropbox for existing registered recipients).
- **Rate Limits**: `120` requests / `1 min` per sender IP AND `300` requests / `1 min` per recipient.
- **Quotas & Retention**:
  - Max envelope body: `65,536` bytes (`413 Payload Too Large` if exceeded).
  - TTL: `30 days` (`2,592,000,000 ms`); expired rows are pruned.
  - Per-recipient cap: `500` queued envelopes (FIFO eviction of oldest rows when full).
- **Realtime Wakeup**: Triggers an `INBOX_WAKEUP` event on the recipient's `inbox:<username>` WebSocket room and dispatches registered UnifiedPush / Web Push wakeups (containing no message plaintext).
- **Response `201 Created`**: `{"ok": true, "id": 42}`

### 4.9 `GET /v1/inbox/:username?after=<cursorId>`
Fetches queued encrypted envelopes after `after` (default `0`), ascending by `id`, max `100` rows per request.
- **Auth**: Required (`token` or `ecdsa_challenge`; `401` otherwise).
- **Rate Limit**: `180` requests / `1 min` per client IP.
- **Response `200 OK`**:
  ```json
  {
    "messages": [
      { "id": 42, "envelope": "<opaque E2EE payload>", "created_at": 1764500123456 }
    ],
    "nextCursor": 42
  }
  ```

### 4.10 `DELETE /v1/inbox/:username[?upToId=<id>]` and `POST /v1/inbox/:username/ack`
Deletes acknowledged envelopes for the authenticated recipient.
- **Auth**: `token` or `ecdsa_challenge` (`POST .../ack` also accepts legacy `ECDSA(pubKey, "ACK|" + recipient + "|" + upToId, sig)`).
- **Responses**:
  - `DELETE`: `{"ok": true, "deleted": true}`
  - `POST .../ack`: `{"ok": true, "ackedUpTo": 42}`

### 4.11 `GET /v1/users/:username/backup` and `PUT /v1/users/:username/backup`
Authenticated encrypted account backup blob (`PMB1:`, `PMB2:`, or `PMBK2:` prefix; max `524,288` bytes).
- **Auth**: Required (`token` or `ecdsa_challenge`; `401` otherwise).
- **Responses**:
  - `GET 200 OK`: `{"ok": true, "username": "alice", "backupBlob": "PMB2:...", "updatedAt": 1764500000000}`
  - `PUT 200 OK`: `{"ok": true, "username": "alice", "updatedAt": 1764500500000}`

### 4.12 `GET /v1/realtime/ws`
Authenticated WebSocket room for instant inbox wakeups, WebRTC signaling, and encrypted voice/DTN frames.
- **Auth**: Required (`username` + `token` or `nonce` + `sig` via headers or query params).
- **Query Params**: `username`, `room` (default `inbox:<username>`, sanitized to `[a-zA-Z0-9_:-]{1,64}`).
- **Server Welcome Frame**:
  `{"type": "REALTIME_READY", "username": "alice", "peersOnline": 1, "timestamp": 1764500000000}`
- **Client Frames**:
  - `{"type": "PING"}` -> server replies `{"type": "PONG", "timestamp": ...}`.
  - Other JSON frames -> server stamps `verifiedSender` and `serverTs` and forwards to all other sockets in the same room (or only sockets tagged with `dstUsername` if specified).
  - Binary frames -> relayed verbatim to all other sockets in the same room.
- **Inbox Wakeup Frame**:
  `{"type": "INBOX_WAKEUP", "id": 42, "recipient": "alice", "createdAt": 1764500123456}`

### 4.13 `POST /v1/turn/credentials`
Mints short-lived ICE/TURN credentials for WebRTC calls.
- **Auth**: Required (`token` or `ecdsa_challenge`).
- **Rate Limit**: `30` requests / `60 min` per `(username, clientIp)`.
- **Self-Hosted Standard (coturn REST HMAC, RFC draft-uberti-behave-turn-rest)**:
  - Server constructs `turnUsername = "<unixExpirySeconds>:<username>"` (default TTL `14400` s) and `credential = Base64(HMAC-SHA1(COTURN_STATIC_SECRET, turnUsername))`, returning configured `turn:` / `turns:` URIs plus configurable `stun:` URIs.
  - Cloudflare adapter may optionally mint Cloudflare Calls credentials; if no TURN secret is configured, returns the operator's configurable STUN list (`provider: "stun-fallback"`).
- **Response `200 OK`**:
  ```json
  {
    "ok": true,
    "provider": "coturn-hmac",
    "iceServers": [
      {
        "urls": ["turn:turn.example.org:3478?transport=udp", "turns:turn.example.org:5349?transport=tcp"],
        "username": "1764514400:alice",
        "credential": "<Base64 HMAC-SHA1>"
      }
    ]
  }
  ```

### 4.14 `GET /v1/push/vapid-public-key` and `POST` / `DELETE /v1/push/subscribe`
Manages push wakeup endpoints (maximum 5 FIFO endpoints per username; `30` subscribes/hr per user+IP).
- **Android (`v2.1.8+`)**: Uses **UnifiedPush** (any self-hosted distributor such as ntfy or NextPush, zero FCM). A UnifiedPush subscription supplies `mode: "unifiedpush"` and an HTTPS distributor `endpoint` (no `p256dh`/`auth` required for plain wakeup pings, or optional RFC 8291 encryption keys).
- **iOS 16.4+ / Desktop PWA**: Uses standard VAPID Web Push (`endpoint`, `keys.p256dh`, `keys.auth`). Note that browser Web Push still traverses Apple (APNs) or Google/Mozilla push gateways to deliver the wakeup signal; payloads carry zero message plaintext.

---

## 5. Blind Relay Property & Operator-Visible Metadata

A relay operator has full access to the host OS, database, and TLS termination. Even a compromised operator **cannot** read `PMDR3:` DM plaintexts, `PM3:` channel plaintexts, `PV3:` identity vaults, or `PMBK2:` backups.

| Data Category | Visible to Relay Operator? | Stored at Rest? | Notes |
| :--- | :---: | :---: | :--- |
| Message plaintext, call audio, file contents | **No** | **No** | Encrypted end-to-end before leaving the client. |
| Identity private key, vault passphrase | **No** | **No** | Vaults are `PV3:` ciphertext; server only sees hashed verifiers. |
| Client IP address | **Yes** | Rate-limit buckets only (short window) | Used for per-IP rate limiting; avoid persistent IP access logs. |
| Registered usernames & public keys (`publicKeyBase64`, `nodeId`, `displayName`) | **Yes** | Yes (`users` table) | Needed for public directory lookup and signature verification. |
| Recipient mailbox ID, envelope byte size, arrival timestamp | **Yes** | Yes (`inbox` table, deleted on ACK or 30d TTL) | Required for store-and-forward queuing and quotas. |
| WebSocket room names, connection times, active peer counts | **Yes** | In-memory only | Reveals who is online and approximate call/chat timing. |
| Push subscription endpoint URLs | **Yes** | Yes (`push_subscriptions` table) | Reveals which UnifiedPush distributor or browser push service is used. |

---

## 6. Reference Server Architecture & Implementation Choice

### 6.1 Go vs TypeScript on Node.js

To replace Cloudflare Workers as the mandatory backend, we will ship a portable open-source reference server under `relay-server/` (Docker + `docker-compose.yml` + `coturn` + Caddy TLS guide). We evaluated **Go** vs **TypeScript on Node.js**:

| Criterion | Option A: Go (`relay-server/` in Go 1.23+) | Option B: TypeScript on Node.js 22+ |
| :--- | :--- | :--- |
| **Deployment footprint (Docker image & RAM)** | **Single static binary** (~15 to 20 MB distroless/Alpine image, ~15 to 30 MB idle RAM on a small VPS or Raspberry Pi). | Node runtime + `node_modules` (~120 to 180 MB image, ~60 to 120 MB idle RAM). |
| **Cryptographic primitives** | Standard library `crypto/ecdsa` (P-256), `crypto/sha256`, `crypto/hmac`, `crypto/subtle.ConstantTimeCompare` with zero external crypto packages. | Built-in Node `crypto` / WebCrypto (mirrors `worker.js` directly). |
| **Database drivers (SQLite + Postgres)** | `modernc.org/sqlite` (pure-Go BSD-3-Clause, zero CGO cross-compilation pain) + `github.com/jackc/pgx/v5` (MIT). | `node:sqlite` / `better-sqlite3` (native C++ addon rebuilds) + `pg`. |
| **Concurrency & In-Process WebSocket Hub** | Native goroutines + channels with `github.com/coder/websocket` (ISC); handles thousands of concurrent WebSockets cleanly with low memory. | Single-threaded event loop with `ws` (MIT); also very capable. |
| **Shared contract testing with `cloudflare-username-relay/`** | Black-box HTTP + WebSocket contract test suite (run against both `relay-server` and `wrangler dev` / worker fetch harness). | Same black-box HTTP + WebSocket contract suite (and can import JS helpers directly). |
| **Supply-chain & maintenance risk** | Tiny `go.mod` (~3 direct deps), zero npm lockfile churn, deterministic builds. | Larger `node_modules` transitive tree. |

### 6.2 Recommendation: **Go**

We recommend **Go** for `relay-server/`:

1. **Best fit for self-hosters**: Community and disaster-response operators frequently deploy relays on low-memory ARM SBCs (Raspberry Pi) or minimal VPS instances. A single static Go binary in a ~20 MB container with ~20 MB RAM usage and zero runtime dependencies is dramatically simpler and safer to operate long-term than a Node.js container.
2. **Clean Storage Interface**:
   ```go
   type RelayStore interface {
       ClaimUser(ctx context.Context, rec UserClaimRecord) (created bool, err error)
       GetUser(ctx context.Context, username string) (*UserRecord, error)
       UpdateUser(ctx context.Context, username string, upd UserUpdate) error
       DeleteUser(ctx context.Context, username string) (existed bool, err error)
       CreateChallenge(ctx context.Context, username, nonce string, createdAt, expiresAt int64) error
       ConsumeChallenge(ctx context.Context, username, nonce string, now int64) (bool, error)
       GetVaultLockout(ctx context.Context, username string) (*VaultLockout, error)
       RecordVaultFailure(ctx context.Context, username string, nextFailures int, lockedUntil int64) error
       ClearVaultLockout(ctx context.Context, username string) error
       CheckRateLimit(ctx context.Context, bucket string, maxHits int, windowMs, now int64) (bool, error)
       EnqueueInbox(ctx context.Context, recipient, envelope string, now, ttlMs int64, maxPerUser int) (int64, error)
       ListInbox(ctx context.Context, recipient string, afterId int64, limit int) ([]InboxMessage, error)
       DeleteInbox(ctx context.Context, recipient string, upToId *int64) error
       UpdateBackup(ctx context.Context, username, blob string, now int64) error
       UpsertPushSubscription(ctx context.Context, sub PushSubscription, maxPerUser int) error
       DeletePushSubscription(ctx context.Context, username, endpoint string) error
       ListPushSubscriptions(ctx context.Context, username string) ([]PushSubscription, error)
   }
   ```
   SQLite (default) and PostgreSQL (optional via `DATABASE_URL`) implement `RelayStore`, while `cloudflare-username-relay/` stays maintained as an optional Cloudflare Workers + D1 + Durable Objects adapter verified by the exact same black-box HTTP/WebSocket contract test suite.
3. **License Question for Approval**: We recommend licensing `relay-server/` under **`AGPL-3.0-only`** (so public network operators hosting modified relays share improvements back with the community, while remaining 100% compatible with PulseMesh's `GPL-3.0-only` client). Awaiting explicit user approval before creating `relay-server/`.
