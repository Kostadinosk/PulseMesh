// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * The open walkie-talkie: 8 kHz sound to everyone, not encrypted beyond the channel, in the forms the Android app
 * plays and sends.
 */
const RATE = 8000;
/** 160 ms, as a phone's walkie-talkie sends it. */
const FRAME = 1280;
const BIAS = 0x84;
const VOICE_TYPES = new Set(["VOICE", "VOICE_STREAM", "VOICE_PTT"]);
const STEPS = [
  7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107,
  118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963,
  1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894,
  6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794,
  32767
];
const INDEX = [-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8];

/** Whether a packet is open sound for this page now: only to everyone, and never into a call. */
export function takesVoice(pkt, isInCall) {
  return !isInCall && VOICE_TYPES.has(pkt.type) && /^(ALL|BROADCAST)$/i.test(String(pkt.dstNodeId || pkt.dstId || "ALL"));
}

export function downsample(samples, rate) {
  if (rate === RATE) return samples;
  const out = new Float32Array(Math.floor((samples.length * RATE) / rate));
  for (let i = 0; i < out.length; i++) {
    const from = Math.floor((i * rate) / RATE);
    const to = Math.max(from + 1, Math.floor(((i + 1) * rate) / RATE));
    let sum = 0;
    for (let j = from; j < to; j++) sum += samples[j];
    out[i] = sum / (to - from);
  }
  return out;
}

function muLawByte(value) {
  let s = Math.round(Math.max(-1, Math.min(1, value)) * 32767);
  const sign = s < 0 ? 0x80 : 0;
  s = Math.min(Math.abs(s), 32635) + BIAS;
  let exponent = 7;
  while (exponent > 0 && !(s & (0x80 << exponent))) exponent--;
  return ~(sign | (exponent << 4) | ((s >> (exponent + 3)) & 0x0f)) & 0xff;
}

function muLawValue(byte) {
  const b = ~byte & 0xff;
  const s = ((((b & 0x0f) << 3) + BIAS) << ((b >> 4) & 7)) - BIAS;
  return (b & 0x80 ? -s : s) / 32768;
}

export function encodeVoice(samples) {
  let bytes = "";
  for (const v of samples) bytes += String.fromCharCode(muLawByte(v));
  return `ULAW8K:${btoa(bytes)}`;
}

function decodeAdpcm(bytes) {
  if (bytes.length <= 4) return new Float32Array(0);
  let predictor = ((bytes[1] << 8) | bytes[0]) << 16 >> 16;
  let index = Math.min(bytes[2], STEPS.length - 1);
  const out = new Float32Array((bytes.length - 4) * 2 - (bytes[3] & 1));
  for (let i = 0; i < out.length; i++) {
    const code = (bytes[4 + (i >> 1)] >> (i & 1 ? 4 : 0)) & 0x0f;
    const step = STEPS[index];
    let delta = step >> 3;
    if (code & 4) delta += step;
    if (code & 2) delta += step >> 1;
    if (code & 1) delta += step >> 2;
    predictor = Math.max(-32768, Math.min(32767, code & 8 ? predictor - delta : predictor + delta));
    index = Math.max(0, Math.min(STEPS.length - 1, index + INDEX[code]));
    out[i] = predictor / 32768;
  }
  return out;
}

/** Samples at 8 kHz of a phone's or another web app's voice payload, or none. */
export function decodeVoice(payload) {
  const text = String(payload || "").trim();
  const mark = /^(ADPCM8K|ULAW8K|ULAW):/.exec(text)?.[1] || "";
  let bytes;
  try {
    bytes = Uint8Array.from(atob(mark ? text.slice(mark.length + 1) : text), (c) => c.charCodeAt(0));
  } catch {
    return new Float32Array(0);
  }
  if (mark === "ADPCM8K") return decodeAdpcm(bytes);
  const values = Float32Array.from(bytes, muLawValue);
  if (mark === "ULAW8K" || bytes.length === FRAME || bytes.length === 800) return values;
  // A phone's 4 kHz form.
  const up = new Float32Array(values.length * 2);
  for (let i = 0; i < up.length; i++) up[i] = (values[i >> 1] + values[Math.min(values.length - 1, (i + 1) >> 1)]) / 2;
  return up;
}

const SAME_VOICE_MS = 15_000;
const MAX_HEARD = 500;
const MAX_WAIT_S = 3;
const MAX_SOURCES = 100;

/** Records the microphone into `onSamples(samples, rate)` until the returned function is called. */
export async function recordMicrophone(onSamples) {
  const stream = await navigator.mediaDevices.getUserMedia({
    audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true }
  });
  const closeMicrophone = () => stream.getTracks().forEach((track) => track.stop());
  let context;
  let source;
  let node;
  try {
    const Context = window.AudioContext || window.webkitAudioContext;
    context = new Context();
    await context.resume();
    source = context.createMediaStreamSource(stream);
    try {
      const worklet = "registerProcessor('pm-tap', class extends AudioWorkletProcessor {"
        + " process(inputs) { if (inputs[0][0]) this.port.postMessage(inputs[0][0].slice()); return true; } });";
      const url = URL.createObjectURL(new Blob([worklet], { type: "text/javascript" }));
      await context.audioWorklet.addModule(url).finally(() => URL.revokeObjectURL(url));
      node = new AudioWorkletNode(context, "pm-tap");
      node.port.onmessage = (ev) => onSamples(ev.data, context.sampleRate);
    } catch {
      node = context.createScriptProcessor(4096, 1, 1);
      node.onaudioprocess = (ev) => onSamples(ev.inputBuffer.getChannelData(0).slice(), context.sampleRate);
    }
    source.connect(node);
    node.connect(context.destination);
  } catch (err) {
    closeMicrophone();
    context?.close();
    throw err;
  }
  return () => {
    source.disconnect();
    node.disconnect();
    closeMicrophone();
    context.close();
  };
}

/** Plays frames one after the other, per sender. */
export function createVoicePlayer({
  newContext = () => {
    const Context = window.AudioContext || window.webkitAudioContext;
    return Context ? new Context() : null;
  },
  now = () => Date.now()
} = {}) {
  let context = null;
  const next = new Map();
  const scheduled = new Set();
  const heard = new Map();
  const open = () => {
    context ||= newContext();
    if (context?.state === "suspended") context.resume();
    return context;
  };

  /**
   * The same frame can come both over the hotspot and over the relay, and the hotspot gives no packet ID. It is
   * played as often as the way that brought it most often.
   */
  function isCopy(from, payload, via) {
    const key = `${from}|${payload}`;
    let entry = heard.get(key);
    if (!entry || now() - entry.at > SAME_VOICE_MS) entry = { played: 0, ways: {} };
    entry.at = now();
    entry.ways[via] = (entry.ways[via] || 0) + 1;
    heard.delete(key);
    heard.set(key, entry);
    if (heard.size > MAX_HEARD) heard.delete(heard.keys().next().value);
    if (entry.ways[via] <= entry.played) return true;
    entry.played = entry.ways[via];
    return false;
  }

  return {
    /** Browsers let a page make sound only after a touch: call this on one. */
    unlock: open,
    play(from, payload, via) {
      const sender = String(from).toUpperCase();
      const samples = decodeVoice(payload);
      if (!samples.length || isCopy(sender, payload, via) || !open()) return;
      const at = Math.max(context.currentTime + 0.05, next.get(sender) || 0);
      // A flood must not become minutes of sound.
      if (at - context.currentTime > MAX_WAIT_S || scheduled.size >= MAX_SOURCES) return;
      const buffer = context.createBuffer(1, samples.length, RATE);
      buffer.getChannelData(0).set(samples);
      const source = context.createBufferSource();
      source.buffer = buffer;
      source.connect(context.destination);
      source.onended = () => scheduled.delete(source);
      scheduled.add(source);
      source.start(at);
      next.set(sender, at + buffer.duration);
    },
    /** Silences what is playing and what waits: a private call has started. */
    stop() {
      for (const source of scheduled) source.stop();
      scheduled.clear();
      next.clear();
    }
  };
}

/** Push to talk: `press` and `release`, or `say` for a sound clip. */
export function createWalkie({ nodeId, send, isInCall, onNotice, onTalking, onClip = () => {}, record = recordMicrophone }) {
  let talk = null;
  let clip = null;
  let seq = 0;

  function sendFrame(samples) {
    seq = (seq + 1) & 0xffff;
    const id = String(nodeId()).replace(/[^A-Za-z0-9]/g, "").replace(/^0x/i, "");
    Promise.resolve(send({
      packetId: `vs_${id}_${seq}_${Date.now() & 0xffff}`,
      type: "VOICE",
      dstNodeId: "ALL",
      payload: encodeVoice(samples)
    })).then((sent) => { if (!sent) onNotice("walkieNoRoute"); });
  }

  /** Cuts what comes in into frames. `flush` sends what is left. */
  function framer() {
    let held = [];
    return {
      add(samples, rate) {
        held.push(...downsample(samples, rate));
        while (held.length >= FRAME) sendFrame(held.splice(0, FRAME));
      },
      flush() {
        if (held.length) sendFrame(held.splice(0));
      }
    };
  }

  function release() {
    const current = talk;
    if (!current) return;
    talk = null;
    current.stop?.();
    current.frames.flush();
    onTalking(false);
  }

  async function press() {
    if (talk) return;
    if (isInCall()) return onNotice("walkieEndCall");
    const current = { frames: framer(), stop: null };
    talk = current;
    onTalking(true);
    try {
      const stop = await record((samples, rate) => { if (talk === current) current.frames.add(samples, rate); });
      // Let go while the microphone was opening.
      if (talk !== current) stop();
      else current.stop = stop;
    } catch {
      if (talk !== current) return;
      release();
      onNotice("callNoMic");
    }
  }

  /** A recorded clip, for a page that may not use the microphone. */
  async function say(samples, rate) {
    if (isInCall()) return onNotice("walkieEndCall");
    if (clip) return;
    const current = { stopped: false };
    clip = current;
    onClip(true);
    const frames = framer();
    const step = Math.round(rate * (FRAME / RATE));
    const goesOn = () => !current.stopped && !isInCall();
    for (let at = 0; at < samples.length && goesOn(); at += step) {
      frames.add(samples.subarray(at, at + step), rate);
      await new Promise((done) => setTimeout(done, (FRAME / RATE) * 1000));
    }
    if (goesOn()) frames.flush();
    clip = null;
    onClip(false);
  }

  function stopClip() {
    if (clip) clip.stopped = true;
  }

  return { press, release, say, stopClip };
}
