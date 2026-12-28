// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/** Which packets may change or remove stored messages. */
import { verifyCallHeader } from "../crypto/doubleRatchet.js";
import { canonicalId, certifies, idHex, isShortId, sameId } from "../crypto/peerKeyPolicy.js";
import { ownPacketId } from "./oldAddress.js";
import { checkReceipt } from "./messageChanges.js";

const threadIsWith = (threadId, src) => String(threadId).startsWith("dm_") && idHex(threadId.slice(3)) === idHex(src);

/**
 * CHAT_ACK and CHAT_READ. Only who a private message went to can confirm it, and a signature that is there must be
 * right. A private message is marked read only by a receipt with a proof (docs/PROTOCOL.md section 9.3), and a
 * contact who has proved one is not believed without it. Phones and web apps of 2.4.9 send none: delivered at most.
 * [contactId]: whose packet it is, if that contact uses an old address. `provers`: the keys that have proved one.
 */
export async function applyReceipt(messages, pkt, contactKey, contactId = "", { myPrivB64 = "", provers = new Set() } = {}) {
  const src = contactId || String(pkt.srcNodeId || pkt.srcId || "").trim();
  if ((pkt.sig || pkt.headerSig) && contactKey && !(await verifyCallHeader(contactKey, pkt))) return false;
  const target = ownPacketId(pkt.payload);
  let changed = false;
  for (const m of messages) {
    if (!m.isSelf || m.packetId !== target) continue;
    const isPrivate = String(m.threadId).startsWith("dm_");
    if (isPrivate && !threadIsWith(m.threadId, src)) continue;
    let proven = false;
    if (isPrivate) {
      // Only the key the message was written to can have read it, also if the contact's key was replaced since.
      const key = m.toKey || contactKey || "";
      const check = await checkReceipt(m, pkt, key, myPrivB64);
      if (check === null || (check === false && (provers.has(key) || provers.has(contactKey)))) continue;
      proven = check === true;
      if (proven) provers.add(key);
    }
    const next = m.deliveryStatus === "READ" || (proven && pkt.type === "CHAT_READ") ? "READ" : "RECEIVED";
    if (m.deliveryStatus !== next) {
      m.deliveryStatus = next;
      changed = true;
    }
  }
  return changed;
}

/**
 * CHAT_DELETE. Taken only when it is signed, for this source ID, by the key that sent the message, and only for the
 * contact's own message in the private chat with them. Returns the messages that remain.
 */
export async function applyDelete(messages, pkt, contactId = "") {
  const src = String(pkt.srcNodeId || pkt.srcId || "").trim();
  // I may have it under the ID of either copy.
  const target = ownPacketId(pkt.payload);
  const ep = String(pkt.ep || "").trim();
  if (!src || (ep && !sameId(ep, src))) return messages;
  const remaining = [];
  for (const m of messages) {
    // What was unsent stays as that: removed, a copy of it would be shown again.
    const proven = !m.isSelf && !m.unsent && ownPacketId(m.packetId) === target && m.fromKey &&
      threadIsWith(m.threadId, contactId || src) && (await verifyCallHeader(m.fromKey, pkt));
    if (!proven) remaining.push(m);
  }
  return remaining;
}

/**
 * Moves a private chat, with its waiting messages, to the contact's new ID. Each message keeps the key it was written
 * to (`toKey`). An old key that proved the change hands its messages on to the new one. Messages from an ID of four
 * characters, which anyone can take, stay bound to their key (see resendTargets).
 */
export function moveChat(messages, oldId, newId, { oldKey = "", newKey = "" } = {}) {
  for (const m of messages) {
    if (!threadIsWith(m.threadId, oldId)) continue;
    if (m.isSelf && isShortId(oldId)) m.fromShortId = true;
    if (m.toKey && m.toKey === oldKey) m.toKey = newKey;
    m.threadId = `dm_${newId}`;
    if (m.outPkt) m.outPkt.dstNodeId = newId;
  }
}

/**
 * My messages that may be encrypted again to [key] for the contact [id]: the one a resync names, or the last ones
 * without a receipt. The text of a message goes only to a key that its chat's ID is made from, or to the very key it
 * was written to. For an ID of four characters only the second counts, also after the chat has moved to a long ID.
 */
export async function resendTargets(messages, id, key, failedId = "") {
  const proven = await certifies(id, key);
  const target = ownPacketId(failedId);
  return messages.filter((m) =>
    m.isSelf && !m.unsent && threadIsWith(m.threadId, id) && ((proven && !m.fromShortId) || (Boolean(key) && m.toKey === key)) &&
    (target ? m.packetId === target : m.deliveryStatus !== "RECEIVED" && m.deliveryStatus !== "READ")
  ).slice(-3);
}

/** Whether there is a private chat with this ID, apart from lines the app wrote itself. */
export function hasMessages(messages, id) {
  return messages.some((m) => !m.system && threadIsWith(m.threadId, id));
}

/** Whether I wrote to this ID. A chat that only a stranger wrote in makes them no contact. */
export function wroteTo(messages, id) {
  return messages.some((m) => m.isSelf && !m.system && threadIsWith(m.threadId, id));
}

/** Chats saved under another spelling of an ID go on under the one spelling. */
export function canonicalThreads(messages) {
  for (const m of messages) {
    if (String(m.threadId).startsWith("dm_")) m.threadId = `dm_${canonicalId(m.threadId.slice(3))}`;
    if (m.outPkt?.dstNodeId && m.threadId !== "channel_primary") m.outPkt.dstNodeId = canonicalId(m.outPkt.dstNodeId);
  }
}

/** Whether any stored message has to do with this contact, so that its key should not be dropped. */
export function hasContact(messages, rec) {
  return messages.some((m) => threadIsWith(m.threadId, rec.nodeId) || (Boolean(rec.key) && m.fromKey === rec.key));
}

/** Saved private chats whose contact is not known in this visit: they stay readable. */
export function unlistedThreads(messages, listed) {
  return [...new Set(messages.map((m) => m.threadId))].filter((id) => String(id).startsWith("dm_") && !listed.includes(id));
}

const MAX_PER_KIND = 400;

/** Keeps the newest messages, private chats and the channel apart, so that channel traffic drops no private chat. */
export function trimMessages(messages) {
  for (const isPrivate of [true, false]) {
    const ofKind = (m) => String(m.threadId).startsWith("dm_") === isPrivate;
    let over = messages.filter(ofKind).length - MAX_PER_KIND;
    for (let i = 0; over > 0; i++) {
      if (!ofKind(messages[i])) continue;
      messages.splice(i--, 1);
      over--;
    }
  }
  return messages;
}
