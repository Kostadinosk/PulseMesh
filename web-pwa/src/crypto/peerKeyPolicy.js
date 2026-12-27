// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * The same rules as Android's PeerKeyPolicy.kt: who an ID is, and whether a key someone offers for it may be used.
 * A key is "certified" when it hashes to the full 64-bit ID: nobody else can make such a key.
 */
import { b64ToBytes, sha256Bytes } from "./doubleRatchet.js";

export function idHex(id) {
  const clean = String(id || "").trim().toUpperCase().replace(/^0X/, "").replace(/^NODE-/, "").replace(/^PEER-/, "");
  return clean.length > 4 ? clean.slice(-16) : clean.padStart(4, "0");
}

/** The one spelling of an ID that contacts, chats and sessions are stored under. */
export function canonicalId(id) {
  return `0x${idHex(id)}`;
}

export function isShortId(id) {
  return idHex(id).length <= 4;
}

/** True if two IDs can be the same: a short form counts, another full ID with the same ending does not. */
export function sameId(a, b) {
  const x = idHex(a);
  const y = idHex(b);
  return x === y || ((x.length <= 4 || y.length <= 4) && x.slice(-4) === y.slice(-4));
}

export async function isValidPublicKey(key) {
  try {
    await globalThis.crypto.subtle.importKey("spki", b64ToBytes(key), { name: "ECDSA", namedCurve: "P-256" }, false, ["verify"]);
    return true;
  } catch {
    return false;
  }
}

/** TacticalE2eeManager.derive64BitNodeId: "0x" + the first 8 bytes of SHA-256 of the public key, upper case. */
export async function deriveNodeId(publicKeyB64) {
  const hash = await sha256Bytes(b64ToBytes(String(publicKeyB64 || "").trim()));
  return "0x" + Array.from(hash.slice(0, 8), (b) => b.toString(16).padStart(2, "0")).join("").toUpperCase();
}

export async function certifies(nodeId, key) {
  const hex = idHex(nodeId);
  if (hex.length !== 16 || !String(key || "").trim()) return false;
  try {
    return idHex(await deriveNodeId(key)) === hex;
  } catch {
    return false;
  }
}

export function isKeyInUse(decision) {
  return decision === "KEEP" || decision === "ACCEPT" || decision === "ACCEPT_CHANGED";
}

/**
 * KEEP, ACCEPT, ACCEPT_CHANGED, HOLD_PENDING or REJECT.
 * `proven`: the packet shows its sender holds the offered key (valid signature, or it decrypts with that key).
 */
export async function decide(nodeId, cachedKey, offeredKey, { verified = false, proven = false } = {}) {
  if (cachedKey === offeredKey) return "KEEP";
  if (await certifies(nodeId, cachedKey)) return "REJECT";
  if (!cachedKey) return "ACCEPT";
  if (verified) return "HOLD_PENDING";
  if (await certifies(nodeId, offeredKey)) return "ACCEPT";
  return proven ? "ACCEPT_CHANGED" : "REJECT";
}
