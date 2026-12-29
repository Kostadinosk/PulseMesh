// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import { getLanguage, label, setLanguage, t } from "./i18n.js";
import {
  buildKeyAnnouncePayload,
  decryptChannelPayload,
  doubleRatchetEncrypt,
  ecdhSharedBits,
  encryptChannelPayload,
  generateIdentityKeyPair,
  generatePairLinkSecretBase64,
  generateSignedPreKey,
  initDoubleRatchetInitiator,
  initDoubleRatchetV3Initiator,
  verifySignedPreKey,
  effectiveChannelSecret,
  deriveHashedNtfyTopic,
  encryptInboxEnvelope,
  decryptInboxEnvelope,
  PRIVATE_SIGNAL_TYPES,
  SEALED_SIGNAL_TYPE,
  sealSignalForChannelRoom,
  openSealedSignal,
  normalizeInboxUsername
} from "./crypto/doubleRatchet.js";
import {
  DEFAULT_CLOUDFLARE_RELAY,
  claimUsernameAccount,
  createCloudflareRealtimeClient,
  lookupPublicUser,
  normalizeUsername,
  recoverUsernameAccount
} from "./net/cloudflareRealtime.js";
import { drainInbox } from "./net/inbox.js";
import {
  disableWebPush,
  enableWebPush,
  inboxPostQuery,
  isIosDevice,
  isStandalonePwa
} from "./net/webPush.js";
import { createVoiceHub } from "./voice/voiceHub.js";
import { createTacticalMapController, exportWaypointsToGpx } from "./map/tacticalMap.js";
import { safetyNumberFor } from "./crypto/safetyNumber.js";
import { exportEncryptedBackup, importEncryptedBackup } from "./crypto/encryptedBackup.js";
import { flushOutbox, noteSent, requeue, statusFromOutcome } from "./net/outbox.js";
import { correctStoredClaims, portalTakes } from "./net/sendRules.js";
import { copiesTo, inboxForm, senderFirst } from "./net/oldAddress.js";
import { createCameraQrScanner, parsePulseMeshQrUri } from "./qr/qrScanner.js";
import { buildSafeCheckInText, createWebEmergencySiren } from "./emergency/sosKit.js";
import { createOwnSos, createSosBook, ends, previewSos } from "./emergency/sosBook.js";
import { createPortalSync, placeByTime } from "./net/portalState.js";
import { createVoicePlayer, createWalkie, takesVoice } from "./voice/walkie.js";
import { takesFromChannel } from "./net/channelFilter.js";
import { repeatedChat } from "./net/repeatedChat.js";
import { createPeerKeyBook, storedJson } from "./crypto/peerKeyBook.js";
import { canonicalId, certifies, idHex, isKeyInUse, isValidPublicKey, sameId } from "./crypto/peerKeyPolicy.js";
import { checkReplacement } from "./crypto/nodeReplacement.js";
import { createSessionResetLimiter, takeSignedPreKey } from "./net/peerGate.js";
import { createContacts } from "./net/contacts.js";
import { createMoveAnnouncer } from "./net/moveAnnouncer.js";
import { openDirectMessage, openOnce } from "./net/directMessage.js";
import {
  applyDelete, applyReceipt, canonicalThreads, hasContact, hasMessages, moveChat, resendTargets, unlistedThreads, wroteTo, trimMessages
} from "./net/chatChanges.js";
import { signPacket } from "./net/signedPacket.js";
import {
  applyChange, applyHeld, asTypedText, encodeChange, isChangeText, isEditable, isSameFullId, isSignedChange,
  noteSentPayload, openHeld, parseChange, payloadHash, receiptPacketId, sealHeld, signChange
} from "./net/messageChanges.js";
import { nodeReplacedPacket, planIdentityMove, retargetOutbox } from "./net/identityMove.js";
import { refreshAccountRecord } from "./net/accountRecord.js";

const STORAGE_KEY = "pulsemesh_web_v155_state";
const PEER_KEYS_STORE_KEY = "pm_peer_keys_v1";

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
  return idHex(id);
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
    // Later, so that every other listener can still read which button closed it.
    dialog.addEventListener("close", () => setTimeout(() => { dialog.returnValue = ""; }));
  }
}

async function boot() {
  setupDialogFallbacks();
  // Without WebCrypto (a plain http page) this browser cannot encrypt anything.
  const canEncrypt = Boolean(globalThis.crypto?.subtle);

  const logoImg = document.getElementById("brandLogoImg");
  logoImg?.addEventListener("error", () => {
    if (!logoImg.dataset.fallbackApplied) {
      logoImg.dataset.fallbackApplied = "1";
      logoImg.src = "/api/icon.png";
    } else {
      logoImg.hidden = true;
    }
  });

  const saved = loadConfig();
  // Chats survive a reload: the last messages (and the unsent ones, with their already encrypted packet) are kept.
  const MSG_STORE_KEY = "pm_msgs_v1";
  function loadStoredMessages() {
    try {
      const raw = JSON.parse(localStorage.getItem(MSG_STORE_KEY) || "[]");
      return Array.isArray(raw) ? trimMessages(raw.filter((m) => m && m.packetId && m.threadId)) : [];
    } catch {
      return [];
    }
  }
  const state = {
    nodeId: saved.nodeId || "",
    moves: Array.isArray(saved.moves) ? saved.moves : [],
    // Changes that wait for their message, my changes that have not left, what was read, who proves receipts.
    heldChanges: [],
    pendingChanges: Array.isArray(saved.pendingChanges) ? saved.pendingChanges : [],
    seenChanges: new Set(saved.seenChanges || []),
    provers: new Set(saved.provers || []),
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
    messages: correctStoredClaims(loadStoredMessages(), canEncrypt),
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
      privKeyB64: state.privKeyB64,
      pubKeyB64: state.pubKeyB64,
      fingerprint: state.fingerprint
    });
  }

  // My ID is made from my key, as on Android. An older ID moves once: the new ID and the proof are saved together.
  if (globalThis.crypto?.subtle && state.pubKeyB64) {
    const plan = await planIdentityMove({
      previous: { nodeId: state.nodeId, privKeyB64: state.privKeyB64, pubKeyB64: state.pubKeyB64 },
      moves: state.moves
    });
    state.nodeId = plan.nodeId;
    state.moves = plan.moves;
  }
  state.nodeId = state.nodeId || randomNodeId();
  saveConfig({ nodeId: state.nodeId, moves: state.moves });
  canonicalThreads(state.messages);
  retargetOutbox(state.messages, state.moves, state.nodeId);

  // The held changes are read before any packet or message is handled.
  const heldReady = openHeld(saved.heldSealed, state.privKeyB64, state.pubKeyB64).then((held) => {
    state.heldChanges.push(...held);
  });
  const hasChat = (id) => hasMessages(state.messages, id);
  const keyBook = createPeerKeyBook({
    ...storedJson(localStorage, PEER_KEYS_STORE_KEY),
    hasContact: (rec) => hasContact(state.messages, rec)
  });
  const contacts = createContacts({
    book: keyBook,
    peers: state.peers,
    lookup: (name) => lookupPublicUser(DEFAULT_CLOUDFLARE_RELAY, name),
    // Usernames matter only for sending through the relay, which needs my own account.
    canLookup: () => Boolean(state.claimedUsername && state.authToken),
    hasChat: (id) => wroteTo(state.messages, id),
    hasMessages: hasChat,
    // The open chat may now have to say something about its address.
    onOldAddress: (id) => showAddressLine(`dm_${id}`),
    onRoute: (id) => {
      // What may have gone to the wrong address goes out again.
      requeue(state.messages, id, contacts.delivery(id));
      if (state.activeThreadId === `dm_${id}`) renderMessages();
      retryOutbox(id);
    }
  });
  /** The contact as the app shows it. Key, prekey and username always come from the saved record. */
  const viewPeer = contacts.view;
  for (const rec of keyBook.all()) {
    viewPeer(rec.nodeId, { callsign: rec.callsign || canonicalId(rec.nodeId) });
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
  savePushLanguage(state.lang);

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
    topIdentity.textContent = `${handle} (${state.nodeId}) • ${state.fingerprint || (canEncrypt ? "E2EE" : t("tNotEncrypted"))}`;
  }
  refreshHeaderIdentity();

  // Nothing is encrypted here then, so the badge must not say it is.
  if (!canEncrypt) {
    const [summary, details] = document.querySelectorAll("#activeThreadCryptoBadge > *");
    for (const [el, key] of [[summary, "cryptoBadgeNone"], [details, "cryptoDetailsNone"]]) {
      el.dataset.i18n = key;
      el.textContent = t(key);
    }
  }

  // Register Service Worker for offline PWA + iOS 16.4+ Web Push
  if ("serviceWorker" in navigator && location.protocol === "https:") {
    navigator.serviceWorker.register("./sw.js").catch(() => {});
  }

  // 4-Tab Navigation
  const navButtons = document.querySelectorAll(".nav-btn");
  const tabPanes = document.querySelectorAll(".tab-pane");
  let mapCtrl = null;

  const screenTitle = document.getElementById("screenTitle");

  function selectTab(tabName) {
    const titleKey = `tab${tabName[0].toUpperCase()}${tabName.slice(1)}`;
    screenTitle.dataset.i18n = titleKey;
    screenTitle.textContent = t(titleKey);
    navButtons.forEach((btn) => btn.classList.toggle("active", btn.dataset.tab === tabName));
    tabPanes.forEach((pane) => pane.classList.toggle("active", pane.id === `pane-${tabName}`));
    if (tabName === "chats") seeChat();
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
      mapStatusPill.textContent = t("droppedPin", { title: wp.title, lat: coords.lat.toFixed(4), lon: coords.lon.toFixed(4) });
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
    mapStatusPill.textContent = t("exportedGpx", { n: state.waypoints.length });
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
    const fn = pendingConfirmHandler;
    pendingConfirmHandler = null;
    if (fn && choice && choice !== "cancel") {
      fn(choice);
    }
  });

  function openConfirmModal({ title, body, localLabel, showUnsend = false, unsendLabel = t("unsendAll"), onConfirm }) {
    if (!confirmDialog) return;
    if (confirmTitleEl) confirmTitleEl.textContent = title;
    if (confirmBodyEl) confirmBodyEl.textContent = body;
    if (confirmLocalBtn) confirmLocalBtn.textContent = localLabel;
    if (confirmUnsendBtn) confirmUnsendBtn.hidden = !showUnsend;
    if (confirmUnsendBtn) confirmUnsendBtn.textContent = unsendLabel;
    pendingConfirmHandler = onConfirm;
    confirmDialog.showModal();
  }

  function promptDeleteThread(threadId, label) {
    const isPrimary = threadId === "channel_primary";
    openConfirmModal({
      title: t(isPrimary ? "clearChannelTitle" : "deleteChatTitle"),
      body: t(isPrimary ? "clearBody" : "deleteBody", { label }),
      localLabel: t(isPrimary ? "clearMessages" : "deleteChat"),
      showUnsend: false,
      onConfirm: () => {
        state.messages = state.messages.filter((m) => m.threadId !== threadId);
        if (!isPrimary) {
          drafts.delete(threadId);
          if (shownThread === threadId) {
            chatInput.value = "";
            shownThread = null;
          }
        }
        if (!isPrimary && threadId.startsWith("dm_")) {
          const peerKey = normId(threadId.slice(3));
          state.peers.delete(peerKey);
          state.ratchetSessions.delete(contacts.sessionId(peerKey));
          state.ratchetSessions.delete(peerKey);
          keyBook.forget(threadId.slice(3));
          state.activeThreadId = "channel_primary";
          closeChat();
        }
        renderPeersAndThreads();
        renderMessages();
      }
    });
  }

  document.getElementById("deleteActiveThreadBtn")?.addEventListener("click", () => {
    promptDeleteThread(state.activeThreadId, threadName(state.activeThreadId));
  });

  function sendReadReceiptsForActiveDm() {
    if (!state.activeThreadId.startsWith("dm_")) return;
    const peerId = state.activeThreadId.slice(3);
    for (const m of state.messages) {
      if (m.threadId === state.activeThreadId && !m.isSelf && !m.system && m.packetId && !m.readAckSent) {
        m.readAckSent = true;
        sendReceipt("CHAT_READ", m.packetId, peerId, m.hash, m.fromKey);
      }
    }
  }

  function renderPeersAndThreads() {
    threadListEl.textContent = "";
    peerListEl.textContent = "";
    voicePeerSelect.textContent = "";

    for (const peer of state.peers.values()) {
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
      opt.textContent = t("noPeers");
      voicePeerSelect.appendChild(opt);
    }

    renderThreadList();
    renderChatHeader();
  }

  // Chat list and open chat: presentation only.
  const appShell = document.querySelector(".app-shell");
  const chatSearchInput = document.getElementById("globalChatSearchInput");
  const inChatSearchInput = document.getElementById("inChatSearchInput");
  const chatMenu = document.getElementById("chatMenu");
  const newChatDialog = document.getElementById("newChatDialog");
  const NEARBY_MS = 5 * 60 * 1000;
  const nearbyAt = new Map();
  const AVATAR_COLORS = ["#7a4bc2", "#0b7f72", "#b4500f", "#3b62b5", "#a83267"];
  let pressTimer = null;

  const isPhone = () => appShell.clientWidth < 760;
  const chatVisible = () => !document.hidden && document.getElementById("pane-chats").classList.contains("active")
    && (!isPhone() || appShell.dataset.view === "chat");
  const onScreen = (threadId) => state.activeThreadId === threadId && chatVisible();

  /** For when the open chat comes back on screen: send its receipts and clear its count. */
  function seeChat() {
    if (chatVisible() && state.messages.some((m) => m.unread && m.threadId === state.activeThreadId)) {
      sendReadReceiptsForActiveDm();
      renderMessages();
    }
  }
  window.addEventListener("resize", seeChat);
  document.addEventListener("visibilitychange", seeChat);

  // The message box holds the draft of one chat. A chat whose ID changes keeps its draft and what is being sent.
  const chatInput = document.getElementById("chatMessageInput");
  const drafts = new Map();
  const movedThreads = new Map();
  let shownThread = "channel_primary";

  const sosAlert = document.getElementById("sosAlertDialog");
  const sosAlertList = document.getElementById("sosAlertList");
  const sosBook = createSosBook({
    load: () => {
      try {
        return JSON.parse(localStorage.getItem("pm_sos_cleared"));
      } catch {
        return null;
      }
    },
    save: (list) => {
      try {
        localStorage.setItem("pm_sos_cleared", JSON.stringify(list));
      } catch { /* full or blocked storage: it is kept until the page closes */ }
    }
  });
  const callSosNote = document.getElementById("callSosNote");

  /**
   * An SOS from someone else is shown over whatever is on screen, but never over the buttons of a call. An unproven
   * one gets its own entry and leaves the proven one under that ID as it is.
   */
  function raiseSosAlert(sos, sender, text) {
    const item = [...sosAlertList.children]
      .find((li) => li.dataset.from === sos.from && li.dataset.proven === String(sos.proven) && li.dataset.key === sos.key)
      || document.createElement("li");
    Object.assign(item.dataset, { from: sos.from, key: sos.key, proven: String(sos.proven), at: String(sos.at) });
    const who = document.createElement("b");
    who.textContent = sender;
    const what = document.createElement("div");
    what.textContent = text;
    item.replaceChildren(who, what);
    sosAlertList.appendChild(item);
    showSosAlert();
  }
  /** During a call the SOS is written into the call's own dialog, and the alert opens when the call is over. */
  function showSosAlert() {
    const inCall = document.getElementById("callDialog").open;
    const items = [...sosAlertList.children];
    const latest = items.findLast((li) => li.dataset.proven === "true") || items.at(-1);
    callSosNote.textContent = inCall && latest ? `${t("sosAlertTitle")}: ${latest.textContent}` : "";
    callSosNote.hidden = !callSosNote.textContent;
    if (!inCall && latest && !sosAlert.open) sosAlert.showModal();
  }
  sosAlert.addEventListener("close", () => {
    // Closed by the sender's clear, not by the user: there was nothing left in it.
    if (sosAlert.returnValue !== "cleared") sosAlertList.textContent = "";
    sosAlert.returnValue = "";
  });
  document.getElementById("sosAlertOpenBtn").addEventListener("click", () => {
    for (const dialog of document.querySelectorAll("dialog[open]:not(#callDialog)")) dialog.close();
    state.activeThreadId = "channel_primary";
    selectTab("chats");
    renderPeersAndThreads();
    renderMessages();
    openChat();
  });
  const isNearby = (nodeId) => Date.now() - (nearbyAt.get(normId(nodeId)) || 0) < NEARBY_MS;

  function threadName(id) {
    if (id === "channel_primary") return t("everyone");
    const nodeId = id.slice(3);
    return state.peers.get(normId(nodeId))?.callsign || nodeId;
  }

  function paintAvatar(el, id) {
    el.textContent = "";
    if (id === "channel_primary") {
      el.style.background = "#0a63c9";
      el.appendChild(document.getElementById("groupIcon").content.cloneNode(true));
      return;
    }
    let sum = 0;
    for (const ch of id) sum += ch.charCodeAt(0);
    el.style.background = AVATAR_COLORS[sum % AVATAR_COLORS.length];
    el.textContent = [...threadName(id).replace(/^(0x|@)/i, "")][0]?.toUpperCase() || "?";
    if (isNearby(id.slice(3))) el.appendChild(document.createElement("i")).title = t("nearby");
  }

  const timeOfDay = (ts) => new Date(ts).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", hour12: false });
  const listTime = (ts) => new Date(ts).toDateString() === new Date().toDateString()
    ? timeOfDay(ts)
    : new Date(ts).toLocaleDateString([], { day: "numeric", month: "short" });

  const channelNote = () => t(!state.passphrase ? "everyoneNote" : canEncrypt ? "everyoneKeyNote" : "cannotEncrypt");

  function renderThreadList() {
    clearTimeout(pressTimer);
    threadListEl.textContent = "";
    const last = new Map();
    for (const m of state.messages) last.set(m.threadId, m);
    const ids = [...state.peers.values()].map((peer) => `dm_${peer.nodeId}`);
    ids.push(...unlistedThreads(state.messages, ["channel_primary", ...ids]));
    ids.sort((a, b) => (last.get(b)?.ts || 0) - (last.get(a)?.ts || 0));

    for (const id of ["channel_primary", ...ids]) {
      const m = last.get(id);
      const unread = state.messages.filter((x) => x.unread && x.threadId === id).length;
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = `thread-item thread-btn${state.activeThreadId === id ? " active" : ""}`;
      btn.dataset.threadId = id;

      const avatar = document.createElement("span");
      avatar.className = "av";
      avatar.setAttribute("aria-hidden", "true");
      paintAvatar(avatar, id);
      const middle = document.createElement("span");
      middle.className = "thread-text";
      const name = document.createElement("b");
      name.textContent = threadName(id);
      const preview = document.createElement("span");
      // An SOS stays on its row until it has been seen, also when newer messages follow it.
      const sos = previewSos(state.messages.filter((x) => x.threadId === id && x.sos && x.unread)) || (m?.sos ? m : null);
      preview.textContent = sos ? `${sos.sender}: ${sos.text}` : id === "channel_primary" ? channelNote() : m?.unsent ? t("unsentMessage") : m?.text || t("noMessages");
      if (sos) preview.className = "sos";
      middle.append(name, preview);
      const when = document.createElement("span");
      when.className = "thread-time";
      when.textContent = sos ? listTime(sos.ts) : m && id !== "channel_primary" ? listTime(m.ts) : "";
      btn.append(avatar, middle, when);
      if (unread) {
        const badge = document.createElement("em");
        badge.textContent = unread;
        const words = document.createElement("span");
        words.className = "sr-only";
        words.textContent = ` ${t("unreadMessages")}`;
        badge.appendChild(words);
        when.appendChild(badge);
      }

      btn.addEventListener("click", () => {
        state.activeThreadId = id;
        renderPeersAndThreads();
        renderMessages();
        openChat();
      });
      btn.addEventListener("contextmenu", (ev) => {
        ev.preventDefault();
        promptDeleteThread(id, threadName(id));
      });
      btn.addEventListener("pointerdown", () => {
        pressTimer = setTimeout(() => promptDeleteThread(id, threadName(id)), 550);
      });
      for (const type of ["pointerup", "pointercancel", "pointerleave"]) {
        btn.addEventListener(type, () => clearTimeout(pressTimer));
      }
      threadListEl.appendChild(btn);
    }
    filterDomItems("threadListContainer", chatSearchInput.value);
    const navUnread = document.getElementById("navUnread");
    const total = state.messages.filter((x) => x.unread).length;
    navUnread.textContent = total || "";
    navUnread.hidden = !total;
  }

  function renderChatHeader() {
    const id = state.activeThreadId;
    const isChannel = id === "channel_primary";
    const peer = isChannel ? null : state.peers.get(normId(id.slice(3)));
    if (shownThread !== id) {
      if (shownThread) drafts.set(shownThread, chatInput.value);
      chatInput.value = drafts.get(id) || "";
      inChatSearchInput.value = "";
      inChatSearchInput.hidden = true;
      shownThread = id;
      document.getElementById("composerNote").hidden = true;
    }
    const nodeId = isChannel ? "" : id.slice(3);
    const username = peer?.username ? `@${peer.username}` : "";
    document.getElementById("chatPeerInfo").textContent = [username, nodeId].filter(Boolean).join(" \u00b7 ");
    document.getElementById("chatPeerInfo").hidden = isChannel;
    activeThreadTitleEl.textContent = threadName(id);
    paintAvatar(document.getElementById("chatAvatar"), id);
    document.getElementById("chatStatusLine").textContent = [
      nodeId && isNearby(nodeId) ? t("nearby") : "",
      username,
      nodeId !== threadName(id) ? nodeId : ""
    ].filter(Boolean).join(" \u00b7 ");
    document.getElementById("chatNote").textContent = isChannel
      ? channelNote()
      : t("onlyYouNote").replace("{name}", () => threadName(id));
    document.getElementById("chatCallBtn").hidden = !peer;
    document.getElementById("deleteActiveThreadBtn").textContent = t(isChannel ? "clearMessages" : "deleteChat");
  }

  function openChat() {
    if (newChatDialog.open) newChatDialog.close();
    if (!document.hidden) sendReadReceiptsForActiveDm();
    if (!isPhone() || appShell.dataset.view === "chat") return;
    appShell.dataset.view = "chat";
    if (!history.state?.pmChat) history.pushState({ pmChat: true }, "");
    renderMessages();
    document.getElementById("chatBackBtn").focus();
  }

  function showList() {
    delete appShell.dataset.view;
    if (chatMenu.matches?.(":popover-open")) chatMenu.hidePopover();
    threadListEl.querySelector(".active")?.focus({ preventScroll: true });
  }

  function closeChat() {
    if (history.state?.pmChat) history.back();
    showList();
  }

  if (history.state?.pmChat) history.replaceState(null, "");
  window.addEventListener("popstate", () => {
    if (!history.state?.pmChat) return showList();
    appShell.dataset.view = "chat";
    seeChat();
  });
  document.getElementById("chatBackBtn").addEventListener("click", closeChat);
  document.getElementById("newChatBtn").addEventListener("click", () => newChatDialog.showModal());
  document.getElementById("newChatQrBtn").addEventListener("click", () => {
    newChatDialog.close();
    document.getElementById("qrConnectDialog").showModal();
  });
  document.getElementById("chatSosBtn").addEventListener("click", () => document.getElementById("topSosBtn").click());
  document.getElementById("chatCallBtn").addEventListener("click", () => {
    voicePeerSelect.value = state.peers.get(normId(state.activeThreadId.slice(3)))?.nodeId || "";
    if (voicePeerSelect.value) document.getElementById("startWebRtcCallBtn").click();
  });
  chatMenu.addEventListener("click", (e) => {
    if (e.target.closest("button")) chatMenu.hidePopover?.();
  });
  document.getElementById("chatSearchToggleBtn").addEventListener("click", () => {
    inChatSearchInput.hidden = !inChatSearchInput.hidden;
    if (inChatSearchInput.hidden) {
      inChatSearchInput.value = "";
      filterDomItems("messageLogContainer", "");
    } else {
      inChatSearchInput.focus();
    }
  });

  let persistTimer = 0;
  function persistMessages() {
    clearTimeout(persistTimer);
    persistTimer = setTimeout(() => {
      try {
        localStorage.setItem(MSG_STORE_KEY, JSON.stringify(state.messages));
      } catch {
        // Storage full or blocked: chats stay in memory for this visit.
      }
    }, 400);
  }

  /** Says at the end of the open chat why nothing can be sent from it, or that messages may not arrive yet. */
  async function showAddressLine(threadId) {
    if (state.activeThreadId !== threadId) return;
    const peerId = threadId.startsWith("dm_") ? threadId.slice(3) : "";
    const textKey = peerId ? await contacts.addressLine(peerId) : "";
    const hint = textKey === "oldAddress" ? `@${await contacts.oldAddressHint(peerId)}` : "";
    if (state.activeThreadId !== threadId) return;
    messageLogEl.querySelectorAll(".old-address").forEach((el) => el.remove());
    if (!textKey) return;
    const name = hint || state.peers.get(normId(peerId))?.callsign || peerId;
    const line = document.createElement("div");
    line.className = "msg-bubble old-address";
    line.textContent = t(textKey).replace("{name}", () => name);
    messageLogEl.appendChild(line);
  }

  function renderMessages() {
    for (const m of state.messages) if (m.unread && onScreen(m.threadId)) delete m.unread;
    persistMessages();
    messageLogEl.textContent = "";
    const filtered = state.messages.filter((m) => m.threadId === state.activeThreadId);
    for (const m of filtered) {
      const bubble = document.createElement("div");
      bubble.className = `msg-bubble${m.isSelf ? " self" : ""}`;
      bubble.tabIndex = 0;

      // A private chat needs no names on its bubbles. Notices, and what was not sent forward secret, still say so.
      const isNotice = m.system || m.sender === "System" || m.sender === "Security";
      const named = isNotice || (!m.isSelf && m.threadId === "channel_primary");
      const note = isNotice || /legacy|NOT ENCRYPTED/i.test(m.transport) ? label(m.transport) : "";
      const meta = document.createElement("div");
      meta.className = "msg-meta";
      meta.title = label(m.transport);
      meta.textContent = [timeOfDay(m.ts), note, m.isSelf && m.deliveryStatus ? label(m.deliveryStatus.toLowerCase()) : ""].filter(Boolean).join(" \u00b7 ");

      const delBtn = document.createElement("button");
      delBtn.type = "button";
      delBtn.className = "btn msg-del";
      delBtn.setAttribute("aria-label", t("delOrUnsend"));
      const trashIcon = document.createElement("span");
      trashIcon.setAttribute("aria-hidden", "true");
      trashIcon.textContent = "🗑";
      delBtn.appendChild(trashIcon);
      delBtn.addEventListener("click", () => {
        openConfirmModal({
          title: t("delMsgTitle"),
          // In the public channel older versions keep the message, so nothing promises that it goes.
          body: t(!m.isSelf ? "delMsgOther" : m.threadId.startsWith("dm_") ? "delMsgSelf" : "delMsgSelfPublic"),
          unsendLabel: t(m.threadId.startsWith("dm_") ? "unsendAll" : "unsendUpdated"),
          localLabel: t("deleteForMe"),
          showUnsend: Boolean(m.isSelf && m.packetId && !m.system && !m.unsent),
          onConfirm: (choice) => {
            if (choice === "unsend_all" && m.packetId) unsendMessage(m);
            else state.messages = state.messages.filter((x) => x !== m);
            renderMessages();
          }
        });
      });

      if (named) {
        const sender = document.createElement("div");
        sender.className = "msg-sender";
        sender.textContent = label(m.sender);
        bubble.appendChild(sender);
      }
      const body = document.createElement("div");
      body.textContent = m.unsent ? t("unsentMessage") : m.text;
      if (m.editedAt && !m.unsent) meta.textContent += ` \u00b7 ${t("edited")}`;
      bubble.append(body);
      const reactions = Object.entries(m.reactions || {}).filter(([, who]) => who.length);
      if (reactions.length) {
        const line = document.createElement("div");
        line.textContent = reactions.map(([emoji, who]) => `${emoji} ${who.length}`).join("  ");
        bubble.append(line);
      }
      bubble.append(meta, delBtn);
      // In the public channel an edit would go out unencrypted, so only private chats have it.
      if (m.isSelf && m.packetId && m.threadId.startsWith("dm_") && isEditable(m)) {
        const editBtn = document.createElement("button");
        editBtn.type = "button";
        editBtn.className = "btn msg-edit";
        editBtn.textContent = t("editMsg");
        editBtn.addEventListener("click", () => openEditDialog(m));
        bubble.append(editBtn);
      }
      messageLogEl.appendChild(bubble);
    }
    messageLogEl.scrollTop = messageLogEl.scrollHeight;
    showAddressLine(state.activeThreadId);
    renderThreadList();
    renderChatHeader();
  }

  function appendMessage({
    packetId = `web_${Date.now()}_${Math.floor(Math.random() * 9999)}`,
    threadId = "channel_primary",
    sender,
    text,
    transport = "MESH",
    isSelf = false,
    deliveryStatus = isSelf ? "SENT" : "",
    fromKey = "",
    wire = "",
    system = false,
    unread = false,
    sos = false,
    sosFrom = "",
    sosAt = 0,
    sosConfirmed = false,
    sosKey = "",
    sosId = "",
    from = "",
    ts = 0,
    hash = ""
  }) {
    const msg = { packetId, threadId, sender, text, transport, isSelf, deliveryStatus, ts: ts || Date.now() };
    if (from) msg.from = from;
    if (fromKey) msg.fromKey = fromKey;
    if (wire) msg.wire = wire;
    if (system) msg.system = true;
    if (unread) msg.unread = true;
    if (sos) Object.assign(msg, { sos: true, sosFrom, sosAt, sosConfirmed, sosKey, sosId });
    if (hash) msg.hash = hash;
    applyHeld(msg, state.heldChanges);
    saveHeld();
    if (ts) placeByTime(state.messages, msg);
    else state.messages.push(msg);
    trimMessages(state.messages);
    renderMessages();
    return msg;
  }

  // Local Android Hotspot Transport (/api/info, /api/register, /api/send, /ws, /api/apk/info)
  let localWs = null;
  let localWsAuthed = false;
  let portalAuthToken = "";
  // Hotspots share one address, so what is kept per phone goes by its node ID.
  let portalHostId = "";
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

  /** The packet, addressed to each ID that the contact it is for may run under. */
  function copiesOf(pkt) {
    const dst = String(pkt.dstNodeId || "ALL");
    if (/^(ALL|BROADCAST)$/i.test(dst)) return [{ copy: pkt, beside: "" }];
    return copiesTo(pkt, contacts.delivery(dst).destinations);
  }

  async function sendLocalHostPacket(pkt) {
    if (!state.isLocalHost || !portalAuthToken || !(await contacts.mayWrite(pkt.dstNodeId))) return false;
    const sent = [];
    for (const { copy } of copiesOf(pkt)) sent.push(await sendToPortal(copy));
    return sent.some(Boolean);
  }

  function portalSosKey() {
    let key = localStorage.getItem("pm_sos_key");
    if (!key) {
      key = crypto.getRandomValues(new Uint32Array(4)).join("-");
      localStorage.setItem("pm_sos_key", key);
    }
    return key;
  }

  async function sendToPortal(pkt) {
    if (!portalTakes(pkt)) return false;
    const body = {
      ...(pkt.packetId ? { packetId: pkt.packetId } : {}),
      srcNodeId: state.nodeId,
      srcCallsign: state.callsign,
      // Tells this browser's SOS from another's when the phone has no ID for either.
      sosKey: portalSosKey(),
      dstNodeId: pkt.dstNodeId || "ALL",
      type: pkt.type || "CHAT",
      payload: pkt.payload || "",
      lat: pkt.lat ?? state.userLat,
      lng: pkt.lng ?? state.userLon,
      timestamp: Date.now()
    };
    // Only a request gets an answer, so only sound, which must keep its order, goes by the WebSocket.
    if (body.type === "VOICE" && localWs && localWs.readyState === WebSocket.OPEN && localWsAuthed) {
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
    "RTC_OFFER", "RTC_ANSWER", "RTC_ICE", "CALL_END", "CALL_RING", "CALL_ACCEPT", "CALL_ACCEPT_ACK", "CALL_RINGING",
    "CALL_DECLINE", "CALL_BUSY", "WEBRTC_SIGNAL"
  ]);

  const maySessionReset = createSessionResetLimiter();
  const mayAskResync = createSessionResetLimiter(1200);
  const saidNotices = new Set();
  const NOTICE_TEXT = { changed: "keyChanged", waiting: "keyWaiting", refused: "keyRefused" };

  function systemLine(peerId, textKey, transport = "SECURITY") {
    const peer = state.peers.get(normId(peerId));
    const name = peer?.callsign || peerId;
    appendMessage({
      threadId: `dm_${peer?.nodeId || peerId}`,
      sender: "Security",
      text: t(textKey).replace("{name}", () => name),
      transport,
      system: true,
      unread: !onScreen(`dm_${peer?.nodeId || peerId}`)
    });
  }

  /** Says in the contact's chat, once, what happened to a key. */
  function keyNotice(peerId, notice) {
    if (!notice) return;
    const once = `${normId(peerId)}:${notice}:${notice === "changed" ? keyBook.get(peerId)?.key : ""}`;
    if (saidNotices.has(once)) return;
    saidNotices.add(once);
    systemLine(peerId, NOTICE_TEXT[notice]);
  }

  /** True if a packet's destination is this browser, under its ID or one it had before. */
  function isForMe(dst) {
    return Boolean(dst) && (sameId(dst, state.nodeId) || state.moves.some((m) => sameId(dst, m.from)));
  }

  // A contact hears of my earlier ID before anything else I write: once a chat exists under my new ID, their app
  // keeps it apart from the old one.
  const announcer = createMoveAnnouncer({
    getMoves: () => state.moves,
    save: () => saveConfig({ moves: state.moves }),
    send: (pkt) => cfRealtime.sendRouted(pkt),
    me: () => ({ nodeId: state.nodeId, callsign: state.callsign, pubKeyB64: state.pubKeyB64 })
  });

  function sendResync(srcId, pkt) {
    const failedId = String(pkt.packetId || pkt.id || "");
    if (!mayAskResync(`${normId(srcId)}:${failedId}`)) return;
    const resync = {
      dstNodeId: srcId,
      type: "KEY_RESYNC",
      payload: failedId,
      senderPubKey: state.pubKeyB64,
      srcNodeId: state.nodeId,
      srcCallsign: state.callsign
    };
    sendLocalHostPacket(resync);
    cfRealtime.send(resync);
  }

  /** Sends my last unconfirmed messages again in a new session, encrypted to the contact's known key. */
  async function resendAfterResync(srcId, failedId) {
    const peer = state.peers.get(normId(srcId));
    if (!peer?.publicKeyBase64 || !state.privKeyB64 || !(await contacts.mayWrite(peer.nodeId))) return;
    const targets = await resendTargets(state.messages, peer.nodeId, peer.publicKeyBase64, failedId);
    for (const orig of targets) {
      const root = await ecdhSharedBits(state.privKeyB64, peer.publicKeyBase64);
      const freshSess = await initDoubleRatchetInitiator(normId(srcId), root, peer.publicKeyBase64);
      const enc = await doubleRatchetEncrypt(freshSess, orig.text);
      await noteSentPayload(orig, enc.payload);
      // Receipts are now checked with the key it was written to last.
      orig.toKey = peer.publicKeyBase64;
      state.ratchetSessions.set(contacts.sessionId(srcId), enc.session);
      const resendPkt = {
        packetId: orig.packetId,
        dstNodeId: peer.nodeId,
        type: "E2EE_DM",
        payload: enc.payload,
        senderPubKey: state.pubKeyB64,
        srcNodeId: state.nodeId,
        srcCallsign: state.callsign
      };
      await announcer.before(peer.nodeId);
      sendLocalHostPacket(resendPkt);
      cfRealtime.send(resendPkt);
    }
  }

  /** NODE_REPLACED: the contact had another ID. Only a proof by the old key moves the chat. */
  async function handleNodeReplaced(pkt) {
    const move = await checkReplacement(pkt, keyBook, state.nodeId);
    if (!move) return;
    // A new ID that already has a life of its own stays apart, so that nobody can push a chat into it.
    if (hasChat(move.newId) || keyBook.get(move.newId)?.verified) return;
    const before = state.peers.get(normId(move.oldId));
    const hadChat = hasChat(move.oldId);
    const next = state.peers.get(normId(move.newId));
    const newId = canonicalId(move.newId);
    const oldKey = keyBook.get(move.oldId)?.key || "";
    keyBook.move(move.oldId, move.newId, move.timestamp);
    moveChat(state.messages, move.oldId, newId, { oldKey, newKey: keyBook.get(newId)?.key || "" });
    state.peers.delete(normId(move.oldId));
    state.ratchetSessions.delete(normId(move.oldId));
    state.ratchetSessions.delete(normId(move.newId));
    const peer = viewPeer(newId, { callsign: next?.callsign || before?.callsign || newId });
    if (state.activeThreadId.startsWith("dm_") && normId(state.activeThreadId.slice(3)) === normId(move.oldId)) {
      state.activeThreadId = `dm_${newId}`;
      activeThreadTitleEl.textContent = `DM: ${peer.callsign || newId}`;
    }
    const oldThread = `dm_${canonicalId(move.oldId)}`;
    movedThreads.set(oldThread, `dm_${newId}`);
    if (drafts.has(oldThread)) drafts.set(`dm_${newId}`, drafts.get(oldThread));
    if (shownThread === oldThread) shownThread = `dm_${newId}`;
    if (hadChat) systemLine(newId, move.sameKey ? "chatMoved" : "chatMovedNewKey", "KEY MOVED");
    renderPeersAndThreads();
    renderMessages();
    mapCtrl.render();
  }

  async function handleIncomingWirePacket(pkt, transportHint = "LOCAL WS") {
    if (!pkt || !pkt.type) return;
    await heldReady;
    // Signatures cover the source ID as it was written; everything is stored under its one spelling.
    const rawSrc = String(pkt.srcNodeId || pkt.srcId || "").trim();
    const signedPkt = { ...pkt, srcNodeId: rawSrc };
    // Whose packet it is. For a contact that uses an old address this becomes the ID of its key.
    let srcId = rawSrc && normId(rawSrc) !== "0000" ? canonicalId(rawSrc) : "0x0000";
    if (normId(srcId) === normId(state.nodeId)) return;
    if (state.pubKeyB64 && (pkt.senderPubKey || pkt.pk) === state.pubKeyB64) return;
    const isVoice = VOICE_SIGNAL_TYPES.has(pkt.type);
    if (isVoice && srcId === "0x0000") return;

    // What this packet may do to the contact is decided before anything changes.
    let gate = { trusted: false, signed: false, confirmed: false, decision: null, notice: "" };
    let received = null;
    let keysBefore = null;
    if (srcId !== "0x0000") {
      const knewThem = state.peers.has(normId(srcId));
      // Whether a ring is from a stranger depends on the keys held before it: the ring brings one itself.
      if (pkt.type === "CALL_RING") keysBefore = new Set(keyBook.all().map((r) => r.key));
      received = await contacts.receive(signedPkt);
      gate = received.gate;
      srcId = received.id;
      if (gate.notice === "changed") state.ratchetSessions.delete(received.sessionId);
      // A direct message can still prove a new key by opening with it, so its notice waits for that.
      if (pkt.type !== "E2EE_DM" && knewThem) keyNotice(srcId, gate.notice);
      if (gate.drop) return;

      received.confirming.then(() => renderPeersAndThreads());
      renderPeersAndThreads();
      mapCtrl.render();
      if (gate.trusted && (pkt.type === "HEARTBEAT" || pkt.type === "KEY_ANNOUNCE")) {
        const toTell = keyBook.get(srcId) || hasChat(srcId) ? announcer.heard(srcId) : Promise.resolve();
        toTell.finally(() => retryOutbox(srcId));
      }
    }
    const refused = gate.decision === "REJECT" || gate.decision === "HOLD_PENDING";
    // For the green dot: heard directly over the hotspot, not through the internet.
    if (transportHint === "HOTSPOT WS" && srcId !== "0x0000" && !refused) nearbyAt.set(normId(srcId), Date.now());

    if (isVoice) {
      // The signature covers the source ID as it was written, so the packet goes on as it was signed.
      if (!refused) voiceHub.handleSignal(srcId, signedPkt, Boolean(keysBefore?.has(keyBook.get(srcId)?.key)));
      return;
    }

    if (pkt.type === "SOS_CLEAR") {
      const clear = {
        srcId, timestamp: Number(pkt.timestamp ?? pkt.ts) || Date.now(), confirmed: gate.confirmed,
        key: gate.proofKey || "", certified: Boolean(gate.proofKey) && (await certifies(srcId, gate.proofKey))
      };
      const ended = sosBook.clear(state.messages, clear);
      const shown = [...sosAlertList.children].filter((li) =>
        ends(clear, { from: li.dataset.from, key: li.dataset.key, at: Number(li.dataset.at) }));
      if (!ended.length && !shown.length) return;
      for (const li of shown) li.remove();
      if (!sosAlertList.children.length && sosAlert.open) sosAlert.close("cleared");
      showSosAlert();
      appendMessage({
        packetId: pkt.packetId || undefined,
        sender: pkt.srcCallsign || srcId,
        text: String(pkt.payload || ""),
        transport: transportHint,
        unread: !onScreen("channel_primary")
      });
      renderPeersAndThreads();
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
      if (srcId !== "0x0000" && isKeyInUse(gate.decision)) {
        await takeSignedPreKey(signedPkt, keyBook, srcId);
        viewPeer(srcId);
      }
      return;
    }

    if (pkt.type === "KEY_RESYNC") {
      // Someone with another key cannot read what is encrypted for the contact, and must not end its session.
      if (refused || srcId === "0x0000" || !maySessionReset(normId(srcId))) return;
      state.ratchetSessions.delete(contacts.sessionId(srcId));
      await resendAfterResync(srcId, String(pkt.payload || "").trim());
      return;
    }

    if (pkt.type === "NODE_REPLACED") {
      await handleNodeReplaced(signedPkt);
      return;
    }

    if (pkt.type === "CHAT_ACK" || pkt.type === "CHAT_READ") {
      const proofs = { myPrivB64: state.privKeyB64, provers: state.provers };
      const confirmed = await applyReceipt(state.messages, signedPkt, keyBook.get(srcId)?.key || "", srcId, proofs);
      saveConfig({ provers: [...state.provers] });
      if (confirmed) {
        if (normId(pkt.dstNodeId) === normId(state.nodeId)) announcer.answered(srcId);
        renderMessages();
      }
      return;
    }

    if (pkt.type === "MSG_CHANGE") {
      if (!refused) await handleMessageChange(signedPkt, { srcId, received, gate });
      return;
    }

    if (pkt.type === "CHAT_DELETE") {
      const snapshot = state.messages.slice();
      const kept = new Set(await applyDelete(snapshot, signedPkt, srcId));
      const removed = new Set(snapshot.filter((m) => !kept.has(m)));
      if (removed.size) {
        state.messages = state.messages.filter((m) => !removed.has(m));
        renderMessages();
      }
      return;
    }

    let text = String(pkt.payload || "");
    let threadId = "channel_primary";
    let wire = "";
    let again = null;
    let fromKey = gate.signed ? keyBook.get(srcId)?.key || "" : "";
    if (pkt.type === "E2EE_DM") {
      if (srcId === "0x0000") return;
      const opened = await openOnce(signedPkt, {
        messages: () => state.messages,
        book: keyBook,
        sessions: state.ratchetSessions,
        sessionId: received.sessionId,
        altSessionId: received.altSessionId,
        via: received.via,
        myPrivB64: state.privKeyB64,
        myPubB64: state.pubKeyB64,
        resolveSpk: resolveLocalSpkById
      });
      if (opened.ignore) return;
      if (opened.failed) {
        keyNotice(srcId, gate.notice);
        // A different key of a verified contact waits for the user. Nothing is answered until then.
        if (keyBook.get(srcId)?.pending) return;
        if (!refused && maySessionReset(normId(srcId))) state.ratchetSessions.delete(received.sessionId);
        sendResync(srcId, pkt);
        return;
      }
      if (opened.again && !opened.text) {
        confirmDirectMessage(pkt.packetId, opened.again.threadId, await payloadHash(pkt.payload), opened.again.fromKey);
        return;
      }
      text = opened.text;
      wire = opened.wire;
      again = opened.again;
      fromKey = opened.key;
      const from = await contacts.opened(signedPkt, opened.key);
      srcId = from.id;
      from.confirming.then(() => renderPeersAndThreads());
      if (normId(pkt.dstNodeId) === normId(state.nodeId)) announcer.answered(srcId);
      const peer = viewPeer(srcId, { callsign: state.peers.get(normId(srcId))?.callsign || pkt.srcCallsign || srcId });
      threadId = `dm_${peer.nodeId}`;
      keyNotice(srcId, opened.notice || (gate.notice === "changed" ? "changed" : ""));
      renderPeersAndThreads();
      if (opened.legacy) transportHint = `${transportHint} \u2022 legacy, no forward secrecy`;
    } else if (text.startsWith("PM3:") || text.startsWith("PM2:")) {
      const dec = await decryptChannelPayload(text, state.passphrase);
      text = dec || "[Channel Decryption Failed]";
    }

    // The text of a change is never a message, whatever packet carried it.
    if (isChangeText(text)) return;

    if (pkt.type === "CHAT" || pkt.type === "E2EE_DM" || pkt.type === "SOS") {
      // An SOS is always shown. If it is not signed by the key known for its ID, it says so.
      if (pkt.type === "SOS" && !gate.confirmed) text = `${text} ${t("sosUnconfirmed")}`;
      const inPktId = pkt.packetId || `rx_${Date.now()}`;
      const sentAt = Number(pkt.timestamp ?? pkt.ts) || Date.now();
      if (pkt.type === "SOS") {
        if (!sosBook.receive({ srcId, packetId: pkt.packetId, payload: pkt.payload || "", confirmed: gate.confirmed, timestamp: sentAt })) return;
        raiseSosAlert({ from: srcId, key: gate.proofKey || "", proven: gate.confirmed, at: sentAt }, pkt.srcCallsign || srcId, text);
      }
      const sender = pkt.srcCallsign || srcId;
      // Nothing of a second copy replaces what is shown: a chat packet is not signed.
      if (pkt.type === "CHAT" && repeatedChat(state.messages, { packetId: pkt.packetId, threadId, from: srcId, sender }, normId)) return;
      const hash = pkt.type === "E2EE_DM" ? await payloadHash(pkt.payload) : "";
      // A second copy of an unsent or edited channel message does not bring the old text back.
      const changedBefore = threadId === "channel_primary" && state.messages.some((m) =>
        m.threadId === threadId && m.packetId === inPktId && isSameFullId(m.from, srcId) && (m.unsent || m.editedAt));
      if (!again && !changedBefore) appendMessage({
        from: threadId === "channel_primary" && srcId !== "0x0000" ? srcId : "",
        hash,
        sos: pkt.type === "SOS",
        sosFrom: srcId,
        sosAt: sentAt,
        sosConfirmed: gate.confirmed,
        sosKey: gate.proofKey || "",
        sosId: pkt.packetId || "",
        packetId: inPktId,
        threadId,
        sender,
        text,
        transport: transportHint,
        isSelf: false,
        fromKey,
        wire,
        unread: !onScreen(threadId)
      });
      if (pkt.type === "E2EE_DM" && pkt.packetId) confirmDirectMessage(pkt.packetId, threadId, hash, fromKey);
    }
  }

  /** The receipts for a direct message, also for one that arrives again: its first receipt may be lost. */
  function confirmDirectMessage(packetId, threadId, hash, key) {
    // Read only if it is on screen: on a phone the open chat can be behind the list.
    for (const type of onScreen(threadId) ? ["CHAT_ACK", "CHAT_READ"] : ["CHAT_ACK"]) {
      sendReceipt(type, packetId, threadId.slice(3), hash, key);
    }
  }

  /** `hash` and `key`: of the payload that was opened, and of its sender. Without them the receipt has no proof. */
  async function sendReceipt(type, ackedId, dstNodeId, hash, key) {
    const packetId = await receiptPacketId({
      type, ackedId, me: state.nodeId, hash, myPrivB64: state.privKeyB64, peerPubB64: key
    });
    const receipt = { packetId, dstNodeId, type, payload: ackedId, srcNodeId: state.nodeId, srcCallsign: state.callsign };
    sendLocalHostPacket(receipt);
    cfRealtime.send(receipt);
  }

  /** MSG_CHANGE: an edit, unsend or reaction, in a private chat or the public channel. */
  async function handleMessageChange(pkt, { srcId, received, gate }) {
    if (srcId === "0x0000") return;
    let payload = String(pkt.payload || "");
    let from;
    let change;
    if (/^(ALL|BROADCAST)$/i.test(String(pkt.dstNodeId || ""))) {
      if (/^PM[23]:/.test(payload)) payload = (await decryptChannelPayload(payload, state.passphrase)) || "";
      change = parseChange(payload);
      // Reactions in the public channel count only as the clear REACTION packet.
      if (!change || change.op === "react" || !(await isSignedChange(change, "ALL", pkt.srcNodeId))) return;
      from = { thread: "channel_primary", id: change.by, contact: isContact(change.by) };
    } else {
      const seen = await payloadHash(payload);
      if (!isForMe(pkt.dstNodeId) || state.seenChanges.has(seen)) return;
      const opened = await openDirectMessage(pkt, {
        book: keyBook,
        sessions: state.ratchetSessions,
        sessionId: received.sessionId,
        altSessionId: received.altSessionId,
        via: received.via,
        myPrivB64: state.privKeyB64,
        myPubB64: state.pubKeyB64,
        resolveSpk: resolveLocalSpkById
      });
      // Nothing is answered to one that does not open: a copy sent again must not end the session.
      change = opened.text ? parseChange(opened.text) : null;
      if (!change) return;
      state.seenChanges.add(seen);
      if (state.seenChanges.size > 200) state.seenChanges.delete(state.seenChanges.values().next().value);
      const contact = await contacts.opened(pkt, opened.key);
      keyNotice(contact.id, opened.notice || (gate.notice === "changed" ? "changed" : ""));
      const peer = viewPeer(contact.id, { callsign: state.peers.get(normId(contact.id))?.callsign || pkt.srcCallsign || contact.id });
      from = { thread: `dm_${peer.nodeId}`, id: contact.id, key: opened.key, contact: isContact(contact.id) };
    }
    const changed = applyChange(state.messages, state.heldChanges, change, from);
    saveHeld();
    saveConfig({ seenChanges: [...state.seenChanges] });
    if (changed) renderMessages();
  }

  /** Someone the user wrote to or verified. */
  const isContact = (id) => wroteTo(state.messages, canonicalId(id)) || Boolean(keyBook.get(id)?.verified);

  let heldSaved = "";
  let heldSaving = null;
  function saveHeld() {
    heldSaving = (heldSaving || heldReady).then(async () => {
      const now = `${state.pubKeyB64}|${JSON.stringify(state.heldChanges)}`;
      if (now === heldSaved) return;
      saveConfig({ heldSealed: await sealHeld(state.heldChanges, state.privKeyB64, state.pubKeyB64) });
      heldSaved = now;
    });
  }

  /** Edits or unsends my message. On the hotspot page, only if the change went out: otherwise it says so. */
  async function changeMessage(m, op, patch) {
    if (state.isLocalHost) {
      // An old text does not follow a new key.
      const newKey = op === "edit" && m.toKey && m.toKey !== state.peers.get(normId(m.threadId.slice(3)))?.publicKeyBase64;
      const pending = { thread: m.threadId, target: m.packetId, op, at: Date.now() };
      if (newKey || !(await sendChange(pending, { ...m, ...patch }).catch(() => false))) {
        appendMessage({ threadId: m.threadId, sender: "Security", text: t("hotspotNoChange"), transport: "SECURITY", system: true });
        return;
      }
    }
    Object.assign(m, patch);
    if (op === "unsend") {
      delete m.outPkt;
      delete m.reactions;
      // A 2.4.9 web app knows only this one.
      if (m.threadId.startsWith("dm_")) {
        const delPkt = { dstNodeId: m.threadId.slice(3), type: "CHAT_DELETE", payload: m.packetId, srcNodeId: state.nodeId, srcCallsign: state.callsign };
        sendLocalHostPacket(delPkt);
        cfRealtime.send(delPkt);
      }
    }
    if (!state.isLocalHost) queueChange(m, op);
    else {
      // What waited for this message from before has nothing left to say.
      state.pendingChanges = state.pendingChanges.filter((c) => c.target !== m.packetId || (op !== "unsend" && c.op !== op));
      saveConfig({ pendingChanges: state.pendingChanges });
    }
    renderMessages();
  }

  const unsendMessage = (m) => changeMessage(m, "unsend", { unsent: true, text: "" });

  const editDialog = document.getElementById("editMsgDialog");
  let editing = null;
  function openEditDialog(m) {
    editing = m;
    document.getElementById("editMsgInput").value = m.text;
    editDialog.returnValue = "";
    editDialog.showModal();
  }
  editDialog.addEventListener("close", () => {
    const m = editing;
    editing = null;
    const text = document.getElementById("editMsgInput").value.trim();
    if (editDialog.returnValue !== "save" || !m || m.unsent || !text || text === m.text) return;
    changeMessage(m, "edit", { text: asTypedText(text), editedAt: Date.now() });
  });

  /** A change stays here until it has left. It holds no text: that is read from the chat when it goes. */
  function queueChange(m, op) {
    state.pendingChanges = state.pendingChanges.filter((c) => c.target !== m.packetId || (op !== "unsend" && c.op !== op));
    state.pendingChanges.push({ thread: m.threadId, target: m.packetId, op, at: Date.now() });
    saveConfig({ pendingChanges: state.pendingChanges });
    sendPendingChanges();
  }

  /** On the hotspot page, says once in the chat that the phone does not pass something on. */
  function sayNotPassedOn(threadId, textKey) {
    const once = `${threadId}:${textKey}`;
    if (saidNotices.has(once)) return;
    saidNotices.add(once);
    appendMessage({ threadId, sender: "Security", text: t(textKey), transport: "SECURITY", system: true });
  }

  let changesRunning = false;
  let changesAgain = false;
  async function sendPendingChanges() {
    if (changesRunning) {
      changesAgain = true;
      return;
    }
    changesRunning = true;
    try {
      for (const pending of [...state.pendingChanges]) {
        if (!(await sendChange(pending).catch(() => false))) continue;
        state.pendingChanges = state.pendingChanges.filter((c) => c !== pending);
        saveConfig({ pendingChanges: state.pendingChanges });
      }
    } finally {
      changesRunning = false;
      if (changesAgain) {
        changesAgain = false;
        sendPendingChanges();
      }
    }
  }

  /** True if [pending] went out or has nothing left to say. */
  async function sendChange(pending, m = state.messages.find((x) => x.isSelf && x.packetId === pending.target)) {
    if (!m || (pending.op === "edit" && m.unsent)) return true;
    let change = { op: pending.op, id: pending.target, at: pending.op === "edit" ? m.editedAt : pending.at, text: pending.op === "edit" ? m.text : "" };
    const isPrivate = m.threadId.startsWith("dm_");
    const dstNodeId = isPrivate ? m.threadId.slice(3) : "ALL";
    let payload;
    if (isPrivate) {
      await contacts.routeWhenChecked(dstNodeId, { written: true });
      const peer = state.peers.get(normId(dstNodeId));
      if (!peer?.publicKeyBase64 || !state.privKeyB64 || !(await contacts.mayWrite(dstNodeId))) return false;
      // An old text does not follow a new key.
      if (pending.op === "edit" && m.toKey && m.toKey !== peer.publicKeyBase64) return true;
      const { enc } = await ratchetEncrypt(dstNodeId, peer, encodeChange(change));
      if (!enc) return false;
      payload = enc.payload;
    } else {
      change = await signChange(change, state.privKeyB64, state.pubKeyB64, state.nodeId);
      payload = encodeChange(change);
    }
    const pkt = {
      packetId: `chg_${Date.now()}_${Math.floor(Math.random() * 9999)}`,
      dstNodeId, type: "MSG_CHANGE", payload,
      senderPubKey: state.pubKeyB64 || "", srcNodeId: state.nodeId, srcCallsign: state.callsign
    };
    if (isPrivate) await announcer.before(dstNodeId);
    return (await sendLocalHostPacket(pkt)) || (await cfRealtime.sendRouted(pkt)) !== "none";
  }

  /** Encrypts for a contact, in the session there is or a new one. `enc` is null if it could not. */
  async function ratchetEncrypt(dstNodeId, peer, text) {
    let errName = "IllegalStateError";
    try {
      const sessionId = contacts.sessionId(dstNodeId);
      let sess = state.ratchetSessions.get(sessionId);
      if (sess && (sess.pv || 2) === 2 && peer.spkId && peer.spkPub && peer.spkSig) {
        state.ratchetSessions.delete(sessionId);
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
      const protocol = (sess.pv || 2) >= 3 ? "PMDR3 E2EE" : "legacy PMDR2: peer has no signed prekey";
      const enc = await doubleRatchetEncrypt(sess, text);
      if (enc) state.ratchetSessions.set(sessionId, enc.session);
      return { enc, protocol, errName };
    } catch (err) {
      errName = err?.name || err?.constructor?.name || "CryptoError";
      console.error("DoubleRatchet encrypt failed:", errName);
      return { enc: null, errName };
    }
  }

  // The phone says "refresh" for every packet it hears, so the state is asked for at most once per interval.
  const PORTAL_STATE_MS = 1500;
  let portalStateTimer = 0;
  let portalStateAskedAt = 0;

  function askPortalState() {
    if (portalStateTimer) return;
    portalStateTimer = setTimeout(() => {
      portalStateTimer = 0;
      portalStateAskedAt = Date.now();
      if (localWs?.readyState === WebSocket.OPEN) localWs.send(JSON.stringify({ action: "state" }));
    }, Math.max(0, portalStateAskedAt + PORTAL_STATE_MS - Date.now()));
  }

  const portalSync = createPortalSync({
    load: () => {
      try {
        return JSON.parse(localStorage.getItem("pm_portal_seen"));
      } catch {
        return null;
      }
    },
    save: (list) => {
      try {
        localStorage.setItem("pm_portal_seen", JSON.stringify(list));
      } catch { /* full or blocked storage: it is kept until the page closes */ }
    }
  });

  /** Chats, SOS and cleared SOS that reached the phone and not this page. */
  function applyPortalState(data) {
    const { rows, raise, silence, first } = portalSync.apply(data, { myId: state.nodeId, messages: state.messages });
    for (const row of rows) {
      const { sourceId, ts, ...message } = row;
      if (message.threadId.startsWith("dm_")) {
        message.threadId = `dm_${viewPeer(canonicalId(sourceId), { callsign: message.sender }).nodeId}`;
      }
      appendMessage({ ...message, ts, transport: "HOTSPOT", unread: !first && !onScreen(message.threadId) });
    }
    for (const alarm of raise) {
      raiseSosAlert({ from: `portal:${alarm.from}`, key: "", proven: true, at: alarm.at }, alarm.from, alarm.text);
    }
    if (silence.length) {
      const over = new Set(silence);
      const shown = [...sosAlertList.children].filter((li) => over.has(Number(li.dataset.at)));
      for (const li of shown) li.remove();
      for (const m of state.messages) if (m.sos && over.has(m.sosAt)) m.sos = false;
      if (shown.length) {
        if (!sosAlertList.children.length && sosAlert.open) sosAlert.close("cleared");
        showSosAlert();
      }
    }
    if (rows.length || silence.length) {
      renderMessages();
      renderPeersAndThreads();
    }
  }

  async function connectAuthenticatedPortalSession() {
    if (!state.isLocalHost) return;
    const tokenStatusEl = document.getElementById("portalTokenStatus");
    if (!portalAuthToken) {
      transportPill.textContent = t("pillTokenReq");
      if (tokenStatusEl) {
        tokenStatusEl.textContent = t("portalScan");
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
          username: state.claimedUsername,
          // Shows the phone that the ID is still ours, also after a new scan.
          guestSecret: localStorage.getItem(`pm_guest_secret_${portalHostId}`) || ""
        })
      });
      if (regRes.status === 409 && tokenStatusEl) {
        tokenStatusEl.textContent = t("idTaken");
      }
      if (regRes.status === 401 || regRes.status === 403) {
        transportPill.textContent = t("pillTokenBad");
        if (tokenStatusEl) {
          tokenStatusEl.textContent = t("tokenRejected");
        }
        return;
      }
      if (regRes.ok) {
        const regData = await regRes.json().catch(() => null);
        if (regData?.clientToken) {
          portalAuthToken = String(regData.clientToken);
          try {
            sessionStorage.setItem("pm_portal_token", portalAuthToken);
            localStorage.setItem(`pm_guest_secret_${portalHostId}`, portalAuthToken);
          } catch {}
        }
        if (tokenStatusEl) {
          tokenStatusEl.textContent = t("sessionBound", { id: state.nodeId });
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
          askPortalState();
          return;
        }
        if (msg?.event === "refresh") {
          askPortalState();
          return;
        }
        if (msg?.event === "state") {
          applyPortalState(msg.data);
          return;
        }
        if (msg?.event === "error" && msg.action === "send") voiceStatusNote(t("walkieRefused"));
        if (msg?.event === "auth_required" || msg?.event === "error") {
          return;
        }
        if (msg?.event === "voice") {
          if (!msg.isCallAudio && !isInCall() && !sameId(msg.srcNodeId, state.nodeId)) {
            voicePlayer.play(msg.srcNodeId, msg.payload, "hotspot");
          }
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
      portalHostId = String(info.hostNodeId || "");
      transportPill.textContent = t("pillHost", { name: info.callsign || "Android" });
      const walkie = document.getElementById("walkiePrivacy");
      walkie.textContent = t("walkieNearby");
      walkie.dataset.i18n = "walkieNearby";

      const tlsFpEl = document.getElementById("portalTlsFpBox");
      if (tlsFpEl && info.tlsFingerprintSha256) {
        const hostFp = String(info.tlsFingerprintSha256).trim();
        const matchesExpected = !expectedPortalTlsFp || hostFp.toUpperCase() === expectedPortalTlsFp.toUpperCase();
        tlsFpEl.textContent = t(matchesExpected ? "fpOk" : "fpMismatch", { fp: hostFp });
      }

      // Probe Offline P2P APK Beaming metadata
      const apkBox = document.getElementById("apkBeamInfoBox");
      fetch("/api/apk/info")
        .then((r) => (r.ok ? r.json() : null))
        .then((apk) => {
          if (apk && apk.available) {
            const mb = (Number(apk.sizeBytes || 0) / (1024 * 1024)).toFixed(2);
            apkBox.textContent = t("apkReady", { file: apk.fileName || "pulsemesh.apk", mb, sha: String(apk.sha256 || "").slice(0, 16) });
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
  const signInAgainNote = document.getElementById("signInAgainNote");
  const cfRealtime = createCloudflareRealtimeClient({
    relayBase: DEFAULT_CLOUDFLARE_RELAY,
    getCredentials: () => ({ username: state.claimedUsername, authToken: state.authToken, privKeyB64: state.privKeyB64 }),
    onStatus: (st) => {
      cfStatus = st;
      updateTransportPill();
      if (st === "disconnected") checkAccountKey();
      if (st === "connected") signInAgainNote.hidden = true;
    },
    onMessage: (msg) => {
      if (msg && msg.type === "INBOX_WAKEUP") {
        fetchInbox();
      } else if (msg && msg.type && msg.type !== "PONG" && msg.type !== "REALTIME_READY") {
        handleIncomingWirePacket(msg, "CF DO WS");
      }
      if (msg && msg.type === "REALTIME_READY") {
        fetchInbox();
        contacts.retry().finally(() => retryOutbox());
      }
    }
  });

  // Another device can have changed the account's key: then nothing here works until the user signs in again.
  let keyCheckedAt = 0;
  async function checkAccountKey() {
    if (!state.claimedUsername || Date.now() - keyCheckedAt < 60000) return;
    keyCheckedAt = Date.now();
    try {
      const record = await lookupPublicUser(DEFAULT_CLOUDFLARE_RELAY, state.claimedUsername);
      signInAgainNote.hidden = !record || record.publicKeyBase64 === state.pubKeyB64;
    } catch {
      keyCheckedAt = 0;
    }
  }

  // Direct messages and call signals from Android arrive in the @username inbox, sealed to our public key.
  let inboxFetching = false;
  async function fetchInbox() {
    if (inboxFetching || !state.claimedUsername || !state.authToken || !state.privKeyB64) return;
    inboxFetching = true;
    try {
      const user = normalizeInboxUsername(state.claimedUsername);
      const { held } = await drainInbox({
        relayBase: DEFAULT_CLOUDFLARE_RELAY,
        user,
        authToken: state.authToken,
        privKeyB64: state.privKeyB64,
        pubKeyB64: state.pubKeyB64,
        storage: localStorage,
        decrypt: decryptInboxEnvelope,
        isKeyReplaced: async () => {
          try {
            const record = await lookupPublicUser(DEFAULT_CLOUDFLARE_RELAY, user);
            return Boolean(record) && record.publicKeyBase64 !== state.pubKeyB64;
          } catch {
            return null;
          }
        },
        handle: async (plain) => {
          if (!plain.startsWith("{")) return;
          let inner;
          try { inner = JSON.parse(plain); } catch { return; }
          inner = senderFirst(inner);
          inner.senderPubKey = inner.pk || inner.senderPubKey || "";
          await handleIncomingWirePacket(inner, "CF INBOX");
        }
      });
      if (held) checkAccountKey();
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
  // Messages and calls the user started. What the app answers by itself gets no lookup of its own.
  const WRITTEN_TYPES = new Set(["E2EE_DM", "KEY_REQ", "CHAT_DELETE", "MSG_CHANGE", "CALL_RING", "CALL_ACCEPT", "CALL_DECLINE"]);

  async function routeRelayPacket(pkt) {
    if (!pkt || !state.claimedUsername || !state.authToken) return "none";
    const dst = String(pkt.dstNodeId || "ALL");
    const isBroadcast = /^(ALL|BROADCAST)$/i.test(dst);
    // A first reply (receipt, resync) waits for the check of the contact's username, so that it reaches their inbox.
    // The check can also show where a contact with an old address is.
    if (!isBroadcast) await contacts.routeWhenChecked(dst, { written: WRITTEN_TYPES.has(pkt.type) });
    if (!(await contacts.mayWrite(dst))) return "none";
    const outcomes = [];
    for (const { copy, beside } of copiesOf(pkt)) outcomes.push(await routeCopy(copy, dst, isBroadcast, beside));
    // The username was theirs no more: where the packet goes is decided again.
    if (outcomes.includes("again")) return routeRelayPacket(pkt);
    return ["inbox", "room"].find((o) => outcomes.includes(o)) || "none";
  }

  /** Sends one copy for the contact [contactId]. Also "again": the username turned out not to be theirs any more. */
  async function routeCopy(pkt, contactId, isBroadcast, beside) {
    // Every packet is signed over its source ID, so a relay cannot pass it on under another one.
    const out = await signPacket(state.privKeyB64, {
      ...pkt,
      srcNodeId: pkt.srcNodeId || state.nodeId,
      srcCallsign: pkt.srcCallsign || state.callsign,
      su: normalizeInboxUsername(state.claimedUsername),
      pk: state.pubKeyB64 || "",
      ttl: pkt.ttl ?? 7,
      hops: pkt.hops ?? 0
    });
    if (isBroadcast) {
      if (PRIVATE_SIGNAL_TYPES.has(out.type)) return "none"; // private call signals are never broadcast into the shared room
      const envelope = await encryptChannelPayload(JSON.stringify(out), effectiveChannelSecret(state.passphrase));
      return envelope && cfChannel.send({ type: "PM_CHANNEL_FRAME", envelope }) ? "room" : "none";
    }
    const { username, key } = contacts.route(contactId);
    if (!username || !key) {
      // No inbox for this peer yet: use the shared channel room. Private call signals only go there sealed to
      // the peer's public key; without that key they are not sent at all (the room key is public).
      let roomPacket = out;
      if (PRIVATE_SIGNAL_TYPES.has(out.type)) {
        roomPacket = key ? await sealSignalForChannelRoom(out, key) : null;
        if (!roomPacket) {
          const st = document.getElementById("qrScannerStatus");
          if (st) st.textContent = t("callNoKey");
          return "none";
        }
      }
      const chEnvelope = await encryptChannelPayload(JSON.stringify(roomPacket), effectiveChannelSecret(state.passphrase));
      return chEnvelope && cfChannel.send({ type: "PM_CHANNEL_FRAME", envelope: chEnvelope }) ? "room" : "none";
    }
    out.du = username;
    const envelope = await encryptInboxEnvelope(JSON.stringify(inboxForm(out, beside)), key, username);
    if (!envelope) return "none";
    try {
      const res = await fetch(`${DEFAULT_CLOUDFLARE_RELAY}/v1/inbox/${encodeURIComponent(username)}${inboxPostQuery(out.type)}`, {
        method: "POST",
        headers: { "Content-Type": "text/plain; charset=utf-8" },
        body: envelope
      });
      // "inbox": the relay now holds it for the recipient, who collects it when they are next online.
      if (res.ok) return "inbox";
      // If the name is not theirs any more, the message goes to the room.
      await contacts.failed(contactId);
      return contacts.route(contactId).username ? "none" : "again";
    } catch {
      return "none";
    }
  }
  // Call signals never go out raw: unsigned they count for nothing, and their set-up names my network addresses.
  const sendRawIfAllowed = async (pkt) => {
    if (PRIVATE_SIGNAL_TYPES.has(pkt?.type)) return;
    if (await contacts.mayWrite(pkt?.dstNodeId)) copiesOf(pkt).forEach(({ copy }) => cfSendRaw(copy));
  };
  cfRealtime.send = (pkt) => {
    routeRelayPacket(pkt);
    sendRawIfAllowed(pkt);
  };
  // Same as send, but waits to learn where the packet went: "inbox" (held by the relay), "room" or "none".
  cfRealtime.sendRouted = async (pkt) => {
    const outcome = await routeRelayPacket(pkt).catch(() => "none");
    await sendRawIfAllowed(pkt);
    return outcome || "none";
  };

  // Store and forward for direct messages: anything not yet confirmed is sent again when the relay connects, when
  // its recipient shows up, and every minute while the page is open. The packet is already encrypted.
  // Phones ignore a packet ID they have seen and this app a message it has shown (openOnce). A 2.4.9 web app does
  // neither, so what is held in its inbox ("ON ITS WAY") is not repeated.
  let outboxRunning = false;
  async function retryOutbox(onlyPeerId = "") {
    sendPendingChanges();
    if (outboxRunning) return;
    outboxRunning = true;
    try {
      const sent = await flushOutbox(state.messages, {
        onlyPeerId,
        normId,
        mayWrite: async (dst) => {
          await contacts.routeWhenChecked(dst, { written: true });
          return contacts.mayWrite(dst);
        },
        delivery: contacts.delivery,
        announce: async (dst) => {
          // Sent before and not confirmed: the contact's username is checked again.
          await contacts.failed(dst);
          await announcer.before(dst);
        },
        send: async (pkt) => ((await sendLocalHostPacket(pkt)) ? "local" : cfRealtime.sendRouted(pkt))
      });
      if (sent) renderMessages();
    } finally {
      outboxRunning = false;
    }
  }
  // Usernames that could not be checked yet are tried again here.
  setInterval(() => {
    if (document.visibilityState !== "visible") return;
    contacts.retry().then(() => renderPeersAndThreads());
    retryOutbox();
  }, 60 * 1000);

  // Shared Hybrid channel room: how phones on the relay find each other. Same room and key as the Android app.
  let cfStatus = "idle";
  let channelStatus = "idle";
  function updateTransportPill() {
    if (state.isLocalHost) return;
    transportPill.textContent = t("cfPill", { a: label(cfStatus).toUpperCase(), b: label(channelStatus).toUpperCase() });
  }

  const cfChannel = createCloudflareRealtimeClient({
    relayBase: DEFAULT_CLOUDFLARE_RELAY,
    getCredentials: () => ({ username: state.claimedUsername, authToken: state.authToken, privKeyB64: state.privKeyB64 }),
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
        let opened = null;
        for (const id of [state.nodeId, ...state.moves.map((m) => m.from)]) {
          opened = opened || (await openSealedSignal(inner, id, state.privKeyB64));
        }
        if (!opened) return;
        inner = opened;
      } else if (PRIVATE_SIGNAL_TYPES.has(inner.type || inner.t)) {
        return;
      }
      const type = inner.type || inner.t || "HEARTBEAT";
      const dst = inner.dstNodeId || inner.dstId || inner.dst || "";
      const from = inner.srcNodeId || inner.srcId || inner.src || "";
      if (takesVoice({ type, dstNodeId: dst || "ALL" }, isInCall())) {
        if (!sameId(from, state.nodeId)) voicePlayer.play(from, inner.payload || inner.p, "relay");
        return;
      }
      if (!takesFromChannel(type, dst, isForMe(dst))) return;
      const pkt = {
        ...inner,
        type,
        packetId: inner.packetId || inner.id,
        dstNodeId: dst,
        srcNodeId: from,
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

  const broadcastMoves = new Set();
  async function sendToRoom(pkt) {
    const signed = await signPacket(state.privKeyB64, pkt);
    const envelope = await encryptChannelPayload(JSON.stringify(signed), effectiveChannelSecret(state.passphrase));
    return Boolean(envelope) && cfChannel.send({ type: "PM_CHANNEL_FRAME", envelope });
  }

  async function sendChannelPresence() {
    if (!state.nodeId || !state.claimedUsername) return;
    const su = normalizeInboxUsername(state.claimedUsername);
    await sendToRoom({
      packetId: `ping_${Date.now()}_${state.nodeId}`,
      srcNodeId: state.nodeId,
      srcCallsign: state.callsign,
      dstNodeId: "BROADCAST",
      type: "HEARTBEAT",
      payload: "MESH_HEARTBEAT",
      ttl: 7,
      hops: 0,
      pk: state.pubKeyB64 || "",
      su
    });
    // An earlier ID of mine is announced to the room once per visit. Each contact also gets its own copy.
    const me = { nodeId: state.nodeId, callsign: state.callsign, pubKeyB64: state.pubKeyB64 };
    for (const move of state.moves) {
      if (broadcastMoves.has(move.from)) continue;
      if (await sendToRoom({ ...nodeReplacedPacket(move, me), ttl: 7, hops: 0, su })) broadcastMoves.add(move.from);
    }
  }

  /** Keeps the @username record pointing at my current ID. */
  async function refreshRelayRecord() {
    if (!state.claimedUsername || !state.authToken || !state.moves.length) return;
    await refreshAccountRecord({
      relayBase: DEFAULT_CLOUDFLARE_RELAY,
      username: normalizeUsername(state.claimedUsername),
      authToken: state.authToken,
      nodeId: state.nodeId,
      privKeyB64: state.privKeyB64,
      pubKeyB64: state.pubKeyB64
    });
  }
  setInterval(() => {
    if (document.visibilityState === "visible") {
      startChannelRoom();
      sendChannelPresence();
    }
  }, 18000);

  // The open walkie-talkie. Over the hotspot the phone passes it on; otherwise it goes into the channel room.
  let inCall = false;
  const isInCall = () => inCall;
  const voicePlayer = createVoicePlayer();
  document.addEventListener("pointerdown", () => voicePlayer.unlock(), { once: true });
  const pttBtn = document.getElementById("pttHoldBtn");
  const walkie = createWalkie({
    nodeId: () => state.nodeId,
    send: async (pkt) => {
      if (state.isLocalHost) return sendLocalHostPacket(pkt);
      const envelope = await encryptChannelPayload(
        JSON.stringify({ ...pkt, srcNodeId: state.nodeId, srcCallsign: state.callsign, ttl: 5, hops: 0, timestamp: Date.now() }),
        effectiveChannelSecret(state.passphrase)
      );
      return Boolean(envelope) && cfChannel.send({ type: "PM_CHANNEL_FRAME", envelope });
    },
    isInCall,
    onClip: (sending) => {
      document.getElementById("clipStopBtn").hidden = !sending;
      document.getElementById("clipSpeakLabel").hidden = sending;
    },
    onNotice: (key) => { voiceStatusNote(t(key)); },
    onTalking: (talking) => {
      pttBtn.setAttribute("aria-pressed", String(talking));
      voiceStatusNote(t(talking ? "walkieTalking" : "hubReady"));
    }
  });
  const voiceStatusNote = (text) => { document.getElementById("voiceStatusBox").textContent = text; };
  pttBtn.addEventListener("pointerdown", (e) => {
    if (e.button !== 0) return;
    pttBtn.setPointerCapture(e.pointerId);
    voicePlayer.unlock();
    walkie.press();
  });
  for (const type of ["pointerup", "pointercancel", "lostpointercapture", "keyup", "blur"]) {
    pttBtn.addEventListener(type, () => walkie.release());
  }
  pttBtn.addEventListener("keydown", (e) => {
    if ((e.key === " " || e.key === "Enter") && !e.repeat) walkie.press();
  });
  // A long press on a phone must not open the browser's menu and end the talking.
  pttBtn.addEventListener("contextmenu", (e) => e.preventDefault());
  document.addEventListener("visibilitychange", () => { if (document.visibilityState !== "visible") walkie.release(); });
  document.getElementById("clipStopBtn").addEventListener("click", () => walkie.stopClip());
  document.getElementById("httpMicFileInput").addEventListener("change", async (e) => {
    const file = e.target.files?.[0];
    e.target.value = "";
    if (!file) return;
    const context = new (window.AudioContext || window.webkitAudioContext)();
    try {
      const audio = await context.decodeAudioData(await file.arrayBuffer());
      await walkie.say(audio.getChannelData(0), audio.sampleRate);
    } catch {
      voiceStatusNote(t("micError", { err: file.name }));
    } finally {
      context.close();
    }
  });

  // Unified Voice Hub + Active Call native <dialog>
  const callDialog = document.getElementById("callDialog");
  const callPeerLabel = document.getElementById("callPeerLabel");
  const callTimerLabel = document.getElementById("callTimerLabel");
  const voiceStatusBox = document.getElementById("voiceStatusBox");
  const remoteAudioEl = document.getElementById("remoteCallAudio");

  const CALL_MARKS_KEY = "pm_call_marks_v1";
  const callMarks = new Set(storedJson(localStorage, CALL_MARKS_KEY).load() || []);
  const callPrivacy = document.getElementById("callPrivacy");
  const nameOf = (id) => state.peers.get(normId(id))?.callsign || id;

  /** Says why there is no call, on the calls page and in the contact's chat. */
  function callNotice(peerId, key) {
    voiceStatusBox.textContent = t(key, { name: nameOf(peerId) });
    if (keyBook.get(peerId)) systemLine(peerId, key, "VOICE CALL");
  }

  const voiceHub = createVoiceHub({
    getCredentials: () => ({
      relayBase: DEFAULT_CLOUDFLARE_RELAY,
      username: state.claimedUsername,
      authToken: state.authToken
    }),
    me: () => ({ nodeId: state.nodeId, pubKeyB64: state.pubKeyB64 }),
    contact: (peerId) => {
      const rec = keyBook.get(peerId);
      return {
        key: rec?.key || "",
        name: nameOf(peerId),
        blocked: rec?.pending ? "waiting" : rec?.keyChanged ? "changed" : ""
      };
    },
    isHotspotPage: () => state.isLocalHost,
    marks: {
      has: (key) => callMarks.has(key),
      add: (key) => {
        if (callMarks.has(key)) return;
        callMarks.add(key);
        storedJson(localStorage, CALL_MARKS_KEY).save([...callMarks].slice(-200));
      }
    },
    sendSignal: async (peerId, type, payload) => {
      const pkt = { dstNodeId: peerId, type, payload, srcNodeId: state.nodeId, srcCallsign: state.callsign };
      if (await sendLocalHostPacket(pkt)) return "local";
      return cfRealtime.sendRouted(pkt);
    },
    announceKey: async (peerId) => {
      const spk = await ensureActiveSignedPreKey(false);
      cfRealtime.send({
        dstNodeId: peerId, type: "KEY_ANNOUNCE", payload: buildKeyAnnouncePayload(state.pubKeyB64, spk),
        senderPubKey: state.pubKeyB64, srcNodeId: state.nodeId, srcCallsign: state.callsign
      });
    },
    askKey: (peerId) => cfRealtime.send({
      dstNodeId: peerId, type: "KEY_REQ", payload: state.pubKeyB64 || "", senderPubKey: state.pubKeyB64 || "",
      srcNodeId: state.nodeId, srcCallsign: state.callsign
    }),
    onNotice: callNotice,
    onRemoteAudioStream: (stream) => {
      remoteAudioEl.srcObject = stream;
    },
    onStateChange: (cs) => {
      inCall = cs.status !== "idle";
      if (inCall) {
        walkie.release();
        walkie.stopClip();
        voicePlayer.stop();
      }
      const mm = String(Math.floor((cs.elapsedSec || 0) / 60)).padStart(2, "0");
      const ss = String((cs.elapsedSec || 0) % 60).padStart(2, "0");
      callTimerLabel.textContent = `${mm}:${ss}`;
      const ringingBtns = document.getElementById("callRingButtons");
      if (ringingBtns) ringingBtns.style.display = cs.status === "ringing" ? "flex" : "none";
      if (cs.status === "idle") {
        remoteAudioEl.srcObject = null;
        if (callDialog.open) callDialog.close();
        voiceStatusBox.textContent = cs.error ? t(cs.error, { name: nameOf(cs.peerId) }) : t("hubReady");
      } else {
        callPeerLabel.textContent = cs.name || t("peer");
        // Written only when it changes, so that a screen reader hears each state once.
        const privacy = t(cs.encrypted ? "callEncrypted" : "callSettingUp");
        const privacyText = callPrivacy.querySelector("span");
        if (privacyText.textContent !== privacy) privacyText.textContent = privacy;
        callPrivacy.classList.toggle("locked", Boolean(cs.encrypted));
        if (!callDialog.open) {
          // The call goes on top of an SOS alert, which comes back after it.
          callDialog.showModal();
          if (sosAlert.open) showSosAlert();
        }
        voiceStatusBox.textContent = cs.status === "ringing"
          ? t("incomingCall")
          : t("callStatus", { status: label(cs.status).toUpperCase(), time: `${mm}:${ss}` });
      }
    }
  });
  // Escape must not hide the buttons of a call that goes on.
  callDialog.addEventListener("cancel", (e) => e.preventDefault());
  callDialog.addEventListener("close", showSosAlert);

  document.getElementById("startWebRtcCallBtn").addEventListener("click", () => {
    // A call signal could not be signed or sealed here. The hotspot page says its own reason.
    if (!canEncrypt && !state.isLocalHost) {
      voiceStatusBox.textContent = t("cannotEncrypt");
      return;
    }
    const target = voicePeerSelect.value;
    if (!target) {
      voiceStatusBox.textContent = t("needPeer");
      return;
    }
    voiceHub.startCall(target);
  });
  document.getElementById("callMuteBtn").addEventListener("click", (e) => {
    const muted = voiceHub.toggleMute();
    e.currentTarget.textContent = t(muted ? "unmute" : "mute");
  });
  document.getElementById("callHangupBtn").addEventListener("click", () => voiceHub.endCall(true));
  document.getElementById("callAcceptBtn")?.addEventListener("click", () => voiceHub.acceptIncoming());
  document.getElementById("callDeclineBtn")?.addEventListener("click", () => voiceHub.declineIncoming());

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
        defOpt.textContent = t("headsetDefault");
        sel.appendChild(defOpt);
        for (const out of outputs) {
          if (!out.deviceId || out.deviceId === "default") continue;
          const opt = document.createElement("option");
          opt.value = out.deviceId;
          opt.textContent = out.label || t("audioOutput", { id: out.deviceId.slice(0, 6) });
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
    // Everything below stays with the chat it was written in, also when another one is opened during a wait.
    const threadId = state.activeThreadId;
    const here = () => movedThreads.get(threadId) || threadId;
    const restoreDraft = () => {
      if (here() !== shownThread) drafts.set(here(), drafts.get(here()) || text);
      else if (!input.value) input.value = text;
    };

    let wireType = "CHAT";
    let dstNodeId = "ALL";
    let wirePayload = text;
    let toKey = "";

    // Only the public channel may go out in the clear: a private chat or a channel with a team key may not.
    if (!canEncrypt && (threadId.startsWith("dm_") || state.passphrase)) {
      appendMessage({ threadId: here(), sender: "Security", text: t("cannotEncrypt"), transport: "SECURITY", system: true });
      restoreDraft();
      return;
    }

    // The phone would post it to Everyone, where nothing opens it.
    if (state.isLocalHost && state.passphrase && !threadId.startsWith("dm_")) {
      appendMessage({ threadId: here(), sender: "Security", text: t("hotspotNoTeamKey"), transport: "SECURITY", system: true });
      restoreDraft();
      return;
    }

    // Public text in the clear: where nothing can be encrypted, and to the hotspot phone's Everyone without a key.
    const inClear = !threadId.startsWith("dm_") && (!canEncrypt || (state.isLocalHost && !state.passphrase));

    if (threadId.startsWith("dm_")) {
      dstNodeId = threadId.slice(3);
      wireType = "E2EE_DM";
      // Before anything goes out, so that their username and address are known if they can be.
      await contacts.routeWhenChecked(dstNodeId, { written: true });
      if (!(await contacts.mayWrite(dstNodeId))) {
        restoreDraft();
        renderMessages();
        return;
      }
      const peer = state.peers.get(normId(dstNodeId));
      if (!peer || !peer.publicKeyBase64 || !state.privKeyB64) {
        const keyReq = { dstNodeId, type: "KEY_REQ", payload: state.pubKeyB64 || "", senderPubKey: state.pubKeyB64 || "", srcNodeId: state.nodeId, srcCallsign: state.callsign };
        sendLocalHostPacket(keyReq);
        cfRealtime.send(keyReq);
        appendMessage({
          threadId: here(),
          sender: "System",
          text: t("keyRequested"),
          transport: "ZERO-TRUST",
          isSelf: false,
          system: true
        });
        restoreDraft();
        return;
      }
      const { enc, protocol: usedProtocol, errName } = await ratchetEncrypt(dstNodeId, peer, asTypedText(text));
      if (enc) {
        toKey = peer.publicKeyBase64;
        wirePayload = enc.payload;
      }
      if (!enc) {
        appendMessage({
          threadId: here(),
          sender: "Security",
          text: t("sessionFailed", { err: errName }),
          transport: "SESSION FAILED",
          isSelf: false
        });
        restoreDraft();
        return;
      }
      var dmTransportLabel = usedProtocol;
    } else if (!inClear) {
      wirePayload = await encryptChannelPayload(asTypedText(text), state.passphrase);
      if (!wirePayload) {
        appendMessage({
          threadId: here(),
          sender: "Security",
          text: t("needChannelKey"),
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
      threadId: here(),
      sender: state.callsign,
      text: asTypedText(text),
      transport: wireType === "E2EE_DM" ? (dmTransportLabel || "PMDR3 E2EE") : inClear ? "NOT ENCRYPTED" : "PM2 E2EE",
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
      await noteSentPayload(appended, wirePayload);
      appended.outPkt = outPkt;
      // If it has to be encrypted again, then only for this key.
      appended.toKey = toKey;
      appended.tries = 1;
      appended.lastTry = Date.now();
    }
    if (wireType === "E2EE_DM") {
      await contacts.routeWhenChecked(dstNodeId, { written: true });
      await announcer.before(dstNodeId);
    }
    const delivery = contacts.delivery(dstNodeId);
    // Already now: an answer that arrives during the send must not make it go out again to the same addresses.
    if (appended && wireType === "E2EE_DM") appended.sentTo = delivery.destinations.map(idHex);
    const sentLocal = await sendLocalHostPacket(outPkt);
    const outcome = sentLocal ? "local" : await cfRealtime.sendRouted(outPkt);
    if (appended) {
      if (wireType === "E2EE_DM") noteSent(appended, outcome, delivery, contacts.delivery(dstNodeId));
      // A channel message is not tried again, so it does not wait.
      else appended.deliveryStatus = outcome === "none" ? "NOT SENT" : statusFromOutcome(outcome);
      renderMessages();
    }
    if (state.isLocalHost && wireType === "E2EE_DM" && outcome === "none") sayNotPassedOn(here(), "hotspotNoPrivate");
  });

  // Add DM peer by @username or 0xNodeId
  document.getElementById("startDmBtn").addEventListener("click", async () => {
    const input = document.getElementById("newDmTargetInput");
    const raw = input.value.trim();
    if (!raw) return;
    input.value = "";
    if (raw.startsWith("@") || !raw.toLowerCase().startsWith("0x")) {
      const rec = await lookupPublicUser(DEFAULT_CLOUDFLARE_RELAY, raw).catch(() => null);
      if (rec && rec.nodeId) {
        const { id, offer, taken } = await contacts.startByName(rec);
        state.activeThreadId = `dm_${id}`;
        if (!taken) keyNotice(id, offer.decision === "HOLD_PENDING" ? "waiting" : "refused");
        else if (offer?.before && offer.before !== offer.key) {
          state.ratchetSessions.delete(normId(id));
          keyNotice(id, "changed");
        }
        renderPeersAndThreads();
        renderMessages();
        openChat();
        return;
      }
    }
    const added = viewPeer(raw, { callsign: state.peers.get(normId(raw))?.callsign || canonicalId(raw) });
    state.activeThreadId = `dm_${added.nodeId}`;
    renderPeersAndThreads();
    renderMessages();
    openChat();
  });

  // Top PING & SOS buttons
  // The hotspot phone takes a hello and passes it to nobody; elsewhere this button sends nothing.
  document.getElementById("topPingBtn").addEventListener("click", async () => {
    const heard = state.isLocalHost && (await sendLocalHostPacket({ type: "HEARTBEAT", dstNodeId: "ALL", payload: "PING" }));
    mapStatusPill.textContent = t(heard ? "pingPhoneOnly" : "pingNotSent");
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
  const ownSos = createOwnSos({ load: () => loadConfig().sosActive, save: (on) => saveConfig({ sosActive: on }) });
  const sosCancelBtn = document.getElementById("sosCancelBtn");
  /** Over the hotspot and over the relay, like the SOS itself. */
  async function sendToAll(pkt) {
    const local = sendLocalHostPacket(pkt);
    const routed = cfRealtime.sendRouted({ ...pkt, srcNodeId: state.nodeId, srcCallsign: state.callsign });
    return (await local) ? "local" : routed;
  }
  /** Shows on my own [message] whether it left. */
  function markSent(message, outcome) {
    message.deliveryStatus = outcome === "none" ? "NOT SENT" : statusFromOutcome(outcome);
    renderMessages();
  }
  const sosStatus = document.getElementById("sosStatus");
  /** True once there is nothing left to cancel. Without a way out the SOS stays, and so does the button. */
  async function cancelOwnSos() {
    const clear = ownSos.cancel(state.callsign);
    if (!clear) return true;
    const local = await sendLocalHostPacket(clear);
    const routed = await cfRealtime.sendRouted({ ...clear, srcNodeId: state.nodeId, srcCallsign: state.callsign });
    if (!local && routed === "none") {
      sosStatus.textContent = t("sosNotCancelled");
      return false;
    }
    ownSos.sent(clear);
    appendMessage({ packetId: clear.packetId, sender: state.callsign, text: clear.payload, transport: "SOS", isSelf: true });
    return true;
  }
  document.getElementById("topSosBtn").addEventListener("click", () => {
    sosCancelBtn.hidden = !ownSos.isActive();
    sosStatus.textContent = "";
    sosDialog?.showModal();
  });
  document.getElementById("sosBroadcastBtn")?.addEventListener("click", async () => {
    const sosText = `EMERGENCY SOS from ${state.callsign} (${state.nodeId}) • GPS ${state.userLat?.toFixed(5) || "0"}, ${state.userLon?.toFixed(5) || "0"}`;
    const packetId = `sos_${Date.now()}`;
    ownSos.raise();
    const shown = appendMessage({ packetId, threadId: "channel_primary", sender: state.callsign, text: sosText, transport: "SOS", isSelf: true, deliveryStatus: "" });
    const sending = sendToAll({ packetId, type: "SOS", dstNodeId: "ALL", payload: sosText });
    sosDialog?.close();
    markSent(shown, await sending);
  });
  sosCancelBtn.addEventListener("click", async () => {
    webSiren.stop();
    if (await cancelOwnSos()) sosDialog?.close();
  });
  document.getElementById("sosSirenBtn")?.addEventListener("click", (e) => {
    webSiren.toggle();
    e.currentTarget.textContent = t(webSiren.isActive() ? "sirenStop" : "sirenToggle");
  });
  document.getElementById("sosImSafeBtn")?.addEventListener("click", async () => {
    webSiren.stop();
    const cancelled = await cancelOwnSos();
    const safeText = buildSafeCheckInText(state.callsign, state.userLat, state.userLon);
    const shown = appendMessage({ threadId: "channel_primary", sender: state.callsign, text: safeText, transport: "CHECK-IN", isSelf: true, deliveryStatus: "" });
    const local = sendLocalHostPacket({ type: "CHAT", dstNodeId: "ALL", payload: safeText });
    if (cancelled) sosDialog?.close();
    markSent(shown, (await local) ? "local" : "none");
  });

  // v2.0.0 QR Camera Scanner & Invite URI Connect Hub Dialog
  const qrDialog = document.getElementById("qrConnectDialog");
  const qrVideo = document.getElementById("qrCameraVideo");
  const qrStatus = document.getElementById("qrScannerStatus");
  const qrManualInput = document.getElementById("qrManualUriInput");
  const applyParsedQr = async (rawUri) => {
    const parsed = parsePulseMeshQrUri(rawUri);
    if (parsed.kind === "peer") {
      const id = canonicalId(parsed.nodeId || (parsed.username || "PEER").slice(0, 6));
      const key = String(parsed.publicKey || "").trim();
      let offer = null;
      if (key && (await isValidPublicKey(key))) {
        // Scanning someone's code is the user's own choice of their key.
        offer = await keyBook.offer(id, key, { userChoice: true });
        if (offer.decision === "REJECT") {
          qrStatus.textContent = t("keyRefused").replace("{name}", () => parsed.callsign);
          return;
        }
        if (parsed.spkId && (await verifySignedPreKey(key, parsed.spkId, parsed.spkPub, parsed.spkSig))) {
          keyBook.describe(id, { spkId: parsed.spkId, spkPub: parsed.spkPub, spkSig: parsed.spkSig });
        }
        // The name in a code the user scanned is part of their choice.
        const name = normalizeInboxUsername(parsed.username);
        if (name) keyBook.describe(id, { username: name, usernameKey: key, claimed: name });
      }
      const peer = viewPeer(id, {
        callsign: parsed.callsign,
        pairLinkSecret: parsed.pairLinkSecret || "",
        tlsCertFingerprint: parsed.tlsCertFingerprint || ""
      });
      // Without a key in the code, its username is checked like any other.
      contacts.note(id, parsed.username, { byUser: true }).then(() => { viewPeer(id); renderPeersAndThreads(); });
      if (offer?.before && offer.before !== offer.key) {
        state.ratchetSessions.delete(normId(peer.nodeId));
        keyNotice(peer.nodeId, "changed");
      }
      state.activeThreadId = `dm_${peer.nodeId}`;
      renderPeersAndThreads();
      renderMessages();
      selectTab("chats");
      openChat();
      qrStatus.textContent = t("connectedTo", { name: parsed.callsign, id: peer.nodeId });
      qrDialog?.close();
    } else if (parsed.kind === "verify") {
      qrStatus.textContent = t("safetyScanned", { peer: parsed.peer, num: parsed.safetyNumber.slice(0, 10) });
    } else {
      qrStatus.textContent = t("qrUnknown");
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
      qrStatus.textContent = t("inviteCopied");
    } catch {
      if (qrManualInput) qrManualInput.value = uri;
      qrStatus.textContent = t("invitePlaced");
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
      // Looking at the number is how a user checks a key that changed.
      if (sn && peer) keyBook.set(peer.nodeId, { keyChanged: "" });
      safetySub.textContent = sn
        ? t("safetyCompare", { name: peer?.callsign || peerId })
        : t("safetyNoKey");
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

  // Voice notes and files: this app has no way to send them, so it takes none and says where they work.
  const composerNote = document.getElementById("composerNote");
  for (const id of ["chatAttachBtn", "chatVoiceNoteBtn"]) {
    document.getElementById(id).addEventListener("click", () => {
      composerNote.textContent = t("appOnlyMedia");
      composerNote.hidden = false;
    });
  }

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
    mapStatusPill.textContent = t("gpxImported", { n: imported, name: file.name });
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
      if (backupStatusNote) backupStatusNote.textContent = t("backupExported");
    } catch (err) {
      if (backupStatusNote) backupStatusNote.textContent = err.message || t("exportFailed");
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
      const before = { username: state.claimedUsername, authToken: state.authToken };
      state.callsign = restored.operatorCallsign;
      state.claimedUsername = restored.claimedUsername;
      dropOldAccountPush(before);
      const restoredPub = restored.ecPublicKey || restored.x25519PublicKey;
      const restoredPriv = restored.ecPrivateKey || restored.x25519PrivateKey;
      if (restoredPub && restoredPriv) {
        state.pubKeyB64 = restoredPub;
        state.privKeyB64 = restoredPriv;
        await ensureActiveSignedPreKey(true);
      }
      // The ID follows from the restored key. An older one in the backup moves to it.
      const identity = { privKeyB64: state.privKeyB64, pubKeyB64: state.pubKeyB64 };
      const plan = await planIdentityMove({
        previous: { nodeId: restored.nodeId, ...identity },
        next: identity,
        moves: state.moves
      });
      state.nodeId = plan.nodeId;
      state.moves = plan.moves;
      saveConfig({
        moves: state.moves,
        callsign: state.callsign,
        nodeId: state.nodeId,
        claimedUsername: state.claimedUsername,
        pubKeyB64: state.pubKeyB64,
        privKeyB64: state.privKeyB64
      });
      refreshHeaderIdentity();
      if (backupStatusNote) backupStatusNote.textContent = t("restored", { name: state.callsign, id: state.nodeId });
    } catch (err) {
      if (backupStatusNote) backupStatusNote.textContent = t("restoreFailed", { err: err.message || err });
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
    savePushLanguage(state.lang);
    renderPeersAndThreads();
    renderMessages();
    saveConfig({
      callsign: state.callsign,
      passphrase: state.passphrase,
      lang: state.lang
    });
    refreshHeaderIdentity();
  });

  document.getElementById("purgePeersBtn").addEventListener("click", () => {
    // Keys of verified contacts and of contacts with a chat are kept.
    for (const rec of keyBook.all()) {
      if (!rec.verified && !hasContact(state.messages, rec)) keyBook.forget(rec.nodeId);
    }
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
      accountSecretHint.textContent = t(accountRecoverMode ? "secretHintLogin" : "secretHintSignup");
    }
    accountSubmitBtn.textContent = accountRecoverMode ? t("signInSubmitBtn") : t("claimSubmitBtn");
    accountStatusBox.textContent = t(accountRecoverMode ? "modeLoginStatusExisting" : "modeSignupStatusNew");
  }

  function openAccountDialog() {
    setAccountMode(false);
    accountUsernameInput.value = state.claimedUsername || "";
    accountSecretInput.value = "";
    accountSecretInput.type = "password";
    if (toggleAccountSecretBtn) toggleAccountSecretBtn.textContent = t("show");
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
      toggleAccountSecretBtn.textContent = t(showing ? "show" : "hide");
      toggleAccountSecretBtn.setAttribute("aria-pressed", showing ? "false" : "true");
      toggleAccountSecretBtn.setAttribute("aria-label", t(showing ? "showPassword" : "hidePassword"));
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
    const before = { username: state.claimedUsername, authToken: state.authToken };
    accountSubmitBtn.disabled = true;
    accountStatusBox.textContent = t(accountRecoverMode ? "loggingIn" : "signingUp", { name: uname });
    try {
      if (accountRecoverMode) {
        const previous = { nodeId: state.nodeId, privKeyB64: state.privKeyB64, pubKeyB64: state.pubKeyB64 };
        const { username, vault } = await recoverUsernameAccount({ username: uname, secret });
        if (vault.priv !== state.privKeyB64 || vault.pub !== state.pubKeyB64) {
          state.ratchetSessions.clear();
        }
        state.claimedUsername = username;
        // Contacts of this browser, and of the account's older ID, get a proof signed by the key they know.
        const account = { privKeyB64: vault.priv, pubKeyB64: vault.pub };
        let plan = await planIdentityMove({ previous, next: account, moves: state.moves });
        plan = await planIdentityMove({ previous: { nodeId: vault.nid, ...account }, next: account, moves: plan.moves });
        state.nodeId = plan.nodeId;
        state.moves = plan.moves;
        state.callsign = vault.dn || `@${username}`;
        state.authToken = vault.tok || "";
        state.privKeyB64 = vault.priv;
        state.pubKeyB64 = vault.pub;
        const freshSpk = await ensureActiveSignedPreKey(true);
        state.peers.delete(normId(previous.nodeId));
        const keyAnnPkt = { dstNodeId: "BROADCAST", type: "KEY_ANNOUNCE", payload: buildKeyAnnouncePayload(state.pubKeyB64, freshSpk), senderPubKey: state.pubKeyB64, srcNodeId: state.nodeId, srcCallsign: state.callsign };
        sendLocalHostPacket(keyAnnPkt);
        cfRealtime.send(keyAnnPkt);
        saveConfig({
          claimedUsername: state.claimedUsername,
          nodeId: state.nodeId,
          moves: state.moves,
          callsign: state.callsign,
          authToken: state.authToken,
          privKeyB64: state.privKeyB64,
          pubKeyB64: state.pubKeyB64,
          vaultPassphraseV3Upgraded: secret.length >= 12 && !/^\d+$/.test(secret)
        });
        accountStatusBox.textContent = t("loggedIn", { name: username });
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
        accountStatusBox.textContent = t("signedUp", { name: res.username, key: res.recoveryKey });
      }
      dropOldAccountPush(before);
      refreshHeaderIdentity();
      refreshRelayRecord();
      cfRealtime.connect();
      startChannelRoom().then(() => setTimeout(sendChannelPresence, 1500));
    } catch (err) {
      accountStatusBox.textContent = t("errorMsg", { err: err?.message || t("requestFailed") });
    } finally {
      accountSubmitBtn.disabled = false;
    }
  });

  // This browser's push subscription belongs to the account it was turned on for, not to the next one.
  function dropOldAccountPush({ username, authToken }) {
    if (!username || username === state.claimedUsername) return;
    disableWebPush({ relayBase: DEFAULT_CLOUDFLARE_RELAY, username, authToken }).catch(() => {});
  }

  // VAPID Web Push controls
  const pushStatusNote = document.getElementById("pushStatusNote");
  document.getElementById("enablePushBtn").addEventListener("click", async () => {
    try {
      await enableWebPush({
        relayBase: DEFAULT_CLOUDFLARE_RELAY,
        username: state.claimedUsername,
        authToken: state.authToken
      });
      pushStatusNote.textContent = t("pushEnabled", { name: state.claimedUsername, kind: isStandalonePwa() ? t("standalonePwa") : t("browser") });
    } catch (err) {
      pushStatusNote.textContent = err?.message || t("pushFailed");
    }
  });
  document.getElementById("disablePushBtn").addEventListener("click", async () => {
    await disableWebPush({
      relayBase: DEFAULT_CLOUDFLARE_RELAY,
      username: state.claimedUsername,
      authToken: state.authToken
    });
    pushStatusNote.textContent = t("pushDisabled");
  });

  renderPeersAndThreads();
  renderMessages();
  await probeAndroidHotspotHost();
  if (state.claimedUsername && state.authToken) {
    refreshRelayRecord();
    cfRealtime.connect();
    startChannelRoom().then(() => setTimeout(sendChannelPresence, 1500));
  }
}

// For the service worker, which cannot read the page's settings.
function savePushLanguage(lang) {
  globalThis.caches?.open("pulsemesh-prefs")
    .then((cache) => cache.put("./pm-lang", new Response(lang)))
    .catch(() => {});
}

boot();
