/* Copyright (c) 2026 Konstantinos Kourtis - SPDX-License-Identifier: GPL-3.0-only */
// Nothing is shown as sent that was not sent, and nothing meant to be encrypted leaves in the clear.
// The handlers are run exactly as main.js has them, with the page around them stubbed.
import assert from "node:assert/strict";
import fs from "node:fs";

import { TRANSLATIONS, label } from "../src/i18n.js";
import { statusFromOutcome } from "../src/net/outbox.js";

const read = (file) => fs.readFileSync(new URL(file, import.meta.url), "utf8");

function slice(main, from, to) {
  const start = main.indexOf(from);
  const end = main.indexOf(to, start);
  assert.ok(start > 0 && end > start, `${from} not found in main.js`);
  return main.slice(start, end);
}

const run = (code, deps) => new Function(...Object.keys(deps), code)(...Object.values(deps));

/** A page that keeps the listeners, so that a test can press its buttons. */
function fakeDocument() {
  const elements = new Map();
  const get = (id) => {
    if (!elements.has(id)) {
      const listeners = {};
      elements.set(id, {
        value: "", textContent: "", hidden: false, listeners,
        addEventListener: (type, fn) => { listeners[type] = fn; },
        close() {}, showModal() {}
      });
    }
    return elements.get(id);
  };
  return { getElementById: get };
}

/** Types [text] into the chat [threadId] and presses Send. */
async function submit({ threadId = "channel_primary", canEncrypt, passphrase = "", host = false, relay = "none", text = "rally at nine" }) {
  const main = read("../src/main.js");
  const code = slice(main, 'document.getElementById("chatSendForm")', "// Add DM peer");
  const document = fakeDocument();
  const sent = [];
  const chat = [];
  const input = document.getElementById("chatMessageInput");
  input.value = text;
  run(code, {
    document, canEncrypt, statusFromOutcome,
    globalThis: { crypto: canEncrypt ? { subtle: {} } : {} },
    state: { activeThreadId: threadId, passphrase, nodeId: "0xAAA1", callsign: "Me", pubKeyB64: "", privKeyB64: "", peers: new Map() },
    movedThreads: new Map(), shownThread: threadId, drafts: new Map(), normId: (id) => id, idHex: (id) => id,
    t: (key) => key,
    asTypedText: (s) => s,
    encryptChannelPayload: async (s, secret) => (secret.length >= 8 ? `PM3:sealed(${s.length})` : ""),
    contacts: { routeWhenChecked: async () => {}, mayWrite: async () => true, delivery: () => ({ destinations: [], sure: true }) },
    sendLocalHostPacket: async (pkt) => { if (host) sent.push(pkt); return host; },
    cfRealtime: {
      send: (pkt) => sent.push(pkt),
      sendRouted: async (pkt) => { if (relay !== "none") sent.push(pkt); return relay; }
    },
    appendMessage: (m) => { const msg = { ...m }; chat.push(msg); return msg; },
    renderMessages: () => {},
    ratchetEncrypt: async () => ({ enc: null, errName: "TypeError" }),
    noteSentPayload: async () => {}, noteSent: () => {}, announcer: { before: async () => {} }
  });
  await document.getElementById("chatSendForm").listeners.submit({ preventDefault() {} });
  return { sent, chat, input };
}

async function testNoCryptoRefusesPrivateChats() {
  for (const opts of [{ threadId: "dm_0xBBB2" }, { passphrase: "team secret phrase" }, { passphrase: "short" }]) {
    const { sent, chat, input } = await submit({ canEncrypt: false, host: true, relay: "room", ...opts });
    const where = JSON.stringify(opts);
    assert.deepEqual(sent, [], `nothing leaves: ${where}`);
    assert.deepEqual(chat.filter((m) => m.isSelf), [], `nothing shown as mine: ${where}`);
    assert.equal(chat.at(-1)?.text, "cannotEncrypt", where);
    assert.equal(input.value, "rally at nine", "the text is given back");
  }
}

async function testNoCryptoPublicChannelIsLabelled() {
  const { sent, chat } = await submit({ canEncrypt: false, host: true });
  assert.deepEqual(sent.map((p) => [p.type, p.dstNodeId, p.payload]), [["CHAT", "ALL", "rally at nine"]]);
  assert.equal(chat[0].transport, "NOT ENCRYPTED");
  assert.equal(chat[0].deliveryStatus, "SENT");
  const lost = await submit({ canEncrypt: false });
  assert.equal(lost.chat[0].deliveryStatus, "NOT SENT", "no hotspot and no relay");
  for (const lang of ["tNotEncrypted", "stNotSent", "cannotEncrypt"]) {
    assert.ok(TRANSLATIONS.en[lang] && TRANSLATIONS.el[lang], lang);
  }
  assert.equal(label("NOT ENCRYPTED"), "Not encrypted");
  assert.equal(label("not sent"), "not sent");
}

async function testWithCryptoTheTeamChannelStaysEncrypted() {
  const { sent, chat } = await submit({ canEncrypt: true, passphrase: "team secret phrase", relay: "room" });
  assert.match(sent[0].payload, /^PM3:/);
  assert.equal(chat[0].transport, "PM2 E2EE");
  assert.equal(chat[0].deliveryStatus, "SENT");
}

async function testSosAndCheckInSayWhatLeft() {
  const main = read("../src/main.js");
  const code = slice(main, "/** Over the hotspot and over the relay", "// v2.0.0 QR Camera Scanner");
  for (const [host, relay, sos, checkIn] of [
    [true, "none", "SENT", "SENT"], [false, "room", "SENT", "NOT SENT"], [false, "none", "NOT SENT", "NOT SENT"]
  ]) {
    const document = fakeDocument();
    const sent = [];
    const chat = [];
    run(code, {
      document, statusFromOutcome,
      sosDialog: null, webSiren: { stop() {}, toggle() {}, isActive: () => false },
      ownSos: { raise() {}, cancel: () => null, isActive: () => false, sent() {} },
      sosCancelBtn: document.getElementById("sosCancelBtn"),
      state: { callsign: "Me", nodeId: "0xAAA1", userLat: 1, userLon: 2 },
      t: (key) => key,
      buildSafeCheckInText: () => "safe",
      sendLocalHostPacket: async (pkt) => { if (host) sent.push(pkt); return host; },
      cfRealtime: {
        send: (pkt) => sent.push(pkt),
        sendRouted: async (pkt) => { if (relay !== "none") sent.push(pkt); return relay; }
      },
      appendMessage: (m) => { const msg = { deliveryStatus: "SENT", ...m }; chat.push(msg); return msg; },
      renderMessages: () => {}
    });
    await document.getElementById("sosBroadcastBtn").listeners.click({});
    await document.getElementById("sosImSafeBtn").listeners.click({});
    await new Promise((done) => setTimeout(done, 0));
    const where = `hotspot ${host}, relay ${relay}`;
    assert.deepEqual(chat.map((m) => m.deliveryStatus), [sos, checkIn], where);
    assert.equal(sent.some((p) => p.type === "SOS"), sos === "SENT", `the SOS goes out: ${where}`);
  }
}

async function testVoiceNotesAndFilesAreNotPretended() {
  const main = read("../src/main.js");
  const page = read("../index.html");
  assert.ok(!page.includes("chatMediaFileInput"), "no file is taken that cannot be sent");
  for (const id of ["chatAttachBtn", "chatVoiceNoteBtn"]) {
    assert.match(page, new RegExp(`id="${id}"[^>]*aria-disabled="true"`), id);
  }
  assert.ok(!/MediaRecorder|voiceNoteMsg|"VOICE NOTE",\s*isSelf/.test(main), "no recording that stays here");
  const document = fakeDocument();
  run(slice(main, "// Voice notes and files", "// v2.0.0 GPX Import"), { document, t: (key) => key });
  for (const id of ["chatAttachBtn", "chatVoiceNoteBtn"]) {
    document.getElementById("composerNote").textContent = "";
    document.getElementById(id).listeners.click({});
    assert.equal(document.getElementById("composerNote").textContent, "appOnlyMedia", id);
  }
  assert.match(TRANSLATIONS.en.appOnlyMedia, /only in the Android app/);
  assert.match(TRANSLATIONS.el.appOnlyMedia, /μόνο στην εφαρμογή Android/);
}

async function testStoredChatsNoLongerClaimTooMuch() {
  const { correctStoredClaims } = await import("../src/net/sendRules.js");
  const stored = () => [
    { isSelf: true, transport: "VOICE NOTE", deliveryStatus: "SENT" },
    { isSelf: true, transport: "FILE", deliveryStatus: "SENT" },
    { isSelf: true, transport: "PM2 E2EE", deliveryStatus: "SENT" },
    { isSelf: false, transport: "FILE", deliveryStatus: "" }
  ];
  const plain = correctStoredClaims(stored(), false);
  assert.deepEqual(plain.map((m) => m.deliveryStatus), ["NOT SENT", "NOT SENT", "SENT", ""]);
  assert.equal(plain[2].transport, "NOT ENCRYPTED");
  assert.equal(correctStoredClaims(stored(), true)[2].transport, "PM2 E2EE");
}

/** What the page hands the hotspot phone is only what the phone takes (PulseMeshWebServer, portalTakes). */
async function testHotspotPageKeepsPrivateThingsFromThePhone() {
  const { portalTakes } = await import("../src/net/sendRules.js");
  const main = read("../src/main.js");
  const wire = [];
  const send = run(`${slice(main, "async function sendToPortal(pkt)", "const VOICE_SIGNAL_TYPES")}\nreturn sendToPortal;`, {
    portalTakes, state: { nodeId: "0xAAA1", callsign: "Me" }, portalSosKey: () => "k",
    localWs: { readyState: 1, send: (data) => wire.push(JSON.parse(data).data.type) }, localWsAuthed: true,
    WebSocket: { OPEN: 1 }
  });
  for (const type of ["E2EE_DM", "MSG_CHANGE", "CHAT_DELETE", "REACTION", "CHAT_READ", "KEY_REQ", "RTC_OFFER", "CHAT"]) {
    assert.equal(await send({ type, dstNodeId: "0xBBB2", payload: "x" }), false, type);
  }
  assert.equal(await send({ type: "MSG_CHANGE", dstNodeId: "ALL", payload: "x" }), false);
  assert.deepEqual(wire, []);
  for (const type of ["CHAT", "SOS", "SOS_CLEAR", "VOICE", "HEARTBEAT"]) {
    assert.equal(await send({ type, payload: "x" }), true, type);
  }
  assert.equal(await send({ type: "CHAT_ACK", dstNodeId: "0xBBB2", payload: "x" }), true);
}

async function testHotspotPageSaysWhatDidNotGo() {
  const main = read("../src/main.js");
  const said = [];
  const state = { isLocalHost: true, pendingChanges: [{ thread: "dm_0xBBB2", op: "unsend" }] };
  const changes = run(`let changesRunning = false, changesAgain = false;
    ${slice(main, "async function sendPendingChanges()", "/** True if [pending] went out")}\nreturn sendPendingChanges;`, {
    state, saveConfig: () => {}, sendChange: async () => false,
    sayNotPassedOn: (threadId, key) => said.push([threadId, key])
  });
  await changes();
  assert.deepEqual(said, [["dm_0xBBB2", "hotspotNoChange"]]);
  assert.equal(state.pendingChanges.length, 1, "it waits");
  for (const key of ["hotspotNoChange", "hotspotNoPrivate"]) assert.ok(TRANSLATIONS.en[key] && TRANSLATIONS.el[key], key);
}

const failed = [];
for (const test of [
  testNoCryptoRefusesPrivateChats, testNoCryptoPublicChannelIsLabelled, testWithCryptoTheTeamChannelStaysEncrypted,
  testSosAndCheckInSayWhatLeft, testVoiceNotesAndFilesAreNotPretended, testStoredChatsNoLongerClaimTooMuch,
  testHotspotPageKeepsPrivateThingsFromThePhone, testHotspotPageSaysWhatDidNotGo
]) {
  try {
    await test();
    console.log(`PASS ${test.name}`);
  } catch (err) {
    failed.push(test.name);
    console.error(`FAIL ${test.name}: ${err.message}`);
  }
}
assert.deepEqual(failed, [], "honest send tests");
