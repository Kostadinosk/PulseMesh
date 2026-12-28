// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * Tells contacts about an earlier ID of this browser. Room frames are not stored, so a contact counts as told only
 * once the relay inbox holds the proof or they answer. Until then it goes again ahead of each message.
 */
import { canonicalId, idHex } from "../crypto/peerKeyPolicy.js";
import { nodeReplacedPacket } from "./identityMove.js";

/** How often hearing a contact may repeat the proof. */
const HEARD_GAP_MS = 60 * 1000;

export function createMoveAnnouncer({ getMoves, save, send, me, now = Date.now }) {
  const lastHeard = new Map();
  let queue = Promise.resolve();

  async function tell(dst) {
    if (!dst || /^(ALL|BROADCAST)$/i.test(dst)) return;
    const key = idHex(dst);
    for (const move of getMoves()) {
      if (move.told.includes(key) || key === idHex(move.from)) continue;
      if ((await send(nodeReplacedPacket(move, me(), canonicalId(dst)))) === "inbox") {
        move.told.push(key);
        save();
      }
    }
  }

  /** One at a time: a message must not overtake the proof that another call is sending. */
  const before = (dst) => {
    const run = queue.then(() => tell(dst));
    queue = run.catch(() => {});
    return run;
  };

  return {
    before,
    heard(id) {
      const last = lastHeard.get(idHex(id));
      if (last !== undefined && now() - last < HEARD_GAP_MS) return queue;
      lastHeard.set(idHex(id), now());
      return before(id);
    },
    /** A reply or receipt from this contact: it knows the new ID. */
    answered(id) {
      const key = idHex(id);
      let changed = false;
      for (const move of getMoves()) {
        if (!move.told.includes(key)) {
          move.told.push(key);
          changed = true;
        }
      }
      if (changed) save();
    }
  };
}
