// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/** Which packets of the shared channel room this app acts on. Voice goes its own way (see walkie.js). */
const PRESENCE = new Set(["HEARTBEAT", "GPS_BEACON", "KEY_ANNOUNCE", "NODE_REPLACED"]);
/** Everyone is meant: an SOS and its end. They are judged by their signature like any other. */
const FOR_EVERYONE = new Set(["SOS", "SOS_CLEAR"]);
const VOICE = new Set(["VOICE", "VOICE_STREAM", "CALL_AUDIO"]);

export function takesFromChannel(type, dst, toMe) {
  if (PRESENCE.has(type)) return true;
  if (toMe) return !VOICE.has(type);
  return FOR_EVERYONE.has(type) && /^(ALL|BROADCAST)$/i.test(String(dst));
}
