// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * Corrects what earlier versions stored about my own messages. Voice notes and files never left the browser, and
 * without WebCrypto ([canEncrypt] false, a plain http page) channel text was not encrypted whatever its tag said.
 */
export function correctStoredClaims(messages, canEncrypt) {
  for (const m of messages) {
    if (!m.isSelf) continue;
    if (m.transport === "VOICE NOTE" || m.transport === "FILE") m.deliveryStatus = "NOT SENT";
    if (!canEncrypt && m.transport === "PM2 E2EE") m.transport = "NOT ENCRYPTED";
  }
  return messages;
}

/**
 * What this page hands the hotspot phone: only what is public anyway, and receipts, which carry no words. The page
 * cannot ask the phone to send anything privately, so a private packet stays here or goes over the relay, sealed.
 * The phone refuses the same things (PulseMeshWebServer, portalTakes).
 */
export function portalTakes(pkt) {
  const type = String(pkt.type || "CHAT").toUpperCase();
  if (type === "SOS" || type === "SOS_CLEAR" || type === "CHAT_ACK" || type === "CHAT_READ") return true;
  // Text under a team key is no words for Everyone: nothing there opens it.
  if (type === "CHAT" && /^PM[23]:[A-Za-z0-9+/=]+$/.test(String(pkt.payload || ""))) return false;
  return ["CHAT", "VOICE", "VOICE_PTT", "HEARTBEAT"].includes(type) && /^(ALL|BROADCAST)?$/i.test(String(pkt.dstNodeId || ""));
}
