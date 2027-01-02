// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import { t } from "../i18n.js";
import {
  decryptAccountVault,
  deriveLegacy100kVaultUnlockProof,
  deriveVaultUnlockProof,
  encryptAccountVault,
  hashVaultUnlockProof,
  isValidRecoveryKey,
  isValidVaultPassphrase,
  sha256LowerHex,
  signMessageWithEcKey
} from "../crypto/doubleRatchet.js";

export const DEFAULT_CLOUDFLARE_RELAY = "https://pulsemesh-username-relay.pulsemesh.workers.dev";

export function normalizeUsername(raw) {
  return String(raw || "")
    .trim()
    .replace(/^@/, "")
    .toLowerCase()
    .replace(/[^a-z0-9_-]/g, "")
    .slice(0, 24);
}

export function normalizeRecoveryKey(raw) {
  return String(raw || "").trim().toUpperCase().replace(/[^A-Z0-9]/g, "");
}

/**
 * Strong account passphrase validator shared identically with Android TacticalE2eeManager:
 * requires at least 12 characters (non-numeric, non-trivial). Short numeric PINs are rejected.
 */
export function isValidUniversalAccountSecret(raw) {
  return isValidVaultPassphrase(raw);
}

export function isValidLegacyAccountSecret(raw) {
  const s = String(raw || "").trim();
  return isValidVaultPassphrase(s) || isValidRecoveryKey(s) || /^\d{4,8}$/.test(s) || (s.length >= 6 && s.length <= 128);
}

export function randomHex(byteCount = 16) {
  const arr = globalThis.crypto.getRandomValues(new Uint8Array(byteCount));
  return Array.from(arr, (b) => b.toString(16).padStart(2, "0")).join("");
}

export function generateRecoveryKey() {
  const hex = randomHex(16).toUpperCase();
  const parts = [];
  for (let i = 0; i < 32; i += 4) parts.push(hex.slice(i, i + 4));
  return `PMRK-${parts.join("-")}`;
}

/** The relay answers GET /v1/users/:username with the record's fields themselves. */
export function publicRecord(data) {
  const record = data?.record || data;
  return record?.username && record.publicKeyBase64 ? record : null;
}

export async function lookupPublicUser(relayBase, username, { timeoutMs = 8000 } = {}) {
  const norm = normalizeUsername(username);
  if (norm.length < 3) return null;
  // Not AbortSignal.timeout: Safari before 16 does not have it.
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), timeoutMs);
  try {
    const res = await fetch(`${relayBase}/v1/users/${encodeURIComponent(norm)}`, {
      headers: { Accept: "application/json" },
      signal: abort.signal
    });
    // Only 404 says that there is no such name. Anything else is no answer.
    if (res.status === 404) return null;
    if (!res.ok) throw new Error(`lookup ${res.status}`);
    return publicRecord(await res.json());
  } finally {
    clearTimeout(timer);
  }
}

export async function claimUsernameAccount({
  relayBase = DEFAULT_CLOUDFLARE_RELAY,
  username,
  pin,
  nodeId,
  displayName,
  privKeyB64,
  pubKeyB64
}) {
  const norm = normalizeUsername(username);
  if (norm.length < 3) throw new Error(t("userLen"));
  const cleanPin = String(pin || "").trim();
  if (!isValidVaultPassphrase(cleanPin)) {
    throw new Error(t("strongPass"));
  }

  const saltHex = randomHex(16);
  const recoveryKey = generateRecoveryKey();
  const authToken = randomHex(32);
  const authVerifierHash = await sha256LowerHex(`PM_AUTH_V2:${authToken}`);
  const unlockProof = await deriveVaultUnlockProof(norm, cleanPin);
  const unlockVerifierHash = await hashVaultUnlockProof(unlockProof);

  const vaultPayload = {
    priv: privKeyB64,
    pub: pubKeyB64,
    nid: nodeId,
    dn: displayName || `@${norm}`,
    tok: authToken,
    rk: recoveryKey,
    ep: 1
  };
  const pinVault = await encryptAccountVault(norm, saltHex, cleanPin, vaultPayload);
  const recoveryVault = await encryptAccountVault(norm, saltHex, normalizeRecoveryKey(recoveryKey), vaultPayload);
  // Lets the Recovery Key alone open the account on a new device, as with accounts made on a phone.
  const recoveryVerifierHash = await hashVaultUnlockProof(
    await deriveVaultUnlockProof(norm, normalizeRecoveryKey(recoveryKey)));
  const claimedAt = Date.now();
  const canonical = `PM_CLAIM_V2|${norm}|${nodeId}|${pubKeyB64}|${claimedAt}`;
  const sig = await signMessageWithEcKey(privKeyB64, canonical);

  const res = await fetch(`${relayBase}/v1/users/claim`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      username: norm,
      nodeId,
      displayName: displayName || `@${norm}`,
      publicKeyBase64: pubKeyB64,
      saltHex,
      pinVault,
      recoveryVault,
      authVerifierHash,
      unlockVerifierHash,
      recoveryVerifierHash,
      claimedAt,
      sig
    })
  });
  const body = await res.json().catch(() => ({}));
  if (!res.ok) {
    throw new Error(body.error || `HTTP ${res.status}`);
  }
  return { username: norm, recoveryKey, authToken };
}

export async function recoverUsernameAccount({
  relayBase = DEFAULT_CLOUDFLARE_RELAY,
  username,
  secret
}) {
  const norm = normalizeUsername(username);
  if (norm.length < 3) throw new Error(t("userLen"));
  const cleanSecret = String(secret || "").trim();
  const isRecoveryKey = /^PMRK-/i.test(cleanSecret);
  if (!cleanSecret || (!isRecoveryKey && !isValidLegacyAccountSecret(cleanSecret))) {
    throw new Error(t("needSecret"));
  }
  const unlockSecret = isRecoveryKey ? normalizeRecoveryKey(cleanSecret) : cleanSecret;
  const unlockProof = await deriveVaultUnlockProof(norm, unlockSecret);
  const legacyUnlockProof = await deriveLegacy100kVaultUnlockProof(norm, unlockSecret);

  const res = await fetch(`${relayBase}/v1/users/${encodeURIComponent(norm)}/vault`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-PulseMesh-Unlock-Proof": unlockProof
    },
    body: JSON.stringify({ unlockProof, legacyUnlockProof })
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok || !data.ok) {
    throw new Error(data.error || t("vaultFail", { s: res.status }));
  }

  let vault = null;
  if (data.pinVault && !isRecoveryKey) {
    vault = await decryptAccountVault(norm, data.saltHex, cleanSecret, data.pinVault);
  }
  if (!vault && data.recoveryVault) {
    vault = await decryptAccountVault(norm, data.saltHex, normalizeRecoveryKey(cleanSecret), data.recoveryVault);
  }
  if (!vault) {
    throw new Error(t("wrongSecret"));
  }
  return { username: norm, vault };
}

export async function fetchTurnIceServers({
  relayBase = DEFAULT_CLOUDFLARE_RELAY,
  username,
  authToken
}) {
  const fallback = [{ urls: ["stun:stun.cloudflare.com:3478", "stun:stun.l.google.com:19302"] }];
  if (!username || !authToken) return fallback;
  try {
    const res = await fetch(`${relayBase}/v1/turn/credentials`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-PulseMesh-Auth": authToken
      },
      body: JSON.stringify({ username })
    });
    if (!res.ok) return fallback;
    const data = await res.json();
    if (Array.isArray(data.iceServers) && data.iceServers.length) return data.iceServers;
  } catch {
    // Fall back gracefully to STUN
  }
  return fallback;
}

// A socket cannot send headers, and a token in the URL ends up in logs: it is opened with a signed one-time code.
export async function buildRealtimeUrl({ relayBase, username, privKeyB64, room, fetchImpl = fetch, timeoutMs = 8000 }) {
  // A request without an answer would keep every reconnect waiting. Not AbortSignal.timeout: Safari before 16.
  const abort = new AbortController();
  let timer = null;
  const givenUp = new Promise((_, reject) => {
    timer = setTimeout(() => {
      abort.abort();
      reject(new Error("timeout"));
    }, timeoutMs);
  });
  const ask = async () => {
    const res = await fetchImpl(`${relayBase}/v1/users/${encodeURIComponent(username)}/challenge`, {
      method: "POST",
      signal: abort.signal
    });
    return { res, nonce: res.ok ? (await res.json()).nonce : "" };
  };
  const { res, nonce } = await Promise.race([ask(), givenUp]).finally(() => clearTimeout(timer));
  if (!nonce) throw new Error(`HTTP ${res.status}`);
  const sig = await signMessageWithEcKey(privKeyB64, `PM_AUTH_CHALLENGE|${username}|${nonce}`);
  const query = new URLSearchParams({ username, nonce, sig, room });
  return `${relayBase.replace(/^http/, "ws")}/v1/realtime/ws?${query}`;
}

export function createCloudflareRealtimeClient({
  relayBase = DEFAULT_CLOUDFLARE_RELAY,
  getCredentials,
  onMessage,
  onStatus,
  fetchImpl,
  challengeTimeoutMs
}) {
  let ws = null;
  let opening = null;
  let reconnectTimer = null;
  let pingTimer = null;
  let closedByUser = false;
  let retryMs = 2000;
  let lastRoom = "";
  let lastRxAt = 0;
  let resumeTimer = null;

  // "away" tells the relay not to count on a hidden page, so that the message is pushed as well.
  function sendPing() {
    if (ws && ws.readyState === WebSocket.OPEN) {
      const away = typeof document !== "undefined" && document.visibilityState === "hidden";
      try { ws.send(JSON.stringify({ type: "PING", ts: Date.now(), away })); } catch {}
    }
  }

  // iOS Safari freezes sockets while the PWA is backgrounded or the phone is locked, and
  // readyState can still say OPEN afterwards. On resume, probe with a PING and reconnect if
  // nothing comes back.
  function checkAlive() {
    if (closedByUser) return;
    if (!ws || ws.readyState !== WebSocket.OPEN) {
      if (reconnectTimer) clearTimeout(reconnectTimer);
      reconnectTimer = null;
      retryMs = 2000;
      connect(lastRoom);
      return;
    }
    const probeAt = Date.now();
    try { ws.send(JSON.stringify({ type: "PING", ts: probeAt })); } catch {}
    if (resumeTimer) clearTimeout(resumeTimer);
    resumeTimer = setTimeout(() => {
      resumeTimer = null;
      if (lastRxAt < probeAt && ws) {
        try { ws.close(); } catch {}
        ws = null;
        retryMs = 2000;
        connect(lastRoom);
      }
    }, 4000);
  }
  if (typeof document !== "undefined") {
    document.addEventListener("visibilitychange", () => {
      if (document.visibilityState === "visible") checkAlive();
      else sendPing();
    });
  }
  if (typeof window !== "undefined") {
    window.addEventListener("pageshow", checkAlive);
    window.addEventListener("online", checkAlive);
  }

  function disconnect() {
    closedByUser = true;
    if (reconnectTimer) clearTimeout(reconnectTimer);
    if (pingTimer) clearInterval(pingTimer);
    reconnectTimer = null;
    pingTimer = null;
    opening = null;
    if (ws) {
      try { ws.close(); } catch {}
      ws = null;
    }
    onStatus?.("offline");
  }

  function retryLater(room) {
    if (closedByUser) return;
    if (reconnectTimer) clearTimeout(reconnectTimer);
    reconnectTimer = setTimeout(() => {
      retryMs = Math.min(retryMs * 2, 30000);
      connect(room);
    }, retryMs);
  }

  async function connect(room = "") {
    closedByUser = false;
    lastRoom = room;
    const creds = getCredentials?.();
    if (!creds || !creds.username || !creds.authToken || !creds.privKeyB64) {
      onStatus?.("idle");
      return;
    }
    if (ws && (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING)) return;

    if (opening) return;
    const attempt = (opening = {});
    onStatus?.("connecting");
    let url = "";
    try {
      url = await buildRealtimeUrl({
        relayBase,
        username: creds.username,
        privKeyB64: creds.privKeyB64,
        room: room || `inbox:${creds.username}`,
        fetchImpl,
        timeoutMs: challengeTimeoutMs
      });
    } catch {}
    // Disconnected meanwhile.
    if (opening !== attempt) return;
    opening = null;
    if (!url) {
      onStatus?.("disconnected");
      retryLater(room);
      return;
    }

    try {
      ws = new WebSocket(url);
      ws.onopen = () => {
        retryMs = 2000;
        onStatus?.("connected");
        if (pingTimer) clearInterval(pingTimer);
        pingTimer = setInterval(sendPing, 25000);
        sendPing();
      };
      ws.onmessage = (ev) => {
        lastRxAt = Date.now();
        try {
          const msg = JSON.parse(ev.data);
          onMessage?.(msg);
        } catch {}
      };
      ws.onclose = () => {
        if (pingTimer) clearInterval(pingTimer);
        pingTimer = null;
        onStatus?.("disconnected");
        retryLater(room);
      };
      ws.onerror = () => {
        try { ws?.close(); } catch {}
      };
    } catch {
      onStatus?.("error");
    }
  }

  function send(obj) {
    if (!ws || ws.readyState !== WebSocket.OPEN) return false;
    ws.send(JSON.stringify(obj));
    return true;
  }

  return { connect, disconnect, send };
}
