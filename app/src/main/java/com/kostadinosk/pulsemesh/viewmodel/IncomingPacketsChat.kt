// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.service.RelayLocationPolicy
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.FileCrypto
import com.kostadinosk.pulsemesh.service.FileOffer
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.packetCopyKey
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
        val receipt = if (ackedId.isBlank()) null else receiptProofOf(c, ackedId)
        if (receipt != null) markAsDelivered(c, ackedId, receipt)
    }
    return true
}

/**
 * Any receipt that counts ends the quick retries. Only a proven one removes the queued copy, which is what still
 * reaches the recipient if the receipt was not theirs.
 */
private fun MeshViewModel.markAsDelivered(c: IncomingPacketContext, ackedId: String, receipt: Receipt) {
    with(c) {
            pendingChatAcks[ackedId] = true
            pendingAckFailoverJobs.remove(ackedId)?.cancel()
            val ackTier = packetPrimaryTierMap.remove(ackedId) ?: mapTransportToTier(packet.sourceTransport)
            linkCostRouter.recordAckSuccess(packet.srcNodeId, ackTier)
            refreshRouterTelemetry()
            takeGroupReceipt(c, ackedId, receipt)
            val remainingDtn = dtnController.onReceipt(ackedId, receipt.isProven)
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
        val receipt = if (readId.isBlank()) null else receiptProofOf(c, readId)
        if (receipt != null) {
            // Without proof it is no more than a delivery receipt. Only a direct message has one reader.
            val isDirect = persistentChatManager.threadsWithOwnMessage(readId).any { it.startsWith("dm_") }
            if (!receipt.isProven || !isDirect) {
                markAsDelivered(c, readId, receipt)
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

/** Handles `"GROUP_INVITE", "GROUP_CHAT"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleGroupInvite(c: IncomingPacketContext): Boolean {
    with(c) {
        val grpId = packet.groupId.ifBlank { packet.dstNodeId }.trim()
        if (grpId.isBlank()) return false
        val groupThreadId = "group_$grpId"
        val known = myGroup(grpId)
        // An old message that arrives again changes nothing, not even the group. Its sender hears that it is here.
        if (known != null && isStoredPacket(c, groupThreadId)) {
            // One that 2.4.9 stored has no note of it: it is proven only if it opens now.
            val opened = openedBefore(c, groupThreadId)
                ?: openGroupText(packet.payload, known)?.let { OpenedPayload.now(groupThreadId, packet.payload) }
            sendChatAck(c, grpId, opened)
            return true
        }
        // Only an invitation can make or change a group (see GroupOps). A group message never does.
        val group = if (packet.type == "GROUP_INVITE") {
            val wasHere = storedGroup(grpId) != null
            val taken = takeGroupInvite(c, grpId)
            noteInvite(packet.packetId, taken != null)
            taken ?: return false
            if (wasHere) {
                // What changed is in the chat already. Its text is for 2.4.9.
                _uiState.update { it.copy(nodes = updatedNodes, activePeerCount = peerCount) }
                val isOpened = openGroupText(packet.payload, taken) != null
                sendChatAck(c, grpId, OpenedPayload.now(groupThreadId, packet.payload).takeIf { isOpened })
                return true
            }
            taken
        } else {
            known ?: run {
                noteDroppedGroupPacket(grpId, packet.packetId)
                return false
            }
        }
        if (packet.type == "GROUP_CHAT" && isFromSomeoneOut(c, group)) return false
        val opened = openWithGroupKey(packet.payload, group)
        if (opened == null) {
            if (packet.type == "GROUP_CHAT") {
                if (noteDroppedGroupPacket(grpId, packet.packetId)) showUnreadableGroupNotice(group, packet.timestamp)
                compareStates(group, identityId)
            }
            return true
        }
        peerIdentity.droppedGroupPackets[grpId]?.remove(packet.packetId)
        if (packet.type == "GROUP_CHAT" && opened.second.text != group.groupKeyBase64) answerOldKey(group, identityId)
        val decryptedText = opened.first

        // A change is never a message of the group.
        if (isMessageChange(decryptedText)) {
            applyGroupChange(c, grpId, decryptedText)
            return true
        }

        _uiState.update {
            it.copy(
                nodes = updatedNodes,
                activePeerCount = peerCount
            )
        }

        sendChatAck(c, grpId, OpenedPayload.now(groupThreadId, packet.payload))

        val here = storedMessage(c, groupThreadId, decryptedText)
        if (here != null) {
            notePayload(groupThreadId, here, packet.payload)
            return true
        }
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
            rawHexBadge = "[${badgeId(packet.packetId)} | ${badgeText(canonicalSrcId)}->${badgeText(grpId)} | Hop $receivedHops${writerNote(identityId)}${packetNote(packet.payload)}]",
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
            val grpName = group.groupName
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
                confirmStored(c, threadId)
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
            // It is not confirmed: this payload did not open, and is not one that did.
            if (isDmDecryptionErrorPlaceholder(displayContent) && wasOpenedBefore(c, threadId)) return true
            if (packet.type == "E2EE_DM" && isDmDecryptionErrorPlaceholder(displayContent)) {
                forgetSeenPacketId(packet.packetId)
                // A different key of a verified contact waits for the user. Nothing is answered until then.
                if (keyDecision == PeerKeyPolicy.Decision.HOLD_PENDING) return false
                // A sender with another key is asked to start over, which proves its key. The session stays.
                // It also stays for a first message sent again: anyone can do that.
                if ((keyDecision == null || isKeyInUse(keyDecision)) &&
                    !securityController.isAnsweredHandshake(identityId, packet.payload)
                ) resetSessionOnRequest(identityId)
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

            // In a direct chat only a message that opened proves who sent its packet, and only that is confirmed
            // with proof.
            val isOpened = threadId.startsWith("dm_") && isDmCiphertext(packet.payload) &&
                !isDmDecryptionErrorPlaceholder(displayContent)
            val opened = if (isOpened) OpenedPayload.now(threadId, packet.payload) else null
            confirmDirect(c, threadId, opened)

            // A copy of a message that is here shows nothing again. Another text under its ID is another entry: the
            // text of an entry changes only with a change, which names the ID inside its encryption.
            val here = storedMessage(c, threadId, displayContent)
            if (here != null) {
                // The room copy came first: the mesh original has the coordinates.
                if (here.content == RelayLocationPolicy.publicText(displayContent) && here.content != displayContent && !here.isUnsent && here.editedAtMs == 0L) {
                    persistentChatManager.fillContent(threadId, here.id, displayContent)
                    refreshConversationsList()
                }
                if (isOpened) notePayload(threadId, here, packet.payload)
                return true
            }

            val legacySuffix = if (isLegacyNoForwardSecrecy) " | LEGACY_NO_FS" else ""
            val isProvenPacket = !threadId.startsWith("dm_") || isOpened
            // What did not open and has the same ID makes room.
            if (isOpened) {
                persistentChatManager.moveAside(threadId, packet.packetId.substringBeforeLast(RETRY_MARK)) { it.isUnprovenCopy() }
            }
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
                rawHexBadge = "[${badgeId(packet.packetId)} | ${badgeText(canonicalSrcId)}->${badgeText(packet.dstNodeId)} | Hop $receivedHops$notes$legacySuffix]",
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
            } else if (opened != null && packet.packetId.isNotBlank()) {
                // Thread is actively open on screen: immediately dispatch CHAT_READ receipt over mesh & internet relay
                val readTargetUser = packet.srcUsername.ifBlank {
                    prefs.findUsernameClaimByNodeId(identityId)?.username.orEmpty()
                }
                val readPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = receiptPacketId("CHAT_READ", packet.packetId, identityId, opened),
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

/**
 * In a direct chat a message that did not open is confirmed to nobody: anyone who heard its ID can send one. Only the
 * guests of the web portal write in the clear. The public channels are confirmed as before, never with proof.
 */
private fun MeshViewModel.confirmDirect(c: IncomingPacketContext, thread: String, opened: OpenedPayload?) {
    if (thread.startsWith("dm_") && opened == null && c.packet.sourceTransport != "WEB PORTAL") return
    sendChatAck(c, opened = opened)
}

/** A copy of a stored message arrived again. */
private fun MeshViewModel.confirmStored(c: IncomingPacketContext, thread: String) {
    var opened = openedBefore(c, thread)
    val old = if (opened == null && thread.startsWith("dm_")) entryFromBefore(c, thread) else null
    if (old != null && isDmCiphertext(c.packet.payload)) {
        // Stored by 2.4.9. It is proven if it opens now. Else our own record says that it was opened then: that is
        // confirmed, but not proven.
        val text = decryptFromContact(c, c.packet.payload)?.takeUnless { it.isDecryptionFailure }?.plaintext
        if (text != null) {
            opened = OpenedPayload.now(thread, c.packet.payload)
            notePayload(thread, old, c.packet.payload)
        } else if (!isDmDecryptionErrorPlaceholder(old.content)) {
            sendChatAck(c, opened = null)
            return
        }
    }
    confirmDirect(c, thread, opened)
}

/**
 * Tells the sender that their message is here, whether it just arrived or arrived again. [opened]: this payload, if it
 * was opened with the key of the contact or group.
 */
private fun MeshViewModel.sendChatAck(c: IncomingPacketContext, groupId: String = "", opened: OpenedPayload?) {
    with(c) {
        if (packet.packetId.isBlank()) return
        peerIdentity.confirmedCopies.note(packetCopyKey(packet), opened)
        val ackTargetUsername = packet.srcUsername.ifBlank {
            if (groupId.isBlank()) prefs.findUsernameClaimByNodeId(identityId)?.username.orEmpty() else ""
        }
        val ackPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = receiptPacketId("CHAT_ACK", packet.packetId, identityId, opened, groupId, packet.senderPubKey),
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
    if (here.none { it.id == packetId && it.isIncoming && isFromPacket(it) }) return packetId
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
