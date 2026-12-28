// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.CallCrypto
import com.kostadinosk.pulsemesh.crypto.CallForm
import com.kostadinosk.pulsemesh.crypto.CallWords
import com.kostadinosk.pulsemesh.model.CallTexts
import com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE
import com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE
import com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_INCOMING
import com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
import com.kostadinosk.pulsemesh.service.SendProbe.Link
import com.kostadinosk.pulsemesh.service.packetCopyKey
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** In a call with a contact no sound leaves or enters this phone unless it is sealed for this call. */
@RunWith(RobolectricTestRunner::class)
class ContactCallEncryptionTest : CallTestBase() {

    private fun MeshViewModel.goOnline() = _uiState.update { it.copy(isInternetEnabled = true) }

    private fun MeshViewModel.giveUsername(p: Phone, name: String) = prefs.saveUsernameClaim(
        com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord(
            username = name, displayName = "Alpha", nodeId = p.id, publicKeyBase64 = p.pk, saltHex = "", claimedAt = 1L
        )
    )

    @Test fun nothingIsSentWithoutAKey() {
        val vm = newViewModel()
        val p = phone()
        vm.receive(packet(p, "HEARTBEAT", "", dst = "BROADCAST", pk = ""))
        sent.clear()
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        vm.packetTapForTest = { asked += it.type }
        vm.startDuplexCall(vm.uiState.value.nodes.first { it.id.endsWith(p.id.takeLast(4)) })
        settle()
        vm.speak()
        assertEquals(IDLE, vm.phase)
        assertEquals(emptyList<String>(), payloads("CALL_RING"))
        assertEquals(CallTexts.noKey("en", "Alpha"), vm.notice)
        assertEquals(emptySet<Link>(), leaks())
        assertTrue("it asks for the key", "KEY_REQ" in asked)
    }

    @Test fun nothingIsSentWhileAChangedKeyWaits() {
        for (isVerified in listOf(true, false)) {
            val vm = newViewModel()
            val old = browser(if (isVerified) "0x00C0FFEE1234BEEF" else "0x00C0FFEE1234BEE0")
            val new = browser(old.id)
            vm.receive(announce(old))
            vm.prefs.markPeerExplicitlyVerified(old.id, isVerified)
            // A new key that proves itself: taken over for a contact nobody compared, waiting for one somebody did.
            vm.receive(packet(new, "GPS_BEACON", "").signedBy(new))
            assertEquals(if (isVerified) old.pk else new.pk, vm.prefs.getPeerPublicKey(old.id))
            sent.clear()
            vm.startDuplexCall(vm.uiState.value.nodes.first { it.id.endsWith(old.id.takeLast(4)) })
            settle(200)
            assertEquals("verified=$isVerified", IDLE, vm.phase)
            assertEquals(CallTexts.keyChanged("en", "Alpha"), vm.notice)
            assertEquals(emptyList<String>(), payloads("CALL_RING"))
            // Their ring does not get through either.
            vm.receive(Remote(vm, if (isVerified) old else new).ring())
            assertEquals(IDLE, vm.phase)
        }
    }

    private fun assertOnlySealed(vm: MeshViewModel, r: Remote) {
        sent.clear()
        repeat(3) { vm.speak() }
        vm.sendVoiceStreamBase64(clearSpeech)
        settle()
        assertEquals("clear sound left the phone", emptySet<Link>(), leaks())
        for (link in listOf(Link.WIFI, Link.BLUETOOTH, Link.ROOM)) {
            val ids = sealedFrames(link).map { it.packetId }
            assertEquals("$link", 3, sealedFrames(link).filter { CallCrypto.frameOf(it)!!.size > 21 }.map { it.packetId }.distinct().size)
            assertTrue(ids.isNotEmpty())
        }
        assertEquals("one frame is sealed once and sent everywhere", sealedFrames(Link.ROOM).map { it.payload }.toSet(), sealedFrames(Link.BLUETOOTH).map { it.payload }.toSet())
        val heard = r.hears(Link.ROOM)
        assertEquals(3, heard.size)
        heard.forEach { assertArrayEquals(speech, it) }
        assertEquals("the inbox stores and does not hurry", emptyList<Any>(), sent.filter { it.link == Link.INBOX && "CALL_AUDIO" in it.text || it.link == Link.INBOX && "\"VOICE" in it.text })
        assertEquals("guests get nothing of a private call", emptyList<Any>(), sent.filter { it.link == Link.GUESTS })
        val before = vm.played
        vm.receive(r.frame())
        assertEquals("the other side is heard", before + 1, vm.played)
    }

    @Test fun noClearAudioLeavesInACallToAContact() {
        val vm = newViewModel()
        vm.goOnline()
        val r = vm.contact()
        vm.giveUsername(r.phone, "alphauser")
        assertEquals("alphauser", vm.resolveUsernameForNodeId(r.phone.id))
        assertOnlySealed(vm, vm.calling(r))
    }

    @Test fun noClearAudioLeavesInACallFromAContact() {
        val vm = newViewModel()
        vm.goOnline()
        assertOnlySealed(vm, vm.called())
    }

    @Test fun injectedClearFramesAreDropped() {
        val vm = newViewModel()
        val r = vm.calling()
        val mallory = phone()
        val me = vm.uiState.value.localNodeId
        val before = vm.played
        var seq = 1
        for (from in listOf(r.phone, mallory)) {
            for (dst in listOf(me, "ALL")) {
                for (type in listOf("VOICE", "CALL_AUDIO", "VOICE_PTT", "VOICE_STREAM")) vm.receive(clearVoice(from, type, dst))
                vm.wifiFrame(binaryVoice(from, dst, seq++))
            }
        }
        vm.wifiFrame(speech)
        val guest = browser("0x00C0FFEE1234BEEF")
        for (type in listOf("CALL_AUDIO", "VOICE_PTT")) vm.portal(guest, type, clearSpeech, dst = me)
        assertEquals(before, vm.played)
        assertEquals("nothing was played as part of the call", 0, vm.tacticalCallService.callState.value.voiceFramesPlayed)
        assertEquals(IN_CALL_ACTIVE, vm.phase)
        assertFalse("a clear frame proves nothing", vm.tacticalCallService.lastIncomingAudioTime > 0L)
    }

    @Test fun voiceNeverAnswersACall() {
        val vm = newViewModel()
        val r = vm.contact()
        vm.startDuplexCall(r.node)
        val me = vm.uiState.value.localNodeId
        for (type in listOf("VOICE", "CALL_AUDIO")) vm.receive(clearVoice(r.phone, type, me))
        vm.portal(browser(), "CALL_AUDIO", clearSpeech, dst = me)
        assertEquals(RINGING_OUTGOING, vm.phase)
        assertClosed(vm, "nobody answered yet")
        assertEquals(0, vm.played)
    }

    @Test fun oldPhoneRingIsDeclinedWithAText() {
        val vm = newViewModel()
        val r = vm.contact()
        sent.clear()
        repeat(3) { vm.receive(r.signal("CALL_RING", "RING")) }
        assertEquals(IDLE, vm.phase)
        awaitSignal("CALL_DECLINE")
        val thread = "dm_${r.node.id}"
        assertEquals("said once", 1, vm.contents(thread).count { it == CallTexts.oldPhone("en", "Alpha") })
    }

    @Test fun oldPhoneAcceptEndsTheCall() {
        val vm = newViewModel()
        val r = vm.contact()
        vm.startDuplexCall(r.node)
        sent.clear()
        vm.receive(r.signal("CALL_ACCEPT", "ACCEPT"))
        vm.speak()
        settle()
        assertEquals(IDLE, vm.phase)
        assertEquals(CallTexts.oldPhone("en", "Alpha"), vm.notice)
        assertEquals(emptySet<Link>(), leaks())
        assertClosed(vm, "the call ended")
        awaitSignal("CALL_END")
    }

    @Test fun bothCallAtOnceGivesOneCall() {
        val vm = newViewModel()
        val myHex = CallWords.idOfKey(vm.prefs.ecPublicKey)
        var smaller = phone()
        while (CallWords.idOfKey(smaller.pk) > myHex) smaller = phone()
        var larger = phone()
        while (CallWords.idOfKey(larger.pk) < myHex) larger = phone()

        // They have the smaller ID, so their ring counts and is taken without a tap.
        val a = vm.contact(smaller)
        vm.startDuplexCall(a.node)
        awaitSignal("CALL_RING")
        vm.receive(a.ring())
        assertEquals(IN_CALL_ACTIVE, vm.phase)
        a.takeAccept()
        sent.clear()
        vm.speak()
        assertEquals(1, a.hears(Link.WIFI).size)
        vm.endDuplexCall()

        // I have it, so I stay the caller.
        val b = vm.contact(larger)
        sent.clear()
        vm.startDuplexCall(b.node)
        awaitSignal("CALL_RING")
        vm.receive(b.ring())
        assertEquals(RINGING_OUTGOING, vm.phase)
        vm.receive(b.answer())
        assertEquals(IN_CALL_ACTIVE, vm.phase)
    }

    @Test fun ringOfTheOtherSideIsTakenOnlyIfItIsFreshAndTheirs() {
        val vm = newViewModel()
        val myHex = CallWords.idOfKey(vm.prefs.ecPublicKey)
        var smaller = phone()
        while (CallWords.idOfKey(smaller.pk) > myHex) smaller = phone()
        val r = vm.contact(smaller)
        val other = vm.contact()
        vm.startDuplexCall(r.node)
        vm.receive(r.ring(at = System.currentTimeMillis() - 120_000))
        vm.receive(r.ring(at = 0L))
        vm.receive(other.ring())
        val mallory = phone()
        vm.receive(r.signal("CALL_RING", r.ringText(), signer = mallory))
        assertEquals(RINGING_OUTGOING, vm.phase)
        assertEquals("BUSY", CallWords.parse(awaitSignal("CALL_BUSY"))!!.word)
        assertEquals(other.callId, CallWords.parse(awaitSignal("CALL_BUSY"))!!.callId)
    }

    @Test fun repeatedRingKeepsTheKeys() {
        val vm = newViewModel()
        val r = vm.called()
        val first = awaitSignal("CALL_ACCEPT")
        sent.clear()
        vm.receive(r.ring())
        assertEquals("the same answer again", first, awaitSignal("CALL_ACCEPT"))
        // The same call ID with another key is not the same call.
        val swapped = Remote(vm, r.phone).also { it.callId = r.callId }
        vm.receive(swapped.ring())
        vm.receive(r.frame())
        assertEquals(1, vm.played)
        vm.speak()
        assertEquals(1, r.hears(Link.WIFI).size)
    }

    @Test fun laterRingTakesTheCallUpAgainAndAnOlderOneDoesNot() {
        val vm = newViewModel()
        val r = vm.contact()
        val withheld = Remote(vm, r.phone).ring(at = System.currentTimeMillis() - 5_000)
        vm.called(r)
        vm.receive(withheld)
        vm.receive(r.frame())
        assertEquals("the running call goes on", 1, vm.played)

        val oldFrame = r.frame()
        r.again()
        sent.clear()
        vm.receive(r.ring(at = System.currentTimeMillis() + 5))
        assertEquals(IN_CALL_ACTIVE, vm.phase)
        r.takeAccept()
        vm.receive(oldFrame)
        assertEquals("a frame of the old keys", 1, vm.played)
        vm.receive(r.frame())
        assertEquals(2, vm.played)
        assertTrue(vm.mayListen)
    }

    @Test fun laterRingTakesUpACallThatThisPhoneMade() {
        val vm = newViewModel()
        val r = vm.calling()
        r.again()
        sent.clear()
        vm.receive(r.ring(at = System.currentTimeMillis() + 5))
        r.takeAccept()
        vm.receive(r.frame())
        assertEquals(1, vm.played)
    }

    @Test fun transportChangeKeepsTheCounter() {
        val vm = newViewModel()
        val r = vm.calling()
        sent.clear()
        vm.speak()
        vm.goOnline()
        vm.speak()
        vm.tacticalCallService.toggleMute()
        vm.tacticalCallService.toggleMute()
        vm.speak()
        val frames = sealedFrames(Link.WIFI).map { it.packetId }.distinct()
        assertEquals("no counter is used twice", frames.size, sealedFrames(Link.WIFI).map { it.payload }.distinct().size)
        assertEquals(3, r.hears(Link.WIFI).size)
    }

    @Test fun microphoneIsClosedWheneverNothingWouldBeSent() {
        val vm = newViewModel()
        val r = vm.contact()
        assertClosed(vm, "idle")
        vm.startDuplexCall(r.node)
        assertClosed(vm, "ringing out")
        vm.receive(r.answer())
        assertTrue("in the call", vm.mayListen)
        vm.receive(r.signal("CALL_END", CallWords.other("END", CallForm.PHONE, r.callId)))
        assertClosed(vm, "they hung up")

        vm.tacticalCallService.endCall()
        idle()
        val web = vm.contact()
        vm.receive(web.ring(CallForm.WEB))
        assertClosed(vm, "ringing")
        vm.acceptDuplexCall()
        idle()
        assertEquals(IN_CALL_ACTIVE, vm.phase)
        assertClosed(vm, "WebRTC has its own")
        sent.clear()
        vm.speak()
        assertEquals("no mesh frames in a web call", emptyList<Any>(), sealedFrames(Link.WIFI))
        assertEquals(emptySet<Link>(), leaks())
        vm.endDuplexCall()
        idle()
        assertClosed(vm, "ended")
    }

    @Test fun webCallThatDoesNotConnectEnds() {
        val vm = newViewModel()
        val r = vm.contact()
        vm.startDuplexCall(r.node)
        vm.receive(r.answer(CallForm.WEB))
        assertEquals(IN_CALL_ACTIVE, vm.phase)
        assertEquals("PMW1", awaitSignal("CALL_ACCEPT_ACK").split('|')[1])
        passTime(25)
        assertEquals(IDLE, vm.phase)
        assertEquals(CallTexts.notConnected("en"), vm.notice)
        assertEquals(emptySet<Link>(), leaks())
    }

    @Test fun callWithoutSoundEndsWithAText() {
        val vm = newViewModel()
        val r = vm.calling()
        sent.clear()
        passTime(3)
        assertTrue("it sends empty frames, so the other side knows", sealedFrames(Link.WIFI).any { CallCrypto.frameOf(it)!!.size == 21 })
        passTime(12)
        assertEquals(IDLE, vm.phase)
        assertEquals(CallTexts.noSound("en"), vm.notice)

        vm.tacticalCallService.endCall()
        sent.clear()
        val s = vm.calling(vm.contact())
        vm.receive(s.frame(ByteArray(0)))
        assertEquals("an empty frame is not played", 0, vm.played)
        passTime(15)
        assertEquals("one frame that opens is enough", IN_CALL_ACTIVE, vm.phase)
        assertNotEquals(r.callId, s.callId)
    }

    @Test fun walkieTalkieIsRefusedDuringACall() {
        val vm = newViewModel()
        val r = vm.contact()
        vm.startDuplexCall(r.node)
        vm.startPtt()
        assertFalse(vm.uiState.value.isPttPressed)
        assertEquals(CallTexts.endCallFirst("en"), vm.notice)
        vm.receive(r.answer())
        vm.startPtt()
        assertFalse(vm.uiState.value.isPttPressed)
    }

    @Test fun callStopsTheWalkieTalkie() {
        val vm = newViewModel()
        val r = vm.contact()
        vm.startPtt()
        assertTrue(vm.uiState.value.isPttPressed)
        vm.startDuplexCall(r.node)
        assertFalse(vm.uiState.value.isPttPressed)
    }

    @Test fun guestsHaveNoPrivateCalls() {
        val vm = newViewModel()
        val guest = browser()
        val me = vm.uiState.value.localNodeId
        sent.clear()
        vm.portal(guest, "CALL_RING", "CALL_RING", dst = me)
        assertEquals(IDLE, vm.phase)
        assertTrue(sent.any { it.link == Link.GUESTS && it.text == "CALL_DECLINE ${guest.id} ${CallTexts.guest("en")}" })
        assertEquals("not passed on", emptyList<String>(), payloads("CALL_RING"))

        val r = vm.contact()
        vm.startDuplexCall(r.node)
        for (type in listOf("CALL_ACCEPT", "CALL_END", "CALL_DECLINE")) vm.portal(guest, type, type, dst = me)
        assertEquals(RINGING_OUTGOING, vm.phase)
        settle(100)
        assertEquals("guests do not learn who calls whom", emptyList<Any>(), sent.filter { it.link == Link.GUESTS && "RING|" in it.text })
    }

    @Test fun guestTalksToEveryoneOrNobody() {
        val vm = newViewModel()
        val guest = browser()
        sent.clear()
        vm.portal(guest, "VOICE_PTT", clearSpeech, dst = vm.contact().phone.id)
        val out = sent.mapNotNull(::json).filter { it.optString("type").startsWith("VOICE") }
        assertTrue(out.isNotEmpty())
        assertEquals("the walkie-talkie is for everyone", setOf("ALL"), out.map { it.optString("dstId") }.toSet())
    }

    @Test fun junkUnderAGuessedIdDoesNotStopTheRealFrame() {
        val vm = newViewModel()
        val r = vm.calling()
        val real = r.frame()
        val junk = real.copy(payload = real.payload.dropLast(6) + "AAAAA=")
        assertNotEquals("transports tell them apart", packetCopyKey(real), packetCopyKey(junk))
        vm.receive(junk, real, real)
        assertEquals("the real one is heard, once", 1, vm.played)
    }

    /** 2.4.9 passes a packet ID on only once, whoever sent it, so the two sides may not use the same. */
    @Test fun theTwoSidesOfACallNameTheirFramesDifferently() {
        val caller = newViewModel()
        val r = caller.calling()
        caller.speak()
        val fromCaller = sealedFrames(Link.WIFI).map { it.packetId }.distinct()
        assertTrue("$fromCaller", fromCaller.isNotEmpty() && fromCaller.all { Regex("c${r.callId.take(3)}r_[0-9a-f]+").matches(it) })

        sent.clear()
        val callee = newViewModel()
        val s = callee.called()
        callee.speak()
        val fromCallee = sealedFrames(Link.WIFI).map { it.packetId }.distinct()
        assertTrue("$fromCallee", fromCallee.isNotEmpty() && fromCallee.all { Regex("c${s.callId.take(3)}t_[0-9a-f]+").matches(it) })
    }

    private fun ids(vm: MeshViewModel) = vm.autoHotspotNegotiator.javaClass.getDeclaredField("hubForwardedPacketIds")
        .apply { isAccessible = true }.get(vm.autoHotspotNegotiator) as Set<*>

    /** Two phones that reach each other only through this one's hotspot: 80 ms of sound a frame, from both, and signals. */
    @Test fun hotspotHostPassesOnBothSidesAndTheirSignals() {
        val vm = newViewModel()
        val a = vm.contact()
        val b = vm.contact()
        val callId = CallCrypto.newCallId()
        fun frame(n: Int, from: Phone, to: Phone, isCaller: Boolean) = CallCrypto.framePacket(
            callId, ByteArray(345) { 0x11 }.also { it[1] = 0; it[2] = 0; it[3] = 0; it[4] = n.toByte(); it[9] = if (isCaller) 1 else 2 }, from.id, to.id, isCaller
        )
        fun arrive(p: com.kostadinosk.pulsemesh.service.WireMeshPacket) {
            vm.autoHotspotNegotiator.handleIncomingJsonLine(com.kostadinosk.pulsemesh.service.CompactMeshProtocol.toCanonicalJson(p), "")
            idle()
        }
        sent.clear()
        val frames = (0 until 13).flatMap { listOf(frame(it, a.phone, b.phone, true), frame(it, b.phone, a.phone, false)) }
        frames.forEach(::arrive)
        settle()
        assertEquals("no ID is used twice", 26, frames.map { it.packetId }.distinct().size)
        assertEquals("each once, from both", frames.map { it.payload }.sorted(), sealedFrames(Link.WIFI).filter { it.hops == 1 }.map { it.payload }.sorted())
        assertEquals("the sound does not go a second time by the hub", emptyList<Any?>(), ids(vm).filter { it.toString().startsWith("c${callId.take(3)}") })

        // The hub passes on 5 packets a second from one phone. The sound may not use them up.
        val end = packet(a.phone, "CALL_END", CallWords.other("END", CallForm.PHONE, callId), dst = b.phone.id).signedBy(a.phone)
        arrive(end)
        assertTrue("the hang-up is passed on", end.packetId in ids(vm))
    }

    @Test fun ringingPrivateCallEndsTheWalkieTalkie() {
        val vm = newViewModel()
        val r = vm.contact()
        vm.startPtt()
        assertTrue(vm.uiState.value.isPttPressed)
        vm.receive(r.ring())
        assertEquals(RINGING_INCOMING, vm.phase)
        assertFalse("its sound would not be sent", vm.uiState.value.isPttPressed)
        assertFalse(vm.audioService.isRecording.value)
        assertFalse(vm.uiState.value.pttStatus, "LIVE" in vm.uiState.value.pttStatus)
    }

    @Test fun framesForOthersArePassedOnAndNotPlayed() {
        val vm = newViewModel()
        val a = vm.contact()
        val b = vm.contact()
        val frame = Remote(vm, a.phone).let { x ->
            CallCrypto.framePacket(x.callId, ByteArray(345) { 0x11 }, a.phone.id, b.phone.id, true)
        }
        sent.clear()
        vm.receive(frame)
        settle()
        assertEquals(0, vm.played)
        val on = sealedFrames(Link.WIFI)
        assertTrue(on.isNotEmpty())
        assertTrue(on.all { it.payload == frame.payload && it.hops == 1 && it.srcNodeId == a.phone.id })
        assertEquals(emptyList<Any>(), sent.filter { it.link == Link.GUESTS || it.link == Link.INBOX })
        // Two phones with 2.4.9 still talk through this one, but guests of the hotspot no longer hear them.
        sent.clear()
        vm.receive(clearVoice(a.phone, "VOICE", b.phone.id))
        settle()
        assertEquals(setOf(Link.WIFI, Link.BLUETOOTH), leaks())
        assertEquals(0, vm.played)
    }

    @Test fun newOwnKeyEndsTheCall() {
        val vm = newViewModel()
        val r = vm.calling()
        sent.clear()
        vm.rotateEncryptionKeys()
        settle()
        vm.speak()
        assertEquals(IDLE, vm.phase)
        assertEquals(r.callId, CallWords.parse(awaitSignal("CALL_END"))!!.callId)
    }

    @Test fun ringThatWasMissedCannotBeSentAgain() {
        val vm = newViewModel()
        val r = vm.contact()
        val ring = r.ring()
        vm.receive(ring)
        assertEquals(RINGING_INCOMING, vm.phase)
        vm.declineDuplexCall()
        idle()
        vm.lastCallEndedMs = 0L
        vm.receive(ring.copy(packetId = "again").signedBy(r.phone))
        assertEquals(IDLE, vm.phase)
        vm.receive(r.again().ring())
        assertEquals("a new call rings", RINGING_INCOMING, vm.phase)
    }
}
