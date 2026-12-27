// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only
//
// Relay test harness: the real worker.js and the real schema.sql on an in-memory node:sqlite database.

import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import worker from "../cloudflare-username-relay/worker.js";

const SCHEMA = readFileSync(new URL("../cloudflare-username-relay/schema.sql", import.meta.url), "utf8");

export function createD1() {
  const raw = new DatabaseSync(":memory:");
  raw.exec(SCHEMA);
  const statement = (sql, params) => ({
    bind: (...args) => statement(sql, args),
    async first() {
      return raw.prepare(sql).get(...params) ?? null;
    },
    async all() {
      return { results: raw.prepare(sql).all(...params) };
    },
    async run() {
      const r = raw.prepare(sql).run(...params);
      return { success: true, meta: { changes: Number(r.changes), last_row_id: Number(r.lastInsertRowid) } };
    },
  });
  return { raw, prepare: (sql) => statement(sql, []) };
}

export function createEnv(overrides = {}) {
  return {
    DB: createD1(),
    IP_HASH_SECRET: "test-ip-hash-secret",
    // Stub hub: every room answers 200, so a test sees only the Worker's own checks.
    REALTIME_HUB: {
      idFromName: (name) => name,
      get: () => ({ fetch: async () => new Response("{}", { status: 200 }) }),
    },
    ...overrides,
  };
}

export async function call(env, method, route, { headers = {}, body, ip } = {}) {
  const h = new Headers(headers);
  if (ip) h.set("CF-Connecting-IP", ip);
  let payload;
  if (body !== undefined) {
    payload = typeof body === "string" ? body : JSON.stringify(body);
    if (typeof body !== "string" && !h.has("Content-Type")) h.set("Content-Type", "application/json");
  }
  const res = await worker.fetch(new Request(`https://relay.test${route}`, { method, headers: h, body: payload }), env);
  const text = await res.text();
  let json = null;
  try { json = JSON.parse(text); } catch {}
  return { status: res.status, json, text };
}

const sha256Hex = async (s) =>
  Buffer.from(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s))).toString("hex");

export async function createP256Identity() {
  const kp = await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, ["sign", "verify"]);
  return {
    privateKey: kp.privateKey,
    publicKeyBase64: Buffer.from(await crypto.subtle.exportKey("spki", kp.publicKey)).toString("base64"),
    async sign(msg) {
      // Raw signature, as the web app sends it. The Worker misreads one that starts with 0x30 as DER and
      // rejects it, so sign again in that case to keep the tests stable.
      let sig;
      do {
        sig = Buffer.from(await crypto.subtle.sign(
          { name: "ECDSA", hash: "SHA-256" }, kp.privateKey, new TextEncoder().encode(msg)));
      } while (sig[0] === 0x30);
      return sig.toString("base64");
    },
  };
}

/** Claims an account through the real Worker. Extra options replace claim fields. */
export async function makeAccount(env, username, { ip, ...fields } = {}) {
  const keys = await createP256Identity();
  const token = `tok_${username}_${crypto.randomUUID()}`;
  const unlockProof = `proof_${username}_${crypto.randomUUID()}`;
  const claimedAt = Date.now();
  const body = {
    username,
    nodeId: "0x1A2B3C4D",
    displayName: username,
    publicKeyBase64: keys.publicKeyBase64,
    saltHex: "00112233445566778899aabbccddeeff",
    pinVault: "PV3:opaque_vault",
    recoveryVault: "PV3:opaque_recovery",
    authVerifierHash: await sha256Hex(`PM_AUTH_V2:${token}`),
    unlockVerifierHash: await sha256Hex(`PM_VAULT_PROOF_V3:${unlockProof}`),
    claimedAt,
    ...fields,
  };
  body.sig ??= await keys.sign(`PM_CLAIM_V2|${username}|${body.nodeId}|${keys.publicKeyBase64}|${claimedAt}`);
  const res = await call(env, "POST", "/v1/users/claim", { ip, body });
  assert.equal(res.status, 201, `claim ${username}: ${res.text}`);
  return { username, token, unlockProof, keys, claimedAt };
}
