// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

import com.kostadinosk.pulsemesh.service.WireMeshPacket

/** Static part of the multi-hop relay filter. Deduplication and per-source rate limits need state and stay with the caller. */
object ChatRelayEligibility {
    private val RELAYED_TYPES = setOf(
        "CHAT",
        "E2EE_DM",
        "CHAT_ACK",
        "CHAT_READ",
        "GROUP_INVITE",
        "GROUP_CHAT",
        "GROUP_LEAVE",
        "GROUP_JOIN",
        // An edit, unsend or reaction, encrypted like the message it changes.
        "MSG_CHANGE",
        "WAYPOINT",
        "SOS",
        "SOS_CLEAR",
        "QUICK_STATUS",
        "REACTION",
        "WEATHER_ALERT",
        "CALL_RING",
        "CALL_RINGING",
        "CALL_BUSY",
        "GROUP_CALL_INVITE",
        "CALL_INVITE",
        "CALL_ACCEPT",
        "CALL_ACCEPT_ACK",
        "CALL_END",
        "CALL_DECLINE",
        "WEBRTC_SIGNAL",
        "WEBRTC_OFFER",
        "WEBRTC_ANSWER",
        "WEBRTC_ICE",
        "KEY_REQ",
        "KEY_ANNOUNCE",
        "KEY_RESYNC",
        "USERNAME_CLAIM",
        "USERNAME_LOOKUP",
        "NODE_REPLACED",
        "TILE_REQ"
    )

    fun isEligible(packet: WireMeshPacket, selfNodeId: String): Boolean {
        val src = NodeIds.normalize(packet.srcNodeId)
        val self = NodeIds.normalize(selfNodeId)
        val dst = NodeIds.normalize(packet.dstNodeId)
        if (src.isBlank() || src == self) return false
        if (packet.ttl <= 1) return false
        if (packet.packetId.startsWith("ble_") || packet.packetId.startsWith("udp_hb_")) return false

        // Never flood-relay broadcast acks, nor unicast packets that already reached their destination (us).
        val isBroadcastDst = dst.isBlank() || dst == "ALL" || dst == "BROADCAST"
        if ((packet.type == "CHAT_ACK" || packet.type == "CHAT_READ") && (isBroadcastDst || dst == self)) return false
        if ((packet.type == "E2EE_DM" || packet.type == "MSG_CHANGE" || packet.type == "TILE_REQ" || packet.type == "KEY_RESYNC") && dst == self) return false

        return packet.type in RELAYED_TYPES
    }
}

object ConversationPreview {
    /** One-line chat-list preview. [voiceNoteDurationMs] reads the duration of a voice note payload, or null if unreadable. */
    fun format(rawContent: String?, voiceNoteDurationMs: (String) -> Long?): String? {
        if (rawContent.isNullOrBlank()) return null
        return when {
            rawContent.startsWith("[[PM_IMAGE]]:") -> {
                val payload = rawContent.removePrefix("[[PM_IMAGE]]:").trim()
                val caption = payload.substringAfter("||", "").trim()
                if (caption.isNotBlank()) "\uD83D\uDCF7 Photo: $caption" else "\uD83D\uDCF7 Tactical Photo"
            }
            rawContent.startsWith("[[PM_VOICENOTE]]:") -> {
                val sec = ((voiceNoteDurationMs(rawContent) ?: 1000L) / 1000L).coerceAtLeast(1L)
                "\uD83C\uDF99\uFE0F Voice note (${sec}s)"
            }
            rawContent.startsWith("[[PM_VOICEDROP]]:") || rawContent.startsWith("[[PM_AUDIO]]:") -> "\uD83C\uDF99\uFE0F Voice note"
            else -> rawContent
        }
    }
}
