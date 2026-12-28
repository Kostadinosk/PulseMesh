// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/** Store and forward for direct messages sent from the web app. */
import { idHex } from "../crypto/peerKeyPolicy.js";

export const OUTBOX_MAX_AGE_MS = 72 * 60 * 60 * 1000;
export const OUTBOX_RETRY_GAP_MS = 45 * 1000;
export const OUTBOX_MAX_TRIES = 8;

/** Where a message went: "local" (this phone's hotspot), "inbox" (held by the relay), "room", or "none". */
export function statusFromOutcome(outcome) {
  if (outcome === "local" || outcome === "room") return "SENT";
  if (outcome === "inbox") return "ON ITS WAY";
  return "WAITING";
}

const isConfirmed = (m) => m.deliveryStatus === "RECEIVED" || m.deliveryStatus === "READ";

/**
 * Remembers where a message went. `delivery` is the state of the contact's address (oldAddress.js). While it is not
 * sure which ID their app uses, the message is "NOT CONFIRMED": it must not look as if it were on its way, and it is
 * sent again only when the contact is heard (requeue). `current` is the state now, after sending: if it changed
 * meanwhile, the message waits to go to the new address.
 */
export function noteSent(m, outcome, { destinations, sure }, current = { destinations, sure }) {
  m.sentTo = destinations.map(idHex);
  if (isConfirmed(m)) return;
  m.deliveryStatus = !sure && outcome !== "none" ? "NOT CONFIRMED" : statusFromOutcome(outcome);
  requeue([m], m.outPkt?.dstNodeId, current);
}

/** After a change of a contact's address: what may have gone to the wrong one waits for one of its remaining tries. */
export function requeue(messages, id, { destinations, sure }, now = Date.now()) {
  for (const m of messages) {
    if (!m.isSelf || m.outPkt?.type !== "E2EE_DM" || idHex(m.outPkt.dstNodeId) !== idHex(id) || isConfirmed(m) ||
        m.deliveryStatus === "WAITING" || now - m.ts >= OUTBOX_MAX_AGE_MS) continue;
    if (!sure) {
      m.deliveryStatus = "NOT CONFIRMED";
      continue;
    }
    const elsewhere = destinations.some((d) => !(m.sentTo || [idHex(id)]).includes(idHex(d)));
    if (!elsewhere && m.deliveryStatus !== "NOT CONFIRMED") continue;
    m.deliveryStatus = "WAITING";
    if (elsewhere) m.lastTry = 0;
  }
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
  now = Date.now(), onlyPeerId = "", normId, mayWrite = () => true, announce, send,
  delivery = (id) => ({ destinations: [id], sure: true })
}) {
  const due = selectDueOutbox(messages, now, onlyPeerId, normId);
  for (const m of due) {
    // Nothing goes out of a chat under an old address: it stays as it is.
    if (!(await mayWrite(m.outPkt.dstNodeId))) continue;
    m.tries = (m.tries || 1) + 1;
    m.lastTry = now;
    await announce(m.outPkt.dstNodeId);
    const state = delivery(m.outPkt.dstNodeId);
    noteSent(m, await send(m.outPkt), state, delivery(m.outPkt.dstNodeId));
  }
  return due.length;
}
