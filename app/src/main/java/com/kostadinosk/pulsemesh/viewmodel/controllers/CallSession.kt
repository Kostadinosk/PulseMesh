// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel.controllers

import com.kostadinosk.pulsemesh.crypto.CallCrypto
import com.kostadinosk.pulsemesh.crypto.CallForm
import com.kostadinosk.pulsemesh.crypto.CallKeys
import com.kostadinosk.pulsemesh.crypto.CallWords
import com.kostadinosk.pulsemesh.crypto.E2eeKeyPair
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.CallKind

/** One call: who it is with, and its keys. Lives in memory only, from the ring to the end. */
class CallSession private constructor(
    val callId: String,
    kind: CallKind,
    val isCaller: Boolean,
    /** Full ID of the contact. In an open call the one who rang, or blank. */
    val peerId: String,
    /** The contact's identity key when the call began. Only its signatures count, even if another key comes meanwhile. */
    val peerKey: String,
    peerCallKey: String,
    signedAtMs: Long
) {
    companion object {
        fun toContact(peerId: String, peerKey: String) =
            CallSession(CallCrypto.newCallId(), CallKind.CONTACT, true, peerId, peerKey, "", 0L)

        fun fromContact(words: CallWords, peerId: String, peerKey: String, signedAtMs: Long) = CallSession(
            words.callId, if (words.form == CallForm.WEB) CallKind.WEB else CallKind.CONTACT, false, peerId, peerKey, words.key, signedAtMs
        )

        fun open(inviterId: String = "") =
            CallSession(CallCrypto.newCallId(), CallKind.OPEN_GROUP, inviterId.isEmpty(), inviterId, "", "", 0L)

        private const val MAX_CANDIDATES = 64
    }

    @Volatile
    var kind: CallKind = kind
        private set

    val isPrivate: Boolean get() = kind != CallKind.OPEN_GROUP

    private var mine: E2eeKeyPair? = if (kind == CallKind.CONTACT) TacticalE2eeManager.generateKeyPair() else null
    val myCallKey: String = mine?.publicKeyBase64.orEmpty()

    var peerCallKey: String = peerCallKey
        private set

    @Volatile
    var keys: CallKeys? = null
        private set

    /** When the contact last signed something for this call, by their clock. A ring replaces the call only if it is later. */
    @Volatile
    var peerSignedAtMs: Long = signedAtMs
        private set

    /** A sealed frame of the other side opened, so sound can get here. */
    @Volatile
    var hasHeard: Boolean = false

    @Volatile
    var hasTakenOffer: Boolean = false

    private val candidates = ArrayList<String>()
    private var hasOfferApplied = false

    /** Keeps an ICE candidate until WebRTC has the offer. False if it has, and the candidate can go there now. */
    @Synchronized
    fun holdCandidate(signal: String): Boolean {
        if (hasOfferApplied) return false
        if (candidates.size < MAX_CANDIDATES) candidates += signal
        return true
    }

    /** WebRTC has the offer. Returns the candidates that came before. */
    @Synchronized
    fun releaseCandidates(): List<String> {
        hasOfferApplied = true
        return candidates.toList().also { candidates.clear() }
    }

    fun notePeerSigned(atMs: Long) {
        peerSignedAtMs = maxOf(peerSignedAtMs, atMs)
    }

    /** The other side answered with the web app. */
    fun becomeWeb() {
        kind = CallKind.WEB
        mine = null
    }

    /** Makes the keys. The caller passes the key that came with the answer; the first one counts. */
    @Synchronized
    fun agree(myPrivate: String, myPublic: String, answeredKey: String = peerCallKey): Boolean {
        if (keys != null) return answeredKey == peerCallKey
        val own = mine ?: return false
        val made = CallCrypto.deriveKeys(
            callId, isCaller, myPrivate, myPublic, own.privateKeyBase64, own.publicKeyBase64, peerKey, answeredKey
        ) ?: return false
        peerCallKey = answeredKey
        keys = made
        mine = null
        return true
    }

    private val form: CallForm
        get() = when (kind) {
            CallKind.CONTACT -> CallForm.PHONE
            CallKind.WEB -> CallForm.WEB
            CallKind.OPEN_GROUP -> CallForm.OPEN
        }

    fun ringText() = CallWords.ring(form, callId, if (isPrivate) CallWords.idOfKey(peerKey) else "", myCallKey)
    fun acceptText() = CallWords.accept(form, callId, if (isPrivate) CallWords.idOfKey(peerKey) else "", myCallKey)
    fun ackText() = CallWords.ack(form, callId, peerCallKey)
    fun text(word: String, reason: String = "") = CallWords.other(word, form, callId, reason)

    @Synchronized
    fun wipe() {
        mine = null
        candidates.clear()
        keys?.wipe()
    }
}
