// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/** MSG_CHANGE and receipt proofs (docs/PROTOCOL.md section 9). */
import assert from "node:assert/strict";
import fs from "node:fs";

import * as dr from "../src/crypto/doubleRatchet.js";
import { deriveNodeId } from "../src/crypto/peerKeyPolicy.js";
import { createPeerKeyBook } from "../src/crypto/peerKeyBook.js";
import { openDirectMessage, openOnce } from "../src/net/directMessage.js";
import { applyDelete, applyReceipt, resendTargets } from "../src/net/chatChanges.js";
import * as changes from "../src/net/messageChanges.js";
import { oldCopyId } from "../src/net/oldAddress.js";

const vectors = JSON.parse(fs.readFileSync(new URL("./pm-change-vectors.json", import.meta.url)));
const { web, phone } = vectors;

async function person() {
  const kp = await dr.generateIdentityKeyPair();
  return { priv: kp.privKeyB64, pub: kp.pubKeyB64, id: await deriveNodeId(kp.pubKeyB64) };
}

const theirMessage = (p, rest = {}) =>
  ({ packetId: "m1", threadId: `dm_${p.id}`, isSelf: false, fromKey: p.pub, text: "old", ...rest });
const dmFrom = (p) => ({ thread: `dm_${p.id}`, id: p.id, key: p.pub });
const change = (op, rest = {}) => ({ op, id: "m1", at: 10, text: op === "edit" ? "new" : "", emoji: "", on: false, ...rest });

const tests = {
  async vectorsOfBothSidesAgree() {
    assert.equal(await changes.payloadHash(vectors.payload), vectors.receipts[0].hash);
    for (const r of vectors.receipts) {
      const [from, to] = r.acker === web.id ? [web, phone] : [phone, web];
      // Either end computes the same proof.
      for (const [priv, pub] of [[from.priv, to.pub], [to.priv, from.pub]]) {
        assert.equal(await changes.receiptProof(priv, pub, r.type, r.ackedId, r.acker, r.hash), r.proof);
      }
    }
    for (const [who, made] of [[web, vectors.webChange], [phone, vectors.phoneChange]]) {
      const parsed = changes.parseChange(made.plaintext);
      assert.equal(changes.signedText(parsed), made.signedText);
      assert.equal(await changes.isSignedChange(parsed, "ALL", who.id), true);
      assert.equal(await changes.isSignedChange({ ...parsed, text: "x" }, "ALL", who.id), false);
      assert.equal(await changes.isSignedChange(parsed, "ALL", "0x1111222233334444"), false);
    }
  },

  async anEditFromAPhoneChangesTheText() {
    const me = await person();
    const bob = await person();
    const root = await dr.ecdhSharedBits(bob.priv, me.pub);
    const session = await dr.initDoubleRatchetInitiator(me.id, root, me.pub);
    const { payload } = await dr.doubleRatchetEncrypt(session, changes.encodeChange(change("edit")));
    const opened = await openDirectMessage({ srcNodeId: bob.id, senderPubKey: bob.pub, payload },
      { book: createPeerKeyBook(), sessions: new Map(), sessionId: "s", myPrivB64: me.priv, myPubB64: me.pub });
    const messages = [theirMessage(bob)];
    assert.equal(changes.applyChange(messages, [], changes.parseChange(opened.text), dmFrom(bob)), true);
    assert.deepEqual([messages[0].text, messages[0].editedAt], ["new", 10]);
    assert.equal(changes.applyChange(messages, [], change("edit", { at: 9, text: "older" }), dmFrom(bob)), false);
    // The message sent once more does not come back with its old text.
    const again = await openOnce({ packetId: "m1", srcNodeId: bob.id, payload: await dr.encryptDmEcdh("old", bob.priv, me.pub) },
      { messages: () => messages, book: await (async () => { const b = createPeerKeyBook(); await b.offer(bob.id, bob.pub); return b; })(),
        sessions: new Map(), sessionId: "s", myPrivB64: me.priv, myPubB64: me.pub });
    assert.equal(again.again, messages[0]);
  },

  async aChangeBySomebodyElseChangesNothing() {
    const bob = await person();
    const mallory = await person();
    const mine = { packetId: "m1", threadId: `dm_${bob.id}`, isSelf: true, text: "mine" };
    const channel = { packetId: "m1", threadId: "channel_primary", isSelf: false, from: bob.id, text: "old" };
    const messages = [theirMessage(bob), mine, channel];
    for (const from of [dmFrom(mallory), { thread: `dm_${bob.id}`, id: bob.id, key: mallory.pub },
      { thread: "channel_primary", id: mallory.id }]) {
      for (const op of ["unsend", "edit"]) assert.equal(changes.applyChange(messages, [], change(op), from), false);
    }
    assert.deepEqual(messages.map((m) => m.text), ["old", "mine", "old"]);
    assert.equal(changes.applyChange(messages, [], change("unsend"), { thread: "channel_primary", id: bob.id }), true);
    assert.deepEqual(messages.map((m) => Boolean(m.unsent)), [false, false, true]);
  },

  async aKeyWithTheSameLastFourCharactersChangesNothing() {
    const bob = await person();
    const mallory = await person();
    const short = `0x${mallory.id.slice(-4)}`;
    // Their victim's ID ends like theirs, and the packet names only those four characters.
    const victim = `0x111122223333${mallory.id.slice(-4)}`;
    const signed = await changes.signChange(change("unsend"), mallory.priv, mallory.pub, mallory.id);
    assert.equal(await changes.isSignedChange(signed, "ALL", short), false);
    const channel = { packetId: "m1", threadId: "channel_primary", isSelf: false, from: victim, text: "old" };
    for (const id of [short, mallory.id]) {
      assert.equal(changes.applyChange([channel], [], change("unsend"), { thread: "channel_primary", id }), false);
    }
    // A message received under four characters is nobody's to change.
    const beacon = { ...channel, from: short };
    assert.equal(changes.applyChange([beacon], [], change("unsend"), { thread: "channel_primary", id: short }), false);
    assert.equal(await changes.isSignedChange(await changes.signChange(change("unsend"), bob.priv, bob.pub, bob.id), "ALL", bob.id), true);
  },

  async strangersCannotPushOutWhatAContactSent() {
    const held = [];
    const contacts = [{ thread: "dm_0xAAAAAAAAAAAAAAAA", id: "0xAAAAAAAAAAAAAAAA", key: "k", contact: true },
      { thread: "channel_primary", id: "0xBBBBBBBBBBBBBBBB", contact: true }];
    for (const from of contacts) changes.applyChange([], held, change("unsend"), from);
    for (let i = 0; i < 200; i++) {
      for (const thread of [`dm_${i}`, "channel_primary"]) {
        changes.applyChange([], held, change("unsend"), { thread, id: `0x${i}`, key: `s${i}` });
      }
    }
    for (const from of contacts) assert.ok(held.some((h) => h.from === from), from.thread);
    assert.equal(held.length, 2 + 40 + 40);
  },

  async heldChangesAreSavedEncrypted() {
    const me = await person();
    const held = [];
    changes.applyChange([], held, change("edit", { text: "secret words" }), dmFrom(me));
    const sealed = await changes.sealHeld(held, me.priv, me.pub);
    assert.ok(sealed && !sealed.includes("secret"));
    assert.deepEqual(await changes.openHeld(sealed, me.priv, me.pub), held);
    assert.deepEqual(await changes.openHeld("junk", me.priv, me.pub), []);
  },

  async anyEmojiNameIsAReaction() {
    const bob = await person();
    const m = theirMessage(bob);
    for (const emoji of ["constructor", "__proto__", "toString"]) {
      changes.applyChange([m], [], change("react", { emoji, on: true }), dmFrom(bob));
      assert.equal(Object.entries(m.reactions).find(([e]) => e === emoji)?.[1].length, 1, emoji);
    }
  },

  async aReplacedKeyCannotProveARead() {
    const me = await person();
    const bob = await person();
    const mallory = await person();
    const hash = await changes.payloadHash("cipher");
    const receipt = async (by, type) => ({ srcNodeId: bob.id, type, payload: "m2", packetId: await changes.receiptPacketId(
      { type, ackedId: "m2", me: bob.id, hash, myPrivB64: by.priv, peerPubB64: me.pub }) });
    const m = { packetId: "m2", threadId: `dm_${bob.id}`, isSelf: true, deliveryStatus: "SENT", toKey: bob.pub, sent: [hash] };
    // The key of the contact was replaced after the message was written.
    await applyReceipt([m], await receipt(mallory, "CHAT_READ"), mallory.pub, "", { myPrivB64: me.priv, provers: new Set() });
    assert.notEqual(m.deliveryStatus, "READ");
  },

  async aMessageFromBeforeTheUpdateShowsDelivered() {
    const me = await person();
    const bob = await person();
    const provers = new Set([bob.pub]);
    const m = { packetId: "m2", threadId: `dm_${bob.id}`, isSelf: true, deliveryStatus: "SENT", toKey: bob.pub };
    const packetId = await changes.receiptPacketId(
      { type: "CHAT_READ", ackedId: "m2", me: bob.id, hash: "00", myPrivB64: bob.priv, peerPubB64: me.pub });
    await applyReceipt([m], { srcNodeId: bob.id, type: "CHAT_READ", payload: "m2", packetId }, bob.pub, "",
      { myPrivB64: me.priv, provers });
    assert.equal(m.deliveryStatus, "RECEIVED");
  },

  async anUnsendThatArrivesFirstIsKept() {
    const bob = await person();
    const mallory = await person();
    const held = [];
    changes.applyChange([], held, change("unsend"), dmFrom(bob), 1000);
    const forged = theirMessage(bob, { fromKey: mallory.pub });
    changes.applyHeld(forged, held, 2000);
    assert.equal(forged.text, "old");
    // Kept also after it applied, for a copy that comes later.
    for (let copy = 0; copy < 2; copy++) {
      const m = theirMessage(bob, { unread: true });
      changes.applyHeld(m, held, 2000);
      assert.deepEqual([m.unsent, m.text, m.unread], [true, "", undefined]);
    }
    const late = theirMessage(bob);
    changes.applyHeld(late, held, 1000 + 72 * 60 * 60 * 1000);
    assert.equal(late.text, "old");
    for (let i = 0; i < 30; i++) changes.applyChange([], held, change("unsend", { id: `x${i}` }), dmFrom(bob));
    assert.equal(held.length, 20);
  },

  async whatWasUnsentStaysUnsent() {
    const bob = await person();
    const m = theirMessage(bob);
    changes.applyChange([m], [], change("unsend"), dmFrom(bob));
    assert.equal(changes.applyChange([m], [], change("edit", { at: 99 }), dmFrom(bob)), false);
    const del = { srcNodeId: bob.id, type: "CHAT_DELETE", payload: "m1", packetId: "d", timestamp: 1 };
    del.sig = await dr.signCallHeader(bob.priv, del);
    assert.equal((await applyDelete([m], del)).length, 1);
    const mine = { packetId: "m2", threadId: `dm_${bob.id}`, isSelf: true, unsent: true, text: "", toKey: bob.pub };
    assert.deepEqual(await resendTargets([mine], bob.id, bob.pub), []);
  },

  async reactionsAreSetAndTakenBack() {
    const bob = await person();
    const m = theirMessage(bob);
    changes.applyChange([m], [], change("react", { emoji: "+", on: true }), dmFrom(bob));
    assert.equal(m.reactions["+"].length, 1);
    changes.applyChange([m], [], change("react", { emoji: "+", on: false, at: 11 }), dmFrom(bob));
    assert.equal(m.reactions["+"].length, 0);
  },

  async onlyAProofMarksAMessageRead() {
    const me = await person();
    const bob = await person();
    const provers = new Set();
    const message = async () => {
      const m = { packetId: "m2", threadId: `dm_${bob.id}`, isSelf: true, deliveryStatus: "SENT", toKey: bob.pub };
      await changes.noteSentPayload(m, "cipher");
      return [m];
    };
    const receipt = async (type, extra = {}) => ({
      srcNodeId: bob.id, type, payload: "m2",
      packetId: await changes.receiptPacketId({ type, ackedId: "m2", me: bob.id, myPrivB64: bob.priv, peerPubB64: me.pub,
        hash: await changes.payloadHash("cipher"), ...extra })
    });
    const apply = (messages, pkt) => applyReceipt(messages, pkt, bob.pub, "", { myPrivB64: me.priv, provers });
    let messages = await message();
    // Forged: a proof for another payload, or made with another key.
    const mallory = await person();
    for (const extra of [{ hash: await changes.payloadHash("other") }, { myPrivB64: mallory.priv }]) {
      assert.equal(await apply(messages, await receipt("CHAT_READ", extra)), false);
    }
    assert.equal(messages[0].deliveryStatus, "SENT");
    assert.equal(await apply(messages, await receipt("CHAT_READ", { hash: "" })), true);
    assert.equal(messages[0].deliveryStatus, "RECEIVED");
    assert.equal(await apply(messages, await receipt("CHAT_READ")), true);
    assert.equal(messages[0].deliveryStatus, "READ");
    // A copy for an old address has its mark after the proof.
    messages = await message();
    const copy = await receipt("CHAT_ACK");
    assert.equal(await apply(messages, { ...copy, packetId: oldCopyId(copy.packetId) }), true);
    // Bob has proved one: without proof he is not believed any more.
    messages = await message();
    assert.equal(await apply(messages, await receipt("CHAT_ACK", { hash: "" })), false);
    assert.equal(messages[0].deliveryStatus, "SENT");
  },

  async typedTextIsNeverAChange() {
    const typed = "[[PM_CHANGE_V1]]:{}";
    assert.equal(changes.isChangeText(changes.asTypedText(typed)), false);
    assert.equal(changes.asTypedText("hi"), "hi");
  }
};

export async function testMessageChanges() {
  const failed = [];
  for (const [name, test] of Object.entries(tests)) {
    try {
      await test();
    } catch (err) {
      console.error(`FAIL ${name}`, err);
      failed.push(name);
    }
  }
  assert.deepEqual(failed, []);
  console.log(`PASS testMessageChanges (${Object.keys(tests).length})`);
}
