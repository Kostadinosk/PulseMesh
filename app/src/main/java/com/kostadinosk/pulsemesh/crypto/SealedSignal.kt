// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.crypto

import org.json.JSONObject

/**
 * Private call signals (ring, accept, hang-up, WebRTC offer/answer/ICE) must never sit in the shared channel
 * room readable with the app-wide key. When they have to travel through that room they are sealed to the
 * recipient's public key (the same ephemeral-static ECDH envelope as the @username inbox, labelled with the
 * recipient's node ID instead of a username) and wrapped in a `SEALED_SIGNAL` packet.
 */
object SealedSignal {
    const val TYPE = "SEALED_SIGNAL"

    val PRIVATE_TYPES: Set<String> = setOf(
        "CALL_RING", "CALL_RINGING", "CALL_ACCEPT", "CALL_ACCEPT_ACK", "CALL_END", "CALL_DECLINE", "CALL_BUSY",
        "WEBRTC_SIGNAL", "RTC_OFFER", "RTC_ANSWER", "RTC_ICE"
    )

    fun isPrivateType(type: String): Boolean = type in PRIVATE_TYPES

    /** Same label on every platform: `node-` + the node ID without `0x`, lower case letters and digits, 18 max. */
    fun nodeLabel(nodeId: String): String =
        "node-" + nodeId.trim().lowercase().removePrefix("0x").filter { it in 'a'..'z' || it in '0'..'9' }.take(18)

    private fun isDirectTarget(dstNodeId: String): Boolean =
        dstNodeId.isNotBlank() && !dstNodeId.equals("ALL", true) && !dstNodeId.equals("BROADCAST", true)

    /**
     * The packet to put in the channel room for [inner], or null when it must not go there at all
     * (not addressed to one phone, or we do not hold that phone's public key).
     */
    fun wrapForChannelRoom(inner: JSONObject, recipientPublicKeyBase64: String): JSONObject? {
        val dst = inner.optString("dstNodeId")
        if (!isDirectTarget(dst) || recipientPublicKeyBase64.isBlank()) return null
        val envelope = TacticalE2eeManager.encryptUsernameInboxEnvelope(inner.toString(), recipientPublicKeyBase64, nodeLabel(dst))
        if (envelope.isBlank()) return null
        return JSONObject()
            .put("packetId", inner.optString("packetId"))
            .put("srcNodeId", inner.optString("srcNodeId"))
            .put("srcCallsign", inner.optString("srcCallsign"))
            .put("dstNodeId", dst)
            .put("type", TYPE)
            .put("payload", envelope)
            .put("ttl", inner.optInt("ttl", 7))
            .put("hops", inner.optInt("hops", 0))
            .put("timestamp", inner.optLong("timestamp", System.currentTimeMillis()))
    }

    /** The sealed packet's inner JSON text if it is addressed to this phone and opens, otherwise null. */
    fun open(sealed: JSONObject, myNodeId: String, myPrivateKeyBase64: String): String? {
        val dst = sealed.optString("dstNodeId").ifBlank { sealed.optString("dstId") }
        // The sender may know this phone by its four characters only, and labels the envelope with what it knows.
        val label = nodeLabel(dst)
        if (label != nodeLabel(myNodeId) && label != nodeLabel(nodeLabel(myNodeId).takeLast(4))) return null
        val envelope = sealed.optString("payload").ifBlank { sealed.optString("p") }
        val plain = TacticalE2eeManager.decryptUsernameInboxEnvelope(envelope, myPrivateKeyBase64, label) ?: return null
        return plain.takeIf { it.startsWith("{") }
    }
}
