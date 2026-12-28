// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import test from "node:test";
import { call, createEnv, makeAccount } from "./d1-sqlite.mjs";

const hashOf = (proof) => createHash("sha256").update(`PM_VAULT_PROOF_V3:${proof}`).digest("hex");

async function setup({ migrated = true } = {}) {
  const env = createEnv();
  if (!migrated) env.DB.raw.exec("ALTER TABLE users DROP COLUMN recovery_verifier_hash");
  const alice = await makeAccount(env, "alice", { recoveryVerifierHash: hashOf("recovery-proof") });
  const unlock = (unlockProof) => call(env, "POST", "/v1/users/alice/vault", { body: { unlockProof } });
  const put = async (fields) => {
    const sig = await alice.keys.sign(`PM_CLAIM_V2|alice|0x1A2B3C4D|${alice.keys.publicKeyBase64}|${alice.claimedAt}`);
    const body = { nodeId: "0x1A2B3C4D", publicKeyBase64: alice.keys.publicKeyBase64, sig, ...fields };
    const res = await call(env, "PUT", "/v1/users/alice", { headers: { "X-PulseMesh-Auth": alice.token }, body });
    assert.equal(res.status, 200, res.text);
  };
  return { env, alice, unlock, put };
}

test("the Recovery Key's proof alone opens the vaults, a wrong one does not", async () => {
  const { unlock } = await setup();
  assert.equal((await unlock("recovery-proof")).status, 200);
  assert.equal((await unlock("wrong")).status, 401);
});

test("a new recovery vault without a proof ends the old Recovery Key's access", async () => {
  const { unlock, put } = await setup();
  await put({ recoveryVault: "PV3:another" });
  assert.equal((await unlock("recovery-proof")).status, 401);
});

test("a new recovery vault with its proof replaces the old one", async () => {
  const { unlock, put } = await setup();
  await put({ recoveryVault: "PV3:another", recoveryVerifierHash: hashOf("next-proof") });
  assert.equal((await unlock("recovery-proof")).status, 401);
  assert.equal((await unlock("next-proof")).status, 200);
});

test("a password change keeps the Recovery Key", async () => {
  const { unlock, put } = await setup();
  await put({ pinVault: "PV3:changed" });
  assert.equal((await unlock("recovery-proof")).status, 200);
});

test("a database without the column still claims, updates and unlocks", async () => {
  const { alice, unlock, put } = await setup({ migrated: false });
  await put({ recoveryVault: "PV3:another" });
  assert.equal((await unlock(alice.unlockProof)).status, 200);
  assert.equal((await unlock("recovery-proof")).status, 401);
});
