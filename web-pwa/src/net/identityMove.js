// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * This browser's own ID is made from its key. A move from an earlier ID is saved in one write together with the new
 * ID, so a browser that closes in between finds either the old state or the whole new one.
 */
import { createReplacementProof } from "../crypto/nodeReplacement.js";
import { deriveNodeId, idHex } from "../crypto/peerKeyPolicy.js";

/** Contacts are told about a move when they are heard, for this long. */
export const MOVE_ANNOUNCE_MS = 90 * 24 * 60 * 60 * 1000;

/**
 * What to save when [previous] = { nodeId, privKeyB64, pubKeyB64 } becomes the identity with [next] keys. Returns
 * { nodeId, moves }. [moves] keeps earlier entries, each with the proof signed by the old key.
 */
export async function planIdentityMove({ previous, next = previous, moves = [], now = Date.now() }) {
  const nodeId = await deriveNodeId(next.pubKeyB64);
  const kept = moves.filter((m) => m.until > now && idHex(m.from) !== idHex(nodeId));
  const old = previous.nodeId;
  if (!old || idHex(old) === idHex(nodeId) || !previous.privKeyB64) return { nodeId, moves: kept };
  const proof = await createReplacementProof(old, nodeId, previous.pubKeyB64, previous.privKeyB64, now);
  return {
    nodeId,
    moves: [...kept.filter((m) => idHex(m.from) !== idHex(old)), { from: old, proof, until: now + MOVE_ANNOUNCE_MS, told: [] }]
  };
}

/** Waiting messages that were prepared under an earlier ID go out under the current one. */
export function retargetOutbox(messages, moves, nodeId) {
  for (const m of messages) {
    if (m.outPkt && moves.some((mv) => idHex(mv.from) === idHex(m.outPkt.srcNodeId))) m.outPkt.srcNodeId = nodeId;
  }
}

/** The NODE_REPLACED packet for [move], addressed to everyone or to one contact. */
export function nodeReplacedPacket(move, { nodeId, callsign, pubKeyB64 }, dstNodeId = "ALL") {
  return {
    packetId: `nrep_${idHex(move.from).slice(-4)}_${idHex(nodeId).slice(-4)}_${Date.now()}_${Math.floor(Math.random() * 1e6)}`,
    srcNodeId: nodeId,
    srcCallsign: callsign,
    dstNodeId,
    type: "NODE_REPLACED",
    payload: move.from,
    senderPubKey: pubKeyB64,
    pk: pubKeyB64,
    ekeys: move.proof
  };
}
