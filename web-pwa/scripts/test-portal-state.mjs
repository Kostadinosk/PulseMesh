// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import fs from "node:fs";

import { createPortalSync } from "../src/net/portalState.js";

const ME = "0x00C0FFEE1234BEEF";
const HOST = "0x1111222233334444";
const row = (id, extra = {}) => ({
  id, threadId: "channel_primary", sourceId: HOST, sourceCallsign: "Host", type: "TEXT", content: `text ${id}`,
  timestamp: 1000, ...extra
});

export function testPortalState() {
  let saved = null;
  const make = () => createPortalSync({ load: () => saved, save: (v) => { saved = v; } });
  const sync = make();
  const sos = row("s1", { type: "SOS", content: "SOS ALERT FROM Host: help", timestamp: 5000 });
  const data = {
    packets: [row("a"), row("d", { threadId: `dm_${HOST}` }), row("mine", { sourceId: ME }), row("g", { threadId: "group_1" }), sos],
    sosAlarms: [{ at: 5000, from: "1111222233334444", text: "SOS FROM Host: help" }],
    sosCleared: []
  };
  const first = sync.apply(data, { myId: ME, messages: [] });
  assert.deepEqual(first.rows.map((r) => r.packetId), ["a", "d", "s1"]);
  assert.equal(first.rows[2].sosAt, 5000, "the SOS row is marked as an SOS");
  assert.equal(first.first, true);
  assert.equal(first.raise.length, 1);
  assert.deepEqual(first.silence, []);

  const again = sync.apply(data, { myId: ME, messages: [] });
  assert.deepEqual([again.rows, again.raise, again.first], [[], [], false], "nothing is shown twice");
  assert.deepEqual(make().apply(data, { myId: ME, messages: [] }).rows, [], "a deleted message stays deleted after a reload");

  const cleared = sync.apply({ packets: [], sosAlarms: [], sosCleared: [5000] }, { myId: ME, messages: [] });
  assert.deepEqual(cleared.silence, [5000]);

  // What came over another transport is not shown or alerted again.
  saved = null;
  const other = make().apply(data, { myId: ME, messages: [{ packetId: "a" }, { packetId: "s1", sos: true, sosAt: 5000 }] });
  assert.deepEqual(other.rows.map((r) => r.packetId), ["d"]);
  assert.deepEqual(other.raise, []);

  // My own SOS does not alarm me.
  saved = null;
  const own = make().apply({
    packets: [row("o", { sourceId: ME, type: "SOS", content: "SOS from me via Host" })],
    sosAlarms: [{ at: 9, from: "PORTAL", text: "SOS from me via Host" }], sosCleared: []
  }, { myId: ME, messages: [] });
  assert.deepEqual([own.rows, own.raise], [[], []]);

  const main = fs.readFileSync(new URL("../src/main.js", import.meta.url), "utf8");
  assert.ok(/event === "refresh"/.test(main) && /action: "state"/.test(main), "the page asks for the state on refresh");
  console.log("PASS testPortalState");
}
