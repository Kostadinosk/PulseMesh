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

test("one network cannot push out a waiting message or queue more than 400", async () => {
  const { post, waiting, first, nextMinute } = await setup();
  assert.equal((await post("198.51.100.1", "PMU2:real")).status, 201);
  for (let i = 0; i < 700; i++) {
    if (i % 100 === 0) nextMinute();
    const { status } = await post("203.0.113.9", "PMU2:junk");
    assert.ok(status === 201 || status === 429, `post ${i}: ${status}`);
  }
  assert.equal(waiting().filter((r) => r.envelope === "PMU2:junk").length, 400);
  assert.equal((await first()).envelope, "PMU2:real");
});

test("a full inbox refuses new messages with 507 and keeps the old ones", async () => {
  const { post, waiting, first, nextMinute } = await setup();
  assert.equal((await post("198.51.100.1", "PMU2:real")).status, 201);
  let count = 1;
  for (let network = 1; network <= 6; network++) {
    for (let i = 0; i < 400 && count < 2000; i++, count++) {
      if (i % 100 === 0) nextMinute();
      assert.equal((await post(`203.0.113.${network}`, "PMU2:junk")).status, 201);
    }
  }
  const full = await post("203.0.113.200");
  assert.equal(full.status, 507);
  assert.deepEqual(full.json, { error: "Inbox full" });
  assert.equal(waiting().length, 2000);
  assert.equal((await first()).envelope, "PMU2:real");
});

test("IPv6 addresses in one /64 share one limit", async () => {
  const { post, nextMinute } = await setup();
  for (let i = 0; i < 400; i++) {
    if (i % 100 === 0) nextMinute();
    assert.equal((await post("2001:db8:1:2::1")).status, 201);
  }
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
  assert.equal(health.json.ok, false);
  assert.equal(health.json.ipHashSecretSet, false);
});

test("before the migration messages are still stored; the migration adds the column", async () => {
  const { env, post, waiting } = await setup();
  env.DB.raw.exec("DROP INDEX idx_inbox_recipient_sender; ALTER TABLE inbox DROP COLUMN sender_tag");
  assert.equal((await post("198.51.100.1")).status, 201);
  assert.equal((await call(env, "GET", "/v1/health")).status, 503);

  env.DB.raw.exec(readFileSync(
    new URL("../cloudflare-username-relay/migrations/2026-12-inbox-sender-tag.sql", import.meta.url), "utf8"));
  assert.equal((await post("198.51.100.1")).status, 201);
  assert.deepEqual(waiting().map((r) => r.sender_tag.length), [0, 64]);
  assert.equal((await call(env, "GET", "/v1/health")).status, 200);
});

// 2.4.9 posts each message up to 4 times while the friend is offline.
async function writeAll(env, nextMinute, to, messages, sender) {
  for (let i = 0; i < messages * 4; i++) {
    if (i % 100 === 0) nextMinute();
    const res = await call(env, "POST", `/v1/inbox/${to}`, { ip: "198.51.100.60", body: `PMU2:${sender}-${i}` });
    assert.equal(res.status, 201, `${sender} post ${i}: ${res.text}`);
  }
}

test("a phone can queue 90 messages with 4 copies each; 3 people behind one address can all write", async () => {
  const { env, nextMinute } = await setup();
  await writeAll(env, nextMinute, "bob", 90, "one");
  for (const [friend, sender] of [["carol", "a"], ["dave", "b"], ["erin", "c"]]) {
    await makeAccount(env, friend);
    await writeAll(env, nextMinute, friend, 90, sender);
  }
  await makeAccount(env, "frank");
  for (const sender of ["a", "b", "c"]) await writeAll(env, nextMinute, "frank", 30, sender);
});

test("2,000 waiting messages all arrive in order, 100 a page, as 2.4.9 Android and web collect them", async () => {
  for (const client of ["android", "web"]) {
    const { env, bob, nextMinute } = await setup();
    const insert = env.DB.raw.prepare("INSERT INTO inbox (recipient, envelope, created_at) VALUES ('bob', ?, ?)");
    for (let i = 0; i < 2000; i++) insert.run(`PMU2:${i}`, Date.now());
    const headers = { "X-PulseMesh-Auth": bob.token };
    const got = [];
    let cursor = 0;
    for (;;) {
      nextMinute();
      const { messages } = (await call(env, "GET", `/v1/inbox/bob?after=${cursor}`, { headers })).json;
      if (!messages.length) break;
      assert.ok(messages.length <= 100);
      got.push(...messages.map((m) => m.envelope));
      cursor = Math.max(...messages.map((m) => m.id));
      const done = client === "android"
        ? await call(env, "POST", "/v1/inbox/bob/ack", { headers, body: { upToId: cursor, sig: "x" } })
        : await call(env, "DELETE", `/v1/inbox/bob?upToId=${cursor}`, { headers });
      assert.equal(done.status, 200);
    }
    assert.deepEqual(got, Array.from({ length: 2000 }, (_, i) => `PMU2:${i}`), client);
    assert.equal(env.DB.raw.prepare("SELECT COUNT(*) AS n FROM inbox").get().n, 0);
  }
});

test("posts that are not stored do not use the recipient's budget", async () => {
  const { env, post, nextMinute } = await setup();
  for (let i = 0; i < 400; i++) {
    if (i % 100 === 0) nextMinute();
    assert.equal((await post("9.9.9.1")).status, 201);
  }
  nextMinute();
  for (let i = 0; i < 100; i++) assert.equal((await post("9.9.9.1")).status, 429);
  for (let i = 0; i < 100; i++) assert.equal((await post("9.9.9.2", "x".repeat(65537))).status, 413);
  for (let i = 0; i < 100; i++) assert.equal((await post("9.9.9.3", "")).status, 400);
  assert.equal(env.DB.raw.prepare("SELECT hits FROM rate_limits WHERE bucket = 'recv_in:bob'").get(), undefined);
  assert.equal((await post("1.2.3.4", "PMU2:friend")).status, 201);
});

test("a room name is never cut into a username", async () => {
  const { env, post } = await setup();
  const topic = "ch_pm3_0123456789abcdef01234567";
  const short = topic.slice(0, 24);
  // An account made before claims of such names were refused keeps working.
  env.DB.raw.prepare("INSERT INTO users (username, node_id, display_name, public_key_b64, salt_hex, pin_vault," +
    " recovery_vault, auth_verifier_hash, signature_b64, claimed_at, updated_at) VALUES (?,'n','n','k','s','v','r','h','g',1,1)")
    .run(short);
  assert.equal((await post("9.9.9.9", "x", topic)).status, 400);
  assert.equal((await post("9.9.9.9", "x", short)).status, 201);
  assert.equal(env.DB.raw.prepare("SELECT COUNT(*) AS n FROM inbox").get().n, 1);
  assert.ok(env.DB.raw.prepare("SELECT 1 FROM rate_limits WHERE bucket LIKE 'send_miss:%'").get());
  await assert.rejects(makeAccount(env, "ch_pm3_abc"), /Invalid username/);
});
