// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

const NOT_SHARED = "Location not shared";

/**
 * The message on screen that this one repeats, or undefined: the hotspot and the internet room can both bring it.
 * The text is not compared, because the room copy can be without the coordinates.
 */
export function repeatedChat(messages, { packetId, threadId, from, sender }, norm) {
  if (!packetId) return undefined;
  return messages.find((m) => !m.isSelf && m.packetId === packetId && m.threadId === threadId
    // A row taken from the phone's state has the callsign only.
    && (m.from ? norm(m.from) === norm(from) : m.sender === sender));
}

/** True if [text] is [shown] with coordinates where [shown] says that they were not shared. */
export function fillsIn(shown, text) {
  const parts = String(shown).split(NOT_SHARED);
  if (parts.length < 2 || String(text).includes(NOT_SHARED)) return false;
  const literal = parts.map((part) => part.replace(/[.*+?^${}()|[\]\\]/g, "\\$&"));
  return new RegExp(`^${literal.join("[GPS ]*-?[0-9][-0-9.,;/°NSEW ]*")}$`).test(text);
}
