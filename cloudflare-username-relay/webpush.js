/**
 * Web Push wakeups (RFC 8030) with VAPID (RFC 8292). A push has no body: it says only that something arrived, so no
 * message, name or key reaches a push service. Off unless VAPID_PUBLIC_KEY and VAPID_PRIVATE_KEY are set.
 */

// The push services of the browsers. Endpoints come from users, so the relay calls no other host.
const PUSH_HOSTS = ["fcm.googleapis.com"];
const PUSH_DOMAINS = [".push.services.mozilla.com", ".push.apple.com", ".notify.windows.com"];
const TOKEN_LIFETIME_S = 11 * 60 * 60;
// How long a push service keeps a wakeup for a device that is off.
const PUSH_TTL_S = 24 * 60 * 60;
const WAKE_INTERVAL_MS = 60 * 1000;
const PUSH_TIMEOUT_MS = 10 * 1000;
// Who a push service may contact about this sender. Apple refuses a token without it.
const SUBJECT = "https://github.com/Kostadinosk/PulseMesh";

export function isAllowedPushEndpoint(url) {
  let parsed;
  try {
    parsed = new URL(url);
  } catch {
    return false;
  }
  const { protocol, hostname, port, username, password } = parsed;
  if (protocol !== "https:" || port || username || password) return false;
  return PUSH_HOSTS.includes(hostname) || PUSH_DOMAINS.some((domain) => hostname.endsWith(domain));
}

const base64url = (bytes) =>
  btoa(String.fromCharCode(...new Uint8Array(bytes))).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
const fromBase64url = (text) => Uint8Array.from(atob(text.replace(/-/g, "+").replace(/_/g, "/")), (c) => c.charCodeAt(0));
const encodeJson = (value) => base64url(new TextEncoder().encode(JSON.stringify(value)));

// The keys in the form `npx web-push generate-vapid-keys` prints: the 65 byte public point and the 32 byte scalar.
export async function vapidHeaders(endpoint, env, now) {
  const publicKey = String(env.VAPID_PUBLIC_KEY || "").trim();
  const point = fromBase64url(publicKey);
  const key = await crypto.subtle.importKey(
    "jwk",
    {
      kty: "EC",
      crv: "P-256",
      x: base64url(point.slice(1, 33)),
      y: base64url(point.slice(33, 65)),
      d: String(env.VAPID_PRIVATE_KEY || "").trim(),
    },
    { name: "ECDSA", namedCurve: "P-256" },
    false,
    ["sign"]
  );
  const unsigned = `${encodeJson({ typ: "JWT", alg: "ES256" })}.${encodeJson({
    aud: new URL(endpoint).origin,
    exp: Math.floor(now / 1000) + TOKEN_LIFETIME_S,
    sub: SUBJECT,
  })}`;
  const signature = await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, key, new TextEncoder().encode(unsigned));
  return new Headers({
    Authorization: `vapid t=${unsigned}.${base64url(signature)}, k=${publicKey}`,
    TTL: String(PUSH_TTL_S),
    Urgency: "high",
  });
}

export async function sendWakeup(env, username, fetchImpl) {
  if (!env.VAPID_PUBLIC_KEY || !env.VAPID_PRIVATE_KEY) return;
  const { results } = await env.DB.prepare("SELECT endpoint FROM push_subscriptions WHERE username = ?")
    .bind(username)
    .all();
  if (!results.length) return;
  const now = Date.now();
  // One statement, so that messages arriving together send one push. No row back means one was sent just now.
  const due = await env.DB.prepare(
    `INSERT INTO rate_limits (bucket, hits, window_start) VALUES (?1, 1, ?2)
     ON CONFLICT(bucket) DO UPDATE SET window_start = ?2 WHERE ?2 - window_start >= ?3
     RETURNING hits`
  )
    .bind(`push_wake:${username}`, now, WAKE_INTERVAL_MS)
    .first();
  if (!due) return;

  const remove = (endpoint) =>
    env.DB.prepare("DELETE FROM push_subscriptions WHERE username = ? AND endpoint = ?").bind(username, endpoint).run();
  await Promise.all(results.map(async ({ endpoint }) => {
    // Rows stored before the host check existed.
    if (!isAllowedPushEndpoint(endpoint)) return remove(endpoint);
    const headers = await vapidHeaders(endpoint, env, now);
    let response;
    try {
      // A redirect is not followed: it could lead to any host.
      response = await fetchImpl(endpoint, {
        method: "POST",
        headers,
        redirect: "manual",
        signal: AbortSignal.timeout(PUSH_TIMEOUT_MS),
      });
    } catch {
      return; // Unreachable for now; the next message tries again.
    }
    if (response.status === 404 || response.status === 410) await remove(endpoint);
  }));
}
