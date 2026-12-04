// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import com.kostadinosk.pulsemesh.util.currentTimeMillis

data class WireMeshPacket(
    val packetId: String,
    val srcNodeId: String,
    val srcCallsign: String,
    val dstNodeId: String, // "BROADCAST", "ALL", or specific nodeId or groupId
    val type: String,      // "CHAT", "E2EE_DM", "GROUP_INVITE", "GROUP_CHAT", "GPS_BEACON", "SOS", "VOICE_STREAM", "VOICE_PTT", "CALL_RING", "CALL_ACCEPT", "CALL_DECLINE", "CALL_END", "HOTSPOT_INFO", "HOTSPOT_AUTO_JOIN", "HEARTBEAT"
    val payload: String,
    val ttl: Int = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
    val hops: Int = 0,
    val lat: Double? = null,
    val lng: Double? = null,
    val accuracy: Float? = null,
    val altitude: Double? = null,
    val battery: Int? = null,
    val timestamp: Long = currentTimeMillis(),
    val sourceTransport: String = "",
    val rssiDbm: Int? = null,
    val groupId: String = "",
    val groupName: String = "",
    val memberIdsCsv: String = "",
    val senderPubKey: String = "",
    val encryptedKeysJson: String = "",
    val srcUsername: String = "",
    val dstUsername: String = "",
    val isGateway: Boolean = false,
    val srcEphemeralId: String = "",
    val headerSig: String = ""
)
