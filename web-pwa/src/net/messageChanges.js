// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/** Edits, unsends, reactions (MSG_CHANGE) and receipt proofs, as Android does them (docs/PROTOCOL.md section 9). */
import {
  decryptDmEcdh, ecdhSharedBits, encryptDmEcdh, signMessageWithEcKey, sha256Bytes, verifyEcSignature
} from "../crypto/doubleRatchet.js";
import { certifies, idHex } from "../crypto/peerKeyPolicy.js";
import { ownPacketId } from "./oldAddress.js";

const PREFIX = "[[PM_CHANGE";
const V1 = `${PREFIX}_V1]]:`;
const OPS = ["edit", "unsend", "react"];
const MAX_HASHES = 16;
const PROOF = /_p([0-9a-f]{32})$/;
const HELD_MS = 72 * 60 * 60 * 1000;
const HELD_PER_AUTHOR = 20;
const HELD_POOLS = { contact: 100, private: 40, public: 40 };
const MAX_EMOJI_CHARS = 16;

const hex = (bytes) => [...bytes].map((b) => b.toString(16).padStart(2, "0")).join("");
const utf8 = (text) => new TextEncoder().encode(text);

export const isChangeText = (text) => String(text).startsWith(PREFIX);
/** What a person typed, as it is sent: one that starts like a change stays a message. */
export const asTypedText = (text) => (isChangeText(text) ? `\u2060${text}` : text);
const isTypedText = (text) => !/^\s*(\[\[PM_|__PM)/.test(text);

export function parseChange(plaintext) {
  if (!String(plaintext).startsWith(V1)) return null;
  try {
    const json = JSON.parse(plaintext.slice(V1.length));
    const str = (v) => (typeof v === "string" ? v : "");
    const change = {
      op: str(json.op), id: str(json.id), at: Number(json.at) || 0, text: str(json.text), emoji: str(json.emoji),
      on: json.on === true, to: str(json.to), by: str(json.by), pk: str(json.pk), sig: str(json.sig)
    };
    return change.id && OPS.includes(change.op) ? change : null;
  } catch {
    return null;
  }
}

export function encodeChange(change) {
  const json = { op: change.op, id: change.id, at: change.at };
  if (change.op === "edit") json.text = change.text;
  if (change.op === "react") Object.assign(json, { emoji: change.emoji, on: change.on });
  if (change.sig) Object.assign(json, { to: change.to, by: change.by, pk: change.pk, sig: change.sig });
  return V1 + JSON.stringify(json);
}

/** The signed text of a group or channel change. Android's JSON writes "/" as "\/". */
export const signedText = ({ to = "", by = "", op, id, at, text = "", emoji = "", on = false }) =>
  JSON.stringify(["PM_CHANGE_V1", to, by, op, id, at, text, emoji, on]).replaceAll("/", "\\/");

export async function signChange(change, privKeyB64, pubKeyB64, by, to = "ALL") {
  const signed = { ...change, to, by, pk: pubKeyB64 };
  signed.sig = await signMessageWithEcKey(privKeyB64, signedText(signed));
  return signed;
}

/** The same full ID. Four characters are anyone's who has a key with that ending, so they name nobody. */
export const isSameFullId = (a, b) => idHex(a).length === 16 && idHex(a) === idHex(b);

/** Only a key that the signer's full ID is made from speaks for them. `srcId`: who the packet is from. */
export async function isSignedChange(change, to, srcId) {
  return change.to === to && isSameFullId(change.by, srcId) && (await certifies(change.by, change.pk)) &&
    verifyEcSignature(change.pk, signedText(change), change.sig);
}

export const payloadHash = async (payload) => hex(await sha256Bytes(utf8(String(payload || ""))));

/** Notes a payload that left under the ID of my message [m], so that a receipt for it can be checked. */
export async function noteSentPayload(m, payload) {
  const hash = await payloadHash(payload);
  if ((m.sent || []).includes(hash)) return;
  m.sent = [...(m.sent || []), hash].slice(-MAX_HASHES);
}

export async function receiptProof(myPrivB64, peerPubB64, type, ackedId, acker, hash) {
  const secret = await ecdhSharedBits(myPrivB64, peerPubB64);
  const key = await globalThis.crypto.subtle.importKey("raw", secret, { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const text = `PM_RCPT_V1|${type}|${ackedId}|${idHex(acker).toUpperCase()}|${hash}`;
  return hex(new Uint8Array(await globalThis.crypto.subtle.sign("HMAC", key, utf8(text))).slice(0, 16));
}

/** The packet ID of a receipt. With the hash of a payload that was opened it ends in a proof. */
export async function receiptPacketId({ type, ackedId, me, hash, myPrivB64, peerPubB64 }) {
  const plain = `${type === "CHAT_READ" ? "read" : "ack"}_${ackedId}_${me}_${Date.now() & 0xffff}`;
  if (!hash || !myPrivB64 || !peerPubB64) return plain;
  return `${plain}_p${await receiptProof(myPrivB64, peerPubB64, type, ackedId, me, hash)}`;
}

/**
 * Whether the receipt [pkt] for my private message [m] is proven: true, false for one without proof, null for a
 * proof that is wrong, or "unchecked".
 */
export async function checkReceipt(m, pkt, peerPubB64, myPrivB64) {
  const proof = PROOF.exec(ownPacketId(pkt.packetId))?.[1];
  if (!proof) return false;
  // Sent before this app noted what it sent: the proof cannot be checked.
  if (!m.sent?.length) return "unchecked";
  if (!peerPubB64 || !myPrivB64) return null;
  const acker = String(pkt.srcNodeId || pkt.srcId || "");
  for (const hash of m.sent) {
    if ((await receiptProof(myPrivB64, peerPubB64, pkt.type, String(pkt.payload), acker, hash)) === proof) return true;
  }
  return null;
}

/** Whether my message can be edited: a typed text, no alarm and no line of the app. */
export const isEditable = (m) => !m.system && !m.sos && !m.unsent && isTypedText(m.text);

const sameMessage = (m, change) => !m.system && ownPacketId(m.packetId) === ownPacketId(change.id);

/** Whether [from] may change [m]. `from`: { thread, key } for a private chat, { thread, id } for the public channel. */
function isAuthor(m, from) {
  if (m.isSelf) return false;
  return from.thread === "channel_primary" ? isSameFullId(m.from, from.id) : Boolean(from.key) && m.fromKey === from.key;
}

/** Applies one change, which [from] is proven to have made, to [m]. True if something changed. */
function changeMessage(m, change, from) {
  if (m.unsent) return false;
  if (change.op === "react") {
    // In a private chat one reacts to either side's messages.
    const emoji = change.emoji;
    if (!emoji || emoji.length > MAX_EMOJI_CHARS) return false;
    const who = idHex(from.id);
    const stamp = `${who}|${emoji}`;
    if (change.at <= (m.reactionAt?.[stamp] || 0)) return false;
    // Computed keys only: an emoji field can hold any name.
    m.reactionAt = { ...m.reactionAt, [stamp]: change.at };
    const said = m.reactions && Object.hasOwn(m.reactions, emoji) ? m.reactions[emoji] : [];
    const others = said.filter((x) => x !== who);
    m.reactions = { ...m.reactions, [emoji]: change.on ? [...others, who] : others };
    return true;
  }
  if (!isAuthor(m, from)) return false;
  if (change.op === "unsend") {
    Object.assign(m, { unsent: true, text: "" });
    delete m.unread;
    delete m.reactions;
    delete m.reactionAt;
    return true;
  }
  if (!isEditable(m) || !change.text.trim() || !isTypedText(change.text) || change.at <= (m.editedAt || 0)) return false;
  Object.assign(m, { text: change.text, editedAt: change.at });
  return true;
}

/**
 * Applies a received change to the messages of its chat, and keeps it in [held] if the message it is for is not there
 * yet. True if a message changed.
 */
export function applyChange(messages, held, change, from, now = Date.now()) {
  const inChat = messages.filter((m) => m.threadId === from.thread && sameMessage(m, change));
  let changed = false;
  for (const m of inChat) changed = changeMessage(m, change, from) || changed;
  const there = inChat.some((m) => (change.op === "react" ? true : isAuthor(m, from)));
  if (!there) hold(held, { from, change, heldAt: now });
  return changed;
}

function hold(held, entry) {
  const author = (h) => `${h.from.thread}|${h.from.key || h.from.id}`;
  held.push(entry);
  const drop = (matches, max) => {
    while (held.filter(matches).length > max) {
      // Kept reactions make room before kept edits and unsends.
      const reaction = held.findIndex((h) => matches(h) && h.change.op === "react");
      held.splice(reaction >= 0 ? reaction : held.findIndex(matches), 1);
    }
  };
  // Each pool has its own room, so that strangers cannot push out what a contact sent.
  const pool = (h) => (h.from.contact ? "contact" : h.from.thread === "channel_primary" ? "public" : "private");
  drop((h) => author(h) === author(entry), HELD_PER_AUTHOR);
  drop((h) => pool(h) === pool(entry), HELD_POOLS[pool(entry)]);
}

/** The held changes as they are stored: they hold the text of edits, so encrypted to my own key. */
export async function sealHeld(held, myPrivB64, myPubB64) {
  return held.length ? (await encryptDmEcdh(JSON.stringify(held), myPrivB64, myPubB64)) || "" : "";
}

export async function openHeld(sealed, myPrivB64, myPubB64) {
  try {
    const held = JSON.parse(await decryptDmEcdh(String(sealed), myPrivB64, myPubB64));
    return Array.isArray(held) ? held : [];
  } catch {
    return [];
  }
}

/** Applies the kept changes to a message that has just been stored. */
export function applyHeld(m, held, now = Date.now()) {
  for (let i = 0; i < held.length; i++) {
    const { from, change, heldAt } = held[i];
    if (now - heldAt >= HELD_MS) {
      held.splice(i--, 1);
    } else if (from.thread === m.threadId && sameMessage(m, change) && (change.op === "react" || isAuthor(m, from))) {
      changeMessage(m, change, from);
      // An unsend stays, for a copy that arrives later.
      if (change.op !== "unsend") held.splice(i--, 1);
    }
  }
}
