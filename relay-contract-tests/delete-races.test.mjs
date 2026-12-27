// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import test from "node:test";
import { call, createEnv, makeAccount } from "./d1-sqlite.mjs";

const rows = (env, table) => env.DB.raw.prepare(`SELECT * FROM ${table}`).all();
const auth = (account) => ({ "X-PulseMesh-Auth": account.token });
const later = () => new Promise((resolve) => setTimeout(resolve, 5));

function hubEnv() {
  const calls = [];
  const env = createEnv({
    REALTIME_HUB: {
      idFromName: (name) => name,
      get: (room) => ({ fetch: async (req) => (calls.push(`${room} ${new URL(req.url).pathname}`), new Response("{}")) }),
    },
  });
  return { env, calls };
}

test("a late second delete does not touch the account that has the name by then", async () => {
  const { env, calls } = hubEnv();
  const first = await makeAccount(env, "alice");
  const batch = env.DB.batch;
  let second;
  // Both deletes are authorized against the first account; the other one finishes, and the name is claimed again,
  // before this one writes.
  env.DB.batch = async (statements) => {
    env.DB.batch = batch;
    assert.equal((await call(env, "DELETE", "/v1/users/alice", { headers: auth(first) })).status, 200);
    await later();
    second = await makeAccount(env, "alice");
    await call(env, "POST", "/v1/inbox/alice", { body: "for the new owner" });
    await call(env, "POST", "/v1/users/alice/challenge");
    await call(env, "POST", "/v1/users/alice/vault", { body: { unlockProof: "wrong" } });
    await call(env, "POST", "/v1/push/subscribe?username=alice", {
      headers: auth(second), body: { endpoint: "https://push.test/1", keys: { p256dh: "k", auth: "a" } },
    });
    calls.length = 0;
    return batch(statements);
  };
  assert.equal((await call(env, "DELETE", "/v1/users/alice", { headers: auth(first) })).status, 200);
  for (const table of ["users", "inbox", "auth_challenges", "vault_lockouts", "push_subscriptions"]) {
    assert.equal(rows(env, table).length, 1, table);
  }
  assert.ok(rows(env, "rate_limits").some((r) => r.bucket === "recv_in:alice"));
  assert.equal(rows(env, "deleted_names")[0].claimed_at, first.claimedAt);
  assert.deepEqual(calls, []);
});
