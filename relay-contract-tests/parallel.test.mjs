// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only
//
// Requests that arrive at the same time, on a database where every statement takes a moment.

import assert from "node:assert/strict";
import test from "node:test";
import { call, createD1, createEnv, makeAccount } from "./d1-sqlite.mjs";

const slowEnv = () => createEnv({ DB: createD1({ delayMs: 1 }) });
const many = (n, request) => Promise.all(Array.from({ length: n }, (_, i) => request(i)));
const tally = (results) => results.reduce((t, r) => ({ ...t, [r.status]: (t[r.status] || 0) + 1 }), {});
const count = (env, table, where = "1") => env.DB.raw.prepare(`SELECT COUNT(*) AS n FROM ${table} WHERE ${where}`).get().n;
const guess = (env, ip, unlockProof) => call(env, "POST", "/v1/users/alice/vault", { ip, body: { unlockProof } });

test("an old short-PIN account tests 5 guesses, however many arrive at once from however many networks", async () => {
  const env = slowEnv();
  const alice = await makeAccount(env, "alice", { pinVault: "PV2:opaque" });
  const results = await many(200, (i) => guess(env, `9.9.${i >> 8}.${i & 255}`, i === 199 ? alice.unlockProof : `wrong${i}`));
  assert.deepEqual(tally(results), { 401: 5, 423: 195 });
});

test("one network tests 5 guesses on a PV3 account, all at once", async () => {
  const env = slowEnv();
  const alice = await makeAccount(env, "alice");
  const results = await many(100, (i) => guess(env, "9.9.9.9", i === 99 ? alice.unlockProof : `wrong${i}`));
  assert.equal(tally(results)[401], 5);
  assert.equal(results[99].status === 200, false);
});

test("a right proof starts the count again; after a lock ends each wrong try doubles it", async () => {
  const env = createEnv();
  const alice = await makeAccount(env, "alice", { pinVault: "PV2:opaque" });
  const wrong = async () => (await guess(env, "9.9.9.9", "wrong")).status;
  for (let i = 0; i < 4; i++) assert.equal(await wrong(), 401);
  assert.equal((await guess(env, "9.9.9.9", alice.unlockProof)).status, 200);
  for (let i = 0; i < 5; i++) assert.equal(await wrong(), 401);
  const lockedFor = () => env.DB.raw.prepare("SELECT locked_until AS at FROM vault_lockouts").get().at - Date.now();
  assert.ok(lockedFor() > 14 * 60_000 && lockedFor() <= 15 * 60_000);
  env.DB.raw.exec("UPDATE vault_lockouts SET locked_until = 1");
  assert.equal(await wrong(), 401);
  assert.ok(lockedFor() > 29 * 60_000 && lockedFor() <= 30 * 60_000);
  assert.equal(await wrong(), 423);
});

test("a rate limit holds for requests that arrive at once", async () => {
  const env = slowEnv();
  await makeAccount(env, "alice");
  assert.deepEqual(tally(await many(100, () => call(env, "POST", "/v1/users/alice/challenge", { ip: "9.9.9.9" }))),
    { 200: 60, 429: 40 });
});

test("the inbox limits hold for posts that arrive at once", async () => {
  const env = slowEnv();
  await makeAccount(env, "bob");
  const post = (ip) => call(env, "POST", "/v1/inbox/bob", { ip, body: "x" });
  const nextMinute = () => env.DB.raw.exec("DELETE FROM rate_limits");
  assert.equal((await post("9.9.9.9")).status, 201);
  const tag = env.DB.raw.prepare("SELECT sender_tag AS t FROM inbox").get().t;
  const fill = (n, senderTag) => {
    const insert = env.DB.raw.prepare("INSERT INTO inbox (recipient, envelope, created_at, sender_tag) VALUES ('bob','x',?,?)");
    for (let i = 0; i < n; i++) insert.run(Date.now(), senderTag);
  };
  fill(389, tag); // 390 waiting from this network
  assert.deepEqual(tally(await many(50, () => post("9.9.9.9"))), { 201: 10, 429: 40 });
  fill(1595, "others"); // 1,995 in total
  nextMinute();
  assert.deepEqual(tally(await many(50, (i) => post(`10.0.0.${i}`))), { 201: 5, 507: 45 });
  assert.equal(count(env, "inbox"), 2000);
});

test("a challenge works once, even when used 10 times at once", async () => {
  const env = slowEnv();
  const alice = await makeAccount(env, "alice");
  const { nonce } = (await call(env, "POST", "/v1/users/alice/challenge")).json;
  const headers = { "X-PM-Nonce": nonce, "X-PM-Signature": await alice.keys.sign(`PM_AUTH_CHALLENGE|alice|${nonce}`) };
  assert.deepEqual(tally(await many(10, () => call(env, "GET", "/v1/inbox/alice", { headers }))), { 200: 1, 401: 9 });
});

test("nothing that is in flight while an account is deleted survives it", async () => {
  for (let round = 0; round < 5; round++) {
    const env = slowEnv();
    const alice = await makeAccount(env, "alice");
    const headers = { "X-PulseMesh-Auth": alice.token };
    const later = async (ms, request) => {
      await new Promise((resolve) => setTimeout(resolve, ms));
      return request();
    };
    await many(61, (i) => {
      if (i === 60) return later(round * 3, () => call(env, "DELETE", "/v1/users/alice", { headers }));
      const ip = `1.1.1.${i}`;
      if (i % 4 === 0) return call(env, "POST", "/v1/inbox/alice", { ip, body: "late" });
      if (i % 4 === 1) return call(env, "POST", "/v1/users/alice/challenge", { ip });
      if (i % 4 === 2) return guess(env, ip, "wrong");
      return call(env, "POST", "/v1/push/subscribe?username=alice", {
        ip, headers, body: { endpoint: `https://fcm.googleapis.com/${i}`, keys: { p256dh: "k", auth: "a" } },
      });
    });
    for (const table of ["users", "inbox", "auth_challenges", "vault_lockouts", "push_subscriptions"]) {
      assert.equal(count(env, table), 0, `round ${round}: ${table}`);
    }
  }
});

test("push subscriptions added at once still leave 5", async () => {
  const env = slowEnv();
  const alice = await makeAccount(env, "alice");
  await many(12, (i) => call(env, "POST", "/v1/push/subscribe?username=alice", {
    headers: { "X-PulseMesh-Auth": alice.token },
    body: { endpoint: `https://fcm.googleapis.com/${i}`, keys: { p256dh: "k", auth: "a" } },
  }));
  assert.equal(count(env, "push_subscriptions"), 5);
});
