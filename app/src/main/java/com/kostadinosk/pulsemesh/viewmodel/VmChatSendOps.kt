// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.crypto.AppLockManager
import com.kostadinosk.pulsemesh.crypto.AppLockTimeout
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.CompactMeshProtocol
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.DtnCourierEngine
import com.kostadinosk.pulsemesh.util.PersistentChatManager
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import com.kostadinosk.pulsemesh.service.TacticalAudioService
import com.kostadinosk.pulsemesh.service.BleTxDiagnosticState
import com.kostadinosk.pulsemesh.service.LiveBleRadioService
import com.kostadinosk.pulsemesh.service.RawBleDeviceRecord
import com.kostadinosk.pulsemesh.util.DetectedHardwareInfo
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.util.HardwareDetector
import com.kostadinosk.pulsemesh.util.HardwareMismatchReport
import com.kostadinosk.pulsemesh.util.RootDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

internal fun MeshViewModel.sendMessageInThreadImpl(
    threadId: String,
    text: String
) {
    if (text.isBlank()) return
    val state = _uiState.value
    val trimmed = text.trim()
    val pktId = "PKT#${(System.currentTimeMillis() and 0xFFFFFL).toString(16).uppercase()}${Random.nextInt(100, 999)}"

    val isPrimary = threadId == "channel_primary"
    val isEncChannel = threadId == "channel_encrypted"
    val isGroupChat = threadId.startsWith("group_")
    val isDm = threadId.startsWith("dm_")
    if (isDm && normalizeId(threadId.removePrefix("dm_")) == normalizeId(state.localNodeId)) {
        persistentChatManager.deleteThread(threadId)
        return
    }
    if (isDm) {
        prefs.removeDeletedDmPeerId(threadId.removePrefix("dm_"))
    }

    val groupObj = if (isGroupChat) {
        val gId = threadId.removePrefix("group_")
        state.meshGroups.find { it.groupId == gId } ?: prefs.loadMeshGroups().find { it.groupId == gId }
    } else null

    val targetDest = when {
        isPrimary -> "ALL"
        isEncChannel -> "ENC_TACNET"
        isGroupChat -> groupObj?.groupId ?: threadId.removePrefix("group_")
        isDm -> threadId.removePrefix("dm_")
        else -> "ALL"
    }

    val targetPeerNode = if (isDm) {
        peersBackingMap[normalizeId(targetDest)] ?: state.nodes.find { !it.isSelf && normalizeId(it.id) == normalizeId(targetDest) }
    } else null

    val (realOutboundTransport, realOutboundRssi) = resolveActiveOutboundTransportAndRssi(targetPeerNode)
    val recipientClaim = if (isDm) prefs.findUsernameClaimByNodeId(targetDest) else null
    val canDirectInboxOnline = state.isInternetEnabled || hasValidatedOsInternet()

    val wirePayload: String
    val badge: String
    var canTransmitWire = true
    var inboxOnlyWithoutEcdh = false
    var dmSessionFailed = false

    if (isGroupChat) {
        val groupKeyB64 = groupObj?.groupKeyBase64?.takeIf { TacticalE2eeManager.isValidGroupAesKeyBase64(it) }
            ?: prefs.getGroupAesKey(targetDest)
            ?: TacticalE2eeManager.generateGroupAesKeyBase64().also { prefs.saveGroupAesKey(targetDest, it) }
        val encGroup = TacticalE2eeManager.encryptWithGroupKey(trimmed, groupKeyB64)
        if (encGroup != null) {
            wirePayload = encGroup
            badge = "[$pktId | ${state.localNodeId}->$targetDest | GROUP AES-256-GCM]"
        } else {
            wirePayload = ""
            canTransmitWire = false
            badge = "[$pktId | GROUP KEY PENDING]"
        }
    } else if (isEncChannel || isDm) {
        if (isDm) {
            val peerPubKey = prefs.getPeerPublicKey(targetDest)
                ?: peersBackingMap[normalizeId(targetDest)]?.publicKeyBase64
                ?: recipientClaim?.publicKeyBase64?.takeIf { TacticalE2eeManager.isValidEcPublicKeyBase64(it) }
                ?: ""
            when (val dmRes = securityController.encryptDmResult(targetDest, peerPubKey, trimmed)) {
                is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.Success -> {
                    wirePayload = dmRes.wirePayload
                    val protoTag = if (dmRes.isLegacyNoPrekey) {
                        "DOUBLE RATCHET PMDR2 | PMDR2_NO_PREKEY"
                    } else {
                        "DOUBLE RATCHET PMDR3 FS + AES-256-GCM"
                    }
                    badge = "[$pktId | ${state.localNodeId}->$targetDest | $protoTag]"
                    if (_uiState.value.dmSecurityErrorBanner.isNotEmpty()) {
                        _uiState.update { it.copy(dmSecurityErrorBanner = "") }
                    }
                }
                is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.MissingKeys -> {
                    wirePayload = ""
                    canTransmitWire = false
                    inboxOnlyWithoutEcdh = false
                    badge = "[$pktId | ECDH KEY EXCHANGE PENDING]"
                    ConnectionDoctor.logEvent(
                        ConnectionDoctor.Transport.DM,
                        "DM_WAITING_KEY_EXCHANGE",
                        "Queued DM to ${ConnectionDoctor.redactId(targetDest)}: waiting for peer public key exchange"
                    )
                    _uiState.update {
                        it.copy(dmSecurityErrorBanner = "Waiting for key exchange with $targetDest (message queued; sends automatically when keys arrive)")
                    }
                    announcePublicKey(force = true)
                    requestPeerPublicKey(targetDest)
                }
                is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.SessionFailed -> {
                    wirePayload = ""
                    canTransmitWire = false
                    inboxOnlyWithoutEcdh = false
                    dmSessionFailed = true
                    badge = "[$pktId | SECURE SESSION COULD NOT BE ESTABLISHED (${dmRes.exceptionClassName})]"
                    ConnectionDoctor.logEvent(
                        ConnectionDoctor.Transport.DM,
                        "DM_SESSION_FAILED",
                        "DM encryption failed for ${ConnectionDoctor.redactId(targetDest)}: ${dmRes.exceptionClassName}"
                    )
                    _uiState.update {
                        it.copy(dmSecurityErrorBanner = "${dmRes.userMessage} (${dmRes.exceptionClassName})")
                    }
                }
            }
        } else {
            val sharedSecret = "TACNET_SHARED_SECRET_KEY_001"
            val enc = TacticalE2eeManager.encrypt(
                plaintext = trimmed,
                sharedSecretHex = sharedSecret,
                senderFingerprint = state.ecFingerprint
            )
            wirePayload = "ENC:${enc.ciphertextHex}:${enc.nonceHex}:${enc.macTagHex}:${enc.senderFingerprint}"
            badge = "[$pktId | ${state.localNodeId}->$targetDest | E2EE: AES-256-GCM | TAG: ${enc.macTagHex}]"
        }
    } else {
        wirePayload = trimmed
        badge = "[$pktId | ${state.localNodeId}->ALL | Hops: 0/7 | $realOutboundTransport]"
    }

    val nowMs = System.currentTimeMillis()
    val effectiveBurnSec = state.perThreadBurnTtlMap[threadId] ?: state.messageBurnTtlSeconds
    val burnExpMs = if (effectiveBurnSec > 0) nowMs + effectiveBurnSec * 1000L else 0L
    val replyTarget = state.replyingToPacket
    val parsedVoiceNote = com.kostadinosk.pulsemesh.voice.VoiceNoteEngine.parsePayload(trimmed)
    val hasOutboundPath = canTransmitWire && (
        state.isInternetEnabled ||
            autoHotspotNegotiator.hasHighSpeedLink() ||
            state.activePeerCount > 0 ||
            offGridBleEngine.isBleHardwareReady()
        )
    val noRouteReason = if (canTransmitWire && !hasOutboundPath) {
        if (state.activePeerCount == 0 && !autoHotspotNegotiator.hasHighSpeedLink() && !state.isInternetEnabled) {
            "Peer offline (queued)"
        } else {
            "No route (queued)"
        }
    } else {
        ""
    }
    if (noRouteReason.isNotEmpty()) {
        ConnectionDoctor.logEvent(
            ConnectionDoctor.Transport.DM,
            "DM_NO_ROUTE_QUEUED",
            "Message to ${ConnectionDoctor.redactId(targetDest)} queued: $noRouteReason"
        )
    }
    val userPacket = MeshPacket(
        id = pktId,
        sourceId = state.localNodeId,
        destId = targetDest,
        sourceCallsign = "${state.operatorCallsign} (Self)",
        type = PacketType.TEXT,
        content = trimmed,
        hops = 0,
        rssiDbm = realOutboundRssi,
        transport = when {
            dmSessionFailed -> "SESSION FAILED"
            !canTransmitWire -> "Waiting for key exchange"
            noRouteReason.isNotEmpty() -> noRouteReason
            else -> realOutboundTransport
        },
        rawHexBadge = badge,
        isIncoming = false,
        isDelivered = false,
        deliveryStatus = when {
            dmSessionFailed -> "FAILED"
            !canTransmitWire -> "QUEUED"
            hasOutboundPath -> "SENT"
            else -> "QUEUED"
        },
        timestamp = nowMs,
        expiresAtMs = burnExpMs,
        replyToId = replyTarget?.id.orEmpty(),
        replyToSender = replyTarget?.sourceCallsign.orEmpty(),
        replyToPreview = replyTarget?.content?.take(80).orEmpty(),
        attachmentMime = if (parsedVoiceNote != null) "audio/pulsemesh-voicenote" else "",
        voiceDurationMs = parsedVoiceNote?.durationMs ?: 0L
    )
    if (replyTarget != null) {
        _uiState.update { it.copy(replyingToPacket = null) }
    }

    // Immediately display the message in the sender's chat list
    persistentChatManager.savePacket(threadId, userPacket)
    refreshConversationsList()
    scheduleAccountBackupSync()
    triggerHaptic(30)

    if (!canTransmitWire) {
        // If a DM is waiting for a peer's ECDH public key and we have Internet, auto-fetch the peer's claim & flush
        if (isDm && recipientClaim != null && canDirectInboxOnline) {
            viewModelScope.launch(Dispatchers.IO) {
                val fetched = meshNetworkService.pollUsernameClaim(recipientClaim.username, allowDirectLookup = true)
                if (fetched != null && TacticalE2eeManager.isValidEcPublicKeyBase64(fetched.publicKeyBase64)) {
                    prefs.saveUsernameClaim(fetched)
                    val rotated = prefs.trustAndUpdatePeerPublicKey(targetDest, fetched.publicKeyBase64)
                    if (rotated) {
                        securityController.resetPeerRatchetSession(targetDest)
                    }
                    withContext(Dispatchers.Main) {
                        flushPendingKeyExchangeDmsForPeer(targetDest)
                    }
                }
            }
        }
        return
    }

    val wirePacket = com.kostadinosk.pulsemesh.service.WireMeshPacket(
        packetId = pktId,
        srcNodeId = state.localNodeId,
        srcCallsign = state.operatorCallsign,
        dstNodeId = targetDest,
        type = when {
            isGroupChat -> "GROUP_CHAT"
            isDm -> "E2EE_DM"
            else -> "CHAT"
        },
        payload = wirePayload,
        lat = state.userLatitude,
        lng = state.userLongitude,
        altitude = state.barometricAltitudeMeters,
        battery = state.realBatteryPercent,
        sourceTransport = realOutboundTransport,
        rssiDbm = realOutboundRssi,
        groupId = if (isGroupChat) targetDest else "",
        groupName = groupObj?.groupName ?: "",
        memberIdsCsv = groupObj?.memberIds?.joinToString(",") ?: "",
        senderPubKey = if (isDm || isGroupChat) prefs.ecPublicKey else "",
        srcUsername = state.claimedUsername,
        dstUsername = recipientClaim?.username ?: ""
    )

    pendingChatAcks[pktId] = false
    if (!inboxOnlyWithoutEcdh) {
        enqueueDtnPacket(wirePacket)
        sendOmniPacket(wirePacket)
    }
    if (isDm && recipientClaim != null && canDirectInboxOnline) {
        if (!state.isInternetEnabled) {
            toggleInternetEnabled(true)
        }
        meshNetworkService.sendDirectPacketToUsername(
            recipientClaim.username,
            wirePacket,
            allowDirectSend = true
        )
    }
    if (isPrimary && trimmed.length <= 10) {
        offGridBleEngine.broadcastShortChatInScanResponse(trimmed)
    }
    // Reliable multi-chunk BLE delivery for longer Voice Notes (> 1.4 KB) when on pure BLE without Wi-Fi/Internet
    val isPureOffGridBle = !state.isInternetEnabled &&
        !hasValidatedOsInternet() &&
        !autoHotspotNegotiator.hasHighSpeedLink() &&
        !offGridBleEngine.hasActiveL2capChannel()
    if (parsedVoiceNote != null && wirePayload.length > 1400 && isPureOffGridBle) {
        val chunkBytes = wirePayload.toByteArray(Charsets.UTF_8)
        val vnChunks = chunkedFileTransferManager.startOutboundTransfer(
            transferId = pktId,
            threadId = threadId,
            targetNodeId = targetDest,
            fileName = "voicenote_$pktId.pmvn",
            mimeType = "audio/pulsemesh-voicenote",
            rawBytes = chunkBytes,
            chunkSize = 1024
        )
        viewModelScope.launch(Dispatchers.IO) {
            for (cPkt in vnChunks) {
                sendMeshPacket(
                    cPkt.copy(
                        srcNodeId = state.localNodeId,
                        srcCallsign = state.operatorCallsign,
                        senderPubKey = prefs.ecPublicKey
                    )
                )
                delay(65L)
            }
        }
    }

    // Progressive Multi-Radio Automatic Retry (1.2s, 3.2s, 6.0s): escalates across ALL active radios without cancelling failover
    viewModelScope.launch(Dispatchers.IO) {
        val retryDelays = longArrayOf(1_200L, 2_000L, 2_800L)
        for (waitMs in retryDelays) {
            delay(waitMs)
            if (pendingChatAcks[pktId] == true) break
            val cur = _uiState.value
            val hasActiveRoute = cur.activePeerCount > 0 || cur.isInternetEnabled || autoHotspotNegotiator.hasHighSpeedLink() || hasValidatedOsInternet()
            if (!hasActiveRoute) break
            if (!inboxOnlyWithoutEcdh) {
                sendPacketAllTransports(wirePacket)
            }
            if (isDm && recipientClaim != null && (cur.isInternetEnabled || hasValidatedOsInternet())) {
                meshNetworkService.sendDirectPacketToUsername(
                    recipientClaim.username,
                    wirePacket,
                    allowDirectSend = true
                )
            }
        }
    }
}

internal fun MeshViewModel.retrySendChatPacketImpl(
    packet: MeshPacket,
    forceReencryptDm: Boolean
) {
    if (packet.isIncoming) return
    if (!forceReencryptDm && packet.isDelivered) return
    val state = _uiState.value
    val existingDtn = dtnController.activeBundles().find { it.packetId == packet.id }
    if (existingDtn != null && !forceReencryptDm && existingDtn.type != "E2EE_DM") {
        pendingChatAcks[packet.id] = false
        announcePublicKey(force = true)
        sendOmniPacket(existingDtn)
        viewModelScope.launch(Dispatchers.IO) {
            delay(750L)
            if (pendingChatAcks[packet.id] != true) {
                sendOmniPacket(existingDtn)
            }
        }
        triggerHaptic(45)
        return
    }

    // Re-construct and re-encrypt with the peer's latest public key / Double Ratchet state
    val threadId = when {
        packet.destId.equals("ALL", ignoreCase = true) || packet.destId.equals("BROADCAST", ignoreCase = true) -> "channel_primary"
        packet.destId.equals("ENC_TACNET", ignoreCase = true) -> "channel_encrypted"
        state.meshGroups.any { it.groupId == packet.destId } || prefs.loadMeshGroups().any { it.groupId == packet.destId } -> "group_${packet.destId}"
        packet.destId.isNotBlank() -> {
            persistentChatManager.getAllThreadIds().firstOrNull { tid ->
                tid.startsWith("dm_") && normalizeId(tid.removePrefix("dm_")) == normalizeId(packet.destId)
            } ?: "dm_${packet.destId}"
        }
        else -> state.selectedThreadId ?: "channel_primary"
    }
    val isGroupChat = threadId.startsWith("group_")
    val isDm = threadId.startsWith("dm_")
    if (isDm && normalizeId(threadId.removePrefix("dm_")) == normalizeId(state.localNodeId)) {
        persistentChatManager.deleteThread(threadId)
        return
    }
    if (isDm) {
        prefs.removeDeletedDmPeerId(threadId.removePrefix("dm_"))
    }
    val targetDest = packet.destId.ifBlank {
        if (isDm) threadId.removePrefix("dm_") else "ALL"
    }
    val groupObj = if (isGroupChat) {
        state.meshGroups.find { it.groupId == targetDest } ?: prefs.loadMeshGroups().find { it.groupId == targetDest }
    } else null

    val wirePayload: String? = when {
        isGroupChat -> {
            val groupKeyB64 = groupObj?.groupKeyBase64?.takeIf { TacticalE2eeManager.isValidGroupAesKeyBase64(it) }
                ?: prefs.getGroupAesKey(targetDest)
            if (!groupKeyB64.isNullOrBlank()) {
                TacticalE2eeManager.encryptWithGroupKey(packet.content, groupKeyB64)
            } else null
        }
        isDm -> {
            val peerPubKey = prefs.getPeerPublicKey(targetDest)
                ?: peersBackingMap[normalizeId(targetDest)]?.publicKeyBase64?.takeIf { it.isNotBlank() }
                ?: prefs.findUsernameClaimByNodeId(targetDest)?.publicKeyBase64?.takeIf { it.isNotBlank() }
                ?: ""
            when (val dmRes = securityController.encryptDmResult(targetDest, peerPubKey, packet.content)) {
                is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.Success -> {
                    if (_uiState.value.dmSecurityErrorBanner.isNotEmpty()) {
                        _uiState.update { it.copy(dmSecurityErrorBanner = "") }
                    }
                    dmRes.wirePayload
                }
                is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.MissingKeys -> {
                    announcePublicKey(force = true)
                    null
                }
                is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.SessionFailed -> {
                    _uiState.update {
                        it.copy(dmSecurityErrorBanner = "${dmRes.userMessage} (${dmRes.exceptionClassName})")
                    }
                    null
                }
            }
        }
        threadId == "channel_encrypted" -> {
            val enc = TacticalE2eeManager.encrypt(
                plaintext = packet.content,
                sharedSecretHex = "TACNET_SHARED_SECRET_KEY_001",
                senderFingerprint = state.ecFingerprint
            )
            "ENC:${enc.ciphertextHex}:${enc.nonceHex}:${enc.macTagHex}:${enc.senderFingerprint}"
        }
        else -> packet.content
    }

    if (!wirePayload.isNullOrBlank()) {
        val (realOutboundTransport, realOutboundRssi) = resolveActiveOutboundTransportAndRssi(
            peersBackingMap[normalizeId(targetDest)]
        )
        val refreshedBadge = when {
            isGroupChat -> "[${packet.id} | ${state.localNodeId}->$targetDest | GROUP AES-256-GCM]"
            isDm -> "[${packet.id} | ${state.localNodeId}->$targetDest | DOUBLE RATCHET E2EE]"
            threadId == "channel_encrypted" -> "[${packet.id} | ${state.localNodeId}->$targetDest | E2EE: AES-256-GCM]"
            else -> "[${packet.id} | ${state.localNodeId}->ALL | $realOutboundTransport]"
        }
        if (persistentChatManager.updatePacketTransportBadge(threadId, packet.id, realOutboundTransport, refreshedBadge)) {
            refreshConversationsList()
        }
        val recipientClaim = if (isDm) prefs.findUsernameClaimByNodeId(targetDest) else null
        val wirePkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = packet.id,
            srcNodeId = state.localNodeId,
            srcCallsign = state.operatorCallsign,
            dstNodeId = targetDest,
            type = when {
                isGroupChat -> "GROUP_CHAT"
                isDm -> "E2EE_DM"
                else -> "CHAT"
            },
            payload = wirePayload,
            lat = state.userLatitude,
            lng = state.userLongitude,
            altitude = state.barometricAltitudeMeters,
            battery = state.realBatteryPercent,
            sourceTransport = realOutboundTransport,
            rssiDbm = realOutboundRssi,
            groupId = if (isGroupChat) targetDest else "",
            groupName = groupObj?.groupName ?: "",
            memberIdsCsv = groupObj?.memberIds?.joinToString(",") ?: "",
            senderPubKey = if (isDm || isGroupChat) prefs.ecPublicKey else "",
            srcUsername = state.claimedUsername,
            dstUsername = recipientClaim?.username ?: ""
        )
        pendingChatAcks[packet.id] = false
        dtnController.onCustodyAckReceived(packet.id)
        enqueueDtnPacket(wirePkt)
        sendOmniPacket(wirePkt)
        val canDirectInboxOnline = state.isInternetEnabled || hasValidatedOsInternet()
        if (isDm && recipientClaim != null && canDirectInboxOnline) {
            meshNetworkService.sendDirectPacketToUsername(
                recipientClaim.username,
                wirePkt,
                allowDirectSend = true
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            delay(750L)
            if (pendingChatAcks[packet.id] != true) {
                sendOmniPacket(wirePkt)
                if (isDm && recipientClaim != null && (_uiState.value.isInternetEnabled || hasValidatedOsInternet())) {
                    meshNetworkService.sendDirectPacketToUsername(
                        recipientClaim.username,
                        wirePkt,
                        allowDirectSend = true
                    )
                }
            }
        }
    }
    if (!forceReencryptDm) {
        triggerHaptic(45)
    }
}

internal fun MeshViewModel.refreshConversationsListImpl(
    
) {
    val state = _uiState.value
    val primaryPackets = persistentChatManager.getPacketsForThread("channel_primary")
    val encPackets = persistentChatManager.getPacketsForThread("channel_encrypted")

    val lastPrimary = primaryPackets.firstOrNull()
    val lastEnc = encPackets.firstOrNull()

    val convos = mutableListOf<ChatConversation>()

    // 1. Public Mesh Broadcast (ALL) & TacNet Encrypted Broadcast
    convos.add(
        ChatConversation(
            threadId = "channel_primary",
            title = "Public Mesh Broadcast (ALL)",
            isChannel = true,
            isEncrypted = false,
            lastMessageText = formatConversationPreview(lastPrimary?.content) ?: "Public broadcast mesh nominal.",
            lastTimestamp = lastPrimary?.timestamp ?: (System.currentTimeMillis() - 100000),
            unreadCount = unreadCountsByThread["channel_primary"] ?: 0,
            isPinned = true
        )
    )
    convos.add(
        ChatConversation(
            threadId = "channel_encrypted",
            title = "#TacNet-Encrypted",
            isChannel = true,
            isEncrypted = true,
            lastMessageText = formatConversationPreview(lastEnc?.content) ?: "AES-256-GCM authenticated group.",
            lastTimestamp = lastEnc?.timestamp ?: (System.currentTimeMillis() - 80000),
            unreadCount = unreadCountsByThread["channel_encrypted"] ?: 0,
            isPinned = true
        )
    )

    // 2. Custom Multi-Mesh Group Chats (MeshGroup)
    val myNorm = normalizeId(state.localNodeId)
    val persistedGroups = prefs.loadMeshGroups()
    val activeGroups = (state.meshGroups + persistedGroups).distinctBy { it.groupId }
        .filter { grp -> grp.memberIds.any { normalizeId(it) == myNorm } }

    for (grp in activeGroups) {
        val gThreadId = "group_${grp.groupId}"
        val gPackets = persistentChatManager.getPacketsForThread(gThreadId)
        val lastGMsg = gPackets.firstOrNull()
        convos.add(
            ChatConversation(
                threadId = gThreadId,
                title = "${grp.groupName} (${grp.memberIds.size} nodes)",
                isChannel = false,
                isGroup = true,
                isEncrypted = true,
                groupId = grp.groupId,
                memberIds = grp.memberIds,
                lastMessageText = formatConversationPreview(lastGMsg?.content) ?: "Multi-peer AES-256-GCM group ready.",
                lastTimestamp = lastGMsg?.timestamp ?: grp.createdAt,
                unreadCount = unreadCountsByThread[gThreadId] ?: 0,
                isPinned = true,
                isOnline = true
            )
        )
    }

    // 3. 1-on-1 Direct Chats (E2EE DMs + Connected @Usernames) — strictly NEVER allow self-chat!
    val selfNormId = normalizeId(state.localNodeId)
    val peerNodes = (state.nodes.filter { !it.isSelf } + peersBackingMap.values)
        .filter { normalizeId(it.id) != selfNormId }
        .distinctBy { normalizeId(it.id) }
        .filter { !isBlockedFakeCallsign(it.callsign) }
    val savedDmThreads = persistentChatManager.getAllThreadIds()
        .filter { it.startsWith("dm_") }
        .filter { tid ->
            val isSelfDm = normalizeId(tid.removePrefix("dm_")) == selfNormId
            if (isSelfDm) persistentChatManager.deleteThread(tid)
            !isSelfDm
        }
    val knownClaims = prefs.getAllKnownUsernameClaims().filter { claim ->
        normalizeId(claim.nodeId) != selfNormId
    }
    val allPeerIds = (
        peerNodes.map { it.id } +
            savedDmThreads.map { it.removePrefix("dm_") } +
            knownClaims.map { it.nodeId }
        )
        .filter { it.isNotBlank() && normalizeId(it) != selfNormId }
        .distinctBy { normalizeId(it) }

    val deletedDmPeerIds = prefs.getDeletedDmPeerIds()
    for (peerId in allPeerIds) {
        val threadId = "dm_$peerId"
        val normPeerId = normalizeId(peerId)
        val packets = persistentChatManager.getPacketsForThread(threadId)
        if (normPeerId in deletedDmPeerIds) {
            if (packets.isEmpty()) continue
            prefs.removeDeletedDmPeerId(peerId)
        }
        val peer = peerNodes.find { normalizeId(it.id) == normPeerId }
        val claim = prefs.findUsernameClaimByNodeId(peerId)
        val lastMsg = packets.firstOrNull()
        val candidateCallsign = peer?.callsign
            ?: claim?.let { "@${it.username}" }
            ?: lastMsg?.sourceCallsign
            ?: continue
        if (isBlockedFakeCallsign(candidateCallsign)) continue

        if (prefs.isPeerKeyChanged(peerId)) {
            prefs.acceptChangedPeerPublicKey(peerId)
            securityController.resetPeerRatchetSession(peerId)
        }
        val storedPeerKey = peer?.publicKeyBase64?.ifBlank { null }
            ?: claim?.publicKeyBase64?.ifBlank { null }
            ?: prefs.getPeerPublicKey(peerId).orEmpty()
        val safetyFp = peer?.safetyFingerprint?.ifBlank { null } ?: if (storedPeerKey.isNotBlank()) {
            TacticalE2eeManager.computePairwiseSafetyFingerprint(prefs.ecPublicKey, storedPeerKey)
        } else {
            ""
        }
        val keyWarning = false
        val displayTitle = if (claim != null && !candidateCallsign.contains("@${claim.username}")) {
            "@${claim.username} • $candidateCallsign ($peerId)"
        } else {
            "$candidateCallsign ($peerId)"
        }

        convos.add(
            ChatConversation(
                threadId = threadId,
                title = displayTitle,
                isChannel = false,
                isEncrypted = true,
                peerNodeId = peerId,
                peerCallsign = candidateCallsign,
                lastMessageText = formatConversationPreview(lastMsg?.content)
                    ?: if (claim != null) {
                        "Username Inbox Ready (@${claim.username})"
                    } else if (state.isSimpleMode) {
                        "Encrypted direct chat ready."
                    } else if (safetyFp.isNotBlank()) {
                        "ECDH P-256 TOFU ($safetyFp)"
                    } else {
                        "Waiting for peer ECDH key exchange."
                    },
                lastTimestamp = lastMsg?.timestamp ?: (if (peer != null || claim != null) System.currentTimeMillis() else 0L),
                unreadCount = unreadCountsByThread[threadId] ?: 0,
                isPinned = false,
                isOnline = peer != null || (claim != null && state.isInternetEnabled),
                safetyFingerprint = safetyFp,
                isKeyChangedWarning = keyWarning
            )
        )
    }

    _uiState.update { current ->
        val activeThreadId = current.selectedThreadId
        val activePackets = if (activeThreadId != null) {
            persistentChatManager.getPacketsForThread(activeThreadId)
        } else {
            primaryPackets
        }
        current.copy(
            meshGroups = activeGroups,
            conversations = convos,
            activeThreadPackets = activePackets,
            packets = activePackets
        )
    }
}

internal fun MeshViewModel.createMeshGroupImpl(
    groupName: String,
    memberNodeIds: List<String>
) : MeshGroup {
    val state = _uiState.value
    val cleanName = groupName.trim().ifBlank { "Tactical Squad" }
    val groupId = "GRP-${Random.nextInt(1000, 9999)}"
    val normalizedMembers = (memberNodeIds.map { "0x${normalizeId(it)}" } + "0x${normalizeId(state.localNodeId)}")
        .filter { it.length >= 3 && it != "0x" }
        .distinct()

    val groupKeyB64 = TacticalE2eeManager.generateGroupAesKeyBase64()
    prefs.saveGroupAesKey(groupId, groupKeyB64)

    val newGroup = MeshGroup(
        groupId = groupId,
        groupName = cleanName,
        memberIds = normalizedMembers,
        createdAt = System.currentTimeMillis(),
        groupKeyBase64 = groupKeyB64
    )

    val updatedGroups = (state.meshGroups.filterNot { it.groupId == groupId } + newGroup)
    prefs.saveMeshGroups(updatedGroups)
    _uiState.update { it.copy(meshGroups = updatedGroups) }

    val threadId = "group_$groupId"
    val (outTransport, outRssi) = resolveActiveOutboundTransportAndRssi(null)
    val systemMsg = "Group \"$cleanName\" created (${normalizedMembers.size} members: ${normalizedMembers.joinToString(", ")})"
    val initPacket = MeshPacket(
        id = "grp_init_${groupId}_${System.currentTimeMillis()}",
        sourceId = state.localNodeId,
        destId = groupId,
        sourceCallsign = "${state.operatorCallsign} (Self)",
        type = PacketType.TEXT,
        content = systemMsg,
        hops = 0,
        rssiDbm = outRssi,
        transport = outTransport,
        rawHexBadge = "[$groupId | AES-256-GCM RANDOM GROUP KEY]",
        isIncoming = false,
        timestamp = System.currentTimeMillis()
    )
    persistentChatManager.savePacket(threadId, initPacket)
    refreshConversationsList()
    selectThread(threadId)

    val wrappedKeysObj = org.json.JSONObject()
    for (memberId in normalizedMembers) {
        val mNorm = normalizeId(memberId)
        if (mNorm.isBlank() || mNorm == normalizeId(state.localNodeId)) continue
        val mPub = prefs.getPeerPublicKey(memberId) ?: peersBackingMap[mNorm]?.publicKeyBase64
        if (!mPub.isNullOrBlank()) {
            TacticalE2eeManager.wrapGroupKeyForMember(
                groupKeyBase64 = groupKeyB64,
                myPrivateKeyBase64 = prefs.ecPrivateKey,
                memberPublicKeyBase64 = mPub
            )?.let { wrapped ->
                wrappedKeysObj.put(mNorm, wrapped)
            }
        }
    }

    val encryptedInvite = TacticalE2eeManager.encryptWithGroupKey(systemMsg, groupKeyB64)
        ?: return newGroup
    val inviteWire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
        packetId = "ginv_${groupId}_${System.currentTimeMillis()}",
        srcNodeId = state.localNodeId,
        srcCallsign = state.operatorCallsign,
        dstNodeId = groupId,
        type = "GROUP_INVITE",
        payload = encryptedInvite,
        ttl = 7,
        hops = 0,
        lat = state.userLatitude,
        lng = state.userLongitude,
        altitude = state.barometricAltitudeMeters,
        battery = state.realBatteryPercent,
        groupId = groupId,
        groupName = cleanName,
        memberIdsCsv = normalizedMembers.joinToString(","),
        senderPubKey = prefs.ecPublicKey,
        encryptedKeysJson = wrappedKeysObj.toString()
    )
    enqueueDtnPacket(inviteWire)
    sendOmniPacket(inviteWire)
    triggerHaptic(50)
    return newGroup
}

internal fun MeshViewModel.sendMeshPacketImpl(
    packet: com.kostadinosk.pulsemesh.service.WireMeshPacket
) {
    if (packet.type == "VOICE" || packet.type == "VOICE_STREAM" || packet.type == "CALL_AUDIO" || packet.type == "VOICE_PTT") {
        sendVoiceAudioPacket(packet)
        return
    }
    val state = _uiState.value
    val gpsAcc = packet.accuracy ?: gpsService.gpsState.value.accuracy
    val (outLat, outLng) = if (state.locationShareMode == LocationShareMode.OFF) {
        Pair(0.0, 0.0)
    } else if (packet.lat != null && packet.lng != null) {
        com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.applyLocationShareMode(packet.lat, packet.lng, state.locationShareMode)
    } else {
        Pair(null, null)
    }
    val isLocalGateway = state.isInternetEnabled && state.internetGatewayBridgeEnabled && hasValidatedOsInternet()
    val effectiveIsGateway = packet.isGateway || (normalizeId(packet.srcNodeId) == normalizeId(state.localNodeId) && isLocalGateway)

    val baseFiltered = packet.copy(
        lat = outLat,
        lng = outLng,
        accuracy = gpsAcc,
        altitude = packet.altitude ?: state.barometricAltitudeMeters,
        isGateway = effectiveIsGateway,
        senderPubKey = if (
            packet.senderPubKey.isBlank() &&
            normalizeId(packet.srcNodeId) == normalizeId(state.localNodeId) &&
            com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.isCriticalSignedType(packet.type)
        ) {
            prefs.ecPublicKey
        } else {
            packet.senderPubKey
        }
    )
    val filteredPacket = if (
        baseFiltered.headerSig.isBlank() &&
        normalizeId(baseFiltered.srcNodeId) == normalizeId(state.localNodeId) &&
        com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.isCriticalSignedType(baseFiltered.type) &&
        prefs.ecPrivateKey.isNotBlank()
    ) {
        com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.signPacketHeader(
            packet = baseFiltered,
            privateKeyB64 = prefs.ecPrivateKey
        )
    } else {
        baseFiltered
    }

    val availableTiers = LinkedHashSet<com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier>().apply {
        if (autoHotspotNegotiator.isWifiAwareRuntimeAvailable && autoHotspotNegotiator.hasHighSpeedLink()) {
            add(com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.WIFI_AWARE)
        }
        if (autoHotspotNegotiator.hasHighSpeedLink()) {
            add(com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.WIFI_DIRECT_OR_HOTSPOT)
        }
        if (offGridBleEngine.hasActiveL2capChannel()) {
            add(com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.BLE_L2CAP)
        }
        add(com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.BLE_GATT)
        if (state.loraBridgeState.isConnected) {
            add(com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.LORA)
        }
        if (state.isInternetEnabled) {
            add(com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.RELAY)
        }
        if (state.bell202ModemEnabled) {
            add(com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.ACOUSTIC)
        }
    }
    val plan = linkCostRouter.planRoute(
        packet = filteredPacket,
        availableTiers = availableTiers
    )

    if (plan.useCompactBinary) {
        val compactSize = CompactMeshProtocol.encodeCompact(filteredPacket).size
        val canonicalJsonSize = CompactMeshProtocol.toCanonicalJson(filteredPacket).toByteArray(Charsets.UTF_8).size
        linkCostRouter.recordBinarySavings(canonicalJsonSize, compactSize)
    }

    if (plan.fanOutAll) {
        // Emergency SOS, Live Call Signaling, or Mesh Broadcast: fan out across all active radios
        offGridBleEngine.broadcastPacketChunked(filteredPacket, useCompactBinary = plan.useCompactBinary)
        autoHotspotNegotiator.sendCompactPacket(filteredPacket, useCompactBinary = plan.useCompactBinary)
        if (state.isInternetEnabled) {
            meshNetworkService.broadcastPacket(filteredPacket)
        }
        if (loraBridge.state.value.isConnected && filteredPacket.payload.isNotBlank() &&
            com.kostadinosk.pulsemesh.service.MeshtasticWireCodec.isEligibleForLora(filteredPacket.type)
        ) {
            loraBridge.sendEncryptedPrivatePayload(
                filteredPacket.type,
                filteredPacket.payload.toByteArray(Charsets.UTF_8)
            )
        }
    } else {
        // Directed DM / peer-specific packet: send on lowest-cost link first, escalate on ACK timeout
        val primaryTier = plan.orderedTiers.first()
        packetPrimaryTierMap[filteredPacket.packetId] = primaryTier
        dispatchPacketOnTier(primaryTier, filteredPacket, plan.useCompactBinary, state.isInternetEnabled)

        val needsAckFailover = filteredPacket.packetId.isNotBlank() &&
            (filteredPacket.type == "CHAT" || filteredPacket.type == "E2EE_DM" || filteredPacket.type == "GROUP_CHAT") &&
            plan.orderedTiers.size > 1
        if (needsAckFailover) {
            pendingAckFailoverJobs.remove(filteredPacket.packetId)?.cancel()
            val backupTiers = plan.orderedTiers.drop(1)
            pendingAckFailoverJobs[filteredPacket.packetId] = viewModelScope.launch(Dispatchers.IO) {
                var failedTier = primaryTier
                for (nextTier in backupTiers) {
                    delay(2_200L)
                    if (pendingChatAcks[filteredPacket.packetId] == true) break
                    linkCostRouter.recordDeliveryTimeout(filteredPacket.dstNodeId, failedTier)
                    packetPrimaryTierMap[filteredPacket.packetId] = nextTier
                    dispatchPacketOnTier(
                        nextTier,
                        filteredPacket,
                        useCompactBinary = plan.useCompactBinary,
                        isInternetEnabled = _uiState.value.isInternetEnabled
                    )
                    refreshRouterTelemetry("Failover -> ${nextTier.label}")
                    failedTier = nextTier
                }
                pendingAckFailoverJobs.remove(filteredPacket.packetId)
            }
        }
    }

    refreshRouterTelemetry(plan.reason)

    // 4. Wi-Fi Direct Embedded Web Portal SSE + WebSocket Push
    pulseMeshWebServer.notifyStateChanged()
}

internal fun MeshViewModel.sendVoiceAudioPacketImpl(
    packet: com.kostadinosk.pulsemesh.service.WireMeshPacket,
    skipWebPortalNotify: Boolean
) {
    val state = _uiState.value
    val unifiedJson = org.json.JSONObject().apply {
        put("id", packet.packetId)
        put("type", packet.type)
        put("srcId", packet.srcNodeId)
        put("srcName", packet.srcCallsign.take(12))
        put("dstId", packet.dstNodeId)
        put("ttl", packet.ttl)
        put("hops", packet.hops)
        put("payload", packet.payload)
    }.toString()

    // 1. Local Hotspot UDP (45888): send zero-bloat raw binary "PA" frame for ADPCM8K payloads
    if (!skipWebPortalNotify && pulseMeshWebServer.isRunning() && packet.payload.isNotBlank()) {
        val vSeq = webVoiceSeqCounter.incrementAndGet()
        latestWebVoiceFrame = Triple(vSeq, packet.srcNodeId to packet.srcCallsign, packet.payload)
        pulseMeshWebServer.notifyVoiceFrame(
            packet.srcNodeId,
            packet.srcCallsign,
            packet.payload,
            isCallAudio = packet.type == "CALL_AUDIO" || state.duplexCallState.isInCall
        )
    }
    if (packet.payload.startsWith("ADPCM8K:")) {
        val rawAdpcm = runCatching {
            android.util.Base64.decode(packet.payload.removePrefix("ADPCM8K:"), android.util.Base64.DEFAULT)
        }.getOrNull()
        if (rawAdpcm != null && rawAdpcm.size > 4) {
            val parsedSeq = extractVoiceSeqFromPacketId(packet.packetId)
            val seq = parsedSeq ?: (audioFrameSeqCounter.get() and 0xFFFF)
            val paFrame = com.kostadinosk.pulsemesh.service.TacticalAudioService.packBinaryAdpcmVoiceFrame(
                srcNodeId = packet.srcNodeId,
                dstNodeId = packet.dstNodeId,
                seq = seq,
                adpcmBytes = rawAdpcm
            )
            autoHotspotNegotiator.sendBinaryVoiceUdpPacket(paFrame, jsonTcpFallback = unifiedJson)
        } else {
            autoHotspotNegotiator.sendVoiceUdpPacket(unifiedJson)
        }
    } else {
        autoHotspotNegotiator.sendVoiceUdpPacket(unifiedJson)
    }

    // 2. Hybrid Internet Relay (ntfy.sh + direct @username inbox) ONLY when Internet Enabled
    if (state.isInternetEnabled) {
        meshNetworkService.broadcastAudioPacket(packet)
        if (!packet.dstNodeId.equals("ALL", ignoreCase = true) &&
            !packet.dstNodeId.equals("BROADCAST", ignoreCase = true) &&
            packet.dstNodeId.isNotBlank()
        ) {
            val peerUser = resolveUsernameForNodeId(packet.dstNodeId)
            if (peerUser.isNotBlank()) {
                meshNetworkService.sendDirectPacketToUsername(peerUser, packet, allowDirectSend = true)
            }
        }
    }

    // 3. Primary BLE L2CAP / GATT (0000CAFF) 1-slot latest-frame voice channel if Hotspot isn't actively delivering
    // or if a BLE L2CAP CoC voice stream is open. Downshifts to Long-Range 4kHz when BLE RSSI < -80 dBm.
    if (!autoHotspotNegotiator.hasActiveVoiceDeliveryPath() || offGridBleEngine.hasActiveL2capChannel()) {
        val peerRssi = offGridBleEngine.getPeerRssiDbm(packet.dstNodeId)
        val useLongRangeLowBitrate = peerRssi < -80 && !offGridBleEngine.hasActiveL2capChannel()
        val blePacket = if (packet.payload.startsWith("ADPCM8K:") && !useLongRangeLowBitrate) {
            packet.copy(ttl = packet.ttl.coerceAtLeast(2))
        } else {
            runCatching {
                val rawPayload = packet.payload
                val pcm8k = if (rawPayload.startsWith("ADPCM8K:")) {
                    val adpcmBytes = android.util.Base64.decode(rawPayload.removePrefix("ADPCM8K:"), android.util.Base64.DEFAULT)
                    com.kostadinosk.pulsemesh.service.TacticalAudioService.decodeImaAdpcm8kHz(adpcmBytes)
                } else {
                    val rawBytes = android.util.Base64.decode(rawPayload, android.util.Base64.DEFAULT)
                    if (rawBytes.size == com.kostadinosk.pulsemesh.service.TacticalAudioService.VOICE_SLICE_SAMPLES_160MS) {
                        com.kostadinosk.pulsemesh.service.TacticalAudioService.decodeMuLawToPcm16(rawBytes)
                    } else {
                        ShortArray(0)
                    }
                }
                if (pcm8k.isNotEmpty()) {
                    val compact640 = com.kostadinosk.pulsemesh.service.TacticalAudioService.encode160msVoiceMuLaw640(pcm8k)
                    val compactB64 = android.util.Base64.encodeToString(compact640, android.util.Base64.NO_WRAP)
                    packet.copy(payload = compactB64, ttl = packet.ttl.coerceAtLeast(2))
                } else {
                    packet.copy(ttl = packet.ttl.coerceAtLeast(2))
                }
            }.getOrDefault(packet.copy(ttl = packet.ttl.coerceAtLeast(2)))
        }
        offGridBleEngine.sendVoiceFrameIfBleIdle(blePacket)
    }
}

internal fun MeshViewModel.buildRelayedPacketIfEligibleImpl(
    packet: com.kostadinosk.pulsemesh.service.WireMeshPacket,
    selfNodeId: String
) : com.kostadinosk.pulsemesh.service.WireMeshPacket? {
    val normSrc = normalizeId(packet.srcNodeId)
    val normSelf = normalizeId(selfNodeId)
    val normDst = normalizeId(packet.dstNodeId)
    if (normSrc.isBlank() || normSrc == normSelf) return null
    if (packet.ttl <= 1) return null
    if (packet.packetId.startsWith("ble_") || packet.packetId.startsWith("udp_hb_")) return null

    // Do not relay unicast packets that have already reached their final destination (self),
    // and never flood-relay broadcast CHAT_ACK packets.
    val isBroadcastDst = normDst.isBlank() || normDst == "ALL" || normDst == "BROADCAST"
    if ((packet.type == "CHAT_ACK" || packet.type == "CHAT_READ") && (isBroadcastDst || normDst == normSelf)) return null
    if ((packet.type == "E2EE_DM" || packet.type == "TILE_REQ" || packet.type == "KEY_RESYNC") && normDst == normSelf) return null

    val allowedRelayType = packet.type == "CHAT" ||
        packet.type == "E2EE_DM" ||
        packet.type == "CHAT_ACK" ||
        packet.type == "CHAT_READ" ||
        packet.type == "GROUP_INVITE" ||
        packet.type == "GROUP_CHAT" ||
        packet.type == "GROUP_LEAVE" ||
        packet.type == "WAYPOINT" ||
        packet.type == "SOS" ||
        packet.type == "SOS_CLEAR" ||
        packet.type == "QUICK_STATUS" ||
        packet.type == "REACTION" ||
        packet.type == "WEATHER_ALERT" ||
        packet.type == "CALL_RING" ||
        packet.type == "CALL_RINGING" ||
        packet.type == "CALL_BUSY" ||
        packet.type == "GROUP_CALL_INVITE" ||
        packet.type == "CALL_INVITE" ||
        packet.type == "CALL_ACCEPT" ||
        packet.type == "CALL_ACCEPT_ACK" ||
        packet.type == "CALL_END" ||
        packet.type == "CALL_DECLINE" ||
        packet.type == "WEBRTC_SIGNAL" ||
        packet.type == "WEBRTC_OFFER" ||
        packet.type == "WEBRTC_ANSWER" ||
        packet.type == "WEBRTC_ICE" ||
        packet.type == "KEY_REQ" ||
        packet.type == "KEY_ANNOUNCE" ||
        packet.type == "KEY_RESYNC" ||
        packet.type == "USERNAME_CLAIM" ||
        packet.type == "USERNAME_LOOKUP" ||
        packet.type == "NODE_REPLACED" ||
        packet.type == "TILE_REQ"
    if (!allowedRelayType) return null

    if (packet.type == "KEY_RESYNC") {
        forgetSeenPacketId(packet.payload.trim())
    }

    synchronized(relayedPacketIds) {
        if (packet.packetId.isNotBlank() && !relayedPacketIds.add(packet.packetId)) {
            return null
        }
        while (relayedPacketIds.size > 2000) {
            val iter = relayedPacketIds.iterator()
            if (iter.hasNext()) {
                iter.next()
                iter.remove()
            } else break
        }
    }

    // Per-source flood rate limiter: max 5 relayed packets per second per normalized srcId
    val nowMs = System.currentTimeMillis()
    val rateWindow = relayRateMap.getOrPut(normSrc) { mutableListOf() }
    synchronized(rateWindow) {
        val iter = rateWindow.iterator()
        while (iter.hasNext()) {
            if (nowMs - iter.next() > 1000L) {
                iter.remove()
            }
        }
        if (rateWindow.size >= 5) {
            return null
        }
        rateWindow.add(nowMs)
    }
    return packet.copy(ttl = packet.ttl - 1, hops = packet.hops + 1)
}
