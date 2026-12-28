// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import test from "node:test";
import worker from "../cloudflare-username-relay/worker.js";
import { call, createEnv, createP256Identity, makeAccount } from "./d1-sqlite.mjs";

const IP = "203.0.113.50";
const rows = (env, table) => env.DB.raw.prepare(`SELECT * FROM ${table}`).all();
const auth = (account) => ({ "X-PulseMesh-Auth": account.token });

async function updateBody(account, fields = {}) {
  const { publicKeyBase64 } = account.keys;
  const sig = await account.keys.sign(`PM_CLAIM_V2|${account.username}|0x1A2B3C4D|${publicKeyBase64}|${account.claimedAt}`);
  return { nodeId: "0x1A2B3C4D", publicKeyBase64, sig, ...fields };
}

const LIMITS = {
  pinVault: 16384, recoveryVault: 16384, publicKeyBase64: 512, publicKeyB64: 512,
  sig: 512, signatureB64: 512, saltHex: 512, nodeId: 512, authVerifierHash: 512, unlockVerifierHash: 512,
};

test("claim and update refuse oversized fields with 413", async () => {
  const env = createEnv();
  const alice = await makeAccount(env, "alice");
  const keys = await createP256Identity();
  const claim = (fields) => call(env, "POST", "/v1/users/claim", { body: { username: "big", ...fields } });
  const update = async (fields) =>
    call(env, "PUT", "/v1/users/alice", { headers: auth(alice), body: await updateBody(alice, fields) });

  for (const [field, max] of Object.entries(LIMITS)) {
    const huge = "x".repeat(max + 1);
    assert.equal((await claim({ publicKeyBase64: keys.publicKeyBase64, [field]: huge })).status, 413, `claim ${field}`);
    assert.equal((await update({ [field]: huge })).status, 413, `update ${field}`);
  }
  const vault = "PV3:" + "x".repeat(1_500_000);
  assert.equal((await claim({ pinVault: vault })).status, 413);
  assert.equal((await update({ pinVault: vault })).status, 413);
  assert.equal(rows(env, "users").length, 1);

  // Exactly at the limit is still fine.
  const full = "PV3:" + "x".repeat(16384 - 4);
  await makeAccount(env, "edge", { pinVault: full, recoveryVault: full });
  assert.equal((await update({ pinVault: full })).status, 200);
});

test("a long display name is cut to 48, not refused: 2.4.9 does not limit the callsign", async () => {
  const env = createEnv();
  const name = "n".repeat(2000);
  const alice = await makeAccount(env, "alice", { displayName: name });
  const stored = () => env.DB.raw.prepare("SELECT display_name FROM users").get().display_name;
  assert.equal(stored(), "n".repeat(48));
  const body = await updateBody(alice, { displayName: "m".repeat(2000) });
  assert.equal((await call(env, "PUT", "/v1/users/alice", { headers: auth(alice), body })).status, 200);
  assert.equal(stored(), "m".repeat(48));
});

test("a claim or update larger than 64 KB as a whole is refused with 413", async () => {
  const env = createEnv();
  const alice = await makeAccount(env, "alice");
  const huge = "n".repeat(65536);
  assert.equal((await call(env, "POST", "/v1/users/claim", { body: { username: "big", displayName: huge } })).status, 413);
  // Bytes count, not characters, and fields nobody reads count too.
  assert.equal((await call(env, "POST", "/v1/users/claim", { body: { extra: "\u03a9".repeat(40000) } })).status, 413);
  const body = await updateBody(alice, { displayName: huge });
  assert.equal((await call(env, "PUT", "/v1/users/alice", { headers: auth(alice), body })).status, 413);
  assert.equal((await call(env, "POST", "/v1/users/claim", { body: "not json" })).status, 400);
  assert.equal(rows(env, "users")[0].display_name, "alice");
});

test("an account can update 30 times an hour; strangers cannot use up that budget", async () => {
  const env = createEnv();
  const alice = await makeAccount(env, "alice");
  const body = await updateBody(alice);
  const put = (headers) => call(env, "PUT", "/v1/users/alice", { headers, body });
  for (let i = 0; i < 40; i++) assert.ok([403, 429].includes((await put({})).status));
  for (let i = 0; i < 30; i++) assert.equal((await put(auth(alice))).status, 200, `update ${i + 1}`);
  assert.equal((await put(auth(alice))).status, 429);
});

test("an account can ack 120 times a minute; strangers cannot use up that budget", async () => {
  const env = createEnv();
  const alice = await makeAccount(env, "alice");
  const ack = (headers) => call(env, "POST", "/v1/inbox/alice/ack", { headers, body: { upToId: 1 } });
  for (let i = 0; i < 130; i++) assert.ok([401, 429].includes((await ack({})).status));
  for (let i = 0; i < 120; i++) assert.equal((await ack(auth(alice))).status, 200, `ack ${i + 1}`);
  assert.equal((await ack(auth(alice))).status, 429);
});

/** Uses every endpoint that writes a row for this account. */
async function useEverything(env, account) {
  const u = account.username;
  const headers = auth(account);
  const ok = async (method, route, options = {}) => {
    const res = await call(env, method, route, { ip: IP, ...options });
    assert.ok(res.status < 300 || options.expect === res.status, `${method} ${route}: ${res.status} ${res.text}`);
  };
  await ok("POST", `/v1/users/${u}/challenge`);
  await ok("POST", `/v1/users/${u}/vault`, { body: { unlockProof: "wrong" }, expect: 401 });
  await ok("GET", `/v1/users/${u}`);
  await ok("PUT", `/v1/users/${u}`, { headers, body: await updateBody(account) });
  await ok("POST", `/v1/inbox/${u}`, { body: "PMU2:opaque" });
  await ok("GET", `/v1/inbox/${u}?after=0`, { headers });
  await ok("POST", `/v1/inbox/${u}/ack`, { headers, body: { upToId: 0 } });
  await ok("POST", `/v1/turn/credentials?username=${u}`, { headers });
  await ok("POST", `/v1/push/subscribe?username=${u}`, {
    headers, body: { endpoint: `https://fcm.googleapis.com/${account.claimedAt}-${account.token}`, keys: { p256dh: "k", auth: "a" } },
  });
}

test("no rate limit or lockout row holds an IP address", async () => {
  const env = createEnv();
  const alice = await makeAccount(env, "alice", { ip: IP });
  await useEverything(env, alice);
  await call(env, "POST", "/v1/inbox/nobody", { ip: IP, body: "x" });
  const stored = JSON.stringify([rows(env, "rate_limits"), rows(env, "vault_lockouts"), rows(env, "inbox")]);
  assert.equal(stored.includes(IP), false, stored);
});

test("deleting an account removes every row that names it, and nobody else's", async () => {
  const env = createEnv();
  const gone = await makeAccount(env, "al_ice");
  const kept = await makeAccount(env, "alxice"); // "_" must not work as a wildcard
  await useEverything(env, gone);
  await useEverything(env, kept);
  const tables = env.DB.raw.prepare("SELECT name FROM sqlite_master WHERE type = 'table'").all().map((t) => t.name);
  const naming = (name) => tables.flatMap((t) => rows(env, t)
    .filter((r) => Object.values(r).some((v) => String(v).includes(name))).map(() => t)).sort();
  const before = naming("alxice");

  assert.equal((await call(env, "DELETE", "/v1/users/al_ice", { headers: auth(gone) })).status, 200);
  assert.deepEqual(naming("al_ice"), []);
  assert.deepEqual(naming("alxice"), before);
});

test("the daily cleanup removes old rows and keeps fresh ones", async () => {
  const env = createEnv();
  const now = Date.now();
  const day = 24 * 60 * 60 * 1000;
  const insert = (sql, ...values) => env.DB.raw.prepare(sql).run(...values);
  const rate = (bucket, at) => insert("INSERT INTO rate_limits VALUES (?, 1, ?)", bucket, at);
  rate("old", now - day - 1000);
  rate("fresh", now - day + 60_000);
  const challenge = (nonce, expires) => insert("INSERT INTO auth_challenges VALUES (?, 'a', ?, ?)", nonce, now, expires);
  challenge("expired", now - 1000);
  challenge("fresh", now + 60_000);
  const lockout = (key, until) => insert("INSERT INTO vault_lockouts VALUES (?, 4, ?)", key, until);
  // Keys with "|" are one network's count on a PV3 account.
  lockout("finished|tag", now - 1000);
  lockout("counting|tag", 0);
  lockout("running|tag", now + 60_000);
  // Keys without it are an old short-PIN account: its backoff must not start again every day.
  lockout("oldpin_counting", 0);
  lockout("oldpin_running", now + 60_000);
  lockout("oldpin_ended", now - 30 * day + 60_000);
  lockout("oldpin_long_ended", now - 30 * day - 1000);
  await makeAccount(env, "owner");
  const message = (envelope, at) => insert("INSERT INTO inbox (recipient, envelope, created_at) VALUES ('owner', ?, ?)", envelope, at);
  message("old", now - 30 * day - 1000);
  message("fresh", now - 30 * day + 60_000);

  env.DB.raw.exec("DELETE FROM rate_limits WHERE bucket NOT IN ('old', 'fresh')"); // the claim's own
  await worker.scheduled({}, env);

  assert.deepEqual(rows(env, "rate_limits").map((r) => r.bucket), ["fresh"]);
  assert.deepEqual(rows(env, "auth_challenges").map((r) => r.nonce), ["fresh"]);
  assert.deepEqual(rows(env, "vault_lockouts").map((r) => r.username).sort(), ["oldpin_counting", "oldpin_ended", "oldpin_running", "running|tag"]);
  assert.deepEqual(rows(env, "inbox").map((r) => r.envelope), ["fresh"]);
});

test("the daily cleanup removes push rows of accounts that no longer exist", async () => {
  const env = createEnv();
  await makeAccount(env, "alice");
  for (const [user, n] of [["alice", 1], ["alice", 2], ["gone", 3]]) {
    env.DB.raw.prepare("INSERT INTO push_subscriptions (username, endpoint, p256dh, auth, created_at, updated_at) VALUES (?, ?, 'k', 'a', 0, 0)")
      .run(user, `https://fcm.googleapis.com/${n}`);
  }
  await worker.scheduled({}, env);
  assert.deepEqual(rows(env, "push_subscriptions").map((r) => r.endpoint), ["https://fcm.googleapis.com/1", "https://fcm.googleapis.com/2"]);
});
