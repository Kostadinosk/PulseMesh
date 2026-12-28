// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * The keys of contacts, kept across reloads. It is the only place a contact's key is set: every path goes through
 * offer(), which asks peerKeyPolicy. `load` and `save` read and write one plain object.
 */
import { canonicalId, decide, idHex, certifies } from "./peerKeyPolicy.js";

const PREKEY_FIELDS = ["spkId", "spkPub", "spkSig"];

/** Strangers are forgotten beyond this many, oldest first. Verified contacts and contacts with a chat stay. */
const MAX_CONTACTS = 500;

/**
 * `load` and `save` for a key in localStorage. `load` answers null while there is nothing newer than what was last
 * read or written, and after a write failed, so that what is in memory is not replaced by something older.
 */
export function storedJson(storage, key) {
  let last = null;
  let broken = false;
  return {
    load() {
      try {
        const raw = broken ? null : storage.getItem(key);
        if (raw === null || raw === last) return null;
        last = raw;
        return JSON.parse(raw);
      } catch {
        return null;
      }
    },
    save(data) {
      try {
        const raw = JSON.stringify(data);
        storage.setItem(key, raw);
        last = raw;
      } catch {
        // Storage full or blocked: keys stay in memory for this visit.
        broken = true;
      }
    }
  };
}

export function createPeerKeyBook({ load = () => null, save = () => {}, hasContact = () => false } = {}) {
  let peers = {};
  let replaced = {};
  let old = {};
  let queue = Promise.resolve();

  /** Another tab of this app writes to the same storage: every read and change starts from what is there now. */
  const refresh = () => {
    const stored = load();
    if (stored) {
      peers = stored.peers || {};
      replaced = stored.replaced || {};
      old = stored.old || {};
    }
  };
  const persist = () => save({ peers, replaced, old });
  const trim = () => {
    let over = Object.keys(peers).length - MAX_CONTACTS;
    for (const [slot, rec] of Object.entries(peers)) {
      if (over <= 0) return;
      if (!rec.verified && !hasContact(rec)) {
        delete peers[slot];
        over--;
      }
    }
  };
  const get = (id) => {
    refresh();
    return peers[idHex(id)] ? { ...peers[idHex(id)] } : undefined;
  };

  async function decideAndStore(id, key, { proven = false, userChoice = false }) {
    const slot = idHex(id);
    let rec;
    let decision;
    for (;;) {
      refresh();
      const seen = JSON.stringify(peers[slot] || null);
      rec = JSON.parse(seen) || { nodeId: canonicalId(id), key: "" };
      if (userChoice) {
        // The user's own choice (their QR code) may replace any key except one that matches the ID.
        if (rec.key && rec.key !== key && (await certifies(id, rec.key))) {
          return { decision: "REJECT", before: rec.key, key: rec.key };
        }
        decision = rec.key === key ? "KEEP" : rec.key ? "ACCEPT_CHANGED" : "ACCEPT";
      } else {
        decision = await decide(id, rec.key, key, { verified: Boolean(rec.verified), proven });
      }
      refresh();
      // Changed by another tab while deciding: decide again.
      if (JSON.stringify(peers[slot] || null) === seen) break;
    }
    const before = rec.key;
    let newlyWaiting = false;
    if (decision === "HOLD_PENDING") {
      newlyWaiting = rec.pending !== key;
      rec.pending = key;
    } else if (decision !== "REJECT") {
      rec.key = key;
      if (before !== key) PREKEY_FIELDS.forEach((f) => delete rec[f]);
      if (userChoice) rec.verified = true;
      // A key that was replaced without the user: no calls until they have looked (safety number or QR code).
      if (userChoice) delete rec.keyChanged;
      else if (before && before !== key && !rec.verified) rec.keyChanged = "1";
      // The key in use is here (again): nothing is waiting.
      delete rec.pending;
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
    all() {
      refresh();
      return Object.values(peers).map((r) => ({ ...r }));
    },
    /** One offer at a time: two packets must not both see "no key yet". */
    offer(id, key, options = {}) {
      const result = queue.then(() => decideAndStore(id, key, options));
      queue = result.catch(() => {});
      return result;
    },
    /** Remembers name, username and signed prekey of a contact whose key is known. */
    describe(id, patch) {
      refresh();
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
    /** Sets fields of a contact whose key is known; an empty value removes the field. */
    set(id, patch) {
      refresh();
      const rec = peers[idHex(id)];
      if (!rec) return;
      let changed = false;
      for (const [k, v] of Object.entries(patch)) {
        if ((rec[k] || "") === (v || "")) continue;
        if (v) rec[k] = v;
        else delete rec[k];
        changed = true;
      }
      if (changed) persist();
    },
    /** The username is no longer a way to this contact. It stays as a name to check again. */
    unconfirm(id) {
      refresh();
      const rec = peers[idHex(id)];
      if (!rec) return;
      delete rec.usernameKey;
      persist();
    },
    /** Remembers that this ID was made from a username and is nobody's address. */
    markOld(id, name) {
      refresh();
      old[idHex(id)] = name;
      persist();
    },
    oldName(id) {
      refresh();
      return old[idHex(id)];
    },
    forget(id) {
      refresh();
      delete peers[idHex(id)];
      persist();
    },
    /** After a proven change of ID: the contact's data and verified mark go to the new ID. */
    move(oldId, newId, timestamp) {
      refresh();
      const old = peers[idHex(oldId)];
      const next = peers[idHex(newId)];
      if (old && next) {
        for (const f of ["username", "usernameKey", "claimed", "nameClaimedAt", "checkedAt", "callsign", ...PREKEY_FIELDS]) {
          if (!next[f] && old[f] && (old.key === next.key || !PREKEY_FIELDS.includes(f))) next[f] = old[f];
        }
        if (old.verified) next.verified = true;
        delete peers[idHex(oldId)];
      }
      replaced[idHex(oldId)] = timestamp;
      persist();
    },
    lastReplacementAt(id) {
      refresh();
      return replaced[idHex(id)] || 0;
    }
  };
}
