// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * What the phone behind the hotspot page holds that the page does not show yet. The phone pushes only "refresh";
 * the page then asks for the state and this picks the chats, the new SOS alarms and the cleared ones out of it.
 */
import { sameId } from "../crypto/peerKeyPolicy.js";

const MAX_SEEN = 600;

export function createPortalSync({ load = () => null, save = () => {} } = {}) {
  // Saved, so that a message deleted here or trimmed away does not come back with the next state.
  const saved = load();
  const seen = new Set(saved || []);
  const raised = new Set();
  const silenced = new Set();
  let first = !saved;

  return {
    apply(data, { myId, messages }) {
      const alarms = data?.sosAlarms || [];
      const active = new Set(alarms.map((a) => a.at));
      const have = new Set(messages.map((m) => m.packetId));
      const rows = [];
      const mine = new Set();
      let added = false;
      for (const p of data?.packets || []) {
        const isSos = p.type === "SOS";
        if (sameId(p.sourceId, myId)) {
          if (isSos) mine.add(p.content);
          continue;
        }
        const threadId = String(p.threadId || "");
        if (threadId !== "channel_primary" && !threadId.startsWith("dm_")) continue;
        if (!p.id || seen.has(p.id)) continue;
        seen.add(p.id);
        added = true;
        if (have.has(p.id)) continue;
        rows.push({
          packetId: p.id, threadId, sourceId: p.sourceId, sender: p.sourceCallsign || p.sourceId,
          text: String(p.content || ""), ts: Number(p.timestamp) || Date.now(),
          ...(isSos && active.has(p.timestamp) ? { sos: true, sosFrom: p.sourceId, sosAt: p.timestamp, sosConfirmed: true } : {})
        });
      }
      const heard = new Set(messages.filter((m) => m.sos).map((m) => m.sosAt));
      const raise = [];
      for (const a of alarms) {
        const key = `${a.at}|${a.from}`;
        if (raised.has(key) || mine.has(a.text)) continue;
        raised.add(key);
        if (!heard.has(a.at)) raise.push(a);
      }
      const silence = (data?.sosCleared || []).filter((at) => !silenced.has(at) && !active.has(at));
      for (const at of silence) silenced.add(at);
      while (seen.size > MAX_SEEN) seen.delete(seen.values().next().value);
      if (added || first) save([...seen]);
      const wasFirst = first;
      first = false;
      return { rows, raise, silence, first: wasFirst };
    }
  };
}

/** Puts a row that is older than what is shown where its time says, so that a trim takes the oldest. */
export function placeByTime(messages, msg) {
  let i = messages.length;
  while (i > 0 && messages[i - 1].ts > msg.ts) i--;
  messages.splice(i, 0, msg);
}
