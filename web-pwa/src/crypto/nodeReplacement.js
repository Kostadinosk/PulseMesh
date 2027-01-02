// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * Same proof as Android's NodeReplacementProof.kt: a signature with the OLD key over both IDs. It travels in the
 * `ekeys` field of NODE_REPLACED, whose payload stays the old ID.
 */
import { signMessageWithEcKey, verifyEcSignature, verifyCallHeader } from "./doubleRatchet.js";
import { certifies, idHex, isShortId, isValidPublicKey, sameId } from "./peerKeyPolicy.js";

const MAX_CLOCK_AHEAD_MS = 24 * 60 * 60 * 1000;

export function replacementTranscript(oldId, newId, timestamp) {
  return `PM_REPLACE_V1|0x${idHex(oldId)}|0x${idHex(newId)}|${timestamp}`;
}

export async function createReplacementProof(oldId, newId, oldPublicKeyB64, oldPrivateKeyB64, timestamp = Date.now()) {
  const sig = await signMessageWithEcKey(oldPrivateKeyB64, replacementTranscript(oldId, newId, timestamp));
  return JSON.stringify({ v: 1, opk: oldPublicKeyB64, ts: timestamp, sig });
}

export async function parseReplacementProof(raw) {
  try {
    const o = JSON.parse(raw);
    const opk = String(o.opk || "").trim();
    if (o.v !== 1 || !Number.isSafeInteger(o.ts) || !(await isValidPublicKey(opk))) return null;
    return { opk, ts: o.ts, sig: String(o.sig || "").trim() };
  } catch {
    return null;
  }
}

/**
 * Whether a NODE_REPLACED packet may move a contact. Both IDs must have signed, the new ID must be the hash of the
 * new key, and the old key must be the one we know for the old ID. A long old ID must also be the hash of the old key:
 * under one made from a username, whoever comes first gets to save a key. Returns { oldId, newId, sameKey, timestamp } or null.
 * A four character old ID (web apps up to 2.4.9) is moved only if the key we hold for it is also the new key, and no
 * other contact with that ending is known. Android has the same rule.
 */
export async function checkReplacement(pkt, book, myNodeId, now = Date.now()) {
  const oldRaw = String(pkt.payload || "").trim();
  const newId = String(pkt.srcNodeId || pkt.srcId || "").trim();
  if (!oldRaw || !newId || isShortId(newId)) return null;
  const oldId = "0x" + idHex(oldRaw);
  if (idHex(oldId) === idHex(newId) || sameId(oldId, myNodeId) || sameId(newId, myNodeId)) return null;
  const newKey = String(pkt.senderPubKey || pkt.pk || "").trim();
  const proof = await parseReplacementProof(pkt.ekeys || pkt.encryptedKeys || "");
  if (!proof || !(await certifies(newId, newKey)) || book.get(newId)?.key !== newKey) return null;
  const covers = !pkt.ep || String(pkt.ep).trim() === newId;
  if (!covers || !(await verifyCallHeader(newKey, pkt))) return null;
  const known = book.get(oldId)?.key;
  if (isShortId(oldId)) {
    // Anyone can choose four characters, so only the very same key moves them.
    const short = idHex(oldId);
    const hasOther = book.all().some(({ nodeId }) =>
      !isShortId(nodeId) && idHex(nodeId) !== idHex(newId) && idHex(nodeId).endsWith(short)
    );
    if (known !== proof.opk || newKey !== proof.opk || hasOther) return null;
  } else if ((known && known !== proof.opk) || !(await certifies(oldId, proof.opk))) {
    return null;
  }
  if (proof.ts <= book.lastReplacementAt(oldId) || proof.ts > now + MAX_CLOCK_AHEAD_MS) return null;
  if (!(await verifyEcSignature(proof.opk, replacementTranscript(oldId, newId, proof.ts), proof.sig))) return null;
  return { oldId, newId, sameKey: newKey === proof.opk, timestamp: proof.ts };
}
