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

internal fun MeshViewModel.acceptDuplexCallImpl(
    
) {
    val cur = _uiState.value
    val isRinging = cur.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_INCOMING ||
        cur.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
        cur.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_INCOMING ||
        cur.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
    if (!isRinging) return

    val caller = cur.incomingPrivateCall ?: cur.duplexCallState.let {
        if (it.peerNodeId.isNotBlank()) MeshNode(id = it.peerNodeId, callsign = it.peerCallsign) else null
    } ?: cur.let {
        if (it.remoteCallerId.isNotBlank()) MeshNode(id = it.remoteCallerId, callsign = it.remoteCallerName.ifBlank { it.remoteCallerId }) else null
    } ?: return

    val replyTarget = if (cur.activeCallTargetId.equals("ALL", ignoreCase = true) && caller.id == "ALL") {
        "ALL"
    } else {
        caller.id.ifBlank { "ALL" }
    }

    lastCallEndedMs = 0L
    lastEndedPeerNormId = null
    callAcceptConfirmedByPeer = false
    ringSignalRepeatJob?.cancel()
    ringSignalRepeatJob = null
    acceptSignalRetryJob?.cancel()
    audioService.isCallModeActive = true
    val initialRoute = audioRouteManager.applyCallStartDefaultRoute()
    selectAudioRoute(initialRoute)
    escalateCallLinkToHighSpeedWifi(replyTarget)
    acceptSignalRetryJob = null
    offGridBleEngine.clearPendingBleVoiceQueue()

    offGridBleEngine.updateCallStateBeacon(
        com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_IN_CALL_ACTIVE,
        replyTarget
    )

    // Minimal 60ms delay on BLE (0ms on Wi-Fi) so CALL_ACCEPT signal dispatches and mic starts with minimal latency
    val micDelay = if (autoHotspotNegotiator.hasHighSpeedLink()) 0L else 60L
    tacticalCallService.acceptCall(startMicDelayMs = micDelay)
    val acceptCallId = voiceCallController.currentCallId().ifBlank { "call_${System.currentTimeMillis()}_${replyTarget.takeLast(6)}" }
    val myPriv = prefs.ecPrivateKey
    if (!voiceCallController.hasActiveVoiceKey()) {
        if (replyTarget == "ALL") {
            val rawPass = _uiState.value.meshPassphrase.ifBlank { _uiState.value.meshChannel }
            val fallbackGroupKey = android.util.Base64.encodeToString(
                java.security.MessageDigest.getInstance("SHA-256").digest(rawPass.toByteArray(Charsets.UTF_8)),
                android.util.Base64.NO_WRAP
            )
            val gKey = _uiState.value.meshGroups.firstOrNull()?.groupKeyBase64 ?: fallbackGroupKey
            voiceCallController.establishGroupVoiceSession(acceptCallId, gKey)
        } else {
            val peerPub = prefs.getPeerPublicKey(replyTarget).orEmpty()
            if (myPriv.isNotBlank() && peerPub.isNotBlank()) {
                voiceCallController.establishPeerVoiceSession(acceptCallId, myPriv, peerPub)
            }
            conferenceAudioMixer.addOrUpdatePeer(replyTarget, caller.callsign)
        }
    }
    runCatching {
        com.kostadinosk.pulsemesh.voice.PulseMeshTelecomConnectionService.markCallActive()
    }
    syncBackgroundRelayService()
    notificationManager.clearCallNotification()
    _uiState.update {
        it.copy(
            callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE,
            remoteCallerId = caller.id,
            remoteCallerName = caller.callsign,
            activeCallTargetId = replyTarget,
            incomingPrivateCall = null,
            activePrivateCallNode = caller,
            isPrivateCallActive = true,
            callAckConfirmed = false,
            selectedTabIndex = 2
        )
    }

    // Send CALL_ACCEPT 3 times (spaced 120ms apart) across Hotspot TCP/UDP + BLE L2CAP/GATT + Hybrid
    sendCallControlBurst(
        type = "CALL_ACCEPT",
        targetNodeId = replyTarget,
        payload = "ACCEPT",
        repeatCount = 3,
        spacingMs = 120L
    )

    // Persistent 3-Way Handshake Retry Loop: re-send CALL_ACCEPT every 550ms until CALL_ACCEPT_ACK or VOICE arrives
    acceptSignalRetryJob = viewModelScope.launch(Dispatchers.IO) {
        var retries = 0
        while (isActive &&
            !callAcceptConfirmedByPeer &&
            retries < 14 &&
            (_uiState.value.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
                _uiState.value.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE)
        ) {
            delay(550L)
            if (!isActive || callAcceptConfirmedByPeer) break
            val stillActive = _uiState.value.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
                _uiState.value.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE
            if (!stillActive) break
            retries++
            offGridBleEngine.updateCallStateBeacon(
                com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_IN_CALL_ACTIVE,
                replyTarget
            )
            sendCallControlBurst(
                type = "CALL_ACCEPT",
                targetNodeId = replyTarget,
                payload = "ACCEPT",
                repeatCount = 1,
                spacingMs = 90L
            )
        }
    }
    triggerHaptic(50)
}

internal fun MeshViewModel.startDuplexCallImpl(
    node: MeshNode
) {
    if (node.id != "ALL" && (node.callsign.isBlank() || !node.callsign.any { it.isLetterOrDigit() } || isBlockedFakeCallsign(node.callsign))) return
    val targetId = if (node.id.isBlank()) "ALL" else node.id
    lastCallEndedMs = 0L
    lastEndedPeerNormId = null
    callAcceptConfirmedByPeer = false
    acceptSignalRetryJob?.cancel()
    acceptSignalRetryJob = null
    offGridBleEngine.clearPendingBleVoiceQueue()
    audioService.isCallModeActive = true
    val initialRoute = audioRouteManager.applyCallStartDefaultRoute()
    selectAudioRoute(initialRoute)
    tacticalCallService.startOutgoingCall(targetId, node.callsign)
    escalateCallLinkToHighSpeedWifi(targetId)
    val callId = "call_${System.currentTimeMillis()}_${targetId.takeLast(6)}"
    val myPriv = prefs.ecPrivateKey
    if (targetId == "ALL") {
        val rawPass = _uiState.value.meshPassphrase.ifBlank { _uiState.value.meshChannel }
        val fallbackGroupKey = android.util.Base64.encodeToString(
            java.security.MessageDigest.getInstance("SHA-256").digest(rawPass.toByteArray(Charsets.UTF_8)),
            android.util.Base64.NO_WRAP
        )
        val groupKey = _uiState.value.meshGroups.firstOrNull()?.groupKeyBase64 ?: fallbackGroupKey
        voiceCallController.establishGroupVoiceSession(callId, groupKey)
    } else {
        val peerPub = prefs.getPeerPublicKey(targetId).orEmpty()
        if (myPriv.isNotBlank() && peerPub.isNotBlank()) {
            voiceCallController.establishPeerVoiceSession(callId, myPriv, peerPub)
        } else {
            ConnectionDoctor.logEvent(
                ConnectionDoctor.Transport.CALL,
                "CALL_KEY_EXCHANGE_REQUESTED",
                "Call to ${ConnectionDoctor.redactId(targetId)} missing peer key; requesting KEY_ANNOUNCE"
            )
            announcePublicKey(force = true)
            requestPeerPublicKey(targetId)
        }
        conferenceAudioMixer.addOrUpdatePeer(targetId, node.callsign)
    }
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
            it.copy(dmSecurityErrorBanner = "Call signaling has no active link (peer offline or radios disabled)")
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
            callId,
            node.callsign
        )
    }
    offGridBleEngine.updateCallStateBeacon(
        com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_RINGING_OUTGOING,
        targetId
    )
    _uiState.update {
        it.copy(
            callState = com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING,
            remoteCallerId = targetId,
            remoteCallerName = node.callsign,
            activeCallTargetId = targetId,
            activePrivateCallNode = node,
            isPrivateCallActive = true,
            callAckConfirmed = false,
            selectedTabIndex = 2
        )
    }

    sendCallControlBurst(type = "CALL_RING", targetNodeId = targetId, payload = "RING", repeatCount = 2, spacingMs = 120L)
    ringSignalRepeatJob?.cancel()
    ringSignalRepeatJob = viewModelScope.launch(Dispatchers.IO) {
        while (isActive && _uiState.value.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING) {
            delay(2000L)
            if (isActive && _uiState.value.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING) {
                sendCallControlBurst(type = "CALL_RING", targetNodeId = targetId, payload = "RING", repeatCount = 1, spacingMs = 120L)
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
    offGridBleEngine.clearPendingBleVoiceQueue()
    pulseMeshWebServer.notifyCallSignal(type, state.localNodeId, state.operatorCallsign, targetNodeId, payload)
    viewModelScope.launch(Dispatchers.IO) {
        repeat(repeatCount) { idx ->
            val rawPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = "c_${System.currentTimeMillis() % 100000}_${idx}_${Random.nextInt(10, 99)}",
                srcNodeId = state.localNodeId,
                srcCallsign = state.operatorCallsign.take(12),
                dstNodeId = targetNodeId,
                type = type,
                payload = payload,
                ttl = 7,
                hops = 0,
                senderPubKey = prefs.ecPublicKey,
                srcUsername = state.claimedUsername,
                dstUsername = directPeerUsername
            )
            val pkt = if (prefs.ecPrivateKey.isNotBlank() &&
                com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.isCriticalSignedType(rawPkt.type)
            ) {
                com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.signPacketHeader(rawPkt, prefs.ecPrivateKey)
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
    val uniqueTargets = selectedPeers
        .filter { !it.isSelf && it.id.isNotBlank() }
        .distinctBy { normalizeId(it.id) }
    if (uniqueTargets.isEmpty()) {
        startGroupMeshCall()
        return
    }
    if (uniqueTargets.size == 1) {
        startDuplexCall(uniqueTargets.first())
        return
    }

    val label = uniqueTargets.take(3).joinToString(", ") { it.callsign } +
        if (uniqueTargets.size > 3) " +${uniqueTargets.size - 3}" else ""
    val participantNames = uniqueTargets.map { it.callsign }
    val groupCallId = "gcall_${System.currentTimeMillis()}"

    lastCallEndedMs = 0L
    lastEndedPeerNormId = null
    callAcceptConfirmedByPeer = false
    val initialRoute = audioRouteManager.applyCallStartDefaultRoute()
    selectAudioRoute(initialRoute)
    tacticalCallService.startOutgoingCall("ALL", "Group Call ($label)", participants = participantNames)
    escalateCallLinkToHighSpeedWifi(uniqueTargets.first().id)
    conferenceAudioMixer.clear()
    uniqueTargets.forEach { conferenceAudioMixer.addOrUpdatePeer(it.id, it.callsign) }

    val rawPass = _uiState.value.meshPassphrase.ifBlank { _uiState.value.meshChannel }
    val fallbackGroupKey = android.util.Base64.encodeToString(
        java.security.MessageDigest.getInstance("SHA-256").digest(rawPass.toByteArray(Charsets.UTF_8)),
        android.util.Base64.NO_WRAP
    )
    val gKey = _uiState.value.meshGroups.firstOrNull()?.groupKeyBase64 ?: fallbackGroupKey
    voiceCallController.establishGroupVoiceSession(groupCallId, gKey)

    _uiState.update {
        it.copy(
            callState = com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING,
            remoteCallerId = "ALL",
            remoteCallerName = "Group Call ($label)",
            activeCallTargetId = "ALL",
            activePrivateCallNode = null,
            isPrivateCallActive = true,
            callAckConfirmed = false,
            selectedTabIndex = 2
        )
    }

    val invitePayload = org.json.JSONObject().apply {
        put("callId", groupCallId)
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
        while (isActive && _uiState.value.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING) {
            delay(2200L)
            if (isActive && _uiState.value.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING) {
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

internal fun MeshViewModel.endDuplexCallImpl(
    
) {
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
    lastCallEndedMs = System.currentTimeMillis()
    lastEndedPeerNormId = if (!targetId.equals("ALL", ignoreCase = true)) normalizeId(targetId) else null
    ringSignalRepeatJob?.cancel()
    ringSignalRepeatJob = null
    acceptSignalRetryJob?.cancel()
    acceptSignalRetryJob = null
    callAcceptConfirmedByPeer = false
    notificationManager.clearCallNotification()
    offGridBleEngine.updateCallStateBeacon(
        com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_CALL_ENDED,
        targetId
    )

    val vmResult = if (tacticalCallService.callState.value.isRecordingVoicemail) {
        tacticalCallService.finishVoicemailAndEndCall()
    } else {
        tacticalCallService.endCall(isUserBusy = false)
        null
    }
    voiceCallController.clearSession()
    voiceTransportEngine.stopCall()
    conferenceAudioMixer.clear()
    audioRouteManager.clearCallAudioMode()
    runCatching { com.kostadinosk.pulsemesh.voice.PulseMeshTelecomConnectionService.markCallEnded() }
    syncBackgroundRelayService()

    _uiState.update {
        it.copy(
            callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE,
            remoteCallerId = "",
            remoteCallerName = "",
            activeCallTargetId = "ALL",
            activeSpeakingBanner = "",
            activePrivateCallNode = null,
            isPrivateCallActive = false,
            incomingPrivateCall = null,
            callAckConfirmed = false
        )
    }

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
            it.copy(pttStatus = "VOICEMAIL SENT TO $vmPeerName")
        }
    } else {
        sendCallControlBurst(type = "CALL_END", targetNodeId = targetId, payload = "ENDED", repeatCount = 3, spacingMs = 150L)
    }
    triggerHaptic(40)
}
