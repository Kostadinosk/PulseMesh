// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import fs from "node:fs";

import { fillsIn, repeatedChat } from "../src/net/repeatedChat.js";
import { placeByTime } from "../src/net/portalState.js";

export function testRepeatedChat() {
  const norm = (id) => String(id).replace(/^0x/i, "").toUpperCase();
  const msg = { packetId: "p1", threadId: "channel_primary", from: "0xAB", sender: "Host" };
  const next = { packetId: "p1", threadId: "channel_primary", from: "ab", sender: "Host" };
  assert.equal(repeatedChat([msg], next, norm), msg);
  assert.ok(repeatedChat([{ ...msg, from: undefined }], next, norm));
  assert.equal(repeatedChat([msg], { ...next, from: "0xCD" }, norm), undefined, "another sender's ID");
  assert.equal(repeatedChat([msg], { ...next, packetId: "p2" }, norm), undefined);
  assert.equal(repeatedChat([msg], { ...next, packetId: undefined }, norm), undefined);
  assert.equal(repeatedChat([{ ...msg, isSelf: true }], next, norm), undefined);
  assert.equal(fillsIn("meet at Location not shared now", "meet at 37.9838, 23.7275 now"), true);
  assert.equal(fillsIn("safe (Location not shared)", "safe (GPS 37.98, 23.72)"), true);
  assert.equal(fillsIn("meet at Location not shared", "run away"), false);
  assert.equal(fillsIn("meet at 37.9838, 23.7275", "meet at Location not shared"), false);
  const rows = [{ ts: 10 }, { ts: 30 }];
  placeByTime(rows, { ts: 20 });
  placeByTime(rows, { ts: 5 });
  assert.deepEqual(rows.map((r) => r.ts), [5, 10, 20, 30]);
  const main = fs.readFileSync(new URL("../src/main.js", import.meta.url), "utf8");
  assert.match(main, /pkt\.type === "CHAT" && repeatedChat\(state\.messages,/, "incoming chat is checked");
  console.log("Repeated chat: OK");
}
