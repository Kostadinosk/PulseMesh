// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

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
