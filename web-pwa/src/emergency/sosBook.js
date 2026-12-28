// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/** Which SOS opens the alert, what a SOS_CLEAR silences, and this user's own SOS. */
import { sameId } from "../crypto/peerKeyPolicy.js";

/** Who the user has closed the alert on this often within this time does not open it again until it has passed. */
const MAX_CLOSED = 2;
const QUIET_MS = 10 * 60_000;
const SAME_PACKET_MS = 10 * 60_000;
const MAX_SEEN = 500;

export function createSosBook({ now = () => Date.now() } = {}) {
  const seen = new Map();
  const closed = new Map();
  const recentCloses = (name) => (closed.get(name) || []).filter((at) => now() - at < QUIET_MS);
  let shown = new Set();
  const sender = (sos) => `${String(sos.srcId).toUpperCase()}:${Boolean(sos.confirmed)}`;

  return {
    /** `isNew`: not a copy of one already here. `alert`: it may open, or join, the alert. */
    receive(sos) {
      // Per sender, so that nobody else's packet hides theirs. Without a packet ID the text tells copies apart.
      const key = `${sender(sos)}|${sos.packetId || sos.payload}`;
      if (seen.has(key) && (sos.packetId || now() - seen.get(key) < SAME_PACKET_MS)) return { isNew: false, alert: false };
      seen.set(key, now());
      if (seen.size > MAX_SEEN) seen.delete(seen.keys().next().value);
      const alert = recentCloses(sender(sos)).length < MAX_CLOSED;
      if (alert) shown.add(sender(sos));
      return { isNew: true, alert };
    },
    /** The user closed the alert. */
    dismiss() {
      for (const name of shown) closed.set(name, [...recentCloses(name), now()]);
      shown = new Set();
    },
    /**
     * Ends what [clear] may end in [messages], and returns those rows. It has to be signed by its sender, and it
     * ends only what was sent before it.
     */
    clear(messages, clear) {
      if (!clear.confirmed) return [];
      const ended = messages.filter((m) => m.sos && m.sosFrom && sameId(m.sosFrom, clear.srcId) && !(m.sosAt > clear.timestamp));
      for (const m of ended) m.sos = false;
      return ended;
    }
  };
}

/** Whether this user has an SOS out, kept across a reload so that it can still be cancelled. */
export function createOwnSos({ load, save }) {
  return {
    isActive: () => Boolean(load()),
    raise: () => save(true),
    /** The packet that cancels it, or null if there is none. */
    cancel(callsign) {
      if (!load()) return null;
      save(false);
      return { packetId: `sosclr_${Date.now()}`, type: "SOS_CLEAR", dstNodeId: "ALL", payload: `SOS CLEARED by ${callsign}` };
    }
  };
}
