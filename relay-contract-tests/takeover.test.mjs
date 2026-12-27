// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import test from "node:test";
import { call, createEnv, createP256Identity, makeAccount } from "./d1-sqlite.mjs";

const users = (env) => env.DB.raw.prepare("SELECT * FROM users").all();
const budget = (env) => env.DB.raw.prepare("SELECT hits FROM rate_limits WHERE bucket = 'update:alice'").get()?.hits ?? 0;

/** Tries to update the account with nothing but a public record of it. */
async function replay(env, record) {
  const signed = { nodeId: record.nodeId, publicKeyBase64: record.publicKeyBase64, sig: record.sig };
  const changed = {
    ...signed, displayName: "intruder", saltHex: "00", pinVault: "PV3:intruder", recoveryVault: "PV3:intruder",
    unlockVerifierHash: "intruder",
  };
  for (const body of [signed, changed]) {
    for (const headers of [{ "X-PM-Signature": record.sig }, {}]) {
      const res = await call(env, "PUT", "/v1/users/alice", { headers, body });
      assert.ok(res.status === 401 || res.status === 403, `replay: ${res.status} ${res.text}`);
    }
  }
}

test("no public record, current or older, authorizes an update", async () => {
  const env = createEnv();
  const alice = await makeAccount(env, "alice");
  const publicRecord = async () => (await call(env, "GET", "/v1/users/alice")).json;
  const update = async (nodeId, keys) => {
    const sig = await keys.sign(`PM_CLAIM_V2|alice|${nodeId}|${keys.publicKeyBase64}|${alice.claimedAt}`);
    const res = await call(env, "PUT", "/v1/users/alice", {
      headers: { "X-PulseMesh-Auth": alice.token },
      body: { nodeId, publicKeyBase64: keys.publicKeyBase64, sig },
    });
    assert.equal(res.status, 200);
  };

  const first = await publicRecord();
  const unchanged = users(env);
  await replay(env, first);
  assert.deepEqual(users(env), unchanged);
  assert.equal(budget(env), 0);

  await update("0x2222", alice.keys); // same key, new node ID
  const second = await publicRecord();
  await update("0x3333", await createP256Identity()); // new key
  const latest = users(env);
  for (const record of [first, second, await publicRecord()]) await replay(env, record);
  assert.deepEqual(users(env), latest);
  assert.equal(budget(env), 2);
});
