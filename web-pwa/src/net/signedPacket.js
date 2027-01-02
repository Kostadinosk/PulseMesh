// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import { signCallHeader } from "../crypto/doubleRatchet.js";

/**
 * A copy of [pkt] with the PM_HDR_V2 header signature, which covers the source ID, the packet ID, the type, the time
 * and the payload. Without a key the packet goes out unsigned.
 */
export async function signPacket(privKeyB64, pkt) {
  const out = {
    ...pkt,
    packetId: pkt.packetId || `pwa_${Date.now()}_${Math.floor(Math.random() * 1e6)}`,
    payload: typeof pkt.payload === "string" ? pkt.payload : JSON.stringify(pkt.payload ?? ""),
    timestamp: pkt.timestamp || Date.now()
  };
  delete out.ep;
  if (privKeyB64) out.sig = await signCallHeader(privKeyB64, out);
  return out;
}
