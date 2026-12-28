// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/** The text of a call signal (PROTOCOL.md 11.1), read as CallWords in the Android app reads it. */
import { deriveNodeId } from "../crypto/peerKeyPolicy.js";

const CALL_ID = /^[0-9a-f]{32}$/;
const HEX16 = /^[0-9A-F]{16}$/;
const WORD = /^[A-Z_]{1,20}$/;
const REASON = /^[A-Z]{1,12}$/;
const CALL_KEY = /^[A-Za-z0-9+/]{122}==$/;

/** The 16 hex digits of the ID that belongs to an identity key. */
export const idOfKey = async (publicKeyB64) => (await deriveNodeId(publicKeyB64)).slice(2);

export function newCallId() {
  return Array.from(crypto.getRandomValues(new Uint8Array(16)), (b) => b.toString(16).padStart(2, "0")).join("");
}

export const ringText = (callId, to) => `RING|PMW1|${callId}|${to}`;
export const acceptText = (callId, to) => `ACCEPT|PMW1|${callId}|${to}`;
export const otherText = (word, callId, reason = "") => `${word}|PMW1|${callId}${reason ? `|${reason}` : ""}`;

/** Null if the text has a mark but is not exactly in its form. A text without `|` is from 2.4.9 or before ("OLD"). */
export function parseCallWords(text) {
  const raw = String(text ?? "");
  if (raw.length > 400) return null;
  const p = raw.trim().split("|");
  const words = (word, form, callId = "", to = "", key = "", reason = "") => ({ word, form, callId, to, key, reason });
  if (p.length === 1) return words(p[0].toUpperCase(), "OLD");
  const [word, form, callId, fourth, fifth] = p;
  if (!WORD.test(word) || !["PMC1", "PMW1", "OPEN"].includes(form)) return null;
  if (form === "OPEN") return p.length === 2 ? words(word, form) : null;
  if (!CALL_ID.test(callId || "")) return null;
  if (word === "RING" || word === "ACCEPT") {
    if (!HEX16.test(fourth || "")) return null;
    if (form === "PMW1") return p.length === 4 ? words(word, form, callId, fourth) : null;
    return p.length === 5 && CALL_KEY.test(fifth) ? words(word, form, callId, fourth, fifth) : null;
  }
  if (word === "ACK" && form === "PMC1") {
    return p.length === 4 && HEX16.test(fourth) ? words(word, form, callId, "", fourth) : null;
  }
  if (p.length === 3) return words(word, form, callId);
  return p.length === 4 && REASON.test(fourth) ? words(word, form, callId, "", "", fourth) : null;
}
