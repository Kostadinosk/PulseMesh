// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.crypto.EncryptedPayload
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.CompactMeshProtocol
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.FileCrypto
import com.kostadinosk.pulsemesh.service.FileOffer
import com.kostadinosk.pulsemesh.service.packetCopyKey
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import com.kostadinosk.pulsemesh.service.TacticalAudioService
import com.kostadinosk.pulsemesh.util.AppStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** A text of #TacNet-Encrypted as it goes on air. Whatever types into the channel uses this. */
internal fun MeshViewModel.sealForEncryptedChannel(text: String): EncryptedPayload = TacticalE2eeManager.encrypt(
    plaintext = text,
    sharedSecretHex = "TACNET_SHARED_SECRET_KEY_001",
    senderFingerprint = _uiState.value.ecFingerprint
)

internal val EncryptedPayload.wirePayload get() = "ENC:$ciphertextHex:$nonceHex:$macTagHex:$senderFingerprint"

internal fun MeshViewModel.sendMessageInThreadImpl(
    threadId: String,
    text: String,
    /** A file of a private or group chat: [text] is its offer, and the chat shows the file instead. */
    file: OutgoingFile? = null
) {
    if (text.isBlank()) return
    val state = _uiState.value
    val trimmed = asTypedText(text.trim())
    val pktId = "PKT#${(System.currentTimeMillis() and 0xFFFFFL).toString(16).uppercase()}${Random.nextInt(100, 999)}"

    val isPrimary = threadId == "channel_primary"
    val isEncChannel = threadId == "channel_encrypted"
    val isGroupChat = threadId.startsWith("group_")
    val isDm = threadId.startsWith("dm_")
    if (isDm && normalizeId(threadId.removePrefix("dm_")) == normalizeId(state.localNodeId)) {
        deleteOwnChat(threadId)
        return
    }
    if (isDm && prefs.peerIds.isUnknownContact(threadId.removePrefix("dm_"))) {
        _uiState.update { it.copy(dmSecurityErrorBanner = unknownContactText(prefs.appLanguage)) }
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
        rowOf(targetDest) ?: state.nodes.find { !it.isSelf && isSameContact(it.id, targetDest) }
    } else null

    val (realOutboundTransport, realOutboundRssi) = resolveActiveOutboundTransportAndRssi(targetPeerNode)
    val recipientClaim = if (isDm) prefs.findUsernameClaimByNodeId(fullIdOf(targetDest)) else null
    val canDirectInboxOnline = state.isInternetEnabled || hasValidatedOsInternet()

    val wirePayload: String
    val badge: String
    var canTransmitWire = true
    var inboxOnlyWithoutEcdh = false
    var dmSessionFailed = false
    // Nothing is encrypted for a contact whose changed key the user still has to check.
    val isPaused = isDm && isSendingPaused(targetDest)

    if (isGroupChat) {
        val groupKeyB64 = ensureGroupKey(targetDest)
        // Without the key the message waits: a key made up here is one that no member has.
        val encGroup = groupKeyB64?.let { TacticalE2eeManager.encryptWithGroupKey(trimmed, it) }
        if (encGroup != null) {
            wirePayload = encGroup
            badge = "[$pktId | ${state.localNodeId}->$targetDest | GROUP AES-256-GCM]"
        } else {
            wirePayload = ""
            canTransmitWire = false
            badge = "[$pktId | GROUP KEY PENDING]"
        }
    } else if (isPaused) {
        wirePayload = ""
        canTransmitWire = false
        badge = "[$pktId | SEND PAUSED]"
    } else if (isEncChannel || isDm) {
        if (isDm) {
            val peerPubKey = contactKeyOf(targetDest).orEmpty()
            when (val dmRes = securityController.encryptDmResult(fullIdOf(targetDest), peerPubKey, trimmed)) {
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
                        it.copy(dmSecurityErrorBanner = say("Waiting for key exchange with $targetDest (message queued; sends automatically when keys arrive)", "Αναμονή ανταλλαγής κλειδιών με $targetDest (το μήνυμα περιμένει και θα σταλεί μόλις φτάσουν τα κλειδιά)"))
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
            val enc = sealForEncryptedChannel(trimmed)
            wirePayload = enc.wirePayload
            badge = "[$pktId | ${state.localNodeId}->$targetDest | E2EE: AES-256-GCM | TAG: ${enc.macTagHex}]"
        }
    } else {
        wirePayload = trimmed
        badge = "[$pktId | ${state.localNodeId}->ALL | Hops: 0/7 | $realOutboundTransport]"
    }

    val nowMs = System.currentTimeMillis()
    val effectiveBurnSec = state.perThreadBurnTtlMap[threadId] ?: state.messageBurnTtlSeconds
    val burnExpMs = if (effectiveBurnSec > 0) nowMs + effectiveBurnSec * 1000L else 0L
    val replyTarget = if (file == null) state.replyingToPacket else null
    val parsedVoiceNote = com.kostadinosk.pulsemesh.voice.VoiceNoteEngine.parsePayload(trimmed)
    // Over independent servers it is sent once one of them says so, not before.
    val waitsForServer = isDm && waitsForServer(targetDest)
    val hasOutboundPath = canTransmitWire && !waitsForServer && (
        state.isInternetEnabled ||
            autoHotspotNegotiator.hasHighSpeedLink() ||
            state.activePeerCount > 0 ||
            offGridBleEngine.isBleHardwareReady()
        )
    val noRouteReason = if (canTransmitWire && !hasOutboundPath) {
        if (waitsForServer) {
            "Waiting for a server"
        } else if (state.activePeerCount == 0 && !autoHotspotNegotiator.hasHighSpeedLink() && !state.isInternetEnabled) {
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
        content = file?.entryContent ?: trimmed,
        hops = 0,
        rssiDbm = realOutboundRssi,
        transport = when {
            dmSessionFailed -> "SESSION FAILED"
            isPaused -> PAUSED_TRANSPORT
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
        attachmentPath = file?.blobPath.orEmpty(),
        attachmentMime = file?.offer?.mime ?: if (parsedVoiceNote != null) "audio/pulsemesh-voicenote" else "",
        attachmentName = file?.offer?.name.orEmpty(),
        attachmentSizeBytes = file?.offer?.size ?: 0L,
        voiceDurationMs = parsedVoiceNote?.durationMs ?: 0L
    )
    if (replyTarget != null) {
        _uiState.update { it.copy(replyingToPacket = null) }
    }

    // Immediately display the message in the sender's chat list
    persistentChatManager.savePacket(threadId, userPacket)
    // From now on they are a contact the user chose, and can be told of the groups they are in.
    if (isDm && !isPaused) sendWaitingGroupInvites(targetDest)
    refreshConversationsList()
    scheduleAccountBackupSync()
    triggerHaptic(30)

    if (!canTransmitWire) {
        // It is for those who are in now, however long it waits.
        if (isGroupChat) noteWrittenFor(pktId, targetDest)
        // If a DM is waiting for a peer's ECDH public key and we have Internet, auto-fetch the peer's claim & flush
        if (isDm && recipientClaim != null && canDirectInboxOnline) {
            viewModelScope.launch(Dispatchers.IO) {
                val fetched = meshNetworkService.pollUsernameClaim(recipientClaim.username, allowDirectLookup = true)
                if (fetched != null && TacticalE2eeManager.isValidEcPublicKeyBase64(fetched.publicKeyBase64)) {
                    prefs.saveUsernameClaim(fetched)
                    prefs.offerPeerPublicKey(fullIdOf(targetDest), fetched.publicKeyBase64)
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
        memberIdsCsv = groupObj?.let { memberListOf(it) }.orEmpty(),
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
    if (file != null) {
        sendFileChunks(threadId, targetDest, file, pktId)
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
                if (pktId in cancelledSends) break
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
            // The key can have ended meanwhile. The queue sends it under the next one.
            if (isGroupChat && !isUnderLiveKey(wirePacket)) break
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
    forceReencryptDm: Boolean,
    /** A large file that was read and prepared off the main thread. */
    prepared: OutgoingFile? = null
) {
    if (packet.isIncoming) return
    if (!forceReencryptDm && packet.isDelivered) return
    val state = _uiState.value
    val existingDtn = dtnController.activeBundles().find { it.packetId == packet.id }
    // A file needs its chunks as well, so it is not enough to send a kept packet again.
    if (existingDtn != null && !forceReencryptDm && existingDtn.type != "E2EE_DM" && existingDtn.type != "GROUP_CHAT" &&
        packet.attachmentName.isBlank()) {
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
            // The chat the message is in says who it is for. Its saved destination can be a short ID two contacts share.
            persistentChatManager.getAllThreadIds().firstOrNull { tid ->
                tid.startsWith("dm_") && persistentChatManager.hasPacket(tid) { it.id == packet.id }
            } ?: ("dm_" + prefs.peerIds.uiIdOf(fullIdOf(packet.destId)))
        }
        else -> state.selectedThreadId ?: "channel_primary"
    }
    // An unsent message stays unsent, also for a caller that still holds it as it was.
    if (packet.isUnsent || persistentChatManager.getPacket(threadId, packet.id)?.isUnsent == true) return
    val isGroupChat = threadId.startsWith("group_")
    val isDm = threadId.startsWith("dm_")
    if (isDm && normalizeId(threadId.removePrefix("dm_")) == normalizeId(state.localNodeId)) {
        deleteOwnChat(threadId)
        return
    }
    if (isDm) {
        prefs.removeDeletedDmPeerId(threadId.removePrefix("dm_"))
    }
    val targetDest = if (isDm) threadId.removePrefix("dm_") else packet.destId.ifBlank { "ALL" }
    if (isDm && isSendingPaused(targetDest)) return
    val groupObj = if (isGroupChat) {
        state.meshGroups.find { it.groupId == targetDest } ?: prefs.loadMeshGroups().find { it.groupId == targetDest }
    } else null

    // A file is offered again, with a new key, and its chunks follow. A restored entry has lost its file.
    // If it was sent before, it goes in a message with a new ID, because a phone that has the first one drops a second
    // one with the same ID. The offer names the first, so that there is still one entry.
    val wasSent = !packet.waitsForKey()
    val isFile = (isDm || isGroupChat) && packet.content.startsWith("[[PM_FILE]]:")
    if (isFile && !checkFileCanArrive(threadId, packet.attachmentSizeBytes)) return
    val prepare = {
        chunkedFileTransferManager.readEncryptedAttachment(packet.attachmentPath)?.let {
            outgoingFile(
                threadId, packet.attachmentName, packet.attachmentMime, it,
                ref = if (wasSent) FileCrypto.refOf(packet.id) else ""
            )
        }
    }
    val notSent = {
        persistentChatManager.markPacketNotSent(packet.id)
        refreshConversationsList()
    }
    if (isFile && prepared == null && packet.attachmentSizeBytes > ChunkedFileTransferManager.INLINE_BYTES) {
        viewModelScope.launch(Dispatchers.IO) {
            val ready = prepare()
            withContext(Dispatchers.Main) {
                if (ready == null) notSent() else retrySendChatPacketImpl(packet, forceReencryptDm, ready)
            }
        }
        return
    }
    val file = if (!isFile) null else prepared ?: prepare() ?: return notSent()
    val text = file?.text ?: packet.content
    val wireId = if (file != null && wasSent) "${packet.id}$RETRY_MARK${"%04x".format(Random.nextInt(0x10000))}" else packet.id

    val wirePayload: String? = when {
        isGroupChat -> {
            val groupKeyB64 = ensureGroupKey(targetDest)
            if (!groupKeyB64.isNullOrBlank()) {
                TacticalE2eeManager.encryptWithGroupKey(text, groupKeyB64)
            } else null
        }
        isDm -> {
            val peerPubKey = contactKeyOf(targetDest).orEmpty()
            when (val dmRes = securityController.encryptDmResult(fullIdOf(targetDest), peerPubKey, text)) {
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
        threadId == "channel_encrypted" -> sealForEncryptedChannel(packet.content).wirePayload
        else -> packet.content
    }

    if (!wirePayload.isNullOrBlank()) {
        val (realOutboundTransport, realOutboundRssi) = resolveActiveOutboundTransportAndRssi(
            rowOf(targetDest)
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
        val recipientClaim = if (isDm) prefs.findUsernameClaimByNodeId(fullIdOf(targetDest)) else null
        val wirePkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = wireId,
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
            memberIdsCsv = groupObj?.let { memberListOf(it) }.orEmpty(),
            senderPubKey = if (isDm || isGroupChat) prefs.ecPublicKey else "",
            srcUsername = state.claimedUsername,
            dstUsername = recipientClaim?.username ?: ""
        )
        pendingChatAcks[wireId] = false
        // Who has confirmed the message goes with it.
        val waiting = dtnCourierEngine.queued(packet.id)?.second
        // A group copy is replaced where it is, so that no receipt gets lost in between.
        if (!isGroupChat || wireId != packet.id) dtnController.onCustodyAckReceived(packet.id)
        enqueueDtnPacket(wirePkt, waiting = waiting)
        sendOmniPacket(wirePkt)
        file?.let { sendFileChunks(threadId, targetDest, it, packet.id) }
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
            if (pendingChatAcks[wireId] != true && (!isGroupChat || isUnderLiveKey(wirePkt))) {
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
    val lastPrimary = persistentChatManager.getLastPacket("channel_primary")
    val lastEnc = persistentChatManager.getLastPacket("channel_encrypted")

    val convos = mutableListOf<ChatConversation>()

    // 1. Public Mesh Broadcast (ALL) & TacNet Encrypted Broadcast
    convos.add(
        ChatConversation(
            threadId = "channel_primary",
            title = "Public Mesh Broadcast (ALL)",
            isChannel = true,
            isEncrypted = false,
            lastMessageText = formatConversationPreview(lastPrimary?.content) ?: com.kostadinosk.pulsemesh.model.EVERYONE_EMPTY_PREVIEW,
            lastTimestamp = lastPrimary?.timestamp ?: (System.currentTimeMillis() - 100000),
            unreadCount = unreadCountsByThread["channel_primary"] ?: 0,
            lastPacket = lastPrimary,
            isEmpty = lastPrimary == null,
            isPinned = true
        )
    )
    convos.add(
        ChatConversation(
            threadId = "channel_encrypted",
            title = "#TacNet-Encrypted",
            isChannel = true,
            isEncrypted = true,
            lastMessageText = formatConversationPreview(lastEnc?.content) ?: say("Encrypted channel.", "Κρυπτογραφημένο κανάλι."),
            lastTimestamp = lastEnc?.timestamp ?: (System.currentTimeMillis() - 80000),
            unreadCount = unreadCountsByThread["channel_encrypted"] ?: 0,
            lastPacket = lastEnc,
            isEmpty = lastEnc == null,
            isPinned = true
        )
    )

    // 2. Custom Multi-Mesh Group Chats (MeshGroup)
    val myNorm = normalizeId(state.localNodeId)
    val persistedGroups = prefs.loadMeshGroups()
    val activeGroups = (state.meshGroups + persistedGroups).distinctBy { it.groupId }
        // Also one this phone was removed from: the chat stays until the user deletes it.
        .filter { grp -> grp.memberIds.any { normalizeId(it) == myNorm } || grp.state?.isOut(selfHex()) == true }

    for (grp in activeGroups) {
        val gThreadId = "group_${grp.groupId}"
        val lastGMsg = persistentChatManager.getLastPacket(gThreadId)
        convos.add(
            ChatConversation(
                threadId = gThreadId,
                title = "${grp.groupName} (${grp.memberIds.size} nodes)",
                isChannel = false,
                isGroup = true,
                isEncrypted = true,
                groupId = grp.groupId,
                memberIds = grp.memberIds,
                lastMessageText = formatConversationPreview(lastGMsg?.content) ?: say("Encrypted group ready.", "Η κρυπτογραφημένη ομάδα είναι έτοιμη."),
                lastTimestamp = lastGMsg?.timestamp ?: grp.createdAt,
                unreadCount = unreadCountsByThread[gThreadId] ?: 0,
                lastPacket = lastGMsg,
                isEmpty = lastGMsg == null,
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
            if (isSelfDm) deleteOwnChat(tid)
            !isSelfDm
        }
    val knownClaims = prefs.getAllKnownUsernameClaims().filter { claim ->
        normalizeId(claim.nodeId) != selfNormId
    }
    val allPeerIdsRaw = (
        peerNodes.map { it.id } +
            savedDmThreads.map { it.removePrefix("dm_") } +
            knownClaims.map { it.nodeId }
        )
        .filter { it.isNotBlank() && normalizeId(it) != selfNormId }
        .distinct()

    // One person, one chat (see joinChats).
    val (allPeerIds, mergedAwayThreads) = joinChats(allPeerIdsRaw)

    val deletedDmPeerIds = prefs.getDeletedDmPeerIds()
    val peerNodesByNormId = peerNodes.associateBy { normalizeId(it.id) }
    for (peerId in allPeerIds) {
        val threadId = "dm_$peerId"
        val normPeerId = normalizeId(peerId)
        val lastMsg = persistentChatManager.getLastPacket(threadId)
        if (normPeerId in deletedDmPeerIds) {
            if (lastMsg == null) continue
            prefs.removeDeletedDmPeerId(peerId)
        }
        val fullPeerId = fullIdOf(peerId)
        val peer = peerNodesByNormId[normPeerId]?.takeIf { isSameContact(it.id, fullPeerId) }
        val claim = prefs.findUsernameClaimByNodeId(fullPeerId)
        // The name of someone who is not connected comes from what they last said, never from our own outgoing
        // messages (those are stored under "<my name> (Self)").
        val lastFromPeer = persistentChatManager.getLastPeerCallsign(threadId)
        val candidateCallsign = peer?.callsign
            ?: claim?.let { "@${it.username}" }
            ?: lastFromPeer
            ?: lastMsg?.takeIf { it.isIncoming }?.sourceCallsign
            ?: peerId.takeIf { lastMsg != null }
            ?: continue
        if (isBlockedFakeCallsign(candidateCallsign)) continue

        val storedPeerKey = contactKeyOf(fullPeerId).orEmpty()
        val safetyFp = if (storedPeerKey.isNotBlank()) {
            TacticalE2eeManager.computePairwiseSafetyFingerprint(prefs.ecPublicKey, storedPeerKey)
        } else {
            peer?.safetyFingerprint.orEmpty()
        }
        val keyNotice = prefs.keyNotice(fullPeerId)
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
                lastPacket = lastMsg,
                isEmpty = lastMsg == null,
                isPinned = false,
                isOnline = peer != null || (claim != null && state.isInternetEnabled),
                safetyFingerprint = safetyFp,
                isKeyChangedWarning = keyNotice != KeyNotice.NONE,
                keyNotice = keyNotice
            )
        )
    }

    val waitingChanges = messagesWithPendingChange()
    _uiState.update { current ->
        val activeThreadId = current.selectedThreadId?.let { mergedAwayThreads[it] ?: it }
        val (activePackets, hasOlder) = threadWindow(activeThreadId ?: "channel_primary")
        current.copy(
            meshGroups = activeGroups,
            conversations = convos,
            selectedThreadId = activeThreadId ?: current.selectedThreadId,
            activeThreadPackets = activePackets,
            packets = activePackets,
            hasOlderMessages = hasOlder,
            pendingChangeIds = waitingChanges
        )
    }
}

internal fun MeshViewModel.createMeshGroupImpl(
    groupName: String,
    memberNodeIds: List<String>
) : MeshGroup {
    val state = _uiState.value
    val cleanName = groupName.trim().ifBlank { "Tactical Squad" }
    val groupId = generateSequence { "GRP-${Random.nextInt(1000, 9999)}" }
        .first { id -> prefs.loadMeshGroups().none { it.groupId == id } && prefs.leftGroup(id) == null }
    // The key of the group goes to these members, so two contacts whose IDs end the same must stay apart here.
    val normalizedMembers = (memberNodeIds.map { prefs.peerIds.uiIdOf(fullIdOf(it)) } + "0x${normalizeId(state.localNodeId)}")
        .filter { it.length >= 3 && it != "0x" }
        .distinct()

    val groupKeyB64 = TacticalE2eeManager.generateMarkedGroupKeyBase64()
    prefs.saveGroupAesKey(groupId, groupKeyB64)

    val newGroup = MeshGroup(
        groupId = groupId,
        groupName = cleanName,
        memberIds = normalizedMembers,
        createdAt = System.currentTimeMillis(),
        groupKeyBase64 = groupKeyB64,
        state = GroupState.of(
            normalizedMembers.map { if (normalizeId(it) == normalizeId(state.localNodeId)) selfHex() else groupIdOf(it) }
                .filter { it.length == 16 || it.matches(Regex("[0-9A-F]{4}")) },
            groupKeyB64, cleanName, nameNumber = 1, keyNumber = 1, maker = selfHex()
        )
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

    publishNewGroup(newGroup, systemMsg)
    triggerHaptic(50)
    return newGroup
}

/** [packet] as this phone puts it on the air: position policy applied, and signed when it is our own critical packet. */
internal fun MeshViewModel.buildOutgoingPacket(
    packet: com.kostadinosk.pulsemesh.service.WireMeshPacket
): com.kostadinosk.pulsemesh.service.WireMeshPacket {
    val state = _uiState.value
    // A packet we relay keeps its sender's readings: ours would describe the wrong place.
    // Only the full ID counts, and never a packet from the hotspot page: a browser chooses its own ID, and one that
    // ends like ours must not get our signature.
    val isOwn = packet.sourceTransport != "WEB PORTAL" &&
        PeerKeyPolicy.idHex(packet.srcNodeId) == PeerKeyPolicy.idHex(state.localNodeId)
    // A relayed SOS, or one for a browser, keeps the position its signed text states, whatever this phone shares of
    // its own. 2.4.9 phones draw the pin from these fields.
    val sosPosition = if (packet.type == "SOS" &&
        (!isOwn || com.kostadinosk.pulsemesh.service.SosLocation.isViaAnother(packet.payload))
    ) {
        com.kostadinosk.pulsemesh.service.SosLocation.parse(packet.payload)
    } else null
    // An SOS that is signed already is one for a browser or one sent again: our readings of now do not belong to it.
    val addsReadings = isOwn && !(packet.type == "SOS" && packet.headerSig.isNotBlank())
    val gpsAcc = packet.accuracy ?: if (addsReadings) gpsService.gpsState.value.accuracy else null
    // What this phone shares is about where it is. A packet it passes on keeps what its sender chose.
    val isPassedOn = !isOwn && (packet.hops > 0 || packet.sourceTransport == "WEB PORTAL")
    val mode = if (isPassedOn) LocationShareMode.EXACT else state.locationShareMode
    val (outLat, outLng) = if (sosPosition != null) {
        sosPosition
    } else if (mode == LocationShareMode.OFF) {
        Pair(0.0, 0.0)
    } else if (packet.lat != null && packet.lng != null) {
        if (isPassedOn) Pair(packet.lat, packet.lng)
        else com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.applyLocationShareMode(packet.lat, packet.lng, mode)
    } else {
        Pair(null, null)
    }
    val isLocalGateway = state.isInternetEnabled && state.internetGatewayBridgeEnabled && hasValidatedOsInternet()
    val effectiveIsGateway = packet.isGateway || (normalizeId(packet.srcNodeId) == normalizeId(state.localNodeId) && isLocalGateway)

    // A check-in written on a private key can be sent again after a change to the public one.
    val payload = if (isOwn && packet.type == "CHAT" &&
        com.kostadinosk.pulsemesh.service.RelayLocationPolicy.isPublicRoom(state.meshPassphrase)
    ) com.kostadinosk.pulsemesh.service.RelayLocationPolicy.withoutCheckInPosition(packet.payload) else packet.payload

    val baseFiltered = packet.copy(
        payload = payload,
        lat = outLat,
        lng = outLng,
        accuracy = if (mode == LocationShareMode.OFF) null else gpsAcc,
        altitude = if (mode == LocationShareMode.OFF) null else packet.altitude ?: state.barometricAltitudeMeters.takeIf { addsReadings },
        isGateway = effectiveIsGateway,
        senderPubKey = if (
            packet.senderPubKey.isBlank() &&
            isOwn &&
            com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.isCriticalSignedType(packet.type)
        ) {
            prefs.ecPublicKey
        } else {
            packet.senderPubKey
        }
    )
    val filteredPacket = if (
        baseFiltered.headerSig.isBlank() &&
        isOwn &&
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
    return filteredPacket
}

internal fun MeshViewModel.sendMeshPacketImpl(
    packet: com.kostadinosk.pulsemesh.service.WireMeshPacket
) {
    if (packet.type == "VOICE" || packet.type == "VOICE_STREAM" || packet.type == "CALL_AUDIO" || packet.type == "VOICE_PTT") {
        sendVoiceAudioPacket(packet)
        return
    }
    val state = _uiState.value
    val filteredPacket = buildOutgoingPacket(packet)
    packetTapForTest?.invoke(filteredPacket)
    offerToServers(filteredPacket)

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

    // An SOS goes over every radio, also one that another phone made longer than a link's limit.
    if (plan.fanOutAll || PeerKeyPolicy.isSosFamily(filteredPacket.type)) {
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
        // The router names no link for a file chunk or a long packet without Wi-Fi. They go over Bluetooth, which
        // sends long packets in parts.
        val primaryTier = plan.orderedTiers.firstOrNull()
            ?: com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.BLE_GATT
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
    // Sealed sound of a call between two others goes on as it is.
    if (com.kostadinosk.pulsemesh.crypto.CallCrypto.isSealedFrame(packet)) {
        sendSealedPacket(packet)
        return
    }
    val state = _uiState.value
    val isForAll = isToEveryone(packet.dstNodeId)
    // This phone never sends open sound to one person. Two phones with 2.4.9 may still talk through it.
    if (!isForAll && normalizeId(packet.srcNodeId) == normalizeId(state.localNodeId)) return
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
    if (isForAll && !skipWebPortalNotify && pulseMeshWebServer.isRunning() && packet.payload.isNotBlank()) {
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

    // 2. The channel's relay room, only when internet is on. Not the inbox: it stores, and is not for live sound.
    if (state.isInternetEnabled) {
        meshNetworkService.broadcastAudioPacket(packet)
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
    if (!com.kostadinosk.pulsemesh.mesh.ChatRelayEligibility.isEligible(packet, selfNodeId)) return null
    val normSrc = normalizeId(packet.srcNodeId)

    if (packet.type == "KEY_RESYNC") {
        forgetSeenPacketId(packet.payload.trim())
    }

    synchronized(relayedPacketIds) {
        if (packet.packetId.isNotBlank() && !relayedPacketIds.add(packetCopyKey(packet))) {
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
/** A file of a private or group chat on its way out: what its offer says and what its chunks are made of. */
internal class OutgoingFile(val offer: FileOffer, val bytes: ByteArray, val blobPath: String, val text: String) {
    val entryContent get() = "[[PM_FILE]]:${offer.name} (${offer.size}B)"
}

private fun MeshViewModel.fileChunkSize(threadId: String) =
    if (fileRoute(threadId)?.isFast == true) ChunkedFileTransferManager.CHUNK_SIZE_BYTES else 2048

/** A new key and transfer ID for [bytes], and the message that offers them. */
internal fun MeshViewModel.outgoingFile(
    threadId: String, fileName: String, mimeType: String, bytes: ByteArray, ref: String = ""
): OutgoingFile {
    // A large file needs larger chunks to stay within their limit.
    val chunkSize = maxOf(fileChunkSize(threadId), (bytes.size + FileCrypto.MAX_CHUNKS - 1) / FileCrypto.MAX_CHUNKS)
        .coerceAtMost(FileCrypto.MAX_CHUNK_BYTES)
    val offer = FileOffer(
        name = fileName,
        mime = mimeType,
        size = bytes.size.toLong(),
        chunkSize = chunkSize,
        key = FileCrypto.newKey(),
        ref = ref
    )
    // A phone with 2.4.9 shows this sentence, and nothing else of the offer.
    val sentence = AppStrings.tr(
        _uiState.value.appLanguage,
        "I sent you a file. You need PulseMesh 2.5.0 or newer to open it.",
        "Σου έστειλα αρχείο. Ανοίγει με PulseMesh 2.5.0 ή νεότερο."
    )
    val blobPath = chunkedFileTransferManager.storeAttachment(bytes)
    return OutgoingFile(offer, bytes, blobPath, FileCrypto.offerText(sentence, offer))
}

/** Puts the encrypted chunks of [file] on air, after its offer. */
internal fun MeshViewModel.sendFileChunks(threadId: String, dest: String, file: OutgoingFile, entryId: String) {
    val offer = file.offer
    transmitFilePackets(
        chunkedFileTransferManager.startOutboundTransfer(
            transferId = offer.transferId,
            threadId = threadId,
            targetNodeId = dest,
            fileName = offer.name,
            mimeType = offer.mime,
            rawBytes = file.bytes,
            chunkSize = offer.chunkSize,
            key = offer.key,
            entryId = entryId
        ),
        threadId,
        entryId
    )
}

private fun MeshViewModel.transmitFilePackets(
    packets: List<com.kostadinosk.pulsemesh.service.WireMeshPacket>,
    threadId: String,
    entryId: String
) {
    val st = _uiState.value
    // Nobody heard: a file that was checked a moment ago goes over both.
    val route = fileRoute(threadId) ?: FileRoute(wifi = true, bluetooth = true)
    val pause = if (route.isFast) ChunkedFileTransferManager.WIFI_PAUSE_MS else ChunkedFileTransferManager.BLUETOOTH_PAUSE_MS
    val older = fileLink.jobs.remove(entryId)
    older?.cancel()
    fileLink.jobs[entryId] = viewModelScope.launch(Dispatchers.IO) {
        fileLink.sending.withLock {
            for (pkt in packets) {
                fileLink.pause(pause)
                // The entry was unsent meanwhile.
                if (entryId in cancelledSends) break
                // Bluetooth is slower than the pace at times. Chunks wait for it instead of being dropped.
                var waited = 0L
                while (offGridBleEngine.pendingFileFrames() > 4 && waited < 30_000L) {
                    delay(50L)
                    waited += 50L
                }
                val own = pkt.copy(srcNodeId = st.localNodeId, srcCallsign = st.operatorCallsign)
                // The offer of a public file goes as every message does.
                if (own.type == ChunkedFileTransferManager.TYPE_FILE_CHUNK) sendFileChunk(own, route) else sendMeshPacket(own)
            }
            pulseMeshWebServer.notifyStateChanged()
        }
    }
}

internal fun MeshViewModel.sendFileAttachmentImpl(threadId: String, fileName: String, mimeType: String, rawBytes: ByteArray) {
    if (rawBytes.isEmpty()) return
    // A file would go out as it is: only the texts of this channel are encrypted.
    if (threadId == "channel_encrypted") {
        refuseFile(
            "File not sent: #TacNet-Encrypted carries text only. Send it in a private or group chat.",
            "Το αρχείο δεν στάλθηκε: το #TacNet-Encrypted μεταφέρει μόνο κείμενο. Στείλε το σε ιδιωτική ή ομαδική συνομιλία."
        )
        return
    }
    // A picked file is read only so far as to show that it is too large: it is not made smaller from a part of it.
    if (rawBytes.size > ChunkedFileTransferManager.MAX_WIFI_BYTES) return refuseLargeFile()
    val isPhoto = mimeType.startsWith("image/", ignoreCase = true)
    // A photo is made smaller first.
    if (!isPhoto && !checkFileCanArrive(threadId, rawBytes.size.toLong())) return
    val isFast = fileRoute(threadId)?.isFast == true
    // Nothing of a file of a private or group chat goes out in the clear: its offer is a message of the chat.
    val isPrivate = threadId.startsWith("dm_") || threadId.startsWith("group_")

    /** A photo can be refused only after it was made smaller and stored. What was stored goes then. */
    fun arrives(size: Int, blobPath: String): Boolean {
        if (!isPhoto || checkFileCanArrive(threadId, size.toLong())) return true
        if (!persistentChatManager.isAttachmentInUse(blobPath)) chunkedFileTransferManager.deleteAttachment(blobPath)
        return false
    }

    // Makes the file ready, and returns what sends it.
    fun prepare(): (() -> Unit)? {
        val bytes = if (isPhoto) {
            chunkedFileTransferManager.prepareAdaptivePhotoBytes(rawBytes, isHighSpeedLink = isFast)
        } else {
            rawBytes
        }
        return if (isPrivate) {
            val file = outgoingFile(threadId, fileName, mimeType, bytes)
            val send = {
                if (arrives(bytes.size, file.blobPath)) sendMessageInThreadImpl(threadId, file.text, file)
            }
            send
        } else {
            val blobPath = chunkedFileTransferManager.storeAttachment(bytes)
            val send = {
                if (arrives(bytes.size, blobPath)) sendPublicFile(threadId, fileName, mimeType, bytes, blobPath)
            }
            send
        }
    }

    if (rawBytes.size <= ChunkedFileTransferManager.INLINE_BYTES) {
        prepare()?.invoke()
    } else {
        // Hashing and encrypting a large file takes too long for the calling thread.
        viewModelScope.launch(Dispatchers.IO) {
            val send = prepare()
            withContext(Dispatchers.Main) { send?.invoke() }
        }
    }
}

/** A file in a public channel: anyone nearby can read it. */
private fun MeshViewModel.sendPublicFile(threadId: String, fileName: String, mimeType: String, bytes: ByteArray, blobPath: String) {
    val tid = "ft_${System.currentTimeMillis()}_${(1000..9999).random()}"
    val st = _uiState.value
    val wirePackets = chunkedFileTransferManager.startOutboundTransfer(
        transferId = tid,
        threadId = threadId,
        targetNodeId = "ALL",
        fileName = fileName,
        mimeType = mimeType,
        rawBytes = bytes,
        chunkSize = fileChunkSize(threadId),
        storedBlobPath = blobPath
    )
    val msgPkt = MeshPacket(
        id = tid,
        sourceId = st.localNodeId,
        destId = "ALL",
        sourceCallsign = st.operatorCallsign,
        type = PacketType.TEXT,
        content = "[[PM_FILE]]:$fileName (${bytes.size}B)",
        hops = 0,
        transport = if (fileRoute(threadId)?.wifi == true) "Wi-Fi Direct / Hybrid" else "BLE Mesh",
        rawHexBadge = "[$tid | FILE ${bytes.size}B]",
        isIncoming = false,
        attachmentPath = blobPath,
        attachmentMime = mimeType,
        attachmentName = fileName,
        attachmentSizeBytes = bytes.size.toLong()
    )
    persistentChatManager.savePacket(threadId, msgPkt)
    if (_uiState.value.selectedThreadId == threadId) {
        _uiState.update { it.copy(activeThreadPackets = persistentChatManager.getPacketsForThread(threadId)) }
    }
    refreshConversationsList()
    transmitFilePackets(wirePackets, threadId, tid)
}

internal fun MeshViewModel.sendQuickStatusImpl(status: QuickStatusCode, speakAloud: Boolean = _uiState.value.quickStatusVoiceEnabled) {
    val st = _uiState.value
    val now = System.currentTimeMillis()
    val isGreek = st.appLanguage == "el"
    val displayLabel = if (isGreek) status.labelEl else status.labelEn
    val spokenLabel = if (isGreek) status.spokenEl else status.spokenEn
    val pktId = "qs_${now and 0xFFFFF}"
    val payloadJson = org.json.JSONObject().apply {
        put("code", status.code)
        put("voice", speakAloud)
    }.toString()

    val localPkt = MeshPacket(
        id = pktId,
        sourceId = st.localNodeId,
        destId = "ALL",
        sourceCallsign = "${st.operatorCallsign} (Self)",
        type = PacketType.TEXT,
        content = "[STATUS] $displayLabel",
        hops = 0,
        transport = resolveActiveOutboundTransportAndRssi(null).first,
        rawHexBadge = "[$pktId | QUICK_STATUS]",
        isIncoming = false,
        timestamp = now
    )
    persistentChatManager.savePacket("channel_primary", localPkt)
    _uiState.update { cur ->
        val updatedNodes = cur.nodes.map { n ->
            if (n.isSelf) n.copy(quickStatus = displayLabel, quickStatusAtMs = now) else n
        }
        cur.copy(lastQuickStatusCode = status.code, nodes = updatedNodes)
    }
    refreshConversationsList()

    sendOmniPacket(
        com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = pktId,
            srcNodeId = st.localNodeId,
            srcCallsign = st.operatorCallsign,
            dstNodeId = "ALL",
            type = "QUICK_STATUS",
            payload = payloadJson,
            ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
            hops = 0,
            lat = st.userLatitude,
            lng = st.userLongitude,
            battery = st.realBatteryPercent,
            timestamp = now
        )
    )
    if (speakAloud) {
        speakStatusAnnouncement("${st.operatorCallsign}: $spokenLabel")
    }
    triggerHaptic(40)
}

internal fun MeshViewModel.sendPhotoInChatImpl(bitmap: android.graphics.Bitmap, caption: String = "") {
    viewModelScope.launch(Dispatchers.Default) {
        try {
            val maxDim = 200
            val w = bitmap.width.coerceAtLeast(1)
            val h = bitmap.height.coerceAtLeast(1)
            val scale = minOf(maxDim.toFloat() / w, maxDim.toFloat() / h, 1f)
            val targetW = (w * scale).toInt().coerceAtLeast(1)
            val targetH = (h * scale).toInt().coerceAtLeast(1)
            val scaled = if (targetW != w || targetH != h) {
                val out = android.graphics.Bitmap.createBitmap(targetW, targetH, android.graphics.Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(out)
                val p = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
                c.drawBitmap(
                    bitmap,
                    null,
                    android.graphics.Rect(0, 0, targetW, targetH),
                    p
                )
                out
            } else {
                bitmap
            }
            val baos = java.io.ByteArrayOutputStream()
            scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 50, baos)
            val b64 = android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP)
            val cleanCaption = caption.trim().replace("\n", " ").take(80)
            val payload = if (cleanCaption.isNotBlank()) {
                "[[PM_IMAGE]]:$b64||$cleanCaption"
            } else {
                "[[PM_IMAGE]]:$b64"
            }
            viewModelScope.launch(Dispatchers.Main) {
                val currentThread = _uiState.value.selectedThreadId ?: "channel_primary"
                sendMessageInThread(currentThread, payload)
            }
        } catch (_: Throwable) {
        }
    }
}

internal fun MeshViewModel.sendTacticalSnapInChatImpl() {
    val state = _uiState.value
    val bmp = android.graphics.Bitmap.createBitmap(220, 140, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    canvas.drawColor(0xFF0B1118.toInt())

    val borderPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 3f
        color = 0xFF00E676.toInt()
    }
    canvas.drawRect(3f, 3f, 217f, 137f, borderPaint)

    val titlePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00E676.toInt()
        textSize = 14f
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
    }
    val bodyPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 11.5f
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.NORMAL)
    }
    val subPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00E5FF.toInt()
        textSize = 11f
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
    }

    val selfBattery = state.nodes.find { it.isSelf }?.batteryPercent ?: 100
    val timeFmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
    canvas.drawText("TACTICAL RECON SNAP", 12f, 24f, titlePaint)
    canvas.drawText("OPR: ${state.operatorCallsign} (${state.localNodeId})", 12f, 48f, bodyPaint)
    canvas.drawText(
        String.format(java.util.Locale.US, "LOC: %.4f, %.4f", state.userLatitude, state.userLongitude),
        12f,
        70f,
        subPaint
    )
    canvas.drawText("BAT: $selfBattery% | PEERS: ${state.activePeerCount}", 12f, 92f, bodyPaint)
    canvas.drawText("UTC: $timeFmt • MESH VERIFIED", 12f, 118f, titlePaint)

    sendPhotoInChat(bmp, "Tactical Telemetry Snapshot ($timeFmt)")
}

