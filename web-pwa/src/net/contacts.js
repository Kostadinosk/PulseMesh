// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * Who the contacts are and where messages to them go. A username in a packet is only a claim: nothing covers it, so
 * it is used for routing only after the relay's record under that name carries the contact's saved key and is signed
 * with it. A confirmed username is replaced only by another confirmed one with a newer claim, and it is checked
 * again from time to time, because a name can pass to someone else.
 *
 * A chat under an ID that no key proves (one an older phone made from its username) is never moved and nothing is
 * sent from it: whoever holds that name now would get it. What arrives from such an ID, proven by a key, belongs to
 * the contact with the ID of that key: a chat of its own (oldAddress.js).
 */
import { normalizeInboxUsername, sha256Bytes, verifyCallHeader, verifyEcSignature } from "../crypto/doubleRatchet.js";
import {
  canonicalId, certifies, deriveNodeId, idHex, isKeyInUse, isShortId, isValidPublicKey
} from "../crypto/peerKeyPolicy.js";
import { deliveryState } from "./oldAddress.js";
import { SIGNED_CALL_TYPES, admitPacket, announcedKey, coversSource, describePeer, isFresh } from "./peerGate.js";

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
 * Lookups per minute. Names are free to invent and packets cost their sender nothing, so each kind of lookup may
 * only fill so much: a kind counts its own and the lesser ones, and the rest is kept for the ones above it.
 * stranger: a name a packet gave for a contact without a chat, also when the app answers that packet by itself.
 * background: rechecks and retries for contacts with a chat. chat: a packet from such a contact, or a message the user
 * wrote. user: another action of the user, or a recheck after a failed delivery.
 */
const ALLOWED = { stranger: 10, background: 20, chat: 40, user: 60 };
/** For one contact, except for the user's own actions. */
const PER_CONTACT = 5;
/** Without a key in the packet, only these are taken from an old address: they name a message of the chat. */
const NAMES_A_MESSAGE = new Set(["CHAT_ACK", "CHAT_READ", "CHAT_DELETE"]);

/** The ID an Android phone up to 2.4.9 put into its username record: made from the name, while it ran under its key's. */
async function idFromName(name) {
  const hash = await sha256Bytes(new TextEncoder().encode(name.toUpperCase()));
  return Array.from(hash.slice(0, 8), (b) => b.toString(16).padStart(2, "0")).join("").toUpperCase();
}
const isMadeFrom = async (id, name) => name.length >= 3 && idHex(id) === (await idFromName(name));

const claimVerifies = (record, key) => verifyEcSignature(
  key, `PM_CLAIM_V2|${record.username}|${record.nodeId}|${key}|${record.claimedAt}`, record.sig || ""
);

export function createContacts({
  book, peers = new Map(), lookup, canLookup = () => true, now = Date.now,
  // Whether the user wrote to this ID, and whether there are any saved messages with it.
  hasChat = () => false, hasMessages = hasChat,
  onOldAddress = () => {}, onRoute = () => {}
}) {
  const nextTry = new Map();
  const misses = new Map();
  const claims = new Map();
  const pending = new Map();
  const failedAt = new Map();
  /** Contact -> the old address it just proved, until its username record has been looked at. */
  const candidates = new Map();
  /** Long IDs heard with a key that does not prove them. */
  const unproven = new Set();
  let lookups = [];

  const delivery = (id) => deliveryState(canonicalId(id), book.get(id), Boolean(inboxName(id)));

  /** Runs a change to a contact and reports it if messages now go elsewhere. */
  function changing(id, change) {
    const before = JSON.stringify(delivery(id));
    change();
    if (JSON.stringify(delivery(id)) !== before) onRoute(canonicalId(id));
  }

  /** Takes the old address a contact proved, unless the record under its confirmed name says otherwise. */
  function settle(id) {
    const from = candidates.get(idHex(id));
    if (!from || (inboxName(id) && book.get(id).madeUp !== from)) return;
    candidates.delete(idHex(id));
    changing(id, () => book.set(id, { provenAs: from, heardAs: "old" }));
  }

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

  function mayLookUp(slot, tier) {
    lookups = lookups.filter((l) => now() - l.at < MINUTE);
    return lookups.length < ALLOWED.user &&
      (tier === "user" || lookups.filter((l) => l.slot === slot).length < PER_CONTACT) &&
      lookups.filter((l) => ALLOWED[l.tier] <= ALLOWED[tier]).length < ALLOWED[tier];
  }

  function miss(attempt, firstWait) {
    const count = (misses.get(attempt) || 0) + 1;
    misses.set(attempt, count);
    nextTry.set(attempt, now() + Math.min(firstWait * 2 ** (count - 1), RETRY_MAX_MS));
  }

  /**
   * The ID in a record, if it is the one made from the record's name: a chat saved there is under an address that no
   * key proves, and the contact may still run under it.
   */
  async function madeUpId(name, key, record) {
    const old = record.nodeId;
    if (isShortId(old) || (await certifies(old, key)) || !(await isMadeFrom(old, name))) return "";
    return canonicalId(old);
  }

  /** What the relay's record under `name` (or its absence) means for this contact. */
  async function apply(id, name, key, record, { chosen = false } = {}) {
    const attempt = `${idHex(id)}|${name}|${key}`;
    const holdsKey = String(record?.publicKeyBase64 || "").trim() === key;
    const good = holdsKey && normalizeInboxUsername(record.username) === name && (await claimVerifies(record, key));
    const madeUp = good && (await certifies(id, key)) ? await madeUpId(name, key, record) : "";
    // Their app has published the ID of its key, so it runs under that one.
    const published = good && !madeUp && (await certifies(record.nodeId, key));
    // The key can have changed while this was checked.
    if (book.get(id)?.key !== key) return;
    const current = inboxName(id);
    if (!good) {
      // Gone, or someone else's now: no longer a way to this contact.
      if (current === name && (!record || !holdsKey)) changing(id, () => book.unconfirm(id));
      miss(attempt, record ? RETRY_MISMATCH_MS : RETRY_MISSING_MS);
    } else {
      const claimedAt = Number(record.claimedAt) || 1;
      // A packet can repeat an earlier name of the same contact: only a newer claim replaces.
      if (!chosen && current && current !== name && claimedAt <= (book.get(id).nameClaimedAt || 0)) {
        miss(attempt, RETRY_MISMATCH_MS);
      } else {
        misses.delete(attempt);
        changing(id, () => {
          book.describe(id, {
            username: name, usernameKey: key, claimed: name, nameClaimedAt: claimedAt, checkedAt: now()
          });
          book.set(id, { madeUp, ...(published ? { provenAs: "", heardAs: "key" } : {}) });
        });
        if (published) candidates.delete(idHex(id));
        settle(id);
      }
      if (madeUp) {
        book.markOld(madeUp, name);
        onOldAddress(madeUp);
      }
    }
    if (peers.has(idHex(id))) view(id);
  }

  /** Looks `name` up for this contact, if it is time to and the limits allow. */
  function check(id, name, { tier = hasChat(id) ? "chat" : "stranger" } = {}) {
    const slot = idHex(id);
    const key = book.get(id)?.key;
    const attempt = `${slot}|${name}|${key}`;
    if (!key || !canLookup() || now() < (nextTry.get(attempt) || 0) || !mayLookUp(slot, tier)) {
      return pending.get(slot) || Promise.resolve();
    }
    lookups.push({ slot, tier, at: now() });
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
  async function note(id, rawName, { byUser = false, written = false } = {}) {
    const kind = byUser ? { tier: "user" } : written ? { tier: "chat" } : {};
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
      await check(id, current, kind);
      if (inboxName(id) && !book.get(id)?.nameClaimedAt) return;
    }
    await check(id, name, kind);
  }

  function noteUnproven(id) {
    if (unproven.size >= 1000) unproven.clear();
    unproven.add(idHex(id));
  }

  /** [key] was just proven by whoever writes from the old address [from]: a contact under the ID of the key. */
  function provenFrom(id, from, key, claim) {
    candidates.set(idHex(id), canonicalId(from));
    settle(id);
    // One contact, not two. A saved chat under the old address stays in the list by itself.
    peers.delete(idHex(from));
    return (async () => {
      // The name is confirmed, but by a record that did not name this address when it was read.
      const again = claim && inboxName(id) === claim && book.get(id).madeUp !== canonicalId(from) &&
        (await isMadeFrom(from, claim));
      await (again ? check(id, claim) : note(id, claim));
    })();
  }

  /** Heard under the ID of its key. Only a signature, which cannot be forged, ends the use of an old address. */
  function heardUnderKey(id, proven) {
    candidates.delete(idHex(id));
    changing(id, () => book.set(id, { heardAs: "key", ...(proven ? { provenAs: "" } : {}) }));
  }

  const sessionUnder = (from, id) => `${idHex(from)}:${idHex(id)}`;

  /**
   * A packet from a long ID that its key does not prove. Returns null if the rules for all other packets apply, and
   * otherwise what receive() returns, with the contact of the key as `id` if the packet is that contact's.
   */
  async function receiveFromOldAddress(pkt, src, claim) {
    if (isShortId(src)) return null;
    const known = book.get(src);
    if (known?.key && (await certifies(src, known.key))) return null;
    const attached = await announcedKey(pkt);
    if (attached ? await certifies(src, attached) : false) return null;
    // A contact the user verified under this ID: another key waits for the user, as everywhere.
    if (known?.verified && attached && attached !== known.key) return null;
    if (attached) noteUnproven(src);
    const from = canonicalId(src);
    const covers = coversSource(pkt, src);

    if (!attached && NAMES_A_MESSAGE.has(pkt.type)) {
      const users = book.all().filter((rec) => delivery(rec.nodeId).destinations.includes(from) && rec.nodeId !== from);
      if (users.length !== 1) return null;
      const signed = covers && (await verifyCallHeader(users[0].key, pkt));
      const gate = { src, drop: false, trusted: false, signed, confirmed: false, notice: "", decision: null };
      return { gate, id: users[0].nodeId, sessionId: "", confirming: Promise.resolve() };
    }
    const key = attached || (pkt.type === "E2EE_DM" ? known?.key : "");
    if (!key || pkt.type === "NODE_REPLACED") return null;

    const id = await deriveNodeId(key);
    const rec = book.get(id);
    const related = rec?.key === key && (rec.provenAs === from || rec.madeUp === from);
    const signed = covers && (await verifyCallHeader(key, pkt));
    const proven = signed && isFresh(pkt);
    const via = { key };
    const sessions = { sessionId: sessionUnder(src, id), altSessionId: idHex(id) };
    const gate = { src, drop: false, trusted: false, signed, confirmed: false, notice: "", decision: null };
    if (!related && !proven) {
      // A direct message can still prove its key by opening with it: see opened().
      return pkt.type === "E2EE_DM" ? { gate, id: from, via, ...sessions, confirming: Promise.resolve() } : null;
    }
    if (SIGNED_CALL_TYPES.has(pkt.type) && !signed) {
      return { gate: { ...gate, drop: true }, id, via, ...sessions, confirming: Promise.resolve() };
    }
    gate.decision = (await book.offer(id, key)).decision;
    gate.confirmed = pkt.type === "SOS" && signed && (!known?.key || known.key === key);
    gate.trusted = pkt.type !== "SOS" || gate.confirmed;
    if (gate.trusted) view(id, describePeer(peers.get(idHex(id)) || { callsign: rec?.callsign }, pkt, { ...gate, src: id }));
    let confirming;
    if (proven) {
      confirming = provenFrom(id, src, key, claim);
    } else {
      // Not proven: enough to doubt where the contact is, not to send anything there.
      if (!rec.provenAs) changing(id, () => book.set(id, { heardAs: "old" }));
      confirming = note(id, claim);
    }
    return { gate, id, via, ...sessions, confirming };
  }

  return {
    view,
    inboxName,
    note,
    delivery,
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
      // The name the record's ID goes by is taken over only if it is the same key's.
      const same = book.get(record.nodeId)?.key === key ? peers.get(idHex(record.nodeId))?.callsign : "";
      const callsign = peers.get(idHex(id))?.callsign || same || record.displayName || `@${record.username}`;
      view(id, { callsign });
      if (taken && signed) {
        await apply(id, normalizeInboxUsername(record.username), key, record, { chosen: true });
      }
      return { id: canonicalId(id), offer, taken };
    },
    /**
     * An incoming packet: decides what it may do and updates the contact. `id` is the contact it is from, which for
     * one that uses an old address is not its source ID. `via` and the session IDs are for openDirectMessage.
     * `confirming` settles when a username it brought has been checked; nothing has to wait for it.
     */
    async receive(pkt) {
      const src = String(pkt.srcNodeId || pkt.srcId || "").trim();
      const claim = normalizeInboxUsername(pkt.su || pkt.srcUsername || "");
      const old = await receiveFromOldAddress(pkt, src, claim);
      if (old) {
        if (claim.length >= 3) claims.set(idHex(old.id), claim);
        return old;
      }
      const gate = await admitPacket(pkt, book);
      const provenAs = book.get(src)?.provenAs;
      const from = {
        gate, id: canonicalId(src), sessionId: idHex(src), altSessionId: provenAs ? sessionUnder(provenAs, src) : ""
      };
      let confirming = Promise.resolve();
      if (gate.drop) return { ...from, confirming };
      // Kept also when the key is not saved yet: a first direct message saves it only once it has opened.
      if (claim.length >= 3) claims.set(idHex(src), claim);
      if (gate.trusted) {
        view(src, describePeer(peers.get(idHex(src)) || { callsign: book.get(src)?.callsign }, pkt, gate));
        if (!isShortId(src) && (await certifies(src, book.get(src)?.key))) {
          heardUnderKey(src, gate.signed && isFresh(pkt));
        }
        confirming = note(src, claim);
      } else if (peers.has(idHex(src))) {
        view(src);
      }
      return { ...from, confirming };
    },
    /** A direct message opened with [key]: whose it is, and in which chat it belongs. */
    async opened(pkt, key) {
      const src = String(pkt.srcNodeId || pkt.srcId || "").trim();
      const claim = normalizeInboxUsername(pkt.su || pkt.srcUsername || "");
      if (isShortId(src)) return { id: canonicalId(src), confirming: Promise.resolve() };
      if (await certifies(src, key)) {
        // Someone can repeat a first message, so this is no more than being heard.
        heardUnderKey(src, false);
        return { id: canonicalId(src), confirming: note(src, claim) };
      }
      const id = await deriveNodeId(key);
      await book.offer(id, key, { proven: true });
      view(id, { callsign: pkt.srcCallsign || peers.get(idHex(id))?.callsign || id });
      return { id, confirming: provenFrom(id, src, key, claim || claims.get(idHex(id)) || "") };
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
          const tier = hasChat(rec.nodeId) ? "background" : "stranger";
          if (name) runs.push(check(rec.nodeId, name, { tier }));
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
      await check(id, name, { tier: "user" });
    },
    /**
     * Whether anything may be sent to this ID. A long ID has to be proved by the saved key: without that it may be a
     * made-up one, under which whoever asks first gets to save a key. A saved chat without a key is not written from
     * either, until its contact is heard. A contact that writes from an old address without a record for it is not
     * written to at all: its app would ignore what is sent to its real ID.
     */
    async mayWrite(id) {
      if (!id || /^(ALL|BROADCAST)$/i.test(id) || isShortId(id)) return true;
      const key = book.get(id)?.key;
      if (key) return !delivery(id).blocked && certifies(id, key);
      return !book.oldName(id) && !unproven.has(idHex(id)) && !hasMessages(id);
    },
    /** The @username a chat under an old address was for, as far as a record showed it. */
    oldAddressName: (id) => book.oldName(id),
    /** The same, also from what packets claimed: only a name that this ID is made from. */
    async oldAddressHint(id) {
      const saved = book.oldName(id);
      if (saved) return saved;
      for (const name of [book.get(id)?.claimed, claims.get(idHex(id))]) {
        if (name && (await isMadeFrom(id, name))) return name;
      }
      return "";
    },
    /** The text that says, at the end of a chat, why nothing can be sent or whether it arrives, or "". */
    async addressLine(id) {
      if (await this.mayWrite(id)) return delivery(id).sure ? "" : "addressUnsure";
      if (delivery(id).blocked) return "addressUnproven";
      return (await this.oldAddressHint(id)) ? "oldAddress" : "oldAddressNoName";
    },
    /** The ratchet session with this contact belongs to the ID their app runs under. */
    sessionId(id) {
      const [first] = delivery(id).destinations;
      return first && idHex(first) !== idHex(id) ? sessionUnder(first, id) : idHex(id);
    },
    /** Where a message to this contact goes, and the key it is sealed to. */
    route(id) {
      return { username: inboxName(id), key: book.get(id)?.key || "" };
    },
    /**
     * The same, after a first check of their username that may still be running. `written`: the user wrote this
     * message. Anything the app answers by itself has no more right to a lookup than the packet it answers.
     */
    async routeWhenChecked(id, { written = false } = {}) {
      if (!inboxName(id)) {
        const claim = claims.get(idHex(id)) || book.get(id)?.claimed;
        if (claim) await note(id, claim, { written });
        await pending.get(idHex(id));
      }
      return this.route(id);
    }
  };
}
