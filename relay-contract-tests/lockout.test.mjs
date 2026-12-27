// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import test from "node:test";
import { call, createEnv, makeAccount } from "./d1-sqlite.mjs";

const A = "203.0.113.7";
const B = "198.51.100.8";

async function setup(fields, overrides) {
  const env = createEnv(overrides);
  const alice = await makeAccount(env, "alice", fields);
  const unlock = (ip, { headers, ...body } = {}) =>
    call(env, "POST", "/v1/users/alice/vault", { ip, headers, body });
  const right = { unlockProof: alice.unlockProof };
  const failFiveTimes = async (ip) => {
    for (let i = 0; i < 5; i++) assert.equal((await unlock(ip, { unlockProof: `wrong_${i}` })).status, 401);
  };
  return { env, alice, unlock, right, failFiveTimes };
}

test("a stranger's wrong guesses do not lock the owner out", async () => {
  const { unlock, right, failFiveTimes } = await setup();
  await failFiveTimes(A);
  assert.equal((await unlock(B, right)).status, 200);
});

test("the network that guessed wrong stays locked", async () => {
  const { unlock, right, failFiveTimes } = await setup();
  await failFiveTimes(A);
  assert.equal((await unlock(A, { unlockProof: "wrong_6" })).status, 423);
  assert.equal((await unlock(A, right)).status, 423);
});

test("a token or key signature still opens a locked account", async () => {
  const { env, alice, unlock, failFiveTimes } = await setup();
  await failFiveTimes(A);
  assert.equal((await unlock(A, { headers: { "X-PulseMesh-Auth": alice.token } })).status, 200);

  await failFiveTimes(A);
  for (const purpose of ["PM_AUTH_CHALLENGE", "PM_VAULT_CHALLENGE"]) {
    const { nonce } = (await call(env, "POST", "/v1/users/alice/challenge", { ip: A })).json;
    const sig = await alice.keys.sign(`${purpose}|alice|${nonce}`);
    assert.equal((await unlock(A, { nonce, sig })).status, 200, purpose);
    await failFiveTimes(A);
  }
});

test("an old short-PIN account keeps one lock for everybody", async () => {
  const { unlock, right, failFiveTimes } = await setup({ pinVault: "PV2:opaque_old_vault" });
  await failFiveTimes(A);
  assert.equal((await unlock(B, right)).status, 423);
});

test("the lockout table holds no IP address", async () => {
  for (const secret of ["test-ip-hash-secret", undefined]) {
    const { env, failFiveTimes } = await setup({}, { IP_HASH_SECRET: secret });
    await failFiveTimes(A);
    const rows = env.DB.raw.prepare("SELECT username FROM vault_lockouts").all();
    assert.equal(rows.length, 1);
    assert.match(rows[0].username, secret ? /^alice\|[0-9a-f]{64}$/ : /^alice\|[0-9a-f]{4}$/);
  }
});
