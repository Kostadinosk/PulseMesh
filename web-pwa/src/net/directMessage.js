// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/** Opens a direct message with the contact's key. A key that only comes attached counts only if it opens it. */
import {
  DM_PREFIX_ECDH,
  DR_PREFIX,
  DR_PREFIX_V3,
  decryptDmEcdh,
  doubleRatchetDecrypt,
  doubleRatchetDecryptV3,
  ecdhSharedBits,
  initDoubleRatchetResponder,
  tryHealResponderAndDecrypt
} from "../crypto/doubleRatchet.js";
import { certifies, isKeyInUse, isValidPublicKey } from "../crypto/peerKeyPolicy.js";

async function openWith(peerKey, session, text, { sessionId, myPrivB64, myPubB64, resolveSpk }) {
  try {
    if (text.startsWith(DR_PREFIX_V3)) {
      return await doubleRatchetDecryptV3({
        peerId: sessionId,
        existingSession: session,
        payload: text,
        localIdentityPrivB64: myPrivB64,
        acceptedPeerIdentityPubs: [peerKey],
        resolveLocalSignedPreKey: resolveSpk
      });
    }
    if (text.startsWith(DR_PREFIX)) {
      let sess = session;
      if (!sess) {
        sess = await initDoubleRatchetResponder(sessionId, await ecdhSharedBits(myPrivB64, peerKey), myPrivB64, myPubB64);
      }
      // Self-healing when both sides started at once, or the contact reinstalled.
      return (await doubleRatchetDecrypt(sess, text)) ||
        (await tryHealResponderAndDecrypt(sessionId, text, myPrivB64, myPubB64, peerKey));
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
 * `altSessionId`: a session with the same contact under its other ID, tried when there is none under this one.
 * `via`: a long source ID that its key does not prove. Only that key opens the message and nothing is saved for the ID.
 */
export async function openDirectMessage(pkt, { book, sessions, sessionId, altSessionId = "", via = null, ...me }) {
  const text = String(pkt.payload || "");
  if (![DR_PREFIX_V3, DR_PREFIX, DM_PREFIX_ECDH].some((p) => text.startsWith(p)) || !me.myPrivB64) return { ignore: true };
  const src = String(pkt.srcNodeId || pkt.srcId || "").trim();
  const attached = String(pkt.senderPubKey || pkt.pk || "").trim();
  const options = { sessionId, ...me };
  const session = sessions.get(sessionId) || sessions.get(altSessionId) || null;
  if (via) {
    const opened = await openWith(via.key, session, text, options);
    return opened ? done(opened, via.key, "") : { failed: true };
  }
  const known = book.get(src);

  if (known?.key) {
    const opened = await openWith(known.key, session, text, options);
    if (opened) return done(opened, known.key, "");
    if (!attached || attached === known.key || known.verified || (await certifies(src, known.key))) return { failed: true };
  }
  if (!attached || !(await isValidPublicKey(attached))) return { failed: true };
  const opened = await openWith(attached, null, text, options);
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
