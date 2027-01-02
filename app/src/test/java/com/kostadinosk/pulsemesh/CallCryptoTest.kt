// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.util.Base64
import com.kostadinosk.pulsemesh.crypto.CallCrypto
import com.kostadinosk.pulsemesh.crypto.CallForm
import com.kostadinosk.pulsemesh.crypto.CallKeys
import com.kostadinosk.pulsemesh.crypto.CallWords
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.ConcurrentHashMap

/** Keys, frames and signal texts of a call with a contact, as docs/PROTOCOL.md section 11 describes them. */
@RunWith(RobolectricTestRunner::class)
class CallCryptoTest {
    private val vectors = JSONObject(javaClass.classLoader!!.getResource("call_vectors.json")!!.readText())
    private val audio = ByteArray(484) { it.toByte() }

    private fun pair(callId: String = CallCrypto.newCallId()): Pair<CallKeys, CallKeys> {
        val (a, b) = TacticalE2eeManager.generateKeyPair() to TacticalE2eeManager.generateKeyPair()
        val (ea, eb) = TacticalE2eeManager.generateKeyPair() to TacticalE2eeManager.generateKeyPair()
        return CallCrypto.deriveKeys(callId, true, a.privateKeyBase64, a.publicKeyBase64, ea.privateKeyBase64, ea.publicKeyBase64, b.publicKeyBase64, eb.publicKeyBase64)!! to
            CallCrypto.deriveKeys(callId, false, b.privateKeyBase64, b.publicKeyBase64, eb.privateKeyBase64, eb.publicKeyBase64, a.publicKeyBase64, ea.publicKeyBase64)!!
    }

    private fun vectorKeys(isCaller: Boolean): CallKeys {
        val me = vectors.getJSONObject(if (isCaller) "caller" else "callee")
        val other = vectors.getJSONObject(if (isCaller) "callee" else "caller")
        return CallCrypto.deriveKeys(
            vectors.getString("callId"), isCaller, me.getString("privateKey"), me.getString("publicKey"),
            me.getString("callPrivateKey"), me.getString("callPublicKey"), other.getString("publicKey"), other.getString("callPublicKey")
        )!!
    }

    @Test fun bothSidesDeriveTheSameTwoKeys() {
        val (a, b) = pair()
        assertArrayEquals(audio, b.open(a.seal(audio)!!))
        assertArrayEquals(audio, a.open(b.seal(audio)!!))

        val v = vectors.getJSONObject("PMC1")
        fun bytes(name: String) = Base64.decode(v.getString(name), Base64.DEFAULT)
        val caller = vectorKeys(true)
        val callee = vectorKeys(false)
        assertArrayEquals("the first frame of the caller", bytes("frame0FromCaller"), caller.seal(bytes("audio")))
        assertArrayEquals(bytes("audio"), callee.open(bytes("frame0FromCaller")))
        assertArrayEquals(bytes("audio"), caller.open(bytes("frame1FromCallee")))
        for ((name, isCaller) in listOf("frame0FromCaller" to true, "frame1FromCallee" to false, "emptyFrame2FromCaller" to true)) {
            val packet = CallCrypto.framePacket(vectors.getString("callId"), bytes(name), "", "", isCaller)
            assertEquals(v.getString("${name}Id"), packet.packetId)
            assertEquals("=" + v.getString(name), packet.payload)
        }
        assertEquals("an empty frame carries no sound", 0, callee.open(bytes("emptyFrame2FromCaller"))!!.size)
    }

    @Test fun signalTextsMatchTheVectors() {
        val id = vectors.getString("callId")
        val caller = vectors.getJSONObject("caller")
        val callee = vectors.getJSONObject("callee")
        val toCaller = CallWords.idOfKey(caller.getString("publicKey"))
        val toCallee = CallWords.idOfKey(callee.getString("publicKey"))
        val v = vectors.getJSONObject("PMC1")
        assertEquals(v.getString("ring"), CallWords.ring(CallForm.PHONE, id, toCallee, caller.getString("callPublicKey")))
        assertEquals(v.getString("accept"), CallWords.accept(CallForm.PHONE, id, toCaller, callee.getString("callPublicKey")))
        assertEquals(v.getString("ack"), CallWords.ack(CallForm.PHONE, id, callee.getString("callPublicKey")))

        val web = vectors.getJSONObject("PMW1")
        fun payload(name: String) = web.getJSONObject(name).getString("payload")
        assertEquals(payload("webRing"), CallWords.ring(CallForm.WEB, id, toCaller, ""))
        assertEquals(payload("phoneAccept"), CallWords.accept(CallForm.WEB, id, toCallee, ""))
        assertEquals(payload("phoneAck"), CallWords.ack(CallForm.WEB, id, ""))
        assertEquals(payload("end"), CallWords.other("END", CallForm.WEB, id))
        for (name in listOf("phoneRing", "webAccept", "phoneAck", "webOffer", "webRing", "phoneAccept", "end")) {
            val m = web.getJSONObject(name)
            val signer = if (m.getString("srcId") == caller.getString("nodeId")) caller else callee
            val packet = WireMeshPacket(
                packetId = m.getString("id"), srcNodeId = m.getString("srcId"), srcCallsign = "", dstNodeId = m.getString("dstId"),
                type = m.getString("type"), payload = m.getString("payload"), timestamp = m.getLong("ts"), headerSig = m.getString("sig")
            )
            assertTrue(name, SignedMeshPacketGuard.verifyPacketHeader(packet, signer.getString("publicKey")))
            if (name != "webOffer") assertNotNull(name, CallWords.parse(m.getString("payload")))
        }
        val refused = web.getJSONArray("refused")
        for (i in 0 until refused.length()) {
            val parsed = CallWords.parse(refused.getString(i))
            assertTrue(refused.getString(i), parsed == null || parsed.form == CallForm.OLD)
        }
    }

    @Test fun thirdPhoneCannotDecode() {
        val (a, b) = pair()
        val c = pair().first
        assertNull(c.open(a.seal(audio)!!))
        assertNull(c.open(b.seal(audio)!!))
    }

    @Test fun everyCallHasNewKeys() {
        val first = pair()
        val second = pair()
        assertNull(second.second.open(first.first.seal(audio)!!))
        // Even the same two call keys give other keys under another call ID.
        val me = vectors.getJSONObject("caller")
        val other = vectors.getJSONObject("callee")
        val again = CallCrypto.deriveKeys(
            CallCrypto.newCallId(), true, me.getString("privateKey"), me.getString("publicKey"), me.getString("callPrivateKey"),
            me.getString("callPublicKey"), other.getString("publicKey"), other.getString("callPublicKey")
        )!!
        assertNull(vectorKeys(false).open(again.seal(audio)!!))
    }

    @Test fun ownFrameSentBackIsDropped() {
        val (a, _) = pair()
        assertNull(a.open(a.seal(audio)!!))
    }

    @Test fun changedFrameIsDropped() {
        val (a, b) = pair()
        val frame = a.seal(audio)!!
        for (at in listOf(0, 1, 4, 5, 200, frame.size - 1)) {
            assertNull("byte $at", b.open(frame.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }))
        }
        assertNull(b.open(frame.copyOf(20)))
        assertNull(b.open(ByteArray(0)))
        assertArrayEquals("none of them used up the counter", audio, b.open(frame))
    }

    @Test fun replayedFrameIsDropped() {
        val (a, b) = pair()
        val frame = a.seal(audio)!!
        assertNotNull(b.open(frame))
        assertNull(b.open(frame))
    }

    @Test fun reorderedFramesOpenOnce() {
        val (a, b) = pair()
        val f = List(100) { a.seal(byteArrayOf(it.toByte()))!! }
        for (i in listOf(0, 3, 1, 2)) assertEquals(i.toByte(), b.open(f[i])!![0])
        for (i in 0..3) assertNull(b.open(f[i]))
        assertNotNull(b.open(f[99]))
        assertNotNull("63 back still opens", b.open(f[36]))
        assertNull("64 back is too old", b.open(f[35]))
    }

    @Test fun junkCannotKeepThePhoneBusy() {
        var now = 1_000L
        val (a, b) = pair()
        b.clock = { now }
        val junk = a.seal(audio)!!.also { it[9] = (it[9].toInt() xor 1).toByte() }
        repeat(CallKeys.MAX_FAILED_OPENS_PER_SECOND + 50) { assertNull(b.open(junk)) }
        assertEquals("the rest was refused before any decryption", CallKeys.MAX_FAILED_OPENS_PER_SECOND.toLong(), b.failedOpens)
        now += 1_001
        assertNotNull(b.open(a.seal(audio)!!))
    }

    /** About what a stranger with a radio nearby gets through, and far less than a flood. */
    @Test fun someJunkDoesNotStopTheRealFrame() {
        val (a, b) = pair()
        b.clock = { 1_000L }
        repeat(1_000) { i ->
            val junk = ByteArray(345).also { it[0] = 0x11; it[3] = (i ushr 8).toByte(); it[4] = i.toByte() }
            assertNull(b.open(junk))
        }
        assertArrayEquals(audio, b.open(a.seal(audio)!!))
    }

    @Test fun counterNeverRepeats() {
        val (a, _) = pair()
        val seen = ConcurrentHashMap.newKeySet<String>()
        val threads = List(8) { Thread { repeat(200) { seen.add(a.seal(audio)!!.copyOfRange(1, 5).joinToString()) } } }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertEquals(1600, seen.size)
    }

    @Test fun lastCounterEndsTheKeys() {
        val (a, _) = pair()
        a.startCounterAt(CallKeys.MAX_FRAMES - 1)
        assertNotNull(a.seal(audio))
        assertNull(a.seal(audio))
        assertTrue(a.isUsedUp)
    }

    @Test fun nothingOpensAfterTheCall() {
        val (a, b) = pair()
        val frame = a.seal(audio)!!
        a.wipe()
        b.wipe()
        assertNull(a.seal(audio))
        assertNull(b.open(frame))
    }

    @Test fun malformedPayloadsAreRefused() {
        val id = CallCrypto.newCallId()
        val key = TacticalE2eeManager.generateKeyPair().publicKeyBase64
        val to = "0123456789ABCDEF"
        assertTrue(Regex("[0-9a-f]{32}").matches(id))
        val good = CallWords.parse("RING|PMC1|$id|$to|$key")!!
        assertEquals(listOf("RING", CallForm.PHONE, id, to, key), listOf(good.word, good.form, good.callId, good.to, good.key))
        listOf(
            "RING|PMC2|$id|$to|$key", "RING|PMC1|$id|$to", "RING|PMC1|$id|$to|$key|x", "RING|PMC1|${id.drop(1)}|$to|$key",
            "RING|PMC1|$id|ABCD|$key", "RING|PMC1|$id|$to|AAAA", "RING|PMC1|$id|$to|${key.dropLast(8)}AAAAAAA=",
            "RING|PMC1", "RING|PMC1|", "ACCEPT|PMC1|$id|$to", "ACK|PMC1|$id", "END|PMC1", "END|PMC1|$id|a|b", "RING|OPEN|x", "|PMC1|$id"
        ).forEach { assertNull(it, CallWords.parse(it)) }
        assertEquals(CallForm.OPEN, CallWords.parse("RING|OPEN")!!.form)
        assertEquals("a bare word is an old phone", CallForm.OLD, CallWords.parse("RING")!!.form)
        assertEquals("BUSY", CallWords.parse("BUSY|PMC1|$id")!!.word)
        assertEquals("KEY", CallWords.parse("DECLINE|PMC1|$id|KEY")!!.reason)
        assertFalse(CallCrypto.newCallId() == CallCrypto.newCallId())
    }
}
