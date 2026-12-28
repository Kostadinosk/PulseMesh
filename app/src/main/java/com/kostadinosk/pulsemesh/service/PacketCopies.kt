// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import org.json.JSONObject
import java.security.MessageDigest

/*
 * How a copy of a packet that was seen already is known. A sender chooses the packet ID, and anyone who heard it can
 * send something else under it. For messages the ID alone therefore does not count: the content has to be the same,
 * so that a packet that did not open never uses up the ID of one that does. The same goes for the sound of a call,
 * whose IDs count up and can be guessed. And for the confirmation of a file, which has the same ID from every member of
 * a group.
 */

private val MESSAGE_TYPES = setOf("CHAT", "E2EE_DM", "GROUP_CHAT", "GROUP_INVITE", "GROUP_JOIN", "MSG_CHANGE", "CALL_AUDIO", "FILE_ACK")

/*
 * For an SOS and its clear, everything the signature check reads counts, the signature too. A copy that was forged,
 * or lost its signature (2.4.9 sends such a copy over L2CAP), never uses up the ID of the one that alarms.
 */
private fun copyKey(packetId: String, type: String, fields: () -> List<String>): String {
    if (packetId.isBlank() || (type !in MESSAGE_TYPES && !PeerKeyPolicy.isSosFamily(type))) return packetId
    val text = fields().joinToString("\u0000")
    val hash = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return "$packetId|" + hash.take(12).joinToString("") { "%02x".format(it) }
}

private fun sameDestination(dst: String) =
    PeerKeyPolicy.idHex(dst).let { if (it.isEmpty() || it == "BROADCAST") "ALL" else it }

private fun sosFields(type: String, src: String, vararg signed: String) =
    listOf(type.trim().uppercase(), PeerKeyPolicy.idHex(src)) + signed

internal fun packetCopyKey(packet: WireMeshPacket): String = copyKey(packet.packetId, packet.type) {
    if (PeerKeyPolicy.isSosFamily(packet.type)) return@copyKey sosFields(
        packet.type, packet.srcNodeId, packet.srcEphemeralId, packet.timestamp.toString(), packet.payload,
        packet.senderPubKey, packet.headerSig
    )
    listOf(
        packet.type, PeerKeyPolicy.idHex(packet.srcNodeId), sameDestination(packet.dstNodeId), packet.groupId,
        packet.payload, packet.senderPubKey, packet.encryptedKeysJson
    )
}

/** The same for a packet as it came from a radio or the relay. */
internal fun packetCopyKey(json: JSONObject, packetId: String, type: String, srcNodeId: String): String =
    copyKey(packetId, type) {
        if (PeerKeyPolicy.isSosFamily(type)) return@copyKey sosFields(
            type, srcNodeId, json.optString("ep"), json.optLong("ts", json.optLong("timestamp")).toString(),
            json.optString("payload").ifBlank { json.optString("p") },
            json.optString("pk").ifBlank { json.optString("senderPubKey") }, json.optString("sig")
        )
        listOf(
            type, PeerKeyPolicy.idHex(srcNodeId),
            sameDestination(json.optString("dstId").ifBlank { json.optString("dstNodeId") }.ifBlank { json.optString("dst") }),
            json.optString("groupId"),
            json.optString("payload").ifBlank { json.optString("p") },
            json.optString("pk").ifBlank { json.optString("senderPubKey") },
            json.optString("ekeys").ifBlank { json.optString("encryptedKeys") }
        )
    }
