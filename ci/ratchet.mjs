// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only
//
// Fails when a maintainability number goes above ci/ratchet-baseline.json.
//   node ci/ratchet.mjs            check
//   node ci/ratchet.mjs --update   write lower numbers into the baseline (never higher ones)

import { existsSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { join } from 'node:path';

const root = fileURLToPath(new URL('..', import.meta.url));
const main = join(root, 'app/src/main/java');
const baselinePath = join(root, 'ci/ratchet-baseline.json');

const sources = readdirSync(main, { recursive: true })
  .filter((f) => f.endsWith('.kt'))
  .map((f) => ({ path: f, text: readFileSync(join(main, f), 'utf8') }));

const count = (re) => sources.reduce((n, s) => n + (s.text.match(re)?.length ?? 0), 0);

// A literal with letters handed straight to the screen. Translated texts go through say(...) and do not match.
const uiLiteral = /(?:\bText\(\s*(?:text\s*=\s*)?|\b(?:contentDescription|placeholderText)\s*=\s*)"((?:[^"\\\n]|\\.)*)"/g;
const hardCodedUiStrings = sources.reduce((n, s) => n + [...s.text.matchAll(uiLiteral)]
  .filter((m) => /\p{L}/u.test(m[1].replace(/\$\{[^}]*\}|\$\w+|\\./g, ''))).length, 0);

const viewModel = sources.find((s) => s.path.endsWith('MeshViewModel.kt'));
const now = {
  meshViewModelLines: viewModel.text.split('\n').length - 1,
  runCatching: count(/\brunCatching\b/g),
  silentCatches: count(/\bcatch \(_:/g),
  hardCodedUiStrings,
};

const base = existsSync(baselinePath) ? JSON.parse(readFileSync(baselinePath, 'utf8')) : null;

if (process.argv.includes('--update')) {
  const next = Object.fromEntries(Object.entries(now).map(([k, v]) => [k, Math.min(v, base?.[k] ?? v)]));
  writeFileSync(baselinePath, JSON.stringify(next, null, 2) + '\n');
  console.log('Baseline written:', next);
} else if (!base) {
  console.error('No baseline: run node ci/ratchet.mjs --update');
  process.exit(1);
}

const limit = JSON.parse(readFileSync(baselinePath, 'utf8'));
let failed = false;
for (const [name, value] of Object.entries(now)) {
  const max = limit[name];
  const up = !(value <= max);
  failed ||= up;
  console.log(`${up ? 'UP  ' : 'ok  '}${name}: ${value} (limit ${max})`);
}
if (failed) process.exit(1);
