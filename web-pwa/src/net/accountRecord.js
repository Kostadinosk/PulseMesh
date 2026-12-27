// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * Puts the new node ID into the @username record at the relay, keeping the record's signature right.
 * A relay that does not yet store the node ID on an update keeps the old one; there the old signature is put back.
 */
import { signMessageWithEcKey, verifyEcSignature } from "../crypto/doubleRatchet.js";

const claimText = (username, nodeId, pubKey, claimedAt) => `PM_CLAIM_V2|${username}|${nodeId}|${pubKey}|${claimedAt}`;

/** Returns "current", "updated", "kept" (relay keeps the old ID), "other-key" or "failed". */
export async function refreshAccountRecord({
  relayBase, username, authToken, nodeId, privKeyB64, pubKeyB64, fetchImpl = globalThis.fetch
}) {
  const url = `${relayBase}/v1/users/${encodeURIComponent(username)}`;
  const read = async () => {
    const res = await fetchImpl(url, { headers: { Accept: "application/json" } });
    const data = res.ok ? await res.json() : null;
    return data?.found ? data.record : null;
  };
  const write = async (record, id) => {
    const sig = await signMessageWithEcKey(privKeyB64, claimText(username, id, pubKeyB64, record.claimedAt));
    const res = await fetchImpl(url, {
      method: "PUT",
      headers: { "Content-Type": "application/json", "X-PulseMesh-Auth": authToken },
      body: JSON.stringify({ nodeId: id, displayName: record.displayName, publicKeyBase64: pubKeyB64, sig })
    });
    return res.ok;
  };
  try {
    const before = await read();
    if (!before) return "failed";
    if (before.publicKeyBase64 !== pubKeyB64) return "other-key";
    const verifies = await verifyEcSignature(
      pubKeyB64, claimText(username, before.nodeId, pubKeyB64, before.claimedAt), before.sig
    );
    if (before.nodeId === nodeId && verifies) return "current";
    if (!(await write(before, nodeId))) return "failed";
    const after = await read();
    if (!after) return "failed";
    if (after.nodeId === nodeId) return "updated";
    return (await write(after, after.nodeId)) ? "kept" : "failed";
  } catch {
    return "failed";
  }
}
