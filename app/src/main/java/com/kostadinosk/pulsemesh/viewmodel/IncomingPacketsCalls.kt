// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import android.os.Build
import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.crypto.CallForm
import com.kostadinosk.pulsemesh.crypto.CallWords
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.CallSignalingState
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The Lite edition has no calls and no walkie-talkie. Its tests run the same code as those of Full. */
private fun isWithoutCalls(): Boolean {
    val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true) ||
        Build.MODEL.contains("robolectric", ignoreCase = true)
    return !isRobolectric && !com.kostadinosk.pulsemesh.BuildConfig.IS_FULL_FLAVOR
}

/**
 * Handles `"VOICE", "VOICE_STREAM", "VOICE_PTT", "CALL_AUDIO"`: open sound, which never changes the state of a call.
 * Sealed frames for this phone do not come here (see [takeSealedFrame]); those for others were passed on already.
 */
internal fun MeshViewModel.handleVoice(c: IncomingPacketContext): Boolean {
    with(c) {
        if (isWithoutCalls() || packet.type == "CALL_AUDIO" || !mayPlayOpenVoice(packet.dstNodeId)) return false
        val inPostHangupWindow = (System.currentTimeMillis() - lastCallEndedMs) < 2_500L &&
            (lastEndedPeerNormId == null || lastEndedPeerNormId == normSrc)
        // Residual trailing voice frames from the call we just hung up
        if (!isCallRunning() && inPostHangupWindow) return false

        val isCallPacket = isInCallNow()
        val jsonVoiceSeq = extractVoiceSeqFromPacketId(packet.packetId)
        if (jsonVoiceSeq != null && !shouldAcceptVoiceFrame(packet.srcNodeId, jsonVoiceSeq)) {
            return false
        }
        if (packet.payload.isNotBlank()) {
            runCatching {
                audioService.playAudioBase64(packet.payload, isCallAudio = isCallPacket, sourceId = canonicalSrcId.takeIf { isCallPacket })
                if (isCallPacket) {
                    tacticalCallService.recordIncomingFramePlayed()
                }
            }
            if (isToEveryone(packet.dstNodeId)) {
                val vSeq = webVoiceSeqCounter.incrementAndGet()
                latestWebVoiceFrame = Triple(vSeq, canonicalSrcId to effectiveCallsign, packet.payload)
                pulseMeshWebServer.notifyVoiceFrame(canonicalSrcId, effectiveCallsign, packet.payload)
            }
        }
        val speakerLabel = say("SPEAKING: $effectiveCallsign (Hop ${packet.hops})", "ΜΙΛΑ: $effectiveCallsign (άλμα ${packet.hops})")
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

/** Handles `"CALL_RING", "CALL_INVITE", "GROUP_CALL_INVITE"`. Returns false when nothing changed (no web-state notify). */
internal fun MeshViewModel.handleCallRing(c: IncomingPacketContext): Boolean {
    val packet = c.packet
    val isForMe = normalizeId(packet.dstNodeId) == c.normSelf
    val isForAll = isToEveryone(packet.dstNodeId)
    // An invitation to a group call has JSON as its text and is always open.
    val words = if (packet.type == "CALL_RING") CallWords.parse(packet.payload) else null
    if (isUnsignedGroupInvite(packet) && !(isForMe && mayRingUnsigned(c.identityId))) return false
    if (isWithoutCalls()) {
        if (isForMe) {
            sendCallControlBurst(
                type = "CALL_DECLINE",
                targetNodeId = c.fallbackCallNode.id,
                payload = if (words == null) "DECLINE" else CallWords.other("DECLINE", words.form, words.callId),
                repeatCount = 2,
                spacingMs = 90L
            )
        }
        return false
    }
    ConnectionDoctor.record("CALL", "RING_RECEIVED", "Ring from ${ConnectionDoctor.redactId(c.normSrc)} via ${c.resolvedTransport}")
    if (!isForMe && !isForAll) {
        ConnectionDoctor.record("CALL", "RING_IGNORED_NOT_FOR_US", "Ring addressed to ${ConnectionDoctor.redactId(normalizeId(packet.dstNodeId))}")
        return false
    }
    return when {
        // The state byte of a Bluetooth beacon is not signed, so it never rings.
        packet.packetId.startsWith("cafe_call_") -> false
        packet.type != "CALL_RING" -> onOpenRing(c)
        words == null -> false
        words.form == CallForm.PHONE || words.form == CallForm.WEB -> words.word == "RING" && onContactRing(c, words)
        isForAll -> onOpenRing(c)
        else -> {
            if (words.form == CallForm.OLD) declineOldPhone(c)
            false
        }
    }
}

/**
 * An unsigned invitation of 2.4.9 is not taken in the name of a contact who was verified or whose key is in question,
 * nor of one who has 2.5.0, which signs.
 */
private fun MeshViewModel.mayRingUnsigned(id: String): Boolean = !hasKeyWarning(id) && !prefs.isPeerExplicitlyVerified(id) &&
    prefs.getPeerPublicKey(id)?.let { prefs.knowsEncryptedCalls(it) } != true

private fun MeshViewModel.isInCooldown(normSrc: String): Boolean {
    // 6-second post-action anti-bounce cooldown: suppress in-flight CALL_RING
    val isOn = (System.currentTimeMillis() - lastCallEndedMs) < MeshViewModel.CALL_POST_ACTION_COOLDOWN_MS &&
        (lastEndedPeerNormId == null || lastEndedPeerNormId == normSrc)
    if (isOn) ConnectionDoctor.record("CALL", "RING_IGNORED_COOLDOWN", "Ring from ${ConnectionDoctor.redactId(normSrc)} ignored: a call ended moments ago")
    return isOn
}

/** Someone calls everyone near, or picked this phone for a group call. */
private fun MeshViewModel.onOpenRing(c: IncomingPacketContext): Boolean {
    val session = callSession
    if (session != null && isInCallNow()) {
        val isInviter = !session.isPrivate && !session.isCaller && normalizeId(session.peerId) == c.normSrc
        // Still ringing because the first answer was lost
        if (isInviter) {
            sendCallControlBurst(type = "CALL_ACCEPT", targetNodeId = c.fallbackCallNode.id, payload = session.acceptText(), repeatCount = 2, spacingMs = 100L)
        }
        return false
    }
    if (isCallRunning()) {
        ConnectionDoctor.record("CALL", "RING_IGNORED_BUSY", "Ring ignored: already in state ${_uiState.value.callState}")
        return false
    }
    if (isInCooldown(c.normSrc)) return false
    ringFor(c, CallSession.open(c.identityId), "${c.fallbackCallNode.callsign} (Group Call)")
    return true
}

/** A ring with a key for this call, or from the web app. Its signature names this phone's key and the call. */
private fun MeshViewModel.onContactRing(c: IncomingPacketContext, words: CallWords): Boolean {
    val packet = c.packet
    val key = prefs.getPeerPublicKey(c.identityId) ?: return false
    if (packet.timestamp <= 0L || !SignedMeshPacketGuard.verifyPacketHeader(packet, key)) return false
    prefs.setKnowsEncryptedCalls(key)
    if (words.to != CallWords.idOfKey(prefs.ecPublicKey)) {
        ConnectionDoctor.record("CALL", "RING_FOR_ANOTHER_KEY", "Ring from ${ConnectionDoctor.redactId(c.normSrc)} is not for this phone's key")
        if (normalizeId(packet.dstNodeId) == c.normSelf) declineForKey(c, words)
        return false
    }
    val session = callSession
    val isSamePerson = session != null && session.isPrivate && session.peerKey == key
    if (session != null && isSamePerson && words.callId == session.callId) {
        if (session.isCaller || words.key != session.peerCallKey) return false
        session.notePeerSigned(packet.timestamp)
        // Still ringing because the first answer was lost
        if (isInCallNow()) {
            sendCallControlBurst(type = "CALL_ACCEPT", targetNodeId = c.fallbackCallNode.id, payload = session.acceptText(), repeatCount = 2, spacingMs = 100L)
        }
        return false
    }
    if (isCallRunning() && !isSamePerson) {
        sendCallControlBurst(
            type = "CALL_BUSY", targetNodeId = c.fallbackCallNode.id, payload = CallWords.other("BUSY", words.form, words.callId),
            repeatCount = 2, spacingMs = 90L
        )
        return false
    }
    if (voiceCallController.isFinished(words.callId)) return false
    if (hasKeyWarning(c.identityId)) {
        showCallNotice(CallTexts.keyChanged(_uiState.value.appLanguage, c.fallbackCallNode.callsign))
        declineForKey(c, words)
        return false
    }
    val next = CallSession.fromContact(words, c.identityId, key, packet.timestamp)
    if (session == null) {
        if (isInCooldown(c.normSrc)) return false
        ringFor(c, next, c.fallbackCallNode.callsign)
        return true
    }
    if (isRingingOut()) {
        // Both call at once. The smaller ID stays the caller. This phone just called that person, so it answers by itself.
        if (CallWords.idOfKey(prefs.ecPublicKey) < CallWords.idOfKey(key)) return false
        replaceCall(next)
        acceptDuplexCallImpl(withoutTap = c.fallbackCallNode)
        return true
    }
    // The contact's app started again, or they hung up and that got lost. An older ring is a copy that someone kept.
    if (packet.timestamp <= session.peerSignedAtMs) return false
    replaceCall(next)
    if (isInCallNow()) acceptDuplexCallImpl(withoutTap = c.fallbackCallNode) else refreshCallPrivacy()
    return true
}

private fun MeshViewModel.ringFor(c: IncomingPacketContext, session: CallSession, displayName: String) {
    val caller = c.fallbackCallNode
    // From here on the walkie-talkie sends nothing. A button that is still held may not look live.
    if (session.isPrivate && _uiState.value.isPttPressed) stopPtt()
    voiceCallController.begin(session)
    currentCallStartedMs = System.currentTimeMillis()
    tacticalCallService.startIncomingCall(caller.id, displayName, c.state.isSpokenCallerIdEnabled)
    // WhatsApp-style CALL_RINGING receipt so caller transitions "Calling..." -> "Ringing..."
    sendCallControlBurst(type = "CALL_RINGING", targetNodeId = caller.id, payload = session.text("RINGING"), repeatCount = 2, spacingMs = 100L)
    notificationManager.showIncomingCallNotification(
        callerNodeId = caller.id,
        callerCallsign = displayName,
        transportLabel = if (autoHotspotNegotiator.hasHighSpeedLink() || _uiState.value.isInternetEnabled) "Wi-Fi / Internet" else "BLE Off-Grid Mesh"
    )
    _uiState.update {
        it.copy(
            nodes = c.updatedNodes,
            activePeerCount = c.peerCount,
            callState = CallSignalingState.RINGING_INCOMING,
            remoteCallerId = caller.id,
            remoteCallerName = displayName,
            activeCallTargetId = if (session.isPrivate) caller.id else "ALL",
            incomingPrivateCall = caller,
            selectedTabIndex = 2
        )
    }
    refreshCallPrivacy()
    triggerHaptic(120)
}

/** Handles `"CALL_RINGING"`. */
internal fun MeshViewModel.handleCallRinging(c: IncomingPacketContext): Boolean {
    if (!isRingingOut() || wordsForThisCall(c.packet) == null) return false
    ConnectionDoctor.record(
        "CALL", "RINGING_RECEIVED",
        "Other phone is ringing: ${System.currentTimeMillis() - currentCallStartedMs} ms after we dialled, via ${c.resolvedTransport}"
    )
    tacticalCallService.markRemoteRingingConfirmed()
    return true
}

/** Handles `"CALL_BUSY"`. */
internal fun MeshViewModel.handleCallBusy(c: IncomingPacketContext): Boolean {
    if (!isRingingOut() || wordsForThisCall(c.packet) == null) return false
    val who = c.fallbackCallNode
    recordCallEventInChat(
        peerNodeId = who.id,
        peerCallsign = who.callsign,
        summary = "Busy - ${who.callsign} is on another call",
        isOutgoing = true
    )
    resetCall(isUserBusy = true)
    _uiState.update { it.copy(pttStatus = say("${who.callsign} is busy on another call", "Ο ${who.callsign} μιλάει σε άλλη κλήση")) }
    return true
}

/** Handles `"CALL_ACCEPT"`. Returns false when nothing changed (no web-state notify). */
internal fun MeshViewModel.handleCallAccept(c: IncomingPacketContext): Boolean {
    val session = callSession?.takeIf { it.isCaller } ?: return false
    val words = wordsForThisCall(c.packet) ?: return false
    ConnectionDoctor.record("CALL", "ACCEPT_RECEIVED", "Accept from ${ConnectionDoctor.redactId(c.normSrc)} via ${c.resolvedTransport}, our state ${_uiState.value.callState}")
    if (isInCallNow()) {
        // The answer again: the callee has not seen the ACK. It names the key that counts, so a second phone of the
        // same contact learns that it was not taken.
        val now = System.currentTimeMillis()
        if (now - lastCallAcceptAckSentMs >= 380L) {
            lastCallAcceptAckSentMs = now
            sendCallControlBurst(type = "CALL_ACCEPT_ACK", targetNodeId = c.fallbackCallNode.id, payload = session.ackText(), repeatCount = 2, spacingMs = 100L)
        }
        return false
    }
    // Strictly require RINGING_OUTGOING state so an in-flight or stale CALL_ACCEPT after hanging up never re-enters a call
    if (!isRingingOut()) return false
    // Their key became unchecked while it rang: no keys are made and no sound leaves.
    if (session.isPrivate && isSendingPaused(session.peerId)) {
        endCallWithNotice(CallTexts.keyChanged(_uiState.value.appLanguage, c.fallbackCallNode.callsign))
        return true
    }
    if (session.isPrivate) {
        when (words.form) {
            CallForm.PHONE -> {
                if (words.to != CallWords.idOfKey(prefs.ecPublicKey)) return false
                if (!session.agree(prefs.ecPrivateKey, prefs.ecPublicKey, words.key)) {
                    endCallWithNotice(CallTexts.notConnected(_uiState.value.appLanguage))
                    return true
                }
            }
            CallForm.WEB -> if (words.to == CallWords.idOfKey(prefs.ecPublicKey)) session.becomeWeb() else return false
            // 2.4.9 has no key for the call. It is never answered with open sound.
            else -> {
                endCallWithNotice(CallTexts.oldPhone(_uiState.value.appLanguage, c.fallbackCallNode.callsign))
                noteOldPhone(c.fallbackCallNode, isOutgoing = true)
                return true
            }
        }
    }
    connectAsCaller(session, c)
    return true
}

/** The other side answered and [session] says how: sealed frames, WebRTC or open. */
internal fun MeshViewModel.connectAsCaller(session: CallSession, c: IncomingPacketContext) {
    val answerer = c.fallbackCallNode
    ringSignalRepeatJob?.cancel()
    ringSignalRepeatJob = null
    acceptSignalRetryJob?.cancel()
    acceptSignalRetryJob = null
    callAcceptConfirmedByPeer = true
    lastCallAcceptAckSentMs = System.currentTimeMillis()
    val targetId = if (session.isPrivate) answerer.id else "ALL"
    offGridBleEngine.updateCallStateBeacon(OffGridBleMeshEngine.CALL_STATE_BYTE_IN_CALL_ACTIVE, targetId)
    tacticalCallService.acceptCall(startMicDelayMs = 0L)
    tacticalCallService.markCallAcceptAcked()
    notificationManager.clearCallNotification()
    _uiState.update {
        it.copy(
            nodes = c.updatedNodes,
            activePeerCount = c.peerCount,
            callState = CallSignalingState.IN_CALL_ACTIVE,
            remoteCallerId = targetId,
            remoteCallerName = if (session.isPrivate) answerer.callsign else "Group Mesh Call (All Peers)",
            activeCallTargetId = targetId,
            isPrivateCallActive = true,
            activePrivateCallNode = answerer,
            incomingPrivateCall = null,
            callAckConfirmed = true,
            selectedTabIndex = 2
        )
    }
    // 3-way handshake: the callee learns that the caller connected
    sendCallControlBurst(type = "CALL_ACCEPT_ACK", targetNodeId = answerer.id, payload = session.ackText(), repeatCount = 2, spacingMs = 110L)
    onCallConnected(session)
    triggerHaptic(80)
}

/** Handles `"CALL_ACCEPT_ACK"`. */
internal fun MeshViewModel.handleCallAcceptAck(c: IncomingPacketContext): Boolean {
    val session = callSession?.takeIf { !it.isCaller && isInCallNow() } ?: return false
    val words = wordsForThisCall(c.packet) ?: return false
    if (session.kind == CallKind.CONTACT && words.key != CallWords.hashOfKey(session.myCallKey)) {
        ConnectionDoctor.record("CALL", "ANSWERED_ELSEWHERE", "The caller took the answer of another phone")
        noteCallEnded(session.peerId)
        resetCall()
        return true
    }
    _uiState.update { it.copy(nodes = c.updatedNodes, activePeerCount = c.peerCount) }
    confirmCallHandshake()
    return true
}

/** Handles `"CALL_DECLINE"`. */
internal fun MeshViewModel.handleCallDecline(c: IncomingPacketContext): Boolean {
    val words = wordsForThisCall(c.packet) ?: return false
    if (words.reason == "KEY") {
        // They have another key of this phone than the one it uses now, or a warning about it.
        val lang = _uiState.value.appLanguage
        val name = c.fallbackCallNode.callsign
        noteCallEnded(c.identityId)
        resetCall()
        announcePublicKey(force = true)
        showCallNotice(if (hasKeyWarning(c.identityId)) CallTexts.keyChanged(lang, name) else CallTexts.noKey(lang, name))
        return true
    }
    endedByPeer(c)
    triggerHaptic(60)
    return true
}

/** Handles `"CALL_END"`. */
internal fun MeshViewModel.handleCallEnd(c: IncomingPacketContext): Boolean {
    if (wordsForThisCall(c.packet) == null) return false
    ConnectionDoctor.record(
        "CALL", "END_RECEIVED",
        "Hang-up from ${ConnectionDoctor.redactId(c.normSrc)} via ${c.resolvedTransport}, our state ${_uiState.value.callState}, ${System.currentTimeMillis() - currentCallStartedMs} ms into this call"
    )
    endedByPeer(c)
    triggerHaptic(40)
    return true
}

private fun MeshViewModel.endedByPeer(c: IncomingPacketContext) {
    val cur = _uiState.value
    // Voicemail only if the call was still ringing out. If it was taken and then ended, it just ends.
    val offersVoicemail = isRingingOut() && !isInCallNow()
    val peerId = cur.activePrivateCallNode?.id ?: cur.remoteCallerId.ifBlank { c.fallbackCallNode.id }
    val peerName = cur.activePrivateCallNode?.callsign ?: cur.remoteCallerName.ifBlank { c.fallbackCallNode.callsign }
    noteCallEnded(c.identityId)
    resetCall(stopService = !offersVoicemail)
    if (offersVoicemail) {
        tacticalCallService.enterVoicemailRecordingMode(
            peerId = peerId,
            peerCallsign = peerName,
            promptBanner = say("RECIPIENT HUNG UP — SPEAK YOUR MESSAGE, THEN TAP HANG UP TO SEND", "Ο ΠΑΡΑΛΗΠΤΗΣ ΕΚΛΕΙΣΕ: ΠΕΙΤΕ ΤΟ ΜΗΝΥΜΑ ΚΑΙ ΠΑΤΗΣΤΕ ΤΕΡΜΑΤΙΣΜΟ ΓΙΑ ΑΠΟΣΤΟΛΗ"),
            spokenPrompt = "The recipient hung up. Please say what you want to send, then press hang up."
        )
    }
    _uiState.update { it.copy(nodes = c.updatedNodes, activePeerCount = c.peerCount) }
}

/** Handles `"WEBRTC_SIGNAL"`. */
internal fun MeshViewModel.handleWebrtcSignal(c: IncomingPacketContext): Boolean {
    takeWebRtcSignal(c)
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
