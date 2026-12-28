// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * Contacts whose app still runs under an ID made from its username: a phone up to 2.4.9 between sign-up and its next
 * start, or a 2.4.9 web app logged into such an account. Their chat is under the ID of their key. The old address is
 * only where packets to them go, once they proved that they use it and their username record names it.
 *
 * Kept in the key book for a contact, all about the ID of its key:
 *   madeUp    the old address that its username record names
 *   provenAs  the old address under which it last proved its key
 *   heardAs   "key" or "old": under which of its IDs it was last heard
 */
import { idHex } from "../crypto/peerKeyPolicy.js";

/** `confirmed`: its username is confirmed now, so the record behind `madeUp` is still its own. */
export function deliveryState(id, rec, confirmed) {
  const proven = rec?.provenAs || "";
  const wire = confirmed && proven && proven === rec.madeUp ? proven : "";
  const heardHere = rec?.heardAs === "key";
  const blocked = Boolean(proven) && !wire && !heardHere;
  return {
    // Unsigned packets can be forged, so after one from the real ID both are used until a signed one settles it.
    destinations: blocked ? [] : wire ? (heardHere ? [wire, id] : [wire]) : [id],
    blocked,
    /** False: nothing is known about which of its two IDs the app uses now. */
    sure: !blocked && (!rec?.madeUp || Boolean(wire) || heardHere)
  };
}

const COPY = "-old";

/**
 * The packet ID of the copy for an old address. A phone forgets nothing it has seen for 15 minutes and looks at the
 * address only afterwards, so the copies for its two IDs must not have the same packet ID.
 */
export const oldCopyId = (packetId) => `${packetId}${COPY}`;

/** The ID a message has here, for one that a receipt or a resync names. */
export function ownPacketId(packetId) {
  const id = String(packetId || "").trim();
  return id.endsWith(COPY) ? id.slice(0, -COPY.length) : id;
}

/** [pkt] as it goes to [destination], one of the addresses of the contact it is for. */
export function addressedTo(pkt, destination) {
  if (idHex(pkt.dstNodeId) === idHex(destination)) return pkt;
  const out = { ...pkt, dstNodeId: destination };
  if (pkt.packetId) out.packetId = oldCopyId(pkt.packetId);
  // An unsend names a message of mine, which they have under the ID of their copy.
  if (pkt.type === "CHAT_DELETE") out.payload = oldCopyId(pkt.payload);
  return out;
}
