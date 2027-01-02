// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

import { t } from "../i18n.js";
import { DEFAULT_CLOUDFLARE_RELAY } from "./cloudflareRealtime.js";

// Packets that are news to their recipient. Android has the same list (service/PushWake.kt).
const PUSH_WAKE_TYPES = new Set([
  "CHAT", "E2EE_DM", "GROUP_CHAT", "SOS", "CALL_RING", "CALL_INVITE", "GROUP_CALL_INVITE"
]);

/** Added to the inbox post. The relay sends no web push for a receipt or another packet that is not a message. */
export function inboxPostQuery(type) {
  return PUSH_WAKE_TYPES.has(type) ? "" : "?wake=0";
}

export function isPushSupported() {
  return (
    typeof window !== "undefined" &&
    "serviceWorker" in navigator &&
    "PushManager" in window &&
    "Notification" in window
  );
}

export function isIosDevice() {
  if (typeof navigator === "undefined") return false;
  return /iPad|iPhone|iPod/.test(navigator.userAgent) ||
    (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1);
}

export function isStandalonePwa() {
  if (typeof window === "undefined") return false;
  return window.matchMedia?.("(display-mode: standalone)")?.matches || window.navigator.standalone === true;
}

export function urlBase64ToUint8Array(base64String) {
  const padding = "=".repeat((4 - (base64String.length % 4)) % 4);
  const base64 = (base64String + padding).replace(/-/g, "+").replace(/_/g, "/");
  const rawData = atob(base64);
  const out = new Uint8Array(rawData.length);
  for (let i = 0; i < rawData.length; i++) out[i] = rawData.charCodeAt(i);
  return out;
}

export async function enableWebPush({
  relayBase = DEFAULT_CLOUDFLARE_RELAY,
  username,
  authToken
}) {
  if (!isPushSupported()) {
    if (isIosDevice() && !isStandalonePwa()) {
      throw new Error(t("pushIos"));
    }
    throw new Error(t("pushUnsupported"));
  }
  if (!username || !authToken) {
    throw new Error(t("pushNeedUser"));
  }

  const keyRes = await fetch(`${relayBase}/v1/push/vapid-public-key`);
  const keyData = await keyRes.json().catch(() => ({}));
  if (!keyRes.ok || !keyData.enabled || !keyData.vapidPublicKey) {
    throw new Error(t("pushNoVapid"));
  }

  const perm = await Notification.requestPermission();
  if (perm !== "granted") {
    throw new Error(t("pushDenied"));
  }

  const reg = await navigator.serviceWorker.ready;
  let sub = await reg.pushManager.getSubscription();
  if (!sub) {
    sub = await reg.pushManager.subscribe({
      userVisibleOnly: true,
      applicationServerKey: urlBase64ToUint8Array(keyData.vapidPublicKey)
    });
  }

  const subRes = await fetch(`${relayBase}/v1/push/subscribe`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-PulseMesh-Auth": authToken
    },
    body: JSON.stringify({
      username,
      subscription: sub.toJSON()
    })
  });
  if (!subRes.ok) {
    const err = await subRes.json().catch(() => ({}));
    throw new Error(err.error || t("pushSubFailed", { s: subRes.status }));
  }
  return sub;
}

export async function disableWebPush({
  relayBase = DEFAULT_CLOUDFLARE_RELAY,
  username,
  authToken
}) {
  if (!isPushSupported()) return;
  const reg = await navigator.serviceWorker.ready;
  const sub = await reg.pushManager.getSubscription();
  const endpoint = sub ? sub.endpoint : "";
  if (sub) {
    await sub.unsubscribe().catch(() => {});
  }
  if (username && authToken) {
    await fetch(`${relayBase}/v1/push/subscribe`, {
      method: "DELETE",
      headers: {
        "Content-Type": "application/json",
        "X-PulseMesh-Auth": authToken
      },
      body: JSON.stringify({ username, endpoint })
    }).catch(() => {});
  }
}
