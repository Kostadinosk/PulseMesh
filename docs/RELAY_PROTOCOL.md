# PulseMesh Blind Relay Protocol Specification (`docs/RELAY_PROTOCOL.md`)

> **Protocol Version**: `/v1` (wire-compatible with shipped PulseMesh `v2.1.4` through `v2.1.8+` Android and Web PWA clients).
> **License & Governance**: Implementation-independent specification. The PulseMesh app (2.3.0 and later) talks only to the PulseMesh Cloudflare relay; the protocol stays documented so the relay can be audited. The reference Go server lives on the `archive/go-relay` branch and is no longer supported.

---

## 1. Design Principles

1. **Implementation Independence**: This specification defines the HTTP/JSON and WebSocket wire contract independently of any cloud runtime. Storage is abstracted behind a minimal repository interface so SQLite, PostgreSQL, and Cloudflare D1 adapters are drop-in equivalents verified by one shared contract test suite.
2. **Blind Relay Property**: A compliant relay stores and forwards **only opaque ciphertext** (`pinVault`, `recoveryVault`, `envelope`, `backupBlob`) plus the minimum routing metadata needed for delivery and abuse prevention. The relay never receives plaintext messages, private identity keys, or vault passphrases.
3. **One relay, can be turned off**: From `v2.3.0` clients accept only the PulseMesh relay URL; custom relays and relay import links are ignored. No third-party publish service is used for claims or channels.
4. **Backward Wire Compatibility**: Shipped `v2.1.4` to `v2.1.6` clients continue to interoperate with `/v1` servers without breaking existing accounts or inboxes.

---

## 2. Common Wire Conventions

- **Transport**: HTTPS (TLS 1.2+) and WSS in production. Local development/testing may bind loopback HTTP.
- **Encoding**: JSON UTF-8 (`Content-Type: application/json; charset=utf-8`), `Cache-Control: no-store` on all dynamic responses.
- **Timestamps**: Unix epoch milliseconds (`int64`).
- **Username Normalization & Scoping**:
  - Local username part MUST match `^[a-z0-9_-]{3,24}$` after trimming, stripping any leading `@`, lowercasing, filtering disallowed characters and cutting to 24. `POST /v1/inbox/:username` does not cut: a longer name is refused.
  - **Relay-Scoped Names (`v2.1.8+`)**: Clients address users as `name@relay-host` (for example `alice@relay.example.org`), eliminating any single global username registry. On the wire, a relay host serves its local `name` partition on `/v1/users/:username` and `/v1/inbox/:username`. Legacy bare `@name` identifiers stored by pre-`v2.1.8` clients are migrated locally to `name@<configured-relay-host>`.
- **ECDSA P-256 Signatures**:
  - Public keys are NIST `P-256` (`secp256r1`) X.509 `SubjectPublicKeyInfo` (SPKI) DER, standard Base64.
  - Signatures are `ECDSA` with `SHA-256` over UTF-8 canonical transcripts, Base64-encoded.
  - Compliant servers MUST accept **both** ASN.1 DER `(r, s)` signatures (Android JCA) and 64-byte IEEE P1363 `r || s` signatures (WebCrypto).
- **Errors**: `{"error": "..."}` with CORS headers. A JSON body that does not parse, is not an object, or has a non-string `authToken`, `nonce`, `sig`, `unlockProof` or `legacyUnlockProof` gets `400` (the vault and TURN routes treat a body that does not parse as `{}`). Bodies are limited before parsing (`413`): `65,536` bytes for claim and update, `16,384` for vault, ack, push and TURN, `1,049,600` for backup. A name with broken percent encoding gets `400`. An unknown route gets `404`.
- **Networks**: "per network" means an IPv4 address or an IPv6 /64. The relay stores only a keyed hash of it (HMAC-SHA256 under `IP_HASH_SECRET`; without the secret only 16 bits of it).
- **Rate limits**: fixed windows that start at the first counted request; over a limit the answer is `429`. Every limit, lock and one-time challenge is updated in one atomic statement.

---

## 3. Authentication Schemes

Authenticated endpoints accept either a bearer auth token or a single-use ECDSA challenge signature:

### 3.1 Auth Token (`token` mode)
- Supplied via header `X-PulseMesh-Auth` or `X-PM-Auth`. The vault, ack, TURN and push routes also read the JSON field `authToken`; the WebSocket also reads the query parameter `token`.
- Server computes `lowercase_hex(SHA-256("PM_AUTH_V2:" + authToken))` and compares in constant time against the stored `auth_verifier_hash`.

### 3.2 Single-Use ECDSA Challenge (`ecdsa_challenge` mode)
- Client first calls `POST /v1/users/:username/challenge` to obtain a 32-byte random hex `nonce` valid for `60,000 ms`.
- Client supplies `X-PM-Nonce` and `X-PM-Signature` (JSON `nonce` / `sig` on the vault, ack, TURN and push routes; query `nonce` / `sig` on the WebSocket).
- Server verifies `ECDSA_P256_SHA256(public_key_b64, "PM_AUTH_CHALLENGE|" + username + "|" + nonce, sig)` and atomically consumes the non-expired nonce, so it works once.

**Failed writes**: on `PUT` and `DELETE /v1/users/:username`, `DELETE /v1/inbox/:username` and `POST .../ack`, each network may fail `30` signature checks (or requests with no credentials) in `15 min`, then gets `429`. A correct token is never counted or refused.

The signature in the public record (section 4.5) authorizes nothing.

### 3.3 Vault Unlock Proof (`POST /v1/users/:username/vault` only)
- Supplied via header `X-PulseMesh-Unlock-Proof` or JSON `unlockProof` (derived client-side via `600,000`-iteration `PBKDF2-HMAC-SHA256`), plus optional `legacyUnlockProof` (`100,000`-iteration legacy proof for pre-`v2.1.6` account recovery).
- Server computes `lowercase_hex(SHA-256("PM_VAULT_PROOF_V3:" + proof))` and compares in constant time against `unlock_verifier_hash`.
- Also accepts `ECDSA_P256_SHA256(public_key_b64, "PM_VAULT_CHALLENGE|" + username + "|" + nonce, sig)` with a consumed challenge nonce.
- **Lockout**: every try without a valid token or signature is counted before its proof is checked; a success clears the count. The fifth failed try locks for `15 min`, and each try after a lock doubles it (`15 min * 2^min(4, failures - 5)`, up to 4 hours). While locked: `423` with `retryAfterMs`. The token and key signatures are not blocked by a lock.
- **Who shares a count**: for a `PV3:` vault each network has its own, so a stranger cannot lock the owner out. For an older vault (which may sit behind a short PIN) there is one count per username.

## 4. HTTP and WebSocket Endpoint Reference (`/v1`)

### 4.1 `GET /v1/health` (alias `GET /health`)
Returns relay liveness, schema state and optional capabilities.
- **Auth**: None.
- **Response `200 OK`**:
  ```json
  {
    "ok": true,
    "service": "pulsemesh-e2ee-relay",
    "version": 3,
    "realtimeWs": true,
    "turnConfigured": true,
    "schemaOk": true,
    "ipHashSecretSet": true
  }
  ```
- `ok` is `false` (still `200`) when `IP_HASH_SECRET` is not set or the `deleted_names` table is missing; the relay works without either.
- **`503`** with `schemaOk: false` and `schemaError` when a required table or column is missing.

### 4.2 `POST /v1/users/claim`
Atomic first-come-first-serve username registration.
- **Auth**: Self-signed ECDSA claim proof.
- **Rate Limit**: `30` requests / `60 min` per network (`429` when exceeded), and the claim cap below.
- **Field limits** (`413`): `16,384` characters for each vault, `512` for other fields. `displayName` is cut to 48 instead. Names that start with `ch_pm3_` (channel rooms) are refused with `400`. `unlockVerifierHash`, `displayName` and `claimedAt` are optional.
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
  - `400 Bad Request` on invalid or missing fields or an invalid signature.
  - `413` and `429` as above.

**Claim cap**: one sender network (an IPv4 address or an IPv6 /64) can create at most `50` accounts in any `24 h` window. A claim refused for any other reason (`400`, `409`, `413`) does not count. Over the cap the answer is `429`.

**Deleted names**: when an account is deleted, a relay with `IP_HASH_SECRET` set keeps only a keyed hash of the name and the account's `claimedAt`, for `400` days. A claim for that name whose `claimedAt` is not newer gets the same `409` as a taken name, so the old public record cannot take the name again. A new sign-up has a newer `claimedAt` and succeeds.

### 4.3 `POST /v1/users/:username/challenge`
Issues a single-use 60-second authentication nonce.
- **Auth**: None.
- **Rate Limit**: `60` requests / `1 min` per network.
- **Responses**:
  - `200 OK`: `{"ok": true, "username": "alice", "nonce": "<64-hex>", "expiresAt": 1764500060000}`
  - `404 Not Found` if username does not exist; `400`, `429`.

### 4.4 `POST /v1/users/:username/vault`
Retrieves the user's encrypted identity vault under rate-limiting and exponential lockout.
- **Auth**: Auth token, `PM_AUTH_CHALLENGE` signature, `PM_VAULT_CHALLENGE` signature, or `unlockProof` (`legacyUnlockProof`).
- **Rate Limit**: `30` requests / `15 min` per network, plus the lockout of section 3.3.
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
  - `400`, `404`, `413`, `429`.

### 4.5 `GET /v1/users/:username`
Public identity directory lookup.
- **Auth**: None.
- **Rate Limit**: `180` requests / `1 min` per network. `400`, `404`, `429` on failure.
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
- **Auth**: Auth token or `ecdsa_challenge` (headers). Nothing else: a signature over an account record does not authorize.
- **Body**: `nodeId`, `publicKeyBase64` and `sig` are required. `sig` MUST verify under the new `publicKeyBase64` over `PM_CLAIM_V2|<username>|<nodeId>|<publicKeyBase64>|<stored claimedAt>`. `displayName` is replaced (default `@username`). `saltHex`, `pinVault`, `recoveryVault` and `unlockVerifierHash` replace the stored value only when not empty. `claimedAt` and the auth token hash do not change.
- **Rate Limit**: `30` updates / `60 min` per account, and the failed writes limit of section 3.2. Field limits as for a claim.
- **Responses**: `200 OK`: `{"ok": true, "username": "alice"}`; `400` (missing `nodeId`, invalid claim signature), `403` unauthorized, `404`, `413`, `429`.

### 4.7 `DELETE /v1/users/:username`
Permanent account deletion.
- **Auth**: Auth token, `ecdsa_challenge`, OR `X-PM-Signature` over `"DELETE|" + username` verified against stored `public_key_b64`.
- **Behavior**: In one transaction removes the user record (with its vaults and backup), queued inbox envelopes, vault lockout state, challenges, push subscriptions and the rate limit rows that name the account. Only the account that was authorized is removed: a late second delete does not touch a new owner of the name. Sockets in the `inbox:<username>` room are closed with code `1008` ("Account deleted"); sockets in channel rooms stay open. A hash of the name is kept (section 4.2, deleted names).
- **Response `200 OK`**: `{"ok": true, "username": "alice", "deleted": true}`, or `{"ok": true, "username": "alice", "alreadyDeleted": true}`.
- **Errors**: `400`, `403` unauthorized, `429`.
- **Daily cleanup**: a cron removes rate limit rows older than a day, expired challenges, finished lockouts (30 days after the end for an old vault), envelopes older than 30 days, envelopes and push subscriptions with no account, and deleted name hashes older than 400 days.

### 4.8 `POST /v1/inbox/:username`
Deposits an opaque encrypted message envelope into the recipient's mailbox.
- **Auth**: None (open blind dropbox for existing registered recipients).
- **Rate Limits**: `120` requests / `1 min` per sender network; `300` / `1 min` per network for names that do not exist (counted apart); `300` stored envelopes / `1 min` per recipient.
- **Quotas & Retention**:
  - Max envelope body: `65,536` bytes (`413` if exceeded).
  - TTL: `30 days` (`2,592,000,000 ms`); expired rows are pruned.
  - At most `2,000` waiting envelopes per recipient, and `400` of them from one sender network.
  - A full inbox **refuses** the new envelope. Waiting envelopes are never evicted; the sender keeps the message and tries again later.
- **Realtime Wakeup**: Sends an `INBOX_WAKEUP` frame to the recipient's `inbox:<username>` WebSocket room.
- **Responses**:
  - `201 Created`: `{"ok": true, "id": 42}`
  - `400` invalid name or empty body, `404` no such recipient, `413`.
  - `507 Insufficient Storage`: the recipient has `2,000` waiting.
  - `429`: a rate limit, `400` waiting from this network, the storage budget below, or parallel posts took the last place.

**Storage budget**: one sender network can store at most `240,000,000` bytes of envelopes in any `24 h` window, across all recipients. Over the budget the post gets `429` and nothing is stored, so the sender keeps the message. A post that is refused for any reason does not count.

### 4.9 `GET /v1/inbox/:username?after=<cursorId>`
Fetches queued encrypted envelopes after `after` (default `0`), ascending by `id`, max `100` rows per request.
- **Auth**: Required (`token` or `ecdsa_challenge`; `401` otherwise).
- **Rate Limit**: `180` requests / `1 min` per network (`429`).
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
Deletes acknowledged envelopes for the authenticated recipient. `DELETE` without `upToId` removes all of them. Nothing is removed if the authorized account is gone by the time of the write.
- **Auth**: `token` or `ecdsa_challenge` (`POST .../ack` also accepts legacy `ECDSA(pubKey, "ACK|" + recipient + "|" + upToId, sig)`, which the Android app sends along with its token).
- **Ack body**: `{"upToId": 42}`, plus `sig` or `authToken` if used.
- **Rate Limit**: the failed writes limit of section 3.2; ack also `120` / `1 min` per recipient.
- **Responses**:
  - `DELETE`: `{"ok": true, "deleted": true}`
  - `POST .../ack`: `{"ok": true, "ackedUpTo": 42}`
  - `400`, `401`, `413`, `429`.

### 4.11 `GET /v1/users/:username/backup` and `PUT /v1/users/:username/backup`
Authenticated encrypted account backup blob (`PMB1:` or `PMB2:` prefix; at most `524,288` bytes of UTF-8).
- **Auth**: Required (`token` or `ecdsa_challenge`, headers; `401` otherwise).
- **Body (`PUT`)**: `{"backupBlob": "PMB1:..."}`
- **Responses**:
  - `GET 200 OK`: `{"ok": true, "username": "alice", "backupBlob": "PMB1:...", "updatedAt": 1764500000000}` (empty string and `0` when there is none)
  - `PUT 200 OK`: `{"ok": true, "username": "alice", "updatedAt": 1764500500000}`
  - `400` (wrong prefix or too large), `401`, `404`, `413`.

### 4.12 `GET /v1/realtime/ws`
Authenticated WebSocket room for instant inbox wakeups, WebRTC signaling, and encrypted voice/DTN frames.
- **Auth**: Required: `username` (query or `X-PM-Username`) with a token or a challenge signature, via headers or query params.
- **Query Params**: `username`, `room` (default `inbox:<username>`, sanitized to `[a-zA-Z0-9_:-]{1,64}`). Only the caller's own inbox or a channel room (`ch_` followed by 1 to 61 of `[A-Za-z0-9_-]`) is allowed.
- **Errors**: `400`, `401`, `403` (room not allowed), `426` (not a WebSocket upgrade), `503` (no hub bound).
- **Server Welcome Frame**:
  `{"type": "REALTIME_READY", "username": "alice", "peersOnline": 1, "timestamp": 1764500000000}`
- **Client Frames**:
  - `{"type": "PING"}` -> server replies `{"type": "PONG", "timestamp": ...}`.
  - Other JSON frames -> server stamps `verifiedSender` and `serverTs` and forwards to all other sockets in the same room (or only sockets tagged with `dstUsername` if specified).
  - Binary frames -> relayed verbatim to all other sockets in the same room.
- **Inbox Wakeup Frame**:
  `{"type": "INBOX_WAKEUP", "id": 42, "recipient": "alice", "createdAt": 1764500123456}`

### 4.13 `POST /v1/turn/credentials`
Returns ICE servers for WebRTC calls.
- **Auth**: Required (`token` or `ecdsa_challenge`). `username` comes from the query, `X-PM-Username` or the body.
- **Rate Limit**: `30` requests / `60 min` per account and network. A name that does not exist gets `401` and is not counted.
- With `CF_CALLS_TURN_TOKEN_ID` and `CF_CALLS_TURN_API_TOKEN` set, the relay mints Cloudflare Calls credentials (TTL `14400` s, `provider: "cloudflare-turn"`). Without them, or if that call fails, it returns public STUN servers.
- **Response `200 OK`**:
  ```json
  {
    "ok": true,
    "provider": "stun-fallback",
    "iceServers": [{ "urls": ["stun:stun.cloudflare.com:3478", "stun:stun.l.google.com:19302"] }]
  }
  ```
- **Errors**: `400`, `401`, `413`, `429`.

### 4.14 `GET /v1/push/vapid-public-key` and `POST` / `DELETE /v1/push/subscribe`
Stores Web Push subscriptions. When a message is stored without `?wake=0` (clients set it for receipts and other packets that are not messages) and no socket of the recipient has pinged in the last 45 seconds (`{"type":"PING","away":true}` from a hidden page does not count), the Worker sends a push with no body (RFC 8030, VAPID, RFC 8292), at most one per account in 60 seconds. `404` or `410` from the push service removes the subscription. Without both VAPID secrets nothing is sent.
- `GET /v1/push/vapid-public-key` (no auth): `{"ok": true, "enabled": true, "vapidPublicKey": "<key>"}` (`enabled: false` and an empty key unless both VAPID secrets are set).
- **Auth** for subscribe: `token` or `ecdsa_challenge` (`401`).
- `POST`: `endpoint` (`https` on the default port, at most 2048 characters, host `fcm.googleapis.com`, `*.push.services.mozilla.com`, `*.push.apple.com` or `*.notify.windows.com`), `keys.p256dh` and `keys.auth` are all required (`400`), at the top level or under `subscription`. At most 5 per account; the oldest are dropped. `30` / `60 min` per account and network (`429`). Response `{"ok": true, "subscribed": true}`.
- `DELETE`: removes the given `endpoint`, or all of the account's subscriptions without one. Response `{"ok": true, "unsubscribed": true}`.

## 5. Blind Relay Property & Operator-Visible Metadata

A relay operator has full access to the host OS, database, and TLS termination. Even a compromised operator **cannot** read `PMDR3:` DM plaintexts, `PM3:` channel plaintexts, `PV3:` identity vaults, or `PMB1:` account backups.

What the relay keeps: account records (public identity, encrypted vaults, verifier hashes, encrypted backup), waiting envelopes (30 days at most), push subscriptions, keyed hashes of deleted names (400 days), and short-lived rows: challenges, lockouts and rate limit counters (removed after 24 hours). Network addresses are stored only as keyed hashes.

| Data Category | Visible to Relay Operator? | Stored at Rest? | Notes |
| :--- | :---: | :---: | :--- |
| Direct and group message text | **No** | **No** | Encrypted on the client with the contact's session or the group key. |
| Shared channel messages, live voice, call audio | **No** | **No** | Encrypted on the client before upload, with the team channel key or to the recipient's account key. Anyone who has the channel key can read what is sent to the channel. |
| Files and photos in direct and group chats (2.5.0+) | **No** | **No** | Only the offer reaches the relay, inside an encrypted message. Chunks are not sent over the relay. See `PROTOCOL.md` section 8. |
| Identity private key, vault passphrase | **No** | **No** | Vaults are `PV3:` ciphertext; server only sees hashed verifiers. |
| Client IP address | **Yes** (in transit) | **No**: only a keyed hash of the network | Rate limit and lockout rows (removed by the daily cleanup) and a per recipient sender tag on each waiting envelope; avoid persistent IP access logs. |
| Deleted usernames | Only when deleting | Keyed hash, 400 days | Stops the old public record from claiming the name again. |
| Registered usernames & public keys (`publicKeyBase64`, `nodeId`, `displayName`) | **Yes** | Yes (`users` table) | Needed for public directory lookup and signature verification. |
| Recipient mailbox ID, envelope byte size, arrival timestamp | **Yes** | Yes (`inbox` table, deleted on ACK, account deletion or 30d TTL) | Required for store-and-forward queuing and quotas. |
| WebSocket room names, connection times, active peer counts | **Yes** | In-memory only | Reveals who is online and approximate call/chat timing. |
| Push subscription endpoint URLs | **Yes** | Yes (`push_subscriptions` table) | Reveals which browser push service is used. |

---

## 6. Reference server

The production relay is `cloudflare-username-relay/` (a Cloudflare Worker with D1 and Durable Objects). A Go reference server existed until 2.2.8; it was removed in 2.3.0 together with self-hosting and is kept on the `archive/go-relay` branch for reference only. It is not tested against current protocol changes.
