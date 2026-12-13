// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import { fetchTurnIceServers } from "../net/cloudflareRealtime.js";

/**
 * Unified WebRTC P2P Opus + PTT Voice Hub controller for PulseMesh Web / iPhone PWA.
 */
export function createVoiceHub({
  getCredentials,
  sendSignal,
  onStateChange,
  onRemoteAudioStream
}) {
  let pc = null;
  let localStream = null;
  let activePeerId = null;
  let isMuted = false;
  let callStartedAt = 0;
  let timerHandle = null;

  function emit(status, extra = {}) {
    onStateChange?.({
      status,
      peerId: activePeerId,
      isMuted,
      elapsedSec: callStartedAt ? Math.floor((Date.now() - callStartedAt) / 1000) : 0,
      ...extra
    });
  }

  async function ensurePeerConnection(peerId) {
    activePeerId = peerId;
    const creds = getCredentials?.() || {};
    const iceServers = await fetchTurnIceServers(creds);
    pc = new RTCPeerConnection({ iceServers });

    pc.onicecandidate = (ev) => {
      if (ev.candidate && activePeerId) {
        if (callRole) {
          sendSignal?.(activePeerId, "WEBRTC_SIGNAL", JSON.stringify({
            kind: "ice",
            sdpMid: ev.candidate.sdpMid,
            sdpMLineIndex: ev.candidate.sdpMLineIndex,
            candidate: ev.candidate.candidate
          }));
        } else {
          sendSignal?.(activePeerId, "RTC_ICE", JSON.stringify(ev.candidate));
        }
      }
    };

    pc.ontrack = (ev) => {
      if (ev.streams && ev.streams[0]) {
        onRemoteAudioStream?.(ev.streams[0]);
      }
    };

    pc.onconnectionstatechange = () => {
      if (!pc) return;
      if (pc.connectionState === "connected") {
        callStartedAt = Date.now();
        if (timerHandle) clearInterval(timerHandle);
        timerHandle = setInterval(() => emit("connected"), 1000);
        emit("connected");
      } else if (pc.connectionState === "failed" || pc.connectionState === "disconnected" || pc.connectionState === "closed") {
        endCall();
      }
    };

    if (navigator.mediaDevices && navigator.mediaDevices.getUserMedia) {
      localStream = await navigator.mediaDevices.getUserMedia({
        audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true }
      });
      localStream.getTracks().forEach((track) => pc.addTrack(track, localStream));
    }
    return pc;
  }

  // Call flow shared with the Android app (Full flavor): CALL_RING -> CALL_ACCEPT -> the web side sends a WebRTC
  // offer wrapped as WEBRTC_SIGNAL {kind, sdp | candidate} -> Android answers. Android never sends the offer.
  let callRole = "";      // "caller" | "callee" | ""
  let ringingPeerId = null;
  let offerSent = false;
  let pendingIce = [];

  async function startCall(peerId) {
    if (!peerId) return;
    endCall(false);
    activePeerId = peerId;
    callRole = "caller";
    offerSent = false;
    emit("calling", { peerId });
    sendSignal?.(peerId, "CALL_RING", "RING");
  }

  function acceptIncoming() {
    if (!ringingPeerId) return;
    const peerId = ringingPeerId;
    ringingPeerId = null;
    activePeerId = peerId;
    callRole = "callee";
    offerSent = false;
    emit("connecting", { peerId });
    sendSignal?.(peerId, "CALL_ACCEPT", "ACCEPT");
    setTimeout(() => sendSignal?.(peerId, "CALL_ACCEPT", "ACCEPT"), 400);
    sendOffer(peerId);
  }

  function declineIncoming() {
    if (!ringingPeerId) return;
    const peerId = ringingPeerId;
    ringingPeerId = null;
    sendSignal?.(peerId, "CALL_DECLINE", "DECLINE");
    emit("idle");
  }

  async function sendOffer(peerId) {
    if (offerSent) return;
    offerSent = true;
    try {
      const conn = await ensurePeerConnection(peerId);
      const offer = await conn.createOffer({ offerToReceiveAudio: true });
      await conn.setLocalDescription(offer);
      sendSignal?.(peerId, "WEBRTC_SIGNAL", JSON.stringify({ kind: "offer", callId: `web_${Date.now()}`, sdp: offer.sdp }));
      emit("connecting", { peerId });
    } catch (err) {
      emit("error", { error: err?.message || "WebRTC call requires HTTPS microphone access" });
    }
  }

  async function applyIce(c) {
    if (!pc || !pc.remoteDescription) { pendingIce.push(c); return; }
    try { await pc.addIceCandidate(new RTCIceCandidate(c)); } catch {}
  }

  async function handleIncomingSignal(peerId, type, payload) {
    if (type === "CALL_RING") {
      if (activePeerId || ringingPeerId) {
        sendSignal?.(peerId, "CALL_BUSY", "BUSY");
        return;
      }
      ringingPeerId = peerId;
      sendSignal?.(peerId, "CALL_RINGING", "RINGING");
      emit("ringing", { peerId });
    } else if (type === "CALL_ACCEPT") {
      if (callRole === "caller" && peerId === activePeerId) {
        sendSignal?.(peerId, "CALL_ACCEPT_ACK", "ACK");
        sendOffer(peerId);
      }
    } else if (type === "CALL_RINGING") {
      if (callRole === "caller") emit("calling", { peerId, remoteRinging: true });
    } else if (type === "CALL_DECLINE" || type === "CALL_BUSY") {
      endCall(false);
    } else if (type === "WEBRTC_SIGNAL") {
      let sig;
      try { sig = JSON.parse(payload); } catch { return; }
      if (sig.kind === "answer" && pc) {
        try {
          await pc.setRemoteDescription(new RTCSessionDescription({ type: "answer", sdp: sig.sdp }));
          const queued = pendingIce; pendingIce = [];
          for (const c of queued) await applyIce(c);
        } catch {}
      } else if (sig.kind === "ice") {
        await applyIce({ candidate: sig.candidate, sdpMid: sig.sdpMid, sdpMLineIndex: sig.sdpMLineIndex });
      }
    } else if (type === "RTC_OFFER") {
      // Web-to-web calls keep the original browser-native signalling.
      try {
        const offer = JSON.parse(payload);
        const conn = await ensurePeerConnection(peerId);
        await conn.setRemoteDescription(new RTCSessionDescription(offer));
        const answer = await conn.createAnswer();
        await conn.setLocalDescription(answer);
        sendSignal?.(peerId, "RTC_ANSWER", JSON.stringify(answer));
        emit("connecting", { peerId });
      } catch (err) {
        emit("error", { error: err?.message || "Failed to accept WebRTC offer" });
      }
    } else if (type === "RTC_ANSWER" && pc) {
      try { await pc.setRemoteDescription(new RTCSessionDescription(JSON.parse(payload))); } catch {}
    } else if (type === "RTC_ICE" && pc) {
      try { await pc.addIceCandidate(new RTCIceCandidate(JSON.parse(payload))); } catch {}
    } else if (type === "CALL_END") {
      if (peerId === activePeerId || peerId === ringingPeerId) endCall(false);
    }
  }

  function toggleMute() {
    isMuted = !isMuted;
    if (localStream) {
      localStream.getAudioTracks().forEach((t) => {
        t.enabled = !isMuted;
      });
    }
    emit(pc ? "connected" : "idle");
    return isMuted;
  }

  function endCall(notifyPeer = true) {
    const toNotify = activePeerId || ringingPeerId;
    if (notifyPeer && toNotify) {
      // Sent a few times: the other side may be on a slow link, and a lost hang-up leaves its call open.
      for (const delay of [0, 300, 700]) setTimeout(() => sendSignal?.(toNotify, "CALL_END", "ENDED"), delay);
    }
    callRole = "";
    ringingPeerId = null;
    offerSent = false;
    pendingIce = [];
    if (timerHandle) clearInterval(timerHandle);
    timerHandle = null;
    callStartedAt = 0;
    try { pc?.close(); } catch {}
    try { localStream?.getTracks().forEach((t) => t.stop()); } catch {}
    pc = null;
    localStream = null;
    activePeerId = null;
    isMuted = false;
    emit("idle");
  }

  return {
    startCall,
    handleIncomingSignal,
    acceptIncoming,
    declineIncoming,
    toggleMute,
    endCall
  };
}
