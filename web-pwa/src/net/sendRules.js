// Copyright (c) 2026 Konstantinos Kourtis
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
