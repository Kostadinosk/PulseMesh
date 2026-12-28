// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import test from "node:test";
import worker, { PulseMeshRealtimeHub } from "../cloudflare-username-relay/worker.js";
import { isAllowedPushEndpoint, sendWakeup, vapidHeaders } from "../cloudflare-username-relay/webpush.js";
import { call, createEnv, makeAccount } from "./d1-sqlite.mjs";

const pair = await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, ["sign", "verify"]);
const KEYS = {
  VAPID_PUBLIC_KEY: Buffer.from(await crypto.subtle.exportKey("raw", pair.publicKey)).toString("base64url"),
  VAPID_PRIVATE_KEY: (await crypto.subtle.exportKey("jwk", pair.privateKey)).d,
};
const ENDPOINT = "https://fcm.googleapis.com/fcm/send/device-1";

const rows = (env, table) => env.DB.raw.prepare(`SELECT * FROM ${table}`).all();
const endpoints = (env) => rows(env, "push_subscriptions").map((r) => r.endpoint).sort();

function addSubscription(env, username, endpoint = ENDPOINT) {
  env.DB.raw.prepare("INSERT INTO push_subscriptions (username, endpoint, p256dh, auth, created_at, updated_at) VALUES (?, ?, 'k', 'a', 0, 0)")
    .run(username, endpoint);
}

function pushServer(status = () => 201) {
  const calls = [];
  const fetchImpl = async (url, init) => (calls.push({ url, init }), new Response(null, { status: status(url) }));
  return { calls, fetchImpl };
}

/** Stands in for the push services while `work` runs. */
async function withPushServer(server, work) {
  const real = globalThis.fetch;
  globalThis.fetch = server.fetchImpl;
  try {
    return await work();
  } finally {
    globalThis.fetch = real;
  }
}

async function setup({ delivered = 0, ...overrides } = {}) {
  const env = createEnv({
    ...KEYS,
    REALTIME_HUB: {
      idFromName: (name) => name,
      get: () => ({ fetch: async () => Response.json({ ok: true, delivered }) }),
    },
    ...overrides,
  });
  const alice = await makeAccount(env, "alice");
  return { env, alice };
}

const post = (env, body = "secret envelope") => call(env, "POST", "/v1/inbox/alice", { body });

test("only the push services of browser vendors are accepted", () => {
  for (const url of [
    ENDPOINT,
    "https://updates.push.services.mozilla.com/wpush/v2/x",
    "https://web.push.apple.com/x",
    "https://wns2-par02p.notify.windows.com/w/?token=x",
    "https://fcm.googleapis.com:443/fcm/send/x",
  ]) assert.equal(isAllowedPushEndpoint(url), true, url);
  for (const url of [
    "https://push.apple.com.evil.example/",
    "http://127.0.0.1/",
    "https://127.0.0.1/",
    "https://[::1]/",
    "http://fcm.googleapis.com/x",
    "https://evilfcm.googleapis.com/x",
    "https://push.apple.com/x",
    "https://evilpush.apple.com/x",
    "https://fcm.googleapis.com.evil.example/x",
    "https://evil.example/https://fcm.googleapis.com/",
    "https://evil.example\\@fcm.googleapis.com/",
    "https://user@fcm.googleapis.com/x",
    "https://fcm.googleapis.com:8443/x",
    "https://fcm.googleapis.com./x",
    "not a url",
    "",
  ]) assert.equal(isAllowedPushEndpoint(url), false, url);
});

test("the subscribe route refuses any other host", async () => {
  const { env, alice } = await setup();
  const subscribe = (endpoint) => call(env, "POST", "/v1/push/subscribe?username=alice", {
    headers: { "X-PulseMesh-Auth": alice.token }, body: { endpoint, keys: { p256dh: "k", auth: "a" } },
  });
  assert.equal((await subscribe("https://10.0.0.1/admin")).status, 400);
  assert.equal((await subscribe(ENDPOINT)).status, 200);
  assert.deepEqual(endpoints(env), [ENDPOINT]);
});

test("the VAPID token verifies with the public key and names the endpoint origin for at most 12 hours", async () => {
  const now = Date.now();
  const headers = await vapidHeaders(ENDPOINT, KEYS, now);
  const [, token, k] = headers.get("Authorization").match(/^vapid t=([^,]+), k=(.+)$/);
  assert.equal(k, KEYS.VAPID_PUBLIC_KEY);
  assert.ok(Number(headers.get("TTL")) > 0);
  const [head, claims, sig] = token.split(".");
  const json = (part) => JSON.parse(Buffer.from(part, "base64url").toString());
  assert.equal(json(head).alg, "ES256");
  assert.ok(await crypto.subtle.verify({ name: "ECDSA", hash: "SHA-256" }, pair.publicKey,
    Buffer.from(sig, "base64url"), new TextEncoder().encode(`${head}.${claims}`)));
  assert.equal(json(claims).aud, "https://fcm.googleapis.com");
  assert.ok(json(claims).exp > now / 1000 && json(claims).exp <= now / 1000 + 12 * 3600);
  assert.match(json(claims).sub, /^(https:|mailto:)/);
});

test("the wakeup carries no body, no name and no message, and follows no redirect", async () => {
  const { env } = await setup();
  addSubscription(env, "alice");
  const server = pushServer();
  await withPushServer(server, async () => assert.equal((await post(env)).status, 201));
  assert.equal(server.calls.length, 1);
  const { url, init } = server.calls[0];
  assert.equal(url, ENDPOINT);
  assert.equal(init.method, "POST");
  assert.equal(init.body, undefined);
  assert.equal(init.redirect, "manual");
  assert.ok(init.signal);
  assert.deepEqual([...init.headers.keys()].sort(), ["authorization", "ttl", "urgency"]);
});

test("404 and 410 remove the subscription, other answers and failures keep it", async () => {
  const { env } = await setup();
  const at = (name) => `https://fcm.googleapis.com/${name}`;
  for (const name of ["404", "410", "500", "201", "down"]) addSubscription(env, "alice", at(name));
  const server = pushServer((url) => {
    if (url.endsWith("down")) throw new TypeError("unreachable");
    return Number(url.split("/").pop());
  });
  await sendWakeup(env, "alice", server.fetchImpl);
  assert.equal(server.calls.length, 5);
  assert.deepEqual(endpoints(env), [at("201"), at("500"), at("down")]);
});

test("a stored endpoint on another host is never called", async () => {
  const { env } = await setup();
  addSubscription(env, "alice", "https://internal.example/x");
  const server = pushServer();
  await sendWakeup(env, "alice", server.fetchImpl);
  assert.equal(server.calls.length, 0);
  assert.deepEqual(endpoints(env), []);
});

test("no push when a connected app got the wakeup", async () => {
  const { env } = await setup({ delivered: 1 });
  addSubscription(env, "alice");
  const server = pushServer();
  await withPushServer(server, async () => assert.equal((await post(env)).status, 201));
  assert.equal(server.calls.length, 0);
});

test("at most one push per user in 60 seconds", async () => {
  const { env } = await setup();
  addSubscription(env, "alice");
  const server = pushServer();
  await Promise.all([1, 2, 3].map(() => sendWakeup(env, "alice", server.fetchImpl)));
  assert.equal(server.calls.length, 1);
  env.DB.raw.exec("UPDATE rate_limits SET window_start = window_start - 61000 WHERE bucket = 'push_wake:alice'");
  await sendWakeup(env, "alice", server.fetchImpl);
  assert.equal(server.calls.length, 2);
});

test("without the VAPID secrets nothing is sent, the message is stored and push reads as off", async () => {
  for (const missing of [{ VAPID_PRIVATE_KEY: "" }, { VAPID_PUBLIC_KEY: undefined, VAPID_PRIVATE_KEY: undefined }]) {
    const { env } = await setup(missing);
    addSubscription(env, "alice");
    const server = pushServer();
    await withPushServer(server, async () => assert.equal((await post(env)).status, 201));
    assert.equal(server.calls.length, 0);
    assert.equal((await call(env, "GET", "/v1/push/vapid-public-key")).json.enabled, false);
  }
});

test("a broken key does not fail the post", async () => {
  const { env } = await setup({ VAPID_PRIVATE_KEY: "nonsense" });
  addSubscription(env, "alice");
  await withPushServer(pushServer(), async () => assert.equal((await post(env)).status, 201));
});

test("a slow push server does not delay the answer", async () => {
  const { env } = await setup();
  addSubscription(env, "alice");
  let release;
  const gate = new Promise((resolve) => (release = resolve));
  const waiting = [];
  await withPushServer({ fetchImpl: async () => (await gate, new Response(null, { status: 201 })) }, async () => {
    const res = await worker.fetch(new Request("https://relay.test/v1/inbox/alice", { method: "POST", body: "x" }), env,
      { waitUntil: (p) => waiting.push(p) });
    assert.equal(res.status, 201);
    assert.equal(waiting.length, 1);
    release();
    await Promise.all(waiting);
  });
});

test("deleting the account removes the push throttle row", async () => {
  const { env, alice } = await setup();
  addSubscription(env, "alice");
  await sendWakeup(env, "alice", pushServer().fetchImpl);
  await call(env, "DELETE", "/v1/users/alice", { headers: { "X-PulseMesh-Auth": alice.token } });
  assert.deepEqual(rows(env, "rate_limits").filter((r) => r.bucket.startsWith("push_wake:")), []);
});

function socket({ seenAt, open = true } = {}) {
  let attachment = seenAt === undefined ? null : { seenAt };
  return {
    send: () => { if (!open) throw new Error("closed"); },
    serializeAttachment: (value) => (attachment = structuredClone(value)),
    deserializeAttachment: () => attachment,
  };
}

async function delivered(sockets) {
  const hub = new PulseMeshRealtimeHub({ getWebSockets: () => sockets, getTags: () => ["alice"] }, {});
  const res = await hub.fetch(new Request("https://realtime.internal/notify", { method: "POST", body: "{}" }));
  return (await res.json()).delivered;
}

test("only an open socket that pinged lately counts as delivered", async () => {
  const now = Date.now();
  // Android pings after 20 s without traffic, the web app every 25 s.
  assert.equal(await delivered([socket({ seenAt: now - 26_000 })]), 1);
  assert.equal(await delivered([socket({ seenAt: now - 46_000 }), socket(), socket({ seenAt: now, open: false })]), 0);
});

test("a PING keeps a socket counted, and one from a hidden page takes it out", async () => {
  const ws = socket({ seenAt: 0 });
  const hub = new PulseMeshRealtimeHub({ getWebSockets: () => [ws], getTags: () => ["alice"] }, {});
  await hub.webSocketMessage(ws, JSON.stringify({ type: "PING" }));
  assert.equal(await delivered([ws]), 1);
  await hub.webSocketMessage(ws, JSON.stringify({ type: "PING", away: true }));
  assert.equal(await delivered([ws]), 0);
});

test("a post marked wake=0 is stored without a push", async () => {
  const { env } = await setup();
  addSubscription(env, "alice");
  const server = pushServer();
  await withPushServer(server, async () => {
    assert.equal((await call(env, "POST", "/v1/inbox/alice?wake=0", { body: "a receipt" })).status, 201);
    assert.equal(server.calls.length, 0);
    await post(env);
  });
  assert.equal(server.calls.length, 1);
  assert.equal(rows(env, "inbox").length, 2);
});
