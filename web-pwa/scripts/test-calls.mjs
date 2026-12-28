// Calls with a phone (PROTOCOL.md section 11): the texts, the signatures and the rules of the web side.
import assert from "node:assert/strict";
import fs from "node:fs";

import * as dr from "../src/crypto/doubleRatchet.js";
import { signPacket } from "../src/net/signedPacket.js";
import { parseCallWords, idOfKey, ringText, acceptText, otherText } from "../src/voice/callWords.js";
import { createVoiceHub } from "../src/voice/voiceHub.js";
import { createSosBook, createOwnSos, previewSos } from "../src/emergency/sosBook.js";

const vectors = JSON.parse(fs.readFileSync(new URL("../../app/src/test/resources/call_vectors.json", import.meta.url), "utf8"));
const { callId, caller: phoneVector, callee: webVector, PMW1, PMC1 } = vectors;
const tick = (ms = 30) => new Promise((r) => setTimeout(r, ms));

async function testCallWordsMatchAndroid() {
  assert.equal(await idOfKey(webVector.publicKey), webVector.nodeId.slice(2));
  const phoneId = await idOfKey(phoneVector.publicKey);
  const webId = await idOfKey(webVector.publicKey);
  assert.equal(ringText(callId, phoneId), PMW1.webRing.payload);
  assert.equal(acceptText(callId, phoneId), PMW1.webAccept.payload);
  assert.equal(acceptText(callId, webId), PMW1.phoneAccept.payload);
  assert.equal(otherText("ACK", callId), PMW1.phoneAck.payload);
  assert.equal(otherText("END", callId), PMW1.end.payload);
  assert.equal(otherText("DECLINE", callId, "KEY"), `DECLINE|PMW1|${callId}|KEY`);
  assert.deepEqual(parseCallWords(PMC1.ring), { word: "RING", form: "PMC1", callId, to: webId, key: phoneVector.callPublicKey, reason: "" });
  assert.equal(parseCallWords("RING").form, "OLD");
  assert.equal(parseCallWords("ringing").word, "RINGING");
  for (const bad of PMW1.refused) {
    const words = parseCallWords(bad);
    assert.ok(words === null || words.form === "OLD", `${bad} must not count as a new signal`);
  }
  // Signatures made by the program that made the vectors verify here, and ours verify with the same function.
  for (const [name, signer] of [["phoneRing", phoneVector], ["phoneAck", phoneVector], ["phoneAccept", phoneVector], ["end", phoneVector], ["webAccept", webVector], ["webOffer", webVector], ["webRing", webVector]]) {
    const v = PMW1[name];
    assert.ok(await dr.verifyCallHeader(signer.publicKey, { packetId: v.id, type: v.type, srcNodeId: v.srcId, timestamp: v.ts, payload: v.payload, sig: v.sig }), name);
  }
  console.log("PASS testCallWordsMatchAndroid");
}

class FakePc {
  static all = [];
  constructor() { this.remoteDescription = null; this.localDescription = null; this.added = []; this.closed = false; this.connectionState = "new"; FakePc.all.push(this); }
  addTrack() {}
  async createOffer() { return { type: "offer", sdp: "v=0 offer" }; }
  async createAnswer() { return { type: "answer", sdp: "v=0 answer" }; }
  async setLocalDescription(d) { this.localDescription = d; }
  async setRemoteDescription(d) { this.remoteDescription = d; }
  async addIceCandidate(c) { this.added.push(c); }
  close() { this.closed = true; }
  set state(s) { this.connectionState = s; this.onconnectionstatechange?.(); }
}
globalThis.RTCPeerConnection = FakePc;
globalThis.RTCSessionDescription = class { constructor(d) { Object.assign(this, d); } };
globalThis.RTCIceCandidate = class { constructor(d) { Object.assign(this, d); } };
let tracksStopped = 0;
let micOpened = 0;
Object.defineProperty(globalThis, "navigator", {
  value: { mediaDevices: { getUserMedia: async () => { micOpened += 1; return { getTracks: () => [{ stop: () => { tracksStopped += 1; } }], getAudioTracks: () => [] }; } } },
  configurable: true
});

/** A person with a key, who signs what a phone or another web app would send. */
async function person() {
  const keys = await dr.generateIdentityKeyPair();
  const id = `0x${await idOfKey(keys.pubKeyB64)}`;
  return { id, priv: keys.privKeyB64, pub: keys.pubKeyB64, hex: id.slice(2) };
}
let seq = 0;
const signed = (from, type, payload, extra = {}) =>
  signPacket(from.priv, { packetId: `t_${++seq}`, srcNodeId: from.id, type, payload, ...extra });

async function setup({ me, peers, hotspot = () => false, timing = {} }) {
  FakePc.all.length = 0;
  micOpened = 0;
  tracksStopped = 0;
  const sent = [];
  const states = [];
  const notices = [];
  const announced = [];
  const marks = new Set();
  const book = new Map(peers.map((p) => [p.id, { key: p.pub, name: "Alex", blocked: "", isContact: true, ...p.entry }]));
  const hub = createVoiceHub({
    getCredentials: () => ({}),
    me: () => ({ nodeId: me.id, pubKeyB64: me.pub }),
    contact: (id) => book.get(id) || { key: "", name: id, blocked: "", isContact: false },
    isHotspotPage: hotspot,
    marks: { has: (k) => marks.has(k), add: (k) => marks.add(k) },
    sendSignal: async (peerId, type, payload) => { sent.push({ peerId, type, payload }); return "inbox"; },
    announceKey: (id) => announced.push(id),
    askKey: (id) => announced.push(id),
    onNotice: (id, key) => notices.push(key),
    onStateChange: (s) => states.push(s),
    onRemoteAudioStream: () => {},
    timing: { ringMs: 5000, connectMs: 5000, repeatScale: 0, ...timing }
  });
  const receive = async (from, type, payload, extra, knownBefore = true) => {
    await hub.handleSignal(from.id, await signed(from, type, payload, extra), knownBefore);
    await tick();
  };
  const of = (type) => sent.filter((m) => m.type === type);
  const signals = () => of("WEBRTC_SIGNAL").map((m) => JSON.parse(m.payload));
  return { hub, sent, states, notices, announced, book, marks, receive, of, signals, status: () => states.at(-1)?.status };
}

const webrtc = (kind, id, extra = {}) => JSON.stringify({ kind, callId: id, ...extra });
const candidate = (n) => ({ sdpMid: "0", sdpMLineIndex: 0, candidate: `candidate:${n}` });
const ringFrom = (from, id, to) => `RING|PMC1|${id}|${to.hex}|${PMC1.ring.split("|")[4]}`;
const id2 = "ffeeddccbbaa99887766554433221100";

async function testWebCallsPhone() {
  const me = await person();
  const phone = await person();
  const stranger = await person();
  const t = await setup({ me, peers: [phone] });
  await t.hub.startCall(phone.id);
  await tick();
  const ring = t.of("CALL_RING")[0];
  const id = parseCallWords(ring.payload).callId;
  assert.equal(ring.payload, `RING|PMW1|${id}|${phone.hex}`);
  assert.equal(micOpened, 0);
  // Candidates that overtake the accept are kept.
  await t.receive(phone, "WEBRTC_SIGNAL", webrtc("ice", id, candidate(1)));
  // Nothing from anyone else, for another call, unsigned or old counts.
  await t.hub.handleSignal(phone.id, await signed(stranger, "CALL_ACCEPT", `ACCEPT|PMW1|${id}|${me.hex}`, { srcNodeId: phone.id }));
  await t.hub.handleSignal(phone.id, { packetId: "u", srcNodeId: phone.id, type: "CALL_ACCEPT", payload: `ACCEPT|PMW1|${id}|${me.hex}`, timestamp: Date.now() });
  await t.receive(phone, "CALL_ACCEPT", `ACCEPT|PMW1|${id2}|${me.hex}`);
  await t.receive(phone, "CALL_ACCEPT", `ACCEPT|PMW1|${id}|${me.hex}`, { timestamp: Date.now() - 60_000 });
  await t.receive(stranger, "CALL_END", `END|PMW1|${id}`);
  assert.equal(t.status(), "calling");
  await t.receive(phone, "CALL_ACCEPT", `ACCEPT|PMW1|${id}|${me.hex}`);
  assert.equal(t.of("CALL_ACCEPT_ACK")[0].payload, `ACK|PMW1|${id}`);
  assert.deepEqual(t.signals()[0], { kind: "offer", callId: id, sdp: "v=0 offer" });
  assert.equal(t.states.at(-1).encrypted, false, "not said before it is connected");
  await t.receive(phone, "WEBRTC_SIGNAL", webrtc("answer", id2, { sdp: "v=0 other" }));
  assert.equal(FakePc.all[0].remoteDescription, null);
  await t.receive(phone, "WEBRTC_SIGNAL", webrtc("answer", id, { sdp: "v=0 phone" }));
  assert.equal(FakePc.all[0].remoteDescription.sdp, "v=0 phone");
  assert.equal(FakePc.all[0].added.length, 1, "the early candidate");
  await t.receive(phone, "WEBRTC_SIGNAL", webrtc("answer", id, { sdp: "v=0 second" }));
  assert.equal(FakePc.all[0].remoteDescription.sdp, "v=0 phone");
  // An offer from the phone is never answered.
  await t.receive(phone, "WEBRTC_SIGNAL", webrtc("offer", id, { sdp: "v=0 swap" }));
  assert.equal(t.signals().filter((s) => s.kind === "answer").length, 0);
  FakePc.all[0].state = "connected";
  assert.equal(t.states.at(-1).encrypted, true);
  // A repeated accept is acknowledged again, without a second offer.
  await tick(400);
  await t.receive(phone, "CALL_ACCEPT", `ACCEPT|PMW1|${id}|${me.hex}`);
  assert.equal(t.of("CALL_ACCEPT_ACK").length, 2);
  assert.equal(t.signals().filter((s) => s.kind === "offer").length, 1);
  await t.receive(phone, "CALL_END", "ENDED");
  assert.equal(t.status(), "connected", "a bare word counts for nothing from a phone that signed PMW1");
  await t.receive(phone, "CALL_END", `END|PMW1|${id}`);
  assert.equal(t.status(), "idle");
  assert.ok(FakePc.all[0].closed);
  assert.equal(tracksStopped, 1);
  console.log("PASS testWebCallsPhone");
}

async function testPhoneCallsWeb() {
  const me = await person();
  const phone = await person();
  const t = await setup({ me, peers: [phone] });
  await t.receive(phone, "CALL_RING", ringFrom(phone, callId, me));
  assert.equal(t.status(), "ringing");
  assert.equal(t.of("CALL_RINGING")[0].payload, `RINGING|PMW1|${callId}`);
  await t.receive(phone, "WEBRTC_SIGNAL", webrtc("ice", callId, candidate(1)));
  assert.equal(micOpened, 0, "no microphone before the user accepts");
  assert.equal(t.signals().length, 0);
  t.hub.acceptIncoming();
  await tick();
  assert.equal(t.of("CALL_ACCEPT")[0].payload, `ACCEPT|PMW1|${callId}|${phone.hex}`);
  assert.equal(t.signals()[0].kind, "offer");
  await t.receive(phone, "CALL_ACCEPT_ACK", `ACK|PMW1|${callId}`);
  await t.receive(phone, "WEBRTC_SIGNAL", webrtc("answer", callId, { sdp: "v=0 phone" }));
  assert.equal(FakePc.all[0].added.length, 1);
  // The same ring again does not start anything new.
  await t.receive(phone, "CALL_RING", ringFrom(phone, callId, me));
  assert.equal(FakePc.all.length, 1);
  // The phone's app started again: a later ring replaces the call with a new connection and a new offer.
  await t.receive(phone, "CALL_RING", ringFrom(phone, id2, me), { timestamp: Date.now() + 500 });
  assert.ok(FakePc.all[0].closed);
  assert.equal(FakePc.all.length, 2);
  assert.equal(t.signals().filter((s) => s.kind === "offer").at(-1).callId, id2);
  // An older ring that somebody kept does nothing, and the finished call cannot be rung again.
  await t.receive(phone, "CALL_RING", ringFrom(phone, callId, me), { timestamp: Date.now() + 900 });
  assert.equal(FakePc.all.length, 2);
  // Failure ends the call with the text, never goes on another way.
  FakePc.all[1].state = "failed";
  await tick();
  assert.equal(t.status(), "idle");
  assert.deepEqual(t.notices, ["callNotConnected"]);
  console.log("PASS testPhoneCallsWeb");
}

async function testWebCallsWeb() {
  const me = await person();
  const other = await person();
  const t = await setup({ me, peers: [other] });
  await t.receive(other, "CALL_RING", `RING|PMW1|${callId}|${me.hex}`);
  t.hub.acceptIncoming();
  await tick();
  assert.equal(t.signals().length, 0, "the web app that called makes the offer");
  await t.receive(other, "WEBRTC_SIGNAL", webrtc("ice", callId, candidate(1)));
  await t.receive(other, "WEBRTC_SIGNAL", webrtc("offer", callId, { sdp: "v=0 web" }));
  assert.equal(t.signals().find((s) => s.kind === "answer").sdp, "v=0 answer");
  assert.equal(FakePc.all[0].added.length, 1);
  await t.receive(other, "WEBRTC_SIGNAL", webrtc("offer", callId, { sdp: "v=0 second" }));
  assert.equal(FakePc.all.length, 1);
  t.hub.endCall(true);
  console.log("PASS testWebCallsWeb");
}

async function testRefusals() {
  const me = await person();
  const phone = await person();
  const stranger = await person();
  const heard = await person();
  // Never a ring from a stranger: somebody whose key was not held before the ring, also when they ring again.
  let t = await setup({ me, peers: [stranger] });
  await t.receive(stranger, "CALL_RING", ringFrom(stranger, callId, me), {}, false);
  await t.receive(stranger, "CALL_RING", ringFrom(stranger, callId, me));
  await t.receive(stranger, "CALL_RING", "RING", {}, false);
  assert.equal(t.sent.length, 0);
  assert.equal(t.states.length, 0);
  // Somebody only heard nearby, whose key is held, rings as on a phone.
  t = await setup({ me, peers: [heard] });
  await t.receive(heard, "CALL_RING", ringFrom(heard, callId, me));
  assert.equal(t.status(), "ringing");
  t.hub.endCall(false);
  // A ring for another key, and the old form.
  t = await setup({ me, peers: [phone] });
  await t.receive(phone, "CALL_RING", ringFrom(phone, callId, stranger));
  assert.equal(t.of("CALL_DECLINE")[0].payload, `DECLINE|PMW1|${callId}|KEY`);
  assert.deepEqual(t.announced, [phone.id]);
  assert.equal(t.states.length, 0);
  t = await setup({ me, peers: [phone] });
  await t.receive(phone, "CALL_RING", "RING");
  await t.receive(phone, "CALL_RING", "RING");
  assert.equal(t.of("CALL_DECLINE")[0].payload, "DECLINE");
  assert.deepEqual(t.notices, ["callOldPhone"], "one note a minute");
  // After a signed PMW1 signal of theirs, bare words count for nothing and get no answer.
  t = await setup({ me, peers: [phone] });
  t.marks.add(phone.pub);
  await t.receive(phone, "CALL_RING", "RING");
  assert.equal(t.sent.length, 0);
  // An old phone answers our call: it ends, with the text, and no microphone was opened.
  t = await setup({ me, peers: [phone] });
  await t.hub.startCall(phone.id);
  await t.receive(phone, "CALL_ACCEPT", "ACCEPT");
  assert.equal(t.status(), "idle");
  assert.deepEqual(t.notices, ["callOldPhone"]);
  assert.equal(micOpened, 0);
  // A changed or waiting key: no call either way.
  for (const blocked of ["changed", "waiting"]) {
    t = await setup({ me, peers: [{ ...phone, entry: { blocked } }] });
    await t.hub.startCall(phone.id);
    assert.equal(t.sent.length, 0);
    await t.receive(phone, "CALL_RING", ringFrom(phone, callId, me));
    assert.equal(t.of("CALL_DECLINE")[0].payload, `DECLINE|PMW1|${callId}|KEY`);
    assert.deepEqual(t.notices, ["callKeyChanged", "callKeyChanged"]);
  }
  // No key yet.
  t = await setup({ me, peers: [] });
  await t.hub.startCall(phone.id);
  assert.deepEqual(t.notices, ["callNoPeerKey"]);
  assert.deepEqual(t.announced, [phone.id]);
  // Hotspot guests have no private calls.
  t = await setup({ me, peers: [phone], hotspot: () => true });
  await t.hub.startCall(phone.id);
  await t.receive(phone, "CALL_RING", ringFrom(phone, callId, me));
  assert.equal(t.sent.length, 0);
  assert.deepEqual(t.notices, ["callHotspot"]);
  // Somebody else rings during a call: busy, with their call ID.
  const second = await person();
  t = await setup({ me, peers: [phone, second] });
  await t.hub.startCall(phone.id);
  await t.receive(second, "CALL_RING", ringFrom(second, id2, me));
  assert.equal(t.of("CALL_BUSY")[0].payload, `BUSY|PMW1|${id2}`);
  assert.equal(t.status(), "calling");
  t.hub.endCall(true);
  console.log("PASS testRefusals");
}

async function testNoMicrophone() {
  const me = await person();
  const phone = await person();
  const real = navigator.mediaDevices;
  try {
    navigator.mediaDevices = null;
    let t = await setup({ me, peers: [phone] });
    await t.hub.startCall(phone.id);
    await tick();
    assert.equal(t.sent.length, 0, "no ring without a microphone");
    await t.receive(phone, "CALL_RING", ringFrom(phone, callId, me));
    t.hub.acceptIncoming();
    await tick();
    assert.equal(t.of("CALL_ACCEPT").length, 0);
    assert.equal(t.of("CALL_DECLINE").length, 1);
    assert.deepEqual(t.notices, ["callNoMic", "callNoMic"]);
    // Refused when asked: the call ends, and it is never shown as encrypted.
    navigator.mediaDevices = { getUserMedia: async () => { throw new Error("denied"); } };
    t = await setup({ me, peers: [phone] });
    await t.receive(phone, "CALL_RING", ringFrom(phone, id2, me));
    t.hub.acceptIncoming();
    await tick(100);
    assert.equal(t.status(), "idle");
    assert.deepEqual(t.notices, ["callNoMic"]);
    assert.equal(t.signals().length, 0);
  } finally {
    navigator.mediaDevices = real;
  }
  console.log("PASS testNoMicrophone");
}

async function testBothCallAtOnce() {
  let [low, high] = [await person(), await person()];
  if (low.hex > high.hex) [low, high] = [high, low];
  // The smaller ID stays the caller.
  let t = await setup({ me: low, peers: [high] });
  await t.hub.startCall(high.id);
  await t.receive(high, "CALL_RING", ringFrom(high, id2, low));
  assert.equal(t.of("CALL_ACCEPT").length, 0);
  assert.equal(t.status(), "calling");
  t.hub.endCall(false);
  t = await setup({ me: high, peers: [low] });
  await t.hub.startCall(low.id);
  await t.receive(low, "CALL_RING", ringFrom(low, id2, high));
  assert.equal(t.of("CALL_ACCEPT")[0].payload, `ACCEPT|PMW1|${id2}|${low.hex}`);
  t.hub.endCall(false);
  console.log("PASS testBothCallAtOnce");
}

async function testCallsThatDoNotConnect() {
  const me = await person();
  const phone = await person();
  let t = await setup({ me, peers: [phone], timing: { ringMs: 60 } });
  await t.hub.startCall(phone.id);
  await tick(150);
  assert.equal(t.status(), "idle");
  assert.ok(t.of("CALL_END").length, "the other side stops ringing");
  t = await setup({ me, peers: [phone], timing: { connectMs: 60 } });
  await t.receive(phone, "CALL_RING", ringFrom(phone, callId, me));
  t.hub.acceptIncoming();
  await tick(200);
  assert.equal(t.status(), "idle");
  assert.deepEqual(t.notices, ["callNotConnected"]);
  // The other side has another key of mine.
  t = await setup({ me, peers: [phone] });
  await t.hub.startCall(phone.id);
  await tick();
  await t.receive(phone, "CALL_DECLINE", `DECLINE|PMW1|${parseCallWords(t.of("CALL_RING")[0].payload).callId}|KEY`);
  assert.deepEqual(t.notices, ["callNoPeerKey"]);
  assert.deepEqual(t.announced, [phone.id]);
  console.log("PASS testCallsThatDoNotConnect");
}

function testSosBook() {
  let now = 1_000_000;
  const book = createSosBook({ now: () => now });
  const sos = { packetId: "s1", srcId: "0xA", payload: "help", confirmed: true };
  assert.equal(book.receive(sos), true);
  assert.equal(book.receive(sos), false);
  // Without a packet ID the same SOS counts once.
  const bare = { srcId: "0xB", payload: "help", confirmed: false };
  assert.equal(book.receive(bare), true);
  assert.equal(book.receive(bare), false);
  // A new SOS is never held back, however often the alert was closed, and the same words after a clear are new.
  for (let i = 2; i < 8; i++) assert.equal(book.receive({ ...sos, packetId: `s${i}` }), true);
  book.clear([], { srcId: "0xB", timestamp: 5, confirmed: true });
  assert.equal(book.receive(bare), true);

  const victim = "0x1122334455661234";
  const row = (from, key, at, id) => ({ sos: true, sosConfirmed: true, sosFrom: from, sosKey: key, sosAt: at, sosId: id });
  const rows = [row(victim, "K1", 10, "a"), row(victim, "K1", 99, "b"), row("0xC", "K3", 10, "c")];
  const by = (srcId, key, extra = {}) => ({ srcId, key, timestamp: 50, confirmed: true, certified: false, ...extra });
  assert.equal(book.clear(rows, by(victim, "K1", { confirmed: false })).length, 0, "an unproven clear silences nothing");
  // The four character form of the ID, signed with any other key, ends nothing. Nor does the full ID with one.
  assert.equal(book.clear(rows, by("0x1234", "K2")).length, 0);
  assert.equal(book.clear(rows, by(victim, "K2")).length, 0);
  assert.equal(book.clear(rows, by(victim, "")).length, 0);
  assert.equal(book.clear(rows, by(victim, "K1")).length, 1);
  assert.deepEqual(rows.map((r) => r.sos), [false, true, true], "a newer SOS and another person's stay");
  // The key that the full ID is made from ends what was sent under exactly that ID.
  assert.equal(book.clear(rows, by(victim, "K4", { certified: true, timestamp: 100 })).length, 1);
  assert.equal(rows[2].sos, true);

  // A cleared SOS that is sent again after a reload stays quiet; a new one does not.
  let stored = null;
  const keep = { load: () => stored, save: (v) => { stored = v; } };
  const before = createSosBook(keep);
  before.clear([row(victim, "K1", 10, "p1")], by(victim, "K1"));
  const afterReload = createSosBook(keep);
  const again = { srcId: victim, key: "K1", packetId: "p1", payload: "help", confirmed: true, timestamp: 10 };
  assert.equal(afterReload.receive(again), false);
  assert.equal(afterReload.receive({ ...again, packetId: "p2", timestamp: 5 }), true, "even with a clock that went back");

  // Somebody else's unproven SOS under a sender's ID does not take the place of theirs on the row.
  const real = { sosFrom: "0xA", sosConfirmed: true, text: "real" };
  const forged = { sosFrom: "0xA", sosConfirmed: false, text: "forged" };
  assert.equal(previewSos([real, forged]), real);
  assert.equal(previewSos([forged]), forged);
  assert.equal(previewSos([]), null);

  const saved = {};
  const own = createOwnSos({ load: () => saved.on, save: (v) => { saved.on = v; } });
  assert.equal(own.cancel("Kim"), null, "nothing to cancel");
  own.raise();
  const reloaded = createOwnSos({ load: () => saved.on, save: (v) => { saved.on = v; } });
  const clear = reloaded.cancel("Kim");
  assert.equal(clear.type, "SOS_CLEAR");
  assert.equal(clear.dstNodeId, "ALL");
  assert.match(clear.payload, /Kim/);
  assert.ok(clear.packetId);
  assert.equal(reloaded.isActive(), true, "not before the clear has gone out");
  reloaded.sent(clear);
  assert.equal(own.isActive(), false);
  // A clear that goes out late does not end a newer SOS.
  own.raise();
  const stale = own.cancel("Kim");
  own.raise();
  own.sent(stale);
  assert.equal(own.isActive(), true);
  console.log("PASS testSosBook");
}

function testMainWiring() {
  const main = fs.readFileSync(new URL("../src/main.js", import.meta.url), "utf8");
  assert.ok(!/!\s*sendLocalHostPacket\(/.test(main), "sendLocalHostPacket is async: its result has to be awaited");
  assert.ok(/"CALL_ACCEPT_ACK"/.test(main.slice(main.indexOf("VOICE_SIGNAL_TYPES = "), main.indexOf("const maySessionReset"))));
  console.log("PASS testMainWiring");
}

export async function testCalls() {
  await testCallWordsMatchAndroid();
  await testWebCallsPhone();
  await testPhoneCallsWeb();
  await testWebCallsWeb();
  await testRefusals();
  await testNoMicrophone();
  await testBothCallAtOnce();
  await testCallsThatDoNotConnect();
  testSosBook();
  testMainWiring();
}
