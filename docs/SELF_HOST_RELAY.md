# Self-Hosting a PulseMesh Blind Relay (`docs/SELF_HOST_RELAY.md`)

PulseMesh does not depend on Cloudflare, `ntfy.sh`, GitHub, or any single relay operator. Any team or community can self-host a wire-compatible `/v1` blind relay (`relay-server/`, licensed `AGPL-3.0-only`) in a single Docker Compose stack with automatic TLS (`Caddy`), SQLite or PostgreSQL storage, and `coturn` WebRTC TURN credentials.

## 1. Quickstart (Docker Compose + Caddy + coturn)

1. Point an `A`/`AAAA` DNS record (for example `relay.example.org`) at your Linux VPS.
2. Open TCP `80`, TCP `443`, UDP/TCP `3478`, and TCP `5349` in your firewall.
3. Start the stack:

```bash
cd relay-server
export RELAY_DOMAIN=relay.example.org
export COTURN_SHARED_SECRET=$(openssl rand -hex 32)
docker compose up -d --build
```

4. Verify health:

```bash
curl -fsS https://relay.example.org/v1/health
```

## 2. Storage Backends (`RelayStore`)

- **SQLite (default)**: Stored at `/data/pulsemesh-relay.db` via pure-Go `modernc.org/sqlite` (zero CGO). Suitable for small-to-medium teams (hundreds of active users).
- **PostgreSQL (optional)**: Set `DATABASE_URL=postgres://user:pass@host:5432/pulsemesh?sslmode=require` to use the built-in PostgreSQL adapter behind the same `RelayStore` interface.

## 3. Connecting PulseMesh Clients & Certificate Pinning

- In Android **Settings -> Relay Servers** (or by scanning a relay QR/URI), add `https://relay.example.org`.
- Optionally pin the relay TLS leaf/SPKI SHA-256 fingerprint so a compromised public CA cannot MitM your team's relay.
- Usernames are scoped to their relay (`alice@relay.example.org`). Legacy bare `@alice` contacts are migrated locally to `alice@<configured-relay-host>`.

## 4. Push Notifications: UnifiedPush (Android) vs VAPID Web Push (iOS/Desktop PWA)

- **Android (100% FOSS, Zero FCM)**: PulseMesh registers with any installed **UnifiedPush** distributor (such as `ntfy`, `NextPush`, or `Sunup`) and submits the distributor endpoint to `POST /v1/push/subscribe`.
- **iOS 16.4+ & Desktop PWA**: Uses standard W3C **VAPID Web Push**. Note that Apple Push Notification service (APNs) and Mozilla/Google browser push gateways still deliver encrypted wakeups to iOS/desktop browsers; payloads contain no message plaintext, only wakeup metadata.

## 5. Running the Shared Contract & Blind-Relay Test Suite

```bash
RELAY_BASE_URL=https://relay.example.org node relay-contract-tests/contract.test.mjs
```
