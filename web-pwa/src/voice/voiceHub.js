// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import { fetchTurnIceServers } from "../net/cloudflareRealtime.js";
import { verifyCallHeader } from "../crypto/doubleRatchet.js";
import { idHex, sameId } from "../crypto/peerKeyPolicy.js";
import { acceptText, idOfKey, newCallId, otherText, parseCallWords, ringText } from "./callWords.js";

/** A call signal older than this is not acted on; a clock may be ahead by up to ten minutes. */
const MAX_AGE_MS = 45_000;
const MAX_AHEAD_MS = 10 * 60_000;
const MAX_CANDIDATES = 64;
const MAX_FINISHED = 32;
const OLD_NOTE_EVERY_MS = 60_000;
const RING_REPEATS_MS = [0, 3000, 8000];
const ACCEPT_REPEATS_MS = [0, 400, 1400, 3400, 6400];
const END_REPEATS_MS = [0, 300, 700];

/**
 * Calls with one contact, the web side of PROTOCOL.md section 11. A call is WebRTC, set up by signals that count only
 * with the contact's signature and this call's ID. Toward a phone this app makes the offer; between two web apps the
 * one that called does. Nothing here ever sends sound another way.
 */
export function createVoiceHub({
  getCredentials,
  me,
  contact,
  isHotspotPage,
  marks,
  sendSignal,
  announceKey,
  askKey,
  onNotice,
  onStateChange,
  onRemoteAudioStream,
  timing = {}
}) {
  const { ringMs = 45_000, connectMs = 20_000, repeatScale = 1 } = timing;
  let call = null;
  let queue = Promise.resolve();
  const finished = [];
  const strangerCalls = [];
  const lastNote = new Map();
  const lastKeyReply = new Map();

  function emit(extra = {}) {
    onStateChange?.({
      status: call ? call.phase : "idle",
      peerId: call?.peerId || null,
      name: call ? contact(call.peerId).name : "",
      encrypted: call?.phase === "connected",
      isMuted: Boolean(call?.muted),
      elapsedSec: call?.startedAt ? Math.floor((Date.now() - call.startedAt) / 1000) : 0,
      ...extra
    });
  }

  const send = (peerId, type, payload) => Promise.resolve(sendSignal(peerId, type, payload)).catch(() => "none");

  /** Sends a signal of call [c] several times, while [c] is the call and [wanted] holds. */
  function repeat(c, delays, type, payload, wanted = () => true) {
    for (const delay of delays) {
      const run = () => { if (call === c && wanted()) send(c.peerId, type, payload); };
      if (delay === 0) run();
      else if (repeatScale) c.timers.push(setTimeout(run, delay * repeatScale));
    }
  }

  function newCall(fields) {
    return {
      peerKey: "", phase: "calling", role: "caller", offers: true, signedAt: 0, candidates: [], timers: [],
      pc: null, stream: null, offered: false, applied: false, acked: false, lastAck: 0, muted: false, startedAt: 0,
      ...fields
    };
  }

  /** Stops everything of the current call: timers, connection and microphone. Its ID is not taken again. */
  function drop() {
    const c = call;
    if (!c) return;
    call = null;
    finished.push(c.callId);
    if (finished.length > MAX_FINISHED) finished.shift();
    c.timers.forEach(clearTimeout);
    clearInterval(c.clock);
    try { c.pc?.close(); } catch {}
    try { c.stream?.getTracks().forEach((track) => track.stop()); } catch {}
  }

  /** Ends the current call, tells the other side if [word] is given, and says why if [notice] is. */
  function end({ type = "CALL_END", word = "END", notice = "" } = {}) {
    const c = call;
    if (!c) return;
    const { peerId, callId } = c;
    drop();
    if (word) {
      for (const delay of END_REPEATS_MS) {
        if (delay === 0) send(peerId, type, otherText(word, callId));
        else if (repeatScale) setTimeout(() => send(peerId, type, otherText(word, callId)), delay * repeatScale);
      }
    }
    if (notice) onNotice(peerId, notice);
    emit(notice ? { error: notice, peerId } : {});
  }

  const hasMicrophone = () => Boolean(globalThis.navigator?.mediaDevices?.getUserMedia);

  const after = (c, ms, fn) => c.timers.push(setTimeout(() => { if (call === c) fn(); }, ms));

  // ---- What the user does ----

  async function startCall(peerId) {
    if (!peerId) return;
    if (isHotspotPage()) return onNotice(peerId, "callHotspot");
    if (call) end();
    const info = contact(peerId);
    if (info.blocked) return onNotice(peerId, "callKeyChanged");
    if (!info.key) {
      askKey(peerId);
      return onNotice(peerId, "callNoPeerKey");
    }
    if (!hasMicrophone()) return onNotice(peerId, "callNoMic");
    const c = newCall({ callId: newCallId(), peerId, peerKey: info.key });
    call = c;
    emit();
    after(c, ringMs, () => end());
    const to = await idOfKey(info.key);
    if (call !== c) return;
    const ring = ringText(c.callId, to);
    repeat(c, RING_REPEATS_MS.slice(1), "CALL_RING", ring, () => c.phase === "calling");
    // With no way to them at all (no account, no hotspot), say so instead of ringing into nothing.
    send(peerId, "CALL_RING", ring).then((outcome) => {
      if (call === c && c.phase === "calling" && outcome === "none") end({ word: "", notice: "callNotConnected" });
    });
  }

  function acceptIncoming() {
    const c = call;
    if (!c || c.phase !== "ringing") return;
    accept(c);
  }

  async function accept(c) {
    if (!hasMicrophone()) return end({ type: "CALL_DECLINE", word: "DECLINE", notice: "callNoMic" });
    c.timers.forEach(clearTimeout);
    c.timers = [];
    c.phase = "connecting";
    emit();
    after(c, connectMs, () => end({ notice: "callNotConnected" }));
    const to = await idOfKey(c.peerKey);
    if (call !== c) return;
    repeat(c, ACCEPT_REPEATS_MS, "CALL_ACCEPT", acceptText(c.callId, to), () => !c.acked && c.phase === "connecting");
    if (c.offers) makeOffer(c);
  }

  function declineIncoming() {
    if (call?.phase === "ringing") end({ type: "CALL_DECLINE", word: "DECLINE" });
  }

  function toggleMute() {
    if (!call) return false;
    call.muted = !call.muted;
    call.stream?.getAudioTracks().forEach((track) => { track.enabled = !call.muted; });
    emit();
    return call.muted;
  }

  function endCall(notifyPeer = true) {
    if (!notifyPeer) {
      drop();
      return emit();
    }
    if (call?.phase === "ringing") declineIncoming();
    else end();
  }

  // ---- WebRTC ----

  /** The connection of call [c] with the microphone on it, or null if the call is over by then. */
  async function connection(c) {
    const iceServers = await fetchTurnIceServers(getCredentials?.() || {});
    if (call !== c) return null;
    const pc = new RTCPeerConnection({ iceServers });
    c.pc = pc;
    pc.onicecandidate = (ev) => {
      if (call !== c || !ev.candidate) return;
      send(c.peerId, "WEBRTC_SIGNAL", JSON.stringify({
        kind: "ice",
        callId: c.callId,
        sdpMid: ev.candidate.sdpMid,
        sdpMLineIndex: ev.candidate.sdpMLineIndex,
        candidate: ev.candidate.candidate
      }));
    };
    pc.ontrack = (ev) => {
      if (call === c && ev.streams?.[0]) onRemoteAudioStream?.(ev.streams[0]);
    };
    pc.onconnectionstatechange = () => {
      if (call !== c) return;
      if (pc.connectionState === "connected" && c.phase !== "connected") {
        c.phase = "connected";
        c.startedAt = Date.now();
        c.timers.forEach(clearTimeout);
        c.timers = [];
        c.clock = setInterval(() => emit(), 1000);
        emit();
      } else if (pc.connectionState === "failed") {
        end({ notice: "callNotConnected" });
      } else if (pc.connectionState === "closed") {
        end();
      }
    };
    let stream;
    try {
      stream = await navigator.mediaDevices.getUserMedia({
        audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true }
      });
    } catch {
      // Without a microphone there is no call, rather than one that looks as if it worked.
      if (call === c) end({ notice: "callNoMic" });
      return null;
    }
    if (call !== c) {
      stream.getTracks().forEach((track) => track.stop());
      return null;
    }
    c.stream = stream;
    stream.getTracks().forEach((track) => pc.addTrack(track, stream));
    return pc;
  }

  async function makeOffer(c) {
    if (c.offered) return;
    c.offered = true;
    try {
      const pc = await connection(c);
      if (!pc) return;
      const offer = await pc.createOffer({ offerToReceiveAudio: true });
      await pc.setLocalDescription(offer);
      if (call === c) send(c.peerId, "WEBRTC_SIGNAL", JSON.stringify({ kind: "offer", callId: c.callId, sdp: offer.sdp }));
    } catch {
      if (call === c) end({ notice: "callNotConnected" });
    }
  }

  async function answerOffer(c, sdp) {
    c.offered = true;
    try {
      const pc = await connection(c);
      if (!pc) return;
      await pc.setRemoteDescription(new RTCSessionDescription({ type: "offer", sdp }));
      const answer = await pc.createAnswer();
      await pc.setLocalDescription(answer);
      if (call !== c) return;
      send(c.peerId, "WEBRTC_SIGNAL", JSON.stringify({ kind: "answer", callId: c.callId, sdp: answer.sdp }));
      c.applied = true;
      await releaseCandidates(c);
    } catch {
      if (call === c) end({ notice: "callNotConnected" });
    }
  }

  async function addCandidate(c, candidate) {
    try { await c.pc.addIceCandidate(new RTCIceCandidate(candidate)); } catch {}
  }

  async function releaseCandidates(c) {
    for (const candidate of c.candidates.splice(0)) await addCandidate(c, candidate);
  }

  // ---- What arrives ----

  async function isSignedBy(key, pkt) {
    const age = Date.now() - Number(pkt.timestamp ?? pkt.ts ?? 0);
    return Boolean(key) && age <= MAX_AGE_MS && age >= -MAX_AHEAD_MS && (await verifyCallHeader(key, pkt));
  }

  /** True at most once in [everyMs] for [name]. */
  function mayAgain(map, name, everyMs) {
    const now = Date.now();
    if (now - (map.get(name) || 0) < everyMs) return false;
    map.set(name, now);
    return true;
  }

  /** The ring is for another key than mine, or their key waits for the user: no ringing, and both are told. */
  function declineForKey(peerId, callId) {
    if (!mayAgain(lastKeyReply, idHex(peerId), 5000)) return;
    send(peerId, "CALL_DECLINE", otherText("DECLINE", callId, "KEY"));
    announceKey(peerId);
  }

  async function onRing(peerId, words, pkt, knownBefore) {
    if (words.form === "OPEN" || words.word !== "RING") return;
    const isCallPeer = call && sameId(call.peerId, peerId);
    const info = contact(peerId);
    // As on a phone, whoever's key is held rings. Never a stranger, whose key came with this very ring, also not
    // when the same ring comes again.
    if (!isCallPeer && (!knownBefore || (words.callId && strangerCalls.includes(words.callId)))) {
      if (words.callId) strangerCalls.push(words.callId);
      if (strangerCalls.length > MAX_FINISHED) strangerCalls.shift();
      return;
    }
    if (!(await isSignedBy(info.key, pkt))) return;
    if (words.form === "OLD") {
      if (marks.has(info.key)) return;
      send(peerId, "CALL_DECLINE", "DECLINE");
      if (mayAgain(lastNote, idHex(peerId), OLD_NOTE_EVERY_MS)) onNotice(peerId, "callOldPhone");
      return;
    }
    marks.add(info.key);
    const myId = await idOfKey(me().pubKeyB64);
    if (words.to !== myId) return declineForKey(peerId, words.callId);
    const theirId = await idOfKey(info.key);
    const c = call;
    const samePerson = c && sameId(c.peerId, peerId) && c.peerKey === info.key;
    if (samePerson && words.callId === c.callId) {
      // Still ringing because the first answer was lost
      if (c.role === "callee" && c.phase !== "ringing") send(peerId, "CALL_ACCEPT", acceptText(c.callId, theirId));
      return;
    }
    if (c && !samePerson) return void send(peerId, "CALL_BUSY", otherText("BUSY", words.callId));
    if (finished.includes(words.callId)) return;
    if (info.blocked) {
      onNotice(peerId, "callKeyChanged");
      return declineForKey(peerId, words.callId);
    }
    const signedAt = Number(pkt.timestamp ?? pkt.ts);
    const next = newCall({
      callId: words.callId, peerId, peerKey: info.key, role: "callee", phase: "ringing", signedAt,
      // A phone rings with PMC1 and takes no offer but ours; a web app that rings makes the offer itself.
      offers: words.form === "PMC1"
    });
    let takeAtOnce = false;
    if (c) {
      if (c.role === "caller" && c.phase === "calling") {
        // Both call at once. The smaller ID stays the caller.
        if (myId < theirId) return;
        takeAtOnce = true;
      } else {
        // Their app started again. An older ring is a copy that somebody kept.
        if (signedAt <= c.signedAt) return;
        takeAtOnce = c.phase !== "ringing";
      }
      drop();
    }
    call = next;
    if (takeAtOnce) return void accept(next);
    emit();
    after(next, ringMs, () => end({ word: "" }));
    send(peerId, "CALL_RINGING", otherText("RINGING", next.callId));
  }

  /** What a signal other than a ring says about the running call, or null. */
  async function wordsForCall(peerId, pkt) {
    const c = call;
    if (!c || !sameId(c.peerId, peerId)) return null;
    const words = parseCallWords(pkt.payload);
    if (!words || words.form === "OPEN") return null;
    // A bare word is an old app, which knows no call ID: it counts only while we ring one.
    const counts = words.form === "OLD" ? c.role === "caller" && c.phase === "calling" : words.callId === c.callId;
    if (!counts || !(await isSignedBy(c.peerKey, pkt)) || call !== c) return null;
    if (words.form !== "OLD") marks.add(c.peerKey);
    else if (marks.has(c.peerKey)) return null;
    c.signedAt = Math.max(c.signedAt, Number(pkt.timestamp ?? pkt.ts));
    return words;
  }

  async function onAccept(peerId, pkt) {
    const words = await wordsForCall(peerId, pkt);
    const c = call;
    if (!words || c.role !== "caller") return;
    if (words.form === "OLD") return end({ notice: "callOldPhone" });
    if (words.to !== (await idOfKey(me().pubKeyB64)) || call !== c) return;
    const first = c.phase === "calling";
    if (first && contact(peerId).blocked) return end({ notice: "callKeyChanged" });
    // The answer again: they have not seen the ACK.
    if (!first && Date.now() - c.lastAck < 380) return;
    c.lastAck = Date.now();
    send(peerId, "CALL_ACCEPT_ACK", otherText("ACK", c.callId));
    if (!first) return;
    c.timers.forEach(clearTimeout);
    c.timers = [];
    c.phase = "connecting";
    emit();
    after(c, connectMs, () => end({ notice: "callNotConnected" }));
    makeOffer(c);
  }

  async function onWebRtc(peerId, pkt) {
    const c = call;
    if (!c || !sameId(c.peerId, peerId)) return;
    let signal;
    try { signal = JSON.parse(pkt.payload); } catch { return; }
    if (signal?.callId !== c.callId || !(await isSignedBy(c.peerKey, pkt)) || call !== c) return;
    marks.add(c.peerKey);
    if (signal.kind === "offer") {
      if (!c.offers && c.phase === "connecting" && !c.offered) answerOffer(c, signal.sdp);
    } else if (signal.kind === "answer") {
      if (!c.offers || !c.pc || c.applied) return;
      c.applied = true;
      try {
        await c.pc.setRemoteDescription(new RTCSessionDescription({ type: "answer", sdp: signal.sdp }));
      } catch {
        return;
      }
      await releaseCandidates(c);
    } else if (signal.kind === "ice") {
      const candidate = { candidate: signal.candidate, sdpMid: signal.sdpMid, sdpMLineIndex: signal.sdpMLineIndex };
      if (c.pc?.remoteDescription) await addCandidate(c, candidate);
      else if (c.candidates.length < MAX_CANDIDATES) c.candidates.push(candidate);
    }
  }

  async function onSignal(peerId, pkt, knownBefore) {
    if (isHotspotPage()) return;
    const type = pkt.type;
    if (type === "WEBRTC_SIGNAL") return onWebRtc(peerId, pkt);
    if (type === "CALL_ACCEPT") return onAccept(peerId, pkt);
    if (type === "CALL_RING") {
      const words = parseCallWords(pkt.payload);
      return words ? onRing(peerId, words, pkt, knownBefore) : undefined;
    }
    const words = await wordsForCall(peerId, pkt);
    if (!words) return;
    const c = call;
    if (type === "CALL_ACCEPT_ACK") {
      c.acked = true;
    } else if (type === "CALL_RINGING") {
      if (c.role === "caller" && c.phase === "calling") emit({ remoteRinging: true });
    } else if (type === "CALL_DECLINE" && words.reason === "KEY") {
      announceKey(peerId);
      end({ word: "", notice: contact(peerId).blocked ? "callKeyChanged" : "callNoPeerKey" });
    } else if (type === "CALL_DECLINE" || type === "CALL_BUSY" || type === "CALL_END") {
      end({ word: "" });
    }
  }

  /**
   * [pkt] is the packet as it was signed, [knownBefore] whether its sender's key was held before it arrived. Signals
   * are taken one after the other, so that they cannot overtake.
   */
  function handleSignal(peerId, pkt, knownBefore = false) {
    queue = queue.then(() => onSignal(peerId, pkt, knownBefore)).catch((err) => console.warn("call signal", err?.message));
    return queue;
  }

  return { startCall, handleSignal, acceptIncoming, declineIncoming, toggleMute, endCall };
}
