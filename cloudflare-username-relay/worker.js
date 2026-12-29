/**
 * PulseMesh Zero-Trust Atomic Username Relay, Durable Object Realtime Hub & TURN Minter
 * Cloudflare Workers + D1 (SQLite) + Durable Objects WebSocket Hibernation API
 *
 * Security model:
 * - Atomic first-come-first-serve username reservation (SQLite UNIQUE constraint)
 * - Public GET /v1/users/:username returns ONLY public identity fields (zero pinVault/recoveryVault/saltHex/authVerifierHash)
 * - Vault retrieval requires POST /v1/users/:username/vault with the account token, an ECDSA challenge signature, OR a
 *   rate-limited unlock proof (5-fail lockout, counted per network for PV3 vaults)
 * - Inbox reads/deletes require authenticated X-PulseMesh-Auth / X-PM-Auth token or ECDSA challenge signature (401 otherwise)
 * - Updates need the account token or a one-time challenge signature; nothing in the public record authorizes anything
 * - Inbox writes verify recipient existence and 64 KB max envelope; a full queue (2,000 per recipient, 400 per sender
 *   network) refuses new messages and never deletes waiting ones
 * - One network may claim 50 new accounts in 24 hours
 * - One network may store 240 MB of messages in 24 hours
 * - Every limit, lock and one-time challenge is one atomic statement, so parallel requests cannot pass it
 * - Account fields are size limited; the database never holds an IP address, only keyed hashes of the sender's network
 * - A deleted name leaves a keyed hash, so that the old public record cannot claim it again
 * - A daily cron removes old rate limit, challenge, lockout and inbox rows, and push rows with no account
 * - Web Push wakeups without a body go to browser push services only, when no connected app took the wakeup
 * - Realtime WebRTC signaling, voice frames, typing indicators, and inbox wakeups run over authenticated Durable Object WebSockets
 */

import { isAllowedPushEndpoint, sendWakeup } from "./webpush.js";

// A socket counts as reached only if it pinged this lately: a suspended phone or a lost network leaves it open.
// Android pings after 20 s without traffic, the web app every 25 s.
const SOCKET_SEEN_MS = 45 * 1000;
const USERNAME_RE = /^[a-z0-9_-]{3,24}$/;
const MAX_ENVELOPE_BYTES = 65536;
const MAX_BACKUP_BYTES = 524288;
const MAX_INBOX_PER_USER = 2000;
// 2.4.9 posts each message up to 4 times while the recipient is offline.
const MAX_INBOX_PER_NETWORK = 400;
// Bytes of messages one network may store in any 24 hour window. About 25 people behind one address use half of it, and
// at the 2x a window boundary allows it stays below the 500 MB of a free D1 database.
const MAX_STORED_BYTES_PER_NETWORK = 240_000_000;
const BYTE_BUDGET_WINDOW_MS = 24 * 60 * 60 * 1000;
// How long the hash of a deleted name is kept, so that its old public record cannot claim it again.
const DELETED_NAME_TTL_MS = 400 * 24 * 60 * 60 * 1000;
// New accounts one network may claim in any 24 hour window.
const MAX_NEW_ACCOUNTS_PER_NETWORK = 50;
const NEW_ACCOUNT_WINDOW_MS = 24 * 60 * 60 * 1000;
const INBOX_TTL_MS = 30 * 24 * 60 * 60 * 1000;
const CHALLENGE_TTL_MS = 60 * 1000;
const MAX_VAULT_FAILURES = 5;
const BASE_LOCKOUT_MS = 15 * 60 * 1000;
const RATE_ROW_TTL_MS = 24 * 60 * 60 * 1000;
const MAX_VAULT_CHARS = 16384;
const MAX_FIELD_CHARS = 512;
// The whole JSON of a claim or update. A real one is a few KB.
const MAX_ACCOUNT_BODY_BYTES = 65536;
// Unlock, ack, push and TURN bodies.
const MAX_SMALL_BODY_BYTES = 16384;
// Room for the backup plus JSON escaping: Android writes "/" as "\/".
const MAX_BACKUP_BODY_BYTES = 2 * MAX_BACKUP_BYTES + 1024;
// JSON fields that are used as text.
const TEXT_FIELDS = ["authToken", "nonce", "sig", "unlockProof", "legacyUnlockProof"];
// Failed tries to update, delete or ack from one network.
const MAX_AUTH_FAILURES = 30;
const AUTH_FAILURE_WINDOW_MS = 15 * 60 * 1000;
const OLD_PIN_LOCKOUT_KEEP_MS = 30 * 24 * 60 * 60 * 1000;
// The most characters each account field may have, under every name a client sends it. displayName is not here: it
// is cut to 48, because 2.4.9 does not limit the callsign.
const FIELD_LIMITS = {
  pinVault: MAX_VAULT_CHARS,
  recoveryVault: MAX_VAULT_CHARS,
  publicKeyBase64: MAX_FIELD_CHARS,
  publicKeyB64: MAX_FIELD_CHARS,
  sig: MAX_FIELD_CHARS,
  signatureB64: MAX_FIELD_CHARS,
  saltHex: MAX_FIELD_CHARS,
  nodeId: MAX_FIELD_CHARS,
  authVerifierHash: MAX_FIELD_CHARS,
  unlockVerifierHash: MAX_FIELD_CHARS,
  recoveryVerifierHash: MAX_FIELD_CHARS,
};

function jsonResponse(body, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      "Access-Control-Allow-Origin": "*",
      "Access-Control-Allow-Methods": "GET, POST, PUT, DELETE, OPTIONS",
      "Access-Control-Allow-Headers":
        "Content-Type, X-PM-Auth, X-PulseMesh-Auth, X-PM-Signature, X-PM-Nonce, X-PulseMesh-Unlock-Proof",
      ...extraHeaders,
    },
  });
}

function cleanUsername(raw) {
  return String(raw || "")
    .trim()
    .replace(/^@/, "")
    .toLowerCase()
    .replace(/[^a-z0-9_-]/g, "");
}

function normalizeUsername(raw) {
  return cleanUsername(raw).slice(0, 24);
}

// A name from the path; "" (an invalid name) when its percent encoding is broken.
function pathName(raw) {
  try {
    return decodeURIComponent(raw);
  } catch {
    return "";
  }
}

function oversizedField(body) {
  return Object.keys(FIELD_LIMITS).find((name) => String(body?.[name] || "").length > FIELD_LIMITS[name]);
}

// The request's JSON object as { body }, or the error to answer with. The size is checked before parsing. With
// lenient, a body that is empty or not JSON counts as {}, as the unlock and TURN routes always did.
async function readJsonBody(request, maxBytes, { lenient = false } = {}) {
  const fail = (status, message) => ({ error: jsonResponse({ error: message }, status) });
  if (Number(request.headers.get("Content-Length") || 0) > maxBytes) return fail(413, "Request body is too large");
  const text = await request.text();
  if (new TextEncoder().encode(text).length > maxBytes) return fail(413, "Request body is too large");
  let body;
  try {
    body = JSON.parse(text);
  } catch {
    return lenient ? { body: {} } : fail(400, "Invalid JSON");
  }
  if (!body || typeof body !== "object" || Array.isArray(body)) return fail(400, "Expected a JSON object");
  if (TEXT_FIELDS.some((name) => body[name] != null && typeof body[name] !== "string")) {
    return fail(400, "Invalid field type");
  }
  return { body };
}

function b64ToBytes(b64) {
  const clean = String(b64 || "").replace(/\s+/g, "");
  const bin = atob(clean);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

function constantTimeEqual(a, b) {
  const strA = String(a || "");
  const strB = String(b || "");
  if (!strA || strA.length !== strB.length) return false;
  let diff = 0;
  for (let i = 0; i < strA.length; i++) {
    diff |= strA.charCodeAt(i) ^ strB.charCodeAt(i);
  }
  return diff === 0;
}

function derToP1363(der) {
  if (der.length === 64) return der; // raw r||s (web app), whatever its first byte
  if (der.length < 8 || der[0] !== 0x30) return null;
  let offset = 2;
  if (der[1] & 0x80) offset += der[1] & 0x7f;
  if (der[offset] !== 0x02) return null;
  const rLen = der[offset + 1];
  const rStart = offset + 2;
  const rBytes = der.slice(rStart, rStart + rLen);
  offset = rStart + rLen;
  if (der[offset] !== 0x02) return null;
  const sLen = der[offset + 1];
  const sStart = offset + 2;
  const sBytes = der.slice(sStart, sStart + sLen);

  const out = new Uint8Array(64);
  const copyPadded = (src, destOffset) => {
    const trimmed = src.length > 32 ? src.slice(src.length - 32) : src;
    out.set(trimmed, destOffset + (32 - trimmed.length));
  };
  copyPadded(rBytes, 0);
  copyPadded(sBytes, 32);
  return out;
}

async function verifyEcP256Signature(pubSpkiB64, message, sigB64) {
  try {
    const pubBytes = b64ToBytes(pubSpkiB64);
    const sigP1363 = derToP1363(b64ToBytes(sigB64));
    if (!sigP1363) return false;
    const key = await crypto.subtle.importKey(
      "spki",
      pubBytes,
      { name: "ECDSA", namedCurve: "P-256" },
      false,
      ["verify"]
    );
    const msgBytes = new TextEncoder().encode(message);
    return await crypto.subtle.verify(
      { name: "ECDSA", hash: "SHA-256" },
      key,
      sigP1363,
      msgBytes
    );
  } catch {
    return false;
  }
}

async function sha256LowerHex(input) {
  const bytes = new TextEncoder().encode(input);
  const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", bytes));
  return Array.from(digest, (b) => b.toString(16).padStart(2, "0")).join("");
}

function randomHex(byteCount = 32) {
  const arr = new Uint8Array(byteCount);
  crypto.getRandomValues(arr);
  return Array.from(arr, (b) => b.toString(16).padStart(2, "0")).join("");
}

// A write that was authorized against an account stops if that account is gone, even if the name is claimed again.
const SAME_ACCOUNT = "EXISTS (SELECT 1 FROM users WHERE username = ? AND auth_verifier_hash = ?)";

// Counts one hit (or `amount` bytes) and says whether it is within the limit. One statement, so parallel requests
// cannot pass it.
async function checkRateLimit(db, bucket, maxHits, windowMs, amount = 1) {
  const row = await db
    .prepare(
      `INSERT INTO rate_limits (bucket, hits, window_start) VALUES (?1, ?5, ?2)
       ON CONFLICT(bucket) DO UPDATE SET
         hits = CASE WHEN ?2 - window_start > ?3 THEN ?5 ELSE hits + ?5 END,
         window_start = CASE WHEN ?2 - window_start > ?3 THEN ?2 ELSE window_start END
       WHERE ?2 - window_start > ?3 OR hits + ?5 <= ?4
       RETURNING hits`
    )
    .bind(bucket, Date.now(), windowMs, maxHits, amount)
    .first();
  return Boolean(row);
}

// Gives back a hit that turned out not to count.
async function refundRateLimit(db, bucket, amount = 1) {
  await db.prepare("UPDATE rate_limits SET hits = MAX(0, hits - ?) WHERE bucket = ?").bind(amount, bucket).run();
}

// The sender's network: a whole IPv4 address, or the first 64 bits of an IPv6 address.
function clientNetwork(ip) {
  const text = String(ip || "").trim().toLowerCase();
  if (!text.includes(":")) return text;
  const mappedV4 = text.match(/\d+\.\d+\.\d+\.\d+$/);
  if (mappedV4) return mappedV4[0];
  const [head, tail] = text.split("::");
  const groups = head ? head.split(":") : [];
  if (tail !== undefined) {
    const rest = tail ? tail.split(":") : [];
    while (groups.length + rest.length < 8) groups.push("0");
    groups.push(...rest);
  }
  return groups.slice(0, 4).map((g) => (parseInt(g, 16) || 0).toString(16)).join(":");
}

// What the database stores instead of an IP address: HMAC-SHA256 of the sender's network under IP_HASH_SECRET.
async function hmacHex(secret, message) {
  const encoder = new TextEncoder();
  const key = await crypto.subtle.importKey(
    "raw",
    encoder.encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const mac = new Uint8Array(await crypto.subtle.sign("HMAC", key, encoder.encode(message)));
  return Array.from(mac, (b) => b.toString(16).padStart(2, "0")).join("");
}

async function networkTag(env, purpose, ip) {
  const secret = String(env.IP_HASH_SECRET || "");
  const hex = await hmacHex(secret || "no-ip-hash-secret", `${purpose}|${clientNetwork(ip)}`);
  // Without the secret anyone could recompute a tag. Keep only 16 bits then: limits still work, and one tag fits
  // tens of thousands of addresses, so it names none of them.
  return secret ? hex : hex.slice(0, 4);
}

// What is kept of a deleted name. Null without the secret: anyone could test names against an unkeyed hash.
async function deletedNameHash(env, username) {
  const secret = String(env.IP_HASH_SECRET || "");
  return secret ? hmacHex(secret, `deleted_name|${username}`) : null;
}

// A database that has not had the migration yet.
function noDeletedNamesTable(e) {
  return /no such table: (main\.)?deleted_names/.test(String(e?.message));
}

// Takes a free name; false when it is not free. A deleted name is free only for a claim signed after the deleted one,
// so the public record of a deleted account cannot take it again.
async function insertUser(env, values) {
  const [username] = values;
  const marks = values.map((_, i) => `?${i + 1}`).join(", ");
  const insert = (guard, ...guardValues) =>
    env.DB.prepare(
      `INSERT INTO users (
         username, node_id, display_name, public_key_b64, salt_hex,
         pin_vault, recovery_vault, auth_verifier_hash, unlock_verifier_hash, signature_b64,
         claimed_at, updated_at
       ) SELECT ${marks} WHERE ${guard}
       ON CONFLICT(username) DO NOTHING`
    )
      .bind(...values, ...guardValues)
      .run();
  const hash = await deletedNameHash(env, username);
  let result = null;
  if (hash) {
    try {
      result = await insert(
        `NOT EXISTS (SELECT 1 FROM deleted_names WHERE name_hash = ?${values.length + 1} AND claimed_at >= ?11)`,
        hash
      );
    } catch (e) {
      if (!noDeletedNamesTable(e)) throw e;
    }
  }
  result ??= await insert("true");
  return Boolean(result.meta?.changes);
}

// Lets the Recovery Key alone fetch the vaults. Its own statement: a database without the column keeps working.
async function setRecoveryVerifier(env, username, authVerifierHash, value) {
  try {
    await env.DB.prepare("UPDATE users SET recovery_verifier_hash = ? WHERE username = ? AND auth_verifier_hash = ?")
      .bind(value, username, authVerifierHash)
      .run();
  } catch (e) {
    if (!String(e?.message).includes("recovery_verifier_hash")) throw e;
  }
}

async function recoveryVerifierOf(env, username) {
  try {
    const row = await env.DB.prepare("SELECT recovery_verifier_hash FROM users WHERE username = ?").bind(username).first();
    return row?.recovery_verifier_hash || "";
  } catch (e) {
    if (!String(e?.message).includes("recovery_verifier_hash")) throw e;
    return "";
  }
}

// Where failed unlock proofs are counted. A PV3 vault needs a passphrase of 12 characters or more, so each network
// gets its own count and a stranger cannot lock the owner out. An older vault may sit behind a short PIN that can be
// guessed, so it keeps one count for everybody.
async function lockoutKey(env, row, username, ip) {
  if (!String(row.pin_vault).startsWith("PV3:")) return username;
  return `${username}|${await networkTag(env, "lockout", ip)}`;
}

// Counts an unlock try before its proof is looked at, in one statement, so guesses sent at once cannot pass the lock.
// Null when the key is locked. The fifth try locks for 15 minutes, each one after a lock for twice as long (up to 16x).
async function countUnlockTry(db, key, username) {
  const now = Date.now();
  return db
    .prepare(
      `INSERT INTO vault_lockouts (username, failed_attempts, locked_until)
       SELECT ?1, 1, 0 WHERE EXISTS (SELECT 1 FROM users WHERE username = ?2)
       ON CONFLICT(username) DO UPDATE SET
         failed_attempts = failed_attempts + 1,
         locked_until = CASE WHEN failed_attempts + 1 >= ?3
           THEN ?4 + ?5 * (1 << MIN(4, failed_attempts + 1 - ?3)) ELSE 0 END
       WHERE locked_until <= ?4
       RETURNING failed_attempts`
    )
    .bind(key, username, MAX_VAULT_FAILURES, now, BASE_LOCKOUT_MS)
    .first();
}

// Uses up a challenge. Of several requests with the same nonce, only one gets true.
async function consumeValidChallenge(db, username, nonce) {
  if (!nonce || nonce.length < 16) return false;
  const now = Date.now();
  await db.prepare("DELETE FROM auth_challenges WHERE expires_at < ?").bind(now).run();
  const row = await db
    .prepare("DELETE FROM auth_challenges WHERE nonce = ? AND username = ? AND expires_at >= ? RETURNING nonce")
    .bind(nonce, username, now)
    .first();
  return Boolean(row);
}

async function hasAccountToken(request, userRow, bodyObj = null) {
  const authToken = (
    request.headers.get("X-PulseMesh-Auth") ||
    request.headers.get("X-PM-Auth") ||
    (bodyObj && bodyObj.authToken) ||
    ""
  ).trim();
  if (!authToken || !userRow.auth_verifier_hash) return false;
  return constantTimeEqual(await sha256LowerHex(`PM_AUTH_V2:${authToken}`), userRow.auth_verifier_hash);
}

async function verifyUserRequestAuth(request, env, username, userRow, bodyObj = null) {
  if (await hasAccountToken(request, userRow, bodyObj)) return { ok: true, mode: "token" };

  const nonce = (
    request.headers.get("X-PM-Nonce") ||
    (bodyObj && bodyObj.nonce) ||
    ""
  ).trim();
  const sig = (
    request.headers.get("X-PM-Signature") ||
    (bodyObj && bodyObj.sig) ||
    ""
  ).trim();
  if (nonce && sig && userRow.public_key_b64) {
    const sigOk = await verifyEcP256Signature(
      userRow.public_key_b64,
      `PM_AUTH_CHALLENGE|${username}|${nonce}`,
      sig
    );
    if (sigOk && (await consumeValidChallenge(env.DB, username, nonce))) {
      return { ok: true, mode: "ecdsa_challenge" };
    }
  }

  return { ok: false, mode: "none" };
}

// For update, delete and ack. Null when allowed, else the response. The token costs one hash and is never refused, so
// a stranger behind the same address cannot shut the owner out. Signature checks cost more: each network may fail only
// so many of them.
async function refuseWrite(env, request, clientIp, userRow, bodyObj, checkSignature, denied) {
  if (await hasAccountToken(request, userRow, bodyObj)) return null;
  const bucket = `auth_fail:${await networkTag(env, "auth_fail", clientIp)}`;
  if (!(await checkRateLimit(env.DB, bucket, MAX_AUTH_FAILURES, AUTH_FAILURE_WINDOW_MS))) {
    return jsonResponse({ error: "Rate limit exceeded" }, 429);
  }
  if (!(await checkSignature())) return denied;
  await refundRateLimit(env.DB, bucket);
  return null;
}

// How full an inbox is, in total and from one network. tagged is false before the sender_tag migration has run; the
// total limit alone applies then.
async function inboxCounts(db, recipient, senderTag) {
  try {
    const row = await db
      .prepare("SELECT COUNT(*) AS total, SUM(sender_tag = ?) AS mine FROM inbox WHERE recipient = ?")
      .bind(senderTag, recipient)
      .first();
    return { total: Number(row.total), mine: Number(row.mine || 0), tagged: true };
  } catch (e) {
    if (!String(e?.message).includes("sender_tag")) throw e;
    const row = await db.prepare("SELECT COUNT(*) AS total FROM inbox WHERE recipient = ?").bind(recipient).first();
    return { total: Number(row.total), mine: 0, tagged: false };
  }
}

function inboxRefusal({ total, mine }) {
  if (total >= MAX_INBOX_PER_USER) return jsonResponse({ error: "Inbox full" }, 507);
  if (mine >= MAX_INBOX_PER_NETWORK) {
    return jsonResponse({ error: "Too many waiting messages from this network" }, 429);
  }
  return null;
}

// Stores a waiting message only if the account exists and both limits still have room, all in one statement, so
// parallel posts cannot overfill and nothing lands in the inbox of an account that is being deleted.
function insertIfRoom(db, recipient, envelope, createdAt, senderTag, tagged) {
  const insert = `INSERT INTO inbox (recipient, envelope, created_at${tagged ? ", sender_tag" : ""})
     SELECT ?1, ?2, ?3${tagged ? ", ?4" : ""}
     WHERE EXISTS (SELECT 1 FROM users WHERE username = ?1)
       AND (SELECT COUNT(*) FROM inbox WHERE recipient = ?1) < ${MAX_INBOX_PER_USER}` +
    (tagged ? ` AND (SELECT COUNT(*) FROM inbox WHERE recipient = ?1 AND sender_tag = ?4) < ${MAX_INBOX_PER_NETWORK}` : "");
  const values = tagged ? [recipient, envelope, createdAt, senderTag] : [recipient, envelope, createdAt];
  return db.prepare(insert).bind(...values).run();
}

export class PulseMeshRealtimeHub {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
  }

  async fetch(request) {
    const url = new URL(request.url);
    if (request.method === "POST" && url.pathname === "/notify") {
      try {
        const payload = await request.text();
        let delivered = 0;
        for (const ws of this.ctx.getWebSockets()) {
          try {
            ws.send(payload);
            if (Date.now() - (ws.deserializeAttachment()?.seenAt || 0) < SOCKET_SEEN_MS) delivered++;
          } catch {
            // Closed sockets are evicted automatically by runtime
          }
        }
        return jsonResponse({ ok: true, delivered });
      } catch {
        return jsonResponse({ error: "Notify failed" }, 500);
      }
    }

    // The account was deleted. Only the Worker can reach this: clients are forwarded with the /v1/realtime/ws path.
    if (request.method === "POST" && url.pathname === "/close") {
      for (const ws of this.ctx.getWebSockets()) {
        try {
          ws.close(1008, "Account deleted");
        } catch {
          // Already closed
        }
      }
      return jsonResponse({ ok: true });
    }

    const upgrade = request.headers.get("Upgrade") || "";
    if (upgrade.toLowerCase() !== "websocket") {
      return jsonResponse({ error: "Expected WebSocket upgrade" }, 426);
    }

    const verifiedUser = normalizeUsername(request.headers.get("X-Verified-Username") || "");
    if (!USERNAME_RE.test(verifiedUser)) {
      return jsonResponse({ error: "Unauthorized realtime peer" }, 401);
    }

    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];
    this.ctx.acceptWebSocket(server, [verifiedUser]);
    server.serializeAttachment({ seenAt: Date.now() });

    try {
      server.send(
        JSON.stringify({
          type: "REALTIME_READY",
          username: verifiedUser,
          peersOnline: this.ctx.getWebSockets().length,
          timestamp: Date.now(),
        })
      );
    } catch {
      // Ignore initial welcome send errors
    }

    return new Response(null, { status: 101, webSocket: client });
  }

  async webSocketMessage(ws, message) {
    const tags = this.ctx.getTags(ws);
    const sender = tags && tags.length > 0 ? tags[0] : "";

    if (typeof message !== "string") {
      // Binary frame: relay encrypted voice/DTN binary frames directly to connected peers in the hub
      for (const peer of this.ctx.getWebSockets()) {
        if (peer !== ws) {
          try {
            peer.send(message);
          } catch {
            // Ignore dropped peer socket
          }
        }
      }
      return;
    }

    let parsed;
    try {
      parsed = JSON.parse(message);
    } catch {
      return;
    }

    if (parsed.type === "PING") {
      // Kept on the socket, so that it survives hibernation. A hidden page says "away": it may be suspended next.
      ws.serializeAttachment({ seenAt: parsed.away ? 0 : Date.now() });
      try {
        ws.send(JSON.stringify({ type: "PONG", timestamp: Date.now() }));
      } catch {
        // Ignore
      }
      return;
    }

    const target = parsed.dstUsername ? normalizeUsername(parsed.dstUsername) : "";
    const outPayload = JSON.stringify({
      ...parsed,
      verifiedSender: sender,
      serverTs: Date.now(),
    });

    for (const peer of this.ctx.getWebSockets()) {
      if (peer === ws) continue;
      if (target) {
        const peerTags = this.ctx.getTags(peer);
        if (!peerTags.includes(target)) continue;
      }
      try {
        peer.send(outPayload);
      } catch {
        // Ignore dropped socket
      }
    }
  }

  async webSocketClose(ws) {
    try {
      ws.close(1000, "Closed");
    } catch {
      // Ignore
    }
  }

  async webSocketError() {
    // Handled cleanly by runtime hibernation cleanup
  }
}

export default {
  async fetch(request, env, ctx) {
    if (request.method === "OPTIONS") return jsonResponse({ ok: true });

    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";
    const clientIp = request.headers.get("CF-Connecting-IP") || "unknown";

    if (request.method === "GET" && (path === "/health" || path === "/v1/health")) {
      // Registration crashes with a 500 when the database is older than this code (missing column or tables).
      // Report that here so it shows up on a health check instead of on a user's phone.
      let schemaOk = true;
      let schemaError = "";
      try {
        await env.DB.prepare("SELECT unlock_verifier_hash FROM users LIMIT 1").first();
        await env.DB.prepare("SELECT nonce FROM auth_challenges LIMIT 1").first();
        await env.DB.prepare("SELECT username FROM vault_lockouts LIMIT 1").first();
        await env.DB.prepare("SELECT endpoint FROM push_subscriptions LIMIT 1").first();
        await env.DB.prepare("SELECT sender_tag FROM inbox LIMIT 1").first();
      } catch (e) {
        schemaOk = false;
        schemaError = String((e && e.message) || e).slice(0, 120);
      }
      // The relay works without this table, but deleted names are not remembered then: ok:false, not an error.
      let deletedNamesOk = true;
      try {
        await env.DB.prepare("SELECT name_hash FROM deleted_names LIMIT 1").first();
      } catch {
        deletedNamesOk = false;
      }
      // Nor without this column, but then the Recovery Key alone cannot sign in on a new device.
      let recoveryOk = true;
      try {
        await env.DB.prepare("SELECT recovery_verifier_hash FROM users LIMIT 1").first();
      } catch {
        recoveryOk = false;
      }
      return jsonResponse({
        // Without the secret the relay still works, but it is not set up as it should be.
        ok: schemaOk && deletedNamesOk && recoveryOk && Boolean(env.IP_HASH_SECRET),
        service: "pulsemesh-e2ee-relay",
        version: 3,
        realtimeWs: Boolean(env.REALTIME_HUB),
        turnConfigured: Boolean(env.CF_CALLS_TURN_TOKEN_ID && env.CF_CALLS_TURN_API_TOKEN),
        schemaOk,
        ipHashSecretSet: Boolean(env.IP_HASH_SECRET),
        ...(schemaOk ? {} : { schemaError }),
      }, schemaOk ? 200 : 503);
    }

    // POST /v1/users/claim — Atomic first-come-first-serve claim
    if (request.method === "POST" && path === "/v1/users/claim") {
      const allowed = await checkRateLimit(env.DB, `claim:${await networkTag(env, "claim", clientIp)}`, 30, 60 * 60 * 1000);
      if (!allowed) return jsonResponse({ error: "Rate limit exceeded" }, 429);

      const { body, error } = await readJsonBody(request, MAX_ACCOUNT_BODY_BYTES);
      if (error) return error;

      const tooBig = oversizedField(body);
      if (tooBig) return jsonResponse({ error: `${tooBig} is too large` }, 413);

      const username = normalizeUsername(body.username);
      // ch_pm3_ names are channel rooms, not people.
      if (!USERNAME_RE.test(username) || username.startsWith("ch_pm3_")) {
        return jsonResponse({ error: "Invalid username" }, 400);
      }

      const nodeId = String(body.nodeId || "").trim();
      const displayName = String(body.displayName || `@${username}`).trim().slice(0, 48);
      const publicKeyB64 = String(body.publicKeyBase64 || body.publicKeyB64 || "").trim();
      const saltHex = String(body.saltHex || "").trim();
      const pinVault = String(body.pinVault || "").trim();
      const recoveryVault = String(body.recoveryVault || "").trim();
      const authVerifierHash = String(body.authVerifierHash || "").trim();
      const unlockVerifierHash = String(body.unlockVerifierHash || "").trim();
      const signatureB64 = String(body.sig || body.signatureB64 || "").trim();
      const claimedAt = Number(body.claimedAt || Date.now());

      if (!nodeId || !publicKeyB64 || !saltHex || !pinVault || !recoveryVault || !authVerifierHash || !signatureB64) {
        return jsonResponse({ error: "Missing required claim fields" }, 400);
      }

      const canonical = `PM_CLAIM_V2|${username}|${nodeId}|${publicKeyB64}|${claimedAt}`;
      const sigOk = await verifyEcP256Signature(publicKeyB64, canonical, signatureB64);
      if (!sigOk) {
        return jsonResponse({ error: "Invalid ECDSA claim signature" }, 400);
      }

      const now = Date.now();
      // Counted before the insert, so that claims sent at once cannot pass the cap; given back if no account was made.
      const newAccounts = `new_accounts:${await networkTag(env, "new_accounts", clientIp)}`;
      if (!(await checkRateLimit(env.DB, newAccounts, MAX_NEW_ACCOUNTS_PER_NETWORK, NEW_ACCOUNT_WINDOW_MS))) {
        return jsonResponse({ error: "Too many new accounts from this network today" }, 429);
      }
      let claimed = false;
      try {
        claimed = await insertUser(env, [
          username,
          nodeId,
          displayName,
          publicKeyB64,
          saltHex,
          pinVault,
          recoveryVault,
          authVerifierHash,
          unlockVerifierHash,
          signatureB64,
          claimedAt,
          now,
        ]);
      } finally {
        if (!claimed) await refundRateLimit(env.DB, newAccounts);
      }
      if (!claimed) {
        return jsonResponse({ error: "Username already claimed", code: "ALREADY_CLAIMED" }, 409);
      }
      const recoveryVerifierHash = String(body.recoveryVerifierHash || "").trim();
      if (recoveryVerifierHash) await setRecoveryVerifier(env, username, authVerifierHash, recoveryVerifierHash);

      return jsonResponse({ ok: true, username, claimedAt }, 201);
    }

    // POST /v1/users/:username/challenge — Issue single-use 60s auth challenge nonce
    const challengeMatch = path.match(/^\/v1\/users\/([^/]+)\/challenge$/);
    if (request.method === "POST" && challengeMatch) {
      const allowed = await checkRateLimit(env.DB, `challenge:${await networkTag(env, "challenge", clientIp)}`, 60, 60 * 1000);
      if (!allowed) return jsonResponse({ error: "Rate limit exceeded" }, 429);

      const username = normalizeUsername(pathName(challengeMatch[1]));
      if (!USERNAME_RE.test(username)) return jsonResponse({ error: "Invalid username" }, 400);

      const existing = await env.DB.prepare("SELECT username FROM users WHERE username = ?")
        .bind(username)
        .first();
      if (!existing) return jsonResponse({ error: "Not found" }, 404);

      const now = Date.now();
      const expiresAt = now + CHALLENGE_TTL_MS;
      const nonce = randomHex(32);
      await env.DB.prepare("DELETE FROM auth_challenges WHERE expires_at < ?").bind(now).run();
      await env.DB.prepare(
        `INSERT INTO auth_challenges (nonce, username, created_at, expires_at)
         SELECT ?1, ?2, ?3, ?4 WHERE EXISTS (SELECT 1 FROM users WHERE username = ?2)`
      )
        .bind(nonce, username, now, expiresAt)
        .run();

      return jsonResponse({ ok: true, username, nonce, expiresAt });
    }

    // POST /v1/users/:username/vault — Authenticated / rate-limited & lockout-protected vault retrieval
    const vaultMatch = path.match(/^\/v1\/users\/([^/]+)\/vault$/);
    if (request.method === "POST" && vaultMatch) {
      const ipAllowed = await checkRateLimit(env.DB, `vault:${await networkTag(env, "vault", clientIp)}`, 30, 15 * 60 * 1000);
      if (!ipAllowed) return jsonResponse({ error: "Rate limit exceeded" }, 429);

      const username = normalizeUsername(pathName(vaultMatch[1]));
      if (!USERNAME_RE.test(username)) return jsonResponse({ error: "Invalid username" }, 400);

      const row = await env.DB.prepare(
        `SELECT username, public_key_b64, salt_hex, pin_vault, recovery_vault,
                auth_verifier_hash, unlock_verifier_hash
         FROM users WHERE username = ?`
      )
        .bind(username)
        .first();
      if (!row) return jsonResponse({ error: "Not found" }, 404);

      const { body, error } = await readJsonBody(request, MAX_SMALL_BODY_BYTES, { lenient: true });
      if (error) return error;

      let authorized = false;

      // 1. Challenge ECDSA signature or auth token check
      const stdAuth = await verifyUserRequestAuth(request, env, username, row, body);
      if (stdAuth.ok) {
        authorized = true;
      }

      // 2. Explicit ECDSA signature over PM_VAULT_CHALLENGE|<username>|<nonce>
      if (!authorized && body && body.nonce && body.sig) {
        const sigOk = await verifyEcP256Signature(
          row.public_key_b64,
          `PM_VAULT_CHALLENGE|${username}|${String(body.nonce).trim()}`,
          String(body.sig).trim()
        );
        if (sigOk && (await consumeValidChallenge(env.DB, username, String(body.nonce).trim()))) {
          authorized = true;
        }
      }

      // Failed unlock proofs never stand in the way of the token or a key signature checked above. Every other try
      // is counted before its proof is looked at; a right proof starts the count again.
      const failKey = await lockoutKey(env, row, username, clientIp);
      let attempt = null;
      if (!authorized) {
        attempt = await countUnlockTry(env.DB, failKey, username);
        if (!attempt) {
          const lockout = await env.DB.prepare("SELECT locked_until FROM vault_lockouts WHERE username = ?")
            .bind(failKey)
            .first();
          return jsonResponse(
            {
              error: "Vault temporarily locked due to failed unlock attempts",
              retryAfterMs: Math.max(0, Number(lockout?.locked_until || 0) - Date.now()),
            },
            423
          );
        }
      }

      // 3. Server-verified unlock proof (600,000-iteration PBKDF2-HMAC-SHA256, with legacy 100k recovery fallback)
      const unlockProof = (
        request.headers.get("X-PulseMesh-Unlock-Proof") ||
        (body && body.unlockProof) ||
        ""
      ).trim();
      const legacyUnlockProof = String((body && body.legacyUnlockProof) || "").trim();
      if (!authorized) {
        const verifiers = [row.unlock_verifier_hash, await recoveryVerifierOf(env, username)].filter(Boolean);
        for (const cand of [unlockProof, legacyUnlockProof].filter(Boolean)) {
          const computedHash = await sha256LowerHex(`PM_VAULT_PROOF_V3:${cand}`);
          if (verifiers.some((verifier) => constantTimeEqual(computedHash, verifier))) {
            authorized = true;
            break;
          }
        }
      }

      if (!authorized) {
        return jsonResponse(
          {
            error: "Unauthorized vault unlock",
            remainingAttempts: Math.max(0, MAX_VAULT_FAILURES - Number(attempt.failed_attempts)),
          },
          401
        );
      }

      await env.DB.prepare("DELETE FROM vault_lockouts WHERE username = ?").bind(failKey).run();

      return jsonResponse({
        ok: true,
        v: 3,
        username: row.username,
        saltHex: row.salt_hex,
        pinVault: row.pin_vault,
        recoveryVault: row.recovery_vault,
      });
    }

    // GET /v1/users/:username — Fetch STRICTLY public identity fields only (never expose vaults/salts/verifier hashes)
    const userMatch = path.match(/^\/v1\/users\/([^/]+)$/);
    if (request.method === "GET" && userMatch) {
      const allowed = await checkRateLimit(env.DB, `lookup:${await networkTag(env, "lookup", clientIp)}`, 180, 60 * 1000);
      if (!allowed) return jsonResponse({ error: "Rate limit exceeded" }, 429);

      const username = normalizeUsername(pathName(userMatch[1]));
      if (!USERNAME_RE.test(username)) return jsonResponse({ error: "Invalid username" }, 400);

      const row = await env.DB.prepare(
        `SELECT username, node_id, display_name, public_key_b64, signature_b64, claimed_at
         FROM users WHERE username = ?`
      )
        .bind(username)
        .first();

      if (!row) return jsonResponse({ error: "Not found" }, 404);

      return jsonResponse({
        v: 3,
        username: row.username,
        nodeId: row.node_id,
        displayName: row.display_name,
        publicKeyBase64: row.public_key_b64,
        sig: row.signature_b64,
        claimedAt: row.claimed_at,
      });
    }

    // PUT /v1/users/:username — Authenticated update (displayName / rotated EC key / vaults)
    if (request.method === "PUT" && userMatch) {
      const username = normalizeUsername(pathName(userMatch[1]));
      if (!USERNAME_RE.test(username)) return jsonResponse({ error: "Invalid username" }, 400);

      const existing = await env.DB.prepare(
        "SELECT public_key_b64, auth_verifier_hash, claimed_at, recovery_vault FROM users WHERE username = ?"
      )
        .bind(username)
        .first();
      if (!existing) return jsonResponse({ error: "Not found" }, 404);

      const { body, error } = await readJsonBody(request, MAX_ACCOUNT_BODY_BYTES);
      if (error) return error;

      // Only the token or a one-time challenge signature. The signature in the public record proves nothing about
      // who is asking.
      const refused = await refuseWrite(
        env, request, clientIp, existing, null,
        async () => (await verifyUserRequestAuth(request, env, username, existing)).ok,
        jsonResponse({ error: "Unauthorized update" }, 403)
      );
      if (refused) return refused;

      const newNodeId = String(body.nodeId || "").trim();
      const newDisplay = String(body.displayName || `@${username}`).trim().slice(0, 48);
      const newPubKey = String(body.publicKeyBase64 || body.publicKeyB64 || "").trim();
      const newSig = String(body.sig || body.signatureB64 || "").trim();
      const newSaltHex = String(body.saltHex || "").trim();
      const updateAllowed = await checkRateLimit(env.DB, `update:${username}`, 30, 60 * 60 * 1000);
      if (!updateAllowed) return jsonResponse({ error: "Rate limit exceeded" }, 429);
      const tooBig = oversizedField(body);
      if (tooBig) return jsonResponse({ error: `${tooBig} is too large` }, 413);
      if (!newNodeId) return jsonResponse({ error: "Missing nodeId" }, 400);

      const canonical = `PM_CLAIM_V2|${username}|${newNodeId}|${newPubKey}|${existing.claimed_at}`;
      if (!(await verifyEcP256Signature(newPubKey, canonical, newSig))) {
        return jsonResponse({ error: "Invalid claim signature" }, 400);
      }

      // The token hash is different for every claim: a name deleted and claimed again in the meantime is not touched.
      const updated = await env.DB.prepare(
        `UPDATE users SET
           node_id = ?,
           salt_hex = COALESCE(NULLIF(?, ''), salt_hex),
           display_name = ?,
           public_key_b64 = ?,
           pin_vault = COALESCE(NULLIF(?, ''), pin_vault),
           recovery_vault = COALESCE(NULLIF(?, ''), recovery_vault),
           unlock_verifier_hash = COALESCE(NULLIF(?, ''), unlock_verifier_hash),
           signature_b64 = ?,
           updated_at = ?
         WHERE username = ? AND auth_verifier_hash = ?`
      )
        .bind(
          newNodeId,
          newSaltHex,
          newDisplay,
          newPubKey,
          String(body.pinVault || ""),
          String(body.recoveryVault || ""),
          String(body.unlockVerifierHash || ""),
          newSig,
          Date.now(),
          username,
          existing.auth_verifier_hash
        )
        .run();
      if (!updated.meta?.changes) return jsonResponse({ error: "Not found" }, 404);
      // A new key or recovery vault ends the old Recovery Key's access, also when the client sends no new proof.
      const recoveryVerifierHash = String(body.recoveryVerifierHash || "").trim();
      const isReplaced = newPubKey !== existing.public_key_b64 ||
        Boolean(body.recoveryVault && body.recoveryVault !== existing.recovery_vault);
      if (recoveryVerifierHash || isReplaced) {
        await setRecoveryVerifier(env, username, existing.auth_verifier_hash, recoveryVerifierHash);
      }

      return jsonResponse({ ok: true, username });
    }

    // DELETE /v1/users/:username — Authenticated permanent deletion
    if (request.method === "DELETE" && userMatch) {
      const username = normalizeUsername(pathName(userMatch[1]));
      if (!USERNAME_RE.test(username)) return jsonResponse({ error: "Invalid username" }, 400);

      const existing = await env.DB.prepare(
        "SELECT public_key_b64, auth_verifier_hash, claimed_at FROM users WHERE username = ?"
      )
        .bind(username)
        .first();
      if (!existing) return jsonResponse({ ok: true, username, alreadyDeleted: true });

      const refused = await refuseWrite(
        env, request, clientIp, existing, null,
        async () => {
          if ((await verifyUserRequestAuth(request, env, username, existing)).ok) return true;
          const sig = request.headers.get("X-PM-Signature") || "";
          return Boolean(sig) && verifyEcP256Signature(existing.public_key_b64, `DELETE|${username}`, sig);
        },
        jsonResponse({ error: "Unauthorized deletion" }, 403)
      );
      if (refused) return refused;

      // One transaction, the account first: whatever arrives later finds no account and stores nothing. Only the account
      // that was authorized is deleted, and the rest only if the name is free then. A second delete that comes late
      // therefore leaves a new owner of the name alone.
      const account = "username = ? AND auth_verifier_hash = ? AND claimed_at = ?";
      const accountValues = [username, existing.auth_verifier_hash, existing.claimed_at];
      const remove = (sql, ...values) => env.DB.prepare(sql).bind(...values);
      const removeRest = (table, where, ...values) =>
        remove(`DELETE FROM ${table} WHERE (${where}) AND NOT EXISTS (SELECT 1 FROM users WHERE username = ?)`,
          ...values, username);
      const turnRows = `turn:${username}:`;
      const pushRows = `push_sub:${username}:`;
      const statements = [
        remove(`DELETE FROM users WHERE ${account}`, ...accountValues),
        removeRest("inbox", "recipient = ?", username),
        // Not LIKE: "_" is a LIKE wildcard and is allowed in usernames.
        removeRest("vault_lockouts", "username = ? OR substr(username, 1, ?) = ?",
          username, username.length + 1, `${username}|`),
        removeRest("auth_challenges", "username = ?", username),
        removeRest("push_subscriptions", "username = ?", username),
        removeRest(
          "rate_limits", "bucket IN (?, ?, ?, ?) OR substr(bucket, 1, ?) = ? OR substr(bucket, 1, ?) = ?",
          `recv_in:${username}`, `update:${username}`, `ack:${username}`, `push_wake:${username}`,
          turnRows.length, turnRows, pushRows.length, pushRows
        ),
      ];
      const hash = await deletedNameHash(env, username);
      let results = null;
      if (hash) {
        // Ahead of the deletes, while the account row still says when it was claimed.
        const remember = remove(
          `INSERT INTO deleted_names (name_hash, claimed_at, deleted_at)
           SELECT ?, claimed_at, ? FROM users WHERE ${account}
           ON CONFLICT(name_hash) DO UPDATE SET
             claimed_at = MAX(claimed_at, excluded.claimed_at), deleted_at = excluded.deleted_at`,
          hash, Date.now(), ...accountValues
        );
        try {
          results = (await env.DB.batch([remember, ...statements])).slice(1);
        } catch (e) {
          if (!noDeletedNamesTable(e)) throw e;
        }
      }
      results ??= await env.DB.batch(statements);
      // Another request deleted this account first. The sockets of the name may belong to a new owner now.
      if (!results[0].meta?.changes) return jsonResponse({ ok: true, username, alreadyDeleted: true });
      if (env.REALTIME_HUB) {
        try {
          const stub = env.REALTIME_HUB.get(env.REALTIME_HUB.idFromName(`inbox:${username}`));
          await stub.fetch(new Request("https://realtime.internal/close", { method: "POST" }));
        } catch {
          // The account is gone either way; an open socket only waits for wakeups that will not come.
        }
      }
      return jsonResponse({ ok: true, username, deleted: true });
    }

    // Inbox endpoints: /v1/inbox/:username
    const inboxMatch = path.match(/^\/v1\/inbox\/([^/]+)$/);
    if (request.method === "POST" && inboxMatch) {
      // Not cut to 24: a longer name (a channel room, say) must not reach the account that has its first letters.
      const recipient = cleanUsername(pathName(inboxMatch[1]));
      const userExists = USERNAME_RE.test(recipient)
        ? await env.DB.prepare("SELECT username FROM users WHERE username = ?").bind(recipient).first()
        : null;

      // Posts to names that do not exist have their own limit, so they cannot use up the one for real messages.
      const sendKind = userExists ? "send" : "send_miss";
      const ipAllowed = await checkRateLimit(
        env.DB,
        `${sendKind}:${await networkTag(env, sendKind, clientIp)}`,
        userExists ? 120 : 300,
        60 * 1000
      );
      if (!ipAllowed) return jsonResponse({ error: "Rate limit exceeded" }, 429);
      if (!USERNAME_RE.test(recipient)) return jsonResponse({ error: "Invalid recipient" }, 400);
      if (!userExists) return jsonResponse({ error: "Recipient not found" }, 404);

      const contentLenHeader = Number(request.headers.get("Content-Length") || 0);
      if (contentLenHeader > MAX_ENVELOPE_BYTES) {
        return jsonResponse({ error: "Envelope exceeds 64 KB limit" }, 413);
      }

      const envelope = await request.text();
      if (!envelope) return jsonResponse({ error: "Empty envelope" }, 400);
      const byteLength = new TextEncoder().encode(envelope).length;
      if (byteLength > MAX_ENVELOPE_BYTES) {
        return jsonResponse({ error: "Envelope exceeds 64 KB limit" }, 413);
      }

      const now = Date.now();
      await env.DB.prepare("DELETE FROM inbox WHERE created_at < ?")
        .bind(now - INBOX_TTL_MS)
        .run();

      // Waiting messages are never pushed out to make room: a full inbox refuses the new one, and the sender keeps it.
      // Refused posts do not count against the recipient's budget, so that one sender cannot use it up for the others.
      const senderTag = await networkTag(env, `inbox:${recipient}`, clientIp);
      const counts = await inboxCounts(env.DB, recipient, senderTag);
      const full = inboxRefusal(counts);
      if (full) return full;
      const bytes = `bytes:${await networkTag(env, "bytes", clientIp)}`;
      if (!(await checkRateLimit(env.DB, bytes, MAX_STORED_BYTES_PER_NETWORK, BYTE_BUDGET_WINDOW_MS, byteLength))) {
        return jsonResponse({ error: "Daily storage limit for this network exceeded" }, 429);
      }
      const budget = `recv_in:${recipient}`;
      if (!(await checkRateLimit(env.DB, budget, 300, 60 * 1000))) {
        await refundRateLimit(env.DB, bytes, byteLength);
        return jsonResponse({ error: "Recipient rate limit exceeded" }, 429);
      }
      const res = await insertIfRoom(env.DB, recipient, envelope, now, senderTag, counts.tagged);
      if (!res.meta?.changes) {
        // Parallel posts filled the last places, or the account was just deleted.
        await refundRateLimit(env.DB, bytes, byteLength);
        if (!(await env.DB.prepare("SELECT 1 FROM users WHERE username = ?").bind(recipient).first())) {
          // The count above may have been written after the deletion. It must not keep the name.
          await env.DB.prepare("DELETE FROM rate_limits WHERE bucket = ?").bind(budget).run();
          return jsonResponse({ error: "Recipient not found" }, 404);
        }
        await refundRateLimit(env.DB, budget);
        // Still 429 if places were freed again meanwhile: the sender keeps the message and tries again.
        return inboxRefusal(await inboxCounts(env.DB, recipient, senderTag)) ??
          jsonResponse({ error: "Inbox busy, try again" }, 429);
      }
      const insertedId = res.meta?.last_row_id || 0;

      // Wake any connected Durable Object realtime WebSocket listeners for this user's inbox
      let delivered = 0;
      if (env.REALTIME_HUB) {
        try {
          const stub = env.REALTIME_HUB.get(env.REALTIME_HUB.idFromName(`inbox:${recipient}`));
          const notified = await stub.fetch(
            new Request("https://realtime.internal/notify", {
              method: "POST",
              body: JSON.stringify({
                type: "INBOX_WAKEUP",
                id: insertedId,
                recipient,
                createdAt: now,
              }),
            })
          );
          delivered = (await notified.json()).delivered;
        } catch {
          // Non-fatal wakeup failure
        }
      }

      // No app is connected: wake the browsers that asked for it, after the answer where the runtime allows.
      if (!(delivered > 0) && url.searchParams.get("wake") !== "0") {
        const wakeup = sendWakeup(env, recipient, (url, init) => fetch(url, init))
          .catch((e) => console.warn(`Web push failed: ${e?.name || "Error"}`));
        if (ctx?.waitUntil) ctx.waitUntil(wakeup);
        else await wakeup;
      }

      return jsonResponse({ ok: true, id: insertedId }, 201);
    }

    // GET /v1/inbox/:username — Authenticated fetch only (401 without valid auth)
    if (request.method === "GET" && inboxMatch) {
      const allowed = await checkRateLimit(env.DB, `inbox_get:${await networkTag(env, "inbox_get", clientIp)}`, 180, 60 * 1000);
      if (!allowed) return jsonResponse({ error: "Rate limit exceeded" }, 429);

      const recipient = normalizeUsername(pathName(inboxMatch[1]));
      if (!USERNAME_RE.test(recipient)) return jsonResponse({ error: "Invalid recipient" }, 400);

      const userRow = await env.DB.prepare(
        "SELECT public_key_b64, auth_verifier_hash FROM users WHERE username = ?"
      )
        .bind(recipient)
        .first();
      if (!userRow) return jsonResponse({ error: "Unauthorized" }, 401);

      const authRes = await verifyUserRequestAuth(request, env, recipient, userRow);
      if (!authRes.ok) return jsonResponse({ error: "Unauthorized inbox access" }, 401);

      const afterId = Math.max(0, Number(url.searchParams.get("after") || 0));
      const { results } = await env.DB.prepare(
        "SELECT id, envelope, created_at FROM inbox WHERE recipient = ? AND id > ? ORDER BY id ASC LIMIT 100"
      )
        .bind(recipient, afterId)
        .all();

      return jsonResponse({
        messages: results || [],
        nextCursor: results && results.length ? results[results.length - 1].id : afterId,
      });
    }

    // DELETE /v1/inbox/:username — Authenticated cleanup
    if (request.method === "DELETE" && inboxMatch) {
      const recipient = normalizeUsername(pathName(inboxMatch[1]));
      if (!USERNAME_RE.test(recipient)) return jsonResponse({ error: "Invalid recipient" }, 400);

      const userRow = await env.DB.prepare(
        "SELECT public_key_b64, auth_verifier_hash FROM users WHERE username = ?"
      )
        .bind(recipient)
        .first();
      if (!userRow) return jsonResponse({ error: "Unauthorized" }, 401);

      const refused = await refuseWrite(
        env, request, clientIp, userRow, null,
        async () => (await verifyUserRequestAuth(request, env, recipient, userRow)).ok,
        jsonResponse({ error: "Unauthorized inbox delete" }, 401)
      );
      if (refused) return refused;

      const upToIdParam = url.searchParams.get("upToId");
      if (upToIdParam !== null) {
        const upToId = Number(upToIdParam || 0);
        await env.DB.prepare(`DELETE FROM inbox WHERE recipient = ? AND id <= ? AND ${SAME_ACCOUNT}`)
          .bind(recipient, upToId, recipient, userRow.auth_verifier_hash)
          .run();
      } else {
        await env.DB.prepare(`DELETE FROM inbox WHERE recipient = ? AND ${SAME_ACCOUNT}`)
          .bind(recipient, recipient, userRow.auth_verifier_hash)
          .run();
      }
      return jsonResponse({ ok: true, deleted: true });
    }

    // POST /v1/inbox/:username/ack — Authenticated delete up to cursor
    const ackMatch = path.match(/^\/v1\/inbox\/([^/]+)\/ack$/);
    if (request.method === "POST" && ackMatch) {
      const recipient = normalizeUsername(pathName(ackMatch[1]));
      if (!USERNAME_RE.test(recipient)) return jsonResponse({ error: "Invalid recipient" }, 400);

      const { body, error } = await readJsonBody(request, MAX_SMALL_BODY_BYTES);
      if (error) return error;
      const upToId = Number(body.upToId || 0) || 0;
      const sig = String(body.sig || "");
      const user = await env.DB.prepare(
        "SELECT public_key_b64, auth_verifier_hash FROM users WHERE username = ?"
      )
        .bind(recipient)
        .first();
      if (!user) return jsonResponse({ error: "Unauthorized ACK" }, 401);

      const refused = await refuseWrite(
        env, request, clientIp, user, body,
        async () =>
          (await verifyUserRequestAuth(request, env, recipient, user, body)).ok ||
          (Boolean(sig) && verifyEcP256Signature(user.public_key_b64, `ACK|${recipient}|${upToId}`, sig)),
        jsonResponse({ error: "Unauthorized ACK" }, 401)
      );
      if (refused) return refused;
      const ackAllowed = await checkRateLimit(env.DB, `ack:${recipient}`, 120, 60 * 1000);
      if (!ackAllowed) return jsonResponse({ error: "Rate limit exceeded" }, 429);

      await env.DB.prepare(`DELETE FROM inbox WHERE recipient = ? AND id <= ? AND ${SAME_ACCOUNT}`)
        .bind(recipient, upToId, recipient, user.auth_verifier_hash)
        .run();

      return jsonResponse({ ok: true, ackedUpTo: upToId });
    }

    // PUT & GET /v1/users/:username/backup — Authenticated E2EE backup
    const backupMatch = path.match(/^\/v1\/users\/([^/]+)\/backup$/);
    if (backupMatch) {
      const username = normalizeUsername(pathName(backupMatch[1]));
      if (!USERNAME_RE.test(username)) return jsonResponse({ error: "Invalid username" }, 400);

      const existing = await env.DB.prepare(
        "SELECT public_key_b64, auth_verifier_hash, backup_blob, backup_updated_at FROM users WHERE username = ?"
      )
        .bind(username)
        .first();
      if (!existing) return jsonResponse({ error: "Not found" }, 404);

      const authRes = await verifyUserRequestAuth(request, env, username, existing);
      if (!authRes.ok) {
        return jsonResponse({ error: "Unauthorized backup access" }, 401);
      }

      if (request.method === "GET") {
        return jsonResponse({
          ok: true,
          username,
          backupBlob: existing.backup_blob || "",
          updatedAt: existing.backup_updated_at || 0,
        });
      }

      if (request.method === "PUT") {
        const { body, error } = await readJsonBody(request, MAX_BACKUP_BODY_BYTES);
        if (error) return error;
        const blob = String(body.backupBlob || "").trim();
        if ((!blob.startsWith("PMB1:") && !blob.startsWith("PMB2:")) || new TextEncoder().encode(blob).length > MAX_BACKUP_BYTES) {
          return jsonResponse({ error: "Invalid or oversized encrypted backup" }, 400);
        }
        const now = Date.now();
        const saved = await env.DB.prepare(
          "UPDATE users SET backup_blob = ?, backup_updated_at = ?, updated_at = ? WHERE username = ? AND auth_verifier_hash = ?"
        )
          .bind(blob, now, now, username, existing.auth_verifier_hash)
          .run();
        if (!saved.meta?.changes) return jsonResponse({ error: "Not found" }, 404);
        return jsonResponse({ ok: true, username, updatedAt: now });
      }
    }

    // GET /v1/realtime/ws — Authenticated Durable Object WebSocket Hub
    if (request.method === "GET" && path === "/v1/realtime/ws") {
      if (!env.REALTIME_HUB) {
        return jsonResponse({ error: "Realtime hub not bound" }, 503);
      }

      const username = normalizeUsername(
        url.searchParams.get("username") || request.headers.get("X-PM-Username") || ""
      );
      if (!USERNAME_RE.test(username)) {
        return jsonResponse({ error: "Missing or invalid username" }, 400);
      }

      const userRow = await env.DB.prepare(
        "SELECT public_key_b64, auth_verifier_hash FROM users WHERE username = ?"
      )
        .bind(username)
        .first();
      if (!userRow) return jsonResponse({ error: "Unauthorized" }, 401);

      const qsToken = url.searchParams.get("token") || "";
      const qsNonce = url.searchParams.get("nonce") || "";
      const qsSig = url.searchParams.get("sig") || "";
      const authRes = await verifyUserRequestAuth(request, env, username, userRow, {
        authToken: qsToken,
        nonce: qsNonce,
        sig: qsSig,
      });
      if (!authRes.ok) return jsonResponse({ error: "Unauthorized WebSocket connection" }, 401);

      const roomRaw = String(url.searchParams.get("room") || `inbox:${username}`).trim();
      const safeRoom = roomRaw.replace(/[^a-zA-Z0-9_:-]/g, "").slice(0, 64) || `inbox:${username}`;
      // Only your own inbox or a channel room. Anything else would let one user listen to another's wakeups.
      if (safeRoom !== `inbox:${username}` && !/^ch_[A-Za-z0-9_-]{1,61}$/.test(safeRoom)) {
        return jsonResponse({ error: "Room not allowed" }, 403);
      }
      const stub = env.REALTIME_HUB.get(env.REALTIME_HUB.idFromName(safeRoom));

      const forwardHeaders = new Headers(request.headers);
      forwardHeaders.set("X-Verified-Username", username);
      return stub.fetch(new Request(request.url, { method: "GET", headers: forwardHeaders }));
    }

    // POST /v1/turn/credentials — Authenticated Cloudflare Calls TURN ICE server minting (with STUN fallback)
    if (request.method === "POST" && path === "/v1/turn/credentials") {
      const username = normalizeUsername(
        url.searchParams.get("username") || request.headers.get("X-PM-Username") || ""
      );
      const { body, error } = await readJsonBody(request, MAX_SMALL_BODY_BYTES, { lenient: true });
      if (error) return error;
      const targetUser = username || normalizeUsername(body.username || "");
      if (!USERNAME_RE.test(targetUser)) {
        return jsonResponse({ error: "Missing username" }, 400);
      }

      const userRow = await env.DB.prepare(
        "SELECT public_key_b64, auth_verifier_hash FROM users WHERE username = ?"
      )
        .bind(targetUser)
        .first();
      if (!userRow) return jsonResponse({ error: "Unauthorized" }, 401);

      const allowed = await checkRateLimit(env.DB, `turn:${targetUser}:${await networkTag(env, "turn", clientIp)}`, 30, 60 * 60 * 1000);
      if (!allowed) return jsonResponse({ error: "Rate limit exceeded" }, 429);

      const authRes = await verifyUserRequestAuth(request, env, targetUser, userRow, body);
      if (!authRes.ok) return jsonResponse({ error: "Unauthorized TURN request" }, 401);

      if (env.CF_CALLS_TURN_TOKEN_ID && env.CF_CALLS_TURN_API_TOKEN) {
        try {
          const cfResp = await fetch(
            `https://rtc.live.cloudflare.com/v1/turn/keys/${env.CF_CALLS_TURN_TOKEN_ID}/credentials/generate-ice-servers`,
            {
              method: "POST",
              headers: {
                Authorization: `Bearer ${env.CF_CALLS_TURN_API_TOKEN}`,
                "Content-Type": "application/json",
              },
              body: JSON.stringify({ ttl: 14400 }),
            }
          );
          if (cfResp.ok) {
            const turnData = await cfResp.json();
            return jsonResponse({
              ok: true,
              provider: "cloudflare-turn",
              iceServers: Array.isArray(turnData.iceServers) ? turnData.iceServers : [turnData.iceServers],
            });
          }
        } catch {
          // Fall back gracefully to public STUN if TURN API is temporarily unreachable
        }
      }

      return jsonResponse({
        ok: true,
        provider: "stun-fallback",
        iceServers: [
          {
            urls: [
              "stun:stun.cloudflare.com:3478",
              "stun:stun.l.google.com:19302",
            ],
          },
        ],
      });
    }

    // GET /v1/push/vapid-public-key — Public Web Push VAPID key discovery for iOS 16.4+ / desktop PWAs
    if (request.method === "GET" && path === "/v1/push/vapid-public-key") {
      const vapidPublicKey = String(env.VAPID_PUBLIC_KEY || "").trim();
      const enabled = Boolean(vapidPublicKey && env.VAPID_PRIVATE_KEY);
      return jsonResponse({
        ok: true,
        enabled,
        vapidPublicKey: enabled ? vapidPublicKey : "",
      });
    }

    // POST & DELETE /v1/push/subscribe — Authenticated Web Push subscription management
    if (path === "/v1/push/subscribe" && (request.method === "POST" || request.method === "DELETE")) {
      const { body, error } = await readJsonBody(request, MAX_SMALL_BODY_BYTES);
      if (error) return error;

      const username = normalizeUsername(
        url.searchParams.get("username") || request.headers.get("X-PM-Username") || body.username || ""
      );
      if (!USERNAME_RE.test(username)) {
        return jsonResponse({ error: "Invalid username" }, 400);
      }

      const userRow = await env.DB.prepare(
        "SELECT public_key_b64, auth_verifier_hash FROM users WHERE username = ?"
      )
        .bind(username)
        .first();
      if (!userRow) return jsonResponse({ error: "Unauthorized" }, 401);

      const authRes = await verifyUserRequestAuth(request, env, username, userRow, body);
      if (!authRes.ok) {
        return jsonResponse({ error: "Unauthorized push subscription access" }, 401);
      }

      const sub = body.subscription && typeof body.subscription === "object" ? body.subscription : body;
      const endpoint = String(sub.endpoint || "").trim();

      if (request.method === "DELETE") {
        if (endpoint) {
          await env.DB.prepare("DELETE FROM push_subscriptions WHERE username = ? AND endpoint = ?")
            .bind(username, endpoint)
            .run();
        } else {
          await env.DB.prepare("DELETE FROM push_subscriptions WHERE username = ?")
            .bind(username)
            .run();
        }
        return jsonResponse({ ok: true, unsubscribed: true });
      }

      const keys = sub.keys && typeof sub.keys === "object" ? sub.keys : {};
      const p256dh = String(keys.p256dh || "").trim();
      const auth = String(keys.auth || "").trim();
      if (!isAllowedPushEndpoint(endpoint) || endpoint.length > 2048 || !p256dh || !auth) {
        return jsonResponse({ error: "Invalid Web Push subscription payload" }, 400);
      }

      const allowed = await checkRateLimit(env.DB, `push_sub:${username}:${await networkTag(env, "push_sub", clientIp)}`, 30, 60 * 60 * 1000);
      if (!allowed) return jsonResponse({ error: "Rate limit exceeded" }, 429);

      const now = Date.now();
      const saved = await env.DB.prepare(
        `INSERT INTO push_subscriptions (username, endpoint, p256dh, auth, created_at, updated_at)
         SELECT ?1, ?2, ?3, ?4, ?5, ?5 WHERE EXISTS (SELECT 1 FROM users WHERE username = ?1)
         ON CONFLICT(endpoint) DO UPDATE SET
           username = excluded.username,
           p256dh = excluded.p256dh,
           auth = excluded.auth,
           updated_at = excluded.updated_at`
      )
        .bind(username, endpoint, p256dh, auth, now)
        .run();
      if (!saved.meta?.changes) return jsonResponse({ error: "Unauthorized" }, 401);

      // Keep the 5 newest per username. One statement, so parallel subscribes cannot remove more than the extra ones.
      await env.DB.prepare(
        `DELETE FROM push_subscriptions WHERE username = ?1 AND id NOT IN (
           SELECT id FROM push_subscriptions WHERE username = ?1 ORDER BY updated_at DESC, id DESC LIMIT 5)`
      )
        .bind(username)
        .run();

      return jsonResponse({ ok: true, subscribed: true });
    }

    return jsonResponse({ error: "Not found" }, 404);
  },

  // Daily cron (see wrangler.toml).
  async scheduled(event, env) {
    const now = Date.now();
    const purges = [
      ["DELETE FROM rate_limits WHERE window_start < ?", now - RATE_ROW_TTL_MS],
      ["DELETE FROM auth_challenges WHERE expires_at < ?", now],
      // One network's count (a key with "|") goes once it is not locked. The single count of an old short-PIN account
      // stays until 30 days after its lockout ended, so that its backoff does not start again every day.
      [
        "DELETE FROM vault_lockouts WHERE (instr(username, '|') > 0 AND locked_until < ?)" +
          " OR (locked_until > 0 AND locked_until < ?)",
        now,
        now - OLD_PIN_LOCKOUT_KEEP_MS,
      ],
      ["DELETE FROM inbox WHERE created_at < ?", now - INBOX_TTL_MS],
      ["DELETE FROM deleted_names WHERE deleted_at < ?", now - DELETED_NAME_TTL_MS],
      // Left behind by accounts deleted before deletion removed them.
      ["DELETE FROM inbox WHERE recipient NOT IN (SELECT username FROM users)"],
      ["DELETE FROM push_subscriptions WHERE username NOT IN (SELECT username FROM users)"],
    ];
    // Each on its own: one that fails does not stop the rest, and the run is still reported as failed.
    const failures = [];
    for (const [sql, ...values] of purges) {
      try {
        await env.DB.prepare(sql).bind(...values).run();
      } catch (e) {
        if (noDeletedNamesTable(e)) continue;
        failures.push(`${sql.split(" WHERE")[0]}: ${e?.message || e}`);
      }
    }
    if (failures.length) throw new Error(`Cleanup failed: ${failures.join("; ")}`);
  },
};
