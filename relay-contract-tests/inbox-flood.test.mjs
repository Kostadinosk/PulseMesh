// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { call, createEnv, makeAccount } from "./d1-sqlite.mjs";

async function setup(overrides) {
  const env = createEnv(overrides);
  const bob = await makeAccount(env, "bob");
  const post = (ip, envelope = "PMU2:opaque", to = "bob") => call(env, "POST", `/v1/inbox/${to}`, { ip, body: envelope });
  const waiting = () => env.DB.raw.prepare("SELECT * FROM inbox WHERE recipient = 'bob' ORDER BY id").all();
  const first = async () =>
    (await call(env, "GET", "/v1/inbox/bob?after=0", { headers: { "X-PulseMesh-Auth": bob.token } })).json.messages[0];
  // Stands in for a minute passing.
  const nextMinute = () => env.DB.raw.exec("DELETE FROM rate_limits");
  return { env, bob, post, waiting, first, nextMinute };
}

test("one network cannot push out a waiting message or queue more than 100", async () => {
  const { post, waiting, first, nextMinute } = await setup();
  assert.equal((await post("198.51.100.1", "PMU2:real")).status, 201);
  for (let i = 0; i < 600; i++) {
    if (i % 100 === 0) nextMinute();
    const { status } = await post("203.0.113.9", "PMU2:junk");
    assert.ok(status === 201 || status === 429, `post ${i}: ${status}`);
  }
  assert.equal(waiting().filter((r) => r.envelope === "PMU2:junk").length, 100);
  assert.equal((await first()).envelope, "PMU2:real");
});

test("a full inbox refuses new messages with 507 and keeps the old ones", async () => {
  const { post, waiting, first, nextMinute } = await setup();
  assert.equal((await post("198.51.100.1", "PMU2:real")).status, 201);
  for (let network = 1; network <= 6; network++) {
    nextMinute();
    for (let i = 0; i < 100 && waiting().length < 500; i++) {
      assert.equal((await post(`203.0.113.${network}`, "PMU2:junk")).status, 201);
    }
  }
  const full = await post("203.0.113.200");
  assert.equal(full.status, 507);
  assert.deepEqual(full.json, { error: "Inbox full" });
  assert.equal(waiting().length, 500);
  assert.equal((await first()).envelope, "PMU2:real");
});

test("IPv6 addresses in one /64 share one limit", async () => {
  const { post } = await setup();
  for (let i = 0; i < 100; i++) assert.equal((await post("2001:db8:1:2::1")).status, 201);
  assert.equal((await post("2001:db8:1:2::2")).status, 429);
  assert.equal((await post("2001:0DB8:0001:0002:ffff:ffff:ffff:ffff")).status, 429);
  assert.equal((await post("2001:db8:1:3::1")).status, 201);
});

test("20 senders behind one IPv4 address can each send 4 messages", async () => {
  const { post } = await setup();
  for (let i = 0; i < 80; i++) assert.equal((await post("198.51.100.77")).status, 201);
});

test("posts to names that do not exist do not use up the limit for real messages", async () => {
  const { env, post } = await setup();
  // What 2.4.9 sends every few seconds.
  for (let i = 0; i < 300; i++) {
    const { status } = await post("198.51.100.5", "x", "ch_pm3_0123456789abcdef01234567");
    assert.ok(status === 400 || status === 404, `post ${i}: ${status}`);
  }
  assert.equal((await post("198.51.100.5", "x", "nobody")).status, 429);
  assert.equal((await post("198.51.100.5", "x", "!!")).status, 429);
  assert.equal((await post("198.51.100.5")).status, 201);
  assert.ok(env.DB.raw.prepare("SELECT 1 FROM rate_limits WHERE bucket LIKE 'send_miss:%'").get());
});

test("the stored sender tag names neither the address nor the same sender across inboxes", async () => {
  const { env, post } = await setup();
  await makeAccount(env, "carol");
  assert.equal((await post("198.51.100.23")).status, 201);
  assert.equal((await post("198.51.100.23", "x", "carol")).status, 201);
  const rows = env.DB.raw.prepare("SELECT * FROM inbox").all();
  assert.match(rows[0].sender_tag, /^[0-9a-f]{64}$/);
  assert.notEqual(rows[0].sender_tag, rows[1].sender_tag);
  assert.equal(JSON.stringify(rows).includes("198.51.100.23"), false);
  assert.equal((await call(env, "GET", "/v1/health")).json.ipHashSecretSet, true);
});

test("without IP_HASH_SECRET the relay works and keeps only a short tag", async () => {
  const { env, post, waiting } = await setup({ IP_HASH_SECRET: undefined });
  assert.equal((await post("198.51.100.23")).status, 201);
  assert.match(waiting()[0].sender_tag, /^[0-9a-f]{4}$/);
  const health = await call(env, "GET", "/v1/health");
  assert.equal(health.status, 200);
  assert.equal(health.json.ipHashSecretSet, false);
});

test("before the migration messages are still stored; the migration adds the column", async () => {
  const { env, post, waiting } = await setup();
  env.DB.raw.exec("ALTER TABLE inbox DROP COLUMN sender_tag");
  assert.equal((await post("198.51.100.1")).status, 201);
  assert.equal((await call(env, "GET", "/v1/health")).status, 503);

  env.DB.raw.exec(readFileSync(
    new URL("../cloudflare-username-relay/migrations/2026-12-inbox-sender-tag.sql", import.meta.url), "utf8"));
  assert.equal((await post("198.51.100.1")).status, 201);
  assert.deepEqual(waiting().map((r) => r.sender_tag.length), [0, 64]);
  assert.equal((await call(env, "GET", "/v1/health")).status, 200);
});
