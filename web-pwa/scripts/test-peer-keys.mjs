// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/** A contact's key must match its ID: the rules of the Android app (PeerKeyPolicy.kt) in the web app. */
import { createSosBook } from "../src/emergency/sosBook.js";
import assert from "node:assert/strict";

import * as dr from "../src/crypto/doubleRatchet.js";
import { certifies, decide, deriveNodeId, idHex, sameId } from "../src/crypto/peerKeyPolicy.js";
import { createPeerKeyBook } from "../src/crypto/peerKeyBook.js";
import { checkReplacement, createReplacementProof } from "../src/crypto/nodeReplacement.js";
import { admitPacket, createSessionResetLimiter, describePeer, takeSignedPreKey } from "../src/net/peerGate.js";
import { openDirectMessage, openOnce } from "../src/net/directMessage.js";
import { applyDelete, applyReceipt, moveChat } from "../src/net/chatChanges.js";
import { signPacket } from "../src/net/signedPacket.js";
import { nodeReplacedPacket, planIdentityMove, retargetOutbox } from "../src/net/identityMove.js";
import { refreshAccountRecord } from "../src/net/accountRecord.js";
import { TRANSLATIONS } from "../src/i18n.js";
import { createContacts } from "../src/net/contacts.js";
import { createMoveAnnouncer } from "../src/net/moveAnnouncer.js";
import { flushOutbox } from "../src/net/outbox.js";
import { lookupPublicUser, publicRecord } from "../src/net/cloudflareRealtime.js";
import { canonicalThreads, hasContact, unlistedThreads } from "../src/net/chatChanges.js";
import * as chatChanges from "../src/net/chatChanges.js";
import * as outbox from "../src/net/outbox.js";
import * as oldAddress from "../src/net/oldAddress.js";

async function person(nodeId) {
  const kp = await dr.generateIdentityKeyPair();
  return { priv: kp.privKeyB64, pub: kp.pubKeyB64, id: nodeId || (await deriveNodeId(kp.pubKeyB64)) };
}

/** A packet as [p] sends it: signed unless `sign` is false, with its key attached unless `attach` is false. */
async function packet(p, type, { payload = "", sign = true, attach = true, ...rest } = {}) {
  const pkt = { srcNodeId: p.id, srcCallsign: "c", dstNodeId: "ALL", type, payload, ...(attach ? { pk: p.pub } : {}), ...rest };
  return signPacket(sign ? p.priv : "", pkt);
}

const bookWith = async (...contacts) => {
  const book = createPeerKeyBook();
  for (const c of contacts) await book.offer(c.id, c.pub);
  return book;
};

/** A relay directory: who holds which @username. */
async function directory(...owners) {
  const records = new Map();
  let down = false;
  const add = async (name, p) => records.set(name, {
    username: name, nodeId: p.id, publicKeyBase64: p.pub, claimedAt: 7,
    sig: await dr.signMessageWithEcKey(p.priv, `PM_CLAIM_V2|${name}|${p.id}|${p.pub}|7`)
  });
  for (const [name, p] of owners) await add(name, p);
  return {
    records, add,
    setDown: (v) => { down = v; },
    lookup: async (name) => {
      if (down) throw new Error("offline");
      return records.get(name) || null;
    }
  };
}

const heartbeat = (p, su, options = {}) => packet(p, "HEARTBEAT", { payload: "MESH_HEARTBEAT", su, ...options });

async function contactsWith(dir, book = createPeerKeyBook(), extra = {}) {
  const peers = new Map();
  let now = 1_000_000;
  const contacts = createContacts({ book, peers, lookup: dir.lookup, canLookup: () => true, now: () => now, ...extra });
  const receive = async (pkt) => (await contacts.receive(pkt)).confirming;
  return { contacts, book, peers, receive, wait: (ms) => { now += ms; } };
}

/** The ID a 2.4.9 phone puts in its @username record: made from the name, not from the key. */
async function madeUpId(name) {
  const hash = await dr.sha256Bytes(new TextEncoder().encode(name.toUpperCase()));
  return "0x" + Array.from(hash.slice(0, 8), (b) => b.toString(16).padStart(2, "0")).join("").toUpperCase();
}

const relayRecord = async (p, name, nodeId = p.id, claimedAt = 7) => ({
  username: name, nodeId, publicKeyBase64: p.pub, claimedAt, displayName: name,
  sig: await dr.signMessageWithEcKey(p.priv, `PM_CLAIM_V2|${name}|${nodeId}|${p.pub}|${claimedAt}`)
});

/** A direct message as [from] writes it to [to], in a session of its own or in `session`. */
async function sealTo(from, to, text, session) {
  const sess = session || (await dr.initDoubleRatchetInitiator("me", await dr.ecdhSharedBits(from.priv, to.pub), to.pub));
  return dr.doubleRatchetEncrypt(sess, text);
}

/** What main.js does with a direct message: opens it and says whose it is. */
async function openAt(contacts, book, me, pkt, sessions = new Map()) {
  const received = await contacts.receive(pkt);
  const opened = await openDirectMessage(pkt, {
    book, sessions, sessionId: received.sessionId, altSessionId: received.altSessionId, via: received.via,
    myPrivB64: me.priv, myPubB64: me.pub, resolveSpk: () => null
  });
  if (!opened.text) return { opened, received };
  const from = await contacts.opened(pkt, opened.key);
  await from.confirming;
  return { opened, received, id: from.id };
}

/** Bob's 2.4.9 phone between sign-up and its next start: it runs under the ID made from his name. */
async function bobUnderHisOldAddress(extra = {}) {
  const bob = await person();
  const madeUp = await madeUpId("bob");
  const dir = await directory();
  dir.records.set("bob", await relayRecord(bob, "bob", madeUp));
  const changes = [];
  const all = await contactsWith(dir, createPeerKeyBook(), { onRoute: (id) => changes.push(id), ...extra });
  return { ...all, bob, madeUp, dir, changes, atOld: { ...bob, id: madeUp } };
}

/**
 * Me, writing by @username with Bob's 2.4.9 web app, which reads its inbox like that version does: it takes srcNodeId
 * first, ignores its own ID, opens everything else whatever its address, and a message that does not open jams it for
 * good. `write` leaves the copies in his inbox; `reads` lets him read it.
 */
async function meAndAnOldWebApp() {
  const me = await person();
  const side = await bobUnderHisOldAddress();
  const { contacts, book, bob, madeUp, dir } = side;
  await contacts.startByName(dir.records.get("bob"));
  const sessions = new Map();
  const inbox = [];
  const his = { shown: [], session: null, jammed: false };
  const messages = [];
  const post = async (pkt, duringFirst = async () => {}) => {
    const copies = oldAddress.copiesTo({ srcNodeId: me.id, dstNodeId: bob.id, ...pkt }, contacts.delivery(bob.id).destinations);
    for (const { copy, beside } of copies) {
      inbox.push(oldAddress.inboxForm(await signPacket(me.priv, { ...copy, pk: me.pub }), beside));
      if (copy === copies[0].copy) await duringFirst();
    }
  };
  const send = async (m, duringFirst) => {
    const before = contacts.delivery(bob.id);
    await post(m.outPkt, duringFirst);
    outbox.noteSent(m, "inbox", before, contacts.delivery(bob.id));
  };
  return {
    ...side, me, his, messages, inbox, sessions, post,
    async write(text, duringFirst) {
      const slot = contacts.sessionId(bob.id);
      const enc = await sealTo(me, bob, text, sessions.get(slot));
      sessions.set(slot, enc.session);
      const packetId = `web_${messages.length}`;
      const m = { packetId, isSelf: true, ts: Date.now(), tries: 1, threadId: `dm_${bob.id}`,
        outPkt: { packetId, dstNodeId: bob.id, type: "E2EE_DM", payload: enc.payload } };
      messages.push(m);
      await send(m, duringFirst);
    },
    async reads() {
      while (inbox.length && !his.jammed) {
        const pkt = inbox[0];
        if (idHex(pkt.srcNodeId || pkt.srcId) !== idHex(madeUp)) {
          if (pkt.type === "CHAT_DELETE") his.shown = his.shown.filter((m) => m.id !== pkt.payload);
          else {
            const session = his.session ||
              (await dr.initDoubleRatchetResponder("me", await dr.ecdhSharedBits(bob.priv, me.pub), bob.priv, bob.pub));
            const opened = (await dr.doubleRatchetDecrypt(session, pkt.payload)) ||
              (await dr.tryHealResponderAndDecrypt("me", pkt.payload, bob.priv, bob.pub, me.pub));
            his.jammed = !opened;
            if (!opened) return;
            his.session = opened.session;
            his.shown.push({ id: pkt.packetId, text: opened.plaintext });
          }
        }
        inbox.shift();
      }
    },
    /** He answers, and I read it: what has to go out again then goes out again. */
    async answers(text) {
      const enc = await sealTo(bob, me, text, his.session);
      his.session = enc.session;
      const got = await openAt(contacts, book, me,
        await packet({ ...bob, id: madeUp }, "E2EE_DM", { payload: enc.payload, su: "bob", sign: false }), sessions);
      assert.equal(got.opened.text, text);
      outbox.requeue(messages, bob.id, contacts.delivery(bob.id));
      for (const m of messages.filter((x) => x.deliveryStatus === "WAITING")) await send(m);
    },
    texts: () => his.shown.map((m) => m.text)
  };
}

/**
 * Me and Bob, both with the current web app. Bob runs under the ID of his key, but his username record still names the
 * made-up one, so what I write before I hear him goes to both. Each side does what main.js does.
 */
async function meAndACurrentWebApp() {
  const me = await person();
  const side = await bobUnderHisOldAddress();
  const { bob, dir } = side;
  await side.contacts.startByName(dir.records.get("bob"));
  await dir.add("me", me);
  const app = (self, name, { contacts, book }) => ({ self, name, contacts, book, sessions: new Map(), messages: [], resyncs: [], receipts: [] });
  const mine = app(me, "me", side);
  const his = app(bob, "bob", await contactsWith(dir));
  let count = 0;
  const copiesFor = async (from, id, pkt) => Promise.all(
    oldAddress.copiesTo({ srcNodeId: from.self.id, dstNodeId: id, ...pkt }, from.contacts.delivery(id).destinations).map(
      async ({ copy, beside }) => oldAddress.senderFirst(
        oldAddress.inboxForm(await signPacket(from.self.priv, { ...copy, su: from.name, pk: from.self.pub }), beside))));
  return {
    ...side, me, mine, his, copiesFor,
    /** The copies of a new message, as they arrive in the inbox of the other side. */
    async write(from, to, text, packetId = `web_${count++}`) {
      const slot = from.contacts.sessionId(to.self.id);
      const enc = await sealTo(from.self, to.self, text, from.sessions.get(slot));
      from.sessions.set(slot, enc.session);
      return copiesFor(from, to.self.id, { type: "E2EE_DM", packetId, payload: enc.payload });
    },
    async read(at, pkts) {
      for (const pkt of pkts) {
        const received = await at.contacts.receive(pkt);
        const opened = await openOnce(pkt, {
          messages: () => at.messages, book: at.book, sessions: at.sessions, sessionId: received.sessionId,
          altSessionId: received.altSessionId, via: received.via, myPrivB64: at.self.priv, myPubB64: at.self.pub,
          resolveSpk: () => null
        });
        if (opened.failed) at.resyncs.push(pkt.packetId);
        else at.receipts.push(pkt.packetId);
        if (!opened.text) continue;
        const from = await at.contacts.opened(pkt, opened.key);
        await from.confirming;
        if (opened.again) continue;
        at.messages.push({ packetId: pkt.packetId, threadId: `dm_${from.id}`, text: opened.text, isSelf: false, fromKey: opened.key, wire: opened.wire });
      }
    },
    shown: (at) => at.messages.map((m) => m.text)
  };
}

export const PEER_KEY_TESTS = {
  async anAnswerFromTheRealAddressOpensAlthoughTheRecordNamesTheOldOne() {
    for (const heard of ["not", "unsigned", "signed"]) {
      const chat = await meAndACurrentWebApp();
      const { mine, his, bob } = chat;
      await chat.read(his, await chat.write(mine, his, "one"));
      if (heard !== "not") await chat.receive(await heartbeat(bob, "bob", { sign: heard === "signed" }));
      // The next message and his answer cross.
      const second = await chat.write(mine, his, "two");
      await chat.read(mine, await chat.write(his, mine, "answer"));
      await chat.read(his, second);
      await chat.read(his, await chat.write(mine, his, "three"));
      await chat.read(mine, await chat.write(his, mine, "bye"));
      assert.deepEqual([mine.resyncs, his.resyncs], [[], []], heard);
      assert.deepEqual([chat.shown(mine), chat.shown(his)], [["answer", "bye"], ["one", "two", "three"]], heard);
    }
  },

  async aCallSignalFromTheOldAddressDoesNotLoseTheSessionOfAnAnswer() {
    const chat = await meAndACurrentWebApp();
    const { mine, his, atOld, madeUp } = chat;
    await chat.read(his, await chat.write(mine, his, "one"));
    const answer = await chat.write(his, mine, "answer");
    // Another device on the same account, under the old address: what I write now has a session of its own.
    await chat.receive(await packet(atOld, "CALL_END", { payload: "{}", su: "bob" }));
    assert.deepEqual(chat.contacts.delivery(chat.bob.id).destinations, [madeUp]);
    await chat.write(mine, his, "two");
    await chat.read(mine, answer);
    assert.deepEqual([chat.shown(mine), mine.resyncs], [["answer"], []]);
  },

  async aCurrentWebAppShowsBothCopiesOnce() {
    const chat = await meAndACurrentWebApp();
    const { mine, his, me, bob } = chat;
    for (const text of ["one", "two", "three"]) await chat.read(his, await chat.write(mine, his, text));
    assert.deepEqual(chat.shown(his), ["one", "two", "three"]);
    assert.deepEqual(his.resyncs, []);
    assert.deepEqual(his.receipts, ["web_0-old", "web_0", "web_1-old", "web_1", "web_2-old", "web_2"], "each copy is confirmed");
    // The skipped copies left the session alone.
    await chat.read(mine, await chat.write(his, mine, "answer"));
    assert.deepEqual(chat.shown(mine), ["answer"]);
    // Now I write to his real address only, and an unsend still finds what he has from the other copy.
    assert.deepEqual(chat.contacts.delivery(bob.id).destinations, [bob.id]);
    const [unsend] = await chat.copiesFor(mine, bob.id, { type: "CHAT_DELETE", payload: "web_1" });
    his.messages = await applyDelete(his.messages, unsend, me.id);
    assert.deepEqual(chat.shown(his), ["one", "three"]);
  },

  async onlyWhatWasShownIsSkipped() {
    const chat = await meAndACurrentWebApp();
    const { mine, his, me, bob } = chat;
    const mallory = await person();
    // Someone else uses the packet ID first, under his own ID and under mine.
    const forged = (from, rest) => packet(from, "E2EE_DM", { packetId: "web_0", dstNodeId: bob.id, ...rest });
    const seal = async () => ({ payload: (await sealTo(mallory, bob, "x")).payload });
    await chat.read(his, [await forged(mallory, await seal()), await forged({ ...mallory, id: me.id }, await seal())]);
    assert.ok(!his.messages.some((m) => m.threadId === `dm_${me.id}`));
    his.messages = [{ packetId: "web_0", threadId: `dm_${mallory.id}`, text: "x", isSelf: false, fromKey: mallory.pub, wire: "w" }];
    his.resyncs = [];
    // A message that does not open is not taken as shown, so that it can be sent again.
    const lost = await chat.copiesFor(mine, bob.id, { type: "E2EE_DM", packetId: "web_0", payload: (await sealTo(me, mallory, "one")).payload });
    await chat.read(his, lost);
    assert.deepEqual(his.resyncs, ["web_0-old", "web_0"]);
    assert.deepEqual(chat.shown(his), ["x"]);
    mine.sessions.clear();
    await chat.read(his, await chat.write(mine, his, "one", "web_0"));
    assert.deepEqual(chat.shown(his), ["x", "one"]);
    // Sent again in a new session, because its receipt was lost: shown once, and he goes on in the new session.
    mine.sessions.clear();
    await chat.read(his, await chat.write(mine, his, "one", "web_0"));
    assert.deepEqual(chat.shown(his), ["x", "one"]);
    await chat.read(mine, await chat.write(his, mine, "answer"));
    assert.deepEqual(chat.shown(mine), ["answer"]);
    assert.deepEqual(mine.resyncs, []);
    // Another text under the same packet ID is another message.
    await chat.read(his, await chat.write(mine, his, "different", "web_0"));
    assert.deepEqual(chat.shown(his), ["x", "one", "different"]);
  },

  async copiesThatArriveTogetherAreShownOnce() {
    const chat = await meAndACurrentWebApp();
    const { mine, his } = chat;
    const pkts = await chat.write(mine, his, "one");
    const options = { messages: () => his.messages, book: his.book, sessions: his.sessions, sessionId: "s", myPrivB64: his.self.priv, myPubB64: his.self.pub, resolveSpk: () => null };
    // The first one is shown while the second one is being opened.
    const second = openOnce(pkts[1], { ...options, book: { get: (id) => his.book.get(id), offer: async (...args) => {
      const first = await openOnce(pkts[0], options);
      his.messages.push({ packetId: pkts[0].packetId, threadId: "dm_x", text: first.text, isSelf: false, fromKey: first.key, wire: first.wire });
      return his.book.offer(...args);
    } } });
    assert.ok((await second).again);
  },

  async firstMessagesThatCrossDoNotJamAnOldWebApp() {
    for (const crossing of [["one"], ["one", "two"]]) {
      const chat = await meAndAnOldWebApp();
      await chat.write("zero");
      await chat.reads();
      // He answers before he has read what I wrote next.
      for (const text of crossing) await chat.write(text);
      await chat.answers("answer");
      await chat.reads();
      for (const text of ["three", "four"]) {
        await chat.write(text);
        await chat.reads();
      }
      assert.equal(chat.his.jammed, false, `${crossing}`);
      assert.deepEqual(chat.texts(), ["zero", ...crossing, "three", "four"], "each once");
    }
  },

  async anAddressSettledBetweenTwoCopiesDoesNotJamAnOldWebApp() {
    const chat = await meAndAnOldWebApp();
    await chat.write("m0");
    await chat.reads();
    await chat.answers("answer");
    // A signed call signal from him arrives while the first copy is being sent.
    await chat.write("m1", async () => {
      await chat.receive(await packet(chat.atOld, "CALL_END", { payload: "{}", su: "bob" }));
      assert.deepEqual(chat.contacts.delivery(chat.bob.id).destinations, [chat.madeUp]);
    });
    await chat.reads();
    for (const text of ["m2", "m3"]) {
      await chat.write(text);
      await chat.reads();
    }
    assert.equal(chat.his.jammed, false);
    assert.deepEqual(chat.texts(), ["m0", "m1", "m2", "m3"]);
  },

  async anUnsendReachesBothCopiesOfAMessage() {
    const chat = await meAndAnOldWebApp();
    await chat.write("secret");
    await chat.reads();
    await chat.answers("answer");
    await chat.write("secret2");
    await chat.reads();
    await chat.post({ type: "CHAT_DELETE", payload: "web_1" });
    await chat.reads();
    assert.deepEqual(chat.texts(), ["secret"], "after his answer");
    await chat.post({ type: "CHAT_DELETE", payload: "web_0" });
    await chat.reads();
    assert.deepEqual(chat.texts(), []);
    // One he has under the ID of the copy for his real address, from before both were used.
    chat.his.shown.push({ id: "web_7", text: "early" });
    await chat.post({ type: "CHAT_DELETE", payload: "web_7" });
    await chat.reads();
    assert.deepEqual(chat.texts(), []);
  },

  async aStrangerCannotTakeAChatFromAMadeUpId() {
    const me = await person();
    const mallory = await person();
    const madeUp = await madeUpId("alice");
    // His key got saved for the made-up ID by one first-use packet.
    const book = await bookWith({ id: madeUp, pub: mallory.pub }, mallory);
    const proof = await createReplacementProof(madeUp, mallory.id, mallory.pub, mallory.priv);
    const announce = await packet(mallory, "NODE_REPLACED", { payload: madeUp, ekeys: proof });
    assert.equal(await checkReplacement(announce, book, me.id), null);
    // A long ID that its key proves still moves.
    const alice = await person();
    const next = await person();
    const real = await packet(next, "NODE_REPLACED", {
      payload: alice.id, ekeys: await createReplacementProof(alice.id, next.id, alice.pub, alice.priv)
    });
    assert.ok(await checkReplacement(real, await bookWith(alice, next), me.id));
  },

  async aMessageIsResentOnlyToTheKeyItWasFor() {
    const alice = await person();
    const carol = await person("0x7C7C");
    const mallory = await person("0x7C7C");
    const mine = (packetId, threadId, more = {}) => ({ packetId, threadId, isSelf: true, deliveryStatus: "ON ITS WAY", ...more });
    const ids = async (messages, contact, failed = "") =>
      (await chatChanges.resendTargets(messages, contact.id, contact.pub, failed)).map((m) => m.packetId);
    // A long ID that the key proves: nobody else can have that ID.
    assert.deepEqual(await ids([mine("a", `dm_${alice.id}`)], alice), ["a"]);
    assert.deepEqual(await ids([mine("a", `dm_${alice.id}`)], { ...alice, pub: mallory.pub }), []);
    // Four characters are free to take: only the key that the message was written to.
    const toCarol = [mine("old", "dm_0x7C7C"), mine("new", "dm_0x7C7C", { toKey: carol.pub })];
    assert.deepEqual(await ids(toCarol, carol), ["new"]);
    assert.deepEqual(await ids(toCarol, mallory), []);
    // Taking the chat along to a certified ID does not change that.
    const next = { ...mallory, id: await deriveNodeId(mallory.pub) };
    moveChat(toCarol, "0x7C7C", next.id, { oldKey: mallory.pub, newKey: mallory.pub });
    assert.equal(toCarol[0].threadId, `dm_${next.id}`);
    assert.deepEqual(await ids(toCarol, next), []);
    // Carol's own move keeps hers, also over a later change of key that her old key confirms.
    const hers = [mine("old", "dm_0x7C7C"), mine("new", "dm_0x7C7C", { toKey: carol.pub })];
    const moved = { ...carol, id: await deriveNodeId(carol.pub) };
    moveChat(hers, "0x7C7C", moved.id, { oldKey: carol.pub, newKey: carol.pub });
    assert.deepEqual(await ids(hers, moved), ["new"]);
    const later = await person();
    moveChat(hers, moved.id, later.id, { oldKey: carol.pub, newKey: later.pub });
    assert.deepEqual(await ids(hers, later), ["new"]);
    // The copy for an old address has an ID of its own; its resync names that one.
    assert.deepEqual(await ids([mine("a", `dm_${alice.id}`), mine("b", `dm_${alice.id}`)], alice, oldAddress.oldCopyId("b")), ["b"]);
  },

  async automaticAnswersToStrangersDoNotStarveHonestChecks() {
    for (const type of ["KEY_REQ", "E2EE_DM"]) {
      const [me, alice, carol] = [await person(), await person(), await person()];
      const dir = await directory(["alice", alice], ["carol", carol]);
      const asked = [];
      const { contacts, book, receive, wait } = await contactsWith(
        { lookup: async (n) => { asked.push(n); return dir.lookup(n); } }, createPeerKeyBook(), { hasChat: (id) => idHex(id) === idHex(alice.id) });
      for (let i = 0; i < 60; i++) {
        const stranger = await person();
        if (type === "E2EE_DM") {
          const pkt = await packet(stranger, type, { payload: (await sealTo(stranger, me, "hi")).payload, su: `junk${i}` });
          await openAt(contacts, book, me, pkt);
        } else await receive(await heartbeat(stranger, `junk${i}`, {}));
        await contacts.routeWhenChecked(stranger.id);
      }
      assert.ok(asked.length <= 10, `${type}: ${asked.length} lookups for strangers`);
      wait(1000);
      await receive(await heartbeat(alice, "alice"));
      assert.equal(contacts.route(alice.id).username, "alice", `${type}: a contact with a chat`);
      await receive(await heartbeat(carol, "carol"));
      assert.equal(contacts.route(carol.id).username, "");
      assert.equal((await contacts.routeWhenChecked(carol.id, { written: true })).username, "carol", `${type}: my own message`);
    }
  },

  async aChatCountsAsMineOnceIWroteInIt() {
    const messages = [{ threadId: "dm_0x1A2B", isSelf: false }, { threadId: "dm_0x7C7C", isSelf: true },
      { threadId: "dm_0x7D7D", isSelf: false, system: true }, { threadId: "channel_primary", isSelf: true }];
    assert.equal(chatChanges.wroteTo(messages, "0x1A2B"), false, "a stranger's message makes no contact");
    assert.equal(chatChanges.wroteTo(messages, "0x7c7c"), true);
    assert.equal(chatChanges.hasMessages(messages, "0x1A2B"), true);
    assert.equal(chatChanges.hasMessages(messages, "0x7D7D"), false);
  },

  async aPhoneUnderItsOldAddressGetsReplies() {
    const { contacts, book, peers, bob, madeUp, atOld, changes } = await bobUnderHisOldAddress();
    const pkt = await packet(atOld, "GPS_BEACON", { su: "bob" });
    const received = await contacts.receive(pkt);
    await received.confirming;
    assert.equal(received.id, bob.id, "filed under the ID of the key");
    assert.deepEqual(contacts.route(bob.id), { username: "bob", key: bob.pub });
    assert.deepEqual(contacts.delivery(bob.id), { destinations: [madeUp], blocked: false, sure: true });
    assert.equal(await contacts.mayWrite(bob.id), true);
    assert.equal(await contacts.mayWrite(madeUp), false, "the old thread stays frozen");
    assert.equal(peers.has(idHex(madeUp)), false, "one contact, not two");
    assert.ok(contacts.sessionId(bob.id).startsWith(idHex(madeUp)), "the session belongs to the wire ID");
    assert.ok(changes.includes(bob.id));
    // Its unsigned packets are from the same contact now.
    const later = await contacts.receive(await heartbeat(atOld, "bob", { sign: false }));
    assert.equal(later.id, bob.id);
    assert.equal(peers.size, 1);
    assert.equal(book.get(madeUp), undefined);
  },

  async aDirectMessageProvesAnOldAddressToo() {
    const me = await person();
    const { contacts, book, bob, madeUp, atOld } = await bobUnderHisOldAddress();
    const sessions = new Map();
    const first = await sealTo(bob, me, "hello");
    // 2.4.9 phones do not sign their messages.
    const pkt = await packet(atOld, "E2EE_DM", { payload: first.payload, su: "bob", sign: false });
    const one = await openAt(contacts, book, me, pkt, sessions);
    assert.deepEqual([one.opened.text, one.id], ["hello", bob.id]);
    assert.deepEqual(contacts.delivery(bob.id).destinations, [madeUp, bob.id], "not signed: it could be a repeated one");
    assert.deepEqual([...sessions.keys()], [contacts.sessionId(bob.id)]);
    // A stranger's message from the same ID does not disturb that session.
    const mallory = await person();
    const other = await openAt(contacts, book, me,
      await packet({ ...mallory, id: madeUp }, "E2EE_DM", { payload: (await sealTo(mallory, me, "x")).payload, su: "bob" }), sessions);
    assert.equal(other.id, mallory.id, "a chat of his own");
    assert.equal(await contacts.mayWrite(mallory.id), false, "the name is not his");
    const second = await dr.doubleRatchetEncrypt(first.session, "again");
    const two = await openAt(contacts, book, me, await packet(atOld, "E2EE_DM", { payload: second.payload, sign: false }), sessions);
    assert.deepEqual([two.opened.text, two.id], ["again", bob.id]);
    // After its restart the phone goes on with the session under its real ID.
    const third = await dr.doubleRatchetEncrypt(second.session, "restarted");
    const three = await openAt(contacts, book, me, await packet(bob, "E2EE_DM", { payload: third.payload, sign: false }), sessions);
    assert.deepEqual([three.opened.text, three.id], ["restarted", bob.id]);
  },

  async withoutTheRecordNothingGoesToAnOldAddress() {
    const me = await person();
    const { contacts, book, bob, madeUp, atOld, dir, wait } = await bobUnderHisOldAddress();
    const record = dir.records.get("bob");
    dir.setDown(true);
    const got = await openAt(contacts, book, me,
      await packet(atOld, "E2EE_DM", { payload: (await sealTo(bob, me, "hello")).payload, su: "bob", sign: false }));
    assert.equal(got.id, bob.id);
    assert.equal(contacts.delivery(bob.id).blocked, true);
    assert.equal(await contacts.mayWrite(bob.id), false);
    // The relay answers again: writing to him checks once more.
    dir.setDown(false);
    wait(61_000);
    await contacts.routeWhenChecked(bob.id, { written: true });
    assert.equal(await contacts.mayWrite(bob.id), true);
    assert.deepEqual(contacts.delivery(bob.id).destinations, [madeUp, bob.id]);

    // A record with another key, one that is not signed, and a proof that is only a claim.
    const mallory = await person();
    const forged = [await relayRecord(mallory, "bob", madeUp), { ...record, sig: "AAAA" }, { ...record, nodeId: mallory.id }];
    for (const bad of forged) {
      const next = await bobUnderHisOldAddress();
      next.dir.records.set("bob", bad);
      await next.receive(await packet({ ...bob, id: madeUp }, "GPS_BEACON", { su: "bob" }));
      assert.equal(await next.contacts.mayWrite(bob.id), false);
    }
    const unsigned = await bobUnderHisOldAddress();
    await unsigned.receive(await heartbeat(unsigned.atOld, "bob", { sign: false }));
    assert.equal(await unsigned.contacts.mayWrite(madeUp), false);
    assert.equal(unsigned.book.get(unsigned.bob.id), undefined, "an unsigned packet makes no chat");
    const stale = await bobUnderHisOldAddress();
    await stale.receive(await packet(stale.atOld, "GPS_BEACON", { su: "bob", timestamp: Date.now() - 3600_000 }));
    assert.equal(stale.book.get(stale.bob.id), undefined, "nor does an old one");
  },

  async aStrangerCannotClearSomeonesSosFromTheShortId() {
    const victim = await person();
    const mallory = await person(`0x${victim.id.slice(-4)}`);
    const book = await bookWith(victim);
    const sos = await admitPacket(await packet(victim, "SOS", { payload: "help" }), book);
    const clear = await admitPacket(await packet(mallory, "SOS_CLEAR"), book);
    const rows = [{ sos: true, sosConfirmed: sos.confirmed, sosFrom: victim.id, sosKey: sos.proofKey, sosAt: 1 }];
    const ended = createSosBook().clear(rows, {
      srcId: mallory.id, key: clear.proofKey || "", confirmed: clear.confirmed, certified: false, timestamp: 2
    });
    assert.equal(ended.length, 0);
    assert.equal(rows[0].sos, true);
  },

  async anOldAddressClearsItsSosAsItRaisedIt() {
    const { contacts, receive, atOld, bob } = await bobUnderHisOldAddress();
    await receive(await packet(atOld, "GPS_BEACON", { su: "bob" }));
    for (const type of ["SOS", "SOS_CLEAR"]) {
      const got = await contacts.receive(await packet(atOld, type, { su: "bob", payload: "help" }));
      assert.equal(got.id, bob.id, type);
      assert.equal(got.gate.confirmed, true, type);
      assert.equal(got.gate.proofKey, atOld.pub, type);
    }
  },

  async aThiefOfAUsernameGetsOnlyANewChat() {
    const { contacts, receive, bob, madeUp, atOld, dir, wait } = await bobUnderHisOldAddress();
    await receive(await packet(atOld, "GPS_BEACON", { su: "bob" }));
    const mallory = await person();
    dir.records.set("bob", await relayRecord(mallory, "bob", madeUp, 9));
    wait(61 * 60_000);
    const received = await contacts.receive(await packet({ ...mallory, id: madeUp }, "GPS_BEACON", { su: "bob" }));
    await received.confirming;
    assert.equal(received.id, mallory.id);
    assert.equal(contacts.route(mallory.id).key, mallory.pub);
    await contacts.retry();
    assert.equal(await contacts.mayWrite(bob.id), false, "the name is not Bob's any more");
    assert.equal(contacts.route(bob.id).key, bob.pub);
    assert.equal(await contacts.mayWrite(madeUp), false);
  },

  async anotherContactsIdIsNoOldAddress() {
    const alice = await person();
    const mallory = await person();
    const { contacts, book, peers } = await contactsWith(await directory(["alice", alice]), await bookWith(alice));
    const received = await contacts.receive(await packet({ ...mallory, id: alice.id }, "GPS_BEACON", { su: "alice" }));
    assert.equal(received.gate.drop, true);
    assert.equal(book.get(mallory.id), undefined);
    assert.equal(peers.size, 0);
  },

  async aRestartedPhoneIsReachedUnderItsRealId() {
    const { contacts, receive, bob, madeUp, atOld } = await bobUnderHisOldAddress();
    await receive(await packet(atOld, "GPS_BEACON", { su: "bob" }));
    // Its heartbeat is not signed, so it could be forged: both addresses are used.
    await receive(await heartbeat(bob, "bob", { sign: false }));
    assert.deepEqual(contacts.delivery(bob.id), { destinations: [madeUp, bob.id], blocked: false, sure: true });
    await receive(await packet(bob, "GPS_BEACON", { su: "bob" }));
    assert.deepEqual(contacts.delivery(bob.id).destinations, [bob.id]);
    assert.equal(contacts.sessionId(bob.id), idHex(bob.id));
  },

  async aChatByNameUsesBothAddressesUntilTheContactIsHeard() {
    const { contacts, receive, bob, madeUp, atOld, dir } = await bobUnderHisOldAddress();
    await contacts.startByName(dir.records.get("bob"));
    const both = { destinations: [madeUp, bob.id], blocked: false, sure: true };
    assert.deepEqual(contacts.delivery(bob.id), both, "his record names the old address, and he was not heard yet");
    await receive(await heartbeat(bob, "bob", { sign: false }));
    assert.deepEqual(contacts.delivery(bob.id), { destinations: [bob.id], blocked: false, sure: true }, "heard under the ID of the key");
    await receive(await heartbeat(atOld, "bob", { sign: false }));
    assert.deepEqual(contacts.delivery(bob.id), both);
    await receive(await packet(atOld, "GPS_BEACON", { su: "bob" }));
    assert.deepEqual(contacts.delivery(bob.id), { destinations: [madeUp], blocked: false, sure: true });
    // A record with the real ID settles it.
    const web = await person();
    const plain = await contactsWith(await directory(["web", web]));
    await plain.contacts.startByName(await relayRecord(web, "web"));
    assert.deepEqual(plain.contacts.delivery(web.id), { destinations: [web.id], blocked: false, sure: true });
  },

  async aRepeatedOldMessageDoesNotRedirectAContact() {
    const me = await person();
    const { contacts, book, receive, bob, madeUp } = await bobUnderHisOldAddress();
    const sessions = new Map();
    const { payload } = await sealTo(bob, me, "yes, do it");
    await openAt(contacts, book, me, await packet(bob, "E2EE_DM", { payload, su: "bob", sign: false }), sessions);
    await receive(await heartbeat(bob, "bob", { sign: false }));
    assert.deepEqual(contacts.delivery(bob.id).destinations, [bob.id]);
    // Anyone who recorded the message can send it again from the ID made from Bob's name.
    const replay = { srcNodeId: madeUp, srcCallsign: "x", type: "E2EE_DM", payload, pk: bob.pub, packetId: "m1" };
    assert.equal((await openAt(contacts, book, me, replay, sessions)).id, bob.id);
    assert.ok(contacts.delivery(bob.id).destinations.includes(bob.id), "his real address is still used");
    // His own signature from the old address does narrow it, and one from the real ID ends it.
    await receive(await packet({ ...bob, id: madeUp }, "GPS_BEACON", { su: "bob" }));
    assert.deepEqual(contacts.delivery(bob.id).destinations, [madeUp]);
    await receive(await packet(bob, "GPS_BEACON", { su: "bob" }));
    assert.deepEqual(contacts.delivery(bob.id), { destinations: [bob.id], blocked: false, sure: true });
  },

  async anOldAddressThatTheRecordDoesNotNameIsNeverSure() {
    const me = await person();
    const bob = await person();
    const madeUp = await madeUpId("bob");
    // The account was published again with the real ID, and a 2.4.9 web app is still logged into it.
    const dir = await directory(["bob", bob]);
    for (const byName of [true, false]) {
      const { contacts, book, receive } = await contactsWith(dir);
      if (byName) await contacts.startByName(dir.records.get("bob"));
      const { payload } = await sealTo(bob, me, "hello");
      await openAt(contacts, book, me, await packet({ ...bob, id: madeUp }, "E2EE_DM", { payload, su: "bob", sign: false }));
      assert.equal(contacts.delivery(bob.id).sure, false);
      assert.equal(await contacts.addressLine(bob.id), "addressUnproven");
      // An unsigned heartbeat under the real ID can be forged: messages go there, but do not look on their way.
      await receive(await heartbeat(bob, "", { sign: false }));
      assert.deepEqual(contacts.delivery(bob.id), { destinations: [bob.id], blocked: false, sure: false });
      assert.equal(await contacts.addressLine(bob.id), "addressUnsure");
      await receive(await packet(bob, "GPS_BEACON", { su: "bob" }));
      assert.deepEqual(contacts.delivery(bob.id), { destinations: [bob.id], blocked: false, sure: true });
    }
  },

  async anAddressThatChangesWhileSendingIsUsedNext() {
    const { contacts, receive, bob, atOld } = await bobUnderHisOldAddress();
    await receive(await packet(atOld, "GPS_BEACON", { su: "bob" }));
    const m = { isSelf: true, ts: Date.now(), tries: 3, lastTry: 0, deliveryStatus: "WAITING", outPkt: { type: "E2EE_DM", dstNodeId: bob.id } };
    await flushOutbox([m], {
      delivery: contacts.delivery, announce: async () => {},
      send: async () => { await receive(await packet(bob, "GPS_BEACON", { su: "bob" })); return "inbox"; }
    });
    assert.deepEqual([m.deliveryStatus, m.lastTry], ["WAITING", 0], "it went to the address he just left");
    assert.equal(m.tries, 4, "a change of address gives no new tries");
  },

  async onlyOneOfTwoCopiesIsReadByAnOldWebApp() {
    const me = await person();
    const signed = await packet(me, "E2EE_DM", { payload: "p", dstNodeId: "0x5CD252FB0CE89324" });
    const old = "0x1111222233334444";
    const copy = oldAddress.unreadUnder(signed, old);
    // 2.4.9 web apps take srcNodeId first and ignore packets from their own ID. Phones take srcId first.
    assert.equal(copy.srcNodeId || copy.srcId, old);
    assert.equal(copy.srcId || copy.srcNodeId, me.id);
    // This app reads it as phones do, and the signature is the sender's.
    const read = oldAddress.senderFirst(copy);
    assert.equal(read.srcNodeId, me.id);
    assert.equal(await dr.verifyCallHeader(me.pub, read), true);
    assert.equal(oldAddress.senderFirst({ srcNodeId: me.id }).srcNodeId, me.id);
    assert.equal(oldAddress.senderFirst({}).srcNodeId, "");
  },

  async whatIsSentToAnOldAddressIsNamedApart() {
    const pkt = { packetId: "web_1_2", dstNodeId: "0xKEY", type: "E2EE_DM", payload: "p" };
    assert.equal(oldAddress.addressedTo(pkt, "0xKEY"), pkt);
    // Phones drop a packet ID they have seen before they look at its address.
    const copy = oldAddress.addressedTo(pkt, "0xOLD");
    assert.deepEqual([copy.dstNodeId, copy.packetId !== pkt.packetId, oldAddress.ownPacketId(copy.packetId)], ["0xOLD", true, "web_1_2"]);
    assert.equal(oldAddress.addressedTo({ ...pkt, type: "CHAT_DELETE", payload: "web_9" }, "0xOLD").payload, oldAddress.oldCopyId("web_9"));
    assert.equal(oldAddress.addressedTo({ ...pkt, type: "CHAT_ACK", payload: "phone_9" }, "0xOLD").payload, "phone_9");
    const bob = await person();
    const madeUp = await madeUpId("bob");
    const messages = [{ packetId: "web_1_2", threadId: `dm_${bob.id}`, isSelf: true, deliveryStatus: "SENT" }];
    const receipt = await packet({ ...bob, id: madeUp }, "CHAT_READ", { payload: copy.packetId });
    assert.equal(await applyReceipt(messages, receipt, bob.pub), false, "without the proof it is another contact");
    assert.equal(await applyReceipt(messages, receipt, bob.pub, bob.id), true);
    assert.equal(messages[0].deliveryStatus, "RECEIVED", "no proof: delivered at most");
    const theirs = [{ packetId: "m1", threadId: `dm_${bob.id}`, isSelf: false, fromKey: bob.pub }];
    assert.equal((await applyDelete(theirs, await packet({ ...bob, id: madeUp }, "CHAT_DELETE", { payload: "m1" }), bob.id)).length, 0);
  },

  async aMessageDoesNotLookOnItsWayToAnUnsureAddress() {
    const id = "0x5CD252FB0CE89324";
    const old = "0x1111222233334444";
    const message = () => ({ isSelf: true, threadId: `dm_${id}`, ts: Date.now(), outPkt: { type: "E2EE_DM", dstNodeId: id }, deliveryStatus: "SENT" });
    const unsure = { destinations: [id], blocked: false, sure: false };
    const proven = { destinations: [old], blocked: false, sure: true };
    const m = message();
    outbox.noteSent(m, "inbox", unsure);
    assert.equal(m.deliveryStatus, "NOT CONFIRMED");
    assert.equal(outbox.selectDueOutbox([m], Date.now()).length, 0, "the relay holds it: no repeats meanwhile");
    outbox.requeue([m], id, proven);
    assert.deepEqual([m.deliveryStatus, outbox.selectDueOutbox([m], Date.now()).length], ["WAITING", 1]);
    outbox.noteSent(m, "inbox", proven);
    assert.equal(m.deliveryStatus, "ON ITS WAY");
    outbox.requeue([m], id, proven);
    assert.equal(m.deliveryStatus, "ON ITS WAY", "nothing changed");
    outbox.requeue([m], id, { ...proven, destinations: [old, id] });
    assert.equal(m.deliveryStatus, "WAITING", "the phone started again under another ID");
    // Sent before anything was known, then the contact is heard under the old address.
    const early = message();
    outbox.noteSent(early, "inbox", { ...unsure, sure: true });
    outbox.requeue([early], id, unsure);
    assert.equal(early.deliveryStatus, "NOT CONFIRMED");
    const read = { ...message(), deliveryStatus: "READ", sentTo: [id] };
    outbox.requeue([read], id, proven);
    outbox.noteSent(read, "inbox", unsure);
    assert.equal(read.deliveryStatus, "READ");
    const failed = message();
    outbox.noteSent(failed, "none", unsure);
    assert.equal(failed.deliveryStatus, "WAITING");
  },

  async anOldChatWithoutAKeyIsNotWrittenFrom() {
    const madeUp = await madeUpId("alice");
    const mallory = await person();
    const { contacts, receive } = await contactsWith(await directory(), createPeerKeyBook(),
      { hasMessages: (id) => idHex(id) === idHex(madeUp) });
    assert.equal(await contacts.mayWrite(madeUp), false, "a saved chat, no key");
    assert.equal(await contacts.mayWrite("0x5CD252FB0CE89324"), true, "a new one may ask for the key");
    assert.equal(await contacts.addressLine(madeUp), "oldAddressNoName");
    assert.equal(await contacts.oldAddressHint(madeUp), "");
    // The line never sends the user to a name that this ID is not made from.
    await receive(await heartbeat({ ...mallory, id: madeUp }, "mallory", { sign: false }));
    assert.equal(await contacts.oldAddressHint(madeUp), "");
    await receive(await heartbeat({ ...mallory, id: madeUp }, "alice", { sign: false }));
    assert.equal(await contacts.oldAddressHint(madeUp), "alice");
    assert.equal(await contacts.addressLine(madeUp), "oldAddress");
    assert.equal(await contacts.addressLine("0x1A2B"), "");
    // An ID that was heard with a key that does not prove it, with no chat.
    const other = await madeUpId("someone");
    await receive(await packet({ ...mallory, id: other }, "GPS_BEACON"));
    assert.equal(await contacts.mayWrite(other), false);
  },

  async theChatSaysWhyNothingIsSent() {
    const { contacts, receive, bob, atOld, dir } = await bobUnderHisOldAddress();
    await contacts.startByName(dir.records.get("bob"));
    assert.equal(await contacts.addressLine(bob.id), "", "both addresses are used");
    await receive(await packet(atOld, "GPS_BEACON", { su: "bob" }));
    assert.equal(await contacts.addressLine(bob.id), "");
    const lost = await bobUnderHisOldAddress();
    lost.dir.records.delete("bob");
    await lost.receive(await packet(lost.atOld, "GPS_BEACON", { su: "bob" }));
    assert.equal(await lost.contacts.addressLine(lost.bob.id), "addressUnproven");
    for (const key of ["oldAddress", "oldAddressNoName", "addressUnproven", "addressUnsure"]) {
      assert.ok(TRANSLATIONS.en[key] && TRANSLATIONS.el[key] && TRANSLATIONS.el[key] !== TRANSLATIONS.en[key], key);
      assert.ok(!/@username|\u2014/.test(TRANSLATIONS.en[key] + TRANSLATIONS.el[key]), key);
    }
  },

  async nodeIdIsMadeFromTheKey() {
    // The same vector is checked against derive64BitNodeId in WebPeerKeyInteropTest.kt.
    const pub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEaxfR8uEsQkf4vOblY6RA8ncDfYEt6zOg9KE5RdiYwpZP40Li/hp/m47n60p8D54WK84zV2sxXs7LtkBoN79R9Q==";
    assert.equal(await deriveNodeId(pub), "0x5CD252FB0CE89324");
    assert.equal(await certifies("0x5cd252fb0ce89324", pub), true);
    assert.equal(await certifies("0x9324", pub), false, "four characters certify nothing");
    assert.equal(idHex("node-ab"), "00AB");
    assert.equal(sameId("0x9324", "0x5CD252FB0CE89324"), true);
    assert.equal(sameId("0x1111222293249324", "0x5CD252FB0CE89324"), false);
  },

  async tableOfDecisions() {
    const me = await person();
    const other = await person();
    const short = "0x1A2B";
    assert.equal(await decide(me.id, me.pub, me.pub), "KEEP");
    assert.equal(await decide(me.id, me.pub, other.pub, { proven: true }), "REJECT", "a certified key is never replaced");
    assert.equal(await decide(me.id, other.pub, me.pub), "ACCEPT", "the certified key replaces one that is not");
    assert.equal(await decide(me.id, "", me.pub), "ACCEPT");
    assert.equal(await decide(short, "", other.pub), "ACCEPT");
    assert.equal(await decide(short, me.pub, other.pub, { verified: true, proven: true }), "HOLD_PENDING");
    assert.equal(await decide(short, me.pub, other.pub, { proven: true }), "ACCEPT_CHANGED");
    assert.equal(await decide(short, me.pub, other.pub), "REJECT");
  },

  async anAttachedKeyProvesNothing() {
    const alice = await person();
    const mallory = await person();
    const book = await bookWith(alice);
    for (const sign of [false, true]) {
      const gate = await admitPacket(
        await packet({ ...mallory, id: alice.id }, "HEARTBEAT", { sign, payload: "PING" }), book);
      assert.equal(gate.drop, true, "another key for a certified ID is dropped");
      assert.equal(book.get(alice.id).key, alice.pub);
    }
    const carol = await person("0x1A2B");
    const short = await bookWith(carol);
    const gate = await admitPacket(await packet({ ...mallory, id: carol.id }, "HEARTBEAT", { sign: false }), short);
    assert.equal(gate.trusted, false);
    assert.equal(gate.notice, "refused");
    assert.equal(short.get(carol.id).key, carol.pub);
  },

  async aChangedKeyNeedsAFreshSignature() {
    const carol = await person("0x1A2B");
    const next = await person(carol.id);
    const book = await bookWith(carol);
    const old = await packet(next, "HEARTBEAT", { timestamp: Date.now() - 3600_000 });
    assert.equal((await admitPacket(old, book)).decision, "REJECT", "an old packet must not bring a key");
    const moved = { ...(await packet(next, "HEARTBEAT")), srcNodeId: "0x9999" };
    assert.notEqual((await admitPacket(moved, await bookWith({ id: "0x9999", pub: carol.pub }))).decision, "ACCEPT_CHANGED");
    const gate = await admitPacket(await packet(next, "HEARTBEAT"), book);
    assert.equal(gate.decision, "ACCEPT_CHANGED");
    assert.equal(gate.notice, "changed");
    assert.equal(book.get(carol.id).key, next.pub);
  },

  async aVerifiedContactKeepsItsKeyUntilTheUserDecides() {
    const carol = await person("0x1A2B");
    const next = await person(carol.id);
    const book = createPeerKeyBook();
    assert.equal((await book.offer(carol.id, carol.pub, { userChoice: true })).decision, "ACCEPT");
    const gate = await admitPacket(await packet(next, "HEARTBEAT"), book);
    assert.equal(gate.decision, "HOLD_PENDING");
    assert.equal(gate.notice, "waiting");
    assert.equal((await admitPacket(await packet(next, "HEARTBEAT"), book)).notice, "", "said once");
    assert.equal(book.get(carol.id).key, carol.pub);
    assert.equal(book.get(carol.id).pending, next.pub);
    // Their QR code is the user's own choice.
    assert.equal((await book.offer(carol.id, next.pub, { userChoice: true })).decision, "ACCEPT_CHANGED");
    assert.equal(book.get(carol.id).pending, undefined);
    const alice = await person();
    const certified = await bookWith(alice);
    assert.equal((await certified.offer(alice.id, carol.pub, { userChoice: true })).decision, "REJECT",
      "not even the user replaces a key that matches the ID");
  },

  async aShortIdNeverTouchesAContactWithAFullId() {
    const alice = await person();
    const mallory = await person("0x" + idHex(alice.id).slice(-4));
    const book = await bookWith(alice);
    await admitPacket(await packet(mallory, "HEARTBEAT"), book);
    assert.equal(book.get(alice.id).key, alice.pub);
    assert.equal(book.get(mallory.id).key, mallory.pub);
    const messages = [{ packetId: "m1", threadId: `dm_${alice.id}`, isSelf: false, fromKey: alice.pub }];
    assert.equal((await applyDelete(messages, await packet(mallory, "CHAT_DELETE", { payload: "m1" }))).length, 1);
  },

  async contactsAreRememberedAndOffersWaitForEachOther() {
    let saved = null;
    const store = { load: () => saved && JSON.parse(saved), save: (d) => { saved = JSON.stringify(d); } };
    const alice = await person("0x1A2B");
    const mallory = await person(alice.id);
    const book = createPeerKeyBook(store);
    const [first, second] = await Promise.all([book.offer(alice.id, alice.pub), book.offer(alice.id, mallory.pub)]);
    assert.equal(first.decision, "ACCEPT");
    assert.equal(second.decision, "REJECT", "the second packet must see the first key");
    book.describe(alice.id, { username: "alice" });
    const reloaded = createPeerKeyBook(store);
    assert.equal(reloaded.get(alice.id).key, alice.pub);
    assert.equal(reloaded.get(alice.id).username, "alice");
  },

  async strangersAreForgottenBeforeContactsWithAChat() {
    let saved = null;
    const pub = (await person()).pub;
    const book = createPeerKeyBook({ save: (d) => { saved = d; }, hasContact: (rec) => rec.nodeId === "0x0001" });
    for (let i = 1; i <= 502; i++) await book.offer(`0x${i.toString(16).padStart(4, "0")}`, pub);
    assert.equal(Object.keys(saved.peers).length, 500);
    assert.ok(book.get("0x0001"), "a contact with a chat stays");
    assert.equal(book.get("0x0002"), undefined);
  },

  async anSosAlwaysShowsButNamesNobodyWithoutProof() {
    const alice = await person();
    const mallory = await person();
    const book = await bookWith(alice);
    const unsigned = await admitPacket(await packet(alice, "SOS", { sign: false, attach: false, payload: "help" }), book);
    assert.deepEqual([unsigned.drop, unsigned.confirmed, unsigned.trusted], [false, false, false]);
    const forged = await admitPacket(await packet({ ...mallory, id: alice.id }, "SOS", { payload: "help" }), book);
    assert.deepEqual([forged.drop, forged.confirmed, forged.trusted], [false, false, false]);
    assert.equal(book.get(alice.id).key, alice.pub);
    const real = await admitPacket(await packet(alice, "SOS", { payload: "help" }), book);
    assert.deepEqual([real.drop, real.confirmed, real.trusted], [false, true, true]);
    // A first SOS from a stranger is confirmed by the signature that matches the ID.
    const bob = await person();
    assert.equal((await admitPacket(await packet(bob, "SOS"), book)).confirmed, true);
    // It never changes a key that is not certified.
    const carol = await person("0x1A2B");
    const short = await bookWith(carol);
    const other = await person(carol.id);
    assert.equal((await admitPacket(await packet(other, "SOS"), short)).confirmed, false);
    assert.equal(short.get(carol.id).key, carol.pub);
  },

  async callSignalsNeedAValidSignature() {
    const carol = await person("0x1A2B");
    const mallory = await person(carol.id);
    const book = await bookWith(carol);
    assert.equal((await admitPacket(await packet(carol, "CALL_RING"), book)).drop, false);
    assert.equal((await admitPacket(await packet(carol, "CALL_RING", { sign: false }), book)).drop, true);
    const stale = await packet(mallory, "CALL_RING", { timestamp: Date.now() - 3600_000 });
    assert.equal((await admitPacket(stale, book)).drop, true);
  },

  async aSignedPrekeyMustBeForTheKeyInUse() {
    const carol = await person("0x1A2B");
    const mallory = await person(carol.id);
    const book = await bookWith(carol);
    const bad = await dr.generateSignedPreKey(mallory.priv);
    await takeSignedPreKey(await packet(carol, "KEY_ANNOUNCE", { payload: dr.buildKeyAnnouncePayload(carol.pub, bad) }), book);
    assert.equal(book.get(carol.id).spkId, undefined);
    await takeSignedPreKey(await packet(mallory, "KEY_ANNOUNCE", { payload: dr.buildKeyAnnouncePayload(mallory.pub, bad) }), book);
    assert.equal(book.get(carol.id).spkId, undefined);
    const good = await dr.generateSignedPreKey(carol.priv);
    await takeSignedPreKey(await packet(carol, "KEY_ANNOUNCE", { payload: dr.buildKeyAnnouncePayload(carol.pub, good) }), book);
    assert.equal(book.get(carol.id).spkId, good.spkId);
  },

  async repeatedKeyResyncCannotKeepBreakingAChat() {
    const may = createSessionResetLimiter();
    assert.equal(may("A", 1000), true);
    assert.equal(may("A", 30_000), false);
    assert.equal(may("B", 30_000), true);
    assert.equal(may("A", 61_001), true);
    // An unsigned KEY_RESYNC with another key replaces nothing.
    const carol = await person("0x1A2B");
    const mallory = await person(carol.id);
    const book = await bookWith(carol);
    await admitPacket(await packet(mallory, "KEY_RESYNC", { sign: false }), book);
    assert.equal(book.get(carol.id).key, carol.pub);
  },

  async directMessagesOpenWithTheContactsKeyOnly() {
    const me = await person();
    const carol = await person("0x1A2B");
    const mallory = await person(carol.id);
    const spk = await dr.generateSignedPreKey(me.priv);
    const resolveSpk = (id) => (id === spk.spkId ? spk : null);
    const message = async (from, text) => {
      const sess = await dr.initDoubleRatchetV3Initiator("me", from.priv, from.pub, me.pub, spk.spkId, spk.publicKeyBase64, spk.signatureBase64);
      return (await dr.doubleRatchetEncrypt(sess, text)).payload;
    };
    const open = async (book, from, text, sessions = new Map()) => openDirectMessage(
      await packet(from, "E2EE_DM", { sign: false, payload: await message(from, text) }),
      { book, sessions, sessionId: "1A2B", myPrivB64: me.priv, myPubB64: me.pub, resolveSpk });

    const book = await bookWith(carol);
    assert.equal((await open(book, carol, "hello")).text, "hello");
    // Unverified, not certified: a message that opens with a new key proves it, and the user is told.
    const changed = await open(book, mallory, "new key");
    assert.deepEqual([changed.text, changed.notice, changed.key], ["new key", "changed", mallory.pub]);

    const verified = createPeerKeyBook();
    await verified.offer(carol.id, carol.pub, { userChoice: true });
    assert.equal((await open(verified, mallory, "evil")).failed, true);
    assert.equal(verified.get(carol.id).key, carol.pub);

    const alice = await person();
    const certified = await bookWith(alice);
    assert.equal((await open(certified, { ...mallory, id: alice.id }, "evil")).failed, true);
    assert.equal(certified.get(alice.id).key, alice.pub);
    assert.equal((await open(createPeerKeyBook(), alice, "first contact")).text, "first contact");

    // Packets built the 2.4.9 way (PMDR2, no signature).
    const old = await dr.initDoubleRatchetInitiator("me", await dr.ecdhSharedBits(carol.priv, me.pub), me.pub);
    const pmdr2 = (await dr.doubleRatchetEncrypt(old, "from 2.4.9")).payload;
    const opened = await openDirectMessage(await packet(carol, "E2EE_DM", { sign: false, payload: pmdr2 }),
      { book: await bookWith(carol), sessions: new Map(), sessionId: "1A2B", myPrivB64: me.priv, myPubB64: me.pub, resolveSpk });
    assert.equal(opened.text, "from 2.4.9");
  },

  async onlyTheSenderDeletesAMessage() {
    const alice = await person();
    const mallory = await person();
    const messages = () => [
      { packetId: "m1", threadId: `dm_${alice.id}`, isSelf: false, fromKey: alice.pub },
      { packetId: "m2", threadId: `dm_${alice.id}`, isSelf: true },
      { packetId: "c1", threadId: "channel_primary", isSelf: false }
    ];
    const left = async (pkt) => (await applyDelete(messages(), pkt)).map((m) => m.packetId);
    const all = ["m1", "m2", "c1"];
    assert.deepEqual(await left(await packet(mallory, "CHAT_DELETE", { payload: "m1" })), all);
    assert.deepEqual(await left(await packet({ ...mallory, id: alice.id }, "CHAT_DELETE", { payload: "m1" })), all);
    assert.deepEqual(await left(await packet(alice, "CHAT_DELETE", { payload: "m1", sign: false })), all);
    assert.deepEqual(await left(await packet(alice, "CHAT_DELETE", { payload: "m2" })), all, "not my own message");
    assert.deepEqual(await left(await packet(alice, "CHAT_DELETE", { payload: "c1" })), all, "no channel message");
    const moved = { ...(await packet(alice, "CHAT_DELETE", { payload: "m1" })), srcNodeId: mallory.id };
    assert.deepEqual(await left(moved), all);
    assert.deepEqual(await left(await packet(alice, "CHAT_DELETE", { payload: "m1" })), ["m2", "c1"]);
  },

  async onlyTheRecipientConfirmsAMessage() {
    const alice = await person();
    const mallory = await person();
    const messages = [{ packetId: "m2", threadId: `dm_${alice.id}`, isSelf: true, deliveryStatus: "SENT" }];
    assert.equal(await applyReceipt(messages, await packet(mallory, "CHAT_ACK", { payload: "m2" }), mallory.pub), false);
    assert.equal(await applyReceipt(messages, await packet({ ...mallory, id: alice.id }, "CHAT_ACK", { payload: "m2" }), alice.pub),
      false, "a wrong signature");
    assert.equal(messages[0].deliveryStatus, "SENT");
    assert.equal(await applyReceipt(messages, await packet(alice, "CHAT_ACK", { payload: "m2", sign: false }), alice.pub), true,
      "2.4.9 and phones do not sign receipts");
    assert.equal(messages[0].deliveryStatus, "RECEIVED");
    assert.equal(await applyReceipt(messages, await packet(alice, "CHAT_READ", { payload: "m2" }), alice.pub), false);
    assert.equal(messages[0].deliveryStatus, "RECEIVED", "a read receipt without proof shows delivered at most");
  },

  async replacingAnIdNeedsBothKeys() {
    const me = await person();
    const old = await person();
    const next = await person();
    const mallory = await person();
    const book = await bookWith(old, next, mallory);
    const announce = async (from, payload, ekeys) => packet(from, "NODE_REPLACED", { payload, ekeys });
    const proof = await createReplacementProof(old.id, next.id, old.pub, old.priv);
    assert.equal(await checkReplacement(await announce(next, old.id, ""), book, me.id), null, "no proof");
    assert.equal(await checkReplacement(
      await announce(mallory, old.id, await createReplacementProof(old.id, mallory.id, mallory.pub, mallory.priv)), book, me.id), null);
    assert.equal(await checkReplacement(await announce(mallory, old.id, proof), book, me.id), null, "proof for another new ID");
    assert.equal(await checkReplacement(await packet(next, "NODE_REPLACED", { payload: old.id, ekeys: proof, sign: false }), book, me.id), null);
    const ok = await checkReplacement(await announce(next, old.id, proof), book, me.id);
    assert.deepEqual([ok.oldId, ok.newId, ok.sameKey], [old.id, next.id, false]);
    book.move(ok.oldId, ok.newId, ok.timestamp);
    assert.equal(book.get(old.id), undefined);
    await book.offer(old.id, old.pub);
    assert.equal(await checkReplacement(await announce(next, old.id, proof), book, me.id), null, "sent again");
  },

  async aShortWebIdMovesWithTheKeyWeHold() {
    const me = await person();
    const carol = await person("0x1A2B");
    const newId = await deriveNodeId(carol.pub);
    const moved = { ...carol, id: newId };
    const proof = await createReplacementProof(carol.id, newId, carol.pub, carol.priv);
    const announce = await packet(moved, "NODE_REPLACED", { payload: carol.id, ekeys: proof });
    assert.equal(await checkReplacement(announce, await bookWith(moved), me.id), null, "nothing known about the old ID");
    const book = createPeerKeyBook();
    await book.offer(carol.id, carol.pub, { userChoice: true });
    await book.offer(newId, carol.pub);
    const ok = await checkReplacement(announce, book, me.id);
    assert.deepEqual([ok.newId, ok.sameKey], [newId, true]);
    book.move(ok.oldId, ok.newId, ok.timestamp);
    assert.equal(book.get(newId).verified, true);
    const messages = [{ threadId: `dm_${carol.id}`, outPkt: { dstNodeId: carol.id } }, { threadId: "channel_primary" }];
    moveChat(messages, carol.id, newId);
    assert.equal(messages[0].threadId, `dm_${newId}`);
    assert.equal(messages[0].outPkt.dstNodeId, newId);
  },

  async aShortWebIdMovesOnlyWithTheSameKey() {
    const me = await person();
    const carol = await person("0x1A2B");
    const other = await person();
    const moved = { ...other, id: await deriveNodeId(other.pub) };
    const proof = await createReplacementProof(carol.id, moved.id, carol.pub, carol.priv);
    const announce = await packet(moved, "NODE_REPLACED", { payload: carol.id, ekeys: proof });
    const book = createPeerKeyBook();
    await book.offer(carol.id, carol.pub, { userChoice: true });
    await book.offer(moved.id, moved.pub);
    assert.equal(await checkReplacement(announce, book, me.id), null);
  },

  async aShortWebIdStaysIfAnotherContactEndsTheSame() {
    const me = await person();
    const carol = await person("0x1A2B");
    const moved = { ...carol, id: await deriveNodeId(carol.pub) };
    const proof = await createReplacementProof(carol.id, moved.id, carol.pub, carol.priv);
    const announce = await packet(moved, "NODE_REPLACED", { payload: carol.id, ekeys: proof });
    const book = createPeerKeyBook();
    await book.offer(carol.id, carol.pub, { userChoice: true });
    await book.offer(moved.id, carol.pub);
    await book.offer("0x11112222AAAA1A2B", (await person()).pub);
    assert.equal(await checkReplacement(announce, book, me.id), null);
  },

  async aUsernameCountsOnlyWhenItsKeyMatches() {
    const alice = await person();
    const mallory = await person();
    const dir = await directory(["alice", alice], ["mallory", mallory]);
    const { contacts, receive } = await contactsWith(dir);
    const hb = await heartbeat(alice, "alice");
    await receive(hb);
    assert.equal(contacts.route(alice.id).username, "alice");
    // The username is not covered by the header signature: a replay can carry any.
    await receive({ ...hb, su: "mallory" });
    assert.equal(contacts.route(alice.id).username, "alice", "a replayed heartbeat");
  },

  async anotherSpellingOfAnIdIsTheSameContact() {
    const alice = await person();
    const mallory = await person();
    const dir = await directory(["alice", alice], ["mallory", mallory]);
    const { contacts, peers, receive } = await contactsWith(dir);
    await receive(await heartbeat(alice, "alice"));
    const hex = alice.id.slice(2);
    for (const spelling of [`NODE-${hex}`, `PEER-${hex}`, hex.toLowerCase(), `0x${hex.toLowerCase()}`, `0x00${hex}`]) {
      await receive(await heartbeat({ ...alice, id: spelling }, "mallory", { sign: false, attach: false }));
      assert.equal(contacts.route(spelling).username, "alice", spelling);
    }
    assert.equal(peers.size, 1);
    assert.equal(contacts.route(`node-${hex}`).key, alice.pub);
  },

  async clearingThePeerListDoesNotFreeTheUsername() {
    const alice = await person();
    const mallory = await person();
    const dir = await directory(["alice", alice], ["mallory", mallory]);
    const { contacts, peers, receive } = await contactsWith(dir);
    await receive(await heartbeat(alice, "alice"));
    peers.clear();
    await receive(await heartbeat(alice, "mallory", { sign: false }));
    assert.equal(contacts.route(alice.id).username, "alice");
  },

  async aContactWithAKeyButNoUsernameTakesOnlyItsOwn() {
    const alice = await person();
    const mallory = await person();
    const dir = await directory(["alice", alice], ["mallory", mallory]);
    const { contacts, receive } = await contactsWith(dir, await bookWith(alice));
    await receive(await heartbeat(alice, "mallory", { sign: false }));
    assert.equal(contacts.route(alice.id).username, "", "another person's name is not used");
    // A 2.4.9 phone does not sign its heartbeat: the relay record shows that the name is its own.
    await receive(await heartbeat(alice, "alice", { sign: false }));
    assert.equal(contacts.route(alice.id).username, "alice");
    // A record that is not signed by its key says nothing.
    dir.records.set("forged", { ...dir.records.get("alice"), username: "forged" });
    await receive(await heartbeat(alice, "forged", { sign: false }));
    assert.equal(contacts.route(alice.id).username, "alice");
    // Only a confirmed name replaces a confirmed one.
    dir.records.set("alice2", await relayRecord(alice, "alice2", alice.id, 8));
    await receive(await heartbeat(alice, "alice2", { sign: false }));
    assert.equal(contacts.route(alice.id).username, "alice2");
  },

  async aUsernameThatCannotBeCheckedWaits() {
    const alice = await person();
    const dir = await directory(["alice", alice]);
    const store = { data: null };
    const newBook = () => createPeerKeyBook({ load: () => store.data, save: (d) => { store.data = structuredClone(d); } });
    const first = await contactsWith(dir, newBook());
    dir.setDown(true);
    await first.receive(await heartbeat(alice, "alice"));
    assert.equal(first.contacts.route(alice.id).username, "", "nothing is sent to an unchecked name");
    dir.setDown(false);
    // After a reload, without hearing the contact again.
    const second = await contactsWith(dir, newBook());
    await second.contacts.retry();
    assert.equal(second.contacts.route(alice.id).username, "alice");
  },

  async aUsernameSavedByAnEarlierBuildIsCheckedAgain() {
    const alice = await person();
    const dir = await directory(["alice", alice]);
    const book = await bookWith(alice);
    book.describe(alice.id, { username: "alice" });
    const { contacts } = await contactsWith(dir, book);
    assert.equal(contacts.route(alice.id).username, "");
    await contacts.retry();
    assert.equal(contacts.route(alice.id).username, "alice");
  },

  async inventedNamesDoNotFloodTheRelay() {
    const alice = await person();
    let lookups = 0;
    const { receive, wait } = await contactsWith({ lookup: async () => { lookups++; return null; } }, await bookWith(alice));
    for (let i = 0; i < 20; i++) await receive(await heartbeat(alice, `name${i}`, { sign: false }));
    assert.equal(lookups, 5);
    wait(61_000);
    await receive(await heartbeat(alice, "alice", { sign: false }));
    assert.equal(lookups, 6);
  },

  async aChatByNameGoesToTheIdThePhoneUses() {
    const bob = await person();
    const madeUp = await madeUpId("bob");
    const dir = await directory();
    dir.records.set("bob", await relayRecord(bob, "bob", madeUp));
    const { contacts, book } = await contactsWith(dir);
    // What an earlier version left behind: the key under the made-up ID.
    await book.offer(madeUp, bob.pub);
    const started = await contacts.startByName(dir.records.get("bob"));
    assert.equal(started.id, bob.id);
    assert.equal(started.taken, true);
    assert.deepEqual(contacts.route(bob.id), { username: "bob", key: bob.pub });
    assert.equal(await contacts.mayWrite(bob.id), true);
    assert.equal(await contacts.mayWrite(madeUp), false, "nothing is sent from the old address");
    assert.equal(contacts.oldAddressName(madeUp), "bob");
    // A short ID of a web app stays.
    const web = await person("0x1A2B");
    dir.records.set("web", await relayRecord(web, "web"));
    assert.equal((await contacts.startByName(dir.records.get("web"))).id, "0x1A2B");
    assert.equal(await contacts.mayWrite("0x1A2B"), true);
  },

  async aFreedUsernameCannotReachTheOldChat() {
    const mallory = await person();
    const madeUp = await madeUpId("alice");
    const dir = await directory();
    // "alice" is Mallory's now, and his record names the ID the old chat is under.
    dir.records.set("alice", await relayRecord(mallory, "alice", madeUp));
    const store = { data: null };
    const newBook = () => createPeerKeyBook({ load: () => structuredClone(store.data), save: (d) => { store.data = structuredClone(d); } });
    const first = await contactsWith(dir, newBook());
    await first.receive(await heartbeat(mallory, "alice"));
    assert.equal(await first.contacts.mayWrite(madeUp), false, "known from the record, with no key saved for it");
    assert.equal((await contactsWith(dir, newBook())).contacts.oldAddressName(madeUp), "alice", "after a reload");
    const started = await first.contacts.startByName(dir.records.get("alice"));
    assert.equal(started.id, mallory.id, "a new chat of its own");
    // He then writes under the made-up ID itself, so that his key is saved for it.
    await first.receive(await heartbeat({ ...mallory, id: madeUp }, "alice"));
    assert.equal(await first.contacts.mayWrite(madeUp), false);

    // The same when his record says nothing about that ID.
    const second = await contactsWith(dir);
    await second.receive(await heartbeat({ ...mallory, id: madeUp }, ""));
    assert.equal(await second.contacts.mayWrite(madeUp), false, "the key does not prove the ID");

    // Nothing waiting in that chat is sent again.
    const waiting = { isSelf: true, deliveryStatus: "WAITING", ts: Date.now(), outPkt: { type: "E2EE_DM", dstNodeId: madeUp } };
    const sent = [];
    await flushOutbox([waiting], {
      mayWrite: (dst) => second.contacts.mayWrite(dst), announce: async () => sent.push("proof"),
      send: async () => sent.push("message")
    });
    assert.deepEqual(sent, []);
    assert.equal(waiting.tries, undefined);
  },

  async aRecordCannotMarkAnotherContactsId() {
    const alice = await person();
    const mallory = await person();
    const dir = await directory();
    const { contacts, receive } = await contactsWith(dir);
    await receive(await heartbeat(alice, ""));
    // Mallory's record names Alice's ID, which is not the one made from his name.
    dir.records.set("mallory", await relayRecord(mallory, "mallory", alice.id));
    await receive(await heartbeat(mallory, "mallory"));
    await contacts.startByName(dir.records.get("mallory"));
    assert.equal(await contacts.mayWrite(alice.id), true);
    assert.equal(contacts.oldAddressName(alice.id), undefined);
    // Nor a short ID, whatever name it is made from. Broadcasts are never held back.
    assert.equal(await contacts.mayWrite("0x1A2B"), true);
    for (const all of ["ALL", "BROADCAST", "", undefined]) assert.equal(await contacts.mayWrite(all), true, all);
  },

  async aCallsignIsNotTakenFromAnotherKeysContact() {
    const alice = await person();
    const mallory = await person();
    const dir = await directory();
    const { contacts, peers } = await contactsWith(dir, await bookWith(alice));
    contacts.view(alice.id, { callsign: "Alice" });
    dir.records.set("mal", { ...(await relayRecord(mallory, "mal", alice.id)), displayName: "Mal" });
    const started = await contacts.startByName(dir.records.get("mal"));
    assert.equal(peers.get(idHex(started.id)).callsign, "Mal");
  },

  async aSavedChatIsListedWithoutAContact() {
    const messages = [{ threadId: "channel_primary" }, { threadId: "dm_0x1A2B" }, { threadId: "dm_0x5CD252FB0CE89324" },
      { threadId: "dm_0x5CD252FB0CE89324" }];
    assert.deepEqual(unlistedThreads(messages, ["channel_primary", "dm_0x1A2B"]), ["dm_0x5CD252FB0CE89324"]);
  },

  async strangersDoNotStarveHonestChecks() {
    const [alice, carol, dave] = [await person(), await person(), await person()];
    const dir = await directory(["alice", alice], ["carol", carol], ["dave", dave]);
    const chats = new Set([idHex(alice.id), idHex(dave.id)]);
    const book = await bookWith(dave);
    book.describe(dave.id, { username: "dave", usernameKey: dave.pub, nameClaimedAt: 7, checkedAt: 1 });
    const { contacts, receive, wait } = await contactsWith(dir, book, { hasChat: (id) => chats.has(idHex(id)) });
    let junk = 0;
    const flood = async () => {
      for (let i = 0; i < 60; i++) await receive(await heartbeat(await person(), `junk${junk++}`));
    };
    await flood();
    await receive(await heartbeat(alice, "alice"));
    assert.equal(contacts.route(alice.id).username, "alice", "a contact with a chat");
    await receive(await heartbeat(carol, "carol"));
    assert.equal((await contacts.routeWhenChecked(carol.id, { written: true })).username, "carol", "someone being written to");
    dir.records.delete("dave");
    wait(1000);
    await contacts.failed(dave.id);
    assert.equal(contacts.route(dave.id).username, "", "a recheck after a failed delivery");
    for (let minute = 0; minute < 3; minute++) {
      wait(60_000);
      await flood();
    }
    const erin = await person();
    await dir.add("erin", erin);
    await book.offer(erin.id, erin.pub);
    await contacts.note(erin.id, "erin", { byUser: true });
    assert.equal(contacts.route(erin.id).username, "erin", "a user's own action");
  },

  async strangersHaveASmallBudgetOfTheirOwn() {
    let lookups = 0;
    const { receive, wait } = await contactsWith({ lookup: async () => { lookups++; return null; } });
    for (let i = 0; i < 60; i++) await receive(await heartbeat(await person(), `junk${i}`));
    assert.equal(lookups, 10);
    wait(61_000);
    await receive(await heartbeat(await person(), "later"));
    assert.equal(lookups, 11);
  },

  async theLookupEndsAlsoWithoutAbortSignalTimeout() {
    const realFetch = globalThis.fetch;
    const realTimeout = AbortSignal.timeout;
    AbortSignal.timeout = undefined;
    try {
      globalThis.fetch = async () => ({ status: 404, ok: false });
      assert.equal(await lookupPublicUser("http://relay.invalid", "alice"), null);
      globalThis.fetch = (url, { signal }) => new Promise((resolve, reject) => {
        signal.addEventListener("abort", () => reject(new Error("aborted")));
      });
      await assert.rejects(lookupPublicUser("http://relay.invalid", "alice", { timeoutMs: 20 }), /aborted/);
    } finally {
      globalThis.fetch = realFetch;
      AbortSignal.timeout = realTimeout;
    }
  },

  async repliesWaitForTheUsernameCheck() {
    const alice = await person();
    const dir = await directory(["alice", alice]);
    let release;
    const gate = new Promise((r) => { release = r; });
    const { contacts } = await contactsWith({ lookup: async (n) => { await gate; return dir.lookup(n); } });
    await contacts.receive(await heartbeat(alice, "alice"));
    assert.equal(contacts.route(alice.id).username, "");
    const routed = contacts.routeWhenChecked(alice.id);
    release();
    assert.equal((await routed).username, "alice");

    // A first direct message: the key is saved only once it has opened.
    const bob = await person();
    await dir.add("bob", bob);
    const second = await contactsWith(dir);
    await second.contacts.receive(await packet(bob, "E2EE_DM", { su: "bob", sign: false, attach: false }));
    await second.book.offer(bob.id, bob.pub, { proven: true });
    assert.equal((await second.contacts.routeWhenChecked(bob.id)).username, "bob");
  },

  async aConfirmedUsernameIsCheckedAgain() {
    const alice = await person();
    const stranger = await person();
    const dir = await directory(["alice", alice]);
    const { contacts, receive, wait } = await contactsWith(dir);
    await receive(await heartbeat(alice, "alice"));
    wait(61 * 60_000);
    dir.setDown(true);
    await contacts.retry();
    assert.equal(contacts.route(alice.id).username, "alice", "no answer changes nothing");
    dir.setDown(false);
    await dir.add("alice", stranger);
    wait(61_000);
    await contacts.retry();
    assert.equal(contacts.route(alice.id).username, "", "someone else holds the name now");
    await dir.add("alice", alice);
    wait(7 * 3600_000);
    await contacts.retry();
    assert.equal(contacts.route(alice.id).username, "alice");
    // A failed delivery does not wait for the hourly check.
    dir.records.delete("alice");
    wait(11 * 60_000);
    await contacts.failed(alice.id);
    assert.equal(contacts.route(alice.id).username, "");
  },

  async anOlderUsernameDoesNotReplaceANewerOne() {
    const alice = await person();
    const dir = await directory();
    dir.records.set("old", await relayRecord(alice, "old", alice.id, 5));
    dir.records.set("new", await relayRecord(alice, "new", alice.id, 9));
    const { contacts, receive, wait } = await contactsWith(dir);
    await receive(await heartbeat(alice, "old"));
    await receive(await heartbeat(alice, "new"));
    assert.equal(contacts.route(alice.id).username, "new");
    wait(3600_000);
    await receive(await heartbeat(alice, "old"));
    assert.equal(contacts.route(alice.id).username, "new");
    // The same after a name that came from a QR code, whose date is not known yet.
    const book = await bookWith(alice);
    book.describe(alice.id, { username: "new", usernameKey: alice.pub });
    const scanned = await contactsWith(dir, book);
    await scanned.receive(await heartbeat(alice, "old"));
    assert.equal(scanned.contacts.route(alice.id).username, "new");
  },

  async aNameWithoutARecordIsAskedForLessAndLess() {
    const alice = await person();
    let lookups = 0;
    const counting = { lookup: async () => { lookups++; return null; } };
    const { contacts, receive, wait } = await contactsWith(counting);
    await receive(await heartbeat(alice, "nobody"));
    for (let i = 0; i < 24 * 60; i++) {
      wait(60_000);
      await contacts.retry();
    }
    assert.ok(lookups <= 16, `${lookups} lookups in a day`);
    assert.ok(lookups >= 4, "it is still tried later");
  },

  async backgroundChecksLeaveRoomForNewOnes() {
    let lookups = 0;
    const book = createPeerKeyBook();
    for (let i = 1; i <= 80; i++) {
      const id = `0x${(0x1000 + i).toString(16)}`;
      await book.offer(id, `key${i}`, { userChoice: true });
      book.describe(id, { claimed: `name${i}` });
    }
    const alice = await person();
    const dir = await directory(["alice", alice]);
    const { contacts, receive } = await contactsWith(
      { lookup: async (n) => { lookups++; return dir.lookup(n); } }, book, { hasChat: (id) => id !== alice.id });
    await contacts.retry();
    assert.equal(lookups, 20);
    await receive(await heartbeat(alice, "alice"));
    assert.equal(contacts.route(alice.id).username, "alice");
  },

  async aNewKeyEndsTheOldUsername() {
    const alice = await person("0x1A2B");
    const next = await person("0x1A2B");
    const dir = await directory(["alice", alice]);
    const { contacts, receive } = await contactsWith(dir);
    await receive(await heartbeat(alice, "alice"));
    await receive(await heartbeat(next, "", {}));
    assert.equal(contacts.route(alice.id).key, next.pub);
    assert.equal(contacts.route(alice.id).username, "");
  },

  async theProofGoesAheadOfWaitingMessages() {
    const me = await person();
    const plan = await planIdentityMove({ previous: { nodeId: "0x1A2B", privKeyB64: me.priv, pubKeyB64: me.pub } });
    const sent = [];
    const announcer = createMoveAnnouncer({
      getMoves: () => plan.moves, save: () => {}, me: () => ({ nodeId: plan.nodeId, callsign: "me", pubKeyB64: me.pub }),
      send: async (pkt) => { sent.push(`${pkt.type}>${idHex(pkt.dstNodeId)}`); return "inbox"; }
    });
    const waiting = (dst) => ({ isSelf: true, deliveryStatus: "WAITING", ts: Date.now(), outPkt: { type: "E2EE_DM", dstNodeId: dst } });
    // Two contacts, one of them with no saved key.
    await flushOutbox([waiting("0x7C7C"), waiting("0x7D7D"), waiting("0x7C7C")], {
      announce: (dst) => announcer.before(dst),
      send: async (pkt) => { sent.push(`${pkt.type}>${idHex(pkt.dstNodeId)}`); return "room"; }
    });
    assert.deepEqual(sent, [
      "NODE_REPLACED>7C7C", "E2EE_DM>7C7C", "NODE_REPLACED>7D7D", "E2EE_DM>7D7D", "E2EE_DM>7C7C"
    ]);
  },

  async aContactIsToldUntilItHasHeard() {
    const me = await person();
    const plan = await planIdentityMove({ previous: { nodeId: "0x1A2B", privKeyB64: me.priv, pubKeyB64: me.pub } });
    let outcome = "room";
    let count = 0;
    let now = 1_000_000;
    const announcer = createMoveAnnouncer({
      getMoves: () => plan.moves, save: () => {}, now: () => now,
      me: () => ({ nodeId: plan.nodeId, callsign: "me", pubKeyB64: me.pub }),
      send: async () => { count++; return outcome; }
    });
    await announcer.before("0x7C7C");
    await announcer.before("0x7C7C");
    assert.equal(count, 2, "a room frame is not stored: it is sent again before each message");
    await announcer.heard("0x7C7C");
    await announcer.heard("0x7C7C");
    assert.equal(count, 3, "being heard repeats it at most once a minute");
    now += 61_000;
    await announcer.heard("0x7C7C");
    assert.equal(count, 4);
    outcome = "inbox";
    await announcer.before("0x7C7C");
    await announcer.before("0x7C7C");
    assert.equal(count, 5, "the inbox keeps it");
    outcome = "room";
    await announcer.before("0x7D7D");
    announcer.answered("0x7D7D");
    await announcer.before("0x7D7D");
    assert.equal(count, 6, "a reply shows it arrived");
    await announcer.before("ALL");
    assert.equal(count, 6);
  },

  async thePendingKeyGoesWhenTheRealOneReturns() {
    const alice = await person("0x1A2B");
    const other = await person("0x1A2B");
    const book = createPeerKeyBook();
    await book.offer(alice.id, alice.pub, { userChoice: true });
    await book.offer(alice.id, other.pub, { proven: true });
    assert.equal(book.get(alice.id).pending, other.pub);
    await book.offer(alice.id, alice.pub);
    assert.equal(book.get(alice.id).pending, undefined);
  },

  async twoTabsKeepEachOthersKeysAndMarks() {
    const [a, b, c] = [await person(), await person(), await person()];
    const store = { data: null };
    const open = () => createPeerKeyBook({ load: () => structuredClone(store.data), save: (d) => { store.data = structuredClone(d); } });
    const one = open();
    await one.offer(a.id, a.pub);
    const two = open();
    await two.offer(b.id, b.pub, { userChoice: true });
    await one.offer(c.id, c.pub);
    one.describe(a.id, { callsign: "A" });
    for (const book of [one, two, open()]) {
      assert.deepEqual([book.get(a.id)?.key, book.get(b.id)?.verified, book.get(c.id)?.key], [a.pub, true, c.pub]);
    }
    two.forget(a.id);
    await one.offer(c.id, c.pub);
    assert.equal(open().get(a.id), undefined, "a deleted contact stays deleted");
    // Two offers at the same moment: the second sees the first.
    const d = await person("0x1A2B");
    const e = await person("0x1A2B");
    const results = await Promise.all([one.offer(d.id, d.pub), two.offer(e.id, e.pub)]);
    assert.deepEqual(results.map((r) => r.decision), ["ACCEPT", "REJECT"]);
  },

  async threadsUseOneSpellingOfAnId() {
    const messages = [
      { threadId: "dm_NODE-5CD252FB0CE89324", outPkt: { dstNodeId: "node-5cd252fb0ce89324" } },
      { threadId: "dm_0x5cd252fb0ce89324" }, { threadId: "dm_0x1a2b" }, { threadId: "channel_primary" }
    ];
    canonicalThreads(messages);
    assert.deepEqual(messages.map((m) => m.threadId),
      ["dm_0x5CD252FB0CE89324", "dm_0x5CD252FB0CE89324", "dm_0x1A2B", "channel_primary"]);
    assert.equal(messages[0].outPkt.dstNodeId, "0x5CD252FB0CE89324");
  },

  async thePurgeLooksAtAllOfAContactsMessages() {
    const rec = { nodeId: "0x5CD252FB0CE89324", key: "K" };
    assert.equal(hasContact([], rec), false);
    assert.equal(hasContact([{ threadId: "channel_primary", fromKey: "K" }], rec), true, "a signed channel message");
    assert.equal(hasContact([{ threadId: "dm_0x5cd252fb0ce89324", system: true }], rec), true);
    assert.equal(hasContact([{ threadId: "channel_primary" }, { threadId: "dm_0x1A2B" }], rec), false);
  },

  async everySignatureThisAppMakesVerifies() {
    const me = await person();
    // A raw signature that starts like DER (0x30, one in 256) is read as DER, here and on phones up to 2.4.9.
    for (let i = 0; i < 1500; i++) {
      const sig = await dr.signMessageWithEcKey(me.priv, `m${i}`);
      assert.notEqual(dr.b64ToBytes(sig)[0], 0x30);
    }
  },

  async aLookupReadsTheRelaysAnswer() {
    const record = { v: 3, username: "zz", nodeId: "0x1A2B", publicKeyBase64: "K", sig: "S", claimedAt: 5 };
    assert.deepEqual(publicRecord(record), record);
    assert.equal(publicRecord({ error: "Not found" }), null);
  },

  async theUsernameRecordIsNotTouchedOnARelayThatKeepsTheId() {
    const me = await person();
    const claim = (id) => `PM_CLAIM_V2|zz|${id}|${me.pub}|5`;
    const relay = async (storesNodeId) => {
      const record = { nodeId: "0x1A2B", displayName: "Zz", publicKeyBase64: me.pub, claimedAt: 5,
        sig: await dr.signMessageWithEcKey(me.priv, claim("0x1A2B")) };
      const writes = [];
      const fetchImpl = async (url, init) => {
        const ok = (body, status = 200) => ({ ok: status < 300, status, json: async () => body });
        if (init.method !== "PUT") return ok({ v: 3, username: "zz", ...record });
        const body = JSON.parse(init.body);
        // The relay of the next release refuses an empty node ID, today's relay checks the signature over it.
        if (storesNodeId && !body.nodeId) return ok({ error: "Missing nodeId" }, 400);
        if (!(await dr.verifyEcSignature(body.publicKeyBase64, claim(body.nodeId), body.sig))) {
          return ok({ error: "Invalid claim signature" }, 400);
        }
        if (storesNodeId) record.nodeId = body.nodeId;
        record.sig = body.sig;
        writes.push(body.nodeId);
        assert.equal(await dr.verifyEcSignature(me.pub, claim(record.nodeId), record.sig), true, "verifies after every write");
        return ok({ ok: true });
      };
      const run = () => refreshAccountRecord({ relayBase: "http://relay.invalid", username: "zz", authToken: "t",
        nodeId: me.id, privKeyB64: me.priv, pubKeyB64: me.pub, fetchImpl });
      return { record, writes, run };
    };
    const older = await relay(false);
    assert.equal(await older.run(), "kept");
    assert.deepEqual(older.writes, []);
    const next = await relay(true);
    assert.equal(await next.run(), "updated");
    assert.deepEqual(next.writes, [me.id]);
    assert.equal(await next.run(), "current");
    older.record.sig = await dr.signMessageWithEcKey(me.priv, claim(me.id));
    assert.equal(await older.run(), "kept");
    assert.equal(await dr.verifyEcSignature(me.pub, claim("0x1A2B"), older.record.sig), true, "an earlier break is mended");
  },

  async myOwnIdMovesOnceAndKeepsWaitingMessages() {
    const me = await person();
    const previous = { nodeId: "0x1A2B", privKeyB64: me.priv, pubKeyB64: me.pub };
    const fresh = await planIdentityMove({ previous: { ...previous, nodeId: "" } });
    assert.deepEqual([fresh.nodeId, fresh.moves.length], [me.id, 0]);
    const plan = await planIdentityMove({ previous });
    assert.equal(plan.nodeId, me.id);
    assert.equal(plan.moves.length, 1);
    // Closed right after saving: the next start changes nothing more.
    const again = await planIdentityMove({ previous: { ...previous, nodeId: plan.nodeId }, moves: plan.moves });
    assert.deepEqual(again, plan);
    const messages = [{ outPkt: { srcNodeId: "0x1A2B" } }, { outPkt: { srcNodeId: me.id } }, {}];
    retargetOutbox(messages, again.moves, again.nodeId);
    assert.equal(messages[0].outPkt.srcNodeId, me.id);
    // A contact that holds my key accepts the announcement.
    const self = { nodeId: me.id, callsign: "me", pubKeyB64: me.pub };
    const pkt = await signPacket(me.priv, nodeReplacedPacket(again.moves[0], self));
    const book = await bookWith({ id: "0x1A2B", pub: me.pub }, { id: me.id, pub: me.pub });
    assert.ok(await checkReplacement(pkt, book, "0xFFFF000011112222"));
    // A login that changes the key proves it with the old one.
    const account = await person();
    const login = await planIdentityMove({
      previous: { ...previous, nodeId: me.id }, next: { privKeyB64: account.priv, pubKeyB64: account.pub }, moves: again.moves
    });
    assert.equal(login.nodeId, account.id);
    assert.equal(JSON.parse(login.moves.at(-1).proof).opk, me.pub);
  },

  async theSignatureCoversTheSourceId() {
    const alice = await person();
    for (const type of ["CHAT", "E2EE_DM", "HEARTBEAT", "SOS"]) {
      const pkt = await packet(alice, type, { payload: "x" });
      assert.equal(await dr.verifyCallHeader(alice.pub, pkt), true);
      assert.equal(await dr.verifyCallHeader(alice.pub, { ...pkt, srcNodeId: "0x1234123412341234" }), false);
    }
  },

  async aSignalSealedToTheShortFormOfMyIdOpens() {
    const me = await person();
    const short = "0x" + idHex(me.id).slice(-4);
    const sealed = await dr.sealSignalForChannelRoom({ type: "CALL_RING", dstNodeId: short, packetId: "p" }, me.pub);
    assert.equal((await dr.openSealedSignal(sealed, me.id, me.priv))?.type, "CALL_RING");
    assert.equal(await dr.openSealedSignal(sealed, "0x1111222233334444", me.priv), null);
  },

  async keyTextsExistInEnglishAndGreek() {
    for (const key of ["keyChanged", "keyWaiting", "keyRefused", "chatMoved", "chatMovedNewKey", "sosUnconfirmed"]) {
      assert.ok(TRANSLATIONS.en[key], `en ${key}`);
      assert.ok(TRANSLATIONS.el[key] && TRANSLATIONS.el[key] !== TRANSLATIONS.en[key], `el ${key}`);
    }
  }
};

/** Runs every test, prints each failure, and fails at the end. */
export async function testPeerKeyRules() {
  const failed = [];
  for (const [name, run] of Object.entries(PEER_KEY_TESTS)) {
    try {
      await run();
    } catch (err) {
      failed.push(name);
      console.log(`FAIL ${name}: ${String(err?.message || err).split("\n").slice(0, 3).join(" ")}`);
    }
  }
  assert.deepEqual(failed, [], "peer key rules");
  console.log(`PASS testPeerKeyRules (${Object.keys(PEER_KEY_TESTS).length})`);
}
