// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import { getLanguage, setLanguage, t } from "./i18n.js";
import {
  DR_PREFIX_V3,
  DR_PREFIX,
  DM_PREFIX_ECDH,
  buildKeyAnnouncePayload,
  decryptChannelPayload,
  decryptDmEcdh,
  doubleRatchetDecrypt,
  doubleRatchetDecryptV3,
  doubleRatchetEncrypt,
  ecdhSharedBits,
  encryptChannelPayload,
  generateIdentityKeyPair,
  generatePairLinkSecretBase64,
  generateSignedPreKey,
  initDoubleRatchetInitiator,
  initDoubleRatchetResponder,
  initDoubleRatchetV3Initiator,
  parseKeyAnnouncePayload,
  tryHealResponderAndDecrypt,
  verifySignedPreKey,
  effectiveChannelSecret,
  deriveHashedNtfyTopic,
  encryptInboxEnvelope,
  decryptInboxEnvelope,
  PRIVATE_SIGNAL_TYPES,
  SEALED_SIGNAL_TYPE,
  sealSignalForChannelRoom,
  openSealedSignal,
  signCallHeader,
  verifyCallHeader,
  normalizeInboxUsername
} from "./crypto/doubleRatchet.js";
import {
  DEFAULT_CLOUDFLARE_RELAY,
  claimUsernameAccount,
  createCloudflareRealtimeClient,
  lookupPublicUser,
  normalizeUsername,
  recoverUsernameAccount,
  updateAccountVaultPassphrase
} from "./net/cloudflareRealtime.js";
import {
  disableWebPush,
  enableWebPush,
  isIosDevice,
  isStandalonePwa
} from "./net/webPush.js";
import { createVoiceHub } from "./voice/voiceHub.js";
import { createTacticalMapController, exportWaypointsToGpx } from "./map/tacticalMap.js";
import { safetyNumberFor } from "./crypto/safetyNumber.js";
import { exportEncryptedBackup, importEncryptedBackup } from "./crypto/encryptedBackup.js";
import { statusFromOutcome, selectDueOutbox } from "./net/outbox.js";
import { createCameraQrScanner, parsePulseMeshQrUri } from "./qr/qrScanner.js";
import { buildSafeCheckInText, createWebEmergencySiren } from "./emergency/sosKit.js";

const STORAGE_KEY = "pulsemesh_web_v155_state";

function loadConfig() {
  try {
    return JSON.parse(localStorage.getItem(STORAGE_KEY) || "{}");
  } catch {
    return {};
  }
}

function saveConfig(patch) {
  const next = Object.assign(loadConfig(), patch);
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(next));
  } catch {}
  return next;
}

function randomNodeId() {
  const n = Math.floor(0x1000 + Math.random() * 0xefff);
  return "0x" + n.toString(16).toUpperCase().padStart(4, "0");
}

function normId(id) {
  return String(id || "").trim().toUpperCase().replace(/^0X/, "");
}

function setupDialogFallbacks() {
  if (!("closedBy" in HTMLDialogElement.prototype)) {
    const outside = (e, dialog) => {
      const r = dialog.getBoundingClientRect();
      return e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom;
    };
    for (const dialog of document.querySelectorAll('dialog[closedby="any"]')) {
      let pressedOutside = false;
      dialog.addEventListener("pointerdown", (e) => {
        pressedOutside = outside(e, dialog);
      });
      dialog.addEventListener("pointerup", (e) => {
        if (pressedOutside && outside(e, dialog)) dialog.close();
      });
    }
  }
  for (const dialog of document.querySelectorAll("dialog")) {
    dialog.addEventListener("close", () => {
      dialog.returnValue = "";
    });
  }
}

async function boot() {
  setupDialogFallbacks();

  const logoImg = document.getElementById("brandLogoImg");
  logoImg?.addEventListener("error", () => {
    if (!logoImg.dataset.fallbackApplied) {
      logoImg.dataset.fallbackApplied = "1";
      logoImg.src = "/api/icon.png";
    }
  });

  const saved = loadConfig();
  // Chats survive a reload: the last messages (and the unsent ones, with their already encrypted packet) are kept.
  const MSG_STORE_KEY = "pm_msgs_v1";
  function loadStoredMessages() {
    try {
      const raw = JSON.parse(localStorage.getItem(MSG_STORE_KEY) || "[]");
      return Array.isArray(raw) ? raw.filter((m) => m && m.packetId && m.threadId).slice(-400) : [];
    } catch {
      return [];
    }
  }
  const state = {
    nodeId: saved.nodeId || randomNodeId(),
    callsign: saved.callsign || (isIosDevice() ? "iPhone-Node" : "Web-Node"),
    passphrase: saved.passphrase && saved.passphrase.toLowerCase() !== "pulsemesh-tactical" ? saved.passphrase : "",
    claimedUsername: saved.claimedUsername || "",
    authToken: saved.authToken || "",
    privKeyB64: saved.privKeyB64 || "",
    pubKeyB64: saved.pubKeyB64 || "",
    fingerprint: saved.fingerprint || "",
    signedPreKey: saved.signedPreKey || null,
    signedPreKeyHistory: Array.isArray(saved.signedPreKeyHistory) ? saved.signedPreKeyHistory : [],
    theme: saved.theme || "dark",
    lang: saved.lang || "en",
    isLocalHost: false,
    activeThreadId: "channel_primary",
    peers: new Map(),
    messages: loadStoredMessages(),
    waypoints: [],
    breadcrumbs: [],
    ratchetSessions: new Map(),
    userLat: null,
    userLon: null
  };

  if (globalThis.crypto?.subtle && (!state.privKeyB64 || !state.pubKeyB64)) {
    const kp = await generateIdentityKeyPair();
    state.privKeyB64 = kp.privKeyB64;
    state.pubKeyB64 = kp.pubKeyB64;
    state.fingerprint = kp.fingerprint;
    saveConfig({
      nodeId: state.nodeId,
      privKeyB64: state.privKeyB64,
      pubKeyB64: state.pubKeyB64,
      fingerprint: state.fingerprint
    });
  }

  const SPK_ROTATION_MS = 7 * 24 * 60 * 60 * 1000;
  async function ensureActiveSignedPreKey(forceRotate = false) {
    if (!globalThis.crypto?.subtle || !state.privKeyB64 || !state.pubKeyB64) return null;
    if (!forceRotate && state.signedPreKey?.spkId && state.signedPreKey?.publicKeyBase64 && state.signedPreKey?.signatureBase64) {
      const age = Date.now() - Number(state.signedPreKey.createdAtMs || 0);
      const ok = await verifySignedPreKey(
        state.pubKeyB64,
        state.signedPreKey.spkId,
        state.signedPreKey.publicKeyBase64,
        state.signedPreKey.signatureBase64
      );
      if (ok && age < SPK_ROTATION_MS) return state.signedPreKey;
    }
    if (state.signedPreKey?.spkId) {
      state.signedPreKeyHistory = [state.signedPreKey, ...state.signedPreKeyHistory.filter((h) => h.spkId !== state.signedPreKey.spkId)].slice(0, 3);
    }
    state.signedPreKey = await generateSignedPreKey(state.privKeyB64);
    saveConfig({ signedPreKey: state.signedPreKey, signedPreKeyHistory: state.signedPreKeyHistory });
    return state.signedPreKey;
  }

  function resolveLocalSpkById(spkId) {
    const clean = String(spkId || "").trim();
    if (!clean) return null;
    if (state.signedPreKey?.spkId === clean) return state.signedPreKey;
    return state.signedPreKeyHistory.find((h) => h.spkId === clean) || null;
  }

  await ensureActiveSignedPreKey(false);

  // Theme handled by <meta name="color-scheme"> + data-preset
  setLanguage(state.lang);

  // Sync settings inputs
  const setCallsignInput = document.getElementById("setCallsignInput");
  const setPassphraseInput = document.getElementById("setPassphraseInput");
  const setThemeSelect = document.getElementById("setThemeSelect");
  const setLangSelect = document.getElementById("setLangSelect");
  const transportPill = document.getElementById("transportStatusPill");
  const topIdentity = document.getElementById("topNodeIdentity");
  const mapStatusPill = document.getElementById("mapStatusPill");

  function refreshHeaderIdentity() {
    setCallsignInput.value = state.callsign;
    setPassphraseInput.value = state.passphrase;
    setThemeSelect.value = state.theme;
    setLangSelect.value = state.lang;
    const handle = state.claimedUsername ? `@${state.claimedUsername}` : state.callsign;
    topIdentity.textContent = `${handle} (${state.nodeId}) • ${state.fingerprint || "E2EE"}`;
  }
  refreshHeaderIdentity();

  // Register Service Worker for offline PWA + iOS 16.4+ Web Push
  if ("serviceWorker" in navigator && location.protocol === "https:") {
    navigator.serviceWorker.register("./sw.js").catch(() => {});
  }

  // 4-Tab Navigation
  const navButtons = document.querySelectorAll(".nav-btn");
  const tabPanes = document.querySelectorAll(".tab-pane");
  let mapCtrl = null;

  function selectTab(tabName) {
    navButtons.forEach((btn) => btn.classList.toggle("active", btn.dataset.tab === tabName));
    tabPanes.forEach((pane) => pane.classList.toggle("active", pane.id === `pane-${tabName}`));
    if (tabName === "map") {
      setTimeout(() => mapCtrl?.resize(), 20);
    }
  }
  navButtons.forEach((btn) => btn.addEventListener("click", () => selectTab(btn.dataset.tab)));

  // Tactical Map 2.0
  const mapCanvas = document.getElementById("tacticalMapCanvas");
  mapCtrl = createTacticalMapController({
    canvas: mapCanvas,
    getState: () => ({
      isLocalHost: state.isLocalHost,
      waypoints: state.waypoints,
      breadcrumbs: state.breadcrumbs,
      peers: [
        ...(state.userLat != null ? [{ nodeId: state.nodeId, callsign: state.callsign, lat: state.userLat, lon: state.userLon, isSelf: true }] : []),
        ...Array.from(state.peers.values())
      ]
    }),
    onDropWaypoint: (coords) => {
      const wp = {
        id: `wp_${Date.now()}`,
        title: `PIN ${state.waypoints.length + 1}`,
        type: "RALLY",
        lat: coords.lat,
        lon: coords.lon
      };
      state.waypoints.push(wp);
      mapStatusPill.textContent = `Dropped ${wp.title} @ ${coords.lat.toFixed(4)}, ${coords.lon.toFixed(4)}`;
      mapCtrl.render();
      sendLocalHostPacket({
        type: "WAYPOINT",
        dstNodeId: "ALL",
        payload: JSON.stringify(wp),
        lat: coords.lat,
        lng: coords.lon
      });
    },
    onRulerUpdate: (txt) => {
      mapStatusPill.textContent = txt || t("mapDropHint");
    }
  });
  window.addEventListener("resize", () => mapCtrl.resize());
  mapCtrl.resize();

  document.getElementById("mapLayerDarkBtn").addEventListener("click", () => mapCtrl.setLayer("dark"));
  document.getElementById("mapLayerTopoBtn").addEventListener("click", () => mapCtrl.setLayer("topo"));
  document.getElementById("mapLayerRadarBtn").addEventListener("click", () => mapCtrl.setLayer("radar"));
  document.getElementById("mapRulerBtn").addEventListener("click", () => mapCtrl.toggleRuler());
  document.getElementById("mapZoomInBtn").addEventListener("click", () => mapCtrl.zoomIn());
  document.getElementById("mapZoomOutBtn").addEventListener("click", () => mapCtrl.zoomOut());
  document.getElementById("mapExportGpxBtn").addEventListener("click", () => {
    const gpx = exportWaypointsToGpx(state.waypoints, state.breadcrumbs);
    const blob = new Blob([gpx], { type: "application/gpx+xml" });
    const a = document.createElement("a");
    a.href = URL.createObjectURL(blob);
    a.download = "pulsemesh_tactical.gpx";
    a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 1500);
    mapStatusPill.textContent = `Exported GPX (${state.waypoints.length} pins)`;
  });

  if (navigator.geolocation) {
    navigator.geolocation.watchPosition(
      (pos) => {
        state.userLat = pos.coords.latitude;
        state.userLon = pos.coords.longitude;
        state.breadcrumbs.push({ lat: state.userLat, lon: state.userLon });
        if (state.breadcrumbs.length > 250) state.breadcrumbs.shift();
        mapCtrl.setCenter(state.userLat, state.userLon);
      },
      () => {},
      { enableHighAccuracy: false, maximumAge: 15000 }
    );
  }

  // Rendering Threads, Peers & Messages (Strictly safe DOM textContent, zero innerHTML XSS)
  const threadListEl = document.getElementById("threadListContainer");
  const peerListEl = document.getElementById("peerListContainer");
  const messageLogEl = document.getElementById("messageLogContainer");
  const activeThreadTitleEl = document.getElementById("activeThreadTitle");
  const voicePeerSelect = document.getElementById("voicePeerSelect");

  // Destructive Confirmation Modal (<dialog id="confirmActionDialog">, per modern-web-guidance dialog guide)
  const confirmDialog = document.getElementById("confirmActionDialog");
  const confirmTitleEl = document.getElementById("confirmActionTitle");
  const confirmBodyEl = document.getElementById("confirmActionBody");
  const confirmLocalBtn = document.getElementById("confirmLocalBtn");
  const confirmUnsendBtn = document.getElementById("confirmUnsendBtn");
  let pendingConfirmHandler = null;

  confirmDialog?.addEventListener("close", () => {
    const choice = confirmDialog.returnValue;
    confirmDialog.returnValue = "";
    const fn = pendingConfirmHandler;
    pendingConfirmHandler = null;
    if (fn && choice && choice !== "cancel") {
      fn(choice);
    }
  });

  function openConfirmModal({ title, body, localLabel, showUnsend = false, onConfirm }) {
    if (!confirmDialog) return;
    if (confirmTitleEl) confirmTitleEl.textContent = title;
    if (confirmBodyEl) confirmBodyEl.textContent = body;
    if (confirmLocalBtn) confirmLocalBtn.textContent = localLabel;
    if (confirmUnsendBtn) confirmUnsendBtn.hidden = !showUnsend;
    pendingConfirmHandler = onConfirm;
    confirmDialog.showModal();
  }

  function promptDeleteThread(threadId, label) {
    const isPrimary = threadId === "channel_primary";
    openConfirmModal({
      title: isPrimary ? "Clear Channel Messages?" : "Delete Chat?",
      body: isPrimary
        ? `Clear all local messages in ${label}?`
        : `Delete conversation with ${label} from this device?`,
      localLabel: isPrimary ? "Clear Messages" : "Delete Chat",
      showUnsend: false,
      onConfirm: () => {
        state.messages = state.messages.filter((m) => m.threadId !== threadId);
        if (!isPrimary && threadId.startsWith("dm_")) {
          const peerKey = normId(threadId.slice(3));
          state.peers.delete(peerKey);
          state.ratchetSessions.delete(peerKey);
          state.activeThreadId = "channel_primary";
          activeThreadTitleEl.textContent = "#Primary Tactical Mesh";
        }
        renderPeersAndThreads();
        renderMessages();
      }
    });
  }

  document.getElementById("deleteActiveThreadBtn")?.addEventListener("click", () => {
    promptDeleteThread(state.activeThreadId, activeThreadTitleEl?.textContent || state.activeThreadId);
  });

  function sendReadReceiptsForActiveDm() {
    if (!state.activeThreadId.startsWith("dm_")) return;
    const peerId = state.activeThreadId.slice(3);
    for (const m of state.messages) {
      if (m.threadId === state.activeThreadId && !m.isSelf && m.packetId && !m.readAckSent) {
        m.readAckSent = true;
        const readPkt = {
          dstNodeId: peerId,
          type: "CHAT_READ",
          payload: m.packetId,
          srcNodeId: state.nodeId,
          srcCallsign: state.callsign
        };
        sendLocalHostPacket(readPkt);
        cfRealtime.send(readPkt);
      }
    }
  }

  function renderPeersAndThreads() {
    threadListEl.textContent = "";
    peerListEl.textContent = "";
    voicePeerSelect.textContent = "";

    const threads = [{ id: "channel_primary", label: "#Primary Tactical Mesh" }];
    for (const peer of state.peers.values()) {
      threads.push({ id: `dm_${peer.nodeId}`, label: `DM: ${peer.callsign || peer.nodeId}` });

      const peerRow = document.createElement("div");
      peerRow.className = "status-note";
      peerRow.textContent = `${peer.callsign || peer.nodeId} (${peer.nodeId})${peer.username ? ` @${peer.username}` : ""}`;
      peerListEl.appendChild(peerRow);

      const opt = document.createElement("option");
      opt.value = peer.nodeId;
      opt.textContent = `${peer.callsign || peer.nodeId} (${peer.nodeId})`;
      voicePeerSelect.appendChild(opt);
    }

    if (!voicePeerSelect.options.length) {
      const opt = document.createElement("option");
      opt.value = "";
      opt.textContent = "No peers discovered yet";
      voicePeerSelect.appendChild(opt);
    }

    for (const th of threads) {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = `btn thread-btn${state.activeThreadId === th.id ? " active" : ""}`;
      btn.textContent = th.label;
      btn.title = "Tap to open, long-press or right-click to delete";
      btn.addEventListener("click", () => {
        state.activeThreadId = th.id;
        activeThreadTitleEl.textContent = th.label;
        sendReadReceiptsForActiveDm();
        renderPeersAndThreads();
        renderMessages();
      });
      btn.addEventListener("contextmenu", (ev) => {
        ev.preventDefault();
        promptDeleteThread(th.id, th.label);
      });
      let pressTimer = null;
      btn.addEventListener("pointerdown", () => {
        pressTimer = setTimeout(() => promptDeleteThread(th.id, th.label), 550);
      });
      const clearPress = () => {
        if (pressTimer) {
          clearTimeout(pressTimer);
          pressTimer = null;
        }
      };
      btn.addEventListener("pointerup", clearPress);
      btn.addEventListener("pointercancel", clearPress);
      btn.addEventListener("pointerleave", clearPress);
      threadListEl.appendChild(btn);
    }
  }

  let persistTimer = 0;
  function persistMessages() {
    clearTimeout(persistTimer);
    persistTimer = setTimeout(() => {
      try {
        localStorage.setItem(MSG_STORE_KEY, JSON.stringify(state.messages.slice(-400)));
      } catch {
        // Storage full or blocked: chats stay in memory for this visit.
      }
    }, 400);
  }

  function renderMessages() {
    persistMessages();
    messageLogEl.textContent = "";
    const filtered = state.messages.filter((m) => m.threadId === state.activeThreadId);
    for (const m of filtered) {
      const bubble = document.createElement("div");
      bubble.className = `msg-bubble${m.isSelf ? " self" : ""}`;
      const metaRow = document.createElement("div");
      metaRow.className = "row-wrap";
      metaRow.style.justifyContent = "space-between";
      metaRow.style.gap = "6px";

      const meta = document.createElement("div");
      meta.className = "msg-meta";
      const receiptPart = m.isSelf && m.deliveryStatus ? ` • ${m.deliveryStatus}` : "";
      meta.textContent = `${m.sender} • ${m.transport} • ${new Date(m.ts).toLocaleTimeString([], { hour12: false })}${receiptPart}`;

      const delBtn = document.createElement("button");
      delBtn.type = "button";
      delBtn.className = "btn";
      delBtn.style.padding = "2px 6px";
      delBtn.style.fontSize = "0.72rem";
      delBtn.setAttribute("aria-label", "Delete or unsend message");
      const trashIcon = document.createElement("span");
      trashIcon.setAttribute("aria-hidden", "true");
      trashIcon.textContent = "🗑";
      delBtn.appendChild(trashIcon);
      delBtn.addEventListener("click", () => {
        openConfirmModal({
          title: "Delete Message?",
          body: m.isSelf
            ? "Remove this message just on your device, or unsend it for everyone?"
            : "Remove this message from your device?",
          localLabel: "Delete for me",
          showUnsend: Boolean(m.isSelf && m.packetId),
          onConfirm: (choice) => {
            state.messages = state.messages.filter((x) => x !== m);
            if (choice === "unsend_all" && m.packetId) {
              const dst = m.threadId.startsWith("dm_") ? m.threadId.slice(3) : "ALL";
              const delPkt = {
                dstNodeId: dst,
                type: "CHAT_DELETE",
                payload: m.packetId,
                srcNodeId: state.nodeId,
                srcCallsign: state.callsign
              };
              sendLocalHostPacket(delPkt);
              cfRealtime.send(delPkt);
            }
            renderMessages();
          }
        });
      });

      metaRow.appendChild(meta);
      metaRow.appendChild(delBtn);
      const body = document.createElement("div");
      body.textContent = m.text;
      bubble.appendChild(metaRow);
      bubble.appendChild(body);
      messageLogEl.appendChild(bubble);
    }
    messageLogEl.scrollTop = messageLogEl.scrollHeight;
  }

  function appendMessage({
    packetId = `web_${Date.now()}_${Math.floor(Math.random() * 9999)}`,
    threadId = "channel_primary",
    sender,
    text,
    transport = "MESH",
    isSelf = false,
    deliveryStatus = isSelf ? "SENT" : ""
  }) {
    const msg = { packetId, threadId, sender, text, transport, isSelf, deliveryStatus, ts: Date.now() };
    state.messages.push(msg);
    if (state.messages.length > 400) state.messages.shift();
    renderMessages();
    return msg;
  }

  // Local Android Hotspot Transport (/api/info, /api/register, /api/send, /ws, /api/apk/info)
  let localWs = null;
  let localWsAuthed = false;
  let portalAuthToken = "";
  let expectedPortalTlsFp = "";

  function bootstrapPortalAuthFromUrl() {
    try {
      const hashStr = String(location.hash || "").replace(/^#/, "");
      const hashParams = new URLSearchParams(hashStr);
      const searchParams = new URLSearchParams(location.search || "");
      const urlTok = (hashParams.get("token") || searchParams.get("token") || "").trim();
      const urlFp = (hashParams.get("fp") || searchParams.get("fp") || "").trim();
      if (urlTok) {
        sessionStorage.setItem("pm_portal_token", urlTok);
      }
      if (urlFp) {
        sessionStorage.setItem("pm_portal_tls_fp", urlFp);
      }
      if (urlTok || urlFp) {
        history.replaceState(null, "", location.pathname);
      }
      portalAuthToken = (sessionStorage.getItem("pm_portal_token") || "").trim();
      expectedPortalTlsFp = (sessionStorage.getItem("pm_portal_tls_fp") || "").trim();
    } catch {
      portalAuthToken = "";
    }
  }
  bootstrapPortalAuthFromUrl();

  function getPortalAuthHeaders(extra = {}) {
    const hdrs = { ...extra };
    if (portalAuthToken) {
      hdrs["Authorization"] = `Bearer ${portalAuthToken}`;
    }
    return hdrs;
  }

  async function sendLocalHostPacket(pkt) {
    if (!state.isLocalHost || !portalAuthToken) return false;
    const body = {
      srcNodeId: state.nodeId,
      srcCallsign: state.callsign,
      dstNodeId: pkt.dstNodeId || "ALL",
      type: pkt.type || "CHAT",
      payload: pkt.payload || "",
      lat: pkt.lat ?? state.userLat,
      lng: pkt.lng ?? state.userLon,
      timestamp: Date.now()
    };
    if (localWs && localWs.readyState === WebSocket.OPEN && localWsAuthed) {
      localWs.send(JSON.stringify({ action: "send", data: body }));
      return true;
    }
    try {
      const res = await fetch("/api/send", {
        method: "POST",
        headers: getPortalAuthHeaders({ "Content-Type": "application/json" }),
        body: JSON.stringify(body)
      });
      return res.ok;
    } catch {
      return false;
    }
  }

  const VOICE_SIGNAL_TYPES = new Set([
    "RTC_OFFER", "RTC_ANSWER", "RTC_ICE", "CALL_END", "CALL_RING", "CALL_ACCEPT", "CALL_RINGING",
    "CALL_DECLINE", "CALL_BUSY", "WEBRTC_SIGNAL"
  ]);

  async function handleIncomingWirePacket(pkt, transportHint = "LOCAL WS") {
    if (!pkt || !pkt.type) return;
    const srcId = pkt.srcNodeId || pkt.srcId || "0x0000";
    if (normId(srcId) === normId(state.nodeId)) return;

    if (VOICE_SIGNAL_TYPES.has(pkt.type)) {
      // Only act on call signals signed by the caller's key. The key we already hold wins; a new peer's own key is
      // accepted only if the signature checks out. Unsigned or forged signals are dropped before they touch any state.
      const known = state.peers.get(normId(srcId))?.publicKeyBase64 || "";
      const attached = pkt.publicKeyBase64 || pkt.senderPubKey || pkt.pk || "";
      const ok = await verifyCallHeader(known || attached, pkt);
      if (!ok) return;
    }

    if (srcId && srcId !== "0x0000") {
      const prev = state.peers.get(normId(srcId)) || { nodeId: srcId };
      const incomingPub = pkt.publicKeyBase64 || pkt.senderPubKey || pkt.pk || "";
      if (incomingPub && prev.publicKeyBase64 && incomingPub !== prev.publicKeyBase64) {
        state.ratchetSessions.delete(normId(srcId));
      }
      state.peers.set(normId(srcId), {
        ...prev,
        nodeId: srcId,
        callsign: pkt.srcCallsign || prev.callsign || srcId,
        username: normalizeInboxUsername(pkt.su || pkt.srcUsername || prev.username || ""),
        publicKeyBase64: incomingPub || prev.publicKeyBase64 || "",
        lat: typeof pkt.lat === "number" ? pkt.lat : prev.lat,
        lon: typeof pkt.lng === "number" ? pkt.lng : prev.lon
      });
      renderPeersAndThreads();
      mapCtrl.render();
      if (pkt.type === "HEARTBEAT" || pkt.type === "KEY_ANNOUNCE") retryOutbox(srcId);
    }

    if (VOICE_SIGNAL_TYPES.has(pkt.type)) {
      voiceHub.handleIncomingSignal(srcId, pkt.type, pkt.payload || "");
      return;
    }

    if (pkt.type === "KEY_REQ" && state.pubKeyB64) {
      const spk = await ensureActiveSignedPreKey(false);
      const ann = {
        dstNodeId: srcId,
        type: "KEY_ANNOUNCE",
        payload: buildKeyAnnouncePayload(state.pubKeyB64, spk),
        senderPubKey: state.pubKeyB64,
        srcNodeId: state.nodeId,
        srcCallsign: state.callsign
      };
      sendLocalHostPacket(ann);
      cfRealtime.send(ann);
      return;
    }

    if (pkt.type === "KEY_ANNOUNCE") {
      const parsedAnn = parseKeyAnnouncePayload(pkt.payload || "", pkt.senderPubKey || pkt.pk || "");
      const annKey = parsedAnn?.identityPublicKeyBase64 || "";
      if (annKey && srcId !== "0x0000") {
        const curPeer = state.peers.get(normId(srcId)) || { nodeId: srcId };
        if (curPeer.publicKeyBase64 && curPeer.publicKeyBase64 !== annKey) {
          state.ratchetSessions.delete(normId(srcId));
        }
        const nextPeer = { ...curPeer, publicKeyBase64: annKey };
        if (parsedAnn?.spkId && parsedAnn?.spkPublicKeyBase64 && parsedAnn?.spkSignatureBase64) {
          const validSpk = await verifySignedPreKey(
            annKey,
            parsedAnn.spkId,
            parsedAnn.spkPublicKeyBase64,
            parsedAnn.spkSignatureBase64
          );
          if (validSpk || !nextPeer.spkId) {
            nextPeer.spkId = parsedAnn.spkId;
            nextPeer.spkPub = parsedAnn.spkPublicKeyBase64;
            nextPeer.spkSig = parsedAnn.spkSignatureBase64;
          }
        }
        state.peers.set(normId(srcId), nextPeer);
      }
      return;
    }

    if (pkt.type === "KEY_RESYNC") {
      const peerKey = String(pkt.senderPubKey || pkt.pk || "").trim();
      if (peerKey && srcId !== "0x0000") {
        const curPeer = state.peers.get(normId(srcId)) || { nodeId: srcId };
        state.peers.set(normId(srcId), { ...curPeer, publicKeyBase64: peerKey });
      }
      state.ratchetSessions.delete(normId(srcId));
      const failedId = String(pkt.payload || "").trim();
      const peerNow = state.peers.get(normId(srcId));
      if (peerNow?.publicKeyBase64 && state.privKeyB64) {
        const targetMsgs = state.messages.filter(
          (m) => !m.incoming && m.threadId === `dm_${srcId}` && (failedId ? m.packetId === failedId : m.deliveryStatus !== "RECEIVED")
        );
        for (const orig of targetMsgs.slice(-3)) {
          const root = await ecdhSharedBits(state.privKeyB64, peerNow.publicKeyBase64);
          const freshSess = await initDoubleRatchetInitiator(normId(srcId), root, peerNow.publicKeyBase64);
          const enc = await doubleRatchetEncrypt(freshSess, orig.text);
          state.ratchetSessions.set(normId(srcId), enc.session);
          const resendPkt = {
            id: orig.packetId,
            packetId: orig.packetId,
            dstNodeId: srcId,
            type: "E2EE_DM",
            payload: enc.payload,
            senderPubKey: state.pubKeyB64,
            srcNodeId: state.nodeId,
            srcCallsign: state.callsign
          };
          sendLocalHostPacket(resendPkt);
          cfRealtime.send(resendPkt);
        }
      }
      return;
    }

    if (pkt.type === "NODE_REPLACED") {
      const oldId = normId(String(pkt.payload || "").trim());
      if (oldId && oldId !== normId(state.nodeId) && oldId !== normId(srcId)) {
        state.peers.delete(oldId);
        renderPeersAndThreads();
        mapCtrl.render();
      }
      return;
    }

    if (pkt.type === "CHAT_ACK") {
      const targetId = String(pkt.payload || "").trim();
      let changed = false;
      for (const m of state.messages) {
        if (m.packetId === targetId && m.deliveryStatus !== "READ") {
          m.deliveryStatus = "RECEIVED";
          changed = true;
        }
      }
      if (changed) renderMessages();
      return;
    }

    if (pkt.type === "CHAT_READ") {
      const targetId = String(pkt.payload || "").trim();
      let changed = false;
      for (const m of state.messages) {
        if (m.packetId === targetId) {
          m.deliveryStatus = "READ";
          changed = true;
        }
      }
      if (changed) renderMessages();
      return;
    }

    if (pkt.type === "CHAT_DELETE") {
      const targetId = String(pkt.payload || "").trim();
      const before = state.messages.length;
      state.messages = state.messages.filter((m) => m.packetId !== targetId);
      if (state.messages.length !== before) renderMessages();
      return;
    }

    let text = String(pkt.payload || "");
    let threadId = "channel_primary";
    if (pkt.type === "E2EE_DM") {
      threadId = `dm_${srcId}`;
      const peer = state.peers.get(normId(srcId));
      const peerPub = pkt.senderPubKey || pkt.pk || peer?.publicKeyBase64 || "";
      const acceptedPeerKeys = [peerPub, peer?.publicKeyBase64].filter(Boolean);
      if (text.startsWith(DR_PREFIX_V3) && state.privKeyB64) {
        const existingSess = state.ratchetSessions.get(normId(srcId));
        const decV3 = await doubleRatchetDecryptV3({
          peerId: normId(srcId),
          existingSession: existingSess,
          payload: text,
          localIdentityPrivB64: state.privKeyB64,
          acceptedPeerIdentityPubs: acceptedPeerKeys,
          resolveLocalSignedPreKey: resolveLocalSpkById
        });
        if (decV3) {
          state.ratchetSessions.set(normId(srcId), decV3.session);
          text = decV3.plaintext;
        } else {
          state.ratchetSessions.delete(normId(srcId));
          if (pkt.id || pkt.packetId) {
            state.seenPacketIds?.delete?.(pkt.id || pkt.packetId);
          }
          const resync = {
            dstNodeId: srcId,
            type: "KEY_RESYNC",
            payload: String(pkt.packetId || pkt.id || ""),
            senderPubKey: state.pubKeyB64,
            srcNodeId: state.nodeId,
            srcCallsign: state.callsign
          };
          sendLocalHostPacket(resync);
          cfRealtime.send(resync);
          return;
        }
      } else if (text.startsWith(DR_PREFIX) && peerPub && state.privKeyB64) {
        let sess = state.ratchetSessions.get(normId(srcId));
        if (!sess) {
          const root = await ecdhSharedBits(state.privKeyB64, peerPub);
          sess = await initDoubleRatchetResponder(normId(srcId), root, state.privKeyB64, state.pubKeyB64);
        }
        let dec = await doubleRatchetDecrypt(sess, text);
        if (!dec) {
          // Authenticated responder self-healing on dual-initiator glare or peer reinstall
          dec = await tryHealResponderAndDecrypt(
            normId(srcId),
            text,
            state.privKeyB64,
            state.pubKeyB64,
            peerPub
          );
        }
        if (dec) {
          state.ratchetSessions.set(normId(srcId), dec.session);
          text = dec.plaintext;
        } else {
          state.ratchetSessions.delete(normId(srcId));
          if (pkt.id || pkt.packetId) {
            state.seenPacketIds.delete(pkt.id || pkt.packetId);
          }
          const resync = {
            dstNodeId: srcId,
            type: "KEY_RESYNC",
            payload: String(pkt.packetId || pkt.id || ""),
            senderPubKey: state.pubKeyB64,
            srcNodeId: state.nodeId,
            srcCallsign: state.callsign
          };
          sendLocalHostPacket(resync);
          cfRealtime.send(resync);
          return;
        }
      } else if (text.startsWith(DM_PREFIX_ECDH)) {
        text = await decryptDmEcdh(text, state.privKeyB64, peerPub);
        if (text.startsWith("[Key Exchange Pending") || text.startsWith("[Encrypted / Key Verification")) {
          if (pkt.id || pkt.packetId) state.seenPacketIds.delete(pkt.id || pkt.packetId);
          const resync = {
            dstNodeId: srcId,
            type: "KEY_RESYNC",
            payload: String(pkt.packetId || pkt.id || ""),
            senderPubKey: state.pubKeyB64,
            srcNodeId: state.nodeId,
            srcCallsign: state.callsign
          };
          sendLocalHostPacket(resync);
          cfRealtime.send(resync);
          return;
        }
        transportHint = `${transportHint} • legacy, no forward secrecy`;
      } else {
        return;
      }
    } else if (text.startsWith("PM3:") || text.startsWith("PM2:")) {
      const dec = await decryptChannelPayload(text, state.passphrase);
      text = dec || "[Channel Decryption Failed]";
    }

    if (pkt.type === "CHAT" || pkt.type === "E2EE_DM" || pkt.type === "SOS") {
      const inPktId = pkt.packetId || `rx_${Date.now()}`;
      appendMessage({
        packetId: inPktId,
        threadId,
        sender: pkt.srcCallsign || srcId,
        text,
        transport: transportHint,
        isSelf: false
      });
      if (pkt.type === "E2EE_DM" && pkt.packetId) {
        const ackPkt = { dstNodeId: srcId, type: "CHAT_ACK", payload: pkt.packetId, srcNodeId: state.nodeId, srcCallsign: state.callsign };
        sendLocalHostPacket(ackPkt);
        cfRealtime.send(ackPkt);
        if (state.activeThreadId === threadId) {
          const readPkt = { dstNodeId: srcId, type: "CHAT_READ", payload: pkt.packetId, srcNodeId: state.nodeId, srcCallsign: state.callsign };
          sendLocalHostPacket(readPkt);
          cfRealtime.send(readPkt);
        }
      }
    }
  }

  async function connectAuthenticatedPortalSession() {
    if (!state.isLocalHost) return;
    const tokenStatusEl = document.getElementById("portalTokenStatus");
    if (!portalAuthToken) {
      transportPill.textContent = "HOTSPOT PORTAL (TOKEN REQUIRED)";
      if (tokenStatusEl) {
        tokenStatusEl.textContent = "Scan the host Portal QR or paste the session token below to unlock local API & WebSocket.";
      }
      return;
    }
    try {
      const regRes = await fetch("/api/register", {
        method: "POST",
        headers: getPortalAuthHeaders({ "Content-Type": "application/json" }),
        body: JSON.stringify({
          nodeId: state.nodeId,
          callsign: state.callsign,
          publicKeyBase64: state.pubKeyB64,
          username: state.claimedUsername
        })
      });
      if (regRes.status === 401 || regRes.status === 403) {
        transportPill.textContent = "HOTSPOT PORTAL (INVALID TOKEN)";
        if (tokenStatusEl) {
          tokenStatusEl.textContent = "Session token rejected (401). Rescan the Android host's Portal QR code.";
        }
        return;
      }
      if (regRes.ok) {
        const regData = await regRes.json().catch(() => null);
        if (regData?.clientToken) {
          portalAuthToken = String(regData.clientToken);
          try {
            sessionStorage.setItem("pm_portal_token", portalAuthToken);
          } catch {}
        }
        if (tokenStatusEl) {
          tokenStatusEl.textContent = `Session authenticated and bound to ${state.nodeId}.`;
        }
      }
    } catch {}

    // Authenticate WebSocket via first-message auth (never pass tokens in ws:// URL query parameters)
    const wsProto = location.protocol === "https:" ? "wss:" : "ws:";
    if (localWs) {
      try {
        localWs.close();
      } catch {}
    }
    localWsAuthed = false;
    localWs = new WebSocket(`${wsProto}//${location.host}/ws`);
    localWs.onopen = () => {
      try {
        localWs.send(JSON.stringify({
          action: "auth",
          token: portalAuthToken,
          clientNodeId: state.nodeId
        }));
      } catch {}
    };
    localWs.onclose = () => {
      localWsAuthed = false;
    };
    localWs.onmessage = (ev) => {
      try {
        const msg = JSON.parse(ev.data);
        if (msg?.event === "auth_ok") {
          localWsAuthed = true;
          return;
        }
        if (msg?.event === "auth_required" || msg?.event === "error") {
          return;
        }
        handleIncomingWirePacket(msg, "HOTSPOT WS");
      } catch {}
    };
  }

  async function probeAndroidHotspotHost() {
    try {
      const infoRes = await fetch("/api/info", { cache: "no-store" });
      if (!infoRes.ok) return;
      const info = await infoRes.json();
      if (!info || !info.pulsemeshHost) return;
      state.isLocalHost = true;
      transportPill.textContent = `HOTSPOT HOST (${info.callsign || "Android"})`;

      const tlsFpEl = document.getElementById("portalTlsFpBox");
      if (tlsFpEl && info.tlsFingerprintSha256) {
        const hostFp = String(info.tlsFingerprintSha256).trim();
        const matchesExpected = !expectedPortalTlsFp || hostFp.toUpperCase() === expectedPortalTlsFp.toUpperCase();
        tlsFpEl.textContent = matchesExpected
          ? `30-Day Leaf TLS SHA-256: ${hostFp}`
          : `WARNING: Host TLS fingerprint mismatch! Host=${hostFp}`;
      }

      // Probe Offline P2P APK Beaming metadata
      const apkBox = document.getElementById("apkBeamInfoBox");
      fetch("/api/apk/info")
        .then((r) => (r.ok ? r.json() : null))
        .then((apk) => {
          if (apk && apk.available) {
            const mb = (Number(apk.sizeBytes || 0) / (1024 * 1024)).toFixed(2);
            apkBox.textContent = `Ready: ${apk.fileName || "pulsemesh.apk"} (${mb} MB) • SHA-256: ${String(apk.sha256 || "").slice(0, 16)}...`;
          }
        })
        .catch(() => {});

      await connectAuthenticatedPortalSession();
    } catch {
      // Running online on GitHub Pages or standalone PWA
    }
  }

  document.getElementById("applyPortalTokenBtn")?.addEventListener("click", async () => {
    const inp = document.getElementById("portalTokenInput");
    const val = String(inp?.value || "").trim();
    if (!val) return;
    portalAuthToken = val;
    try {
      sessionStorage.setItem("pm_portal_token", val);
    } catch {}
    if (inp) inp.value = "";
    await connectAuthenticatedPortalSession();
  });

  // Cloudflare Durable Objects Realtime WebSocket Client
  const cfRealtime = createCloudflareRealtimeClient({
    relayBase: DEFAULT_CLOUDFLARE_RELAY,
    getCredentials: () => ({ username: state.claimedUsername, authToken: state.authToken }),
    onStatus: (st) => {
      cfStatus = st;
      updateTransportPill();
    },
    onMessage: (msg) => {
      if (msg && msg.type === "INBOX_WAKEUP") {
        fetchInbox();
      } else if (msg && msg.type && msg.type !== "PONG" && msg.type !== "REALTIME_READY") {
        handleIncomingWirePacket(msg, "CF DO WS");
      }
      if (msg && msg.type === "REALTIME_READY") { fetchInbox(); retryOutbox(); }
    }
  });

  // Direct messages and call signals from Android arrive in the @username inbox, sealed to our public key.
  let inboxFetching = false;
  async function fetchInbox() {
    if (inboxFetching || !state.claimedUsername || !state.authToken || !state.privKeyB64) return;
    inboxFetching = true;
    try {
      const user = normalizeInboxUsername(state.claimedUsername);
      const cursorKey = `pm_inbox_cursor_${user}`;
      let cursor = Number(localStorage.getItem(cursorKey) || 0);
      const res = await fetch(`${DEFAULT_CLOUDFLARE_RELAY}/v1/inbox/${encodeURIComponent(user)}?after=${cursor}`, {
        headers: { "X-PulseMesh-Auth": state.authToken }
      });
      if (!res.ok) return;
      const data = await res.json();
      for (const row of data.messages || []) {
        const plain = await decryptInboxEnvelope(row.envelope, state.privKeyB64, user);
        cursor = Math.max(cursor, Number(row.id) || 0);
        if (!plain || !plain.startsWith("{")) continue;
        let inner;
        try { inner = JSON.parse(plain); } catch { continue; }
        inner.srcNodeId = inner.srcNodeId || inner.srcId || "";
        inner.senderPubKey = inner.pk || inner.senderPubKey || "";
        await handleIncomingWirePacket(inner, "CF INBOX");
      }
      localStorage.setItem(cursorKey, String(cursor));
      if ((data.messages || []).length) {
        fetch(`${DEFAULT_CLOUDFLARE_RELAY}/v1/inbox/${encodeURIComponent(user)}?upToId=${cursor}`, {
          method: "DELETE",
          headers: { "X-PulseMesh-Auth": state.authToken }
        }).catch(() => {});
      }
    } catch {
      // Network blip: the next wake-up or poll tries again.
    } finally {
      inboxFetching = false;
    }
  }
  setInterval(() => { if (document.visibilityState === "visible") fetchInbox(); }, 20000);

  // Route outgoing packets the way Android does: sealed into the peer's inbox for a direct recipient, or into the
  // shared channel room for a broadcast. The old own-room send is kept for the PWA-to-PWA case.
  const cfSendRaw = cfRealtime.send.bind(cfRealtime);
  async function routeRelayPacket(pkt) {
    if (!pkt || !state.claimedUsername || !state.authToken) return "none";
    const out = {
      ...pkt,
      packetId: pkt.packetId || `pwa_${Date.now()}_${Math.floor(Math.random() * 1e6)}`,
      srcNodeId: pkt.srcNodeId || state.nodeId,
      srcCallsign: pkt.srcCallsign || state.callsign,
      su: normalizeInboxUsername(state.claimedUsername),
      pk: pkt.pk || state.pubKeyB64 || "",
      ttl: pkt.ttl ?? 7,
      hops: pkt.hops ?? 0,
      timestamp: pkt.timestamp || Date.now()
    };
    if (PRIVATE_SIGNAL_TYPES.has(out.type) && state.privKeyB64) {
      // Sign the immutable header so a phone can tell a real ring or hang-up from a forged one.
      out.payload = typeof out.payload === "string" ? out.payload : JSON.stringify(out.payload ?? "");
      out.sig = await signCallHeader(state.privKeyB64, out);
    }
    const dst = String(out.dstNodeId || "ALL");
    const isBroadcast = /^(ALL|BROADCAST)$/i.test(dst);
    if (isBroadcast) {
      if (PRIVATE_SIGNAL_TYPES.has(out.type)) return "none"; // private call signals are never broadcast into the shared room
      const envelope = await encryptChannelPayload(JSON.stringify(out), effectiveChannelSecret(state.passphrase));
      if (envelope) cfChannel.send({ type: "PM_CHANNEL_FRAME", envelope });
      return envelope ? "room" : "none";
    }
    const peer = state.peers.get(normId(dst));
    if (!peer || !peer.username || !peer.publicKeyBase64) {
      // No inbox for this peer yet: use the shared channel room. Private call signals only go there sealed to
      // the peer's public key; without that key they are not sent at all (the room key is public).
      let roomPacket = out;
      if (PRIVATE_SIGNAL_TYPES.has(out.type)) {
        roomPacket = peer?.publicKeyBase64 ? await sealSignalForChannelRoom(out, peer.publicKeyBase64) : null;
        if (!roomPacket) {
          const st = document.getElementById("qrScannerStatus");
          if (st) st.textContent = "No key for this contact yet, so the call was not sent. Wait for them to appear or scan their QR.";
          return "none";
        }
      }
      const chEnvelope = await encryptChannelPayload(JSON.stringify(roomPacket), effectiveChannelSecret(state.passphrase));
      if (chEnvelope) cfChannel.send({ type: "PM_CHANNEL_FRAME", envelope: chEnvelope });
      return chEnvelope ? "room" : "none";
    }
    out.du = peer.username;
    const envelope = await encryptInboxEnvelope(JSON.stringify(out), peer.publicKeyBase64, peer.username);
    if (!envelope) return "none";
    try {
      const res = await fetch(`${DEFAULT_CLOUDFLARE_RELAY}/v1/inbox/${encodeURIComponent(peer.username)}`, {
        method: "POST",
        headers: { "Content-Type": "text/plain; charset=utf-8" },
        body: envelope
      });
      // "inbox": the relay now holds it for the recipient, who collects it when they are next online.
      return res.ok ? "inbox" : "none";
    } catch {
      return "none";
    }
  }
  cfRealtime.send = (pkt) => {
    routeRelayPacket(pkt);
    return cfSendRaw(pkt);
  };
  // Same as send, but waits to learn where the packet went: "inbox" (held by the relay), "room" or "none".
  cfRealtime.sendRouted = async (pkt) => {
    const outcome = await routeRelayPacket(pkt);
    cfSendRaw(pkt);
    return outcome || "none";
  };

  // Store and forward for direct messages: anything not yet confirmed is sent again when the relay connects, when
  // its recipient shows up, and every minute while the page is open. The packet is already encrypted, and the
  // receiver ignores a packet ID it has seen, so repeats are harmless.
  let outboxRunning = false;
  async function retryOutbox(onlyPeerId = "") {
    if (outboxRunning) return;
    outboxRunning = true;
    try {
      const now = Date.now();
      const due = selectDueOutbox(state.messages, now, onlyPeerId, normId);
      for (const m of due) {
        m.tries = (m.tries || 1) + 1;
        m.lastTry = now;
        const sentLocal = await sendLocalHostPacket(m.outPkt);
        const outcome = sentLocal ? "local" : await cfRealtime.sendRouted(m.outPkt);
        if (m.deliveryStatus !== "RECEIVED" && m.deliveryStatus !== "READ") {
          m.deliveryStatus = statusFromOutcome(outcome);
        }
      }
      if (due.length) renderMessages();
    } finally {
      outboxRunning = false;
    }
  }
  setInterval(() => { if (document.visibilityState === "visible") retryOutbox(); }, 60 * 1000);

  // Shared Hybrid channel room: how phones on the relay find each other. Same room and key as the Android app.
  let cfStatus = "idle";
  let channelStatus = "idle";
  function updateTransportPill() {
    if (state.isLocalHost) return;
    transportPill.textContent = `CF REALTIME: ${String(cfStatus).toUpperCase()} \u00b7 CHANNEL: ${String(channelStatus).toUpperCase()}`;
  }

  const CHANNEL_PRESENCE_TYPES = new Set(["HEARTBEAT", "GPS_BEACON", "KEY_ANNOUNCE"]);
  const cfChannel = createCloudflareRealtimeClient({
    relayBase: DEFAULT_CLOUDFLARE_RELAY,
    getCredentials: () => ({ username: state.claimedUsername, authToken: state.authToken }),
    onStatus: (st) => {
      channelStatus = st;
      updateTransportPill();
    },
    onMessage: async (msg) => {
      if (!msg || msg.type !== "PM_CHANNEL_FRAME" || !msg.envelope) return;
      const plain = await decryptChannelPayload(msg.envelope, effectiveChannelSecret(state.passphrase));
      if (!plain || !plain.startsWith("{")) return;
      let inner;
      try { inner = JSON.parse(plain); } catch { return; }
      if ((inner.type || inner.t) === SEALED_SIGNAL_TYPE) {
        // A call signal sealed to us: open it with our key. Anything else private in this room is dropped.
        inner = await openSealedSignal(inner, state.nodeId, state.privKeyB64);
        if (!inner) return;
      } else if (PRIVATE_SIGNAL_TYPES.has(inner.type || inner.t)) {
        return;
      }
      const type = inner.type || inner.t || "HEARTBEAT";
      const toMe = normId(inner.dstNodeId || inner.dstId || inner.dst || "") === normId(state.nodeId);
      if (!CHANNEL_PRESENCE_TYPES.has(type) && !(toMe && type !== "VOICE" && type !== "VOICE_STREAM" && type !== "CALL_AUDIO")) return;
      const pkt = {
        ...inner,
        type,
        srcNodeId: inner.srcNodeId || inner.srcId || inner.src || "",
        srcCallsign: inner.srcCallsign || inner.srcName || inner.cs || "",
        senderPubKey: inner.pk || inner.senderPubKey || ""
      };
      if (!pkt.srcNodeId) return;
      handleIncomingWirePacket(pkt, "CF CHANNEL");
    }
  });

  async function startChannelRoom() {
    if (!state.claimedUsername || !state.authToken) {
      channelStatus = "needs @username";
      updateTransportPill();
      return;
    }
    const topic = await deriveHashedNtfyTopic(effectiveChannelSecret(state.passphrase));
    if (topic) cfChannel.connect(`ch_${topic}`);
  }

  async function sendChannelPresence() {
    if (!state.nodeId || !state.claimedUsername) return;
    const inner = {
      packetId: `ping_${Date.now()}_${state.nodeId}`,
      srcNodeId: state.nodeId,
      srcCallsign: state.callsign,
      dstNodeId: "BROADCAST",
      type: "HEARTBEAT",
      payload: "MESH_HEARTBEAT",
      ttl: 7,
      hops: 0,
      pk: state.pubKeyB64 || "",
      su: normalizeInboxUsername(state.claimedUsername),
      timestamp: Date.now()
    };
    const envelope = await encryptChannelPayload(JSON.stringify(inner), effectiveChannelSecret(state.passphrase));
    if (envelope) cfChannel.send({ type: "PM_CHANNEL_FRAME", envelope });
  }
  setInterval(() => {
    if (document.visibilityState === "visible") {
      startChannelRoom();
      sendChannelPresence();
    }
  }, 18000);

  // Unified Voice Hub + Active Call native <dialog>
  const callDialog = document.getElementById("callDialog");
  const callPeerLabel = document.getElementById("callPeerLabel");
  const callTimerLabel = document.getElementById("callTimerLabel");
  const voiceStatusBox = document.getElementById("voiceStatusBox");
  const remoteAudioEl = document.getElementById("remoteCallAudio");

  const voiceHub = createVoiceHub({
    getCredentials: () => ({
      relayBase: DEFAULT_CLOUDFLARE_RELAY,
      username: state.claimedUsername,
      authToken: state.authToken
    }),
    sendSignal: (peerId, type, payload) => {
      const pkt = { dstNodeId: peerId, type, payload, srcNodeId: state.nodeId, srcCallsign: state.callsign };
      if (!sendLocalHostPacket(pkt)) {
        cfRealtime.send(pkt);
      }
    },
    onRemoteAudioStream: (stream) => {
      remoteAudioEl.srcObject = stream;
    },
    onStateChange: (cs) => {
      const mm = String(Math.floor((cs.elapsedSec || 0) / 60)).padStart(2, "0");
      const ss = String((cs.elapsedSec || 0) % 60).padStart(2, "0");
      callTimerLabel.textContent = `${mm}:${ss}`;
      const ringingBtns = document.getElementById("callRingButtons");
      if (ringingBtns) ringingBtns.style.display = cs.status === "ringing" ? "flex" : "none";
      if (cs.status === "ringing") {
        callPeerLabel.textContent = (state.peers.get(normId(cs.peerId))?.callsign) || cs.peerId || "Peer";
        if (!callDialog.open) callDialog.showModal();
        voiceStatusBox.textContent = "Incoming call";
      } else if (cs.status === "calling" || cs.status === "connecting" || cs.status === "connected") {
        callPeerLabel.textContent = cs.peerId || "Peer";
        if (!callDialog.open) callDialog.showModal();
        voiceStatusBox.textContent = `Call ${cs.status.toUpperCase()} (${mm}:${ss})`;
      } else {
        if (callDialog.open) callDialog.close();
        voiceStatusBox.textContent = cs.error || "Voice Hub ready (WebRTC Opus + TURN).";
      }
    }
  });

  document.getElementById("startWebRtcCallBtn").addEventListener("click", () => {
    const target = voicePeerSelect.value;
    if (!target) {
      voiceStatusBox.textContent = "Discover or add a peer before placing a WebRTC call.";
      return;
    }
    voiceHub.startCall(target);
  });
  document.getElementById("callMuteBtn").addEventListener("click", (e) => {
    const muted = voiceHub.toggleMute();
    e.currentTarget.textContent = muted ? "Unmute" : "Mute";
  });
  document.getElementById("callHangupBtn").addEventListener("click", () => voiceHub.endCall(true));
  document.getElementById("callAcceptBtn")?.addEventListener("click", () => voiceHub.acceptIncoming());
  document.getElementById("callDeclineBtn")?.addEventListener("click", () => {
    voiceHub.declineIncoming();
    if (callDialog.open) callDialog.close();
  });

  // v2.1.2 Audio Output Routing Selector (Headset / Bluetooth / Speaker via setSinkId where supported)
  const audioOutputSelect = document.getElementById("audioOutputSelect");
  const callActiveRouteSelect = document.getElementById("callActiveRouteSelect");

  async function applySelectedAudioSink(deviceId) {
    if (audioOutputSelect && audioOutputSelect.value !== deviceId) audioOutputSelect.value = deviceId;
    if (callActiveRouteSelect && callActiveRouteSelect.value !== deviceId) callActiveRouteSelect.value = deviceId;
    if (remoteAudioEl && typeof remoteAudioEl.setSinkId === "function") {
      try {
        await remoteAudioEl.setSinkId(deviceId === "default" ? "" : deviceId);
      } catch {}
    }
  }

  async function refreshAudioOutputDevices() {
    if (!navigator.mediaDevices?.enumerateDevices) return;
    try {
      const devices = await navigator.mediaDevices.enumerateDevices();
      const outputs = devices.filter((d) => d.kind === "audiooutput");
      for (const sel of [audioOutputSelect, callActiveRouteSelect]) {
        if (!sel) continue;
        const prev = sel.value || "default";
        sel.textContent = "";
        const defOpt = document.createElement("option");
        defOpt.value = "default";
        defOpt.textContent = "Headset / System Default";
        sel.appendChild(defOpt);
        for (const out of outputs) {
          if (!out.deviceId || out.deviceId === "default") continue;
          const opt = document.createElement("option");
          opt.value = out.deviceId;
          opt.textContent = out.label || `Audio Output (${out.deviceId.slice(0, 6)})`;
          sel.appendChild(opt);
        }
        if ([...sel.options].some((o) => o.value === prev)) sel.value = prev;
      }
    } catch {}
  }
  refreshAudioOutputDevices();
  navigator.mediaDevices?.addEventListener?.("devicechange", refreshAudioOutputDevices);
  audioOutputSelect?.addEventListener("change", (e) => applySelectedAudioSink(e.target.value));
  callActiveRouteSelect?.addEventListener("change", (e) => applySelectedAudioSink(e.target.value));

  // Chat send form (Zero-trust PM2 / PMDR2 / E2EE_ECDH_V2)
  document.getElementById("chatSendForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    const input = document.getElementById("chatMessageInput");
    const text = input.value.trim();
    if (!text) return;
    input.value = "";
    // The box is cleared at once so Send feels instant; give the text back if nothing was sent.
    const restoreDraft = () => { if (!input.value) input.value = text; };

    let wireType = "CHAT";
    let dstNodeId = "ALL";
    let wirePayload = text;

    if (state.activeThreadId.startsWith("dm_")) {
      dstNodeId = state.activeThreadId.slice(3);
      wireType = "E2EE_DM";
      const peer = state.peers.get(normId(dstNodeId));
      if (!peer || !peer.publicKeyBase64 || !state.privKeyB64) {
        const keyReq = { dstNodeId, type: "KEY_REQ", payload: state.pubKeyB64 || "", senderPubKey: state.pubKeyB64 || "", srcNodeId: state.nodeId, srcCallsign: state.callsign };
        sendLocalHostPacket(keyReq);
        cfRealtime.send(keyReq);
        appendMessage({
          threadId: state.activeThreadId,
          sender: "System",
          text: "Requested peer public key (KEY_REQ). Retry once key exchange completes.",
          transport: "ZERO-TRUST",
          isSelf: false
        });
        restoreDraft();
        return;
      }
      let enc = null;
      let errName = "IllegalStateError";
      let usedProtocol = "PMDR3 E2EE";
      try {
        let sess = state.ratchetSessions.get(normId(dstNodeId));
        if (sess && (sess.pv || 2) === 2 && peer.spkId && peer.spkPub && peer.spkSig) {
          state.ratchetSessions.delete(normId(dstNodeId));
          sess = null;
        }
        if (!sess) {
          if (peer.spkId && peer.spkPub && peer.spkSig) {
            sess = await initDoubleRatchetV3Initiator(
              normId(dstNodeId),
              state.privKeyB64,
              state.pubKeyB64,
              peer.publicKeyBase64,
              peer.spkId,
              peer.spkPub,
              peer.spkSig
            );
          } else {
            const root = await ecdhSharedBits(state.privKeyB64, peer.publicKeyBase64);
            sess = await initDoubleRatchetInitiator(normId(dstNodeId), root, peer.publicKeyBase64);
          }
        }
        usedProtocol = (sess.pv || 2) >= 3 ? "PMDR3 E2EE" : "legacy PMDR2: peer has no signed prekey";
        enc = await doubleRatchetEncrypt(sess, text);
        if (enc) {
          state.ratchetSessions.set(normId(dstNodeId), enc.session);
          wirePayload = enc.payload;
        }
      } catch (err) {
        errName = err?.name || err?.constructor?.name || "CryptoError";
        console.error("DoubleRatchet encrypt failed:", errName);
      }
      if (!enc) {
        appendMessage({
          threadId: state.activeThreadId,
          sender: "Security",
          text: `secure session could not be established (${errName})`,
          transport: "SESSION FAILED",
          isSelf: false
        });
        restoreDraft();
        return;
      }
      var dmTransportLabel = usedProtocol;
    } else if (globalThis.crypto?.subtle) {
      wirePayload = await encryptChannelPayload(text, state.passphrase);
      if (!wirePayload) {
        appendMessage({
          threadId: state.activeThreadId,
          sender: "Security",
          text: "Set a team channel passphrase (8+ chars) or scan a PMCK3 channel key QR in Settings before sending encrypted channel broadcasts.",
          transport: "KEY REQUIRED",
          isSelf: false
        });
        restoreDraft();
        return;
      }
    }

    const packetId = `web_${Date.now()}_${Math.floor(Math.random() * 9999)}`;
    const appended = appendMessage({
      packetId,
      threadId: state.activeThreadId,
      sender: state.callsign,
      text,
      transport: wireType === "E2EE_DM" ? (dmTransportLabel || "PMDR3 E2EE") : "PM2 E2EE",
      isSelf: true,
      deliveryStatus: "SENT"
    });
    const outPkt = {
      packetId,
      dstNodeId,
      type: wireType,
      payload: wirePayload,
      senderPubKey: state.pubKeyB64 || "",
      srcNodeId: state.nodeId,
      srcCallsign: state.callsign
    };
    if (appended && wireType === "E2EE_DM") {
      appended.outPkt = outPkt;
      appended.tries = 1;
      appended.lastTry = Date.now();
    }
    const sentLocal = await sendLocalHostPacket(outPkt);
    const outcome = sentLocal ? "local" : await cfRealtime.sendRouted(outPkt);
    if (appended && appended.deliveryStatus !== "RECEIVED" && appended.deliveryStatus !== "READ") {
      appended.deliveryStatus = statusFromOutcome(outcome);
      renderMessages();
    }
  });

  // Add DM peer by @username or 0xNodeId
  document.getElementById("startDmBtn").addEventListener("click", async () => {
    const input = document.getElementById("newDmTargetInput");
    const raw = input.value.trim();
    if (!raw) return;
    input.value = "";
    if (raw.startsWith("@") || !raw.toLowerCase().startsWith("0x")) {
      const rec = await lookupPublicUser(DEFAULT_CLOUDFLARE_RELAY, raw);
      if (rec && rec.nodeId) {
        state.peers.set(normId(rec.nodeId), {
          nodeId: rec.nodeId,
          callsign: rec.displayName || `@${rec.username}`,
          username: rec.username,
          publicKeyBase64: rec.publicKeyBase64 || ""
        });
        state.activeThreadId = `dm_${rec.nodeId}`;
        renderPeersAndThreads();
        renderMessages();
        return;
      }
    }
    const cleanId = raw.startsWith("0x") || raw.startsWith("0X") ? raw : `0x${raw}`;
    state.peers.set(normId(cleanId), { nodeId: cleanId, callsign: cleanId });
    state.activeThreadId = `dm_${cleanId}`;
    renderPeersAndThreads();
    renderMessages();
  });

  // Top PING & SOS buttons
  document.getElementById("topPingBtn").addEventListener("click", () => {
    sendLocalHostPacket({ type: "HEARTBEAT", dstNodeId: "ALL", payload: "PING" });
    mapStatusPill.textContent = "Mesh ping transmitted.";
  });
  // v2.0.0 Theme Preset & 3-State Color Scheme Override (per modern-web-guidance dark-mode-toggle)
  const colorSchemeMeta = document.querySelector("meta[name=\"color-scheme\"]");
  const setPresetSelect = document.getElementById("setPresetSelect");

  function applyColorScheme(mode, persist = true) {
    const normalized = mode === "dark" || mode === "light" ? mode : "system";
    if (colorSchemeMeta) {
      colorSchemeMeta.content = normalized === "system" ? "light dark" : normalized;
    }
    if (persist) {
      try {
        if (normalized === "system") localStorage.removeItem("color-scheme");
        else localStorage.setItem("color-scheme", normalized);
      } catch {}
    }
    if (setThemeSelect) setThemeSelect.value = normalized;
  }

  function applyThemePreset(preset, persist = true) {
    const valid = ["liquid-glass", "practical", "messenger", "field-ops", "aero"].includes(preset) ? preset : "liquid-glass";
    document.documentElement.dataset.preset = valid;
    if (persist) {
      try { localStorage.setItem("pulsemesh_theme_preset", valid); } catch {}
    }
    if (setPresetSelect) setPresetSelect.value = valid;
  }

  try {
    applyColorScheme(localStorage.getItem("color-scheme") || "system", false);
    applyThemePreset(localStorage.getItem("pulsemesh_theme_preset") || "liquid-glass", false);
  } catch {}

  window.addEventListener("storage", (ev) => {
    if (ev.key === "color-scheme") applyColorScheme(ev.newValue || "system", false);
    if (ev.key === "pulsemesh_theme_preset") applyThemePreset(ev.newValue || "liquid-glass", false);
  });

  // v2.0.0 Emergency SOS Kit Dialog (Broadcast SOS, Web Audio Rescue Siren, "I am Safe" Check-In)
  const sosDialog = document.getElementById("sosDialog");
  const webSiren = createWebEmergencySiren();
  document.getElementById("topSosBtn").addEventListener("click", () => {
    sosDialog?.showModal();
  });
  document.getElementById("sosBroadcastBtn")?.addEventListener("click", () => {
    const sosText = `EMERGENCY SOS from ${state.callsign} (${state.nodeId}) • GPS ${state.lat?.toFixed(5) || "0"}, ${state.lon?.toFixed(5) || "0"}`;
    appendMessage({ threadId: "channel_primary", sender: state.callsign, text: sosText, transport: "SOS", isSelf: true });
    sendLocalHostPacket({ type: "SOS", dstNodeId: "ALL", payload: sosText });
    cfRealtime.send({ dstNodeId: "ALL", type: "SOS", payload: sosText, srcNodeId: state.nodeId, srcCallsign: state.callsign });
    sosDialog?.close();
  });
  document.getElementById("sosSirenBtn")?.addEventListener("click", (e) => {
    webSiren.toggle();
    e.currentTarget.textContent = webSiren.isActive() ? "STOP RESCUE SIREN" : "Toggle Rescue Siren (Web Audio)";
  });
  document.getElementById("sosImSafeBtn")?.addEventListener("click", () => {
    webSiren.stop();
    const safeText = buildSafeCheckInText(state.callsign, state.lat, state.lon);
    appendMessage({ threadId: "channel_primary", sender: state.callsign, text: safeText, transport: "CHECK-IN", isSelf: true });
    sendLocalHostPacket({ type: "CHAT", dstNodeId: "ALL", payload: safeText });
    sosDialog?.close();
  });

  // v2.0.0 QR Camera Scanner & Invite URI Connect Hub Dialog
  const qrDialog = document.getElementById("qrConnectDialog");
  const qrVideo = document.getElementById("qrCameraVideo");
  const qrStatus = document.getElementById("qrScannerStatus");
  const qrManualInput = document.getElementById("qrManualUriInput");
  const applyParsedQr = (rawUri) => {
    const parsed = parsePulseMeshQrUri(rawUri);
    if (parsed.kind === "peer") {
      const id = parsed.nodeId || `0x${(parsed.username || "PEER").slice(0, 6).toUpperCase()}`;
      state.peers.set(normId(id), {
        nodeId: id,
        callsign: parsed.callsign,
        username: parsed.username,
        publicKeyBase64: parsed.publicKey || "",
        spkId: parsed.spkId || "",
        spkPub: parsed.spkPub || "",
        spkSig: parsed.spkSig || "",
        pairLinkSecret: parsed.pairLinkSecret || "",
        tlsCertFingerprint: parsed.tlsCertFingerprint || ""
      });
      state.activeThreadId = `dm_${id}`;
      renderPeersAndThreads();
      renderMessages();
      qrStatus.textContent = `Connected to ${parsed.callsign} (${id})`;
      qrDialog?.close();
    } else if (parsed.kind === "verify") {
      qrStatus.textContent = `Safety Number QR scanned for ${parsed.peer} (${parsed.safetyNumber.slice(0, 10)}...)`;
    } else {
      qrStatus.textContent = "Unrecognized QR format. Expected pulsemesh://join?... or @username.";
    }
  };
  const camScanner = createCameraQrScanner(qrVideo, applyParsedQr, (msg) => {
    if (qrStatus) qrStatus.textContent = msg;
  });
  document.getElementById("topQrConnectBtn")?.addEventListener("click", () => qrDialog?.showModal());
  document.getElementById("startQrCamBtn")?.addEventListener("click", async () => {
    if (qrVideo) qrVideo.hidden = false;
    await camScanner.start();
  });
  document.getElementById("copyMyInviteBtn")?.addEventListener("click", async () => {
    const spk = await ensureActiveSignedPreKey(false);
    const saved = loadConfig();
    const pairLinkSecret = saved.pairLinkSecret || (() => {
      const fresh = generatePairLinkSecretBase64();
      saveConfig({ pairLinkSecret: fresh });
      return fresh;
    })();
    const u = state.claimedUsername ? `&user=${encodeURIComponent(state.claimedUsername)}` : "";
    const k = state.pubKeyB64 ? `&pub=${encodeURIComponent(state.pubKeyB64)}` : "";
    const spkPart = spk ? `&spkid=${encodeURIComponent(spk.spkId)}&spk=${encodeURIComponent(spk.publicKeyBase64)}&spksig=${encodeURIComponent(spk.signatureBase64)}` : "";
    const wsPart = `&ws=${encodeURIComponent(pairLinkSecret)}`;
    const uri = `pulsemesh://join?id=${encodeURIComponent(state.nodeId)}&name=${encodeURIComponent(state.callsign)}${u}${k}${spkPart}${wsPart}`;
    try {
      await navigator.clipboard.writeText(uri);
      qrStatus.textContent = "Copied your PulseMesh invite URI to clipboard.";
    } catch {
      if (qrManualInput) qrManualInput.value = uri;
      qrStatus.textContent = "Invite URI placed in the input box below.";
    }
  });
  document.getElementById("applyQrUriBtn")?.addEventListener("click", () => {
    if (qrManualInput?.value) applyParsedQr(qrManualInput.value);
  });
  qrDialog?.addEventListener("close", () => {
    camScanner.stop();
    if (qrVideo) qrVideo.hidden = true;
  });

  // v2.0.0 Interactive 60-Digit Safety Number Verification Dialog
  const safetyDialog = document.getElementById("safetyNumberDialog");
  const safetyGrid = document.getElementById("safetyNumberGrid");
  const safetySub = document.getElementById("safetyPeerSubtitle");
  document.getElementById("openSafetyNumberBtn")?.addEventListener("click", async () => {
    const peerId = state.activeThreadId.startsWith("dm_") ? state.activeThreadId.slice(3) : "ALL";
    const peer = state.peers.get(normId(peerId));
    const sn = await safetyNumberFor(state.nodeId, state.pubKeyB64, peer);
    if (safetySub) {
      safetySub.textContent = sn
        ? `Compare these 12 five-digit blocks with ${peer.callsign || peerId} (the same as in the Android app).`
        : "No safety number yet, because their key is not known here. Scan the code on their phone. / " +
          "Δεν υπάρχει ακόμα αριθμός ασφαλείας, γιατί το κλειδί τους δεν είναι γνωστό εδώ. Σαρώστε τον κωδικό στο τηλέφωνό τους.";
    }
    if (safetyGrid) {
      safetyGrid.innerHTML = "";
      for (const blk of sn?.split(" ") || []) {
        const span = document.createElement("span");
        span.textContent = blk;
        safetyGrid.appendChild(span);
      }
    }
    safetyDialog?.showModal();
  });

  // v2.0.0 Global & In-Chat Message Search Filtering
  const filterDomItems = (containerId, query) => {
    const q = String(query || "").trim().toLowerCase();
    const box = document.getElementById(containerId);
    if (!box) return;
    for (const child of box.children) {
      child.hidden = Boolean(q && !child.textContent.toLowerCase().includes(q));
    }
  };
  document.getElementById("globalChatSearchInput")?.addEventListener("input", (e) => {
    filterDomItems("threadListContainer", e.target.value);
    filterDomItems("peerListContainer", e.target.value);
  });
  document.getElementById("inChatSearchInput")?.addEventListener("input", (e) => {
    filterDomItems("messageLogContainer", e.target.value);
  });

  // v2.0.0 Voice Note Recorder (MediaRecorder Opus/WebM) & Compressed Photo/File Sharing
  let activeRecorder = null;
  let recordedChunks = [];
  const voiceNoteBtn = document.getElementById("chatVoiceNoteBtn");
  voiceNoteBtn?.addEventListener("click", async () => {
    if (activeRecorder && activeRecorder.state === "recording") {
      activeRecorder.stop();
      voiceNoteBtn.textContent = "🎙";
      return;
    }
    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === "undefined") {
      appendMessage({ threadId: state.activeThreadId, sender: "System", text: "Voice note recording requires HTTPS or iOS Root CA trust.", transport: "AUDIO", isSelf: false });
      return;
    }
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      recordedChunks = [];
      activeRecorder = new MediaRecorder(stream);
      activeRecorder.ondataavailable = (ev) => { if (ev.data.size > 0) recordedChunks.push(ev.data); };
      activeRecorder.onstop = () => {
        stream.getTracks().forEach((t) => t.stop());
        const blob = new Blob(recordedChunks, { type: activeRecorder.mimeType || "audio/webm" });
        const url = URL.createObjectURL(blob);
        appendMessage({ threadId: state.activeThreadId, sender: state.callsign, text: `[Voice Note ${(blob.size / 1024).toFixed(1)} KB]`, transport: "VOICE NOTE", isSelf: true });
        const log = document.getElementById("messageLogContainer");
        if (log) {
          const audioEl = document.createElement("audio");
          audioEl.controls = true;
          audioEl.src = url;
          audioEl.style.maxWidth = "260px";
          log.appendChild(audioEl);
          log.scrollTop = log.scrollHeight;
        }
      };
      activeRecorder.start();
      voiceNoteBtn.textContent = "⏹";
    } catch (err) {
      appendMessage({ threadId: state.activeThreadId, sender: "System", text: `Mic error: ${err.message || err}`, transport: "AUDIO", isSelf: false });
    }
  });

  document.getElementById("chatMediaFileInput")?.addEventListener("change", async (e) => {
    const file = e.target.files?.[0];
    if (!file) return;
    e.target.value = "";
    appendMessage({
      threadId: state.activeThreadId,
      sender: state.callsign,
      text: `[Attachment: ${file.name} (${(file.size / 1024).toFixed(1)} KB)]`,
      transport: "FILE",
      isSelf: true
    });
    if (file.type.startsWith("image/")) {
      const imgUrl = URL.createObjectURL(file);
      const log = document.getElementById("messageLogContainer");
      if (log) {
        const img = document.createElement("img");
        img.src = imgUrl;
        img.alt = file.name;
        img.className = "msg-img";
        log.appendChild(img);
        log.scrollTop = log.scrollHeight;
      }
    }
  });

  // v2.0.0 GPX Import onto Tactical Map 2.0
  document.getElementById("mapImportGpxInput")?.addEventListener("change", async (e) => {
    const file = e.target.files?.[0];
    if (!file) return;
    e.target.value = "";
    const xml = await file.text();
    const doc = new DOMParser().parseFromString(xml, "application/xml");
    let imported = 0;
    for (const pt of doc.querySelectorAll("wpt, trkpt")) {
      const lat = parseFloat(pt.getAttribute("lat") || "");
      const lon = parseFloat(pt.getAttribute("lon") || "");
      if (Number.isFinite(lat) && Number.isFinite(lon)) {
        const name = pt.querySelector("name")?.textContent || `GPX #${imported + 1}`;
        state.waypoints.push({ lat, lon, label: name });
        imported++;
      }
    }
    mapCtrl.render();
    mapStatusPill.textContent = `Imported ${imported} GPX points from ${file.name}.`;
  });

  // v2.0.0 Encrypted Offline .pmbackup Export & Import
  const backupPassInput = document.getElementById("backupPassphraseInput");
  const backupStatusNote = document.getElementById("backupStatusNote");
  document.getElementById("exportBackupBtn")?.addEventListener("click", async () => {
    const pass = backupPassInput?.value || "";
    try {
      const env = await exportEncryptedBackup({
        operatorCallsign: state.callsign,
        nodeId: state.nodeId,
        claimedUsername: state.claimedUsername,
        ecPublicKey: state.pubKeyB64,
        ecPrivateKey: state.privKeyB64,
        meshChannel: state.passphrase
      }, pass);
      const blob = new Blob([env], { type: "text/plain;charset=utf-8" });
      const a = document.createElement("a");
      a.href = URL.createObjectURL(blob);
      a.download = `pulsemesh_${state.callsign.replace(/[^a-zA-Z0-9_-]/g, "") || "node"}.pmbackup`;
      a.click();
      if (backupStatusNote) backupStatusNote.textContent = "Exported AES-256-GCM encrypted .pmbackup.";
    } catch (err) {
      if (backupStatusNote) backupStatusNote.textContent = err.message || "Export failed.";
    }
  });
  document.getElementById("importBackupFileInput")?.addEventListener("change", async (e) => {
    const file = e.target.files?.[0];
    if (!file) return;
    e.target.value = "";
    const pass = backupPassInput?.value || "";
    try {
      const raw = await file.text();
      const restored = await importEncryptedBackup(raw, pass);
      state.callsign = restored.operatorCallsign;
      state.nodeId = restored.nodeId || state.nodeId;
      state.claimedUsername = restored.claimedUsername;
      const restoredPub = restored.ecPublicKey || restored.x25519PublicKey;
      const restoredPriv = restored.ecPrivateKey || restored.x25519PrivateKey;
      if (restoredPub && restoredPriv) {
        state.pubKeyB64 = restoredPub;
        state.privKeyB64 = restoredPriv;
        await ensureActiveSignedPreKey(true);
      }
      saveConfig({
        callsign: state.callsign,
        nodeId: state.nodeId,
        claimedUsername: state.claimedUsername,
        pubKeyB64: state.pubKeyB64,
        privKeyB64: state.privKeyB64
      });
      refreshHeaderIdentity();
      if (backupStatusNote) backupStatusNote.textContent = `Restored ${state.callsign} (${state.nodeId}) from .pmbackup.`;
    } catch (err) {
      if (backupStatusNote) backupStatusNote.textContent = `Restore failed: ${err.message || err}`;
    }
  });

  // Settings Controls (5 ThemePresets + 3-state color-scheme + Language)
  setPresetSelect?.addEventListener("change", () => applyThemePreset(setPresetSelect.value, true));
  setThemeSelect?.addEventListener("change", () => applyColorScheme(setThemeSelect.value, true));
  document.getElementById("saveSettingsBtn").addEventListener("click", () => {
    state.callsign = setCallsignInput.value.trim() || state.callsign;
    const rawPass = setPassphraseInput.value.trim();
    state.passphrase = rawPass.toLowerCase() === "pulsemesh-tactical" ? "" : rawPass;
    mapCtrl?.render?.();
    applyThemePreset(setPresetSelect?.value || "liquid-glass", true);
    applyColorScheme(setThemeSelect?.value || "system", true);
    state.lang = setLangSelect.value === "el" ? "el" : "en";
    setLanguage(state.lang);
    saveConfig({
      callsign: state.callsign,
      passphrase: state.passphrase,
      lang: state.lang
    });
    refreshHeaderIdentity();
  });

  document.getElementById("purgePeersBtn").addEventListener("click", () => {
    state.peers.clear();
    renderPeersAndThreads();
    mapCtrl.render();
  });

  // Optional (Recommended) @username Account Dialog — Explicit Sign Up vs Log In radio selection
  const accountDialog = document.getElementById("accountDialog");
  const accountAuthForm = document.getElementById("accountAuthForm");
  const modeReserveRadio = document.getElementById("modeReserveRadio");
  const modeRecoverRadio = document.getElementById("modeRecoverRadio");
  const accountUsernameInput = document.getElementById("accountUsernameInput");
  const accountSecretInput = document.getElementById("accountSecretInput");
  const accountSecretHint = document.getElementById("accountSecretHint");
  const toggleAccountSecretBtn = document.getElementById("toggleAccountSecretBtn");
  const closeAccountDialogBtn = document.getElementById("closeAccountDialogBtn");
  const accountSubmitBtn = document.getElementById("accountSubmitBtn");
  const accountStatusBox = document.getElementById("accountStatusBox");
  let accountRecoverMode = false;

  function setAccountMode(recover) {
    accountRecoverMode = Boolean(recover);
    if (modeReserveRadio) modeReserveRadio.checked = !accountRecoverMode;
    if (modeRecoverRadio) modeRecoverRadio.checked = accountRecoverMode;
    accountSecretInput.setAttribute("autocomplete", accountRecoverMode ? "current-password" : "new-password");
    accountSecretInput.setAttribute("minlength", accountRecoverMode ? "4" : "12");
    accountSecretInput.setAttribute("pattern", accountRecoverMode ? "^.{4,128}$" : "^(?!\\d+$).{12,128}$");
    if (accountSecretHint) {
      accountSecretHint.textContent = accountRecoverMode
        ? "Enter your 12+ character passphrase, legacy secret, or PMRK-... Recovery Key."
        : "Create a 12+ character non-numeric passphrase (short PINs are never used for vaults).";
    }
    accountSubmitBtn.textContent = accountRecoverMode ? t("signInSubmitBtn") : t("claimSubmitBtn");
    accountStatusBox.textContent = accountRecoverMode
      ? "Mode: Log In to an existing @username account"
      : "Mode: Sign Up for a new @username account";
  }

  function openAccountDialog() {
    setAccountMode(false);
    accountUsernameInput.value = state.claimedUsername || "";
    accountSecretInput.value = "";
    accountSecretInput.type = "password";
    if (toggleAccountSecretBtn) toggleAccountSecretBtn.textContent = "Show";
    accountDialog.showModal();
  }

  // Sync aria-invalid & aria-describedby with :user-invalid (with WeakMap fallback for older engines)
  const linkFieldError = (el, shown) => {
    const errId = el?.dataset?.error;
    if (!errId) return;
    const ids = (el.getAttribute("aria-describedby") || "").split(/\s+/).filter((id) => id && id !== errId);
    if (shown) ids.push(errId);
    if (ids.length) el.setAttribute("aria-describedby", ids.join(" "));
    else el.removeAttribute("aria-describedby");
  };
  const supportsUserInvalid = typeof CSS !== "undefined" && typeof CSS.supports === "function" && CSS.supports("selector(:user-invalid)");
  const dirtyControls = new WeakMap();
  const syncFieldValidity = (el) => {
    if (!el || !el.matches?.("input, select, textarea")) return;
    const invalid = supportsUserInvalid ? el.matches(":user-invalid") : !el.validity.valid;
    if (!supportsUserInvalid) {
      el.classList.toggle("user-invalid-fallback", invalid);
    }
    el.setAttribute("aria-invalid", invalid ? "true" : "false");
    linkFieldError(el, invalid);
  };
  accountAuthForm?.addEventListener("blur", (ev) => {
    const tEl = ev.target;
    if (!supportsUserInvalid) {
      const st = dirtyControls.get(tEl) || { dirty: false, blurred: false };
      st.blurred = true;
      dirtyControls.set(tEl, st);
      if (!st.dirty) return;
    }
    syncFieldValidity(tEl);
  }, true);
  accountAuthForm?.addEventListener("input", (ev) => {
    const tEl = ev.target;
    if (!supportsUserInvalid) {
      const st = dirtyControls.get(tEl) || { dirty: false, blurred: false };
      st.dirty = true;
      dirtyControls.set(tEl, st);
      if (!st.blurred) return;
    }
    syncFieldValidity(tEl);
  });
  accountAuthForm?.addEventListener("invalid", (ev) => {
    dirtyControls.set(ev.target, { dirty: true, blurred: true });
    syncFieldValidity(ev.target);
  }, true);

  if (toggleAccountSecretBtn) {
    toggleAccountSecretBtn.addEventListener("click", () => {
      const showing = accountSecretInput.type === "text";
      accountSecretInput.type = showing ? "password" : "text";
      toggleAccountSecretBtn.textContent = showing ? "Show" : "Hide";
      toggleAccountSecretBtn.setAttribute("aria-pressed", showing ? "false" : "true");
      toggleAccountSecretBtn.setAttribute("aria-label", showing ? "Show password" : "Hide password");
    });
  }
  if (closeAccountDialogBtn) {
    closeAccountDialogBtn.addEventListener("click", () => accountDialog.close("close"));
  }

  document.getElementById("topSetupBtn").addEventListener("click", openAccountDialog);
  document.getElementById("openAccountDialogBtn").addEventListener("click", openAccountDialog);
  modeReserveRadio?.addEventListener("change", () => {
    if (modeReserveRadio.checked) setAccountMode(false);
  });
  modeRecoverRadio?.addEventListener("change", () => {
    if (modeRecoverRadio.checked) setAccountMode(true);
  });

  accountAuthForm.addEventListener("submit", async (e) => {
    e.preventDefault();
    const uname = normalizeUsername(accountUsernameInput.value);
    const secret = accountSecretInput.value.trim();
    accountSubmitBtn.disabled = true;
    accountStatusBox.textContent = accountRecoverMode ? `Logging in as @${uname}...` : `Signing up @${uname}...`;
    try {
      if (accountRecoverMode) {
        const previousNodeId = state.nodeId;
        const { username, vault } = await recoverUsernameAccount({ username: uname, secret });
        if (vault.priv !== state.privKeyB64 || vault.pub !== state.pubKeyB64) {
          state.ratchetSessions.clear();
        }
        state.claimedUsername = username;
        state.nodeId = vault.nid;
        state.callsign = vault.dn || `@${username}`;
        state.authToken = vault.tok || "";
        state.privKeyB64 = vault.priv;
        state.pubKeyB64 = vault.pub;
        const freshSpk = await ensureActiveSignedPreKey(true);
        if (previousNodeId && normId(previousNodeId) !== normId(state.nodeId)) {
          state.peers.delete(normId(previousNodeId));
          const replacePkt = { dstNodeId: "ALL", type: "NODE_REPLACED", payload: previousNodeId, srcNodeId: state.nodeId, srcCallsign: state.callsign, senderPubKey: state.pubKeyB64 };
          sendLocalHostPacket(replacePkt);
          cfRealtime.send(replacePkt);
        }
        const keyAnnPkt = { dstNodeId: "BROADCAST", type: "KEY_ANNOUNCE", payload: buildKeyAnnouncePayload(state.pubKeyB64, freshSpk), senderPubKey: state.pubKeyB64, srcNodeId: state.nodeId, srcCallsign: state.callsign };
        sendLocalHostPacket(keyAnnPkt);
        cfRealtime.send(keyAnnPkt);
        saveConfig({
          claimedUsername: state.claimedUsername,
          nodeId: state.nodeId,
          callsign: state.callsign,
          authToken: state.authToken,
          privKeyB64: state.privKeyB64,
          pubKeyB64: state.pubKeyB64,
          vaultPassphraseV3Upgraded: secret.length >= 12 && !/^\d+$/.test(secret)
        });
        accountStatusBox.textContent = `Logged in as @${username}!`;
      } else {
        const res = await claimUsernameAccount({
          username: uname,
          pin: secret,
          nodeId: state.nodeId,
          displayName: state.callsign,
          privKeyB64: state.privKeyB64,
          pubKeyB64: state.pubKeyB64
        });
        state.claimedUsername = res.username;
        state.authToken = res.authToken;
        saveConfig({ claimedUsername: state.claimedUsername, authToken: state.authToken, vaultPassphraseV3Upgraded: true });
        accountStatusBox.textContent = `Signed up @${res.username}! Save Recovery Key: ${res.recoveryKey}`;
      }
      refreshHeaderIdentity();
      cfRealtime.connect();
      startChannelRoom().then(() => setTimeout(sendChannelPresence, 1500));
    } catch (err) {
      accountStatusBox.textContent = `Error: ${err?.message || "Request failed"}`;
    } finally {
      accountSubmitBtn.disabled = false;
    }
  });

  // VAPID Web Push controls
  const pushStatusNote = document.getElementById("pushStatusNote");
  document.getElementById("enablePushBtn").addEventListener("click", async () => {
    try {
      await enableWebPush({
        relayBase: DEFAULT_CLOUDFLARE_RELAY,
        username: state.claimedUsername,
        authToken: state.authToken
      });
      pushStatusNote.textContent = `Web Push enabled for @${state.claimedUsername} (${isStandalonePwa() ? "Standalone PWA" : "Browser"}).`;
    } catch (err) {
      pushStatusNote.textContent = err?.message || "Failed to enable Web Push.";
    }
  });
  document.getElementById("disablePushBtn").addEventListener("click", async () => {
    await disableWebPush({
      relayBase: DEFAULT_CLOUDFLARE_RELAY,
      username: state.claimedUsername,
      authToken: state.authToken
    });
    pushStatusNote.textContent = "Web Push disabled.";
  });

  renderPeersAndThreads();
  renderMessages();
  await probeAndroidHotspotHost();
  if (state.claimedUsername && state.authToken) {
    cfRealtime.connect();
    startChannelRoom().then(() => setTimeout(sendChannelPresence, 1500));
    const savedCfg = loadConfig();
    const vaultUpgradeDialog = document.getElementById("vaultUpgradeDialog");
    const vaultUpgradeForm = document.getElementById("vaultUpgradeForm");
    const vaultUpgradeInput = document.getElementById("vaultUpgradeInput");
    const vaultUpgradeStatus = document.getElementById("vaultUpgradeStatus");
    document.getElementById("vaultUpgradeLaterBtn")?.addEventListener("click", () => vaultUpgradeDialog?.close());
    vaultUpgradeForm?.addEventListener("submit", async (ev) => {
      ev.preventDefault();
      const nextPass = String(vaultUpgradeInput?.value || "").trim();
      if (vaultUpgradeStatus) vaultUpgradeStatus.textContent = "Re-encrypting PV3 vault...";
      try {
        const upRes = await updateAccountVaultPassphrase({
          relayBase: DEFAULT_CLOUDFLARE_RELAY,
          username: state.claimedUsername,
          authToken: state.authToken,
          nodeId: state.nodeId,
          displayName: state.callsign,
          privKeyB64: state.privKeyB64,
          pubKeyB64: state.pubKeyB64,
          newPassphrase: nextPass
        });
        saveConfig({ vaultPassphraseV3Upgraded: true });
        if (vaultUpgradeStatus) vaultUpgradeStatus.textContent = `Upgraded @${upRes.username}! New Recovery Key: ${upRes.recoveryKey}`;
        setTimeout(() => vaultUpgradeDialog?.close(), 1200);
      } catch (err) {
        if (vaultUpgradeStatus) vaultUpgradeStatus.textContent = `Error: ${err?.message || "Update failed"}`;
      }
    });
    // The upgrade popup is retired: existing accounts keep unlocking with their current passphrase.
    if (false && !savedCfg.vaultPassphraseV3Upgraded && vaultUpgradeDialog && !vaultUpgradeDialog.open) {
      vaultUpgradeDialog.showModal();
    }
  }
}

boot();
