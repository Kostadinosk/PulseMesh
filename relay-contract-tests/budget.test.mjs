// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import test from "node:test";
import { call, createD1, createEnv, makeAccount } from "./d1-sqlite.mjs";

// Bytes of waiting messages one network may store in 24 hours.
const BUDGET = 240_000_000;

async function setup(env = createEnv()) {
  await makeAccount(env, "bob");
  const post = (ip, body) => call(env, "POST", "/v1/inbox/bob", { ip, body });
  assert.equal((await post("9.9.9.9", "x".repeat(100))).status, 201);
  const spent = () => env.DB.raw.prepare("SELECT bucket, hits FROM rate_limits WHERE bucket LIKE 'bytes:%'").all();
  const leave = (room) => env.DB.raw.prepare("UPDATE rate_limits SET hits = ? WHERE bucket LIKE 'bytes:%'").run(BUDGET - room);
  const stored = () => env.DB.raw.prepare("SELECT COUNT(*) AS n FROM inbox").get().n;
  const received = () => env.DB.raw.prepare("SELECT hits FROM rate_limits WHERE bucket = 'recv_in:bob'").get().hits;
  return { env, post, spent, leave, stored, received };
}

test("one network stores at most 240 MB a day; refused posts store and count nothing", async () => {
  const { env, post, spent, leave, stored, received } = await setup();
  assert.deepEqual(spent().map((r) => r.hits), [100]);
  assert.match(spent()[0].bucket, /^bytes:[0-9a-f]{64}$/);
  assert.equal((await post("9.9.9.9", "é".repeat(10))).status, 201);
  assert.equal(spent()[0].hits, 120); // bytes, not characters

  leave(150);
  assert.equal((await post("9.9.9.9", "x".repeat(151))).status, 429);
  assert.equal(stored(), 2);
  assert.equal(received(), 2);
  assert.equal((await post("9.9.9.9", "x".repeat(150))).status, 201);
  assert.equal(spent()[0].hits, BUDGET);
  assert.equal((await post("9.9.9.9", "x")).status, 429);
  assert.equal((await post("8.8.8.8", "x")).status, 201);

  env.DB.raw.prepare("UPDATE rate_limits SET window_start = ? WHERE bucket LIKE 'bytes:%'").run(Date.now() - 24 * 60 * 60 * 1000 - 1000);
  assert.equal((await post("9.9.9.9", "x")).status, 201);
});

test("the budget holds for posts that arrive at once", async () => {
  const { post, spent, leave, stored } = await setup(createEnv({ DB: createD1({ delayMs: 1 }) }));
  leave(5000);
  const results = await Promise.all(Array.from({ length: 20 }, () => post("9.9.9.9", "x".repeat(1000))));
  assert.equal(results.filter((r) => r.status === 201).length, 5);
  assert.equal(results.filter((r) => r.status === 429).length, 15);
  assert.equal(stored(), 6);
  assert.equal(spent()[0].hits, BUDGET);
});

test("a post refused for the recipient's rate or a full inbox gives its bytes back", async () => {
  const { env, post, spent } = await setup();
  env.DB.raw.exec("UPDATE rate_limits SET hits = 300 WHERE bucket = 'recv_in:bob'");
  assert.equal((await post("9.9.9.9", "x".repeat(50))).status, 429);
  assert.equal(spent()[0].hits, 100);
});
