// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import assert from "node:assert/strict";
import fs from "node:fs";

import { isRepeatedChat } from "../src/net/repeatedChat.js";

export function testRepeatedChat() {
  const norm = (id) => String(id).replace(/^0x/i, "").toUpperCase();
  const msg = { packetId: "p1", threadId: "channel_primary", from: "0xAB", sender: "Host" };
  const next = { packetId: "p1", threadId: "channel_primary", from: "ab", sender: "Host" };
  assert.equal(isRepeatedChat([msg], next, norm), true);
  assert.equal(isRepeatedChat([{ ...msg, from: undefined }], next, norm), true);
  assert.equal(isRepeatedChat([msg], { ...next, from: "0xCD" }, norm), false, "another sender's ID");
  assert.equal(isRepeatedChat([msg], { ...next, packetId: "p2" }, norm), false);
  assert.equal(isRepeatedChat([msg], { ...next, packetId: undefined }, norm), false);
  assert.equal(isRepeatedChat([{ ...msg, isSelf: true }], next, norm), false);
  const main = fs.readFileSync(new URL("../src/main.js", import.meta.url), "utf8");
  assert.match(main, /if \(pkt\.type === "CHAT" && isRepeatedChat\(state\.messages,/, "incoming chat is checked");
  console.log("Repeated chat: OK");
}
