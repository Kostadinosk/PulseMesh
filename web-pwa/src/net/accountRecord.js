// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * Puts the new node ID into the @username record at the relay. The record verifies at every moment: a relay that
 * does not store the node ID on an update is not written to, because its record would keep the old ID under a
 * signature for the new one.
 */
import { signMessageWithEcKey, verifyEcSignature } from "../crypto/doubleRatchet.js";
import { publicRecord } from "./cloudflareRealtime.js";

const claimText = (username, nodeId, pubKey, claimedAt) => `PM_CLAIM_V2|${username}|${nodeId}|${pubKey}|${claimedAt}`;

/** Returns "current", "updated", "kept" (the relay cannot store a new ID yet), "other-key" or "failed". */
export async function refreshAccountRecord({
  relayBase, username, authToken, nodeId, privKeyB64, pubKeyB64, fetchImpl = globalThis.fetch
}) {
  const url = `${relayBase}/v1/users/${encodeURIComponent(username)}`;
  const read = async () => {
    const res = await fetchImpl(url, { headers: { Accept: "application/json" } });
    return res.ok ? publicRecord(await res.json()) : null;
  };
  const put = (body) => fetchImpl(url, {
    method: "PUT",
    headers: { "Content-Type": "application/json", "X-PulseMesh-Auth": authToken },
    body: JSON.stringify(body)
  });
  const write = async (record, id) => {
    const sig = await signMessageWithEcKey(privKeyB64, claimText(username, id, pubKeyB64, record.claimedAt));
    return (await put({ nodeId: id, displayName: record.displayName, publicKeyBase64: pubKeyB64, sig })).ok;
  };
  /**
   * Asked with a request that changes nothing on either relay: one that stores node IDs refuses an empty one by
   * name, the older one refuses the empty signature.
   */
  const storesNodeId = async () => {
    const res = await put({ nodeId: "", publicKeyBase64: pubKeyB64, sig: "" });
    return res.status === 400 && (await res.json())?.error === "Missing nodeId";
  };
  try {
    const before = await read();
    if (!before) return "failed";
    if (before.publicKeyBase64 !== pubKeyB64) return "other-key";
    const verifies = await verifyEcSignature(
      pubKeyB64, claimText(username, before.nodeId, pubKeyB64, before.claimedAt), before.sig
    );
    if (before.nodeId === nodeId && verifies) return "current";
    if (before.nodeId !== nodeId && (await storesNodeId())) {
      return (await write(before, nodeId)) ? "updated" : "failed";
    }
    // The ID stays. A signature that does not fit it (an earlier, interrupted update) is put right.
    return verifies || (await write(before, before.nodeId)) ? "kept" : "failed";
  } catch {
    return "failed";
  }
}
