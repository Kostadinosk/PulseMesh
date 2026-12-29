# PulseMesh Free Encrypted Username Relay (Cloudflare Workers + D1)

> **Maintainer guide.** The app (2.3.0 and later) only talks to the official PulseMesh deployment of this Worker; custom relay URLs are no longer accepted. These steps are for deploying the official relay.

This is a **100% free ($0/month, no credit card)** serverless backend for PulseMesh's `@username` registry and encrypted distant messaging inbox.

## What It Gives You
- **Permanent Atomic First-Come-First-Serve `@username` Locks** via SQLite `UNIQUE` constraint (never expires after 12 hours).
- **Encrypted vaults**: the passphrase, the Recovery Key (`PMRK-...`) and the private key **never leave the phone unencrypted**. The relay stores encrypted account vaults, signed public identities and hashes of verifiers. A weak passphrase can still be guessed by whoever holds the database.
- **Encrypted account backup**: contacts, groups, settings and as much chat history as fits are compressed and encrypted on the phone (`PMB1:`) before upload.
- **Encrypted inbox**: envelopes wait up to 30 days until the phone acknowledges them. A full inbox (2,000 waiting messages, or 400 from one network) refuses new ones; it never deletes waiting ones.
- **Rate data**: rate limit counters are removed after a day.
- **No Stored IP Addresses**: Rate limits, lockouts and waiting messages keep only an HMAC of the sender's network (an IPv4 address or an IPv6 /64) under `IP_HASH_SECRET`.
- **Deletion and Cleanup**: Deleting an account removes every row that names it. A daily cron removes rate limit rows older than a day, expired challenges, finished lockouts (30 days after the end for an old short-PIN vault), messages older than 30 days and push rows with no account.
- **Limits**: 16,384 characters for each account vault, 512 for other account fields, 64 KB for a whole claim or update; the display name is cut to 48; 30 account updates an hour, 30 failed tries to update, delete or acknowledge in 15 minutes per network, 50 new accounts and 240 MB of stored messages per network in 24 hours.
- **Deleted names**: with `IP_HASH_SECRET` set, deleting an account keeps only a keyed hash of the name for 400 days, so that the old public record cannot claim it again; a new sign-up can.
- **Free Tier Limits**: 100,000 requests/day & 5 GB D1 storage at `$0/month`.

## Releasing 2.5.0 (order matters)
1. Bump the version first, on the release branch, before anything is built, released or published:
   * `versionCode = 60` and `versionName = "2.5.0"` in `app/build.gradle.kts`
   * `version` in `web-pwa/package.json`, then `npm run build:sync` in `web-pwa/`, which rebuilds the published web app
   * the download links and version numbers in `README.md`
   * the changelog `fastlane/metadata/android/en-US/changelogs/60.txt`

   Check with `node ci/check-docs.mjs` and commit.
2. Upgrade the relay (see "Upgrading an existing deployment" below): back up, run the three migrations, set `IP_HASH_SECRET`, deploy, check `/v1/health`. It still serves 2.4.9 clients.
3. Set the two VAPID secrets (see "Web Push").
4. Copy `ci/github-actions-ci-release.yml` into `.github/workflows/`.
5. Only then merge to `main`. GitHub Pages serves `docs/` from `main`, so merging publishes the 2.5.0 website and web app, which need the upgraded relay.
6. Build, tag and release the app from that commit.

## Free Deployment
1. Install / run Wrangler and log in to a free Cloudflare account:
   ```bash
   npx wrangler login
   ```
2. Create the free D1 database and apply the schema:
   ```bash
   cd cloudflare-username-relay
   npx wrangler d1 create pulsemesh_registry
   # Copy the returned database_id into wrangler.toml
   npx wrangler d1 execute pulsemesh_registry --remote --file=./schema.sql
   ```
3. Set the secret used to hash network addresses (a long random value, set once):
   ```bash
   openssl rand -hex 32 | npx wrangler secret put IP_HASH_SECRET
   ```
4. Deploy the Worker:
   ```bash
   npx wrangler deploy
   ```
5. Open `/v1/health` on the deployed Worker: it must show `"ok":true`, `"schemaOk":true` and `"ipHashSecretSet":true`.

## Web Push (optional)
Push is off until both secrets are set. Generate one pair, keep it out of git, and do not change it later (browsers would have to subscribe again):
```bash
npx web-push generate-vapid-keys
npx wrangler secret put VAPID_PUBLIC_KEY
npx wrangler secret put VAPID_PRIVATE_KEY
```
A push has no body. It goes only to the push services of Apple, Google, Mozilla and Microsoft.

## Upgrading an existing deployment
In this order:
1. Back up the database: `npx wrangler d1 export pulsemesh_registry --remote --output="$HOME/pulsemesh-relay-backup.sql"` (the file holds the whole database: keep it private and outside the repository).
2. Run each migration file that this database has not had yet, once, in this order. One that already has the `sender_tag` column does not need the first:
   ```bash
   npx wrangler d1 execute pulsemesh_registry --remote --file=./migrations/2026-12-inbox-sender-tag.sql
   npx wrangler d1 execute pulsemesh_registry --remote --file=./migrations/2026-12-deleted-names.sql
   npx wrangler d1 execute pulsemesh_registry --remote --file=./migrations/2026-12-recovery-verifier.sql
   ```
3. Set `IP_HASH_SECRET` as above, if it is not set yet.
4. `npx wrangler deploy`, then check `/v1/health` as above.

The old Worker keeps working after the migration. Without the first migration the new Worker still stores messages, but has no per network limit and `/v1/health` reports a failure. Without the second it does not remember deleted names and `/v1/health` says `"ok":false`. Without the third a new device cannot sign in with the Recovery Key alone and `/v1/health` says `"ok":false`. Without the secret it keeps only a 16-bit tag, which cannot name an address, and `/v1/health` says `"ok":false`.
