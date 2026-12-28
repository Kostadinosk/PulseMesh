// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import android.util.Base64
import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.crypto.CallCrypto
import com.kostadinosk.pulsemesh.crypto.CallForm
import com.kostadinosk.pulsemesh.crypto.CallWords
import com.kostadinosk.pulsemesh.model.CallKind
import com.kostadinosk.pulsemesh.model.CallTexts
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.model.callPrivacyOf
import com.kostadinosk.pulsemesh.service.CallSignalingState
import com.kostadinosk.pulsemesh.service.CompactMeshProtocol
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.TacticalAudioService
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.viewmodel.controllers.CallSession
import com.kostadinosk.pulsemesh.voice.PulseMeshTelecomConnectionService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

/*
 * What may enter and leave this phone during a call. The rule: in a call with a contact there is no sound without the
 * keys of that call, and only the contact's own signature can start, answer or end it.
 */

/** How long a connected call may stay without a frame that opens, and how long WebRTC may take. */
private const val SOUND_CHECK_SECONDS = 12
private const val WEB_CHECK_SECONDS = 20
private const val OLD_PHONE_NOTE_EVERY_MS = 60_000L

internal val MeshViewModel.callSession: CallSession? get() = voiceCallController.session

internal fun isToEveryone(dst: String): Boolean =
    dst.isBlank() || dst.equals("ALL", ignoreCase = true) || dst.equals("BROADCAST", ignoreCase = true)

/** Ringing or connected. */
internal fun MeshViewModel.isCallRunning(): Boolean = callSession != null ||
    _uiState.value.callState != CallSignalingState.IDLE ||
    tacticalCallService.callState.value.signalingState != CallSignalingState.IDLE

internal fun MeshViewModel.isRingingOut(): Boolean = _uiState.value.callState == CallSignalingState.RINGING_OUTGOING ||
    tacticalCallService.callState.value.signalingState == CallSignalingState.RINGING_OUTGOING

internal fun MeshViewModel.isInCallNow(): Boolean = _uiState.value.callState == CallSignalingState.IN_CALL_ACTIVE ||
    tacticalCallService.callState.value.signalingState == CallSignalingState.IN_CALL_ACTIVE

// ---- Texts and labels ----

/** Says why there is no call, in the chat and on the calls page. */
internal fun MeshViewModel.showCallNotice(text: String) =
    _uiState.update { it.copy(callNotice = text, dmSecurityErrorBanner = text, pttStatus = text) }

internal fun MeshViewModel.callPrivacy() = callPrivacyOf(
    callSession?.kind, callSession?.keys != null, isWebRtcConnected(), _uiState.value.isInternetEnabled
)

/** Shows the label that fits the call as it is now. */
internal fun MeshViewModel.refreshCallPrivacy() {
    val privacy = callPrivacy()
    val id = voiceCallController.currentCallId()
    _uiState.update { it.copy(unifiedCallState = it.unifiedCallState.copy(callId = id, privacy = privacy)) }
}

private fun MeshViewModel.isWebRtcConnected() =
    voiceTransportEngine.stats.value.iceState.uppercase().let { it == "CONNECTED" || it == "COMPLETED" }

// ---- Beginning and end ----

/** Null, and the user is told why, if this contact cannot be called with encryption. */
internal fun MeshViewModel.newContactCall(targetId: String, name: String): CallSession? {
    val lang = _uiState.value.appLanguage
    val id = fullIdOf(targetId)
    val key = prefs.getPeerPublicKey(id)
    val why = when {
        rowOf(id)?.transports?.contains("WEB PORTAL") == true -> CallTexts.guest(lang)
        hasKeyWarning(id) -> CallTexts.keyChanged(lang, name)
        key == null -> {
            announcePublicKey(force = true)
            requestPeerPublicKey(targetId)
            CallTexts.noKey(lang, name)
        }
        else -> return CallSession.toContact(id, key)
    }
    ConnectionDoctor.record("CALL", "CALL_NOT_STARTED", "Call to ${ConnectionDoctor.redactId(targetId)}: no usable key")
    showCallNotice(why)
    triggerHaptic(30)
    return null
}

/**
 * Forgets the call and its keys on every end of it. [stopService] is false where the call service goes on by itself,
 * to record a message.
 */
internal fun MeshViewModel.resetCall(
    beacon: Int = OffGridBleMeshEngine.CALL_STATE_BYTE_IDLE,
    beaconTarget: String = "ALL",
    isUserBusy: Boolean = false,
    stopService: Boolean = true
) {
    voiceCallController.clearSession()
    ringSignalRepeatJob?.cancel()
    ringSignalRepeatJob = null
    acceptSignalRetryJob?.cancel()
    acceptSignalRetryJob = null
    callAcceptConfirmedByPeer = false
    notificationManager.clearCallNotification()
    offGridBleEngine.updateCallStateBeacon(beacon, beaconTarget)
    if (stopService) {
        tacticalCallService.endCall(isUserBusy = isUserBusy)
        audioRouteManager.clearCallAudioMode()
        runCatching { PulseMeshTelecomConnectionService.markCallEnded() }
    }
    voiceTransportEngine.stopCall()
    conferenceAudioMixer.clear()
    _uiState.update {
        it.copy(
            callState = CallSignalingState.IDLE,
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
    refreshCallPrivacy()
    syncBackgroundRelayService()
}

/** [next] takes the place of the running call. Nothing of the old one goes on: no microphone, no WebRTC connection. */
internal fun MeshViewModel.replaceCall(next: CallSession) {
    voiceTransportEngine.stopCall()
    tacticalCallService.stopMediaOfReplacedCall()
    voiceCallController.begin(next)
}

internal fun MeshViewModel.noteCallEnded(peerId: String?) {
    lastCallEndedMs = System.currentTimeMillis()
    lastEndedPeerNormId = peerId?.takeUnless(::isToEveryone)?.let(::normalizeId)
}

/** Nobody answered. The other phone is told, so that it stops ringing; the call service goes on with a voice message. */
internal fun MeshViewModel.onCallUnanswered() {
    val session = callSession
    resetCall(stopService = false)
    if (session != null && session.isPrivate) {
        sendCallControlBurst(
            type = "CALL_END", targetNodeId = prefs.peerIds.uiIdOf(session.peerId), payload = session.text("END"), repeatCount = 3, spacingMs = 150L
        )
    }
}

/** Ends the call from this side because it cannot be, or stay, encrypted. */
internal fun MeshViewModel.endCallWithNotice(text: String) {
    val session = callSession
    noteCallEnded(session?.peerId)
    val target = session?.peerId?.let(prefs.peerIds::uiIdOf)
    val end = session?.text("END")
    resetCall()
    if (!target.isNullOrBlank() && end != null) {
        sendCallControlBurst(type = "CALL_END", targetNodeId = target, payload = end, repeatCount = 3, spacingMs = 150L)
    }
    showCallNotice(text)
}

/** The keys exist, or WebRTC takes over: opens the microphone if sound can be sent, and checks that it gets through. */
internal fun MeshViewModel.onCallConnected(session: CallSession, isTakenUpAgain: Boolean = false) {
    refreshCallPrivacy()
    when (session.kind) {
        CallKind.OPEN_GROUP -> Unit
        CallKind.WEB -> {
            tacticalCallService.markConnecting()
            voiceCallController.checkJob = viewModelScope.launch {
                delay(WEB_CHECK_SECONDS * 1000L)
                if (callSession === session && !isWebRtcConnected()) endCallWithNotice(CallTexts.notConnected(_uiState.value.appLanguage))
            }
        }
        CallKind.CONTACT -> {
            // A call that was taken up again goes on without a new start of the call service.
            if (isTakenUpAgain) tacticalCallService.onAppForegrounded()
            voiceCallController.checkJob = viewModelScope.launch {
                // Both phones send frames without sound at first, so that each learns whether the other can be heard.
                repeat(SOUND_CHECK_SECONDS) {
                    if (callSession !== session) return@launch
                    session.keys?.seal(ByteArray(0))?.let { sendSealedFrame(session, it) }
                    delay(1000L)
                }
                if (callSession === session && !session.hasHeard) {
                    ConnectionDoctor.record("CALL", "NO_SOUND", "No frame of this call arrived in $SOUND_CHECK_SECONDS s")
                    endCallWithNotice(CallTexts.noSound(_uiState.value.appLanguage))
                }
            }
        }
    }
}

// ---- Sound that leaves ----

/** The microphone of the call may be open only while its sound would be sent. */
internal fun MeshViewModel.mayCaptureCallAudio(): Boolean = when (callSession?.kind) {
    CallKind.OPEN_GROUP -> true
    CallKind.CONTACT -> callSession?.keys != null
    else -> false
}

/** One frame from the microphone of the call. */
internal fun MeshViewModel.sendCallAudioFrame(adpcm: ByteArray) {
    val session = callSession ?: return
    when (session.kind) {
        CallKind.OPEN_GROUP -> sendVoiceStreamBase64("ADPCM8K:" + Base64.encodeToString(adpcm, Base64.NO_WRAP))
        CallKind.CONTACT -> {
            val keys = session.keys ?: return
            val frame = keys.seal(adpcm)
            if (frame == null) {
                if (keys.isUsedUp) viewModelScope.launch { if (callSession === session) endCallWithNotice(CallTexts.notConnected(_uiState.value.appLanguage)) }
                return
            }
            sendSealedFrame(session, frame)
        }
        CallKind.WEB -> return
    }
    noteVoiceSent("TX VOICE (${adpcm.size}B 8kHz IMA-ADPCM)")
}

internal fun MeshViewModel.noteVoiceSent(status: String) = _uiState.update {
    it.copy(txAudioCount = it.txAudioCount + 1, pttStatus = status, voiceHopStep = "TX VOICE #${it.txAudioCount + 1}")
}

private fun MeshViewModel.sendSealedFrame(session: CallSession, frame: ByteArray) =
    sendSealedPacket(CallCrypto.framePacket(session.callId, frame, _uiState.value.localNodeId, session.peerId, session.isCaller))

/** The same sealed bytes on every link. Not to the relay inbox, which stores, and not to guests of the hotspot. */
internal fun MeshViewModel.sendSealedPacket(packet: WireMeshPacket) {
    autoHotspotNegotiator.sendBinaryVoiceUdpPacket(
        CompactMeshProtocol.encodeCompact(packet), jsonTcpFallback = CompactMeshProtocol.toCanonicalJson(packet)
    )
    if (_uiState.value.isInternetEnabled) meshNetworkService.broadcastAudioPacket(packet)
    if (!autoHotspotNegotiator.hasActiveVoiceDeliveryPath() || offGridBleEngine.hasActiveL2capChannel()) {
        offGridBleEngine.sendVoiceFrameIfBleIdle(packet.copy(ttl = packet.ttl.coerceAtLeast(2)))
    }
}

/** The walkie-talkie and group calls: for everyone, never for one person. Nothing during a call with a contact. */
internal fun MeshViewModel.sendOpenVoice(base64Audio: String, packetType: String) {
    if (base64Audio.isBlank() || voiceCallController.isPrivateCall()) return
    val state = _uiState.value
    val seq = audioFrameSeqCounter.incrementAndGet() and 0xFFFF
    sendVoiceAudioPacket(
        WireMeshPacket(
            packetId = "vs_${normalizeId(state.localNodeId)}_${seq}_${System.currentTimeMillis() and 0xFFFF}",
            srcNodeId = state.localNodeId,
            srcCallsign = state.operatorCallsign,
            dstNodeId = "ALL",
            type = packetType,
            payload = base64Audio,
            ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
            hops = 0
        )
    )
}

/** True, and the user is told, if a call keeps the walkie-talkie from being used. */
internal fun MeshViewModel.isPttRefused(): Boolean {
    if (!isCallRunning()) return false
    showCallNotice(CallTexts.endCallFirst(_uiState.value.appLanguage))
    return true
}

// ---- Sound that arrives ----

/**
 * Takes a sealed frame that is addressed to this phone. True if nothing else may look at the packet. This comes before
 * packets are sorted out by ID: a stranger can send anything under the next ID, and must not stop the real frame by that.
 */
internal fun MeshViewModel.takeSealedFrame(packet: WireMeshPacket): Boolean {
    if (!CallCrypto.isSealedFrame(packet)) return false
    if (!PeerKeyPolicy.sameId(packet.dstNodeId, _uiState.value.localNodeId)) return isToEveryone(packet.dstNodeId)
    val session = callSession?.takeIf { it.kind == CallKind.CONTACT } ?: return true
    val keys = session.keys ?: return true
    if (!PeerKeyPolicy.sameId(packet.srcNodeId, session.peerId)) return true
    val audio = CallCrypto.frameOf(packet)?.let(keys::open) ?: return true
    if (!session.hasHeard) {
        session.hasHeard = true
        confirmCallHandshake()
    }
    if (audio.isNotEmpty()) playCallAudio { audioService.playIncomingAdpcmBytes(audio, isCallAudio = true) }
    return true
}

private fun MeshViewModel.playCallAudio(play: () -> Unit) {
    runCatching {
        play()
        tacticalCallService.recordIncomingFramePlayed()
    }
    _uiState.update { it.copy(rxAudioCount = it.rxAudioCount + 1) }
}

internal fun MeshViewModel.confirmCallHandshake() {
    callAcceptConfirmedByPeer = true
    acceptSignalRetryJob?.cancel()
    acceptSignalRetryJob = null
    tacticalCallService.markCallAcceptAcked()
    _uiState.update { it.copy(callAckConfirmed = true) }
}

/**
 * Whether open sound with this destination is played. Never during a call with a contact. Phones with 2.4.9 address
 * their sound in a group call to the one who rang, so in an open call that counts too.
 */
internal fun MeshViewModel.mayPlayOpenVoice(dst: String): Boolean {
    if (voiceCallController.isPrivateCall()) return false
    if (isToEveryone(dst)) return true
    return callSession != null && isInCallNow() && normalizeId(dst) == normalizeId(_uiState.value.localNodeId)
}

/** A binary voice frame over Wi-Fi: "PA" or "PV", which are always open. Bytes without that mark are not sound. */
internal fun MeshViewModel.onBinaryVoiceFrame(raw: ByteArray) {
    val adpcm = TacticalAudioService.unpackBinaryAdpcmVoiceFrame(raw)
    val frame = adpcm ?: TacticalAudioService.unpackBinaryVoiceFrame(raw) ?: return
    if (frame.muLawPayload.isEmpty() || !mayPlayOpenVoice(frame.dstNodeId)) return
    if (!shouldAcceptVoiceFrame(frame.srcNodeId, frame.seq)) return
    val inCall = isInCallNow()
    runCatching {
        if (adpcm != null) {
            audioService.playIncomingAdpcmBytes(frame.muLawPayload, isCallAudio = inCall, sourceId = frame.srcNodeId)
        } else {
            audioService.playIncomingMuLawBytes(frame.muLawPayload, isCallAudio = inCall, sourceId = frame.srcNodeId)
        }
        if (inCall) tacticalCallService.recordIncomingFramePlayed()
    }
    _uiState.update { it.copy(rxAudioCount = it.rxAudioCount + 1) }
}

// ---- Signals ----

/**
 * Looks at a call signal before its signature is checked, which is what costs. False if it cannot matter here, or if
 * people whose key is not known have used up what they may cost together.
 */
internal fun MeshViewModel.isCallSignalWorthChecking(packet: WireMeshPacket): Boolean {
    if (!SignedMeshPacketGuard.requiresCallSignature(packet.type) || packet.headerSig.isBlank()) return true
    val isForMe = normalizeId(packet.dstNodeId) == normalizeId(_uiState.value.localNodeId)
    if (isForMe && !packet.type.endsWith("RING") && !packet.type.endsWith("INVITE")) {
        val session = callSession ?: return false
        if (packet.type == "WEBRTC_SIGNAL") {
            if (session.kind != CallKind.WEB && !isWaitingForAnswer(session)) return false
        } else if (session.isPrivate && '|' in packet.payload && session.callId !in packet.payload) {
            return false
        }
    }
    if (prefs.getPeerPublicKey(prefs.peerIds.identify(packet.srcNodeId).id) != null) return true
    if (voiceCallController.strangers.allowFromSource("STRANGERS")) return true
    ConnectionDoctor.record("CALL", "STRANGER_SIGNALS_LIMITED", "Too many call signals from unknown sources; ${packet.type} not checked")
    return false
}

/** Signed with the key that the contact had when this call began. */
internal fun MeshViewModel.isFromCallPeer(packet: WireMeshPacket, session: CallSession): Boolean =
    session.isPrivate && SignedMeshPacketGuard.verifyPacketHeader(packet, session.peerKey)

/**
 * What an answer, decline, busy or end says about the running call. Null if it says nothing about it. A bare word is an
 * old phone, which knows no call ID, so it counts only while this phone rings it. A contact who has 2.5.0 says one only
 * to an old phone, so from them it was meant for somebody else, and counts for nothing.
 */
internal fun MeshViewModel.wordsForThisCall(packet: WireMeshPacket): CallWords? {
    val session = callSession ?: return null
    val words = CallWords.parse(packet.payload) ?: return null
    if (!session.isPrivate) {
        if (words.form != CallForm.OPEN && words.form != CallForm.OLD) return null
        // Someone who joined follows only the one who rang.
        return words.takeIf { session.isCaller || normalizeId(packet.srcNodeId) == normalizeId(session.peerId) }
    }
    val counts = when (words.form) {
        CallForm.OPEN -> false
        CallForm.OLD -> isRingingOut()
        else -> words.callId == session.callId && packet.timestamp > 0L
    }
    if (!counts || !isFromCallPeer(packet, session)) return null
    if (words.form != CallForm.OLD) prefs.setKnowsEncryptedCalls(session.peerKey)
    else if (prefs.knowsEncryptedCalls(session.peerKey)) return null
    session.notePeerSigned(packet.timestamp)
    return words
}

/** 2.4.9 rings without a key for the call. It is told no, and the user reads why in the chat. */
internal fun MeshViewModel.declineOldPhone(c: IncomingPacketContext) {
    val key = prefs.getPeerPublicKey(c.identityId) ?: return
    if (!SignedMeshPacketGuard.verifyPacketHeader(c.packet, key) || prefs.knowsEncryptedCalls(key)) return
    val who = c.fallbackCallNode
    if (voiceCallController.mayDo("decline_${c.identityId}", 2_000L)) {
        sendCallControlBurst(type = "CALL_DECLINE", targetNodeId = who.id, payload = "DECLINE", repeatCount = 2, spacingMs = 90L)
    }
    noteOldPhone(who, isOutgoing = false)
}

/** One note a minute for each contact. People without a chat share one, so that they cannot fill the list. */
internal fun MeshViewModel.noteOldPhone(who: MeshNode, isOutgoing: Boolean) {
    val isKnown = _uiState.value.conversations.any { !it.peerNodeId.isNullOrBlank() && normalizeId(it.peerNodeId) == normalizeId(who.id) }
    if (!voiceCallController.mayDo(if (isKnown) "old_${normalizeId(who.id)}" else "old_unknown", OLD_PHONE_NOTE_EVERY_MS)) return
    recordCallEventInChat(who.id, who.callsign, CallTexts.oldPhone(_uiState.value.appLanguage, who.callsign), isOutgoing)
}

/** The ring is for another key than mine, or the contact's key waits for the user: no ringing, and both are told. */
internal fun MeshViewModel.declineForKey(c: IncomingPacketContext, words: CallWords) {
    if (!voiceCallController.mayDo("key_${c.identityId}", 5_000L)) return
    sendCallControlBurst(
        type = "CALL_DECLINE", targetNodeId = c.fallbackCallNode.id,
        payload = CallWords.other("DECLINE", words.form, words.callId, "KEY"), repeatCount = 2, spacingMs = 90L
    )
    announcePublicKey(force = true)
}

private fun MeshViewModel.isWaitingForAnswer(session: CallSession) =
    session.kind == CallKind.CONTACT && session.isCaller && session.keys == null && isRingingOut()

/** Guests of the hotspot page cannot prove who they are. */
internal fun MeshViewModel.refuseGuestCall(guestId: String) {
    if (!voiceCallController.mayDo("guest", 1_000L)) return
    val state = _uiState.value
    pulseMeshWebServer.notifyCallSignal(
        "CALL_DECLINE", state.localNodeId, state.operatorCallsign, guestId, CallTexts.guest(state.appLanguage)
    )
}

// ---- WebRTC, with the web app ----

internal fun MeshViewModel.onWebRtcState(iceState: String) {
    // Only what is so now: the last word of the connection before this one can arrive late.
    val isCurrent = iceState == voiceTransportEngine.stats.value.iceState
    if (isCurrent && callSession?.kind == CallKind.WEB) {
        when (iceState.uppercase()) {
            "CONNECTED", "COMPLETED" -> tacticalCallService.markWebRtcConnected(true)
            "DISCONNECTED" -> tacticalCallService.markWebRtcConnected(false)
            // Never on with mesh frames instead.
            "FAILED" -> endCallWithNotice(CallTexts.notConnected(_uiState.value.appLanguage))
        }
    }
    refreshCallPrivacy()
}

/** The set-up of a web call: only from the contact, only for this call, and only one offer. */
internal fun MeshViewModel.takeWebRtcSignal(c: IncomingPacketContext) {
    val packet = c.packet
    val session = callSession?.takeIf { (it.kind == CallKind.WEB && isInCallNow()) || isWaitingForAnswer(it) } ?: return
    val signal = runCatching { JSONObject(packet.payload) }.getOrNull() ?: return
    if (signal.optString("callId") != session.callId || packet.timestamp <= 0L || !isFromCallPeer(packet, session)) return
    if (signal.optString("kind") == "offer") {
        if (session.hasTakenOffer) return
        // The web app sends its offer right after its answer, and either can arrive first.
        if (session.kind == CallKind.CONTACT) {
            session.becomeWeb()
            connectAsCaller(session, c)
        }
        session.hasTakenOffer = true
        startWebRtcAnswer(session, packet.payload)
        return
    }
    // A candidate can overtake the offer, and the offer itself waits for TURN credentials. The phone makes no offers,
    // so there is no answer to take.
    if (signal.optString("kind") == "ice" && !session.holdCandidate(packet.payload)) voiceTransportEngine.onRemoteSignal(packet.payload)
}

private fun MeshViewModel.startWebRtcAnswer(session: CallSession, offer: String) {
    val peer = prefs.peerIds.uiIdOf(session.peerId)
    // TURN credentials first (short timeout, STUN only on failure) so that strict networks can still connect.
    voiceCallController.webRtcStart = viewModelScope.launch {
        val ice = kotlinx.coroutines.withTimeoutOrNull(2500L) {
            runCatching { meshNetworkService.fetchTurnCredentials(allowDirectLookup = true) }.getOrDefault(emptyList())
        }.orEmpty().map { com.kostadinosk.pulsemesh.voice.IceServerConfig(it.urls, it.username, it.credential) }
        if (callSession !== session) return@launch
        ConnectionDoctor.logEvent(ConnectionDoctor.Transport.CALL, "WEBRTC_ANSWER_ICE", "servers=${ice.size} turn=${ice.any { s -> s.urls.any { it.startsWith("turn") } }}")
        voiceTransportEngine.startCall(
            callId = session.callId,
            peerNodeId = peer,
            isCaller = false,
            iceServers = ice,
            onOutboundAudio = {},
            onSignalMessage = { json ->
                if (callSession === session) {
                    sendCallControlBurst(type = "WEBRTC_SIGNAL", targetNodeId = peer, payload = json, repeatCount = 1, spacingMs = 50L)
                }
            }
        )
        voiceTransportEngine.onRemoteSignal(offer)
        session.releaseCandidates().forEach(voiceTransportEngine::onRemoteSignal)
    }
}
