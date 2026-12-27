// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * Who the contacts are and where messages to them go. A username in a packet is only a claim: nothing covers it, so
 * it is used for routing only after the relay's record under that name carries the contact's saved key and is signed
 * with it. A confirmed username is replaced only by another confirmed one.
 */
import { normalizeInboxUsername, verifyEcSignature } from "../crypto/doubleRatchet.js";
import { canonicalId, idHex } from "../crypto/peerKeyPolicy.js";
import { admitPacket, describePeer } from "./peerGate.js";

const RETRY_ERROR_MS = 60 * 1000;
const RETRY_MISMATCH_MS = 10 * 60 * 1000;
/** Names are free to invent, so lookups for one contact are limited (the relay limits them too). */
const LOOKUPS_PER_MINUTE = 5;

export function createContacts({ book, peers = new Map(), lookup, canLookup = () => true, now = Date.now }) {
  const nextTry = new Map();
  const recent = new Map();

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

  async function confirm(id, name) {
    const key = book.get(id)?.key;
    if (!key || !canLookup()) return;
    const attempt = `${idHex(id)}|${name}|${key}`;
    if (now() < (nextTry.get(attempt) || 0)) return;
    const lookups = (recent.get(idHex(id)) || []).filter((t) => now() - t < 60 * 1000);
    if (lookups.length >= LOOKUPS_PER_MINUTE) return;
    recent.set(idHex(id), [...lookups, now()]);
    if (nextTry.size >= 1000) nextTry.clear();
    // Set before waiting, so that one lookup runs at a time.
    nextTry.set(attempt, now() + RETRY_ERROR_MS);
    let record = null;
    try {
      record = await lookup(name);
    } catch {
      return;
    }
    if (!record) return;
    const claim = `PM_CLAIM_V2|${record.username}|${record.nodeId}|${key}|${record.claimedAt}`;
    const matches = normalizeInboxUsername(record.username) === name &&
      String(record.publicKeyBase64 || "").trim() === key &&
      (await verifyEcSignature(key, claim, record.sig || ""));
    if (!matches) {
      nextTry.set(attempt, now() + RETRY_MISMATCH_MS);
      return;
    }
    // The key can have changed while the relay answered.
    if (book.get(id)?.key !== key) return;
    book.describe(id, { username: name, usernameKey: key, claimed: name });
    if (peers.has(idHex(id))) view(id);
  }

  /** Remembers a username that someone gave for this contact and checks it. */
  async function note(id, rawName) {
    const name = normalizeInboxUsername(rawName);
    if (name.length < 3 || !book.get(id)?.key) return;
    book.describe(id, { claimed: name });
    if (inboxName(id) !== name) await confirm(id, name);
  }

  return {
    view,
    inboxName,
    note,
    /**
     * An incoming packet: decides what it may do and updates the contact. `confirming` settles when a username it
     * brought has been checked; nothing has to wait for it.
     */
    async receive(pkt) {
      const src = String(pkt.srcNodeId || pkt.srcId || "").trim();
      const gate = await admitPacket(pkt, book);
      let confirming = Promise.resolve();
      if (gate.drop) return { gate, confirming };
      if (gate.trusted) {
        view(src, describePeer(peers.get(idHex(src)) || { callsign: book.get(src)?.callsign }, pkt, gate));
        confirming = note(src, pkt.su || pkt.srcUsername || "");
      } else if (peers.has(idHex(src))) {
        view(src);
      }
      return { gate, confirming };
    },
    /** Tries the names that are still unchecked, also those saved by an earlier visit. */
    async retry() {
      for (const rec of book.all()) {
        const confirmed = rec.usernameKey === rec.key ? rec.username : "";
        for (const name of new Set([rec.claimed, confirmed ? "" : rec.username])) {
          if (name && name !== confirmed) await confirm(rec.nodeId, name);
        }
      }
    },
    /** Where a message to this contact goes, and the key it is sealed to. */
    route(id) {
      return { username: inboxName(id), key: book.get(id)?.key || "" };
    }
  };
}
