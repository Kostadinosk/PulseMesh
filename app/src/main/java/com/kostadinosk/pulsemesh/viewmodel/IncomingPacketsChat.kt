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

/** Handles `ChatController.TYPE_MSG_EDIT`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleMsgEdit(c: IncomingPacketContext): Boolean {
    with(c) {
        runCatching {
            val obj = org.json.JSONObject(packet.payload)
            val targetId = obj.optString("targetId")
            val tid = obj.optString("threadId")
            val content = obj.optString("content")
            val editedAt = obj.optLong("editedAt", System.currentTimeMillis())
            if (targetId.isNotBlank() && tid.isNotBlank()) {
                chatController.applyEdit(tid, targetId, content, editedAt)
                _uiState.update { cur ->
                    cur.copy(
                        activeThreadPackets = cur.activeThreadPackets.map {
                            if (it.id == targetId) it.copy(content = content, editedAtMs = editedAt) else it
                        }
                    )
                }
                refreshConversationsList()
            }
        }
    }
    return true
}

/** Handles `ChatController.TYPE_MSG_UNSEND`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleMsgUnsend(c: IncomingPacketContext): Boolean {
    with(c) {
        val targetId = packet.payload.trim()
        if (targetId.isNotBlank() && chatController.applyUnsend(targetId)) {
            _uiState.update { cur ->
                cur.copy(
                    activeThreadPackets = cur.activeThreadPackets.map {
                        if (it.id == targetId) it.copy(isUnsent = true, content = "[Message unsent]") else it
                    }
                )
            }
            refreshConversationsList()
        }
    }
    return true
}

/** Handles `ChatController.TYPE_MSG_READ`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleMsgRead(c: IncomingPacketContext): Boolean {
    with(c) {
        runCatching {
            val obj = org.json.JSONObject(packet.payload)
            val targetId = obj.optString("targetId")
            if (targetId.isNotBlank() && chatController.applyReadReceipt(targetId)) {
                _uiState.update { cur ->
                    cur.copy(
                        activeThreadPackets = cur.activeThreadPackets.map {
                            if (it.id == targetId) it.copy(isDelivered = true, deliveryStatus = "READ") else it
                        }
                    )
                }
            }
        }
    }
    return true
}

/** Handles `ChatController.TYPE_TYPING_START`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleTypingStart(c: IncomingPacketContext): Boolean {
    with(c) {
        val tid = packet.payload.ifBlank { "dm_${canonicalSrcId}" }
        chatController.updateTypingIndicator(tid, effectiveCallsign, isTyping = true)
    }
    return true
}

/** Handles `ChatController.TYPE_TYPING_STOP`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleTypingStop(c: IncomingPacketContext): Boolean {
    with(c) {
        val tid = packet.payload.ifBlank { "dm_${canonicalSrcId}" }
        chatController.updateTypingIndicator(tid, effectiveCallsign, isTyping = false)
    }
    return true
}

/** Handles `"CHAT_ACK"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleChatAck(c: IncomingPacketContext): Boolean {
    with(c) {
        val ackedId = packet.payload.trim()
        if (ackedId.isNotBlank()) {
            pendingChatAcks[ackedId] = true
            pendingAckFailoverJobs.remove(ackedId)?.cancel()
            val ackTier = packetPrimaryTierMap.remove(ackedId) ?: mapTransportToTier(packet.sourceTransport)
            linkCostRouter.recordAckSuccess(packet.srcNodeId, ackTier)
            refreshRouterTelemetry()
            val remainingDtn = dtnController.onCustodyAckReceived(ackedId)
            val updated = persistentChatManager.markPacketDelivered(ackedId, effectiveCallsign)
            // Immediately update in-memory UI packets so the checkmark flips to RECEIVED without delay
            _uiState.update { cur ->
                val updatedPkts = cur.packets.map { mp ->
                    if (mp.id == ackedId && (!mp.isDelivered || (effectiveCallsign.isNotBlank() && mp.ackedByCallsign.isBlank()))) {
                        mp.copy(
                            isDelivered = true,
                            deliveryStatus = if (mp.deliveryStatus == "READ") "READ" else "RECEIVED",
                            ackedByCallsign = effectiveCallsign.ifBlank { mp.ackedByCallsign }
                        )
                    } else mp
                }
                val updatedThreadPkts = cur.activeThreadPackets.map { mp ->
                    if (mp.id == ackedId && (!mp.isDelivered || (effectiveCallsign.isNotBlank() && mp.ackedByCallsign.isBlank()))) {
                        mp.copy(
                            isDelivered = true,
                            deliveryStatus = if (mp.deliveryStatus == "READ") "READ" else "RECEIVED",
                            ackedByCallsign = effectiveCallsign.ifBlank { mp.ackedByCallsign }
                        )
                    } else mp
                }
                cur.copy(
                    packets = updatedPkts,
                    activeThreadPackets = updatedThreadPkts,
                    pendingDtnCount = remainingDtn
                )
            }
            if (updated) {
                refreshConversationsList()
            }
            pulseMeshWebServer.notifyStateChanged()
        }
    }
    return true
}

/** Handles `"CHAT_READ"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleChatRead(c: IncomingPacketContext): Boolean {
    with(c) {
        val readId = packet.payload.trim()
        if (readId.isNotBlank()) {
            pendingChatAcks[readId] = true
            pendingAckFailoverJobs.remove(readId)?.cancel()
            val remainingDtn = dtnController.onCustodyAckReceived(readId)
            val updated = persistentChatManager.markPacketRead(readId)
            _uiState.update { cur ->
                val updatedPkts = cur.packets.map { mp ->
                    if (mp.id == readId) {
                        mp.copy(
                            isDelivered = true,
                            deliveryStatus = "READ",
                            ackedByCallsign = effectiveCallsign.ifBlank { mp.ackedByCallsign }
                        )
                    } else mp
                }
                val updatedThreadPkts = cur.activeThreadPackets.map { mp ->
                    if (mp.id == readId) {
                        mp.copy(
                            isDelivered = true,
                            deliveryStatus = "READ",
                            ackedByCallsign = effectiveCallsign.ifBlank { mp.ackedByCallsign }
                        )
                    } else mp
                }
                cur.copy(
                    packets = updatedPkts,
                    activeThreadPackets = updatedThreadPkts,
                    pendingDtnCount = remainingDtn
                )
            }
            if (updated) {
                refreshConversationsList()
            }
            pulseMeshWebServer.notifyStateChanged()
        }
    }
    return true
}

/** Handles `"GROUP_LEAVE"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleGroupLeave(c: IncomingPacketContext): Boolean {
    with(c) {
        val grpId = packet.groupId.ifBlank { packet.dstNodeId }.trim()
        if (grpId.isBlank()) return false
        val existing = _uiState.value.meshGroups.find { it.groupId == grpId }
            ?: prefs.loadMeshGroups().find { it.groupId == grpId }
            ?: return false
        val filteredMembers = existing.memberIds.filterNot { normalizeId(it) == normSrc }
        val updatedGroup = existing.copy(memberIds = filteredMembers)
        val updatedGroups = _uiState.value.meshGroups.filterNot { it.groupId == grpId } + updatedGroup
        prefs.saveMeshGroups(updatedGroups)
        _uiState.update { it.copy(meshGroups = updatedGroups) }
        refreshConversationsList()
    }
    return true
}

/** Handles `"GROUP_INVITE", "GROUP_CHAT"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleGroupInvite(c: IncomingPacketContext): Boolean {
    with(c) {
        val grpId = packet.groupId.ifBlank { packet.dstNodeId }.trim()
        if (grpId.isBlank()) return false
        val grpName = packet.groupName.ifBlank { "Group $grpId" }.trim()
        val parsedMembers = packet.memberIdsCsv
            .split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() }

        val existingGroup = _uiState.value.meshGroups.find { it.groupId == grpId }
            ?: prefs.loadMeshGroups().find { it.groupId == grpId }

        val effectiveMembers = if (parsedMembers.isNotEmpty()) {
            parsedMembers
        } else {
            existingGroup?.memberIds ?: emptyList()
        }

        // Check if our own myNodeId is in memberIds
        val isMember = effectiveMembers.any { normalizeId(it) == normSelf } ||
            (existingGroup?.memberIds?.any { normalizeId(it) == normSelf } == true)

        if (!isMember) {
            // Not a member: do not display locally (buildRelayedPacketIfEligible already forwarded it with ttl - 1)
            return false
        }

        val senderPubForWrap = prefs.getPeerPublicKey(canonicalSrcId)
            ?: packet.senderPubKey.takeIf { TacticalE2eeManager.isValidEcPublicKeyBase64(it) }.orEmpty()

        if (packet.encryptedKeysJson.isNotBlank() && senderPubForWrap.isNotBlank()) {
            runCatching {
                val keysObj = org.json.JSONObject(packet.encryptedKeysJson)
                val wrappedForMe = keysObj.optString(normSelf)
                    .ifBlank { keysObj.optString("0x$normSelf") }
                    .ifBlank { keysObj.optString("0X$normSelf") }
                if (wrappedForMe.isNotBlank()) {
                    TacticalE2eeManager.unwrapGroupKeyFromMember(
                        wrappedPayload = wrappedForMe,
                        myPrivateKeyBase64 = prefs.ecPrivateKey,
                        senderPublicKeyBase64 = senderPubForWrap
                    )?.let { unwrappedKey ->
                        prefs.saveGroupAesKey(grpId, unwrappedKey)
                    }
                }
            }
        }

        val activeGroupKey = prefs.getGroupAesKey(grpId)
            ?: existingGroup?.groupKeyBase64.orEmpty()

        // Automatically add or update the MeshGroup in meshGroups & SharedPreferences
        val mergedGroup = MeshGroup(
            groupId = grpId,
            groupName = if (grpName.startsWith("Group ") && existingGroup != null) existingGroup.groupName else grpName,
            memberIds = effectiveMembers.map { "0x${normalizeId(it)}" }.distinct(),
            createdAt = existingGroup?.createdAt ?: packet.timestamp,
            groupKeyBase64 = activeGroupKey
        )
        val updatedGroups = (_uiState.value.meshGroups.filterNot { it.groupId == grpId } + mergedGroup)
        prefs.saveMeshGroups(updatedGroups)
        _uiState.update {
            it.copy(
                meshGroups = updatedGroups,
                nodes = updatedNodes,
                activePeerCount = peerCount
            )
        }

        if (packet.packetId.isNotBlank()) {
            val ackPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = "ack_${packet.packetId}_${state.localNodeId}_${System.currentTimeMillis() and 0xFFFF}",
                srcNodeId = state.localNodeId,
                srcCallsign = state.operatorCallsign,
                dstNodeId = packet.srcNodeId,
                type = "CHAT_ACK",
                payload = packet.packetId,
                ttl = 5,
                hops = 0,
                srcUsername = state.claimedUsername,
                dstUsername = packet.srcUsername
            )
            sendMeshPacket(ackPkt)
            if (packet.srcUsername.isNotBlank() && (state.isInternetEnabled || hasValidatedOsInternet())) {
                meshNetworkService.sendDirectPacketToUsername(packet.srcUsername, ackPkt, allowDirectSend = true)
            }
        }

        val decryptedText = TacticalE2eeManager.decryptWithGroupKey(packet.payload, activeGroupKey)
        val groupThreadId = "group_$grpId"
        val groupMsgPkt = MeshPacket(
            id = packet.packetId,
            sourceId = peerNode?.id ?: canonicalSrcId,
            destId = grpId,
            sourceCallsign = effectiveCallsign,
            type = PacketType.TEXT,
            content = decryptedText,
            hops = receivedHops,
            rssiDbm = resolvedRssiDbm,
            transport = resolvedTransport,
            rawHexBadge = "[${packet.packetId} | $canonicalSrcId->$grpId | Hop $receivedHops]",
            isIncoming = true,
            timestamp = packet.timestamp
        )
        persistentChatManager.savePacket(groupThreadId, groupMsgPkt)
        if (!state.isAppInForeground || state.selectedTabIndex != 1 || state.selectedThreadId != groupThreadId) {
            unreadCountsByThread.compute(groupThreadId) { _, prev -> (prev ?: 0) + 1 }
            val grpName = state.meshGroups.find { it.groupId == grpId }?.groupName ?: "Group $grpId"
            notificationManager.showChatNotification(
                threadId = groupThreadId,
                senderCallsign = "$effectiveCallsign @ $grpName",
                senderNodeId = canonicalSrcId,
                messagePreview = decryptedText,
                transport = resolvedTransport
            )
        }
        refreshConversationsList()
        scheduleAccountBackupSync()
        triggerHaptic(40)
    }
    return true
}

/** Handles `"CHAT", "E2EE_DM"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleChat(c: IncomingPacketContext): Boolean {
    with(c) {
        val isDirectedToMe = normalizeId(packet.dstNodeId) == normSelf || (packet.type == "E2EE_DM" && (packet.dstNodeId == "ALL" || packet.dstNodeId == "BROADCAST"))
        val isEncryptedChannel = packet.dstNodeId == "ENC_TACNET"
        val isPublic = (packet.dstNodeId == "ALL" || packet.dstNodeId == "BROADCAST") && packet.type != "E2EE_DM"

        _uiState.update {
            it.copy(
                nodes = updatedNodes,
                activePeerCount = peerCount
            )
        }

        if (isPublic || isEncryptedChannel || isDirectedToMe) {
            val threadId = when {
                isPublic -> "channel_primary"
                isEncryptedChannel -> "channel_encrypted"
                else -> "dm_${peerNode?.id ?: canonicalSrcId}"
            }

            val fallbackKey = packet.senderPubKey.ifBlank {
                prefs.getPendingChangedPeerPublicKey(canonicalSrcId).orEmpty()
            }
            var isLegacyNoForwardSecrecy = false
            val displayContent = when {
                packet.payload.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX_V3) ||
                    packet.payload.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX) -> {
                    val peerPubKey = prefs.getPeerPublicKey(canonicalSrcId)
                        ?: peersBackingMap[normalizeId(canonicalSrcId)]?.publicKeyBase64?.takeIf { it.isNotBlank() }
                        ?: prefs.findUsernameClaimByNodeId(canonicalSrcId)?.publicKeyBase64?.takeIf { it.isNotBlank() }
                        ?: fallbackKey
                    securityController.decryptDmResult(canonicalSrcId, peerPubKey, packet.payload, fallbackKey).plaintext
                }
                packet.payload.startsWith("E2EE_ECDH_V2:") -> {
                    val peerPubKey = prefs.getPeerPublicKey(canonicalSrcId)
                        ?: peersBackingMap[normalizeId(canonicalSrcId)]?.publicKeyBase64?.takeIf { it.isNotBlank() }
                        ?: prefs.findUsernameClaimByNodeId(canonicalSrcId)?.publicKeyBase64?.takeIf { it.isNotBlank() }
                        ?: fallbackKey
                    val legacyRes = securityController.decryptDmResult(canonicalSrcId, peerPubKey, packet.payload, fallbackKey)
                    isLegacyNoForwardSecrecy = legacyRes.isLegacyStaticEcdh
                    legacyRes.plaintext
                }
                packet.payload.startsWith("ENC:") -> {
                    val parts = packet.payload.split(":")
                    if (parts.size >= 5) {
                        val ctHex = parts[1]
                        val nonceHex = parts[2]
                        val macTag = parts[3]
                        val senderFp = parts[4]
                        val sharedSecret = if (isEncryptedChannel) "TACNET_SHARED_SECRET_KEY_001" else state.ecPublicKey.ifBlank { "0123456789ABCDEF0123456789ABCDEF" }
                        TacticalE2eeManager.decrypt(
                            com.kostadinosk.pulsemesh.crypto.EncryptedPayload(ctHex, nonceHex, macTag, senderFp),
                            sharedSecret
                        )
                    } else {
                        packet.payload
                    }
                }
                else -> packet.payload
            }

            // Authenticated Double-Ratchet encrypted hotspot credential share (replaces cleartext BLE broadcast)
            if (packet.type == "E2EE_DM" &&
                (packet.payload.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX_V3) ||
                    packet.payload.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX)) &&
                displayContent.trim().startsWith("{")
            ) {
                val credJson = runCatching { org.json.JSONObject(displayContent) }.getOrNull()
                if (credJson != null && credJson.optString("pmType") == "HOTSPOT_CRED_V2") {
                    val ssid = credJson.optString("ssid").trim()
                    val pass = credJson.optString("passphrase").trim()
                    val hostIp = credJson.optString("hostIp").ifBlank { "192.168.49.1" }
                    val expiresAtMs = credJson.optLong("expiresAtMs", 0L)
                    if (expiresAtMs > 0L && System.currentTimeMillis() > expiresAtMs) {
                        ConnectionDoctor.logEvent(
                            ConnectionDoctor.Transport.WIFI,
                            "WIFI_CRED_EXPIRED",
                            "Ignored expired HOTSPOT_CRED_V2 from ${ConnectionDoctor.redactId(canonicalSrcId)}"
                        )
                        return false
                    }
                    if (ssid.isNotBlank() && pass.isNotBlank()) {
                        val peerCallsign = peersBackingMap[normSrc]?.callsign?.ifBlank { packet.srcCallsign } ?: packet.srcCallsign
                        val isVerified = prefs.isPeerExplicitlyVerified(canonicalSrcId)
                        val trustLabel = if (isVerified) "Verified contact" else "Unverified contact"
                        peersBackingMap[normSrc]?.let { existing ->
                            peersBackingMap[normSrc] = existing.copy(
                                hotspotSsid = ssid,
                                hotspotPass = pass,
                                ipAddress = hostIp,
                                isHotspotHost = true
                            )
                        }
                        _uiState.update { cur -> cur.copy(nodes = buildMergedNodesList(cur.nodes)) }
                        ConnectionDoctor.logEvent(
                            ConnectionDoctor.Transport.WIFI,
                            "WIFI_CRED_RECEIVED",
                            "Received E2EE HOTSPOT_CRED_V2 from ${ConnectionDoctor.redactId(canonicalSrcId)} ($trustLabel)"
                        )
                        autoHotspotNegotiator.handleHotspotAutoJoin(
                            hostNodeId = canonicalSrcId,
                            ssid = ssid,
                            passphrase = pass,
                            hostIp = hostIp,
                            hostCallsign = peerCallsign,
                            trustLabel = trustLabel,
                            expiresAtMs = expiresAtMs,
                            autoJoinVerified = isVerified && prefs.autoJoinVerifiedWifiEnabled
                        )
                    }
                    return false
                }
            }

            // If an encrypted DM could not be decrypted because the sender still used our old keypair
            // or a desynced ratchet chain, DO NOT send CHAT_ACK and DO NOT render a broken placeholder;
            // instead reset our ratchet session, announce our current public key, and request automatic KEY_RESYNC.
            if (packet.type == "E2EE_DM" && isDmDecryptionErrorPlaceholder(displayContent)) {
                forgetSeenPacketId(packet.packetId)
                securityController.resetPeerRatchetSession(canonicalSrcId)
                val nowResync = System.currentTimeMillis()
                val resyncKey = "${normSrc}_${packet.packetId}"
                val lastSent = lastKeyResyncSentMs[resyncKey] ?: 0L
                if (nowResync - lastSent >= 1_200L) {
                    lastKeyResyncSentMs[resyncKey] = nowResync
                    val senderUser = packet.srcUsername.ifBlank {
                        prefs.findUsernameClaimByNodeId(packet.srcNodeId)?.username.orEmpty()
                    }
                    val resyncPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                        packetId = "kresync_${normSelf}_${normSrc}_${nowResync and 0xFFFFF}",
                        srcNodeId = state.localNodeId,
                        srcCallsign = state.operatorCallsign,
                        dstNodeId = canonicalSrcId,
                        type = "KEY_RESYNC",
                        payload = packet.packetId,
                        ttl = 5,
                        hops = 0,
                        senderPubKey = prefs.ecPublicKey,
                        srcUsername = state.claimedUsername,
                        dstUsername = senderUser
                    )
                    sendMeshPacket(resyncPkt)
                    if (senderUser.isNotBlank() && (state.isInternetEnabled || hasValidatedOsInternet())) {
                        meshNetworkService.sendDirectPacketToUsername(senderUser, resyncPkt, allowDirectSend = true)
                    }
                    announcePublicKey(force = true)
                }
                return false
            }

            // Send back a lightweight CHAT_ACK only after clean decryption/receipt
            if (packet.packetId.isNotBlank()) {
                val ackTargetUsername = packet.srcUsername.ifBlank {
                    prefs.findUsernameClaimByNodeId(packet.srcNodeId)?.username.orEmpty()
                }
                val ackPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = "ack_${packet.packetId}_${state.localNodeId}_${System.currentTimeMillis() and 0xFFFF}",
                    srcNodeId = state.localNodeId,
                    srcCallsign = state.operatorCallsign,
                    dstNodeId = packet.srcNodeId,
                    type = "CHAT_ACK",
                    payload = packet.packetId,
                    ttl = 5,
                    hops = 0,
                    srcUsername = state.claimedUsername,
                    dstUsername = ackTargetUsername
                )
                sendMeshPacket(ackPkt)
                if (ackTargetUsername.isNotBlank() && (state.isInternetEnabled || hasValidatedOsInternet())) {
                    meshNetworkService.sendDirectPacketToUsername(ackTargetUsername, ackPkt, allowDirectSend = true)
                }
            }

            val legacySuffix = if (isLegacyNoForwardSecrecy) " | LEGACY_NO_FS" else ""
            val chatPkt = MeshPacket(
                id = packet.packetId,
                sourceId = peerNode?.id ?: canonicalSrcId,
                destId = packet.dstNodeId,
                sourceCallsign = effectiveCallsign,
                type = PacketType.TEXT,
                content = displayContent,
                hops = receivedHops,
                rssiDbm = resolvedRssiDbm,
                transport = resolvedTransport,
                rawHexBadge = "[${packet.packetId} | $canonicalSrcId->${packet.dstNodeId} | Hop $receivedHops$legacySuffix]",
                isIncoming = true,
                timestamp = packet.timestamp
            )

            if (packet.srcUsername.isNotBlank()) {
                val normSenderUser = TacticalE2eeManager.normalizeUsername(packet.srcUsername)
                if (TacticalE2eeManager.isValidUsername(normSenderUser) && prefs.getUsernameClaim(normSenderUser) == null) {
                    prefs.saveUsernameClaim(
                        com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord(
                            username = normSenderUser,
                            displayName = effectiveCallsign,
                            nodeId = peerNode?.id ?: canonicalSrcId,
                            publicKeyBase64 = packet.senderPubKey,
                            saltHex = "",
                            pinHash = "",
                            recoveryHash = "",
                            claimedAt = 0L
                        )
                    )
                }
            }
            persistentChatManager.savePacket(threadId, chatPkt)
            val isCurrentlyViewingThisThread = appInForeground &&
                _uiState.value.selectedTabIndex == 1 &&
                _uiState.value.selectedThreadId == threadId
            if (!isCurrentlyViewingThisThread) {
                unreadCountsByThread.compute(threadId) { _, prev -> (prev ?: 0) + 1 }
                notificationManager.showChatNotification(
                    threadId = threadId,
                    senderCallsign = effectiveCallsign,
                    senderNodeId = canonicalSrcId,
                    messagePreview = displayContent,
                    transport = resolvedTransport
                )
            } else if (threadId.startsWith("dm_") && packet.packetId.isNotBlank()) {
                // Thread is actively open on screen: immediately dispatch CHAT_READ receipt over mesh & internet relay
                val readTargetUser = packet.srcUsername.ifBlank {
                    prefs.findUsernameClaimByNodeId(packet.srcNodeId)?.username.orEmpty()
                }
                val readPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = "read_${packet.packetId}_${state.localNodeId}_${System.currentTimeMillis() and 0xFFFF}",
                    srcNodeId = state.localNodeId,
                    srcCallsign = state.operatorCallsign,
                    dstNodeId = packet.srcNodeId,
                    type = "CHAT_READ",
                    payload = packet.packetId,
                    ttl = 5,
                    hops = 0,
                    srcUsername = state.claimedUsername,
                    dstUsername = readTargetUser
                )
                sendMeshPacket(readPkt)
                if (readTargetUser.isNotBlank() && (state.isInternetEnabled || hasValidatedOsInternet())) {
                    meshNetworkService.sendDirectPacketToUsername(readTargetUser, readPkt, allowDirectSend = true)
                }
            }
            refreshConversationsList()
            scheduleAccountBackupSync()
            triggerHaptic(40)
        }
    }
    return true
}

/** Handles `"REACTION"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleReaction(c: IncomingPacketContext): Boolean {
    with(c) {
        var targetId = ""
        var emoji = ""
        val jsonObj = runCatching { org.json.JSONObject(packet.payload) }.getOrNull()
        if (jsonObj != null) {
            targetId = jsonObj.optString("targetId").trim()
            emoji = jsonObj.optString("emoji").trim()
        } else if (packet.payload.contains("|")) {
            val parts = packet.payload.split("|", limit = 2)
            targetId = parts[0].trim()
            emoji = parts.getOrElse(1) { "" }.trim()
        }
        if (targetId.isNotBlank() && emoji.isNotBlank()) {
            if (persistentChatManager.toggleReaction(targetId, emoji, effectiveCallsign)) {
                refreshConversationsList()
                pulseMeshWebServer.notifyStateChanged()
            }
        }
    }
    return true
}
