// PulseMesh v2.5.0 Offline PWA Service Worker (iOS 16.4+ Web Push, Safari & Desktop)
const CACHE_NAME = "pulsemesh-web-v__VERSION__";
const TILE_CACHE = "pulsemesh-tiles-v155";
const APP_SHELL = [
  "./",
  "./index.html",
  "./manifest.json",
  "../assets/pulsemesh-logo.png",
  "../assets/pulsemesh-badge.png"
];
// The relay sends a push without content, so the notification text is fixed here.
const PUSH_TEXT = {
  en: "You have a new PulseMesh message",
  el: "Έχετε νέο μήνυμα στο PulseMesh"
};

self.addEventListener("install", (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME).then((cache) => cache.addAll(APP_SHELL)).catch(() => {})
  );
  self.skipWaiting();
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches.keys().then((keys) =>
      Promise.all(
        keys
          .filter((k) => k !== CACHE_NAME && k !== TILE_CACHE && k !== "pulsemesh-prefs")
          .map((k) => caches.delete(k))
      )
    )
  );
  self.clients.claim();
});

self.addEventListener("fetch", (event) => {
  const req = event.request;
  if (req.method !== "GET") return;
  const url = new URL(req.url);

  // Never intercept live WebSocket / SSE / local host API / APK beaming / CA profiles / Cloudflare Workers / ntfy
  if (
    url.pathname.startsWith("/api/") ||
    url.pathname.startsWith("/download/") ||
    url.pathname === "/ca.mobileconfig" ||
    url.pathname === "/ws" ||
    url.hostname.endsWith("ntfy.sh") ||
    url.hostname.endsWith("workers.dev")
  ) {
    return;
  }

  // App shell: network-first with instant offline cache fallback
  event.respondWith(
    fetch(req)
      .then((res) => {
        if (res && res.ok && url.origin === self.location.origin) {
          const clone = res.clone();
          caches.open(CACHE_NAME).then((cache) => cache.put(req, clone)).catch(() => {});
        }
        return res;
      })
      .catch(() => caches.match(req).then((r) => r || caches.match("./index.html")))
  );
});

self.addEventListener("push", (event) => {
  event.waitUntil(
    // The language chosen in the app, which the page leaves in the cache; else the browser's.
    caches.match("./pm-lang")
      .then((saved) => saved?.text())
      .then((saved) => {
        const lang = saved || self.navigator.language || "";
        return self.registration.showNotification("PulseMesh", {
          body: lang.startsWith("el") ? PUSH_TEXT.el : PUSH_TEXT.en,
          icon: "../assets/pulsemesh-logo.png",
          badge: "../assets/pulsemesh-badge.png",
          tag: "pulsemesh-msg",
          renotify: true,
          data: { url: "./" }
        });
      })
  );
});

self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  const targetUrl = (event.notification.data && event.notification.data.url) || "./";
  event.waitUntil(
    self.clients.matchAll({ type: "window", includeUncontrolled: true }).then((clients) => {
      for (const client of clients) {
        if ("focus" in client) return client.focus();
      }
      if (self.clients.openWindow) return self.clients.openWindow(targetUrl);
      return undefined;
    })
  );
});
