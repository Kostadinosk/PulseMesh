// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * The keys of contacts, kept across reloads. It is the only place a contact's key is set: every path goes through
 * offer(), which asks peerKeyPolicy. `load` and `save` read and write one plain object.
 */
import { decide, idHex, certifies } from "./peerKeyPolicy.js";

const PREKEY_FIELDS = ["spkId", "spkPub", "spkSig"];

/** Strangers are forgotten beyond this many, oldest first. Verified contacts and contacts with a chat stay. */
const MAX_CONTACTS = 500;

export function createPeerKeyBook({ load = () => null, save = () => {}, hasChat = () => false } = {}) {
  const stored = load() || {};
  const peers = stored.peers || {};
  const replaced = stored.replaced || {};
  let queue = Promise.resolve();

  const persist = () => save({ peers, replaced });
  const trim = () => {
    let over = Object.keys(peers).length - MAX_CONTACTS;
    for (const [slot, rec] of Object.entries(peers)) {
      if (over <= 0) return;
      if (!rec.verified && !hasChat(rec.nodeId)) {
        delete peers[slot];
        over--;
      }
    }
  };
  const get = (id) => (peers[idHex(id)] ? { ...peers[idHex(id)] } : undefined);

  async function decideAndStore(id, key, { proven = false, userChoice = false }) {
    const slot = idHex(id);
    const rec = peers[slot] || { nodeId: id, key: "" };
    const before = rec.key;
    let decision;
    if (userChoice) {
      // The user's own choice (their QR code) may replace any key except one that matches the ID.
      if (before && before !== key && (await certifies(id, before))) return { decision: "REJECT", before, key: before };
      decision = before === key ? "KEEP" : before ? "ACCEPT_CHANGED" : "ACCEPT";
      rec.verified = true;
    } else {
      decision = await decide(id, before, key, { verified: Boolean(rec.verified), proven });
    }
    let newlyWaiting = false;
    if (decision === "HOLD_PENDING") {
      newlyWaiting = rec.pending !== key;
      rec.pending = key;
    } else if (decision !== "REJECT") {
      rec.key = key;
      if (before !== key) PREKEY_FIELDS.forEach((f) => delete rec[f]);
      if (userChoice || rec.pending === key) delete rec.pending;
    }
    if (rec.key) {
      peers[slot] = rec;
      trim();
      persist();
    }
    return { decision, before, key: rec.key, newlyWaiting };
  }

  return {
    get,
    all: () => Object.values(peers).map((r) => ({ ...r })),
    /** One offer at a time: two packets must not both see "no key yet". */
    offer(id, key, options = {}) {
      const result = queue.then(() => decideAndStore(id, key, options));
      queue = result.catch(() => {});
      return result;
    },
    /** Remembers name, username and signed prekey of a contact whose key is known. */
    describe(id, patch) {
      const rec = peers[idHex(id)];
      if (!rec) return;
      let changed = false;
      for (const [k, v] of Object.entries(patch)) {
        if (v && rec[k] !== v) {
          rec[k] = v;
          changed = true;
        }
      }
      if (changed) persist();
    },
    forget(id) {
      delete peers[idHex(id)];
      persist();
    },
    /** After a proven change of ID: the contact's data and verified mark go to the new ID. */
    move(oldId, newId, timestamp) {
      const old = peers[idHex(oldId)];
      const next = peers[idHex(newId)];
      if (old && next) {
        for (const f of ["username", "callsign", ...PREKEY_FIELDS]) {
          if (!next[f] && old[f] && (old.key === next.key || !PREKEY_FIELDS.includes(f))) next[f] = old[f];
        }
        if (old.verified) next.verified = true;
        delete peers[idHex(oldId)];
      }
      replaced[idHex(oldId)] = timestamp;
      persist();
    },
    lastReplacementAt: (id) => replaced[idHex(id)] || 0
  };
}
