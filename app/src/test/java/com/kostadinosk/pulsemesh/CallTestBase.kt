// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.util.Base64
import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.crypto.CallCrypto
import com.kostadinosk.pulsemesh.crypto.CallForm
import com.kostadinosk.pulsemesh.crypto.CallKeys
import com.kostadinosk.pulsemesh.crypto.CallWords
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.service.CallSignalingState
import com.kostadinosk.pulsemesh.service.SendProbe
import com.kostadinosk.pulsemesh.service.SendProbe.Link
import com.kostadinosk.pulsemesh.service.TacticalAudioService
import com.kostadinosk.pulsemesh.service.TacticalCallService
import com.kostadinosk.pulsemesh.service.WebSubmittedPacket
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.robolectric.Shadows
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** A phone under test, the people who call it, and everything it was given to send. */
abstract class CallTestBase : PeerIdentityTestBase() {
    protected val sent = CopyOnWriteArrayList<SendProbe.Sent>()

    /** Sound that is easy to find again, whole or in Base64. */
    protected val speech = ByteArray(324) { 0x5A }
    private val speechMarks = listOf("ZZZZZZZZZZZZZZZZ", "WlpaWlpaWlpaWlpa")

    @Before
    fun listenToWhatIsSent() {
        SendProbe.listener = { sent += it }
    }

    @After
    fun stopListening() {
        SendProbe.listener = null
        // A phone that still rings would be heard in the next test.
        phones.forEach { it.viewModelScope.cancel() }
    }

    private val phones = CopyOnWriteArrayList<MeshViewModel>()
    private val ownIds = CopyOnWriteArrayList<String>()

    /** A phone without internet; a test that needs it switches it on. */
    override fun newViewModel() = super.newViewModel().also {
        phones += it
        ownIds += it.uiState.value.localNodeId
        it.toggleInternetEnabled(false)
        idle()
    }

    protected val MeshViewModel.phase get() = uiState.value.callState
    protected val MeshViewModel.notice get() = uiState.value.dmSecurityErrorBanner
    protected val MeshViewModel.played get() = uiState.value.rxAudioCount
    protected val MeshViewModel.mayListen get() = tacticalCallService.isCapturePermitted()

    /** The other phone, version 2.5.0, or 2.4.9 if it is told to say only bare words. */
    inner class Remote(val vm: MeshViewModel, val phone: Phone = phone()) {
        var callId: String = CallCrypto.newCallId()
        var call = TacticalE2eeManager.generateKeyPair()
        var keys: CallKeys? = null
        private var isCaller = false
        private val me get() = vm.uiState.value.localNodeId
        private val myKey get() = vm.prefs.ecPublicKey
        val node get() = vm.uiState.value.nodes.first { !it.isSelf && it.id.takeLast(4) == phone.id.takeLast(4) }

        fun known() = apply { vm.receive(announce(phone)) }

        fun signal(type: String, payload: String, dst: String = me, at: Long = System.currentTimeMillis(), signer: Phone = phone, from: Phone = phone) =
            packet(from, type, payload, dst = dst, pk = signer.pk).copy(timestamp = at).signedBy(signer)

        fun ringText(form: CallForm = CallForm.PHONE, to: String = CallWords.idOfKey(myKey)) = CallWords.ring(form, callId, to, call.publicKeyBase64)

        fun ring(form: CallForm = CallForm.PHONE, at: Long = System.currentTimeMillis()) = signal("CALL_RING", ringText(form), at = at)

        /** Starts another call: new ID and new key. */
        fun again() = apply {
            callId = CallCrypto.newCallId()
            call = TacticalE2eeManager.generateKeyPair()
            keys = null
        }

        private fun derive(isCaller: Boolean, theirs: String) {
            this.isCaller = isCaller
            keys = CallCrypto.deriveKeys(
                callId, isCaller, phone.keys.privateKeyBase64, phone.pk, call.privateKeyBase64, call.publicKeyBase64, myKey, theirs
            )!!
        }

        /** Answers the ring that the phone under test sent. */
        fun answer(form: CallForm = CallForm.PHONE): WireMeshPacket {
            // Not a late repetition of the ring for the call before.
            val ring = CallWords.parse(awaitSignal("CALL_RING") { CallWords.parse(it)?.to == CallWords.idOfKey(phone.pk) })!!
            callId = ring.callId
            if (form == CallForm.PHONE) derive(false, ring.key)
            return signal("CALL_ACCEPT", CallWords.accept(form, callId, CallWords.idOfKey(myKey), call.publicKeyBase64))
        }

        /** Takes the answer of the phone under test to our ring. */
        fun takeAccept() {
            // Not a late repetition of the answer to the call before.
            val accept = CallWords.parse(awaitSignal("CALL_ACCEPT") { CallWords.parse(it)?.callId == callId })!!
            derive(true, accept.key)
        }

        fun frame(audio: ByteArray = speech) = CallCrypto.framePacket(callId, keys!!.seal(audio)!!, phone.id, me, isCaller)

        /** What it hears of all that was sent over [link]. */
        fun hears(link: Link): List<ByteArray> = sealedFrames(link).mapNotNull { CallCrypto.frameOf(it)?.let { f -> keys!!.open(f) } }.filter { it.isNotEmpty() }
    }

    protected fun MeshViewModel.contact(phone: Phone = phone()) = Remote(this, phone).known()

    /** A call that this phone made and the contact took. */
    protected fun MeshViewModel.calling(r: Remote = contact()) = r.also {
        startDuplexCall(it.node)
        receive(it.answer())
        assertEquals(CallSignalingState.IN_CALL_ACTIVE, phase)
    }

    /** A call that the contact made and this phone took. */
    protected fun MeshViewModel.called(r: Remote = contact()) = r.also {
        receive(it.ring())
        assertEquals(CallSignalingState.RINGING_INCOMING, phase)
        acceptDuplexCall()
        idle()
        it.takeAccept()
        assertEquals(CallSignalingState.IN_CALL_ACTIVE, phase)
    }

    /** What the microphone of the call hands over. The same function as in a real call. */
    @Suppress("UNCHECKED_CAST")
    protected fun MeshViewModel.speak(audio: ByteArray = speech) {
        val hand = TacticalCallService::class.java.getDeclaredField("onSendAudioFrame").apply { isAccessible = true }
        (hand.get(tacticalCallService) as (ByteArray) -> Unit)(audio)
        idle()
    }

    protected fun json(s: SendProbe.Sent): JSONObject? = s.text.takeIf { it.startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() }

    protected fun payloads(type: String): List<String> = sent.mapNotNull(::json)
        .filter { o -> o.optString("type") == type && o.optString("srcId") in ownIds + phones.map { it.uiState.value.localNodeId } }.map { it.optString("payload") }

    /** The first signal of this type that left the phone. */
    protected fun awaitSignal(type: String, among: (String) -> Boolean = { true }): String {
        val until = System.currentTimeMillis() + 8_000
        while (System.currentTimeMillis() < until) {
            payloads(type).firstOrNull(among)?.let { return it }
            Thread.sleep(10)
            idle()
        }
        throw AssertionError("no $type was sent; sent: ${sent.mapNotNull(::json).map { it.optString("type") }.toSet()}")
    }

    protected fun sealedFrames(link: Link): List<WireMeshPacket> = sent.filter { it.link == link }.mapNotNull(::json)
        .filter { it.optString("type") == CallCrypto.FRAME_TYPE && it.optString("payload").startsWith("=") }
        .map { packetOf(it) }

    protected fun packetOf(o: JSONObject) = WireMeshPacket(
        packetId = o.optString("id"), srcNodeId = o.optString("srcId"), srcCallsign = "", dstNodeId = o.optString("dstId"),
        type = o.optString("type"), payload = o.optString("payload"), ttl = o.optInt("ttl"), hops = o.optInt("hops"), timestamp = 0L
    )

    /** Where the test speech left the phone readable by anyone. */
    protected fun leaks(): Set<Link> = sent.filter { s -> speechMarks.any { it in s.text } }.map { it.link }.toSet()

    protected fun settle(ms: Long = 400) {
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) {
            idle()
            Thread.sleep(10)
        }
    }

    protected fun passTime(seconds: Long) {
        repeat(seconds.toInt()) { Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofSeconds(1)) }
        settle(100)
    }

    protected val clearSpeech get() = "ADPCM8K:" + Base64.encodeToString(speech, Base64.NO_WRAP)

    protected fun clearVoice(from: Phone, type: String, dst: String) = packet(from, type, clearSpeech, dst = dst, pk = "")

    protected fun MeshViewModel.wifiFrame(bytes: ByteArray) {
        autoHotspotNegotiator.onAudioFrameReceived!!.invoke(bytes)
        idle()
    }

    protected fun binaryVoice(from: Phone, dst: String, seq: Int) =
        TacticalAudioService.packBinaryAdpcmVoiceFrame(from.id, dst, seq, speech)

    protected fun MeshViewModel.portal(guest: Phone, type: String, payload: String, dst: String = "", id: String = "g_${System.nanoTime()}") {
        handleWebSubmittedPacket(
            WebSubmittedPacket(id, guest.id, "Guest", guest.pk, "", dst, type, "", payload, null, null, "", "", null, null)
        )
        idle()
    }

    protected fun assertClosed(vm: MeshViewModel, why: String) = assertTrue(why, !vm.mayListen)

    protected fun stranger(id: String, name: String) = MeshNode(id = id, callsign = name)
}
