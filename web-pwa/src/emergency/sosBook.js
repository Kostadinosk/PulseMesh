// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/** Which SOS opens the alert, what a SOS_CLEAR silences, and this user's own SOS. */
import { idHex, sameId } from "../crypto/peerKeyPolicy.js";

const SAME_PACKET_MS = 10 * 60_000;
const MAX_SEEN = 500;
const MAX_CLEARED = 200;

/** What names one SOS across a reload: its sender and packet, or without a packet ID the time it was sent. */
const identity = (from, id, at) => `${idHex(from)}|${id || `t${at}`}`;

/**
 * Whether [clear] may end the SOS sent by `from`, verified with `key`: only the key that signed the SOS may, or the
 * key that the sender's full ID is made from. Four characters of an ID prove nothing.
 */
export function ends(clear, { from, key, at }) {
  if (!clear.confirmed || !clear.key || !from || at > clear.timestamp) return false;
  return key === clear.key || (clear.certified && idHex(from) === idHex(clear.srcId));
}

const sender = (srcId, confirmed) => `${String(srcId).toUpperCase()}:${Boolean(confirmed)}`;

/** The SOS to show for a chat: the latest, but an unproven one never stands in place of its sender's proven one. */
export function previewSos(rows) {
  const latest = rows.at(-1);
  if (!latest || latest.sosConfirmed) return latest || null;
  return rows.findLast((m) => m.sosConfirmed && sameId(m.sosFrom, latest.sosFrom)) || latest;
}

export function createSosBook({ now = () => Date.now(), load = () => null, save = () => {} } = {}) {
  const seen = new Map();
  // Cleared SOS, saved: a copy sent again later stays quiet. The value: whether the cleared one was proven.
  const cleared = new Map(load() || []);

  return {
    /** False only for a copy of one already here: the same packet, or without a packet ID the same words. */
    receive(sos) {
      const known = cleared.get(identity(sos.srcId, sos.packetId, sos.timestamp));
      if (known !== undefined && (known || !sos.confirmed)) return false;
      // Per sender, so that nobody else's packet hides theirs.
      const from = sender(sos.srcId, sos.confirmed);
      const key = sos.packetId ? `${from}|id|${sos.packetId}` : `${from}|text|${sos.payload}`;
      if (seen.has(key) && (sos.packetId || now() - seen.get(key) < SAME_PACKET_MS)) return false;
      seen.set(key, now());
      if (seen.size > MAX_SEEN) seen.delete(seen.keys().next().value);
      return true;
    },
    /** Ends what [clear] may end in [messages] (see `ends`), and returns those rows. */
    clear(messages, clear) {
      if (!clear.confirmed) return [];
      // The same words after a clear are a new SOS.
      for (const key of [...seen.keys()]) {
        if ([true, false].some((c) => key.startsWith(`${sender(clear.srcId, c)}|text|`))) seen.delete(key);
      }
      const ended = messages.filter((m) => m.sos && ends(clear, { from: m.sosFrom, key: m.sosKey, at: m.sosAt }));
      for (const m of ended) {
        m.sos = false;
        const key = identity(m.sosFrom, m.sosId, m.sosAt);
        cleared.set(key, Boolean(m.sosConfirmed) || Boolean(cleared.get(key)));
      }
      while (cleared.size > MAX_CLEARED) cleared.delete(cleared.keys().next().value);
      if (ended.length) save([...cleared]);
      return ended;
    }
  };
}

/** Whether this user has an SOS out, kept across a reload so that it can still be cancelled. */
export function createOwnSos({ load, save }) {
  let raises = 0;
  const made = new WeakMap();
  return {
    isActive: () => Boolean(load()),
    raise: () => {
      raises += 1;
      save(true);
    },
    /** The packet that cancels it, or null if there is none. It stays out until `sent` says the packet went. */
    cancel(callsign) {
      if (!load()) return null;
      const pkt = { packetId: `sosclr_${Date.now()}`, type: "SOS_CLEAR", dstNodeId: "ALL", payload: `SOS CLEARED by ${callsign}` };
      made.set(pkt, raises);
      return pkt;
    },
    sent(pkt) {
      if (made.get(pkt) === raises) save(false);
    }
  };
}
