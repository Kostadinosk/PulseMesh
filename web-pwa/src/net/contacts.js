// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * Who the contacts are and where messages to them go. A username in a packet is only a claim: nothing covers it, so
 * it is used for routing only after the relay's record under that name carries the contact's saved key and is signed
 * with it. A confirmed username is replaced only by another confirmed one with a newer claim, and it is checked
 * again from time to time, because a name can pass to someone else.
 */
import { normalizeInboxUsername, sha256Bytes, verifyEcSignature } from "../crypto/doubleRatchet.js";
import {
  canonicalId, certifies, deriveNodeId, idHex, isKeyInUse, isShortId, isValidPublicKey
} from "../crypto/peerKeyPolicy.js";
import { admitPacket, describePeer } from "./peerGate.js";

const MINUTE = 60 * 1000;
/** First wait after a failed lookup, a name without a record, and a record with another key. */
const RETRY_ERROR_MS = MINUTE;
const RETRY_MISSING_MS = MINUTE;
const RETRY_MISMATCH_MS = 10 * MINUTE;
/** The two waits above double with each miss, up to this. */
const RETRY_MAX_MS = 6 * 60 * MINUTE;
const RECHECK_MS = 60 * MINUTE;
/** A failed delivery checks the name again, but not more often than this. */
const FAILED_GAP_MS = 10 * MINUTE;
/**
 * Lookups per minute: for one contact (names are free to invent), in all (the relay limits them too), and how many
 * of those the checks in the background may use, so that a contact who is writing now does not wait behind them.
 */
const PER_CONTACT = 5;
const IN_ALL = 60;
const IN_BACKGROUND = 20;

/** The ID an Android phone up to 2.4.9 put into its username record: made from the name, while it ran under its key's. */
async function idFromName(name) {
  const hash = await sha256Bytes(new TextEncoder().encode(name.toUpperCase()));
  return Array.from(hash.slice(0, 8), (b) => b.toString(16).padStart(2, "0")).join("").toUpperCase();
}

const claimVerifies = (record, key) => verifyEcSignature(
  key, `PM_CLAIM_V2|${record.username}|${record.nodeId}|${key}|${record.claimedAt}`, record.sig || ""
);

export function createContacts({
  book, peers = new Map(), lookup, canLookup = () => true, now = Date.now, onRealId = () => {}
}) {
  const nextTry = new Map();
  const misses = new Map();
  const claims = new Map();
  const pending = new Map();
  const failedAt = new Map();
  let lookups = [];

  /** The username that messages to this contact go to, or "". */
  function inboxName(id) {
    const rec = book.get(id);
    return rec?.key && rec.usernameKey === rec.key ? rec.username : "";
  }
  /** The contact as the app shows it, under the one spelling of its ID. */
  function view(id, patch = {}) {
    const slot = idHex(id);
    const rec = book.get(id);
    const next = {
      callsign: rec?.callsign,
      ...peers.get(slot),
      ...patch,
      nodeId: canonicalId(id),
      publicKeyBase64: rec?.key || "",
      spkId: rec?.spkId || "",
      spkPub: rec?.spkPub || "",
      spkSig: rec?.spkSig || "",
      username: inboxName(id)
    };
    peers.set(slot, next);
    book.describe(id, { callsign: next.callsign });
    return next;
  }

  function mayLookUp(slot, background) {
    lookups = lookups.filter((l) => now() - l.at < MINUTE);
    return lookups.length < IN_ALL && lookups.filter((l) => l.slot === slot).length < PER_CONTACT &&
      (!background || lookups.filter((l) => l.background).length < IN_BACKGROUND);
  }

  function miss(attempt, firstWait) {
    const count = (misses.get(attempt) || 0) + 1;
    misses.set(attempt, count);
    nextTry.set(attempt, now() + Math.min(firstWait * 2 ** (count - 1), RETRY_MAX_MS));
  }

  /** A record under the made-up ID of its name: the chat saved there goes on under the ID of the key. */
  async function leaveMadeUpId(id, name, key, record) {
    const old = record.nodeId;
    if (idHex(old) === idHex(id) || !(await certifies(id, key))) return;
    // Only the ID made from this very name, and only while no other key is saved for it.
    if (idHex(old) !== (await idFromName(name)) || (book.get(old) && book.get(old).key !== key)) return;
    book.move(old, id, 0);
    peers.delete(idHex(old));
    onRealId(canonicalId(old), canonicalId(id));
  }

  /** What the relay's record under `name` (or its absence) means for this contact. */
  async function apply(id, name, key, record, { chosen = false } = {}) {
    const attempt = `${idHex(id)}|${name}|${key}`;
    const holdsKey = String(record?.publicKeyBase64 || "").trim() === key;
    const good = holdsKey && normalizeInboxUsername(record.username) === name && (await claimVerifies(record, key));
    // The key can have changed while this was checked.
    if (book.get(id)?.key !== key) return;
    const current = inboxName(id);
    if (!good) {
      // Gone, or someone else's now: no longer a way to this contact.
      if (current === name && (!record || !holdsKey)) book.unconfirm(id);
      miss(attempt, record ? RETRY_MISMATCH_MS : RETRY_MISSING_MS);
    } else {
      const claimedAt = Number(record.claimedAt) || 1;
      // A packet can repeat an earlier name of the same contact: only a newer claim replaces.
      if (!chosen && current && current !== name && claimedAt <= (book.get(id).nameClaimedAt || 0)) {
        miss(attempt, RETRY_MISMATCH_MS);
      } else {
        misses.delete(attempt);
        book.describe(id, {
          username: name, usernameKey: key, claimed: name, nameClaimedAt: claimedAt, checkedAt: now()
        });
      }
      await leaveMadeUpId(id, name, key, record);
    }
    if (peers.has(idHex(id))) view(id);
  }

  /** Looks `name` up for this contact, if it is time to and the limits allow. */
  function check(id, name, { background = false } = {}) {
    const slot = idHex(id);
    const key = book.get(id)?.key;
    const attempt = `${slot}|${name}|${key}`;
    if (!key || !canLookup() || now() < (nextTry.get(attempt) || 0) || !mayLookUp(slot, background)) {
      return pending.get(slot) || Promise.resolve();
    }
    lookups.push({ slot, background, at: now() });
    if (nextTry.size >= 1000) {
      nextTry.clear();
      misses.clear();
    }
    // Set before waiting, so that one lookup runs at a time.
    nextTry.set(attempt, now() + RETRY_ERROR_MS);
    const run = (async () => {
      let record;
      try {
        record = await lookup(name);
      } catch {
        return;
      }
      await apply(id, name, key, record);
    })();
    const all = Promise.all([pending.get(slot), run]).then(() => {});
    pending.set(slot, all);
    return all.finally(() => {
      if (pending.get(slot) === all) pending.delete(slot);
    });
  }

  /** Remembers a username that someone gave for this contact and checks it. */
  async function note(id, rawName) {
    const name = normalizeInboxUsername(rawName);
    if (name.length < 3) return;
    claims.set(idHex(id), name);
    const rec = book.get(id);
    if (!rec?.key) return;
    book.describe(id, { claimed: name });
    const current = inboxName(id);
    if (current === name) return;
    // The date of the current name is needed to compare. It is not known for a name from a QR code.
    if (current && !rec.nameClaimedAt) {
      await check(id, current);
      if (inboxName(id) && !book.get(id)?.nameClaimedAt) return;
    }
    await check(id, name);
  }

  return {
    view,
    inboxName,
    note,
    /**
     * A chat started by @username, from the relay's record. A record can name an ID that is not the one of its key
     * (phones up to 2.4.9): the phone runs under the key's ID and ignores everything else.
     */
    async startByName(record) {
      const key = String(record.publicKeyBase64 || "").trim();
      const valid = Boolean(key) && (await isValidPublicKey(key));
      const signed = valid && (await claimVerifies(record, key));
      let id = record.nodeId;
      if (valid && !isShortId(id) && !(await certifies(id, key))) id = await deriveNodeId(key);
      const offer = valid ? await book.offer(id, key, { proven: signed }) : null;
      const taken = !offer || isKeyInUse(offer.decision);
      const callsign = peers.get(idHex(id))?.callsign || peers.get(idHex(record.nodeId))?.callsign ||
        record.displayName || `@${record.username}`;
      view(id, { callsign });
      if (taken && signed) {
        await apply(id, normalizeInboxUsername(record.username), key, record, { chosen: true });
      }
      return { id: canonicalId(id), offer, taken };
    },
    /**
     * An incoming packet: decides what it may do and updates the contact. `confirming` settles when a username it
     * brought has been checked; nothing has to wait for it.
     */
    async receive(pkt) {
      const src = String(pkt.srcNodeId || pkt.srcId || "").trim();
      const gate = await admitPacket(pkt, book);
      let confirming = Promise.resolve();
      if (gate.drop) return { gate, confirming };
      const claim = normalizeInboxUsername(pkt.su || pkt.srcUsername || "");
      // Kept also when the key is not saved yet: a first direct message saves it only once it has opened.
      if (claim.length >= 3) claims.set(idHex(src), claim);
      if (gate.trusted) {
        view(src, describePeer(peers.get(idHex(src)) || { callsign: book.get(src)?.callsign }, pkt, gate));
        confirming = note(src, claim);
      } else if (peers.has(idHex(src))) {
        view(src);
      }
      return { gate, confirming };
    },
    /** Tries the names that are still unchecked, also those saved by an earlier visit, and re-checks old ones. */
    async retry() {
      const runs = [];
      for (const rec of book.all()) {
        const confirmed = rec.usernameKey === rec.key ? rec.username : "";
        const names = new Set([rec.claimed, confirmed ? "" : rec.username]);
        if (confirmed && now() - (rec.checkedAt || 0) >= RECHECK_MS) names.add(confirmed);
        else names.delete(confirmed);
        for (const name of names) {
          if (name) runs.push(check(rec.nodeId, name, { background: true }));
        }
      }
      await Promise.all(runs);
    },
    /** A message to this contact did not arrive: the name may not be theirs any more. */
    async failed(id) {
      const slot = idHex(id);
      const name = inboxName(id);
      if (!name || now() - (failedAt.get(slot) || book.get(id).checkedAt || 0) < FAILED_GAP_MS) return;
      failedAt.set(slot, now());
      await check(id, name);
    },
    /** Where a message to this contact goes, and the key it is sealed to. */
    route(id) {
      return { username: inboxName(id), key: book.get(id)?.key || "" };
    },
    /** The same, after a first check of their username that may still be running. */
    async routeWhenChecked(id) {
      if (!inboxName(id)) {
        const claim = claims.get(idHex(id));
        if (claim) await note(id, claim);
        await pending.get(idHex(id));
      }
      return this.route(id);
    }
  };
}
