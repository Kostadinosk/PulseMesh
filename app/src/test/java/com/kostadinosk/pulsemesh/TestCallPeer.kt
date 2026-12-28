// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.CallCrypto
import com.kostadinosk.pulsemesh.crypto.CallForm
import com.kostadinosk.pulsemesh.crypto.CallWords
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel

/** A contact with a key, for tests about something else that need a call. Private calls exist only with such a contact. */
class TestCallPeer(private val vm: MeshViewModel, val node: MeshNode) {
    private val identity = TacticalE2eeManager.generateKeyPair()
    private val call = TacticalE2eeManager.generateKeyPair()
    private val myId get() = CallWords.idOfKey(vm.prefs.ecPublicKey)
    private var count = 0

    init {
        vm.prefs.verifyOrTrustPeerPublicKey(node.id, identity.publicKeyBase64)
    }

    fun signal(type: String, payload: String) = SignedMeshPacketGuard.signPacketHeader(
        WireMeshPacket(
            packetId = "peer_${node.id}_${type}_${count++}", srcNodeId = node.id, srcCallsign = node.callsign,
            dstNodeId = vm.uiState.value.localNodeId, type = type, payload = payload, senderPubKey = identity.publicKeyBase64
        ),
        identity.privateKeyBase64
    )

    fun ring(callId: String = CallCrypto.newCallId()) =
        signal("CALL_RING", CallWords.ring(CallForm.PHONE, callId, myId, call.publicKeyBase64))

    fun accept() = signal("CALL_ACCEPT", CallWords.accept(CallForm.PHONE, callId, myId, call.publicKeyBase64))
    fun end() = signal("CALL_END", CallWords.other("END", CallForm.PHONE, callId))
    fun decline() = signal("CALL_DECLINE", CallWords.other("DECLINE", CallForm.PHONE, callId))

    private val callId get() = vm.voiceCallController.currentCallId()
}
