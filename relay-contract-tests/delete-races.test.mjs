// Copyright (c) 2027 Konstantinos Kourtis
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
      headers: auth(second), body: { endpoint: "https://fcm.googleapis.com/1", keys: { p256dh: "k", auth: "a" } },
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

/** Runs `meanwhile` and then reports the message as not stored, as when parallel posts took the last places. */
function refuseInsert(env, meanwhile) {
  const prepare = env.DB.prepare;
  env.DB.prepare = (sql) => {
    if (!sql.startsWith("INSERT INTO inbox")) return prepare(sql);
    return { bind: () => ({ run: async () => (await meanwhile(), { success: true, meta: { changes: 0 } }) }) };
  };
}

test("a refused post whose inbox was emptied meanwhile gets 429, so that the sender keeps it", async () => {
  const env = createEnv();
  await makeAccount(env, "bob");
  refuseInsert(env, async () => {});
  assert.equal((await call(env, "POST", "/v1/inbox/bob", { body: "x" })).status, 429);
  assert.deepEqual(rows(env, "rate_limits").filter((r) => /^(recv_in|bytes):/.test(r.bucket)).map((r) => r.hits), [0, 0]);
});

test("404 only when the recipient is really gone, and the name is not left behind", async () => {
  const env = createEnv();
  const bob = await makeAccount(env, "bob");
  refuseInsert(env, async () => {
    assert.equal((await call(env, "DELETE", "/v1/users/bob", { headers: auth(bob) })).status, 200);
  });
  assert.equal((await call(env, "POST", "/v1/inbox/bob", { body: "x" })).status, 404);
  assert.deepEqual(rows(env, "rate_limits").filter((r) => r.bucket.includes("bob")), []);
});

test("a post that runs into a deletion leaves no row that names the account", async () => {
  const env = createEnv();
  const bob = await makeAccount(env, "bob");
  // The account is deleted after the post has looked the recipient up and before it counts.
  const prepare = env.DB.prepare;
  env.DB.prepare = (sql) => {
    if (!sql.startsWith("SELECT COUNT(*) AS total")) return prepare(sql);
    const real = prepare(sql);
    return {
      bind: (...args) => ({
        first: async () => {
          env.DB.prepare = prepare;
          await call(env, "DELETE", "/v1/users/bob", { headers: auth(bob) });
          return real.bind(...args).first();
        },
      }),
    };
  };
  assert.equal((await call(env, "POST", "/v1/inbox/bob", { body: "x" })).status, 404);
  assert.deepEqual(rows(env, "rate_limits").filter((r) => r.bucket.includes("bob")), []);
});
