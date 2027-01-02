// Copyright (c) 2027 Konstantinos Kourtis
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
        val wpType = unsignedPinType(wpTypeStr)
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
                content = "SHARED PIN [${wpType.name}]: $wpTitle @ ${String.format("%.4f", wpLat)}, ${String.format("%.4f", wpLon)}",
                hops = receivedHops,
                rssiDbm = resolvedRssiDbm,
                transport = "Shared Map Pin",
                rawHexBadge = "[WAYPOINT | ${badgeText(canonicalSrcId)}->ALL | Hop $receivedHops]",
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

/** Only a signed SOS may draw an SOS pin. A waypoint is not signed, so one that asks for it shows as a hazard. */
internal fun unsignedPinType(name: String): WaypointType =
    runCatching { WaypointType.valueOf(name) }.getOrDefault(WaypointType.RALLY)
        .let { if (it == WaypointType.SOS) WaypointType.HAZARD else it }

/** A pin that stays after a newer SOS without a position: it says when the sender was there. */
private fun MeshViewModel.asLastKnown(pin: TacticalWaypoint, owner: String, callsign: String, mark: String): TacticalWaypoint {
    val language = _uiState.value.appLanguage
    val label = com.kostadinosk.pulsemesh.util.AppStrings.tr(language, "last known", "τελευταία γνωστή")
    val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(pin.timestamp))
    // A pin from an SOS that was sent again states its own time, which is older than the packet's.
    val stated = Regex("""\((?:last known|τελευταία γνωστή) [0-9]{2}:[0-9]{2}\)$""").find(pin.title)?.value
    return pin.copy(id = "SOS-$owner", title = "SOS: $callsign$mark ${stated ?: "($label $time)"}", creatorCallsign = callsign)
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
            content = "SOS ALERT FROM $effectiveCallsign: ${packet.payload}" +
                (if (sosSigner?.confirmed == false) " (identity not confirmed)" else ""),
            hops = receivedHops,
            rssiDbm = resolvedRssiDbm,
            transport = resolvedTransport,
            rawHexBadge = "[SOS | ${badgeText(canonicalSrcId)}->ALL | Hop $receivedHops | PRIORITY]",
            isIncoming = true,
            timestamp = packet.timestamp
        )
        val owner = sosSigner?.owner ?: return true
        val mark = if (sosSigner.confirmed) "" else " (identity not confirmed)"
        val alarmText = "SOS FROM $effectiveCallsign: ${packet.payload.ifBlank { "EMERGENCY DISTRESS" }}$mark"
        persistentChatManager.savePacket("channel_primary", sosPkt)
        // One sender has one alarm, also if an earlier one could not be matched to the contact.
        val sameSender = (sosAlarms.ownersSignedBy(sosSigner.key) + owner).distinct()
        // A late or replayed older SOS changes nothing that a newer one shows. It still rings.
        if (isOlderThanActiveSos(sosSigner, packet.timestamp)) {
            _uiState.update { it.copy(nodes = updatedNodes, activePeerCount = peerCount, packets = listOf(sosPkt) + it.packets) }
            audioService.playSosAlarmPulse()
            refreshConversationsList()
            triggerHaptic(320)
            return true
        }
        val olderPin = _uiState.value.waypoints
            .filter { wp -> wp.type == WaypointType.SOS && sameSender.any { wp.id.equals("SOS-$it", ignoreCase = true) } }
            .maxByOrNull { it.timestamp }
        (sameSender - owner).forEach { clearSosOf(it) }
        val updatedWps = if (packet.lat != null && packet.lng != null && (packet.lat != 0.0 || packet.lng != 0.0)) {
            val sosWp = TacticalWaypoint(
                id = "SOS-$owner",
                title = "SOS: $effectiveCallsign$mark" +
                    com.kostadinosk.pulsemesh.service.SosLocation.lastKnownMark(packet.payload)?.let { " $it" }.orEmpty(),
                type = WaypointType.SOS,
                latitude = packet.lat!!,
                longitude = packet.lng!!,
                creatorCallsign = effectiveCallsign,
                timestamp = packet.timestamp,
                payloadHex = "0xSOS"
            )
            _uiState.value.waypoints.filterNot { it.id == sosWp.id } + sosWp
        } else if (olderPin != null) {
            _uiState.value.waypoints.filterNot { it.id == "SOS-$owner" } + asLastKnown(olderPin, owner, effectiveCallsign, mark)
        } else {
            _uiState.value.waypoints
        }
        sosAlarms.add(owner, alarmText, sosSigner.key, packet.timestamp)
        _uiState.update {
            it.copy(
                nodes = updatedNodes,
                activePeerCount = peerCount,
                waypoints = updatedWps,
                packets = listOf(sosPkt) + it.packets,
                incomingSosAlert = alarmText,
                incomingSosAlertNodeId = owner
            )
        }
        audioService.playSosAlarmPulse()
        if (!appInForeground || _uiState.value.selectedTabIndex != 1) {
            notificationManager.showChatNotification(
                threadId = "channel_primary",
                senderCallsign = "⚠ SOS: $effectiveCallsign",
                senderNodeId = canonicalSrcId,
                messagePreview = packet.payload.ifBlank { "EMERGENCY SOS DISTRESS BEACON" } + mark,
                transport = resolvedTransport
            )
        }
        refreshConversationsList()
        triggerHaptic(320)
    }
    return true
}

/** Banner owner for an SOS raised in the web portal. Radio owners are hex digits, or "U" and hex digits. */
internal const val PORTAL_SOS_OWNER = "PORTAL"

/** Handles `"SOS_CLEAR"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleSosClear(c: IncomingPacketContext): Boolean {
    with(c) {
        _uiState.update { cur -> cur.copy(nodes = updatedNodes, activePeerCount = peerCount) }
        val signer = sosSigner ?: return true
        val owners = (sosAlarms.ownersSignedBy(signer.key) + signer.owner).distinct()
        // A clear cancels only what was sent before it, so an old one that is sent again cancels nothing newer.
        val newer = owners.filter { (sosAlarms.sentAtOf(it) ?: Long.MIN_VALUE) > packet.timestamp }
        (owners - newer.toSet()).forEach { clearSosOf(it) }
        if (newer.isNotEmpty()) return true
        val clrPkt = MeshPacket(
            id = packet.packetId,
            sourceId = peerNode?.id ?: canonicalSrcId,
            destId = "ALL",
            sourceCallsign = effectiveCallsign,
            type = PacketType.TEXT,
            content = packet.payload.ifBlank { "SOS CLEARED by $effectiveCallsign" } +
                (if (signer.confirmed) "" else " (identity not confirmed)"),
            hops = receivedHops,
            transport = resolvedTransport,
            rawHexBadge = "[SOS_CLEAR | ${badgeText(canonicalSrcId)}->ALL | Hop $receivedHops]",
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
        rowOf(identityId)?.let { pNode ->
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
            rawHexBadge = "[STATUS | ${badgeText(canonicalSrcId)}->ALL | Hop $receivedHops]",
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
            rawHexBadge = "[WEATHER | ${badgeText(canonicalSrcId)}->ALL | Hop $receivedHops]",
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
        // For background HEARTBEAT / GPS_BEACON, registerOrUpdatePeerInstant already handled throttled UI updates
    }
    return true
}
