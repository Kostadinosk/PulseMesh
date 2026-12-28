/* Copyright (c) 2026 Konstantinos Kourtis - SPDX-License-Identifier: GPL-3.0-only */
// Layout checks in a real browser. Needs a globally installed Playwright and a fresh `npm run build`.
// Usage: node scripts/test-layout.mjs [screenshot-dir]. Nothing outside 127.0.0.1 can be reached.
import assert from "node:assert/strict";
import { execSync } from "node:child_process";
import fs from "node:fs";
import http from "node:http";
import { createRequire } from "node:module";
import path from "node:path";
import { fileURLToPath } from "node:url";

const require = createRequire(path.join(execSync("npm root -g").toString().trim(), "x.js"));
const { chromium } = require("playwright");

const html = fs.readFileSync(path.join(path.dirname(fileURLToPath(import.meta.url)), "../dist/index.html"));
const server = http.createServer((req, res) => {
  if (req.url !== "/") return res.writeHead(404).end();
  res.writeHead(200, { "content-type": "text/html; charset=utf-8" }).end(html);
});
await new Promise((done) => server.listen(0, "127.0.0.1", done));
const url = `http://127.0.0.1:${server.address().port}/`;
const shots = process.argv[2];
if (shots) fs.mkdirSync(shots, { recursive: true });

const browser = await chromium.launch({ args: ["--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1"] });

const now = Date.now();
const DM = "0xA1B2"; // a short ID, so that the app may send receipts to it without a saved key
const msg = (threadId, text, isSelf, minutesAgo, sender = isSelf ? "Me" : "Maria") => ({
  packetId: `t${minutesAgo}${isSelf}`, threadId, sender, text, isSelf,
  transport: "PMDR3 E2EE", deliveryStatus: isSelf ? "READ" : "", ts: now - minutesAgo * 60000
});
const messages = [
  msg(DM.length && `dm_${DM}`, "Are you close?", false, 5),
  msg(`dm_${DM}`, "Yes, about 10 minutes away.", true, 4),
  msg(`dm_${DM}`, "Great. I have water and the map.", false, 2),
  msg("dm_0x11223344", "See you at the north gate", false, 30, "Nikos")
];

async function open(width, height, { scheme = "light", rootFont, preset, seed = messages, hotspot } = {}) {
  const context = await browser.newContext({ viewport: { width, height }, colorScheme: scheme, hasTouch: width < 760 });
  await context.route("**/*", (route) => (route.request().url().startsWith(url) ? route.continue() : route.abort()));
  await context.routeWebSocket(/.*/, (ws) => ws.close());
  await context.addInitScript(([seed, preset, hotspot]) => {
    if (!localStorage.getItem("pm_msgs_v1")) localStorage.setItem("pm_msgs_v1", seed);
    if (preset) localStorage.setItem("pulsemesh_theme_preset", preset);
    if (hotspot) sessionStorage.setItem("pm_portal_token", "test-token");
  }, [JSON.stringify(seed), preset, Boolean(hotspot)]);
  const page = await context.newPage();
  if (hotspot) {
    // A stand-in for the Android hotspot host, all inside the browser: it takes what the app sends and can send to it.
    const json = (body) => ({ contentType: "application/json", body: JSON.stringify(body) });
    await page.route(`${url}api/info`, (route) => route.fulfill(json({ pulsemeshHost: true })));
    await page.route(`${url}api/register`, (route) => route.fulfill(json({})));
    await page.route(`${url}api/send`, (route) => {
      hotspot.sent.push(route.request().postDataJSON());
      route.fulfill(json({}));
    });
    await page.routeWebSocket(/127\.0\.0\.1.*\/ws$/, (ws) => {
      ws.onMessage((data) => {
        const msg = JSON.parse(data);
        if (msg.action === "send") return hotspot.sent.push(msg.data);
        hotspot.deliver = (pkt) => ws.send(JSON.stringify(pkt));
        ws.send(JSON.stringify({ event: "auth_ok" }));
      });
    });
  }
  const errors = [];
  page.on("pageerror", (e) => errors.push(e.message));
  await page.goto(url);
  await page.locator(".thread-item").nth(2).waitFor();
  if (rootFont) await page.addStyleTag({ content: `html{font-size:${rootFont}}` });
  return { context, page, errors };
}

const visible = (page, sel) => page.locator(sel).isVisible();
const openDm = (page) => page.locator(`.thread-item[data-thread-id="dm_${DM}"]`).click();
const tab = (page, name) => page.locator(`.nav-btn[data-tab="${name}"]`).click();

async function noSidewaysScroll(page, where) {
  const wide = await page.evaluate(() => {
    const out = [];
    for (const el of [document.documentElement, ...document.querySelectorAll(".app-shell, .tab-pane.active, .chat-view, .thread-list, .message-log, .top-bar, .chat-head, .composer, .bottom-nav")]) {
      if (el.checkVisibility() && el.scrollWidth > el.clientWidth + 1) out.push(el.id || el.className || el.tagName);
    }
    for (const el of document.querySelectorAll("button, label.btn, input:not([type=file]), h1, h2")) {
      const r = el.getBoundingClientRect();
      if (el.checkVisibility() && r.width && (r.right > innerWidth + 1 || r.left < -1) && !el.classList.contains("msg-del")) out.push(el.id || el.textContent.slice(0, 20));
    }
    return out;
  });
  assert.deepEqual(wide, [], `sideways overflow: ${where}`);
}

async function bigButtons(page, where) {
  const small = await page.evaluate(() => {
    const scope = document.querySelector("dialog[open]") || document;
    return [...scope.querySelectorAll("button, label.btn, a.btn")]
      .filter((el) => el.checkVisibility())
      .map((el) => [el.id || el.textContent.trim().slice(0, 20), el.getBoundingClientRect()])
      .filter(([, r]) => r.width < 43.5 || r.height < 43.5)
      .map(([name, r]) => `${name} ${Math.round(r.width)}x${Math.round(r.height)}`);
  });
  assert.deepEqual(small, [], `buttons under 44x44: ${where}`);
}

const sosReachable = async (page, where) => {
  const n = await page.locator("#topSosBtn:visible, #chatSosBtn:visible").count();
  assert.ok(n >= 1, `no SOS button: ${where}`);
  await page.locator("#topSosBtn:visible, #chatSosBtn:visible").first().click();
  assert.ok(await visible(page, "#sosDialog"), `SOS does not open: ${where}`);
  await page.keyboard.press("Escape");
};

const tests = {
  async "phone shows only the list, then only the chat, and Back returns"() {
    const { context, page, errors } = await open(390, 844);
    assert.ok(await visible(page, "#threadListContainer"));
    assert.ok(!(await visible(page, "#messageLogContainer")), "chat shows beside the list");
    assert.equal(await page.locator(".thread-item").first().getAttribute("data-thread-id"), "channel_primary");
    await openDm(page);
    assert.ok(await visible(page, "#messageLogContainer"));
    assert.ok(!(await visible(page, "#threadListContainer")), "list shows beside the chat");
    assert.ok(await visible(page, "#chatBackBtn"));
    await page.goBack();
    assert.ok(await visible(page, "#threadListContainer"), "browser Back does not return to the list");
    assert.ok(!(await visible(page, "#messageLogContainer")));
    await openDm(page);
    await page.click("#chatBackBtn");
    assert.ok(await visible(page, "#threadListContainer"), "Back button does not return to the list");
    await page.goForward();
    assert.ok(await visible(page, "#messageLogContainer"), "browser Forward does not reopen the chat");
    assert.deepEqual(errors, []);
    await context.close();
  },
  async "wide screens show list and chat side by side"() {
    const { context, page } = await open(1280, 800);
    assert.ok((await visible(page, "#threadListContainer")) && (await visible(page, "#messageLogContainer")));
    await openDm(page);
    assert.ok((await visible(page, "#threadListContainer")) && (await visible(page, "#messageLogContainer")));
    assert.ok(!(await visible(page, "#chatBackBtn")));
    await context.close();
  },
  async "delete chat is only in a menu and asks first"() {
    const { context, page } = await open(390, 844);
    await openDm(page);
    assert.ok(!(await visible(page, "#deleteActiveThreadBtn")));
    await page.click("#chatMenuBtn");
    await page.click("#deleteActiveThreadBtn");
    assert.ok(await visible(page, "#confirmActionDialog"));
    await bigButtons(page, "confirm dialog");
    await page.click('#confirmActionDialog button[value="cancel"]');
    assert.equal(await page.locator(".msg-bubble:not(.old-address)").count(), 3);
    await page.click("#chatMenuBtn");
    await page.click("#deleteActiveThreadBtn");
    await page.click("#confirmLocalBtn");
    await page.locator("#threadListContainer").waitFor();
    assert.equal(await page.locator(`.thread-item[data-thread-id="dm_${DM}"]`).count(), 0);
    await context.close();
  },
  async "buttons are at least 44x44 and SOS is on every screen"() {
    for (const width of [390, 1280]) {
      const { context, page } = await open(width, width < 760 ? 844 : 800);
      for (const name of ["chats", "map", "voice", "settings"]) {
        await tab(page, name);
        await bigButtons(page, `${name} ${width}`);
        await sosReachable(page, `${name} ${width}`);
      }
      await tab(page, "chats");
      await page.click("#newChatBtn");
      await bigButtons(page, "new chat");
      await page.keyboard.press("Escape");
      await openDm(page);
      await bigButtons(page, `open chat ${width}`);
      await sosReachable(page, `open chat ${width}`);
      await page.click("#chatMenuBtn");
      await bigButtons(page, "chat menu");
      await context.close();
    }
  },
  async "unread counts show per chat and clear when the chat is on screen"() {
    const hotspot = { sent: [] };
    const seed = messages.map((m) => (m.threadId === `dm_${DM}` && !m.isSelf ? { ...m, unread: true } : m));
    const { context, page, errors } = await open(390, 844, { seed, hotspot });
    const badge = (id) => page.locator(`.thread-item[data-thread-id="${id}"] em`);
    const count = async (id) => ((await badge(id).count()) ? parseInt(await badge(id).textContent(), 10) : 0);
    const reads = () => hotspot.sent.filter((p) => p.type === "CHAT_READ").length;
    for (let i = 0; i < 100 && !hotspot.deliver; i++) await page.waitForTimeout(50);
    assert.ok(hotspot.deliver, "the stand-in host got no connection");
    let n = 0;
    const receive = async () => {
      const id = `in${++n}`;
      hotspot.deliver({ type: "CHAT", packetId: id, srcNodeId: "0x55667788", srcCallsign: "Alex", dstNodeId: "ALL", payload: `hello ${id}` });
      await page.locator("#messageLogContainer", { hasText: `hello ${id}` }).waitFor({ state: "attached" });
    };
    assert.equal(await count(`dm_${DM}`), 2);
    assert.equal(await count("dm_0x11223344"), 0);
    // The Everyone chat is the active one, but on a phone it is behind the list.
    await receive();
    await receive();
    assert.equal(await count("channel_primary"), 2);
    await page.locator('.thread-item[data-thread-id="channel_primary"]').click();
    await page.click("#chatBackBtn");
    assert.equal(await count("channel_primary"), 0);
    assert.equal(await count(`dm_${DM}`), 2, "opening one chat cleared another");
    assert.equal(reads(), 0);
    await openDm(page);
    await page.click("#chatBackBtn");
    assert.equal(await count(`dm_${DM}`), 0);
    for (let i = 0; i < 100 && !reads(); i++) await page.waitForTimeout(50);
    assert.ok(reads() > 0, "no read receipt when the chat came on screen");
    // On a wide screen the open chat counts only while another tab covers it.
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.locator('.thread-item[data-thread-id="channel_primary"]').click();
    await receive();
    assert.equal(await count("channel_primary"), 0);
    await tab(page, "map");
    await receive();
    assert.equal(await count("channel_primary"), 1);
    await tab(page, "chats");
    assert.equal(await count("channel_primary"), 0);
    assert.deepEqual(errors, []);
    await context.close();
  },
  async "every style has the layout, Liquid Glass is the default and a saved style is kept"() {
    for (const preset of [undefined, "liquid-glass", "practical", "messenger", "field-ops", "aero"]) {
      const { context, page } = await open(390, 844, { preset });
      const shown = () => page.evaluate(() => [document.documentElement.dataset.preset, localStorage.getItem("pulsemesh_theme_preset")]);
      assert.deepEqual(await shown(), [preset || "liquid-glass", preset || null]);
      assert.ok(!(await visible(page, "#messageLogContainer")), `chat beside the list: ${preset}`);
      await bigButtons(page, `list ${preset}`);
      await noSidewaysScroll(page, `list ${preset}`);
      await openDm(page);
      assert.ok(!(await visible(page, "#threadListContainer")), `list beside the chat: ${preset}`);
      await bigButtons(page, `chat ${preset}`);
      await noSidewaysScroll(page, `chat ${preset}`);
      await context.close();
    }
  },
  async "nothing scrolls sideways at 320px or with text at 200%"() {
    for (const [width, rootFont] of [[320], [320, "200%"], [390, "200%"]]) {
      const { context, page } = await open(width, 640, { rootFont });
      const where = `${width} ${rootFont || ""}`;
      for (const name of ["chats", "map", "voice", "settings"]) {
        await tab(page, name);
        await noSidewaysScroll(page, `${name} ${where}`);
        await sosReachable(page, `${name} ${where}`);
      }
      await tab(page, "chats");
      await openDm(page);
      await noSidewaysScroll(page, `open chat ${where}`);
      await sosReachable(page, `open chat ${where}`);
      await context.close();
    }
  }
};

let failed = 0;
for (const [name, run] of Object.entries(tests)) {
  try {
    await run();
    console.log(`PASS ${name}`);
  } catch (err) {
    failed++;
    console.log(`FAIL ${name}\n     ${err.message.split("\n").slice(0, 6).join("\n     ")}`);
  }
}

if (shots) {
  const seed = messages.map((m) => (m.threadId === `dm_${DM}` && !m.isSelf ? { ...m, unread: true } : m));
  for (const preset of ["liquid-glass", "practical", "messenger", "field-ops", "aero"]) {
    for (const [width, height] of [[390, 844], [1280, 800]]) {
      for (const scheme of ["light", "dark"]) {
        const { context, page } = await open(width, height, { scheme, preset, seed });
        const save = (name) => page.screenshot({ path: path.join(shots, `${preset}-${name}-${width}-${scheme}.png`) });
        await save("list");
        await openDm(page);
        await page.mouse.move(0, 0);
        await page.waitForTimeout(300);
        await save("chat");
        await context.close();
      }
    }
  }
}

await browser.close();
server.close();
process.exit(failed ? 1 : 0);
