// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import android.os.Build
import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Handles `"VOICE", "VOICE_STREAM", "VOICE_PTT", "CALL_AUDIO"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleVoice(c: IncomingPacketContext): Boolean {
    with(c) {
        val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true) ||
            Build.MODEL.contains("robolectric", ignoreCase = true)
        if (!isRobolectric && !com.kostadinosk.pulsemesh.BuildConfig.IS_FULL_FLAVOR) {
            // Lite flavor omits Calls & Walkie-Talkie playback (2-hop relay already forwarded above)
            return false
        }
        val dstNorm = normalizeId(packet.dstNodeId)
        val curUi = _uiState.value
        val isGroupOrPtt = packet.dstNodeId.isBlank() ||
            packet.dstNodeId.equals("ALL", ignoreCase = true) ||
            packet.dstNodeId.equals("BROADCAST", ignoreCase = true)
        val isCurrentlyInCall = tacticalCallService.callState.value.isInCall ||
            curUi.duplexCallState.isInCall ||
            curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE
        val isCurrentlyRinging = curUi.callState != com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE ||
            curUi.duplexCallState.signalingState != com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE
        val isForMe = isGroupOrPtt ||
            dstNorm == normSelf ||
            isCurrentlyInCall ||
            isCurrentlyRinging

        if (!isForMe) return false

        val nowMs = System.currentTimeMillis()
        val inPostHangupWindow = (nowMs - lastCallEndedMs) < 2_500L &&
            (lastEndedPeerNormId == null || lastEndedPeerNormId == normSrc)
        val isCurrentlyIdle = curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE &&
            curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE

        if (isCurrentlyIdle && inPostHangupWindow) {
            // Drop residual trailing voice frames from the call we just hung up
            return false
        }

        // Receiving matching VOICE while RINGING_OUTGOING switches caller to IN_CALL_ACTIVE
        // Only a fresh voice frame addressed to us alone, from the person we are calling, may answer
        // the call (fallback for a lost CALL_ACCEPT). A walkie-talkie broadcast or a delayed frame never does.
        val voiceMayAnswerCall = com.kostadinosk.pulsemesh.mesh.PacketFreshness.mayVoiceFrameAnswerCall(
            isBroadcast = isGroupOrPtt,
            // A peer can be known by more than one id over Bluetooth, so an exact id match here could reject the
            // frame that rescues a lost CALL_ACCEPT. A direct (non-broadcast) frame from the person we dialled is enough.
            addressedToUs = !isGroupOrPtt,
            fromCalledPeer = normalizeId(curUi.activeCallTargetId) == normSrc,
            packetTimestampMs = packet.timestamp,
            nowMs = nowMs
        )
        if ((curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
            curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING) &&
            voiceMayAnswerCall
        ) {
            ConnectionDoctor.record("CALL", "ANSWERED_BY_VOICE", "No CALL_ACCEPT seen; voice from ${ConnectionDoctor.redactId(normSrc)} via ${resolvedTransport} connected the call")
            ringSignalRepeatJob?.cancel()
            ringSignalRepeatJob = null
            val callTarget = if (curUi.activeCallTargetId.equals("ALL", ignoreCase = true)) {
                "ALL"
            } else {
                fallbackCallNode.id
            }
            offGridBleEngine.updateCallStateBeacon(
                com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_IN_CALL_ACTIVE,
                callTarget
            )
            callAcceptConfirmedByPeer = true
            tacticalCallService.acceptCall(startMicDelayMs = 0L)
            tacticalCallService.markCallAcceptAcked()
            _uiState.update {
                it.copy(
                    callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE,
                    remoteCallerId = if (callTarget == "ALL") "ALL" else fallbackCallNode.id,
                    remoteCallerName = if (callTarget == "ALL") "Group Mesh Call (All Peers)" else fallbackCallNode.callsign,
                    isPrivateCallActive = true,
                    activePrivateCallNode = fallbackCallNode,
                    incomingPrivateCall = null,
                    callAckConfirmed = true
                )
            }
            sendCallControlBurst(
                type = "CALL_ACCEPT_ACK",
                targetNodeId = fallbackCallNode.id,
                payload = "ACK",
                repeatCount = 2,
                spacingMs = 110L
            )
        } else if (isCurrentlyInCall) {
            // Receiving any live VOICE frame from the call peer implicitly confirms the call handshake
            if (!callAcceptConfirmedByPeer) {
                callAcceptConfirmedByPeer = true
                acceptSignalRetryJob?.cancel()
                acceptSignalRetryJob = null
                tacticalCallService.markCallAcceptAcked()
                _uiState.update { it.copy(callAckConfirmed = true) }
            }
        }

        val isCallPacket = isCurrentlyInCall ||
            tacticalCallService.callState.value.isInCall ||
            _uiState.value.duplexCallState.isInCall
        val jsonVoiceSeq = extractVoiceSeqFromPacketId(packet.packetId)
        if (jsonVoiceSeq != null && !shouldAcceptVoiceFrame(packet.srcNodeId, jsonVoiceSeq)) {
            return false
        }
        if (packet.payload.isNotBlank()) {
            runCatching {
                // Only a group call mixes speakers. In a 1:1 call the same person can arrive over two routes under two id
                // forms, which the mixer would take for two speakers and garble.
                val mixSourceId = if (isCallPacket && (curUi.activeCallTargetId.equals("ALL", ignoreCase = true) ||
                        tacticalCallService.callState.value.selectedParticipants.size > 1)
                ) canonicalSrcId else null
                audioService.playAudioBase64(packet.payload, isCallAudio = isCallPacket, sourceId = mixSourceId)
                if (isCallPacket) {
                    tacticalCallService.recordIncomingFramePlayed()
                }
            }
            val vSeq = webVoiceSeqCounter.incrementAndGet()
            latestWebVoiceFrame = Triple(vSeq, canonicalSrcId to effectiveCallsign, packet.payload)
            pulseMeshWebServer.notifyVoiceFrame(canonicalSrcId, effectiveCallsign, packet.payload)
        }
        val speakerLabel = "SPEAKING: $effectiveCallsign (Hop ${packet.hops})"
        speakingBannerClearJob?.cancel()
        speakingBannerClearJob = viewModelScope.launch {
            delay(1600L)
            _uiState.update { it.copy(activeSpeakingBanner = "") }
        }
        _uiState.update {
            it.copy(
                rxAudioCount = it.rxAudioCount + 1,
                activeSpeakingBanner = speakerLabel,
                pttStatus = speakerLabel,
                voiceHopStep = "RX Voice Frame from $effectiveCallsign (Hop ${packet.hops})"
            )
        }
    }
    return true
}

/** Handles `"CALL_RING", "CALL_INVITE", "GROUP_CALL_INVITE"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleCallRing(c: IncomingPacketContext): Boolean {
    with(c) {
        val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true) ||
            Build.MODEL.contains("robolectric", ignoreCase = true)
        if (!isRobolectric && !com.kostadinosk.pulsemesh.BuildConfig.IS_FULL_FLAVOR) {
            if (normalizeId(packet.dstNodeId) == normSelf) {
                sendCallControlBurst(
                    type = "CALL_DECLINE",
                    targetNodeId = fallbackCallNode.id,
                    payload = "DECLINE",
                    repeatCount = 2,
                    spacingMs = 90L
                )
            }
            return false
        }
        val curUi = _uiState.value
        ConnectionDoctor.record("CALL", "RING_RECEIVED", "Ring from ${ConnectionDoctor.redactId(normSrc)} via ${resolvedTransport}")
        // If we already accepted and are IN_CALL_ACTIVE with this caller, but the caller is STILL ringing
        // (because our initial CALL_ACCEPT burst dropped), immediately re-send CALL_ACCEPT!
        if (curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
            curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE
        ) {
            val activePeerNorm = normalizeId(
                curUi.activePrivateCallNode?.id
                    ?: curUi.remoteCallerId.ifBlank { curUi.activeCallTargetId }
            )
            if (curUi.activeCallTargetId.equals("ALL", ignoreCase = true) ||
                activePeerNorm == normSrc ||
                normalizeId(packet.dstNodeId) == normSelf
            ) {
                if (activePeerNorm.isNotBlank() && activePeerNorm != normSrc && !curUi.activeCallTargetId.equals("ALL", ignoreCase = true)) {
                    sendCallControlBurst(
                        type = "CALL_BUSY",
                        targetNodeId = fallbackCallNode.id,
                        payload = "BUSY",
                        repeatCount = 2,
                        spacingMs = 90L
                    )
                    return false
                }
                sendCallControlBurst(
                    type = "CALL_ACCEPT",
                    targetNodeId = fallbackCallNode.id,
                    payload = "ACCEPT",
                    repeatCount = 2,
                    spacingMs = 100L
                )
            }
            return false
        }
        if (curUi.callState != com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE ||
            curUi.duplexCallState.signalingState != com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE
        ) {
            ConnectionDoctor.record("CALL", "RING_IGNORED_BUSY", "Ring ignored: already in state ${curUi.callState}")
            return false
        }
        val nowMs = System.currentTimeMillis()
        val isFromCafeBeacon = packet.packetId.startsWith("cafe_call_")
        if ((nowMs - lastCallEndedMs) < MeshViewModel.CALL_POST_ACTION_COOLDOWN_MS &&
            (lastEndedPeerNormId == null || lastEndedPeerNormId == normSrc)
        ) {
            // 6-second post-action anti-bounce cooldown: suppress stale 0x01 beacons / in-flight CALL_RING
            ConnectionDoctor.record("CALL", "RING_IGNORED_COOLDOWN", "Ring from ${ConnectionDoctor.redactId(normSrc)} ignored: a call ended moments ago")
            return false
        }
        val isGroupRing = !isFromCafeBeacon && (
            packet.type.equals("GROUP_CALL_INVITE", ignoreCase = true) ||
                packet.dstNodeId.equals("ALL", ignoreCase = true) ||
                packet.dstNodeId.equals("BROADCAST", ignoreCase = true)
            )
        val isTargetedToMe = isFromCafeBeacon || normalizeId(packet.dstNodeId) == normSelf
        if (isTargetedToMe || isGroupRing) {
            val ringTarget = if (isGroupRing && packet.dstNodeId.equals("ALL", ignoreCase = true)) "ALL" else fallbackCallNode.id
            val displayName = if (isGroupRing) "${fallbackCallNode.callsign} (Group Call)" else fallbackCallNode.callsign
            currentCallStartedMs = nowMs
            tacticalCallService.startIncomingCall(fallbackCallNode.id, displayName, state.isSpokenCallerIdEnabled)
            // WhatsApp-style CALL_RINGING receipt so caller transitions "Calling..." -> "Ringing..."
            sendCallControlBurst(
                type = "CALL_RINGING",
                targetNodeId = fallbackCallNode.id,
                payload = "RINGING",
                repeatCount = 2,
                spacingMs = 100L
            )
            notificationManager.showIncomingCallNotification(
                callerNodeId = fallbackCallNode.id,
                callerCallsign = displayName,
                transportLabel = if (autoHotspotNegotiator.hasHighSpeedLink() || _uiState.value.isInternetEnabled) "WebRTC Opus HD" else "BLE Off-Grid Mesh"
            )
            _uiState.update {
                it.copy(
                    nodes = updatedNodes,
                    activePeerCount = peerCount,
                    callState = com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_INCOMING,
                    remoteCallerId = fallbackCallNode.id,
                    remoteCallerName = displayName,
                    activeCallTargetId = ringTarget,
                    incomingPrivateCall = fallbackCallNode,
                    selectedTabIndex = 2
                )
            }
            triggerHaptic(120)
        } else {
            ConnectionDoctor.record(
                "CALL", "RING_IGNORED_NOT_FOR_US",
                "Ring addressed to ${ConnectionDoctor.redactId(normalizeId(packet.dstNodeId))}, we are ${ConnectionDoctor.redactId(normSelf)}"
            )
        }
    }
    return true
}

/** Handles `"CALL_RINGING"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleCallRinging(c: IncomingPacketContext): Boolean {
    with(c) {
        val curUi = _uiState.value
        ConnectionDoctor.record(
            "CALL", "RINGING_RECEIVED",
            "Other phone is ringing: ${System.currentTimeMillis() - currentCallStartedMs} ms after we dialled, via ${resolvedTransport}"
        )
        if (curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
            curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
        ) {
            tacticalCallService.markRemoteRingingConfirmed()
        }
    }
    return true
}

/** Handles `"CALL_BUSY"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleCallBusy(c: IncomingPacketContext): Boolean {
    with(c) {
        val curUi = _uiState.value
        if (curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
            curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
        ) {
            recordCallEventInChat(
                peerNodeId = fallbackCallNode.id,
                peerCallsign = fallbackCallNode.callsign,
                summary = "Busy - ${fallbackCallNode.callsign} is on another call",
                isOutgoing = true
            )
            ringSignalRepeatJob?.cancel()
            ringSignalRepeatJob = null
            tacticalCallService.endCall(isUserBusy = true)
            voiceTransportEngine.stopCall()
            _uiState.update {
                it.copy(
                    callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE,
                    remoteCallerId = "",
                    remoteCallerName = "",
                    activeCallTargetId = "ALL",
                    activePrivateCallNode = null,
                    isPrivateCallActive = false,
                    pttStatus = "${fallbackCallNode.callsign} is busy on another call"
                )
            }
        }
    }
    return true
}

/** Handles `"CALL_ACCEPT"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleCallAccept(c: IncomingPacketContext): Boolean {
    with(c) {
        val curUi = _uiState.value
        ConnectionDoctor.record("CALL", "ACCEPT_RECEIVED", "Accept from ${ConnectionDoctor.redactId(normSrc)} via ${resolvedTransport}, our state ${curUi.callState}")
        val isAlreadyInCall = curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
            curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE
        if (isAlreadyInCall) {
            // If we already transitioned to IN_CALL_ACTIVE with this peer and receive a retry CALL_ACCEPT,
            // re-send CALL_ACCEPT_ACK (rate-limited) so the callee stops retrying.
            val activePeerNorm = normalizeId(
                curUi.activePrivateCallNode?.id
                    ?: curUi.remoteCallerId.ifBlank { curUi.activeCallTargetId }
            )
            val now = System.currentTimeMillis()
            if ((curUi.activeCallTargetId.equals("ALL", ignoreCase = true) || activePeerNorm == normSrc) &&
                (now - lastCallAcceptAckSentMs >= 380L)
            ) {
                lastCallAcceptAckSentMs = now
                sendCallControlBurst(
                    type = "CALL_ACCEPT_ACK",
                    targetNodeId = fallbackCallNode.id,
                    payload = "ACK",
                    repeatCount = 2,
                    spacingMs = 100L
                )
            }
            return false
        }

        val isRingingOutgoing = curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
            curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
        // Strictly require RINGING_OUTGOING state so an in-flight or stale CALL_ACCEPT
        // after hanging up NEVER re-enters a call or redirects to Group Mesh Call!
        if (!isRingingOutgoing) return false

        val targetNorm = normalizeId(curUi.activeCallTargetId)
        val isGroupOutgoing = curUi.activeCallTargetId.equals("ALL", ignoreCase = true)
        val acceptForMe = isGroupOutgoing ||
            targetNorm == normSrc ||
            normalizeId(packet.dstNodeId) == normSelf
        if (!acceptForMe) return false

        // Receiving CALL_ACCEPT immediately switches the caller to callState = IN_CALL_ACTIVE
        // and starts the caller's microphone and speaker!
        ringSignalRepeatJob?.cancel()
        ringSignalRepeatJob = null
        acceptSignalRetryJob?.cancel()
        acceptSignalRetryJob = null
        callAcceptConfirmedByPeer = true
        lastCallAcceptAckSentMs = System.currentTimeMillis()
        val targetId = if (isGroupOutgoing) "ALL" else fallbackCallNode.id
        offGridBleEngine.updateCallStateBeacon(
            com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_IN_CALL_ACTIVE,
            targetId
        )
        tacticalCallService.acceptCall(startMicDelayMs = 0L)
        tacticalCallService.markCallAcceptAcked()
        val activePeerDisplay = if (targetId == "ALL") "Group Mesh Call (All Peers)" else fallbackCallNode.callsign
        notificationManager.clearCallNotification()
        _uiState.update {
            it.copy(
                nodes = updatedNodes,
                activePeerCount = peerCount,
                callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE,
                remoteCallerId = if (targetId == "ALL") "ALL" else fallbackCallNode.id,
                remoteCallerName = activePeerDisplay,
                activeCallTargetId = targetId,
                isPrivateCallActive = true,
                activePrivateCallNode = fallbackCallNode,
                incomingPrivateCall = null,
                callAckConfirmed = true,
                selectedTabIndex = 2
            )
        }
        // Transmit 3-way handshake CALL_ACCEPT_ACK back to the callee so the callee knows the caller connected
        sendCallControlBurst(
            type = "CALL_ACCEPT_ACK",
            targetNodeId = fallbackCallNode.id,
            payload = "ACK",
            repeatCount = 2,
            spacingMs = 110L
        )
        triggerHaptic(80)
    }
    return true
}

/** Handles `"CALL_ACCEPT_ACK"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleCallAcceptAck(c: IncomingPacketContext): Boolean {
    with(c) {
        val curUi = _uiState.value
        if (curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
            curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE
        ) {
            callAcceptConfirmedByPeer = true
            acceptSignalRetryJob?.cancel()
            acceptSignalRetryJob = null
            tacticalCallService.markCallAcceptAcked()
            _uiState.update {
                it.copy(
                    nodes = updatedNodes,
                    activePeerCount = peerCount,
                    callAckConfirmed = true
                )
            }
        }
    }
    return true
}

/** Handles `"CALL_DECLINE"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleCallDecline(c: IncomingPacketContext): Boolean {
    with(c) {
        val curUi = _uiState.value
        if (curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE &&
            curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE
        ) {
            return false
        }
        val isConnectedInCall = curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
            curUi.duplexCallState.isInCall ||
            curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
            tacticalCallService.callState.value.isInCall
        val isRingingOutgoingOnly = !isConnectedInCall && (
            curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
                curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
                tacticalCallService.callState.value.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
            )
        val peerIdForVm = curUi.activePrivateCallNode?.id
            ?: curUi.remoteCallerId.ifBlank { fallbackCallNode.id }
        val peerNameForVm = curUi.activePrivateCallNode?.callsign
            ?: curUi.remoteCallerName.ifBlank { fallbackCallNode.callsign }
        lastCallEndedMs = System.currentTimeMillis()
        lastEndedPeerNormId = normSrc
        ringSignalRepeatJob?.cancel()
        ringSignalRepeatJob = null
        acceptSignalRetryJob?.cancel()
        acceptSignalRetryJob = null
        callAcceptConfirmedByPeer = false
        notificationManager.clearCallNotification()
        offGridBleEngine.updateCallStateBeacon(
            com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_IDLE,
            "ALL"
        )
        if (isRingingOutgoingOnly) {
            tacticalCallService.enterVoicemailRecordingMode(
                peerId = peerIdForVm,
                peerCallsign = peerNameForVm,
                promptBanner = "RECIPIENT HUNG UP — SPEAK YOUR MESSAGE, THEN TAP HANG UP TO SEND",
                spokenPrompt = "The recipient hung up. Please say what you want to send, then press hang up."
            )
        } else {
            tacticalCallService.endCall(isUserBusy = false)
        }
        _uiState.update {
            it.copy(
                nodes = updatedNodes,
                activePeerCount = peerCount,
                callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE,
                remoteCallerId = "",
                remoteCallerName = "",
                activeCallTargetId = "ALL",
                activeSpeakingBanner = "",
                isPrivateCallActive = false,
                activePrivateCallNode = null,
                incomingPrivateCall = null,
                callAckConfirmed = false
            )
        }
        triggerHaptic(60)
    }
    return true
}

/** Handles `"WEBRTC_OFFER", "WEBRTC_ANSWER", "WEBRTC_ICE"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleWebrtcOffer(c: IncomingPacketContext): Boolean {
    with(c) {
        if (packet.payload.isNotBlank()) {
            voiceTransportEngine.onRemoteSignal(packet.payload)
        }
        // Also relay WebRTC P2P signaling frames to connected Web/iPhone PWA clients over /ws & SSE
        pulseMeshWebServer.notifyCallSignal(
            type = packet.type,
            srcNodeId = packet.srcNodeId,
            srcCallsign = effectiveCallsign,
            dstNodeId = packet.dstNodeId.ifBlank { "ALL" },
            payload = packet.payload
        )
    }
    return true
}

/** Handles `"CALL_END"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleCallEnd(c: IncomingPacketContext): Boolean {
    with(c) {
        val curUi = _uiState.value
        ConnectionDoctor.record(
            "CALL", "END_RECEIVED",
            "Hang-up from ${ConnectionDoctor.redactId(normSrc)} via ${resolvedTransport}, payload ${packet.payload}, our state ${curUi.callState}, ${System.currentTimeMillis() - currentCallStartedMs} ms into this call"
        )
        if (curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE &&
            curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE &&
            !tacticalCallService.callState.value.isInCall &&
            !tacticalCallService.callState.value.isRinging
        ) {
            return false
        }
        val activePeerNorm = normalizeId(
            curUi.activePrivateCallNode?.id
                ?: curUi.incomingPrivateCall?.id
                ?: curUi.remoteCallerId
        )
        val matchesActivePeer = curUi.activeCallTargetId.equals("ALL", ignoreCase = true) ||
            activePeerNorm.isBlank() ||
            activePeerNorm == normSrc ||
            normalizeId(packet.dstNodeId) == normSelf ||
            // A Bluetooth peer can show up under a second node ID, so a hang-up signed by the same key still counts.
            (packet.senderPubKey.isNotBlank() &&
                packet.senderPubKey == prefs.getPeerPublicKey(curUi.activePrivateCallNode?.id ?: curUi.remoteCallerId))
        if (!matchesActivePeer) return false

        // Only trigger Voicemail Recording if the outgoing call was STILL RINGING and had NOT yet been accepted!
        // If the peer already accepted the call (IN_CALL_ACTIVE) and then hung up, end the call cleanly with NO voicemail.
        val isConnectedInCall = curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
            curUi.duplexCallState.isInCall ||
            curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
            tacticalCallService.callState.value.isInCall
        val isRingingOutgoingOnly = !isConnectedInCall && (
            curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
                curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
                tacticalCallService.callState.value.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
            )

        val peerIdForVm = curUi.activePrivateCallNode?.id
            ?: curUi.remoteCallerId.ifBlank { fallbackCallNode.id }
        val peerNameForVm = curUi.activePrivateCallNode?.callsign
            ?: curUi.remoteCallerName.ifBlank { fallbackCallNode.callsign }

        lastCallEndedMs = System.currentTimeMillis()
        lastEndedPeerNormId = normSrc
        ringSignalRepeatJob?.cancel()
        ringSignalRepeatJob = null
        acceptSignalRetryJob?.cancel()
        acceptSignalRetryJob = null
        callAcceptConfirmedByPeer = false
        notificationManager.clearCallNotification()
        offGridBleEngine.updateCallStateBeacon(
            com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_IDLE,
            "ALL"
        )
        if (isRingingOutgoingOnly) {
            tacticalCallService.enterVoicemailRecordingMode(
                peerId = peerIdForVm,
                peerCallsign = peerNameForVm,
                promptBanner = "RECIPIENT HUNG UP — SPEAK YOUR MESSAGE, THEN TAP HANG UP TO SEND",
                spokenPrompt = "The recipient hung up. Please say what you want to send, then press hang up."
            )
        } else {
            tacticalCallService.endCall(isUserBusy = false)
            voiceCallController.clearSession()
            voiceTransportEngine.stopCall()
            conferenceAudioMixer.clear()
            runCatching { com.kostadinosk.pulsemesh.voice.PulseMeshTelecomConnectionService.markCallEnded() }
        }
        _uiState.update {
            it.copy(
                nodes = updatedNodes,
                activePeerCount = peerCount,
                callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE,
                remoteCallerId = "",
                remoteCallerName = "",
                activeCallTargetId = "ALL",
                activeSpeakingBanner = "",
                isPrivateCallActive = false,
                activePrivateCallNode = null,
                incomingPrivateCall = null,
                callAckConfirmed = false
            )
        }
        triggerHaptic(40)
    }
    return true
}

@Volatile private var pendingWebrtcStart: kotlinx.coroutines.Job? = null

/** Handles `"WEBRTC_SIGNAL"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleWebrtcSignal(c: IncomingPacketContext): Boolean {
    with(c) {
        if (packet.payload.isNotBlank()) {
            val isOffer = runCatching {
                org.json.JSONObject(packet.payload).optString("kind") == "offer"
            }.getOrDefault(false)
            val inCallNow = _uiState.value.duplexCallState.isInCall ||
                _uiState.value.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
                _uiState.value.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
            // The web app always sends the offer, even right after it accepts our ring, so accept it while ringing out too.
            if (isOffer && inCallNow) {
                val callId = voiceCallController.currentCallId().ifBlank { "call_${System.currentTimeMillis()}" }
                val peerId = fallbackCallNode.id
                val payload = packet.payload
                // Fetch TURN relay credentials first (short timeout, STUN-only on failure) so strict networks can still connect.
                pendingWebrtcStart = viewModelScope.launch {
                    val ice = kotlinx.coroutines.withTimeoutOrNull(2500L) {
                        runCatching { meshNetworkService.fetchTurnCredentials(allowDirectLookup = true) }.getOrDefault(emptyList())
                    }.orEmpty().map { com.kostadinosk.pulsemesh.voice.IceServerConfig(it.urls, it.username, it.credential) }
                    ConnectionDoctor.logEvent(ConnectionDoctor.Transport.CALL, "WEBRTC_ANSWER_ICE", "servers=${ice.size} turn=${ice.any { s -> s.urls.any { it.startsWith("turn") } }}")
                    voiceTransportEngine.startCall(
                        callId = callId,
                        peerNodeId = peerId,
                        isCaller = false,
                        iceServers = ice,
                        onOutboundAudio = {},
                        onSignalMessage = { sigJson ->
                            sendCallControlBurst(type = "WEBRTC_SIGNAL", targetNodeId = peerId, payload = sigJson, repeatCount = 1, spacingMs = 50L)
                        }
                    )
                    voiceTransportEngine.onRemoteSignal(payload)
                }
                return true
            }
            // ICE candidates that arrive while the offer is still waiting on TURN credentials must wait for the engine.
            val starting = pendingWebrtcStart
            if (starting != null && starting.isActive) {
                val payload = packet.payload
                viewModelScope.launch {
                    starting.join()
                    voiceTransportEngine.onRemoteSignal(payload)
                }
                return true
            }
            voiceTransportEngine.onRemoteSignal(packet.payload)
        }
    }
    return true
}

/** Handles `"PTT_FLOOR"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handlePttFloor(c: IncomingPacketContext): Boolean {
    with(c) {
        val obj = runCatching { org.json.JSONObject(packet.payload) }.getOrNull()
        if (obj != null) {
            pttChannelController.onRemoteFloorSignal(
                channelId = obj.optString("ch", "#tactical"),
                speakerNodeId = packet.srcNodeId,
                speakerCallsign = effectiveCallsign,
                timestampMs = obj.optLong("ts", packet.timestamp),
                acquired = obj.optBoolean("acquired", true)
            )
        }
    }
    return true
}
