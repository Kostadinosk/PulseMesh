// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import fs from "node:fs";

import { repeatedChat } from "../src/net/repeatedChat.js";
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
  const rows = [{ ts: 10 }, { ts: 30 }];
  placeByTime(rows, { ts: 20 });
  placeByTime(rows, { ts: 5 });
  assert.deepEqual(rows.map((r) => r.ts), [5, 10, 20, 30]);
  const main = fs.readFileSync(new URL("../src/main.js", import.meta.url), "utf8");
  assert.match(main, /pkt\.type === "CHAT" && repeatedChat\(state\.messages,/, "incoming chat is checked");
  assert.doesNotMatch(main, /shown\.text =/, "no copy rewrites a message that is shown");
  assert.match(main, /pm_guest_secret_\$\{/, "one secret per host");
  assert.doesNotMatch(main, /"pm_guest_secret"/);
  console.log("Repeated chat: OK");
}
