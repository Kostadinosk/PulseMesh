// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.CallForm
import com.kostadinosk.pulsemesh.crypto.CallWords
import com.kostadinosk.pulsemesh.model.CallPrivacy
import com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE
import com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE
import com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_INCOMING
import com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
import com.kostadinosk.pulsemesh.service.SendProbe.Link
import com.kostadinosk.pulsemesh.service.TacticalAudioService
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The walkie-talkie and group calls stay open to everyone, and say so. */
@RunWith(RobolectricTestRunner::class)
class OpenVoiceTest : CallTestBase() {
    private val MeshViewModel.privacy get() = uiState.value.unifiedCallState.privacy

    private fun voiceTargets() = sent.mapNotNull(::json).filter { it.optString("type") == "VOICE" }.map { it.optString("dstId") }.toSet()

    @Test fun walkieTalkieIsUnchanged() {
        val vm = newViewModel()
        val p = phone()
        sent.clear()
        vm.sendVoiceStreamBase64(clearSpeech)
        assertEquals(setOf("ALL"), voiceTargets())
        assertEquals(setOf(clearSpeech), payloads("VOICE").toSet())
        val binary = sent.first { it.link == Link.WIFI && it.text.startsWith("PA") }.text.toByteArray(Charsets.ISO_8859_1)
        val frame = TacticalAudioService.unpackBinaryAdpcmVoiceFrame(binary)!!
        assertEquals("ALL", frame.dstNodeId)
        assertArrayEquals(speech, frame.muLawPayload)

        vm.receive(clearVoice(p, "VOICE", "ALL"))
        vm.wifiFrame(binaryVoice(p, "ALL", 9))
        assertEquals(2, vm.played)
        vm.portal(browser(), "VOICE_PTT", clearSpeech)
        assertEquals("a guest is heard", 3, vm.played)
        // Sound that says it is for one person did not come from the walkie-talkie.
        vm.receive(clearVoice(p, "VOICE", vm.uiState.value.localNodeId))
        vm.wifiFrame(binaryVoice(p, vm.uiState.value.localNodeId, 10))
        vm.wifiFrame(speech)
        assertEquals(3, vm.played)
    }

    @Test fun groupCallIsOpenAndSaysSo() {
        val vm = newViewModel()
        val a = vm.contact()
        val b = vm.contact()
        sent.clear()
        vm.startSelectiveGroupCall(listOf(a.node, b.node))
        awaitSignal("GROUP_CALL_INVITE")
        assertEquals(RINGING_OUTGOING, vm.phase)
        assertEquals("before anyone talks", CallPrivacy.OPEN_NEARBY, vm.privacy)
        assertClosed(vm, "ringing")
        vm.receive(a.signal("CALL_ACCEPT", "ACCEPT|OPEN"))
        assertEquals(IN_CALL_ACTIVE, vm.phase)
        assertTrue(vm.mayListen)
        sent.clear()
        vm.speak()
        assertEquals("sound for everyone, not for one person", setOf("ALL"), voiceTargets())
        assertEquals(emptyList<Any>(), sealedFrames(Link.WIFI))
        assertFalse(vm.uiState.value.unifiedCallState.isE2eeVerified)
        vm.toggleInternetEnabled(true)
        assertEquals(CallPrivacy.OPEN_ONLINE, vm.privacy)
        vm.toggleInternetEnabled(false)
        // Someone with 2.4.9 in the same open call sends to the one who rang.
        vm.receive(clearVoice(b.phone, "VOICE", vm.uiState.value.localNodeId))
        assertEquals(1, vm.played)
    }

    @Test fun groupInviteIsTakenAsAnOpenCall() {
        val vm = newViewModel()
        val a = vm.contact()
        vm.receive(a.signal("GROUP_CALL_INVITE", """{"callId":"gcall_1"}"""))
        assertEquals(RINGING_INCOMING, vm.phase)
        assertEquals("before it is taken", CallPrivacy.OPEN_NEARBY, vm.privacy)
        sent.clear()
        vm.acceptDuplexCall()
        idle()
        assertEquals("ACCEPT|OPEN", awaitSignal("CALL_ACCEPT"))
        vm.speak()
        assertEquals(setOf("ALL"), voiceTargets())
        vm.receive(a.signal("CALL_END", "END|OPEN"))
        assertEquals(IDLE, vm.phase)
        assertEquals(CallPrivacy.NONE, vm.privacy)
    }

    @Test fun openRingComesFromBothVersions() {
        for (text in listOf("RING", "RING|OPEN")) {
            val vm = newViewModel()
            val a = vm.contact()
            vm.receive(a.signal("CALL_RING", text, dst = "ALL"))
            assertEquals(text, RINGING_INCOMING, vm.phase)
            assertEquals(CallPrivacy.OPEN_NEARBY, vm.privacy)
        }
    }

    @Test fun privateSignalsDoNotTouchAnOpenCall() {
        val vm = newViewModel()
        val a = vm.contact()
        vm.startGroupMeshCall()
        vm.receive(a.signal("CALL_ACCEPT", CallWords.accept(CallForm.PHONE, a.callId, CallWords.idOfKey(vm.prefs.ecPublicKey), a.call.publicKeyBase64)))
        vm.receive(a.signal("CALL_END", CallWords.other("END", CallForm.PHONE, a.callId)))
        assertEquals(RINGING_OUTGOING, vm.phase)
        assertEquals(CallPrivacy.OPEN_NEARBY, vm.privacy)
    }

    @Test fun contactCallIsEncryptedOnlyOnceItHasKeys() {
        val vm = newViewModel()
        val r = vm.contact()
        vm.startDuplexCall(r.node)
        assertEquals(CallPrivacy.SETTING_UP, vm.privacy)
        vm.receive(r.answer())
        assertEquals(CallPrivacy.ENCRYPTED, vm.privacy)
        assertTrue(vm.uiState.value.unifiedCallState.isE2eeVerified)
        assertEquals(r.callId, vm.uiState.value.unifiedCallState.callId)
        vm.endDuplexCall()
        idle()
        assertEquals(CallPrivacy.NONE, vm.privacy)
        val web = vm.contact()
        vm._uiState.update { it.copy(dmSecurityErrorBanner = "") }
        vm.startDuplexCall(web.node)
        sent.clear()
        vm.receive(web.answer(CallForm.WEB))
        assertEquals("WebRTC is not connected", CallPrivacy.SETTING_UP, vm.privacy)
    }
}
