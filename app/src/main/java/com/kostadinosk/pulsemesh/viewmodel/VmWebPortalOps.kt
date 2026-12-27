// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.CompactMeshProtocol
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal fun MeshViewModel.handleWebSubmittedPacketImpl(
    submitted: com.kostadinosk.pulsemesh.service.WebSubmittedPacket
) {
    viewModelScope.launch(Dispatchers.Main) {
        val now = System.currentTimeMillis()
        val srcId = submitted.clientNodeId.ifBlank { _uiState.value.localNodeId }
        // An SOS from the portal is shown under the portal's own name. Everything else speaks for the ID.
        if (submitted.clientNodeId.isNotBlank() && !PeerKeyPolicy.isSosFamily(submitted.type) && !mayBrowserUse(srcId, submitted.publicKeyBase64)) {
            return@launch
        }
        // The clean-up removes messages under a blocked name, and other phones drop them, an SOS too.
        val srcCallsign = submitted.callsign.takeUnless { isBlockedFakeCallsign(it) } ?: "WebNode"

        when (submitted.type) {
            "WEBRTC_OFFER", "WEBRTC_ANSWER", "WEBRTC_ICE" -> {
                val targetDst = submitted.dstNodeId.ifBlank { "ALL" }
                val wire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = submitted.packetId,
                    srcNodeId = srcId,
                    srcCallsign = srcCallsign,
                    dstNodeId = targetDst,
                    type = submitted.type,
                    payload = submitted.payload,
                    ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
                    hops = 1,
                    sourceTransport = "WEB PORTAL",
                    timestamp = now
                )
                sendMeshPacket(wire)
            }
            "CALL_RING", "CALL_ACCEPT", "CALL_DECLINE", "CALL_END" -> {
                val targetDst = submitted.dstNodeId.ifBlank { _uiState.value.localNodeId }
                val wire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = submitted.packetId,
                    srcNodeId = srcId,
                    srcCallsign = srcCallsign,
                    dstNodeId = targetDst,
                    type = submitted.type,
                    payload = submitted.payload.ifBlank { submitted.type },
                    ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
                    hops = 1,
                    sourceTransport = "WEB PORTAL",
                    timestamp = now
                )
                handleIncomingPacket(wire)
                if (normalizeId(targetDst) != normalizeId(_uiState.value.localNodeId)) {
                    sendOmniPacket(wire)
                }
            }
            "VOICE_PTT", "VOICE", "CALL_AUDIO" -> {
                val b64 = submitted.payload.trim()
                if (b64.isBlank()) return@launch
                val isCall = submitted.type == "CALL_AUDIO"
                runCatching {
                    audioService.playAudioBase64(b64, isCallAudio = isCall)
                    if (isCall) {
                        tacticalCallService.recordIncomingFramePlayed()
                    }
                }
                // If Host was ringing out to Web Peer and Web Peer starts sending live CALL_AUDIO,
                // auto-transition Host cleanly to IN_CALL_ACTIVE matching native BLE/Hotspot call handling.
                if (isCall) {
                    val curUi = _uiState.value
                    if (curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
                        curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
                    ) {
                        ringSignalRepeatJob?.cancel()
                        ringSignalRepeatJob = null
                        callAcceptConfirmedByPeer = true
                        tacticalCallService.acceptCall(startMicDelayMs = 0L)
                        tacticalCallService.markCallAcceptAcked()
                        val webNode = peersBackingMap[normalizeId(srcId)] ?: MeshNode(
                            id = srcId,
                            callsign = srcCallsign,
                            isSelf = false
                        )
                        _uiState.update {
                            it.copy(
                                callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE,
                                remoteCallerId = webNode.id,
                                remoteCallerName = webNode.callsign,
                                isPrivateCallActive = true,
                                activePrivateCallNode = webNode,
                                incomingPrivateCall = null,
                                callAckConfirmed = true
                            )
                        }
                    } else if (!callAcceptConfirmedByPeer && tacticalCallService.callState.value.isInCall) {
                        callAcceptConfirmedByPeer = true
                        acceptSignalRetryJob?.cancel()
                        acceptSignalRetryJob = null
                        tacticalCallService.markCallAcceptAcked()
                        _uiState.update { it.copy(callAckConfirmed = true) }
                    }
                }
                val vSeq = webVoiceSeqCounter.incrementAndGet()
                latestWebVoiceFrame = Triple(vSeq, srcId to srcCallsign, b64)
                val wire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = submitted.packetId,
                    srcNodeId = srcId,
                    srcCallsign = srcCallsign,
                    dstNodeId = submitted.dstNodeId.ifBlank { "ALL" },
                    type = if (isCall) "CALL_AUDIO" else "VOICE_PTT",
                    payload = b64,
                    ttl = 5,
                    hops = 1,
                    timestamp = now
                )
                // skipWebPortalNotify = true because PulseMeshWebServer.handleClientSocket already notified SSE
                sendVoiceAudioPacket(wire, skipWebPortalNotify = true)
            }
            "CHAT_ACK" -> {
                val ackedId = submitted.payload.ifBlank { submitted.text }.trim()
                if (ackedId.isNotBlank()) {
                    val wire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                        packetId = submitted.packetId,
                        srcNodeId = srcId,
                        srcCallsign = srcCallsign,
                        dstNodeId = submitted.dstNodeId.ifBlank { _uiState.value.localNodeId },
                        type = "CHAT_ACK",
                        payload = ackedId,
                        ttl = 5,
                        hops = 1,
                        sourceTransport = "WEB PORTAL",
                        timestamp = now
                    )
                    handleIncomingPacket(wire)
                    val targetDstNorm = normalizeId(submitted.dstNodeId)
                    if (targetDstNorm.isNotBlank() && targetDstNorm != normalizeId(_uiState.value.localNodeId)) {
                        sendOmniPacket(wire)
                    }
                }
            }
            "SOS_CLEAR" -> {
                val wire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = submitted.packetId,
                    srcNodeId = srcId,
                    srcCallsign = srcCallsign,
                    dstNodeId = "ALL",
                    type = "SOS_CLEAR",
                    payload = submitted.text.ifBlank { "SOS CANCELLED by $srcCallsign" },
                    ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
                    hops = 1,
                    sourceTransport = "WEB PORTAL",
                    timestamp = now
                )
                // A browser picks its own node ID, so it may clear only what the portal raised: never a
                // pin, and never a radio SOS. The packet is unsigned, so other phones refuse it.
                clearSosOf(PORTAL_SOS_OWNER)
                persistentChatManager.savePacket(
                    "channel_primary",
                    MeshPacket(
                        id = submitted.packetId,
                        sourceId = srcId,
                        destId = "ALL",
                        sourceCallsign = srcCallsign,
                        type = PacketType.TEXT,
                        content = wire.payload,
                        hops = 1,
                        transport = "WEB PORTAL",
                        rawHexBadge = "[SOS_CLEAR | ${badgeText(srcId)}->ALL | WEB PORTAL]",
                        isIncoming = true,
                        timestamp = now
                    )
                )
                refreshConversationsList()
                pulseMeshWebServer.notifyStateChanged()
                sendOmniPacket(wire)
            }
            "QUICK_STATUS", "CALL_SPEAK" -> {
                val wire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = submitted.packetId,
                    srcNodeId = srcId,
                    srcCallsign = srcCallsign,
                    dstNodeId = submitted.dstNodeId.ifBlank { "ALL" },
                    type = "QUICK_STATUS",
                    payload = submitted.payload.ifBlank { submitted.text },
                    ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
                    hops = 1,
                    lat = submitted.lat,
                    lng = submitted.lng,
                    sourceTransport = "WEB PORTAL",
                    timestamp = now
                )
                handleIncomingPacket(wire)
                sendOmniPacket(wire)
            }
            "REACTION" -> {
                val wire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = submitted.packetId,
                    srcNodeId = srcId,
                    srcCallsign = srcCallsign,
                    dstNodeId = "ALL",
                    type = "REACTION",
                    payload = submitted.payload.ifBlank { submitted.text },
                    ttl = 5,
                    hops = 1,
                    sourceTransport = "WEB PORTAL",
                    timestamp = now
                )
                handleIncomingPacket(wire)
                sendOmniPacket(wire)
            }
            "WAYPOINT" -> {
                val lat = submitted.waypointLat ?: submitted.lat ?: return@launch
                val lng = submitted.waypointLng ?: submitted.lng ?: return@launch
                val wpType = runCatching { WaypointType.valueOf(submitted.waypointType) }.getOrDefault(WaypointType.RALLY)
                val title = submitted.waypointTitle.ifBlank { wpType.label }
                val wpId = "wp_web_$now"
                val wp = TacticalWaypoint(
                    id = wpId,
                    title = title,
                    type = wpType,
                    latitude = lat,
                    longitude = lng,
                    creatorCallsign = srcCallsign,
                    timestamp = now,
                    payloadHex = "0x${wpId.hashCode().toUInt().toString(16).uppercase()}"
                )
                val pkt = MeshPacket(
                    id = submitted.packetId,
                    sourceId = srcId,
                    destId = "ALL",
                    sourceCallsign = srcCallsign,
                    type = PacketType.WAYPOINT,
                    content = "SHARED PIN [${wpType.name}]: $title @ ${String.format("%.4f", lat)}, ${String.format("%.4f", lng)}",
                    hops = 1,
                    rssiDbm = -32,
                    transport = "WEB PORTAL",
                    rawHexBadge = "[WAYPOINT | ${badgeText(srcId)}->ALL | WEB PORTAL]",
                    isIncoming = true,
                    waypointData = wp,
                    timestamp = now
                )
                _uiState.update { cur ->
                    cur.copy(
                        waypoints = cur.waypoints.filterNot { it.id == wpId } + wp,
                        packets = listOf(pkt) + cur.packets
                    )
                }
                val wpJson = org.json.JSONObject().apply {
                    put("id", wpId)
                    put("title", title)
                    put("type", wpType.name)
                    put("lat", lat)
                    put("lon", lng)
                    put("creator", srcCallsign)
                    put("ts", now)
                }.toString()
                sendOmniPacket(
                    com.kostadinosk.pulsemesh.service.WireMeshPacket(
                        packetId = submitted.packetId,
                        srcNodeId = srcId,
                        srcCallsign = srcCallsign,
                        dstNodeId = "ALL",
                        type = "WAYPOINT",
                        payload = wpJson,
                        ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
                        hops = 1,
                        lat = lat,
                        lng = lng,
                        timestamp = now
                    )
                )
            }
            "SOS" -> {
                // Receivers place the pin from the signed text only, so the position goes into it.
                val lat = submitted.lat
                val lng = submitted.lng
                val positionSuffix = if (lat != null && lng != null && (lat != 0.0 || lng != 0.0)) {
                    " @ ${com.kostadinosk.pulsemesh.service.SosLocation.label(lat, lng)}"
                } else {
                    ""
                }
                val content = submitted.text.ifBlank { "PRIORITY SOS FROM $srcCallsign (WEB PORTAL)" } + positionSuffix
                val pkt = MeshPacket(
                    id = submitted.packetId,
                    sourceId = srcId,
                    destId = "ALL",
                    sourceCallsign = srcCallsign,
                    type = PacketType.SOS,
                    content = content,
                    hops = 1,
                    rssiDbm = -32,
                    transport = "WEB PORTAL",
                    rawHexBadge = "[SOS | ${badgeText(srcId)}->ALL | WEB PORTAL]",
                    isIncoming = true,
                    timestamp = now
                )
                persistentChatManager.savePacket("channel_primary", pkt)
                sosAlarms.add(PORTAL_SOS_OWNER, content, signerKey = "")
                _uiState.update {
                    it.copy(
                        packets = listOf(pkt) + it.packets,
                        incomingSosAlert = content,
                        incomingSosAlertNodeId = PORTAL_SOS_OWNER
                    )
                }
                audioService.playSosAlarmPulse()
                refreshConversationsList()
                sendOmniPacket(
                    com.kostadinosk.pulsemesh.service.WireMeshPacket(
                        packetId = submitted.packetId,
                        srcNodeId = srcId,
                        srcCallsign = srcCallsign,
                        dstNodeId = "ALL",
                        type = "SOS",
                        payload = content,
                        ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
                        hops = 1,
                        lat = submitted.lat,
                        lng = submitted.lng,
                        timestamp = now
                    )
                )
                triggerHaptic(160)
            }
            else -> {
                val text = asTypedText(submitted.text.ifBlank { submitted.payload }.trim())
                if (text.isBlank()) return@launch
                val tid = submitted.threadId
                val isEnc = tid == "channel_encrypted"
                val isGroup = tid.startsWith("group_")
                val isDm = tid.startsWith("dm_")
                val dstNodeId = when {
                    isEnc -> "ENC_TACNET"
                    isGroup -> tid.removePrefix("group_")
                    isDm -> tid.removePrefix("dm_")
                    else -> "ALL"
                }
                val isDmToHost = isDm && normalizeId(dstNodeId) == normalizeId(_uiState.value.localNodeId)
                val effectiveThreadId = if (isDmToHost) "dm_$srcId" else tid
                val hostCallsign = _uiState.value.operatorCallsign
                val meshPkt = MeshPacket(
                    id = submitted.packetId,
                    sourceId = srcId,
                    destId = dstNodeId,
                    sourceCallsign = srcCallsign,
                    type = PacketType.TEXT,
                    content = text,
                    hops = 1,
                    rssiDbm = -32,
                    transport = "WEB PORTAL",
                    rawHexBadge = "[${badgeId(submitted.packetId)} | ${badgeText(srcId)}->${badgeText(dstNodeId)} | WEB PORTAL]",
                    isIncoming = true,
                    timestamp = now,
                    isDelivered = isDmToHost,
                    ackedByCallsign = if (isDmToHost) hostCallsign else ""
                )
                _uiState.update { it.copy(packets = listOf(meshPkt) + it.packets) }
                persistentChatManager.savePacket(effectiveThreadId, meshPkt)
                refreshConversationsList()

                if (!isDmToHost) {
                    val wireType = when {
                        isDm -> "E2EE_DM"
                        isGroup -> "GROUP_CHAT"
                        else -> "CHAT"
                    }
                    val peerPub = if (isDm) {
                        contactKeyOf(dstNodeId)
                    } else null
                    val wirePayload = when {
                        isDm && !peerPub.isNullOrBlank() ->
                            encryptDmWithRatchetOrEcdh(fullIdOf(dstNodeId), peerPub, text)
                        isDm -> null
                        isGroup -> ensureGroupKey(dstNodeId)?.let { TacticalE2eeManager.encryptWithGroupKey(text, it) }
                        else -> text
                    }
                    if (wirePayload == null) {
                        if (isGroup) noteNotSentToGroup(dstNodeId, submitted.packetId)
                        announcePublicKey(force = true)
                        pulseMeshWebServer.notifyStateChanged()
                        return@launch
                    }
                    val relayedWire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                        packetId = submitted.packetId,
                        srcNodeId = srcId,
                        srcCallsign = srcCallsign,
                        dstNodeId = dstNodeId,
                        type = wireType,
                        payload = wirePayload,
                        ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
                        hops = 1,
                        groupId = if (isGroup) dstNodeId else "",
                        senderPubKey = submitted.publicKeyBase64.ifBlank { prefs.ecPublicKey },
                        timestamp = now
                    )
                    enqueueDtnPacket(relayedWire)
                    sendOmniPacket(relayedWire)
                } else {
                    pulseMeshWebServer.notifyStateChanged()
                }
            }
        }
    }
}

internal fun MeshViewModel.buildWebPortalStateJsonImpl(
    clientNodeId: String
) : org.json.JSONObject {
    val state = _uiState.value
    val normClient = normalizeId(clientNodeId)
    val normSelf = normalizeId(state.localNodeId)

    val activeHostSpk = prefs.getActiveSignedPreKey()
    val hostObj = org.json.JSONObject().apply {
        put("id", state.localNodeId)
        put("callsign", state.operatorCallsign)
        put("batteryPercent", state.realBatteryPercent)
        put("latitude", state.userLatitude ?: 0.0)
        put("longitude", state.userLongitude ?: 0.0)
        put("publicKeyBase64", state.ecPublicKey)
        if (activeHostSpk != null) {
            put("spkId", activeHostSpk.spkId)
            put("spkPub", activeHostSpk.publicKeyBase64)
            put("spkSig", activeHostSpk.signatureBase64)
        }
    }

    val nodesArr = org.json.JSONArray()
    for (n in state.nodes) {
        if (n.isSelf) continue
        val peerSpk = prefs.getPeerSignedPreKey(fullIdOf(n.id))
        nodesArr.put(org.json.JSONObject().apply {
            put("id", n.id)
            put("callsign", n.callsign)
            put("batteryPercent", n.batteryPercent)
            put("rssiDbm", n.rssiDbm)
            put("hopCount", n.hopCount)
            put("latitude", n.latitude)
            put("longitude", n.longitude)
            put("publicKeyBase64", n.publicKeyBase64)
            if (peerSpk != null) {
                put("spkId", peerSpk.spkId)
                put("spkPub", peerSpk.publicKeyBase64)
                put("spkSig", peerSpk.signatureBase64)
            }
            val tArr = org.json.JSONArray()
            n.transports.forEach { tArr.put(it) }
            put("transports", tArr)
        })
    }

    val groupsArr = org.json.JSONArray()
    for (g in state.meshGroups) {
        groupsArr.put(org.json.JSONObject().apply {
            put("groupId", g.groupId)
            put("groupName", g.groupName)
            val mArr = org.json.JSONArray()
            g.memberIds.forEach { mArr.put(it) }
            put("memberIds", mArr)
        })
    }

    val wpArr = org.json.JSONArray()
    for (wp in state.waypoints) {
        wpArr.put(org.json.JSONObject().apply {
            put("id", wp.id)
            put("title", wp.title)
            put("type", wp.type.name)
            put("latitude", wp.latitude)
            put("longitude", wp.longitude)
            put("creatorCallsign", wp.creatorCallsign)
            put("timestamp", wp.timestamp)
        })
    }

    val pktsArr = org.json.JSONArray()
    // Merge persisted chat threads + in-memory packets so web/iPhone clients see ALL BLE/Wi-Fi/Internet chats & DMs
    val mergedById = LinkedHashMap<String, MeshPacket>()
    for ((_, list) in persistentChatManager.exportAllThreadsMap()) {
        for (pkt in list) {
            mergedById.putIfAbsent(pkt.id, pkt)
        }
    }
    for (pkt in state.packets.take(160)) {
        mergedById.putIfAbsent(pkt.id, pkt)
    }
    val recentPackets = mergedById.values
        .sortedBy { it.timestamp }
        .takeLast(200)

    for (p in recentPackets) {
        val dst = p.destId
        val srcNorm = normalizeId(p.sourceId)
        val dstNorm = normalizeId(dst)
        val threadId = when {
            dst.equals("ALL", ignoreCase = true) || dst.equals("BROADCAST", ignoreCase = true) -> "channel_primary"
            dst.equals("ENC_TACNET", ignoreCase = true) -> "channel_encrypted"
            state.meshGroups.any { it.groupId == dst } -> "group_$dst"
            normClient.isNotBlank() && (dstNorm == normClient || srcNorm == normClient) -> {
                val peerId = if (srcNorm == normClient) dst else p.sourceId
                "dm_$peerId"
            }
            dstNorm == normSelf && normClient.isNotBlank() && srcNorm == normClient -> "dm_${state.localNodeId}"
            else -> continue
        }
        pktsArr.put(org.json.JSONObject().apply {
            put("id", p.id)
            put("threadId", threadId)
            put("sourceId", p.sourceId)
            put("destId", p.destId)
            put("sourceCallsign", p.sourceCallsign)
            put("type", p.type.name)
            put("content", p.content)
            put("hops", p.hops)
            put("transport", p.transport)
            put("timestamp", p.timestamp)
            put("isDelivered", p.isDelivered)
            if (p.ackedByCallsign.isNotBlank()) put("ackedByCallsign", p.ackedByCallsign)
            if (p.isPinned) put("isPinned", true)
            if (p.reactions.isNotEmpty()) {
                val rObj = org.json.JSONObject()
                for ((em, actors) in p.reactions) {
                    val rArr = org.json.JSONArray()
                    actors.forEach { rArr.put(it) }
                    rObj.put(em, rArr)
                }
                put("reactions", rObj)
            }
        })
    }

    val root = org.json.JSONObject().apply {
        put("hostNode", hostObj)
        put("nodes", nodesArr)
        put("groups", groupsArr)
        put("waypoints", wpArr)
        put("packets", pktsArr)
        put("isSosActive", state.isSosActive)
        put("recentCallSignals", pulseMeshWebServer.getRecentCallSignalsJson())
    }
    latestWebVoiceFrame?.let { (seq, who, b64) ->
        root.put("recentVoice", org.json.JSONObject().apply {
            put("seq", seq)
            put("srcNodeId", who.first)
            put("srcCallsign", who.second)
            put("payload", b64)
        })
    }
    return root
}

internal fun MeshViewModel.handleIncomingRawJsonImpl(
    rawJson: String,
    sourceTransportHint: String,
    realRssiHint: Int?
) {
    if (com.kostadinosk.pulsemesh.service.CompactMeshProtocol.isCompactLine(rawJson)) {
        val decoded = com.kostadinosk.pulsemesh.service.CompactMeshProtocol.decodeLineAuto(
            rawJson,
            sourceTransport = sourceTransportHint.ifBlank { "WI-FI PMB2" }
        )
        if (decoded != null) {
            handleIncomingPacket(decoded.copy(rssiDbm = realRssiHint ?: decoded.rssiDbm))
        }
        return
    }
    runCatching {
        val root = org.json.JSONObject(rawJson)
        val type = root.optString("type").ifBlank { root.optString("t") }
        val src = root.optString("srcId")
            .ifBlank { root.optString("src") }
            .ifBlank { root.optString("srcNodeId") }
        val srcName = root.optString("srcName")
            .ifBlank { root.optString("cs") }
            .ifBlank { root.optString("srcCallsign", "") }
        val dst = root.optString("dstId")
            .ifBlank { root.optString("dst") }
            .ifBlank { root.optString("dstNodeId", "ALL") }
        val payloadStr = root.optString("payload").ifBlank { root.optString("p", "") }

        if (type == "HOTSPOT_INFO" || type == "HOTSPOT_AUTO_JOIN" || type == "HOTSPOT_CREDENTIALS") {
            val inner = runCatching { org.json.JSONObject(payloadStr) }.getOrNull() ?: root
            val ssid = inner.optString("ssid").ifBlank { root.optString("ssid") }
            val pass = inner.optString("passphrase")
                .ifBlank { inner.optString("pass") }
                .ifBlank { root.optString("passphrase") }
            val hostIp = inner.optString("hostIp")
                .ifBlank { inner.optString("ip") }
                .ifBlank { root.optString("hostIp", "192.168.49.1") }
            if (src.isNotBlank() && normalizeId(src) != normalizeId(_uiState.value.localNodeId)) {
                val normPeer = normalizeId(src)
                peersBackingMap[normPeer]?.let { existing ->
                    peersBackingMap[normPeer] = existing.copy(
                        hotspotSsid = ssid.ifBlank { existing.hotspotSsid },
                        hotspotPass = pass.ifBlank { existing.hotspotPass },
                        ipAddress = hostIp.ifBlank { existing.ipAddress },
                        isHotspotHost = true
                    )
                }
                autoHotspotNegotiator.handleHotspotAutoJoin(src, ssid, pass, hostIp)
            }
        }

        val parsedAcc = when {
            root.has("acc") -> root.getDouble("acc").toFloat()
            root.has("accuracy") -> root.getDouble("accuracy").toFloat()
            else -> null
        }

        val packet = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = root.optString("id").ifBlank { root.optString("packetId", "pkt_${System.currentTimeMillis()}") },
            srcNodeId = src,
            srcCallsign = srcName,
            dstNodeId = dst,
            type = type.ifBlank { "HEARTBEAT" },
            payload = payloadStr,
            ttl = root.optInt("ttl", 7),
            hops = root.optInt("hops", 0),
            lat = if (root.has("lat")) root.getDouble("lat") else null,
            lng = if (root.has("lng")) root.getDouble("lng") else null,
            altitude = if (root.has("alt")) root.getDouble("alt") else if (root.has("altitude")) root.getDouble("altitude") else null,
            accuracy = parsedAcc,
            battery = if (root.has("bat")) root.getInt("bat") else if (root.has("battery")) root.getInt("battery") else null,
            timestamp = root.optLong("ts", root.optLong("timestamp", System.currentTimeMillis())),
            sourceTransport = sourceTransportHint,
            rssiDbm = realRssiHint,
            groupId = root.optString("groupId", ""),
            groupName = root.optString("groupName", ""),
            memberIdsCsv = root.optString("memberIds", ""),
            senderPubKey = root.optString("pk", "").ifBlank { root.optString("senderPubKey", "") },
            encryptedKeysJson = root.optString("ekeys", "").ifBlank { root.optString("encryptedKeys", "") },
            srcUsername = root.optString("su", ""),
            dstUsername = root.optString("du", ""),
            isGateway = root.optBoolean("gw", false),
            srcEphemeralId = root.optString("ep", ""),
            headerSig = root.optString("sig", "")
        )
        viewModelScope.launch(Dispatchers.Main) {
            handleIncomingPacket(packet)
        }
    }
}
internal fun MeshViewModel.handleWebClientRegistrationImpl(reg: com.kostadinosk.pulsemesh.service.WebClientRegistration) {
    viewModelScope.launch(Dispatchers.Main) {
        val cleanId = reg.nodeId.trim()
        if (cleanId.isBlank()) return@launch
        val norm = normalizeId(cleanId)
        val hasKey = TacticalE2eeManager.isValidEcPublicKeyBase64(reg.publicKeyBase64)
        val isAllowed = mayBrowserUse(cleanId, reg.publicKeyBase64) &&
            (!hasKey || isKeyInUse(prefs.offerPeerPublicKey(cleanId, reg.publicKeyBase64)))
        if (!isAllowed) {
            ConnectionDoctor.logEvent(
                ConnectionDoctor.Transport.WIFI,
                "PORTAL_ID_REFUSED",
                "A browser asked for the ID ${ConnectionDoctor.redactId(cleanId)}, which belongs to someone else"
            )
            return@launch
        }
        val now = System.currentTimeMillis()
        val prev = peersBackingMap[norm]
        val updated = (prev ?: MeshNode(
            id = prefs.peerIds.uiIdOf(cleanId),
            callsign = reg.callsign,
            model = "Web Portal Client",
            batteryPercent = 100,
            rssiDbm = -32,
            hopCount = 1
        )).copy(
            callsign = reg.callsign.ifBlank { prev?.callsign ?: cleanId },
            latitude = reg.lat ?: prev?.latitude ?: 0.0,
            longitude = reg.lng ?: prev?.longitude ?: 0.0,
            lastSeenMs = now,
            lastHeardAgoSec = 0,
            publicKeyBase64 = reg.publicKeyBase64.ifBlank { prev?.publicKeyBase64 ?: "" },
            transports = (prev?.transports ?: emptySet()) + "WEB PORTAL"
        )
        peersBackingMap[norm] = updated
        _uiState.update { cur ->
            val mergedNodes = buildMergedNodesList(cur.nodes)
            cur.copy(nodes = mergedNodes, activePeerCount = mergedNodes.count { !it.isSelf })
        }
        refreshConversationsList()
        flushPendingKeyExchangeDmsForPeer(cleanId)

        // Announce web peer presence to the rest of the BLE / Wi-Fi / Relay mesh
        val presencePkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "web_hb_${norm}_$now",
            srcNodeId = cleanId,
            srcCallsign = reg.callsign,
            dstNodeId = "BROADCAST",
            type = if (reg.lat != null && reg.lng != null) "GPS_BEACON" else "HEARTBEAT",
            payload = "PulseMesh Web Portal Client",
            ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
            hops = 1,
            lat = reg.lat,
            lng = reg.lng,
            battery = 100,
            senderPubKey = reg.publicKeyBase64,
            timestamp = now
        )
        sendOmniPacket(presencePkt)
    }
}

