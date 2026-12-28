// The open walkie-talkie, what is taken from the channel room, and what channel traffic may push out.
import assert from "node:assert/strict";

import { createVoicePlayer, createWalkie, decodeVoice, downsample, encodeVoice, recordMicrophone, takesVoice } from "../src/voice/walkie.js";
import { takesFromChannel } from "../src/net/channelFilter.js";
import { trimMessages } from "../src/net/chatChanges.js";

const tick = () => new Promise((r) => setTimeout(r, 10));

function testVoiceCodec() {
  // As Android reads it: "ULAW8K:" is G.711 mu-law at 8 kHz.
  const tone = Float32Array.from({ length: 1280 }, (_, i) => 0.5 * Math.sin(i / 5));
  const text = encodeVoice(tone);
  assert.ok(text.startsWith("ULAW8K:"));
  const back = decodeVoice(text);
  assert.equal(back.length, 1280);
  assert.ok(back.every((v, i) => Math.abs(v - tone[i]) < 0.03));
  assert.equal(Buffer.from(encodeVoice(Float32Array.of(0)).slice(7), "base64")[0], 0xff, "G.711 silence");
  // A phone's frames: 160 ms without a mark is 8 kHz, 640 bytes are 4 kHz, and ADPCM.
  assert.equal(decodeVoice(Buffer.alloc(1280, 0xff).toString("base64")).length, 1280);
  assert.equal(decodeVoice(Buffer.alloc(640, 0xff).toString("base64")).length, 1280);
  const adpcm = Buffer.from([0, 0, 0, 0, 0x77, 0x77]);
  const up = decodeVoice(`ADPCM8K:${adpcm.toString("base64")}`);
  assert.equal(up.length, 4);
  assert.ok(up[3] > up[0]);
  assert.equal(decodeVoice("=sealed").length, 0);
  assert.equal(downsample(new Float32Array(4800), 48000).length, 800);
  console.log("PASS testVoiceCodec");
}

async function testWalkie() {
  const sent = [];
  const notes = [];
  let inCall = false;
  let stopped = 0;
  let feed = null;
  let fail = false;
  const walkie = createWalkie({
    nodeId: () => "0xAB_CD",
    send: async (pkt) => { sent.push(pkt); return true; },
    isInCall: () => inCall,
    onNotice: (key) => notes.push(key),
    onTalking: () => {},
    record: async (onSamples) => {
      if (fail) throw new Error("denied");
      feed = onSamples;
      return () => { stopped += 1; };
    }
  });
  await walkie.press();
  feed(new Float32Array(2000), 8000);
  await tick();
  assert.equal(sent.length, 1);
  assert.equal(sent[0].type, "VOICE");
  assert.equal(sent[0].dstNodeId, "ALL");
  assert.match(sent[0].packetId, /^vs_ABCD_\d+_\d+$/);
  walkie.release();
  await tick();
  assert.equal(sent.length, 2, "what is left goes out too");
  assert.equal(stopped, 1);
  feed(new Float32Array(2000), 8000);
  await tick();
  assert.equal(sent.length, 2, "nothing after the button is let go");
  // Let go before the microphone opened: it is closed again at once.
  const early = walkie.press();
  walkie.release();
  await early;
  assert.equal(stopped, 2);
  inCall = true;
  await walkie.press();
  inCall = false;
  fail = true;
  await walkie.press();
  assert.deepEqual(notes, ["walkieEndCall", "callNoMic"]);
  assert.ok(takesVoice({ type: "VOICE", dstNodeId: "ALL" }, false));
  assert.ok(!takesVoice({ type: "VOICE", dstNodeId: "0x1" }, false));
  assert.ok(!takesVoice({ type: "CALL_AUDIO", dstNodeId: "ALL" }, false));
  assert.ok(!takesVoice({ type: "VOICE", dstNodeId: "ALL" }, true), "not into a private call");
  console.log("PASS testWalkie");
}

function testPlayer() {
  const sources = [];
  const context = {
    currentTime: 0,
    createBuffer: (channels, length) => ({ duration: length / 8000, getChannelData: () => new Float32Array(length) }),
    createBufferSource: () => {
      const source = { stopped: false, connect() {}, start(at) { this.at = at; }, stop() { this.stopped = true; } };
      sources.push(source);
      return source;
    }
  };
  let now = 0;
  const player = createVoicePlayer({ newContext: () => context, now: () => now });
  const frame = (n) => encodeVoice(new Float32Array(1280).fill(n / 100));
  for (let i = 0; i < 100; i++) player.play("0xA", frame(i % 50), "room");
  assert.ok(sources.length <= 20, `at most a few seconds wait, not ${sources.length} frames`);
  player.stop();
  assert.ok(sources.every((s) => s.stopped), "nothing goes on into a call");
  player.play("0xA", frame(60), "room");
  assert.ok(sources.at(-1).at < 1, "the queue starts afresh");
  // The same sound over the hotspot and the relay is heard once; a sender may repeat their own.
  const n = sources.length;
  player.play("0xA", frame(70), "hotspot");
  player.play("0xa", frame(70), "room");
  assert.equal(sources.length, n + 1);
  player.play("0xA", frame(70), "hotspot");
  assert.equal(sources.length, n + 2);
  now += 20_000;
  player.play("0xA", frame(70), "room");
  assert.equal(sources.length, n + 3);
  console.log("PASS testPlayer");
}

async function testMicrophoneIsClosedWhenSetupFails() {
  let stopped = 0;
  const before = { window: globalThis.window, navigator: globalThis.navigator };
  Object.defineProperty(globalThis, "navigator", {
    value: { mediaDevices: { getUserMedia: async () => ({ getTracks: () => [{ stop: () => { stopped += 1; } }] }) } },
    configurable: true
  });
  globalThis.window = { AudioContext: class { constructor() { throw new Error("no audio"); } } };
  try {
    await assert.rejects(recordMicrophone(() => {}));
    assert.equal(stopped, 1);
  } finally {
    globalThis.window = before.window;
    Object.defineProperty(globalThis, "navigator", { value: before.navigator, configurable: true });
  }
  console.log("PASS testMicrophoneIsClosedWhenSetupFails");
}

async function testClip() {
  const sent = [];
  const states = [];
  const walkie = createWalkie({
    nodeId: () => "0xAB", send: async (pkt) => { sent.push(pkt); return true; }, isInCall: () => false,
    onNotice: () => {}, onTalking: () => {}, onClip: (on) => states.push(on)
  });
  const saying = walkie.say(new Float32Array(8000 * 5), 8000);
  await tick();
  assert.deepEqual(states, [true]);
  walkie.stopClip();
  await saying;
  assert.deepEqual(states, [true, false]);
  assert.equal(sent.length, 1, "nothing is sent after stopping");
  console.log("PASS testClip");
}

function testChannelFilterAndTrim() {
  for (const type of ["SOS", "SOS_CLEAR"]) {
    assert.ok(takesFromChannel(type, "ALL", false), `${type} to everyone`);
    assert.ok(takesFromChannel(type, "BROADCAST", false));
    assert.ok(!takesFromChannel(type, "0x99", false));
  }
  assert.ok(takesFromChannel("HEARTBEAT", "ALL", false));
  assert.ok(!takesFromChannel("CHAT", "ALL", false));
  assert.ok(takesFromChannel("CHAT", "0x1", true));
  assert.ok(!takesFromChannel("VOICE", "0x1", true));

  const messages = [{ threadId: "dm_0x1", n: 0 }];
  for (let i = 1; i <= 500; i++) {
    messages.push({ threadId: "channel_primary", n: i });
    trimMessages(messages);
  }
  assert.equal(messages.filter((m) => m.threadId === "dm_0x1").length, 1, "channel traffic keeps private chats");
  assert.equal(messages.length, 401);
  assert.equal(messages[1].n, 101);
  for (let i = 0; i < 450; i++) {
    messages.push({ threadId: "dm_0x2" });
    trimMessages(messages);
  }
  assert.equal(messages.filter((m) => m.threadId.startsWith("dm_")).length, 400);
  assert.equal(messages.filter((m) => m.threadId === "channel_primary").length, 400);
  console.log("PASS testChannelFilterAndTrim");
}

export async function testWalkieAndChannel() {
  testVoiceCodec();
  await testWalkie();
  testPlayer();
  await testMicrophoneIsClosedWhenSetupFails();
  await testClip();
  testChannelFilterAndTrim();
}
