// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.FileCrypto
import com.kostadinosk.pulsemesh.service.FileOffer
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update

/**
 * The chat in which [c]'s sender is typing, or null. The packet is not authenticated, so it never chooses a direct
 * chat: that is the one with its source.
 */
private fun MeshViewModel.typingThread(c: IncomingPacketContext): String? = with(c) {
    val named = packet.payload.trim()
    when {
        named.startsWith("group_") -> named.takeIf {
            val group = _uiState.value.meshGroups.firstOrNull { g -> g.groupId == named.removePrefix("group_") }
            group != null && group.memberIds.any { isSameContact(it, identityId) }
        }
        normalizeId(packet.dstNodeId) == normSelf -> "dm_$canonicalSrcId"
        else -> named.takeIf { it == "channel_primary" || it == "channel_encrypted" }
    }
}

/** Handles `ChatController.TYPE_TYPING_START`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleTypingStart(c: IncomingPacketContext): Boolean {
    typingThread(c)?.let { chatController.updateTypingIndicator(it, c.effectiveCallsign, isTyping = true) }
    return true
}

/** Handles `ChatController.TYPE_TYPING_STOP`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleTypingStop(c: IncomingPacketContext): Boolean {
    typingThread(c)?.let { chatController.updateTypingIndicator(it, c.effectiveCallsign, isTyping = false) }
    return true
}

/** Handles `"CHAT_ACK"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleChatAck(c: IncomingPacketContext): Boolean {
    with(c) {
        val ackedId = packet.payload.trim()
        // Only who the message was sent to can confirm it.
        val isProven = if (ackedId.isBlank()) null else receiptProofOf(c, ackedId)
        if (isProven != null) markAsDelivered(c, ackedId, isProven)
    }
    return true
}

/**
 * Any receipt that counts ends the quick retries. Only a proven one removes the queued copy, which is what still
 * reaches the recipient if the receipt was not theirs.
 */
private fun MeshViewModel.markAsDelivered(c: IncomingPacketContext, ackedId: String, isProven: Boolean) {
    with(c) {
            pendingChatAcks[ackedId] = true
            pendingAckFailoverJobs.remove(ackedId)?.cancel()
            val ackTier = packetPrimaryTierMap.remove(ackedId) ?: mapTransportToTier(packet.sourceTransport)
            linkCostRouter.recordAckSuccess(packet.srcNodeId, ackTier)
            refreshRouterTelemetry()
            val remainingDtn = dtnController.onReceipt(ackedId, isProven)
            val updated = persistentChatManager.markPacketDelivered(ackedId, effectiveCallsign)
            // Immediately update in-memory UI packets so the checkmark flips to RECEIVED without delay
            _uiState.update { cur ->
                val updatedPkts = cur.packets.map { mp ->
                    if (mp.id == ackedId && !mp.awaitsFileAck && (!mp.isDelivered || (effectiveCallsign.isNotBlank() && mp.ackedByCallsign.isBlank()))) {
                        mp.copy(
                            isDelivered = true,
                            deliveryStatus = if (mp.deliveryStatus == "READ") "READ" else "RECEIVED",
                            ackedByCallsign = effectiveCallsign.ifBlank { mp.ackedByCallsign }
                        )
                    } else mp
                }
                val updatedThreadPkts = cur.activeThreadPackets.map { mp ->
                    if (mp.id == ackedId && !mp.awaitsFileAck && (!mp.isDelivered || (effectiveCallsign.isNotBlank() && mp.ackedByCallsign.isBlank()))) {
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

/** Handles `"CHAT_READ"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleChatRead(c: IncomingPacketContext): Boolean {
    with(c) {
        val readId = packet.payload.trim()
        val isProven = if (readId.isBlank()) null else receiptProofOf(c, readId)
        if (isProven != null) {
            // Without proof it is no more than a delivery receipt. Only a direct message has one reader.
            val isDirect = persistentChatManager.threadsWithOwnMessage(readId).any { it.startsWith("dm_") }
            if (!isProven || !isDirect) {
                markAsDelivered(c, readId, isProven)
                return true
            }
            pendingChatAcks[readId] = true
            pendingAckFailoverJobs.remove(readId)?.cancel()
            val remainingDtn = dtnController.onCustodyAckReceived(readId)
            val updated = persistentChatManager.markPacketRead(readId)
            _uiState.update { cur ->
                val updatedPkts = cur.packets.map { mp ->
                    if (mp.id == readId && !mp.awaitsFileAck) {
                        mp.copy(
                            isDelivered = true,
                            deliveryStatus = "READ",
                            ackedByCallsign = effectiveCallsign.ifBlank { mp.ackedByCallsign }
                        )
                    } else mp
                }
                val updatedThreadPkts = cur.activeThreadPackets.map { mp ->
                    if (mp.id == readId && !mp.awaitsFileAck) {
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

        val groupThreadId = "group_$grpId"
        // An old message that arrives again changes nothing, not even the group. Its sender hears that it is here.
        if (isStoredPacket(c, groupThreadId)) {
            sendChatAck(c, grpId)
            return true
        }

        // A change is never a message of the group, and changes nothing about the group.
        val knownKey = prefs.getGroupAesKey(grpId) ?: existingGroup?.groupKeyBase64.orEmpty()
        val asChange = TacticalE2eeManager.decryptWithGroupKey(packet.payload, knownKey).orEmpty()
        if (isMessageChange(asChange)) {
            applyGroupChange(c, grpId, asChange)
            return true
        }

        val senderPubForWrap = contactKeyOf(identityId).orEmpty()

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
            memberIds = effectiveMembers.map { if (normalizeId(it) == normSelf) "0x$normSelf" else prefs.peerIds.uiIdOf(it) }.distinct(),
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

        sendChatAck(c, grpId)

        val decryptedText = TacticalE2eeManager.decryptWithGroupKey(packet.payload, activeGroupKey)
        if (isStoredMessage(c, groupThreadId, decryptedText)) return true
        val groupMsgPkt = MeshPacket(
            id = idForNewMessage(groupThreadId, packet.packetId),
            sourceId = peerNode?.id ?: canonicalSrcId,
            destId = grpId,
            sourceCallsign = effectiveCallsign,
            type = PacketType.TEXT,
            content = decryptedText,
            hops = receivedHops,
            rssiDbm = resolvedRssiDbm,
            transport = resolvedTransport,
            rawHexBadge = "[${packet.packetId} | $canonicalSrcId->$grpId | Hop $receivedHops${writerNote(identityId)}${packetNote(packet.payload)}]",
            isIncoming = true,
            timestamp = packet.timestamp
        )
        // The group's key opened the text, so a member wrote the offer in it.
        val offer = if (packet.type == "GROUP_CHAT") FileCrypto.readOffer(decryptedText) else null
        val stored = if (offer != null) {
            if (!takeFileOffer(c, offer, groupThreadId, groupMsgPkt)) return true
            null
        } else {
            persistentChatManager.savePacket(groupThreadId, groupMsgPkt)
            applyHeldChanges(c, groupThreadId, groupMsgPkt.id)
        }
        // Unsent before it arrived: nothing to show, count or announce.
        if (stored?.isUnsent == true) {
            refreshConversationsList()
            return true
        }
        if (!state.isAppInForeground || state.selectedTabIndex != 1 || state.selectedThreadId != groupThreadId) {
            unreadCountsByThread.compute(groupThreadId) { _, prev -> (prev ?: 0) + 1 }
            val grpName = state.meshGroups.find { it.groupId == grpId }?.groupName ?: "Group $grpId"
            notificationManager.showChatNotification(
                threadId = groupThreadId,
                senderCallsign = "$effectiveCallsign @ $grpName",
                senderNodeId = canonicalSrcId,
                messagePreview = offer?.let { fileNotificationText(state.appLanguage, it) }
                    ?: stored?.content ?: decryptedText,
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
                else -> "dm_$canonicalSrcId"
            }

            // Before it is opened: a ratchet cannot open a message twice.
            if (isStoredPacket(c, threadId)) {
                sendChatAck(c)
                return true
            }

            var isLegacyNoForwardSecrecy = false
            val displayContent = when {
                isDmCiphertext(packet.payload) -> {
                    val opened = decryptFromContact(c, packet.payload)
                    isLegacyNoForwardSecrecy = opened?.isLegacyStaticEcdh == true
                    opened?.plaintext ?: "[Key Exchange Pending / Decryption Failed]"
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

            // A change is never a message. Only one that a contact encrypted for this chat is applied here.
            if (isMessageChange(displayContent)) {
                if (threadId.startsWith("dm_") && isDmCiphertext(packet.payload)) applyDirectChange(c, displayContent)
                return true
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
                        val peerCallsign = peerNode?.callsign?.ifBlank { packet.srcCallsign } ?: packet.srcCallsign
                        val isVerified = prefs.isPeerExplicitlyVerified(identityId)
                        val trustLabel = if (isVerified) "Contact" else "Unknown contact"
                        rowOf(identityId)?.let { existing ->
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
            if (isDmDecryptionErrorPlaceholder(displayContent) && wasOpenedBefore(c, threadId)) {
                sendChatAck(c)
                return true
            }
            if (packet.type == "E2EE_DM" && isDmDecryptionErrorPlaceholder(displayContent)) {
                forgetSeenPacketId(packet.packetId)
                // A different key of a verified contact waits for the user. Nothing is answered until then.
                if (keyDecision == PeerKeyPolicy.Decision.HOLD_PENDING) return false
                // A sender with another key is asked to start over, which proves its key. The session stays.
                if (keyDecision == null || isKeyInUse(keyDecision)) resetSessionOnRequest(identityId)
                val nowResync = System.currentTimeMillis()
                val resyncKey = "${normSrc}_${packet.packetId}"
                val lastSent = lastKeyResyncSentMs[resyncKey] ?: 0L
                if (nowResync - lastSent >= 1_200L) {
                    lastKeyResyncSentMs[resyncKey] = nowResync
                    val senderUser = packet.srcUsername.ifBlank {
                        prefs.findUsernameClaimByNodeId(identityId)?.username.orEmpty()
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
            sendChatAck(c)

            // A copy of a message that is here shows nothing again.
            if (isStoredMessage(c, threadId, displayContent)) return true

            val legacySuffix = if (isLegacyNoForwardSecrecy) " | LEGACY_NO_FS" else ""
            // In a direct chat only a message that opened proves who sent its packet.
            val isProvenPacket = !threadId.startsWith("dm_") ||
                (isDmCiphertext(packet.payload) && !isDmDecryptionErrorPlaceholder(displayContent))
            val notes = writerNote(identityId) + if (isProvenPacket) packetNote(packet.payload) else ""
            val chatPkt = MeshPacket(
                id = idForNewMessage(threadId, packet.packetId),
                sourceId = peerNode?.id ?: canonicalSrcId,
                destId = packet.dstNodeId,
                sourceCallsign = effectiveCallsign,
                type = PacketType.TEXT,
                content = displayContent,
                hops = receivedHops,
                rssiDbm = resolvedRssiDbm,
                transport = resolvedTransport,
                rawHexBadge = "[${packet.packetId} | $canonicalSrcId->${packet.dstNodeId} | Hop $receivedHops$notes$legacySuffix]",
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
                            nodeId = identityId,
                            publicKeyBase64 = prefs.getPeerPublicKey(identityId).orEmpty(),
                            saltHex = "",
                            pinHash = "",
                            recoveryHash = "",
                            claimedAt = 0L
                        )
                    )
                }
            }
            // A file's offer counts only in a direct message that opened: only this sender could have written it.
            val offer = if (threadId.startsWith("dm_") && isDmCiphertext(packet.payload)) {
                FileCrypto.readOffer(displayContent)
            } else null
            val stored = if (offer != null) {
                if (!takeFileOffer(c, offer, threadId, chatPkt)) return true
                null
            } else {
                persistentChatManager.savePacket(threadId, chatPkt)
                applyHeldChanges(c, threadId, chatPkt.id)
            }
            if (stored?.isUnsent == true) {
                refreshConversationsList()
                return true
            }
            val preview = offer?.let { fileNotificationText(state.appLanguage, it) } ?: stored?.content ?: displayContent
            val isCurrentlyViewingThisThread = appInForeground &&
                _uiState.value.selectedTabIndex == 1 &&
                _uiState.value.selectedThreadId == threadId
            if (!isCurrentlyViewingThisThread) {
                unreadCountsByThread.compute(threadId) { _, prev -> (prev ?: 0) + 1 }
                notificationManager.showChatNotification(
                    threadId = threadId,
                    senderCallsign = effectiveCallsign,
                    senderNodeId = canonicalSrcId,
                    messagePreview = preview,
                    transport = resolvedTransport
                )
            } else if (threadId.startsWith("dm_") && packet.packetId.isNotBlank()) {
                // Thread is actively open on screen: immediately dispatch CHAT_READ receipt over mesh & internet relay
                val readTargetUser = packet.srcUsername.ifBlank {
                    prefs.findUsernameClaimByNodeId(identityId)?.username.orEmpty()
                }
                val readPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = receiptPacketId("CHAT_READ", packet.packetId, identityId),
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

/** Tells the sender that their message is here, whether it just arrived or arrived again. */
private fun MeshViewModel.sendChatAck(c: IncomingPacketContext, groupId: String = "") {
    with(c) {
        if (packet.packetId.isBlank()) return
        val ackTargetUsername = packet.srcUsername.ifBlank {
            if (groupId.isBlank()) prefs.findUsernameClaimByNodeId(identityId)?.username.orEmpty() else ""
        }
        val ackPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = receiptPacketId("CHAT_ACK", packet.packetId, identityId, groupId),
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
}

/**
 * The ID to save a new message under. Senders choose the IDs: if another message of the chat has this one, it keeps it.
 */
private fun MeshViewModel.idForNewMessage(thread: String, packetId: String): String {
    val here = persistentChatManager.getPacketsForThread(thread)
    if (here.none { it.id == packetId && it.isIncoming && "| Hop " in it.rawHexBadge }) return packetId
    return generateSequence(1) { it + 1 }.map { "$packetId~$it" }
        .first { id -> persistentChatManager.getPacket(thread, id) == null }
}

private fun fileNotificationText(language: String, offer: FileOffer): String =
    AppStrings.tr(language, "File: ${offer.name}", "Αρχείο: ${offer.name}")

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
        // In the clear it counts in the public channels only, and for a web portal guest in the guest's own chat.
        val threads = listOfNotNull(
            "channel_primary",
            "channel_encrypted",
            "dm_$canonicalSrcId".takeIf { packet.sourceTransport == "WEB PORTAL" }
        )
        val thread = threads.firstOrNull { persistentChatManager.getPacket(it, targetId) != null }
        if (thread != null && persistentChatManager.toggleReaction(targetId, emoji, effectiveCallsign, thread)) {
            refreshConversationsList()
            pulseMeshWebServer.notifyStateChanged()
        }
    }
    return true
}
