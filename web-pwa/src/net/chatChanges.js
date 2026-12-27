// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/** Which packets may change or remove stored messages. */
import { verifyCallHeader } from "../crypto/doubleRatchet.js";
import { canonicalId, idHex, sameId } from "../crypto/peerKeyPolicy.js";

const threadIsWith = (threadId, src) => String(threadId).startsWith("dm_") && idHex(threadId.slice(3)) === idHex(src);

/**
 * CHAT_ACK and CHAT_READ. Only who a private message went to can confirm it, and a signature that is there must be
 * right. Phones and 2.4.9 web apps do not sign receipts, so an unsigned one from that ID still counts.
 */
export async function applyReceipt(messages, pkt, contactKey) {
  const src = String(pkt.srcNodeId || pkt.srcId || "").trim();
  if ((pkt.sig || pkt.headerSig) && contactKey && !(await verifyCallHeader(contactKey, pkt))) return false;
  const target = String(pkt.payload || "").trim();
  let changed = false;
  for (const m of messages) {
    if (!m.isSelf || m.packetId !== target) continue;
    if (String(m.threadId).startsWith("dm_") && !threadIsWith(m.threadId, src)) continue;
    const next = pkt.type === "CHAT_READ" ? "READ" : m.deliveryStatus === "READ" ? "READ" : "RECEIVED";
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
export async function applyDelete(messages, pkt) {
  const src = String(pkt.srcNodeId || pkt.srcId || "").trim();
  const target = String(pkt.payload || "").trim();
  const ep = String(pkt.ep || "").trim();
  if (!src || (ep && !sameId(ep, src))) return messages;
  const remaining = [];
  for (const m of messages) {
    const proven = !m.isSelf && m.packetId === target && m.fromKey &&
      threadIsWith(m.threadId, src) && (await verifyCallHeader(m.fromKey, pkt));
    if (!proven) remaining.push(m);
  }
  return remaining;
}

/** Moves a private chat, with its waiting messages, to the contact's new ID. */
export function moveChat(messages, oldId, newId) {
  for (const m of messages) {
    if (!threadIsWith(m.threadId, oldId)) continue;
    m.threadId = `dm_${newId}`;
    if (m.outPkt) m.outPkt.dstNodeId = newId;
  }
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
