// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/** What an incoming packet may do to a contact, decided before anything is changed. */
import { parseKeyAnnouncePayload, verifyCallHeader, verifySignedPreKey } from "../crypto/doubleRatchet.js";
import { certifies, isKeyInUse, isValidPublicKey } from "../crypto/peerKeyPolicy.js";

/** A signature proves who holds a key only while it is fresh: an old packet must not bring an old key back. */
const KEY_PROOF_MAX_AGE_MS = 10 * 60 * 1000;

export const SIGNED_CALL_TYPES = new Set([
  "CALL_RING", "CALL_RINGING", "CALL_ACCEPT", "CALL_ACCEPT_ACK", "CALL_DECLINE", "CALL_END", "CALL_BUSY",
  "WEBRTC_SIGNAL", "RTC_OFFER", "RTC_ANSWER", "RTC_ICE"
]);

/** The signature covers `ep` when it is set, and then says nothing about the source ID itself. */
export function coversSource(pkt, src) {
  const ep = String(pkt.ep || pkt.srcEphemeralId || "").trim();
  return !ep || ep === src;
}

export async function announcedKey(pkt) {
  const attached = String(pkt.publicKeyBase64 || pkt.senderPubKey || pkt.pk || "").trim();
  const key = pkt.type === "KEY_ANNOUNCE"
    ? String(parseKeyAnnouncePayload(pkt.payload || "", attached)?.identityPublicKeyBase64 || "").trim()
    : attached;
  return key && (await isValidPublicKey(key)) ? key : "";
}

/** Whether a packet's signature is recent enough to show who holds the key now. */
export function isFresh(pkt, now = Date.now()) {
  return Math.abs(now - Number(pkt.timestamp ?? pkt.ts ?? 0)) <= KEY_PROOF_MAX_AGE_MS;
}

/**
 * Offers the packet's key to the book. Result:
 *  drop          nothing may be done with the packet
 *  trusted       it may update the contact's name, username and position
 *  signed        it is signed, for this source ID, with the key now in use for the contact
 *  confirmed     for an SOS: it is from who it says
 *  proofKey      the key that verified a confirmed SOS or its clear
 *  notice        "changed", "waiting", "refused" or ""
 */
export async function admitPacket(pkt, book, now = Date.now()) {
  const src = String(pkt.srcNodeId || pkt.srcId || "").trim();
  const known = book.get(src)?.key || "";
  const attached = await announcedKey(pkt);
  const covers = coversSource(pkt, src);
  const signedByKnown = Boolean(known) && (await verifyCallHeader(known, pkt));
  const signedByAttached = attached === known ? signedByKnown : Boolean(attached) && (await verifyCallHeader(attached, pkt));
  const proven = covers && isFresh(pkt, now) && signedByAttached;
  // A clear is judged like an SOS: it never changes a key, and counts only from who it says.
  const isSos = pkt.type === "SOS" || pkt.type === "SOS_CLEAR";
  const result = { src, drop: false, trusted: false, signed: false, confirmed: false, notice: "", decision: null };
  let offered = null;

  if (isSos) {
    // An SOS always shows. It brings a first key, or the one that matches the ID. It never changes another key.
    result.confirmed = signedByKnown;
    if (!signedByKnown && signedByAttached) {
      const certified = await certifies(src, attached);
      if (certified || (covers && !known)) {
        offered = await book.offer(src, attached);
        result.confirmed = offered.decision === "ACCEPT";
      }
    }
    if (result.confirmed) result.proofKey = signedByKnown ? known : attached;
  } else {
    if (SIGNED_CALL_TYPES.has(pkt.type) && !signedByKnown &&
        !(signedByAttached && (covers || (await certifies(src, attached))))) {
      return { ...result, drop: true };
    }
    if (attached) offered = await book.offer(src, attached, { proven });
    if (SIGNED_CALL_TYPES.has(pkt.type) && !signedByKnown && !isKeyInUse(offered?.decision)) {
      return { ...result, drop: true };
    }
  }

  const inUse = book.get(src)?.key || "";
  const refused = offered?.decision === "REJECT" || offered?.decision === "HOLD_PENDING";
  if (offered) {
    result.decision = offered.decision;
    if (offered.decision === "HOLD_PENDING") result.notice = offered.newlyWaiting ? "waiting" : "";
    else if (offered.decision === "REJECT") result.notice = "refused";
    else if (offered.before && offered.before !== offered.key) result.notice = "changed";
  }
  if (refused && !isSos && (await certifies(src, inUse))) return { ...result, drop: true };
  result.trusted = !refused && (!isSos || result.confirmed);
  result.signed = covers && Boolean(inUse) &&
    ((inUse === known && signedByKnown) || (inUse === attached && signedByAttached));
  return result;
}

/** The new contact entry after an admitted packet. The username is not taken from here: see contacts.js. */
export function describePeer(prev, pkt, gate) {
  if (!gate.trusted) return prev;
  return {
    ...prev,
    callsign: pkt.srcCallsign || prev.callsign || gate.src,
    lat: typeof pkt.lat === "number" ? pkt.lat : prev.lat,
    lon: typeof pkt.lng === "number" ? pkt.lng : prev.lon
  };
}

/** Saves the signed prekey of a KEY_ANNOUNCE, only if it is for the key in use and really signed with it. */
export async function takeSignedPreKey(pkt, book, src = String(pkt.srcNodeId || pkt.srcId || "").trim()) {
  const parsed = parseKeyAnnouncePayload(pkt.payload || "", pkt.senderPubKey || pkt.pk || "");
  const key = book.get(src)?.key;
  if (!key || parsed?.identityPublicKeyBase64 !== key) return;
  const ok = await verifySignedPreKey(key, parsed.spkId, parsed.spkPublicKeyBase64, parsed.spkSignatureBase64);
  if (ok) {
    book.describe(src, { spkId: parsed.spkId, spkPub: parsed.spkPublicKeyBase64, spkSig: parsed.spkSignatureBase64 });
  }
}

/** True at most once a minute per contact: an unsigned packet must not be able to keep breaking a chat. */
export function createSessionResetLimiter(intervalMs = 60 * 1000) {
  const last = new Map();
  return (id, now = Date.now()) => {
    const before = last.get(id);
    if (before !== undefined && now - before >= 0 && now - before < intervalMs) return false;
    last.set(id, now);
    return true;
  };
}
