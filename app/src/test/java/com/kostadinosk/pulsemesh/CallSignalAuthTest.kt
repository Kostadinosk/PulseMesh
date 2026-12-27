// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.CallCrypto
import com.kostadinosk.pulsemesh.crypto.CallForm
import com.kostadinosk.pulsemesh.crypto.CallWords
import com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE
import com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE
import com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_INCOMING
import com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.voice.IceServerConfig
import com.kostadinosk.pulsemesh.voice.VoiceTransportEngine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList

/** Only the contact in the call can answer it, end it or change how it is connected. */
@RunWith(RobolectricTestRunner::class)
class CallSignalAuthTest : CallTestBase() {
    private val answers = listOf(
        "CALL_ACCEPT" to "ACCEPT", "CALL_END" to "END", "CALL_DECLINE" to "DECLINE", "CALL_BUSY" to "BUSY", "CALL_RINGING" to "RINGING"
    )

    private fun text(r: Remote, word: String, callId: String = r.callId) =
        if (word == "ACCEPT") CallWords.accept(CallForm.PHONE, callId, CallWords.idOfKey(r.vm.prefs.ecPublicKey), r.call.publicKeyBase64)
        else CallWords.other(word, CallForm.PHONE, callId)

    /** Every way in which [who] can try to end or answer the call of [r]. */
    private fun attack(vm: MeshViewModel, r: Remote, who: Phone, srcId: String, withBareWords: Boolean = true) {
        for ((type, word) in answers) for (text in listOf(text(r, word), word).take(if (withBareWords) 2 else 1)) {
            vm.receive(packet(who, type, text, dst = vm.uiState.value.localNodeId, srcId = srcId).signedBy(who))
        }
    }

    @Test fun strangerCannotAnswerEndDeclineOrBusy() {
        val vm = newViewModel()
        val r = vm.contact()
        val mallory = phone()
        vm.receive(announce(mallory))
        vm.startDuplexCall(r.node)
        r.callId = CallWords.parse(awaitSignal("CALL_RING"))!!.callId
        attack(vm, r, mallory, mallory.id)
        attack(vm, r, mallory, r.phone.id)
        assertEquals(RINGING_OUTGOING, vm.phase)
        assertClosed(vm, "nobody answered")

        vm.receive(r.answer())
        // Fewer than before: at most 20 packets in 10 s are taken from one ID, also from who only pretends to have it.
        attack(vm, r, mallory, r.phone.id, withBareWords = false)
        assertEquals(IN_CALL_ACTIVE, vm.phase)
        vm.receive(r.frame())
        assertEquals("the keys are still those of the contact", 1, vm.played)
        vm.receive(r.signal("CALL_END", text(r, "END")))
        assertEquals("the contact can", IDLE, vm.phase)
    }

    @Test fun strangerCannotStopARing() {
        val vm = newViewModel()
        val r = vm.contact()
        vm.receive(r.ring())
        attack(vm, r, phone().also { vm.receive(announce(it)) }, r.phone.id)
        assertEquals(RINGING_INCOMING, vm.phase)
    }

    @Test fun lookAlikeIdCannotAnswer() {
        val vm = newViewModel()
        val (contact, other) = lookAlikes()
        val r = vm.contact(contact)
        vm.receive(announce(other))
        vm.startDuplexCall(r.node)
        r.callId = CallWords.parse(awaitSignal("CALL_RING"))!!.callId
        attack(vm, r, other, other.id)
        attack(vm, r, other, other.short)
        assertEquals(RINGING_OUTGOING, vm.phase)
    }

    @Test fun ringForSomeoneElseDoesNotRing() {
        val vm = newViewModel()
        val r = vm.contact()
        val someone = phone()
        // The signature does not cover the destination, so a phone in between can change it. It does cover this ID.
        vm.receive(r.signal("CALL_RING", r.ringText(to = CallWords.idOfKey(someone.pk))))
        assertEquals(IDLE, vm.phase)
        assertEquals("KEY", CallWords.parse(awaitSignal("CALL_DECLINE"))!!.reason)
        // Nor does it become an open call because it says so.
        vm.receive(r.again().signal("CALL_RING", r.ringText(to = CallWords.idOfKey(someone.pk)), dst = "ALL"))
        assertEquals(IDLE, vm.phase)
    }

    @Test fun oldCallIdIsIgnored() {
        val vm = newViewModel()
        val r = vm.calling()
        val old = r.callId
        vm.endDuplexCall()
        idle()
        sent.clear()
        vm.startDuplexCall(r.node)
        awaitSignal("CALL_RING")
        for ((type, word) in answers) vm.receive(r.signal(type, text(r, word, old), at = System.currentTimeMillis() + 10))
        assertEquals(RINGING_OUTGOING, vm.phase)
        // A bare word of an old phone ends or declines only a call that rings, never one that has keys.
        vm.receive(r.answer())
        vm.receive(r.signal("CALL_END", "ENDED"), r.signal("CALL_DECLINE", "DECLINE"), r.signal("CALL_BUSY", "BUSY"))
        assertEquals(IN_CALL_ACTIVE, vm.phase)
    }

    @Test fun unsignedOrUndatedSignalsDoNothing() {
        val vm = newViewModel()
        val r = vm.contact()
        vm.enforceCallSignatures = false
        vm.receive(r.ring().copy(headerSig = ""))
        vm.receive(r.ring(at = 0L))
        assertEquals(IDLE, vm.phase)
        vm.startDuplexCall(r.node)
        vm.receive(r.answer().copy(headerSig = ""))
        assertEquals(RINGING_OUTGOING, vm.phase)
    }

    @Test fun secondPhoneOfTheContactThatLostEnds() {
        val vm = newViewModel()
        val r = vm.called()
        vm.receive(r.signal("CALL_ACCEPT_ACK", CallWords.ack(CallForm.PHONE, r.callId, phone().pk)))
        assertEquals("the caller took the answer of another phone", IDLE, vm.phase)
    }

    private class RecordingEngine(real: VoiceTransportEngine) : VoiceTransportEngine by real {
        val started = CopyOnWriteArrayList<String>()
        val signals = CopyOnWriteArrayList<String>()
        override fun startCall(
            callId: String, peerNodeId: String, isCaller: Boolean, iceServers: List<IceServerConfig>,
            onOutboundAudio: (ByteArray) -> Unit, onSignalMessage: (String) -> Unit
        ) {
            started += callId
        }

        override fun onRemoteSignal(signalJson: String) {
            signals += JSONObject(signalJson).optString("sdp")
        }
    }

    private fun record(vm: MeshViewModel) = RecordingEngine(vm.voiceTransportEngine).also {
        MeshViewModel::class.java.getDeclaredField("voiceTransportEngine").apply { isAccessible = true }.set(vm, it)
    }

    private fun setup(kind: String, sdp: String, callId: String) =
        JSONObject().put("kind", kind).put("callId", callId).put("sdp", sdp).toString()

    @Test fun strangerCannotSwapWebRtcSetup() {
        val vm = newViewModel()
        val engine = record(vm)
        val r = vm.contact()
        val mallory = phone()
        vm.receive(announce(mallory))
        vm.startDuplexCall(r.node)
        vm.receive(r.answer(CallForm.WEB))
        assertEquals(IN_CALL_ACTIVE, vm.phase)
        for (from in listOf(mallory.id, r.phone.id)) for (kind in listOf("offer", "answer", "ice")) {
            vm.receive(
                packet(mallory, "WEBRTC_SIGNAL", setup(kind, "mallory", r.callId), dst = vm.uiState.value.localNodeId, srcId = from).signedBy(mallory),
                packet(mallory, "WEBRTC_OFFER", setup(kind, "mallory", r.callId), dst = "ALL", srcId = from).signedBy(mallory),
                packet(mallory, "WEBRTC_ICE", setup(kind, "mallory", r.callId), dst = "ALL", srcId = from, pk = "")
            )
        }
        vm.portal(browser(), "WEBRTC_OFFER", setup("offer", "mallory", r.callId), dst = vm.uiState.value.localNodeId)
        vm.receive(r.signal("WEBRTC_SIGNAL", setup("offer", "other call", CallCrypto.newCallId())))
        vm.receive(r.signal("WEBRTC_SIGNAL", setup("offer", "real", r.callId)))
        passTime(4)
        vm.receive(r.signal("WEBRTC_SIGNAL", setup("offer", "second", r.callId)))
        vm.receive(r.signal("WEBRTC_SIGNAL", setup("ice", "real ice", r.callId)))
        passTime(4)
        assertEquals(listOf("real", "real ice"), engine.signals.toList())
        assertEquals(listOf(r.callId), engine.started.toList())
    }

    @Test fun webRtcSetupIsIgnoredInACallBetweenPhones() {
        val vm = newViewModel()
        val engine = record(vm)
        val r = vm.calling()
        vm.receive(r.signal("WEBRTC_SIGNAL", setup("offer", "real", r.callId)))
        passTime(4)
        assertEquals(emptyList<String>(), engine.signals.toList())
        assertEquals(emptyList<String>(), engine.started.toList())
        assertTrue(vm.mayListen)
    }

    @Test fun groupInvitesAreSigned() {
        for (type in listOf("GROUP_CALL_INVITE", "CALL_INVITE")) {
            assertTrue(type, SignedMeshPacketGuard.isCriticalSignedType(type))
            assertTrue(type, SignedMeshPacketGuard.requiresCallSignature(type))
        }
        val vm = newViewModel()
        val p = phone()
        val invite = packet(p, "GROUP_CALL_INVITE", """{"callId":"gcall_1"}""", dst = vm.uiState.value.localNodeId)
        vm.receive(invite)
        assertEquals("unsigned", IDLE, vm.phase)
        vm.receive(invite.copy(packetId = "signed").signedBy(p))
        assertEquals(RINGING_INCOMING, vm.phase)
    }

    @Test fun strangersCannotKeepThePhoneBusyCheckingSignatures() {
        val vm = newViewModel()
        val r = vm.contact()
        // Each comes from a new ID, so no limit per source stops it.
        repeat(80) {
            val id = "0x%016X".format(0x1111_0000_0000_0000L + it * 7919L)
            val p = Phone(r.phone.keys, id)
            vm.handleIncomingPacket(packet(p, "CALL_RING", "RING", dst = "ALL", pk = r.phone.pk).copy(headerSig = "AAAA"))
        }
        assertFalse("the shared allowance is used up", vm.voiceCallController.strangers.allowFromSource("STRANGERS"))
        vm.receive(r.ring())
        assertEquals("a contact still gets through", RINGING_INCOMING, vm.phase)
    }
}
