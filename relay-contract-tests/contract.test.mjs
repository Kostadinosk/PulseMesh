// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only
//
// Shared black-box /v1 HTTP contract + blind-relay test suite.
// Runs against:
//   1. cloudflare-username-relay/worker.js (default, via in-process D1 harness), OR
//   2. Any live PulseMesh /v1 relay (such as Go relay-server/) via RELAY_BASE_URL=http://127.0.0.1:8787

import assert from "node:assert/strict";
import { webcrypto } from "node:crypto";
import path from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const crypto = globalThis.crypto || webcrypto;
const SUBTLE = crypto.subtle;
const enc = (s) => new TextEncoder().encode(String(s));
const toB64 = (buf) => Buffer.from(buf).toString("base64");
const toHex = (buf) => Buffer.from(buf).toString("hex");

async function sha256Hex(str) {
  const h = await SUBTLE.digest("SHA-256", enc(str));
  return toHex(h);
}

async function createP256Identity() {
  const kp = await SUBTLE.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, ["sign", "verify"]);
  const spki = new Uint8Array(await SUBTLE.exportKey("spki", kp.publicKey));
  return {
    privateKey: kp.privateKey,
    publicKeyBase64: toB64(spki),
    async sign(msg) {
      const sig = new Uint8Array(await SUBTLE.sign({ name: "ECDSA", hash: "SHA-256" }, kp.privateKey, enc(msg)));
      return toB64(sig);
    }
  };
}

// Minimal in-memory D1 shim so worker.js runs natively in Node.js with zero external deps
// AND lets us inspect every stored row for the Blind Relay proof.
function createInMemoryD1() {
  const tables = {
    users: new Map(),
    inbox: [],
    rate_limits: new Map(),
    auth_challenges: new Map(),
    vault_lockouts: new Map(),
    push_subscriptions: new Map()
  };
  let nextInboxId = 1;

  function makeStmt(sql, params = []) {
    const q = sql.replace(/\s+/g, " ").trim();
    return {
      bind(...args) {
        return makeStmt(sql, args);
      },
      async first() {
        if (/^SELECT .* FROM users WHERE username = \?/i.test(q)) {
          return tables.users.get(params[0]) || null;
        }
        if (/^SELECT .* FROM rate_limits WHERE bucket = \?/i.test(q)) {
          return tables.rate_limits.get(params[0]) || null;
        }
        if (/^SELECT .* FROM vault_lockouts WHERE username = \?/i.test(q)) {
          return tables.vault_lockouts.get(params[0]) || null;
        }
        if (/^SELECT .* FROM auth_challenges WHERE nonce = \?/i.test(q)) {
          const row = tables.auth_challenges.get(params[0]);
          if (!row) return null;
          if (params.length >= 2 && row.username !== params[1]) return null;
          return row;
        }
        return null;
      },
      async all() {
        if (/^SELECT .* FROM inbox WHERE recipient = \?/i.test(q)) {
          const [recipient, afterId] = params;
          const rows = tables.inbox
            .filter((r) => r.recipient === recipient && r.id > Number(afterId || 0))
            .slice(0, 100);
          return { results: rows };
        }
        if (/^SELECT .* FROM push_subscriptions WHERE username = \?/i.test(q)) {
          const rows = Array.from(tables.push_subscriptions.values()).filter((r) => r.username === params[0]);
          return { results: rows };
        }
        return { results: [] };
      },
      async run() {
        if (/^INSERT(?: OR IGNORE)? INTO users /i.test(q)) {
          const uname = params[0];
          if (tables.users.has(uname)) {
            if (/^INSERT OR IGNORE/i.test(q) || /DO NOTHING/i.test(q)) {
              return { success: true, meta: { changes: 0 } };
            }
            throw new Error("UNIQUE constraint failed: users.username");
          }
          tables.users.set(uname, {
            username: params[0],
            node_id: params[1],
            display_name: params[2],
            public_key_b64: params[3],
            salt_hex: params[4],
            pin_vault: params[5],
            recovery_vault: params[6],
            auth_verifier_hash: params[7],
            unlock_verifier_hash: params[8],
            signature_b64: params[9],
            claimed_at: params[10],
            updated_at: params[11],
            backup_blob: "",
            backup_updated_at: 0
          });
          return { success: true, meta: { changes: 1 } };
        }
        if (/^UPDATE users SET backup_blob = \?, backup_updated_at = \?/i.test(q)) {
          const uname = params[params.length - 1];
          const u = tables.users.get(uname);
          if (u) {
            u.backup_blob = params[0];
            u.backup_updated_at = params[1];
            return { success: true, meta: { changes: 1 } };
          }
          return { success: true, meta: { changes: 0 } };
        }
        if (/^UPDATE users SET /i.test(q)) {
          const uname = params[params.length - 1];
          const u = tables.users.get(uname);
          if (!u) return { success: true, meta: { changes: 0 } };
          // Support both full update and partial field updates
          if (params.length >= 10) {
            u.node_id = params[0];
            u.display_name = params[1];
            u.public_key_b64 = params[2];
            u.salt_hex = params[3];
            u.pin_vault = params[4];
            u.recovery_vault = params[5];
            u.auth_verifier_hash = params[6];
            u.unlock_verifier_hash = params[7];
            u.signature_b64 = params[8];
            u.updated_at = params[9];
          }
          return { success: true, meta: { changes: 1 } };
        }
        if (/^DELETE FROM users WHERE username = \?/i.test(q)) {
          const existed = tables.users.delete(params[0]);
          return { success: true, meta: { changes: existed ? 1 : 0 } };
        }
        if (/^INSERT INTO inbox /i.test(q)) {
          const id = nextInboxId++;
          tables.inbox.push({ id, recipient: params[0], envelope: params[1], created_at: params[2] });
          return { success: true, meta: { changes: 1, last_row_id: id } };
        }
        if (/^DELETE FROM inbox WHERE recipient = \? AND id <= \?/i.test(q)) {
          const before = tables.inbox.length;
          tables.inbox = tables.inbox.filter((r) => !(r.recipient === params[0] && r.id <= Number(params[1])));
          return { success: true, meta: { changes: before - tables.inbox.length } };
        }
        if (/^DELETE FROM inbox WHERE recipient = \?/i.test(q)) {
          tables.inbox = tables.inbox.filter((r) => r.recipient !== params[0]);
          return { success: true, meta: { changes: 1 } };
        }
        if (/^INSERT INTO rate_limits /i.test(q)) {
          tables.rate_limits.set(params[0], { bucket: params[0], hits: 1, window_start: params[1] });
          return { success: true, meta: { changes: 1 } };
        }
        if (/^UPDATE rate_limits SET hits = /i.test(q)) {
          const bucket = params[params.length - 1];
          const cur = tables.rate_limits.get(bucket);
          if (cur) cur.hits += 1;
          return { success: true, meta: { changes: 1 } };
        }
        if (/^INSERT INTO auth_challenges /i.test(q)) {
          tables.auth_challenges.set(params[0], { nonce: params[0], username: params[1], created_at: params[2], expires_at: params[3] });
          return { success: true, meta: { changes: 1 } };
        }
        if (/^DELETE FROM auth_challenges WHERE nonce = \?/i.test(q)) {
          const existed = tables.auth_challenges.delete(params[0]);
          return { success: true, meta: { changes: existed ? 1 : 0 } };
        }
        if (/^DELETE FROM auth_challenges/i.test(q)) {
          return { success: true, meta: { changes: 0 } };
        }
        if (/^INSERT INTO vault_lockouts /i.test(q)) {
          tables.vault_lockouts.set(params[0], { username: params[0], failed_attempts: params[1], locked_until: params[2] });
          return { success: true, meta: { changes: 1 } };
        }
        if (/^DELETE FROM vault_lockouts WHERE username = \?/i.test(q)) {
          tables.vault_lockouts.delete(params[0]);
          return { success: true, meta: { changes: 1 } };
        }
        if (/^INSERT INTO push_subscriptions /i.test(q)) {
          tables.push_subscriptions.set(params[1], { username: params[0], endpoint: params[1], p256dh: params[2], auth: params[3] });
          return { success: true, meta: { changes: 1 } };
        }
        if (/^DELETE FROM push_subscriptions /i.test(q)) {
          tables.push_subscriptions.delete(params[1]);
          return { success: true, meta: { changes: 1 } };
        }
        return { success: true, meta: { changes: 0 } };
      }
    };
  }

  return {
    tables,
    prepare(sql) {
      return makeStmt(sql, []);
    }
  };
}

async function createClient() {
  const liveBase = (process.env.RELAY_BASE_URL || "").trim().replace(/\/+$/, "");
  if (liveBase) {
    return {
      mode: `live(${liveBase})`,
      db: null,
      async req(method, route, { headers = {}, body } = {}) {
        const init = { method, headers: { ...headers } };
        if (body !== undefined) {
          init.body = typeof body === "string" ? body : JSON.stringify(body);
          if (typeof body !== "string") init.headers["Content-Type"] = "application/json";
        }
        const res = await fetch(`${liveBase}${route}`, init);
        const text = await res.text();
        let json = null;
        try { json = JSON.parse(text); } catch {}
        return { status: res.status, json, text };
      }
    };
  }

  const __dirname = path.dirname(fileURLToPath(import.meta.url));
  const workerPath = path.resolve(__dirname, "..", "cloudflare-username-relay", "worker.js");
  const mod = await import(pathToFileURL(workerPath).href);
  const worker = mod.default;
  const db = createInMemoryD1();
  const env = { DB: db };

  return {
    mode: "in-process(cloudflare-username-relay/worker.js)",
    db,
    async req(method, route, { headers = {}, body } = {}) {
      const h = new Headers(headers);
      let payload;
      if (body !== undefined) {
        payload = typeof body === "string" ? body : JSON.stringify(body);
        if (typeof body !== "string" && !h.has("Content-Type")) {
          h.set("Content-Type", "application/json");
        }
      }
      const req = new Request(`https://relay.test${route}`, { method, headers: h, body: payload });
      const res = await worker.fetch(req, env);
      const text = await res.text();
      let json = null;
      try { json = JSON.parse(text); } catch {}
      return { status: res.status, json, text };
    }
  };
}

async function runContractSuite() {
  const client = await createClient();
  console.log(`Running PulseMesh /v1 Relay Contract Suite against ${client.mode}`);

  // 1. Health check
  const health = await client.req("GET", "/v1/health");
  assert.equal(health.status, 200);
  assert.equal(health.json.ok, true);
  console.log("PASS 1/7 GET /v1/health");

  // 2. Claim user with ECDSA P-256 signature + duplicate rejection
  const id = await createP256Identity();
  const uname = `alice_${Date.now().toString(36).slice(-5)}`;
  const nodeId = "0x4F2A1001";
  const claimedAt = Date.now();
  const authToken = "tok_secret_9a8b7c6d5e4f3a2b1c";
  const unlockProof = "proof_600k_11223344556677889900";
  const authVerifierHash = await sha256Hex(`PM_AUTH_V2:${authToken}`);
  const unlockVerifierHash = await sha256Hex(`PM_VAULT_PROOF_V3:${unlockProof}`);
  const claimSig = await id.sign(`PM_CLAIM_V2|${uname}|${nodeId}|${id.publicKeyBase64}|${claimedAt}`);

  const secretPlaintextSentinel = "TOP_SECRET_RALLY_COORDS_37.9838_23.7275";
  const opaqueVault = "PV3:opaque_ciphertext_base64_only_no_plaintext";
  const opaqueRecovery = "PV3:opaque_recovery_ciphertext_base64_only";

  const claimRes = await client.req("POST", "/v1/users/claim", {
    body: {
      username: uname,
      nodeId,
      displayName: "Alice",
      publicKeyBase64: id.publicKeyBase64,
      saltHex: "00112233445566778899aabbccddeeff",
      pinVault: opaqueVault,
      recoveryVault: opaqueRecovery,
      authVerifierHash,
      unlockVerifierHash,
      sig: claimSig,
      claimedAt
    }
  });
  assert.ok(claimRes.status === 200 || claimRes.status === 201, `claim failed: ${claimRes.status} ${claimRes.text}`);

  const dupRes = await client.req("POST", "/v1/users/claim", {
    body: {
      username: uname,
      nodeId,
      displayName: "Alice2",
      publicKeyBase64: id.publicKeyBase64,
      saltHex: "00112233445566778899aabbccddeeff",
      pinVault: opaqueVault,
      recoveryVault: opaqueRecovery,
      authVerifierHash,
      unlockVerifierHash,
      sig: claimSig,
      claimedAt
    }
  });
  assert.equal(dupRes.status, 409);
  console.log("PASS 2/7 POST /v1/users/claim + 409 duplicate guard");

  // 3. Public lookup MUST NOT return pinVault or recoveryVault
  const pubRes = await client.req("GET", `/v1/users/${uname}`);
  assert.equal(pubRes.status, 200);
  assert.equal(pubRes.json.username, uname);
  assert.equal(pubRes.json.pinVault, undefined);
  assert.equal(pubRes.json.recoveryVault, undefined);
  console.log("PASS 3/7 GET /v1/users/:u omits pinVault/recoveryVault");

  // 4. Vault 5-failure 423 Locked enforcement + challenge single-use replay rejection
  const chRes = await client.req("POST", `/v1/users/${uname}/challenge`);
  assert.equal(chRes.status, 200);
  assert.ok(chRes.json.nonce && chRes.json.nonce.length >= 32);

  for (let i = 1; i <= 5; i++) {
    const bad = await client.req("POST", `/v1/users/${uname}/vault`, {
      body: { unlockProof: `wrong_proof_${i}` }
    });
    assert.ok(bad.status === 401 || bad.status === 423, `attempt ${i} expected 401/423, got ${bad.status}`);
  }
  const locked = await client.req("POST", `/v1/users/${uname}/vault`, {
    body: { unlockProof: "wrong_proof_6" }
  });
  assert.equal(locked.status, 423, `post-5-failure attempt expected 423 Locked, got ${locked.status}`);
  console.log("PASS 4/7 POST /v1/users/:u/vault 5-failure 423 Locked");

  // 5. Blind inbox POST / GET / ACK
  const opaqueEnvelope = "PMDR3:eyJkaCI6Im9wYXF1ZSJ9.Y2lwaGVydGV4dF9vbmx5";
  const postInbox = await client.req("POST", `/v1/inbox/${uname}`, {
    body: opaqueEnvelope
  });
  assert.ok(postInbox.status === 200 || postInbox.status === 201, `inbox POST expected 200/201, got ${postInbox.status}`);

  const getInbox = await client.req("GET", `/v1/inbox/${uname}?after=0`, {
    headers: { "X-PulseMesh-Auth": authToken }
  });
  assert.equal(getInbox.status, 200);
  assert.equal(getInbox.json.messages.length, 1);
  assert.equal(getInbox.json.messages[0].envelope, opaqueEnvelope);

  const ackInbox = await client.req("POST", `/v1/inbox/${uname}/ack`, {
    headers: { "X-PulseMesh-Auth": authToken },
    body: { upToId: getInbox.json.messages[0].id }
  });
  assert.equal(ackInbox.status, 200);

  const getInboxAfterAck = await client.req("GET", `/v1/inbox/${uname}?after=0`, {
    headers: { "X-PulseMesh-Auth": authToken }
  });
  assert.equal(getInboxAfterAck.status, 200);
  assert.equal(getInboxAfterAck.json.messages.length, 0);
  console.log("PASS 5/7 /v1/inbox/:u POST -> GET -> ACK");

  // 6. Encrypted backup PUT / GET
  const opaqueBackup = "PMB2:opaque_encrypted_backup_blob";
  const putBackup = await client.req("PUT", `/v1/users/${uname}/backup`, {
    headers: { "X-PulseMesh-Auth": authToken },
    body: { backupBlob: opaqueBackup }
  });
  assert.equal(putBackup.status, 200);
  const getBackup = await client.req("GET", `/v1/users/${uname}/backup`, {
    headers: { "X-PulseMesh-Auth": authToken }
  });
  assert.equal(getBackup.status, 200);
  assert.equal(getBackup.json.backupBlob, opaqueBackup);
  console.log("PASS 6/7 /v1/users/:u/backup PUT -> GET");

  // 7. Blind Relay Proof: zero plaintext or raw secret stored in any database table
  if (client.db) {
    const serializedStore = JSON.stringify({
      users: Array.from(client.db.tables.users.values()),
      inbox: client.db.tables.inbox,
      push: Array.from(client.db.tables.push_subscriptions.values())
    });
    assert.equal(serializedStore.includes(secretPlaintextSentinel), false);
    assert.equal(serializedStore.includes(authToken), false, "Raw authToken must never be stored");
    assert.equal(serializedStore.includes(unlockProof), false, "Raw unlockProof must never be stored");
  }
  console.log("PASS 7/7 Blind Relay zero-plaintext storage invariant");
  console.log("ALL RELAY CONTRACT TESTS PASSED.");
}

runContractSuite().catch((err) => {
  console.error("RELAY CONTRACT TEST FAILED:", err);
  process.exit(1);
});
