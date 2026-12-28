// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/**
 * Reads the @username inbox. A row that does not open (another device changed the account's key) stays on the relay,
 * and so does everything after it: the relay deletes "up to" an ID. It is read again once the key here has changed.
 */
export async function drainInbox({ relayBase, user, authToken, privKeyB64, pubKeyB64, storage, fetchImpl = fetch, decrypt, handle }) {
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
  for (const row of messages) {
    const id = Number(row.id) || 0;
    const plain = await decrypt(row.envelope, privKeyB64, user);
    cursor = Math.max(cursor, id);
    if (plain) await handle(plain);
    else if (!held || id < held.from) held = { from: id, key: pubKeyB64 };
  }
  storage.setItem(cursorKey, String(cursor));
  if (held) storage.setItem(heldKey, JSON.stringify(held));
  const upTo = held ? Math.min(cursor, held.from - 1) : cursor;
  if (messages.length && upTo > 0) {
    await fetchImpl(`${url}?upToId=${upTo}`, { method: "DELETE", headers }).catch(() => {});
  }
  return { held: Boolean(held) };
}
