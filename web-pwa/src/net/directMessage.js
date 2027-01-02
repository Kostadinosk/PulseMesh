// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/** Opens a direct message with the contact's key. A key that only comes attached counts only if it opens it. */
import {
  DM_PREFIX_ECDH,
  DR_PREFIX,
  DR_PREFIX_V3,
  bytesToB64,
  decryptDmEcdh,
  doubleRatchetDecrypt,
  doubleRatchetDecryptV3,
  sha256Bytes,
  tryHealResponderAndDecrypt
} from "../crypto/doubleRatchet.js";
import { certifies, isKeyInUse, isValidPublicKey } from "../crypto/peerKeyPolicy.js";
import { ownPacketId } from "./oldAddress.js";

/** `known`: the sessions there are with this contact. A new one is made only if none of them opens the message. */
async function openWith(peerKey, known, text, { sessionId, myPrivB64, myPubB64, resolveSpk }) {
  try {
    if (text.startsWith(DR_PREFIX_V3)) {
      const open = (session, resolve) => doubleRatchetDecryptV3({
        peerId: sessionId,
        existingSession: session,
        payload: text,
        localIdentityPrivB64: myPrivB64,
        acceptedPeerIdentityPubs: [peerKey],
        resolveLocalSignedPreKey: resolve
      });
      for (const session of known) {
        const opened = await open(session, null);
        if (opened) return opened;
      }
      return await open(known[0] || null, resolveSpk);
    }
    if (text.startsWith(DR_PREFIX)) {
      for (const session of known) {
        const opened = await doubleRatchetDecrypt(session, text);
        if (opened) return opened;
      }
      // The first message of a session, also when both sides started at once or the contact reinstalled.
      return await tryHealResponderAndDecrypt(sessionId, text, myPrivB64, myPubB64, peerKey);
    }
    const plain = await decryptDmEcdh(text, myPrivB64, peerKey);
    if (plain.startsWith("[Key Exchange Pending") || plain.startsWith("[E2EE DM - Key Exchange") ||
        plain.startsWith("[Encrypted / Key Verification")) {
      return null;
    }
    return { plaintext: plain, session: null, legacy: true };
  } catch {
    return null;
  }
}

/**
 * Returns { text, legacy, key, notice } when the message opens, { failed: true } when it does not, and
 * { ignore: true } for something that is no direct message at all.
 * `altSessionId`: a session with the same contact under its other ID, tried when the one under this ID does not open it.
 * `via`: a long source ID that its key does not prove. Only that key opens the message and nothing is saved for the ID.
 */
export async function openDirectMessage(pkt, { book, sessions, sessionId, altSessionId = "", via = null, ...me }) {
  const text = String(pkt.payload || "");
  if (![DR_PREFIX_V3, DR_PREFIX, DM_PREFIX_ECDH].some((p) => text.startsWith(p)) || !me.myPrivB64) return { ignore: true };
  const src = String(pkt.srcNodeId || pkt.srcId || "").trim();
  const attached = String(pkt.senderPubKey || pkt.pk || "").trim();
  const options = { sessionId, ...me };
  const saved = [sessions.get(sessionId), sessions.get(altSessionId)].filter(Boolean);
  if (via) {
    const opened = await openWith(via.key, saved, text, options);
    return opened ? done(opened, via.key, "") : { failed: true };
  }
  const known = book.get(src);

  if (known?.key) {
    const opened = await openWith(known.key, saved, text, options);
    if (opened) return done(opened, known.key, "");
    if (!attached || attached === known.key || known.verified || (await certifies(src, known.key))) return { failed: true };
  }
  if (!attached || !(await isValidPublicKey(attached))) return { failed: true };
  const opened = await openWith(attached, [], text, options);
  if (!opened) return { failed: true };
  const offer = await book.offer(src, attached, { proven: true });
  if (!isKeyInUse(offer.decision)) return { failed: true };
  return done(opened, attached, offer.before && offer.before !== attached ? "changed" : "");

  function done(result, key, notice) {
    if (result.session) sessions.set(sessionId, result.session);
    else if (notice) sessions.delete(sessionId);
    return { text: result.plaintext, legacy: Boolean(result.legacy), key, notice };
  }
}

/** The stored message from the owner of [key] that [pkt] brings once more, as another copy or sent again. */
const shownBefore = (messages, pkt, key) => messages.filter((m) =>
  !m.isSelf && Boolean(key) && m.fromKey === key && ownPacketId(m.packetId) === ownPacketId(pkt.packetId));

/**
 * openDirectMessage for a message that may arrive more than once: both copies for a contact with two addresses end up
 * in one inbox. `again` is the stored message it repeats, which is confirmed but not shown a second time. The same
 * ciphertext is not opened again, because that would replace the session. One that was encrypted again is, so that
 * its new session is used; it then also has the fields of an opened message.
 *
 * Only messages in [messages] count, so one that did not open can be sent again, and only those written with the
 * sender's own key, so nobody else can use up a packet ID. `wire`: to be stored with the message.
 */
export async function openOnce(pkt, { messages, ...options }) {
  if (!pkt.packetId) return openDirectMessage(pkt, options);
  const src = String(pkt.srcNodeId || pkt.srcId || "").trim();
  const wire = bytesToB64((await sha256Bytes(new TextEncoder().encode(String(pkt.payload || "").trim()))).slice(0, 12));
  const sameCopy = () => shownBefore(messages(), pkt, options.via?.key || options.book.get(src)?.key).find((m) => m.wire === wire);
  const first = sameCopy();
  if (first) return { again: first };
  const opened = await openDirectMessage(pkt, options);
  // Asked once more: the other copy may have been shown in the meantime.
  const again = opened.failed ? sameCopy()
    : shownBefore(messages(), pkt, opened.key).find((m) => m.wire === wire || m.text === opened.text || m.unsent || m.editedAt);
  if (opened.failed) return again ? { again } : opened;
  return { ...opened, wire, ...(again ? { again } : {}) };
}
