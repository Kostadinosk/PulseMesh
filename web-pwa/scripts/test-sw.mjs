// The service worker's push notification: fixed text in the app's language, and a badge Android can draw.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { inflateSync } from "node:zlib";
import vm from "node:vm";
import { inboxPostQuery } from "../src/net/webPush.js";

const root = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
const read = (...p) => readFileSync(join(root, ...p), "utf8");

async function push({ saved, language = "en-US" }) {
  const handlers = {};
  const shown = [];
  const context = {
    self: {
      addEventListener: (type, fn) => (handlers[type] = fn),
      registration: { showNotification: async (title, options) => shown.push({ title, ...options }) },
      navigator: { language },
    },
    caches: { match: async (key) => (key === "./pm-lang" && saved ? { text: async () => saved } : undefined) },
    Response, URL,
  };
  vm.runInNewContext(read("web-pwa", "public", "sw.js"), context);
  let done;
  const data = { json: () => ({ title: "Mallory", body: "text from outside", url: "https://evil.example/" }), text: () => "x" };
  handlers.push({ data, waitUntil: (p) => (done = p) });
  await done;
  return shown[0];
}

const en = await push({});
assert.equal(en.title, "PulseMesh");
assert.equal(en.body, "You have a new PulseMesh message");
assert.equal(en.data.url, "./", "nothing in a push payload is shown or opened");
assert.equal(en.renotify, true, "a later message alerts again");

// Only what someone wrote, an SOS or a ring wakes a closed browser.
for (const type of ["CHAT", "E2EE_DM", "GROUP_CHAT", "SOS", "CALL_RING", "CALL_INVITE", "GROUP_CALL_INVITE"]) {
  assert.equal(inboxPostQuery(type), "", type);
}
for (const type of ["CHAT_ACK", "CHAT_READ", "CHAT_DELETE", "MSG_CHANGE", "KEY_REQ", "KEY_ANNOUNCE", "KEY_RESYNC", "CALL_END", "HEARTBEAT"]) {
  assert.equal(inboxPostQuery(type), "?wake=0", type);
}
const el = "Έχετε νέο μήνυμα στο PulseMesh";
assert.equal((await push({ language: "el-GR" })).body, el);
assert.equal((await push({ saved: "el" })).body, el);
assert.equal((await push({ saved: "en", language: "el-GR" })).body, en.body);

// The badge: RGBA, every visible pixel white, most of it see-through.
assert.equal(en.badge, "../assets/pulsemesh-badge.png");
const png = readFileSync(join(root, "docs", "assets", "pulsemesh-badge.png"));
const [width, height] = [png.readUInt32BE(16), png.readUInt32BE(20)];
assert.deepEqual([png[24], png[25], png[28]], [8, 6, 0], "8-bit RGBA, not interlaced");
const idat = [];
for (let at = 8; at < png.length; at += png.readUInt32BE(at) + 12) {
  if (png.toString("latin1", at + 4, at + 8) === "IDAT") idat.push(png.subarray(at + 8, at + 8 + png.readUInt32BE(at)));
}
const raw = inflateSync(Buffer.concat(idat));
const stride = width * 4;
const pixels = Buffer.alloc(stride * height);
for (let y = 0; y < height; y++) {
  const filter = raw[y * (stride + 1)];
  for (let x = 0; x < stride; x++) {
    const a = x >= 4 ? pixels[y * stride + x - 4] : 0;
    const b = y ? pixels[(y - 1) * stride + x] : 0;
    const c = y && x >= 4 ? pixels[(y - 1) * stride + x - 4] : 0;
    const p = a + b - c;
    const paeth = Math.abs(p - a) <= Math.abs(p - b) && Math.abs(p - a) <= Math.abs(p - c) ? a
      : Math.abs(p - b) <= Math.abs(p - c) ? b : c;
    pixels[y * stride + x] = raw[y * (stride + 1) + 1 + x] + [0, a, b, (a + b) >> 1, paeth][filter];
  }
}
let clear = 0;
for (let i = 0; i < pixels.length; i += 4) {
  if (pixels[i + 3] === 0) clear++;
  else assert.deepEqual([...pixels.subarray(i, i + 3)], [255, 255, 255], "the badge is white only");
}
assert.ok(clear > width * height / 2 && clear < width * height, "the badge has a transparent ground");

// The built copy has its cache named after the package version.
const { version } = JSON.parse(read("web-pwa", "package.json"));
const built = read("docs", "web", "sw.js");
assert.ok(built.includes(`"pulsemesh-web-v${version}"`), "cache name of docs/web/sw.js");
assert.ok(!built.includes("__VERSION__"));
const hotspot = read("app", "src", "main", "assets", "sw.js");
assert.ok(hotspot.includes(`"pulsemesh-web-v${version}"`), "cache name of the hotspot page's sw.js");
assert.ok(!hotspot.includes(`"../assets/pulsemesh-badge.png"\n]`), "the phone does not serve the badge");

console.log("Service worker OK");
