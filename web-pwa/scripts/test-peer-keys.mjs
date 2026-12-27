// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/** A contact's key must match its ID: the rules of the Android app (PeerKeyPolicy.kt) in the web app. */
import assert from "node:assert/strict";

import * as dr from "../src/crypto/doubleRatchet.js";
import { certifies, decide, deriveNodeId, idHex, sameId } from "../src/crypto/peerKeyPolicy.js";
import { createPeerKeyBook } from "../src/crypto/peerKeyBook.js";
import { checkReplacement, createReplacementProof } from "../src/crypto/nodeReplacement.js";
import { admitPacket, createSessionResetLimiter, describePeer, takeSignedPreKey } from "../src/net/peerGate.js";
import { openDirectMessage } from "../src/net/directMessage.js";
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

export const PEER_KEY_TESTS = {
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
    assert.equal(await applyReceipt(messages, await packet(alice, "CHAT_READ", { payload: "m2" }), alice.pub), true);
    assert.equal(messages[0].deliveryStatus, "READ");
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
    assert.equal(second.book.get(madeUp).key, mallory.pub);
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
    assert.equal((await contacts.routeWhenChecked(carol.id)).username, "carol", "someone being written to");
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
