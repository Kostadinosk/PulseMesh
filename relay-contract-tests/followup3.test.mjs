// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { call, createD1, createEnv, createP256Identity, makeAccount } from "./d1-sqlite.mjs";

const relayFile = (name) => readFileSync(new URL(`../cloudflare-username-relay/${name}`, import.meta.url), "utf8");
const auth = (account) => ({ "X-PulseMesh-Auth": account.token });
const later = () => new Promise((resolve) => setTimeout(resolve, 5));

test("a backup is limited in bytes, not characters", async () => {
  const env = createEnv();
  const alice = await makeAccount(env, "alice");
  const put = (backupBlob) => call(env, "PUT", "/v1/users/alice/backup", { headers: auth(alice), body: { backupBlob } });
  assert.equal((await put("PMB1:" + "é".repeat(262_142))).status, 400); // 524,289 bytes
  assert.equal((await put("PMB1:" + "é".repeat(262_141) + "x")).status, 200); // 524,288 bytes
});

async function claimer(env, ip) {
  const keys = await createP256Identity();
  return async (username, changes = {}) => {
    // The older limit of 30 tries an hour is not what is tested here.
    env.DB.raw.exec("DELETE FROM rate_limits WHERE bucket LIKE 'claim:%'");
    const claimedAt = Date.now();
    const sig = await keys.sign(`PM_CLAIM_V2|${username}|n|${keys.publicKeyBase64}|${claimedAt}`);
    return call(env, "POST", "/v1/users/claim", {
      ip,
      body: {
        username, nodeId: "n", publicKeyBase64: keys.publicKeyBase64, sig, claimedAt,
        saltHex: "00", pinVault: "p", recoveryVault: "r", authVerifierHash: "h", ...changes,
      },
    });
  };
}
const counted = (env) => env.DB.raw.prepare("SELECT hits FROM rate_limits WHERE bucket LIKE 'new_accounts:%'").all().map((r) => r.hits);

test("a network gets 50 new accounts in 24 hours; refused claims do not count", async () => {
  const env = createEnv();
  const claim = await claimer(env, "9.9.9.9");
  assert.equal((await claim("user0")).status, 201);
  assert.equal((await claim("user0")).status, 409);
  assert.equal((await claim("other", { sig: "AAAA" })).status, 400);
  assert.equal((await claim("other", { pinVault: "x".repeat(16_385) })).status, 413);
  assert.deepEqual(counted(env), [1]);
  for (let i = 1; i < 50; i++) assert.equal((await claim(`user${i}`)).status, 201, `user${i}`);
  const full = await claim("user50");
  assert.equal(full.status, 429);
  assert.equal(env.DB.raw.prepare("SELECT COUNT(*) AS n FROM users").get().n, 50);
  assert.equal((await (await claimer(env, "8.8.8.8"))("user50")).status, 201);
  env.DB.raw.prepare("UPDATE rate_limits SET window_start = ? WHERE bucket LIKE 'new_accounts:%'").run(Date.now() - 24 * 60 * 60 * 1000 - 1000);
  assert.equal((await claim("user51")).status, 201);
});

test("the claim cap holds for claims that arrive at once", async () => {
  const env = createEnv({ DB: createD1({ delayMs: 1 }) });
  const claim = await claimer(env, "9.9.9.9");
  assert.equal((await claim("first")).status, 201);
  env.DB.raw.exec("UPDATE rate_limits SET hits = 45 WHERE bucket LIKE 'new_accounts:%'");
  const results = await Promise.all(Array.from({ length: 12 }, (_, i) => claim(`user${i}`)));
  assert.equal(results.filter((r) => r.status === 201).length, 5);
  assert.equal(results.filter((r) => r.status === 429).length, 7);
  assert.deepEqual(counted(env), [50]);
});

for (const [name, method, route, body] of [
  ["DELETE up to an id", "DELETE", "/v1/inbox/alice?upToId=999999", undefined],
  ["DELETE of everything", "DELETE", "/v1/inbox/alice", undefined],
  ["ack", "POST", "/v1/inbox/alice/ack", { upToId: 999999 }],
]) {
  test(`a late ${name} leaves the new owner's messages alone`, async () => {
    const env = createEnv();
    const first = await makeAccount(env, "alice");
    const prepare = env.DB.prepare;
    // The request is authorized against the first account; it is deleted and the name claimed again before the write.
    env.DB.prepare = (sql) => {
      if (!sql.startsWith("DELETE FROM inbox WHERE recipient = ?")) return prepare(sql);
      return {
        bind: (...args) => ({
          run: async () => {
            env.DB.prepare = prepare;
            assert.equal((await call(env, "DELETE", "/v1/users/alice", { headers: auth(first) })).status, 200);
            await later();
            await makeAccount(env, "alice");
            assert.equal((await call(env, "POST", "/v1/inbox/alice", { body: "for the new owner" })).status, 201);
            return prepare(sql).bind(...args).run();
          },
        }),
      };
    };
    const res = await call(env, method, route, { headers: auth(first), body });
    assert.equal(res.status, 200);
    assert.equal(res.json.ok, true);
    assert.equal(env.DB.raw.prepare("SELECT COUNT(*) AS n FROM inbox").get().n, 1);
  });
}

test("health says ok:false, with 200, when the deleted_names table is missing", async () => {
  const env = createEnv();
  assert.equal((await call(env, "GET", "/v1/health")).json.ok, true);
  env.DB.raw.exec("DROP TABLE deleted_names");
  const res = await call(env, "GET", "/v1/health");
  assert.equal(res.status, 200);
  assert.equal(res.json.ok, false);
});

test("health says ok:false, with 200, when the Recovery Key column is missing", async () => {
  const env = createEnv();
  env.DB.raw.exec("ALTER TABLE users DROP COLUMN recovery_verifier_hash");
  const res = await call(env, "GET", "/v1/health");
  assert.equal(res.status, 200);
  assert.equal(res.json.ok, false);
  env.DB.raw.exec(relayFile("migrations/2026-12-recovery-verifier.sql"));
  assert.equal((await call(env, "GET", "/v1/health")).json.ok, true);
});

test("each migration file brings its own change, so a database with sender_tag gets the table", async () => {
  const env = createEnv();
  env.DB.raw.exec("DROP TABLE deleted_names");
  env.DB.raw.exec(relayFile("migrations/2026-12-deleted-names.sql"));
  assert.equal((await call(env, "GET", "/v1/health")).json.ok, true);
  assert.doesNotMatch(relayFile("migrations/2026-12-inbox-sender-tag.sql"), /deleted_names/);
});
