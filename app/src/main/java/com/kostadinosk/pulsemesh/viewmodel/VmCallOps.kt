// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

private val IN_CALL = com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE
private val RINGING_OUT = com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING

/** Takes the ringing call. [withoutTap] is the contact whose ring this phone answers by itself, because it was calling them. */
internal fun MeshViewModel.acceptDuplexCallImpl(withoutTap: MeshNode? = null) {
    val session = callSession?.takeIf { !it.isCaller } ?: return
    val cur = _uiState.value
    val isTakenUpAgain = withoutTap != null && isInCallNow()
    if (withoutTap == null && cur.callState != com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_INCOMING &&
        cur.duplexCallState.signalingState != com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_INCOMING
    ) return
    val caller = withoutTap ?: cur.incomingPrivateCall ?: cur.duplexCallState.let {
        if (it.peerNodeId.isNotBlank()) MeshNode(id = it.peerNodeId, callsign = it.peerCallsign) else null
    } ?: return
    // The contact, or the one who rang an open call, became paused while it rang.
    if (session.peerId.isNotBlank() && isSendingPaused(session.peerId)) {
        endCallWithNotice(CallTexts.keyChanged(cur.appLanguage, caller.callsign))
        return
    }

    // The keys come first: without them the microphone stays closed and there is no call.
    if (session.kind == CallKind.CONTACT && !session.agree(prefs.ecPrivateKey, prefs.ecPublicKey)) {
        endCallWithNotice(CallTexts.notConnected(cur.appLanguage))
        return
    }
    if (cur.isPttPressed) stopPtt()
    val replyTarget = caller.id
    lastCallEndedMs = 0L
    lastEndedPeerNormId = null
    callAcceptConfirmedByPeer = false
    ringSignalRepeatJob?.cancel()
    ringSignalRepeatJob = null
    acceptSignalRetryJob?.cancel()
    acceptSignalRetryJob = null
    audioService.isCallModeActive = true
    if (!isTakenUpAgain) {
        selectAudioRoute(audioRouteManager.applyCallStartDefaultRoute())
        escalateCallLinkToHighSpeedWifi(replyTarget)
    }
    offGridBleEngine.clearPendingBleVoiceQueue()
    offGridBleEngine.updateCallStateBeacon(
        com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_IN_CALL_ACTIVE,
        replyTarget
    )

    // Minimal 60ms delay on BLE (0ms on Wi-Fi) so CALL_ACCEPT signal dispatches and mic starts with minimal latency
    tacticalCallService.acceptCall(startMicDelayMs = if (autoHotspotNegotiator.hasHighSpeedLink()) 0L else 60L)
    if (session.isPrivate) conferenceAudioMixer.addOrUpdatePeer(replyTarget, caller.callsign)
    runCatching {
        com.kostadinosk.pulsemesh.voice.PulseMeshTelecomConnectionService.markCallActive()
    }
    syncBackgroundRelayService()
    notificationManager.clearCallNotification()
    _uiState.update {
        it.copy(
            callState = IN_CALL,
            remoteCallerId = caller.id,
            remoteCallerName = caller.callsign,
            activeCallTargetId = if (session.isPrivate) replyTarget else "ALL",
            incomingPrivateCall = null,
            activePrivateCallNode = caller,
            isPrivateCallActive = true,
            callAckConfirmed = false,
            callNotice = "",
            selectedTabIndex = 2
        )
    }
    onCallConnected(session, isTakenUpAgain)

    // Send CALL_ACCEPT 3 times (spaced 120ms apart) across Hotspot TCP/UDP + BLE L2CAP/GATT + Hybrid
    val accept = session.acceptText()
    sendCallControlBurst(type = "CALL_ACCEPT", targetNodeId = replyTarget, payload = accept, repeatCount = 3, spacingMs = 120L)

    // Again every 550ms until CALL_ACCEPT_ACK or the first frame that opens arrives
    acceptSignalRetryJob = viewModelScope.launch(Dispatchers.IO) {
        var retries = 0
        while (isActive && !callAcceptConfirmedByPeer && retries < 14) {
            delay(550L)
            if (!isActive || callAcceptConfirmedByPeer || callSession !== session) break
            retries++
            offGridBleEngine.updateCallStateBeacon(
                com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_IN_CALL_ACTIVE,
                replyTarget
            )
            sendCallControlBurst(type = "CALL_ACCEPT", targetNodeId = replyTarget, payload = accept, repeatCount = 1, spacingMs = 90L)
        }
    }
    triggerHaptic(50)
}

/** What every outgoing call does first. */
private fun MeshViewModel.beginOutgoingCall(session: CallSession, targetId: String, name: String, participants: List<String> = emptyList()) {
    if (_uiState.value.isPttPressed) stopPtt()
    voiceCallController.begin(session)
    lastCallEndedMs = 0L
    currentCallStartedMs = System.currentTimeMillis()
    lastEndedPeerNormId = null
    callAcceptConfirmedByPeer = false
    acceptSignalRetryJob?.cancel()
    acceptSignalRetryJob = null
    offGridBleEngine.clearPendingBleVoiceQueue()
    audioService.isCallModeActive = true
    selectAudioRoute(audioRouteManager.applyCallStartDefaultRoute())
    tacticalCallService.startOutgoingCall(targetId, name, participants = participants)
    _uiState.update { it.copy(callNotice = "") }
}

internal fun MeshViewModel.startDuplexCallImpl(
    node: MeshNode
) {
    if (node.id != "ALL" && (node.callsign.isBlank() || !node.callsign.any { it.isLetterOrDigit() } || isBlockedFakeCallsign(node.callsign))) return
    val targetId = if (node.id.isBlank()) "ALL" else node.id
    if (callSession != null) endDuplexCall()
    val session = if (targetId == "ALL") CallSession.open() else newContactCall(targetId, node.callsign) ?: return
    beginOutgoingCall(session, targetId, node.callsign)
    escalateCallLinkToHighSpeedWifi(targetId)
    if (session.isPrivate) conferenceAudioMixer.addOrUpdatePeer(targetId, node.callsign)
    val curCallNetState = _uiState.value
    val hasAnyCallLink = curCallNetState.isInternetEnabled ||
        autoHotspotNegotiator.hasHighSpeedLink() ||
        curCallNetState.activePeerCount > 0 ||
        offGridBleEngine.isBleHardwareReady()
    if (!hasAnyCallLink) {
        ConnectionDoctor.logEvent(
            ConnectionDoctor.Transport.CALL,
            "CALL_NO_ACTIVE_LINK",
            "Call to ${ConnectionDoctor.redactId(targetId)} has no active BLE, Wi-Fi, or Relay link"
        )
        _uiState.update {
            it.copy(dmSecurityErrorBanner = say("Call signaling has no active link (peer offline or radios disabled)", "Δεν υπάρχει ενεργή σύνδεση για την κλήση (ο άλλος είναι εκτός σύνδεσης ή τα ραδιόφωνα κλειστά)"))
        }
    } else {
        ConnectionDoctor.logEvent(
            ConnectionDoctor.Transport.CALL,
            "CALL_RING_INITIATED",
            "Signaling call to ${ConnectionDoctor.redactId(targetId)} over active links (wifi=${autoHotspotNegotiator.hasHighSpeedLink()}, ble=${offGridBleEngine.isBleHardwareReady()}, relay=${curCallNetState.isInternetEnabled})"
        )
    }
    runCatching {
        com.kostadinosk.pulsemesh.voice.PulseMeshTelecomConnectionService.reportOutgoingCall(
            getApplication(),
            session.callId,
            node.callsign
        )
    }
    offGridBleEngine.updateCallStateBeacon(
        com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_RINGING_OUTGOING,
        targetId
    )
    _uiState.update {
        it.copy(
            callState = RINGING_OUT,
            remoteCallerId = targetId,
            remoteCallerName = node.callsign,
            activeCallTargetId = targetId,
            activePrivateCallNode = node,
            isPrivateCallActive = true,
            callAckConfirmed = false,
            selectedTabIndex = 2
        )
    }
    refreshCallPrivacy()

    val ring = session.ringText()
    sendCallControlBurst(type = "CALL_RING", targetNodeId = targetId, payload = ring, repeatCount = 2, spacingMs = 120L)
    ringSignalRepeatJob?.cancel()
    ringSignalRepeatJob = viewModelScope.launch(Dispatchers.IO) {
        var ringRetry = 0
        while (isActive && callSession === session && _uiState.value.duplexCallState.signalingState == RINGING_OUT) {
            // Retry quickly at first so a lost first burst (common on Bluetooth) costs under a second, then every 2 s.
            delay(if (ringRetry++ < 2) 600L else 2000L)
            if (isActive && callSession === session && _uiState.value.duplexCallState.signalingState == RINGING_OUT) {
                sendCallControlBurst(type = "CALL_RING", targetNodeId = targetId, payload = ring, repeatCount = 1, spacingMs = 120L)
            }
        }
    }
    triggerHaptic(60)
}

internal fun MeshViewModel.sendCallControlBurstImpl(
    type: String,
    targetNodeId: String,
    payload: String,
    repeatCount: Int,
    spacingMs: Long
) {
    val state = _uiState.value
    val directPeerUsername = resolveUsernameForNodeId(targetNodeId)
    // Read now: the end of a call has to carry the key that the call began with, even if this phone gets a new one.
    val privateKey = prefs.ecPrivateKey
    val publicKey = prefs.ecPublicKey
    offGridBleEngine.clearPendingBleVoiceQueue()
    viewModelScope.launch(Dispatchers.IO) {
        repeat(repeatCount) { idx ->
            val rawPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = "c_${System.currentTimeMillis() % 100000}_${idx}_${Random.nextInt(10, 99)}",
                srcNodeId = state.localNodeId,
                srcCallsign = state.operatorCallsign.take(12),
                dstNodeId = targetNodeId,
                type = type,
                payload = payload,
                ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
                hops = 0,
                senderPubKey = publicKey,
                srcUsername = state.claimedUsername,
                dstUsername = directPeerUsername
            )
            val pkt = if (privateKey.isNotBlank() &&
                com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.isCriticalSignedType(rawPkt.type)
            ) {
                com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.signPacketHeader(rawPkt, privateKey)
            } else {
                rawPkt
            }
            val unifiedJson = org.json.JSONObject().apply {
                put("id", pkt.packetId)
                put("type", pkt.type)
                put("t", pkt.type)
                put("srcId", pkt.srcNodeId)
                put("src", pkt.srcNodeId)
                put("srcName", pkt.srcCallsign)
                put("cs", pkt.srcCallsign)
                put("dstId", pkt.dstNodeId)
                put("dst", pkt.dstNodeId)
                put("ttl", pkt.ttl)
                put("hops", pkt.hops)
                put("ts", pkt.timestamp)
                if (pkt.senderPubKey.isNotBlank()) {
                    put("pk", pkt.senderPubKey)
                }
                if (pkt.srcEphemeralId.isNotBlank()) {
                    put("ep", pkt.srcEphemeralId)
                }
                if (pkt.headerSig.isNotBlank()) {
                    put("sig", pkt.headerSig)
                }
                if (pkt.payload.isNotBlank()) {
                    put("payload", pkt.payload)
                    put("p", pkt.payload)
                }
            }.toString()

            // 1. Hotspot TCP 45889 & UDP 45888
            runCatching { autoHotspotNegotiator.sendPacket(unifiedJson) }
            // 2. Bidirectional BLE GATT `0000CAFF` (plain JSON so control bursts never require PMB2 negotiation)
            runCatching { offGridBleEngine.broadcastPacketChunked(pkt, useCompactBinary = false) }
            // 3. Hybrid Relay + Direct @username Inbox (so @username contacts always ring even across channels)
            if (_uiState.value.isInternetEnabled) {
                runCatching { meshNetworkService.broadcastPacket(pkt) }
            }
            if (directPeerUsername.isNotBlank() && (_uiState.value.isInternetEnabled || hasValidatedOsInternet())) {
                if (idx == 0 || type == "CALL_ACCEPT" || type == "CALL_END") {
                    runCatching {
                        meshNetworkService.sendDirectPacketToUsername(
                            directPeerUsername,
                            pkt,
                            allowDirectSend = true
                        )
                    }
                }
            }
            if (idx < repeatCount - 1) {
                delay(spacingMs)
            }
        }
    }
}

internal fun MeshViewModel.startSelectiveGroupCallImpl(
    selectedPeers: List<MeshNode>
) {
    val picked = selectedPeers
        .filter { !it.isSelf && it.id.isNotBlank() }
        .distinctBy { normalizeId(it.id) }
    if (picked.isEmpty()) {
        startGroupMeshCall()
        return
    }
    val (paused, uniqueTargets) = picked.partition { isSendingPaused(it.id) }
    fun sayWhoIsLeftOut() {
        if (paused.isEmpty()) return
        showCallNotice(CallTexts.keyChanged(_uiState.value.appLanguage, paused.joinToString(", ") { it.callsign }))
    }
    if (uniqueTargets.size <= 1) {
        uniqueTargets.firstOrNull()?.let { startDuplexCall(it) }
        sayWhoIsLeftOut()
        return
    }

    val label = uniqueTargets.take(3).joinToString(", ") { it.callsign } +
        if (uniqueTargets.size > 3) " +${uniqueTargets.size - 3}" else ""
    val participantNames = uniqueTargets.map { it.callsign }

    // An open call: these people do not share a key, so everyone near can listen, and the screens say so.
    if (callSession != null) endDuplexCall()
    val session = CallSession.open()
    beginOutgoingCall(session, "ALL", "Group Call ($label)", participantNames)
    escalateCallLinkToHighSpeedWifi(uniqueTargets.first().id)
    conferenceAudioMixer.clear()
    uniqueTargets.forEach { conferenceAudioMixer.addOrUpdatePeer(it.id, it.callsign) }

    _uiState.update {
        it.copy(
            callState = RINGING_OUT,
            remoteCallerId = "ALL",
            remoteCallerName = "Group Call ($label)",
            activeCallTargetId = "ALL",
            activePrivateCallNode = null,
            isPrivateCallActive = true,
            callAckConfirmed = false,
            selectedTabIndex = 2
        )
    }
    refreshCallPrivacy()
    sayWhoIsLeftOut()

    val invitePayload = org.json.JSONObject().apply {
        put("callId", session.callId)
        put("participants", org.json.JSONArray(participantNames))
    }.toString()
    uniqueTargets.forEach { target ->
        sendCallControlBurst(
            type = "GROUP_CALL_INVITE",
            targetNodeId = target.id,
            payload = invitePayload,
            repeatCount = 2,
            spacingMs = 110L
        )
    }
    ringSignalRepeatJob?.cancel()
    ringSignalRepeatJob = viewModelScope.launch(Dispatchers.IO) {
        while (isActive && callSession === session && _uiState.value.duplexCallState.signalingState == RINGING_OUT) {
            delay(2200L)
            if (isActive && callSession === session && _uiState.value.duplexCallState.signalingState == RINGING_OUT) {
                uniqueTargets.forEach { target ->
                    sendCallControlBurst(
                        type = "GROUP_CALL_INVITE",
                        targetNodeId = target.id,
                        payload = invitePayload,
                        repeatCount = 1,
                        spacingMs = 90L
                    )
                }
            }
        }
    }
    triggerHaptic(60)
}

internal fun MeshViewModel.endDuplexCallImpl() {
    val prevCallState = tacticalCallService.callState.value
    val targetId = _uiState.value.activePrivateCallNode?.id
        ?: _uiState.value.activeCallTargetId.ifBlank {
            _uiState.value.remoteCallerId.ifBlank {
                prevCallState.peerNodeId.ifBlank { "ALL" }
            }
        }
    val targetName = _uiState.value.activePrivateCallNode?.callsign
        ?: _uiState.value.remoteCallerName.ifBlank { prevCallState.peerCallsign.ifBlank { "Peer" } }
    if (prevCallState.isInCall && prevCallState.durationSeconds > 0) {
        val mins = prevCallState.durationSeconds / 60
        val secs = prevCallState.durationSeconds % 60
        val durStr = if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
        recordCallEventInChat(targetId, targetName, "Voice call • $durStr", isOutgoing = true)
    } else if (prevCallState.isRinging) {
        recordCallEventInChat(targetId, targetName, "Cancelled voice call", isOutgoing = true)
    }
    noteCallEnded(targetId)
    val endText = callSession?.text("END") ?: "ENDED"
    val vmResult = if (tacticalCallService.callState.value.isRecordingVoicemail) tacticalCallService.finishVoicemailAndEndCall() else null
    resetCall(com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_CALL_ENDED, targetId)

    if (vmResult != null) {
        val (vmPeerId, vmPeerName, vmPayload) = vmResult
        val threadId = if (vmPeerId.equals("ALL", ignoreCase = true) || vmPeerId.isBlank()) {
            "channel_primary"
        } else {
            val peerNorm = normalizeId(vmPeerId)
            val existingDm = _uiState.value.conversations.find {
                !it.peerNodeId.isNullOrBlank() && normalizeId(it.peerNodeId) == peerNorm
            }
            existingDm?.threadId ?: "dm_$vmPeerId"
        }
        sendMessageInThread(threadId, vmPayload)
        _uiState.update {
            it.copy(pttStatus = say("VOICEMAIL SENT TO $vmPeerName", "ΤΟ ΦΩΝΗΤΙΚΟ ΜΗΝΥΜΑ ΣΤΑΛΘΗΚΕ ΣΤΟ $vmPeerName"))
        }
    } else {
        sendCallControlBurst(type = "CALL_END", targetNodeId = targetId, payload = endText, repeatCount = 6, spacingMs = 300L)
    }
    triggerHaptic(40)
}
