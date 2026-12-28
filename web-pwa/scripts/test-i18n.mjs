// Every web text exists in English and Greek, and the page has no text outside the dictionary.
import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { TRANSLATIONS } from "../src/i18n.js";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const { en, el } = TRANSLATIONS;

assert.deepEqual(Object.keys(en).filter((k) => !el[k]), [], "keys without Greek");
assert.deepEqual(Object.keys(el).filter((k) => !en[k]), [], "keys without English");
for (const k of Object.keys(en)) {
  const names = (s) => (s.match(/\{\w+\}/g) || []).sort();
  assert.deepEqual(names(el[k]), names(en[k]), `placeholders of ${k}`);
}

const html = readFileSync(join(root, "index.html"), "utf8");
const sources = readdirSync(join(root, "src"), { recursive: true })
  .filter((f) => f.endsWith(".js") && f !== "i18n.js")
  .map((f) => readFileSync(join(root, "src", f), "utf8"));

const used = [...html.matchAll(/data-i18n(?:-[a-z-]+)?="(\w+)"/g)].map((m) => m[1]).filter((k) => k !== "keep");
for (const src of sources) used.push(...[...src.matchAll(/\bt\(\s*"(\w+)"/g)].map((m) => m[1]));
assert.deepEqual([...new Set(used)].filter((k) => !en[k]), [], "used keys that do not exist");

// Product names and technical tokens that read the same in both languages.
const SAME = /^(PulseMesh|SOS|QR|PING|GPX|Radar|Topo|Practical Tactical|Clean Messenger|Field Ops HUD|Frutiger Aero|English \(EN\)|Ελληνικά \(EL\)|@user|@kostas|:8443|00:00|!|\+|-|\.)$/;

const body = html.slice(html.indexOf("<body"), html.indexOf('<script type="module"'))
  .replace(/<!--[\s\S]*?-->/g, "")
  .replace(/<svg[\s\S]*?<\/svg>/g, "<svg></svg>");

const loose = [];
for (const m of body.matchAll(/<([a-z0-9]+)((?:\s+[^<>\s=]+(?:="[^"]*")?)*)\s*\/?>([^<]*)/g)) {
  const [, , attrs, text] = m;
  const s = text.replaceAll("&amp;", "&").trim();
  if (s && /[A-Za-z]{2}/.test(s) && !/\sdata-i18n="/.test(attrs) && !SAME.test(s)) loose.push(s);
  for (const [, name, value] of attrs.matchAll(/\s(placeholder|aria-label|title)="([^"]*)"/g)) {
    if (/[A-Za-z]{2}/.test(value) && !attrs.includes(`data-i18n-${name}="`) && !SAME.test(value)) loose.push(`${name}="${value}"`);
  }
}
for (const m of body.matchAll(/<\/[a-z0-9]+>([^<]*[A-Za-z]{3}[^<]*)/g)) {
  const s = m[1].trim();
  if (!SAME.test(s)) loose.push(s);
}
assert.deepEqual(loose, [], "page text outside the dictionary");

// Script writes to the screen go through t(): no sentence literals assigned to visible properties.
const literal = /(?:\.(?:textContent|innerText|placeholder|title)\s*=|setAttribute\("(?:aria-label|title|placeholder)",)\s*(?:[^;\n]*?[?:|]\s*)?["`]([^"`$]*[A-Za-z]{3,} [A-Za-z][^"`]*)["`]/g;
assert.deepEqual(sources.flatMap((s) => [...s.matchAll(literal)].map((m) => m[1])), [], "hard-coded screen text");

console.log(`i18n OK: ${Object.keys(en).length} keys in both languages`);
