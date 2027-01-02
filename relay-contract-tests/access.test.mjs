// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import test from "node:test";
import { call, createEnv, createP256Identity, makeAccount } from "./d1-sqlite.mjs";

test("a user can join only their own inbox room or a channel room", async () => {
  const env = createEnv();
  const accounts = {};
  for (const name of ["mallory", "alice", "victim"]) accounts[name] = await makeAccount(env, name);
  const ws = (name, room) =>
    call(env, "GET", `/v1/realtime/ws?username=${name}&room=${encodeURIComponent(room)}`, {
      headers: { "X-PulseMesh-Auth": accounts[name].token },
    });

  assert.equal((await ws("mallory", "inbox:victim")).status, 403);
  assert.equal((await ws("mallory", "inbox:vic!tim")).status, 403); // checked after cleaning the name
  assert.equal((await ws("mallory", "anything")).status, 403);
  assert.equal((await ws("mallory", "ch_")).status, 403);
  assert.equal((await ws("alice", "inbox:alice")).status, 200);
  assert.equal((await ws("alice", "ch_pm3_0123456789abcdef01234567")).status, 200);
});

test("an account update stores the node ID, so the public record still verifies", async () => {
  const env = createEnv();
  const alice = await makeAccount(env, "alice");
  const newKeys = await createP256Identity();
  const newNodeId = "0x99887766";
  const claim = `PM_CLAIM_V2|alice|${newNodeId}|${newKeys.publicKeyBase64}|${alice.claimedAt}`;
  const update = (extra) =>
    call(env, "PUT", "/v1/users/alice", {
      headers: { "X-PulseMesh-Auth": alice.token },
      body: { nodeId: newNodeId, publicKeyBase64: newKeys.publicKeyBase64, ...extra },
    });
  const salt = () => env.DB.raw.prepare("SELECT salt_hex FROM users WHERE username = 'alice'").get().salt_hex;
  const before = salt();

  // 2.4.9 sends no saltHex: the stored one stays.
  assert.equal((await update({ sig: await newKeys.sign(claim) })).status, 200);
  assert.equal(salt(), before);
  const record = (await call(env, "GET", "/v1/users/alice")).json;
  assert.equal(record.nodeId, newNodeId);
  const key = await crypto.subtle.importKey(
    "spki", Buffer.from(record.publicKeyBase64, "base64"), { name: "ECDSA", namedCurve: "P-256" }, false, ["verify"]);
  const signed = `PM_CLAIM_V2|alice|${record.nodeId}|${record.publicKeyBase64}|${record.claimedAt}`;
  assert.equal(await crypto.subtle.verify(
    { name: "ECDSA", hash: "SHA-256" }, key, Buffer.from(record.sig, "base64"), new TextEncoder().encode(signed)), true);

  assert.equal((await update({ sig: await newKeys.sign(claim), saltHex: "ffeeddccbbaa99887766554433221100" })).status, 200);
  assert.equal(salt(), "ffeeddccbbaa99887766554433221100");
});

// The web app sends raw r||s signatures. About 1 in 256 starts with 0x30, the first byte of a DER signature.
test("a raw signature that starts with 0x30 is accepted on claim and on update", async () => {
  const env = createEnv();
  const keys = await createP256Identity();
  const signStartingWith30 = async (message) => {
    let sig;
    do sig = await keys.sign(message);
    while (Buffer.from(sig, "base64")[0] !== 0x30);
    assert.equal(Buffer.from(sig, "base64").length, 64);
    return sig;
  };
  const claimedAt = Date.now();
  const claim = `PM_CLAIM_V2|webby|0x1A2B3C4D|${keys.publicKeyBase64}|${claimedAt}`;
  const body = {
    username: "webby", nodeId: "0x1A2B3C4D", publicKeyBase64: keys.publicKeyBase64, saltHex: "00",
    pinVault: "PV3:v", recoveryVault: "PV3:r", authVerifierHash: "h", claimedAt, sig: await signStartingWith30(claim),
  };
  assert.equal((await call(env, "POST", "/v1/users/claim", { body })).status, 201);

  const { nonce } = (await call(env, "POST", "/v1/users/webby/challenge")).json;
  const update = await call(env, "PUT", "/v1/users/webby", {
    headers: { "X-PM-Nonce": nonce, "X-PM-Signature": await signStartingWith30(`PM_AUTH_CHALLENGE|webby|${nonce}`) },
    body: { nodeId: "0x1A2B3C4D", publicKeyBase64: keys.publicKeyBase64, sig: await signStartingWith30(claim) },
  });
  assert.equal(update.status, 200);
});
