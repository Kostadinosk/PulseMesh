// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

const MAX_HELD_ROWS = 200;

/**
 * Reads the @username inbox. Anybody can post to it, so a row that does not open is dropped, unless the relay has
 * another key for the account than this device ([isKeyReplaced]; null: it could not say). Then it stays, and so does
 * what follows, as the relay deletes "up to" an ID. It is read again once the key here has changed. After
 * MAX_HELD_ROWS rows the hold ends, so that the inbox does not fill up.
 */
export async function drainInbox({ relayBase, user, authToken, privKeyB64, pubKeyB64, storage, fetchImpl = fetch, decrypt, handle, isKeyReplaced }) {
  const cursorKey = `pm_inbox_cursor_${user}`;
  const heldKey = `pm_inbox_held_${user}`;
  const url = `${relayBase}/v1/inbox/${encodeURIComponent(user)}`;
  const headers = { "X-PulseMesh-Auth": authToken };
  let cursor = Number(storage.getItem(cursorKey) || 0);
  let held = null;
  try { held = JSON.parse(storage.getItem(heldKey) || "null"); } catch {}
  if (held && held.key !== pubKeyB64) {
    cursor = Math.min(cursor, held.from - 1);
    storage.removeItem(heldKey);
    held = null;
  }
  const res = await fetchImpl(`${url}?after=${cursor}`, { method: "GET", headers });
  if (!res.ok) return { held: Boolean(held) };
  const { messages = [] } = await res.json();
  let replaced;
  for (const row of messages) {
    const id = Number(row.id) || 0;
    const plain = await decrypt(row.envelope, privKeyB64, user);
    if (!plain && !held) {
      replaced ??= await isKeyReplaced();
      // Not known: this row and the rest are read next time.
      if (replaced == null) break;
      if (replaced) held = { from: id, key: pubKeyB64, rows: 0 };
    }
    if (held) held.rows++;
    cursor = Math.max(cursor, id);
    if (plain) await handle(plain);
  }
  storage.setItem(cursorKey, String(cursor));
  if (held) storage.setItem(heldKey, JSON.stringify(held));
  const upTo = held && held.rows <= MAX_HELD_ROWS ? Math.min(cursor, held.from - 1) : cursor;
  if (messages.length && upTo > 0) {
    await fetchImpl(`${url}?upToId=${upTo}`, { method: "DELETE", headers }).catch(() => {});
  }
  return { held: Boolean(held) };
}
