// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/** Store and forward for direct messages sent from the web app. */
export const OUTBOX_MAX_AGE_MS = 72 * 60 * 60 * 1000;
export const OUTBOX_RETRY_GAP_MS = 45 * 1000;
export const OUTBOX_MAX_TRIES = 8;

/** Where a message went: "local" (this phone's hotspot), "inbox" (held by the relay), "room", or "none". */
export function statusFromOutcome(outcome) {
  if (outcome === "local" || outcome === "room") return "SENT";
  if (outcome === "inbox") return "ON ITS WAY";
  return "WAITING";
}

/** Direct messages that still need sending again: not confirmed, young enough, not tried too often or too recently. */
export function selectDueOutbox(messages, now, onlyPeerId = "", normId = (x) => String(x || "").toLowerCase()) {
  return messages.filter((m) =>
    m.isSelf && m.outPkt && m.outPkt.type === "E2EE_DM" &&
    (m.deliveryStatus === "WAITING" || m.deliveryStatus === "SENT" || m.deliveryStatus === "NOT SENT") &&
    now - m.ts < OUTBOX_MAX_AGE_MS &&
    (m.tries || 1) < OUTBOX_MAX_TRIES &&
    now - (m.lastTry || 0) >= OUTBOX_RETRY_GAP_MS &&
    (!onlyPeerId || normId(m.outPkt.dstNodeId) === normId(onlyPeerId))
  );
}

/**
 * Sends the due messages again. `announce` runs before each one, so that a contact hears of an earlier ID of mine
 * before anything else arrives under the new one.
 */
export async function flushOutbox(messages, {
  now = Date.now(), onlyPeerId = "", normId, mayWrite = () => true, announce, send
}) {
  const due = selectDueOutbox(messages, now, onlyPeerId, normId);
  for (const m of due) {
    // Nothing goes out of a chat under an old address: it stays as it is.
    if (!(await mayWrite(m.outPkt.dstNodeId))) continue;
    m.tries = (m.tries || 1) + 1;
    m.lastTry = now;
    await announce(m.outPkt.dstNodeId);
    const outcome = await send(m.outPkt);
    if (m.deliveryStatus !== "RECEIVED" && m.deliveryStatus !== "READ") m.deliveryStatus = statusFromOutcome(outcome);
  }
  return due.length;
}
