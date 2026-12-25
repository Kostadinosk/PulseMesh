// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import kotlinx.coroutines.flow.update

/** Handles `"WAYPOINT"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleWaypoint(c: IncomingPacketContext): Boolean {
    with(c) {
        val wpObj = runCatching { org.json.JSONObject(packet.payload) }.getOrNull()
        val wpId = wpObj?.optString("id")?.ifBlank { packet.packetId } ?: packet.packetId
        // "SOS-" pins come only from signed SOS packets; an unsigned waypoint must not replace one.
        if (wpId.trim().startsWith("SOS-", ignoreCase = true)) {
            _uiState.update { it.copy(nodes = updatedNodes, activePeerCount = peerCount) }
            return true
        }
        val wpTitle = wpObj?.optString("title")?.ifBlank { "Tactical Pin" } ?: packet.payload.ifBlank { "Tactical Pin" }
        val wpTypeStr = wpObj?.optString("type").orEmpty()
        val wpType = runCatching { WaypointType.valueOf(wpTypeStr) }.getOrDefault(WaypointType.RALLY)
        val wpLat = wpObj?.optDouble("lat", packet.lat ?: 0.0) ?: (packet.lat ?: 0.0)
        val wpLon = wpObj?.optDouble("lon", packet.lng ?: 0.0) ?: (packet.lng ?: 0.0)
        val creator = wpObj?.optString("creator")?.ifBlank { effectiveCallsign } ?: effectiveCallsign
        val wpTs = wpObj?.optLong("ts", packet.timestamp) ?: packet.timestamp

        if (wpLat != 0.0 || wpLon != 0.0) {
            val incomingWp = TacticalWaypoint(
                id = wpId,
                title = wpTitle,
                type = wpType,
                latitude = wpLat,
                longitude = wpLon,
                creatorCallsign = creator,
                timestamp = wpTs,
                payloadHex = "0x${wpId.hashCode().toUInt().toString(16).uppercase()}"
            )
            val wpPkt = MeshPacket(
                id = packet.packetId,
                sourceId = peerNode?.id ?: canonicalSrcId,
                destId = "ALL",
                sourceCallsign = effectiveCallsign,
                type = PacketType.WAYPOINT,
                content = "SHARED PIN [$wpTypeStr]: $wpTitle @ ${String.format("%.4f", wpLat)}, ${String.format("%.4f", wpLon)}",
                hops = receivedHops,
                rssiDbm = resolvedRssiDbm,
                transport = "Shared Map Pin",
                rawHexBadge = "[WAYPOINT | $canonicalSrcId->ALL | Hop $receivedHops]",
                isIncoming = true,
                waypointData = incomingWp
            )
            _uiState.update { current ->
                val dedupWps = current.waypoints.filterNot { it.id == incomingWp.id } + incomingWp
                current.copy(
                    nodes = updatedNodes,
                    activePeerCount = peerCount,
                    waypoints = dedupWps,
                    packets = listOf(wpPkt) + current.packets
                )
            }
            triggerHaptic(50)
        } else {
            _uiState.update {
                it.copy(
                    nodes = updatedNodes,
                    activePeerCount = peerCount
                )
            }
        }
    }
    return true
}

/** Handles `"SOS"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleSos(c: IncomingPacketContext): Boolean {
    with(c) {
        val sosPkt = MeshPacket(
            id = packet.packetId,
            sourceId = peerNode?.id ?: canonicalSrcId,
            destId = "ALL",
            sourceCallsign = effectiveCallsign,
            type = PacketType.SOS,
            content = "SOS ALERT FROM $effectiveCallsign: ${packet.payload}",
            hops = receivedHops,
            rssiDbm = resolvedRssiDbm,
            transport = resolvedTransport,
            rawHexBadge = "[SOS | $canonicalSrcId->ALL | Hop $receivedHops | PRIORITY]",
            isIncoming = true,
            timestamp = packet.timestamp
        )
        persistentChatManager.savePacket("channel_primary", sosPkt)
        val updatedWps = if (packet.lat != null && packet.lng != null && (packet.lat != 0.0 || packet.lng != 0.0)) {
            val sosWp = TacticalWaypoint(
                id = "SOS-${normSrc}",
                title = "SOS: $effectiveCallsign",
                type = WaypointType.SOS,
                latitude = packet.lat!!,
                longitude = packet.lng!!,
                creatorCallsign = effectiveCallsign,
                timestamp = packet.timestamp,
                payloadHex = "0xSOS"
            )
            _uiState.value.waypoints.filterNot { it.id == sosWp.id } + sosWp
        } else {
            _uiState.value.waypoints
        }
        _uiState.update {
            it.copy(
                nodes = updatedNodes,
                activePeerCount = peerCount,
                waypoints = updatedWps,
                packets = listOf(sosPkt) + it.packets,
                incomingSosAlert = "SOS FROM $effectiveCallsign: ${packet.payload.ifBlank { "EMERGENCY DISTRESS" }}",
                incomingSosAlertNodeId = normSrc
            )
        }
        audioService.playSosAlarmPulse()
        if (!appInForeground || _uiState.value.selectedTabIndex != 1) {
            notificationManager.showChatNotification(
                threadId = "channel_primary",
                senderCallsign = "⚠ SOS: $effectiveCallsign",
                senderNodeId = canonicalSrcId,
                messagePreview = packet.payload.ifBlank { "EMERGENCY SOS DISTRESS BEACON" },
                transport = resolvedTransport
            )
        }
        refreshConversationsList()
        triggerHaptic(320)
    }
    return true
}

/**
 * Banner owner for an SOS raised in the web portal. A radio node's normalized ID has at most 4 characters,
 * so it can never equal this.
 */
internal const val PORTAL_SOS_OWNER = "PORTAL"

/**
 * Removes the SOS pin of [normNodeId], and the banner if it shows that node's SOS. Callsigns are not
 * compared: anyone can choose the same one.
 */
internal fun MeshViewModel.clearSosOf(normNodeId: String) {
    _uiState.update { cur ->
        cur.copy(
            incomingSosAlert = if (cur.incomingSosAlertNodeId == normNodeId) "" else cur.incomingSosAlert,
            waypoints = cur.waypoints.filterNot { wp ->
                wp.type == WaypointType.SOS && (
                    wp.id.equals("SOS-$normNodeId", ignoreCase = true) ||
                        wp.id.equals("SOS-${"0x$normNodeId".takeLast(4)}", ignoreCase = true)
                    )
            }
        )
    }
}

/** Handles `"SOS_CLEAR"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleSosClear(c: IncomingPacketContext): Boolean {
    with(c) {
        _uiState.update { cur -> cur.copy(nodes = updatedNodes, activePeerCount = peerCount) }
        clearSosOf(normSrc)
        val clrPkt = MeshPacket(
            id = packet.packetId,
            sourceId = peerNode?.id ?: canonicalSrcId,
            destId = "ALL",
            sourceCallsign = effectiveCallsign,
            type = PacketType.TEXT,
            content = packet.payload.ifBlank { "SOS CLEARED by $effectiveCallsign" },
            hops = receivedHops,
            transport = resolvedTransport,
            rawHexBadge = "[SOS_CLEAR | $canonicalSrcId->ALL | Hop $receivedHops]",
            isIncoming = true,
            timestamp = packet.timestamp
        )
        persistentChatManager.savePacket("channel_primary", clrPkt)
        refreshConversationsList()
    }
    return true
}

/** Handles `"QUICK_STATUS"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleQuickStatus(c: IncomingPacketContext): Boolean {
    with(c) {
        val statusObj = runCatching { org.json.JSONObject(packet.payload) }.getOrNull()
        val rawCode = statusObj?.optString("code")?.ifBlank { packet.payload } ?: packet.payload
        val speakFlag = statusObj?.optBoolean("voice", true) ?: true
        val qs = QuickStatusCode.fromCode(rawCode)
        val isGreek = _uiState.value.appLanguage == "el"
        val label = if (qs != null) (if (isGreek) qs.labelEl else qs.labelEn) else rawCode.take(32)
        peersBackingMap[normSrc]?.let { pNode ->
            peersBackingMap[normSrc] = pNode.copy(
                quickStatus = label,
                quickStatusAtMs = packet.timestamp
            )
        }
        val qsPkt = MeshPacket(
            id = packet.packetId,
            sourceId = peerNode?.id ?: canonicalSrcId,
            destId = "ALL",
            sourceCallsign = effectiveCallsign,
            type = PacketType.TEXT,
            content = "[STATUS] $label",
            hops = receivedHops,
            transport = resolvedTransport,
            rawHexBadge = "[STATUS | $canonicalSrcId->ALL | Hop $receivedHops]",
            isIncoming = true,
            timestamp = packet.timestamp
        )
        persistentChatManager.savePacket("channel_primary", qsPkt)
        _uiState.update { cur ->
            val merged = buildMergedNodesList(cur.nodes)
            cur.copy(nodes = merged, activePeerCount = merged.count { !it.isSelf })
        }
        refreshConversationsList()
        if (speakFlag && _uiState.value.quickStatusVoiceEnabled) {
            val spoken = if (qs != null) (if (isGreek) qs.spokenEl else qs.spokenEn) else label
            speakStatusAnnouncement("$effectiveCallsign: $spoken")
        }
        triggerHaptic(35)
    }
    return true
}

/** Handles `"WEATHER_ALERT"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleWeatherAlert(c: IncomingPacketContext): Boolean {
    with(c) {
        val wxPkt = MeshPacket(
            id = packet.packetId,
            sourceId = peerNode?.id ?: canonicalSrcId,
            destId = "ALL",
            sourceCallsign = effectiveCallsign,
            type = PacketType.TEXT,
            content = "⛈️ ${packet.payload.ifBlank { "BAROMETRIC STORM WARNING" }}",
            hops = receivedHops,
            transport = resolvedTransport,
            rawHexBadge = "[WEATHER | $canonicalSrcId->ALL | Hop $receivedHops]",
            isIncoming = true,
            timestamp = packet.timestamp
        )
        persistentChatManager.savePacket("channel_primary", wxPkt)
        refreshConversationsList()
        triggerHaptic(60)
    }
    return true
}

/** Handles `else`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleOtherPacket(c: IncomingPacketContext): Boolean {
    with(c) {
        if (packet.type.startsWith("KEY_VERIFY:")) {
            val rxChecksum = packet.type.substringAfter("KEY_VERIFY:").toIntOrNull() ?: -1
            val peerKey = prefs.getPendingChangedPeerPublicKey(canonicalSrcId)
                ?: prefs.getPeerPublicKey(canonicalSrcId)
                ?: peersBackingMap[normSrc]?.publicKeyBase64
                ?: ""
            if (rxChecksum >= 0 && peerKey.isNotBlank()) {
                val expectedChecksum = com.kostadinosk.pulsemesh.service.Bell202AcousticModem.fingerprintChecksum8(peerKey)
                if (rxChecksum == expectedChecksum) {
                    acceptChangedPeerKey(canonicalSrcId)
                    triggerHaptic(75)
                }
            }
        }
        // For background HEARTBEAT / GPS_BEACON, registerOrUpdatePeerInstant already handled throttled UI updates
    }
    return true
}
