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
async function submit({ threadId = "channel_primary", canEncrypt, passphrase = "", host = false, relay = "none", text = "rally at nine", isLocalHost = false }) {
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
    state: { activeThreadId: threadId, passphrase, isLocalHost, nodeId: "0xAAA1", callsign: "Me", pubKeyB64: "", privKeyB64: "", peers: new Map() },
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
    WebSocket: { OPEN: 1 }, getPortalAuthHeaders: (h) => h,
    fetch: async (url, init) => { wire.push(JSON.parse(init.body).type); return { ok: true }; }
  });
  for (const type of ["E2EE_DM", "MSG_CHANGE", "CHAT_DELETE", "REACTION", "KEY_REQ", "RTC_OFFER", "CHAT"]) {
    assert.equal(await send({ type, dstNodeId: "0xBBB2", payload: "x" }), false, type);
  }
  assert.equal(await send({ type: "MSG_CHANGE", dstNodeId: "ALL", payload: "x" }), false);
  assert.deepEqual(wire, []);
  for (const type of ["CHAT", "SOS", "SOS_CLEAR", "VOICE", "HEARTBEAT"]) {
    assert.equal(await send({ type, payload: "x" }), true, type);
  }
  for (const type of ["CHAT_ACK", "CHAT_READ"]) {
    assert.equal(await send({ type, dstNodeId: "0xBBB2", payload: "x" }), true, type);
  }
}

async function testFindPeopleSaysOnlyWhatHappens() {
  const main = read("../src/main.js");
  const code = slice(main, 'document.getElementById("topPingBtn")', "// v2.0.0 Theme Preset");
  for (const [isLocalHost, takes, said] of [[false, false, "pingNotSent"], [true, true, "pingPhoneOnly"], [true, false, "pingNotSent"]]) {
    const document = fakeDocument();
    const mapStatusPill = { textContent: "" };
    run(code, {
      document, mapStatusPill, t: (key) => key, state: { isLocalHost },
      sendLocalHostPacket: async () => takes
    });
    await document.getElementById("topPingBtn").listeners.click({});
    assert.equal(mapStatusPill.textContent, said, `hotspot ${isLocalHost}, taken ${takes}`);
  }
  assert.ok(!TRANSLATIONS.en.pingSent, "no claim of a hello to nearby devices");
}

/** The WebSocket gives no answer to wait for, so what is shown as sent goes by a request that answers. */
async function testHotspotRefusalIsNotShownAsSent() {
  const { portalTakes } = await import("../src/net/sendRules.js");
  const main = read("../src/main.js");
  const ws = [];
  const send = run(`${slice(main, "async function sendToPortal(pkt)", "const VOICE_SIGNAL_TYPES")}\nreturn sendToPortal;`, {
    portalTakes, state: { nodeId: "0xAAA1", callsign: "Me" }, portalSosKey: () => "k",
    localWs: { readyState: 1, send: (data) => ws.push(JSON.parse(data).data.type) }, localWsAuthed: true,
    WebSocket: { OPEN: 1 }, getPortalAuthHeaders: (h) => h,
    fetch: async () => ({ ok: false, status: 403 })
  });
  for (const type of ["CHAT", "SOS", "SOS_CLEAR", "CHAT_ACK", "HEARTBEAT"]) {
    assert.equal(await send({ type, payload: "x" }), false, type);
  }
  assert.deepEqual(ws, []);
  // Sound keeps its order on the WebSocket; the phone's error answer is shown.
  assert.equal(await send({ type: "VOICE", payload: "x" }), true);
  const notes = [];
  const onmessage = run(`let localWsAuthed = true; const localWs = {};
    ${slice(main, "localWs.onmessage = (ev) =>", "async function probeAndroidHotspotHost").replace(/\n  }\s*$/, "")}\nreturn localWs.onmessage;`, {
    voiceStatusNote: (text) => notes.push(text), t: (key) => key
  });
  onmessage({ data: JSON.stringify({ event: "error", action: "send", error: "session_not_registered" }) });
  assert.deepEqual(notes, ["walkieRefused"]);
}

async function testHotspotChangeThatCannotGoIsNotApplied() {
  const main = read("../src/main.js");
  const code = slice(main, "/** Edits or unsends my message", "const editDialog");
  for (const [isLocalHost, goes, applied] of [[true, false, false], [true, true, true], [false, false, true]]) {
    for (const op of ["edit", "unsend"]) {
      const said = [];
      const queued = [];
      const deleted = [];
      const m = { packetId: "p1", threadId: "dm_0xBBB2", text: "old", outPkt: {}, isSelf: true };
      const state = { isLocalHost, pendingChanges: [], peers: new Map(), nodeId: "0xAAA1", callsign: "Me" };
      const change = run(`${code}\nreturn changeMessage;`, {
        state, saveConfig: () => {}, renderMessages: () => {}, t: (key) => key, normId: (id) => id,
        sendChange: async (pending, message) => { assert.equal(message.text, op === "edit" ? "new" : ""); return goes; },
        queueChange: (msg, what) => queued.push(what),
        appendMessage: (msg) => said.push(msg.text),
        sendLocalHostPacket: async () => false, cfRealtime: { send: (pkt) => deleted.push(pkt.type) }
      });
      const patch = op === "edit" ? { text: "new", editedAt: 5 } : { unsent: true, text: "" };
      await change(m, op, patch);
      await change({ ...m, text: "old" }, op, patch);
      const where = `${op}, hotspot ${isLocalHost}, goes ${goes}`;
      assert.equal(m.text, applied ? patch.text : "old", where);
      assert.equal(Boolean(m.unsent), applied && op === "unsend", where);
      assert.deepEqual(said, applied ? [] : ["hotspotNoChange", "hotspotNoChange"], `said every time: ${where}`);
      if (!applied) assert.deepEqual([queued, deleted], [[], []], where);
    }
  }
}

async function testTeamKeyChannelIsRefusedOnTheHotspotPage() {
  const { sent, chat, input } = await submit({ canEncrypt: true, passphrase: "team secret phrase", host: true, relay: "room", isLocalHost: true });
  assert.deepEqual(sent, []);
  assert.deepEqual(chat.filter((m) => m.isSelf), []);
  assert.equal(chat.at(-1)?.text, "hotspotNoTeamKey");
  assert.equal(input.value, "rally at nine");
  const { portalTakes } = await import("../src/net/sendRules.js");
  assert.equal(portalTakes({ type: "CHAT", payload: "PM3:AbCd+/09=" }), false);
  assert.equal(portalTakes({ type: "CHAT", payload: "PM3: is a unit" }), true);
}

async function testEncryptionClaimIsNotTooBroad() {
  for (const lang of ["en", "el"]) assert.ok(!/^(Chat messages are|Τα μηνύματα συνομιλίας)/.test(TRANSLATIONS[lang].cryptoDetails), lang);
  assert.match(TRANSLATIONS.en.cryptoDetails, /check-ins/);
}

/** What the hotspot note advises has to work: with no key, text goes to Everyone, also from an HTTPS page. */
async function testHotspotPageWithoutKeySendsPublicText() {
  const { sent, chat } = await submit({ canEncrypt: true, host: true, isLocalHost: true });
  assert.deepEqual(sent.map((p) => [p.type, p.dstNodeId, p.payload]), [["CHAT", "ALL", "rally at nine"]]);
  assert.equal(chat[0].transport, "NOT ENCRYPTED");
  assert.equal(chat[0].deliveryStatus, "SENT");
}

const failed = [];
for (const test of [
  testNoCryptoRefusesPrivateChats, testNoCryptoPublicChannelIsLabelled, testWithCryptoTheTeamChannelStaysEncrypted,
  testSosAndCheckInSayWhatLeft, testVoiceNotesAndFilesAreNotPretended, testStoredChatsNoLongerClaimTooMuch,
  testHotspotPageKeepsPrivateThingsFromThePhone, testFindPeopleSaysOnlyWhatHappens, testHotspotRefusalIsNotShownAsSent,
  testHotspotChangeThatCannotGoIsNotApplied, testTeamKeyChannelIsRefusedOnTheHotspotPage, testEncryptionClaimIsNotTooBroad,
  testHotspotPageWithoutKeySendsPublicText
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
