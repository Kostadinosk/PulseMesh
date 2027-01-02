// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import test from "node:test";
import worker from "../cloudflare-username-relay/worker.js";
import { call, createEnv, createP256Identity, makeAccount } from "./d1-sqlite.mjs";

const DAY = 24 * 60 * 60 * 1000;
const rows = (env, table) => env.DB.raw.prepare(`SELECT * FROM ${table}`).all();
const later = () => new Promise((resolve) => setTimeout(resolve, 5));

/** A claim built like the apps build it, for the given keys and time. */
async function claim(env, keys, claimedAt, username = "alice") {
  const nodeId = "0x1A2B3C4D";
  const sig = await keys.sign(`PM_CLAIM_V2|${username}|${nodeId}|${keys.publicKeyBase64}|${claimedAt}`);
  return call(env, "POST", "/v1/users/claim", {
    body: {
      username, nodeId, publicKeyBase64: keys.publicKeyBase64, sig, claimedAt,
      saltHex: "00112233445566778899aabbccddeeff", pinVault: "PV3:v", recoveryVault: "PV3:r", authVerifierHash: "h",
    },
  });
}

async function deleted(env = createEnv()) {
  const alice = await makeAccount(env, "alice");
  const record = (await call(env, "GET", "/v1/users/alice")).json;
  const res = await call(env, "DELETE", "/v1/users/alice", { headers: { "X-PulseMesh-Auth": alice.token } });
  assert.equal(res.status, 200);
  await later();
  return { env, alice, record };
}

test("the public record of a deleted account cannot take the name again; a fresh sign-up can", async () => {
  const { env, alice, record } = await deleted();
  for (const claimedAt of [record.claimedAt, record.claimedAt - 1000]) {
    const res = await claim(env, alice.keys, claimedAt);
    assert.equal(res.status, 409);
    assert.equal(res.json.code, "ALREADY_CLAIMED");
  }
  const replay = await call(env, "POST", "/v1/users/claim", {
    body: { ...record, saltHex: "00", pinVault: "PV3:x", recoveryVault: "PV3:x", authVerifierHash: "x" },
  });
  assert.equal(replay.status, 409);
  assert.equal(rows(env, "users").length, 0);
  assert.equal((await claim(env, await createP256Identity(), Date.now())).status, 201); // as 2.4.9 signs up
});

test("only a keyed hash of a deleted name stays", async () => {
  const { env, record } = await deleted();
  const [row, ...others] = rows(env, "deleted_names");
  assert.equal(others.length, 0);
  assert.match(row.name_hash, /^[0-9a-f]{64}$/);
  assert.equal(row.claimed_at, record.claimedAt);
  const tables = env.DB.raw.prepare("SELECT name FROM sqlite_master WHERE type = 'table'").all();
  for (const { name } of tables) assert.doesNotMatch(JSON.stringify(rows(env, name)), /alice/, name);
});

test("an older record of a name deleted twice stays refused", async () => {
  const { env, alice, record } = await deleted();
  const now = Date.now();
  assert.equal((await claim(env, alice.keys, now)).status, 201);
  env.DB.raw.exec("UPDATE users SET auth_verifier_hash = 'h2'");
  const sig = await alice.keys.sign("DELETE|alice");
  assert.equal((await call(env, "DELETE", "/v1/users/alice", { headers: { "X-PM-Signature": sig } })).status, 200);
  for (const claimedAt of [record.claimedAt, now]) assert.equal((await claim(env, alice.keys, claimedAt)).status, 409);
});

test("without the secret or without the table, delete and claim work as before", async () => {
  const noSecret = await deleted(createEnv({ IP_HASH_SECRET: undefined }));
  assert.equal(rows(noSecret.env, "deleted_names").length, 0);
  assert.equal((await claim(noSecret.env, noSecret.alice.keys, noSecret.record.claimedAt)).status, 201);

  const env = createEnv();
  env.DB.raw.exec("DROP TABLE deleted_names");
  const noTable = await deleted(env);
  assert.equal(rows(env, "users").length, 0);
  assert.equal((await claim(env, noTable.alice.keys, noTable.record.claimedAt)).status, 201);
  await worker.scheduled({}, env);
});

test("the daily cleanup forgets deleted names after 400 days", async () => {
  const env = createEnv();
  const insert = env.DB.raw.prepare("INSERT INTO deleted_names (name_hash, claimed_at, deleted_at) VALUES (?, 1, ?)");
  insert.run("old", Date.now() - 400 * DAY - 60_000);
  insert.run("fresh", Date.now() - 400 * DAY + 60_000);
  await worker.scheduled({}, env);
  assert.deepEqual(rows(env, "deleted_names").map((r) => r.name_hash), ["fresh"]);
});

test("the migrations create the table", async () => {
  const env = createEnv();
  env.DB.raw.exec("DROP TABLE deleted_names");
  const { readFileSync } = await import("node:fs");
  env.DB.raw.exec("DROP INDEX idx_inbox_recipient_sender; ALTER TABLE inbox DROP COLUMN sender_tag");
  for (const file of ["2026-12-inbox-sender-tag.sql", "2026-12-deleted-names.sql"]) {
    env.DB.raw.exec(readFileSync(new URL(`../cloudflare-username-relay/migrations/${file}`, import.meta.url), "utf8"));
  }
  await deleted(env);
  assert.equal(rows(env, "deleted_names").length, 1);
});
