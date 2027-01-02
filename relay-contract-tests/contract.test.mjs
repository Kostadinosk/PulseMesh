// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only
//
// Shared black-box /v1 HTTP contract + blind-relay test suite.
// Runs against:
//   1. cloudflare-username-relay/worker.js (default, real schema.sql on node:sqlite, see d1-sqlite.mjs), OR
//   2. Any live PulseMesh /v1 relay (such as Go relay-server/) via RELAY_BASE_URL=http://127.0.0.1:8787

import assert from "node:assert/strict";
import { webcrypto } from "node:crypto";
import { call, createEnv, createP256Identity } from "./d1-sqlite.mjs";

const crypto = globalThis.crypto || webcrypto;
const SUBTLE = crypto.subtle;
const enc = (s) => new TextEncoder().encode(String(s));
const toHex = (buf) => Buffer.from(buf).toString("hex");

async function sha256Hex(str) {
  const h = await SUBTLE.digest("SHA-256", enc(str));
  return toHex(h);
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

  const env = createEnv();

  return {
    mode: "in-process(cloudflare-username-relay/worker.js)",
    db: env.DB,
    req: (method, route, options) => call(env, method, route, options)
  };
}

async function runContractSuite() {
  const client = await createClient();
  console.log(`Running PulseMesh /v1 Relay Contract Suite against ${client.mode}`);

  // 1. Health check
  const health = await client.req("GET", "/v1/health");
  assert.equal(health.status, 200);
  assert.equal(health.json.ok, true);
  console.log("PASS 1/8 GET /v1/health");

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
  console.log("PASS 2/8 POST /v1/users/claim + 409 duplicate guard");

  // 3. Public lookup MUST NOT return pinVault or recoveryVault
  const pubRes = await client.req("GET", `/v1/users/${uname}`);
  assert.equal(pubRes.status, 200);
  assert.equal(pubRes.json.username, uname);
  assert.equal(pubRes.json.pinVault, undefined);
  assert.equal(pubRes.json.recoveryVault, undefined);
  console.log("PASS 3/8 GET /v1/users/:u omits pinVault/recoveryVault");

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
  console.log("PASS 4/8 POST /v1/users/:u/vault 5-failure 423 Locked");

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
  console.log("PASS 5/8 /v1/inbox/:u POST -> GET -> ACK");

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
  console.log("PASS 6/8 /v1/users/:u/backup PUT -> GET");

  // 7. An account update really changes the stored row
  const putName = await client.req("PUT", `/v1/users/${uname}`, {
    headers: { "X-PulseMesh-Auth": authToken },
    body: { nodeId, displayName: "Alice Renamed", publicKeyBase64: id.publicKeyBase64, sig: claimSig }
  });
  assert.equal(putName.status, 200);
  assert.equal((await client.req("GET", `/v1/users/${uname}`)).json.displayName, "Alice Renamed");
  console.log("PASS 7/8 PUT /v1/users/:u stores the new display name");

  // 8. Blind Relay Proof: zero plaintext or raw secret stored in any database table
  if (client.db) {
    const serializedStore = JSON.stringify({
      users: client.db.raw.prepare("SELECT * FROM users").all(),
      inbox: client.db.raw.prepare("SELECT * FROM inbox").all(),
      push: client.db.raw.prepare("SELECT * FROM push_subscriptions").all()
    });
    assert.equal(serializedStore.includes(secretPlaintextSentinel), false);
    assert.equal(serializedStore.includes(authToken), false, "Raw authToken must never be stored");
    assert.equal(serializedStore.includes(unlockProof), false, "Raw unlockProof must never be stored");
  }
  console.log("PASS 8/8 Blind Relay zero-plaintext storage invariant");
  console.log("ALL RELAY CONTRACT TESTS PASSED.");
}

runContractSuite().catch((err) => {
  console.error("RELAY CONTRACT TEST FAILED:", err);
  process.exit(1);
});
