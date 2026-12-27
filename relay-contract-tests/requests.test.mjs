// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import test from "node:test";
import worker, { PulseMeshRealtimeHub } from "../cloudflare-username-relay/worker.js";
import { call, createEnv, makeAccount } from "./d1-sqlite.mjs";

const rows = (env, table) => env.DB.raw.prepare(`SELECT * FROM ${table}`).all();
const auth = (account) => ({ "X-PulseMesh-Auth": account.token });

test("odd requests are answered with 400 and CORS headers", async () => {
  const env = createEnv();
  const alice = await makeAccount(env, "alice");
  const bad = async (method, route, options) => {
    const res = await call(env, method, route, options);
    assert.equal(res.status, 400, `${method} ${route} ${JSON.stringify(options)}: ${res.status} ${res.text}`);
    assert.equal(res.headers.get("Access-Control-Allow-Origin"), "*");
  };
  for (const body of ["null", "[]", "7"]) {
    await bad("POST", "/v1/users/claim", { body });
    await bad("PUT", "/v1/users/alice", { body, headers: auth(alice) });
    await bad("PUT", "/v1/users/alice/backup", { body, headers: auth(alice) });
    await bad("POST", "/v1/inbox/alice/ack", { body, headers: auth(alice) });
    await bad("POST", "/v1/users/alice/vault", { body });
    await bad("POST", "/v1/turn/credentials?username=alice", { body });
    await bad("POST", "/v1/push/subscribe", { body });
  }
  for (const body of [{ unlockProof: 123 }, { legacyUnlockProof: ["x"] }, { authToken: {} }, { nonce: 1, sig: 2 }]) {
    await bad("POST", "/v1/users/alice/vault", { body });
  }
  for (const [method, route] of [
    ["GET", "/v1/users/%E0%A4"], ["PUT", "/v1/users/%"], ["DELETE", "/v1/users/%"], ["POST", "/v1/users/%/vault"],
    ["POST", "/v1/users/%/challenge"], ["POST", "/v1/inbox/%"], ["GET", "/v1/inbox/%"], ["DELETE", "/v1/inbox/%"],
    ["POST", "/v1/inbox/%/ack"], ["GET", "/v1/users/%/backup"],
  ]) await bad(method, route, method === "GET" || method === "DELETE" ? {} : { body: "{}" });
});

test("an update with an empty node ID is refused", async () => {
  const env = createEnv();
  const alice = await makeAccount(env, "alice");
  const { publicKeyBase64 } = alice.keys;
  const sig = await alice.keys.sign(`PM_CLAIM_V2|alice||${publicKeyBase64}|${alice.claimedAt}`);
  const res = await call(env, "PUT", "/v1/users/alice", { headers: auth(alice), body: { publicKeyBase64, sig } });
  assert.equal(res.status, 400);
  assert.equal(rows(env, "users")[0].node_id, "0x1A2B3C4D");
});

test("a network gets 30 failed tries on update, delete and ack; the token still works", async () => {
  const ip = "9.9.9.9";
  const routes = [
    ["PUT", "/v1/users/alice", 403], ["DELETE", "/v1/users/alice", 403],
    ["DELETE", "/v1/inbox/alice", 401], ["POST", "/v1/inbox/alice/ack", 401],
  ];
  for (const [method, route, denied] of routes) {
    const env = createEnv();
    const alice = await makeAccount(env, "alice");
    const attempt = (headers, from = ip) =>
      call(env, method, route, { ip: from, headers, body: { upToId: 0, nodeId: "n" } });
    for (let i = 0; i < 30; i++) assert.equal((await attempt({})).status, denied, `${method} ${route} ${i}`);
    assert.equal((await attempt({ "X-PM-Signature": "AAAA" })).status, 429, `${method} ${route}`);
    assert.equal((await attempt({}, "8.8.8.8")).status, denied);
    const owner = await attempt(auth(alice));
    assert.ok(owner.status !== 429 && owner.status !== denied, `${method} ${route}: owner got ${owner.status}`);
  }
});

test("a signature that passes does not use up the failure budget", async () => {
  const env = createEnv();
  const alice = await makeAccount(env, "alice");
  for (let i = 0; i < 40; i++) {
    const sig = await alice.keys.sign("ACK|alice|0");
    assert.equal((await call(env, "POST", "/v1/inbox/alice/ack", { body: { upToId: 0, sig } })).status, 200);
  }
});

test("bodies are capped before they are read as JSON; a full backup still fits", async () => {
  const env = createEnv();
  const alice = await makeAccount(env, "alice");
  const padding = "x".repeat(17_000);
  const send = (method, route, body) => call(env, method, route, { headers: auth(alice), body });
  for (const route of ["/v1/inbox/alice/ack", "/v1/users/alice/vault", "/v1/push/subscribe", "/v1/turn/credentials?username=alice"]) {
    assert.equal((await send("POST", route, { padding })).status, 413, route);
  }
  // Android's org.json writes "/" as "\/", so the body of a full backup is longer than the backup.
  const blob = "PMB1:" + "/".repeat(524288 - 5);
  assert.equal((await send("PUT", "/v1/users/alice/backup", `{"backupBlob":"${blob.replaceAll("/", "\\/")}"}`)).status, 200);
  assert.equal((await send("PUT", "/v1/users/alice/backup", { backupBlob: blob + "x" })).status, 400);
  assert.equal((await send("PUT", "/v1/users/alice/backup", "x".repeat(1_100_000))).status, 413);
});

test("TURN for a user that does not exist writes nothing", async () => {
  const env = createEnv();
  assert.equal((await call(env, "POST", "/v1/turn/credentials?username=nobody", { ip: "9.9.9.9" })).status, 401);
  assert.equal(rows(env, "rate_limits").length, 0);
});

test("deleting an account closes the sockets of its inbox room", async () => {
  const calls = [];
  const env = createEnv({
    REALTIME_HUB: {
      idFromName: (name) => name,
      get: (room) => ({ fetch: async (req) => (calls.push([room, new URL(req.url).pathname]), new Response("{}")) }),
    },
  });
  const alice = await makeAccount(env, "alice");
  assert.equal((await call(env, "DELETE", "/v1/users/alice", { headers: auth(alice) })).status, 200);
  assert.deepEqual(calls, [["inbox:alice", "/close"]]);

  const closed = [];
  const socket = (id) => ({ close: (code) => closed.push([id, code]) });
  const hub = new PulseMeshRealtimeHub({ getWebSockets: () => [socket(1), socket(2)] }, {});
  assert.equal((await hub.fetch(new Request("https://realtime.internal/close", { method: "POST" }))).status, 200);
  assert.deepEqual(closed, [[1, 1008], [2, 1008]]);
});

test("one failing purge does not stop the others, and is reported", async () => {
  const env = createEnv();
  env.DB.raw.exec("INSERT INTO inbox (recipient, envelope, created_at) VALUES ('gone', 'new', " + Date.now() + ")");
  env.DB.raw.exec("INSERT INTO push_subscriptions (username, endpoint, p256dh, auth, created_at, updated_at)" +
    " VALUES ('gone', 'e', 'k', 'a', 0, 0)");
  const prepare = env.DB.prepare;
  const failing = { bind: () => failing, run: async () => { throw new Error("D1 timeout"); } };
  env.DB.prepare = (sql) => (sql.startsWith("DELETE FROM rate_limits") ? failing : prepare(sql));
  await assert.rejects(worker.scheduled({}, env), /D1 timeout/);
  assert.equal(rows(env, "inbox").length, 0); // left behind by an account that no longer exists
  assert.equal(rows(env, "push_subscriptions").length, 0);
});
