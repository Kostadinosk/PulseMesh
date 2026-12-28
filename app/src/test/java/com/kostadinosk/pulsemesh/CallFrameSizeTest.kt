// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.CallCrypto
import com.kostadinosk.pulsemesh.crypto.CallForm
import com.kostadinosk.pulsemesh.crypto.CallKeys
import com.kostadinosk.pulsemesh.crypto.CallWords
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.CompactMeshProtocol
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.TacticalAudioService
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a sealed call frame costs on each transport, and what a phone that does not know it makes of it. */
@RunWith(RobolectricTestRunner::class)
class CallFrameSizeTest {

    /** 2.4.9 hands the payload of any voice packet to playAudioBase64, which has not changed since. */
    @Test fun phone249StaysSilentOnASealedFrame() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val audio = TacticalAudioService(ApplicationProvider.getApplicationContext<Application>(), scope)
        val random = java.util.Random(7)
        for (size in listOf(21, 345, 505)) {
            val frame = ByteArray(size).also { random.nextBytes(it) }
            val text = android.util.Base64.encodeToString(frame, android.util.Base64.NO_WRAP)
            assertTrue("without the mark it would be played as noise", audio.playAudioBase64(text).isNotEmpty())
            assertEquals("with the mark it is not", 0, audio.playAudioBase64("=$text").size)
        }
        scope.cancel()
    }

    private fun sealedPacket(audioBytes: Int): WireMeshPacket {
        val (me, other) = TacticalE2eeManager.generateKeyPair() to TacticalE2eeManager.generateKeyPair()
        val mine = TacticalE2eeManager.generateKeyPair()
        val id = CallCrypto.newCallId()
        val keys = CallCrypto.deriveKeys(
            id, true, me.privateKeyBase64, me.publicKeyBase64, mine.privateKeyBase64, mine.publicKeyBase64,
            other.publicKeyBase64, TacticalE2eeManager.generateKeyPair().publicKeyBase64
        )!!
        val frame = keys.seal(ByteArray(audioBytes))!!
        assertEquals(audioBytes + CallKeys.OVERHEAD, frame.size)
        return CallCrypto.framePacket(id, frame, "0x0123456789ABCDEF", "0xFEDCBA9876543210", true)
    }

    @Test fun sealedFramesFitEveryTransport() {
        val wifi = sealedPacket(324)
        assertEquals("CALL_AUDIO", wifi.type)
        assertTrue(wifi.packetId.length <= 12)
        assertEquals(461, wifi.payload.length)
        val datagram = CompactMeshProtocol.encodeCompact(wifi).size
        assertTrue("one UDP datagram: $datagram", datagram <= 1472)

        val bluetooth = sealedPacket(484)
        assertEquals(677, bluetooth.payload.length)
        // The engine puts a line break before and after a line, and cuts it into chunks of 509 bytes.
        val line = CompactMeshProtocol.encodeCompactLine(bluetooth).length + 2
        assertTrue("two chunks at the usual MTU: $line", line <= 2 * 509)

        for (packet in listOf(wifi, bluetooth)) {
            val back = CompactMeshProtocol.decodeCompact(CompactMeshProtocol.encodeCompact(packet), "TEST")!!
            assertEquals(packet.payload, back.payload)
            assertEquals(packet.packetId, back.packetId)
            assertTrue(CallCrypto.frameOf(back)!!.contentEquals(CallCrypto.frameOf(packet)!!))
        }
    }

    @Test fun ringWithAKeyFitsInOneBluetoothMessage() {
        val me = TacticalE2eeManager.generateKeyPair()
        val payload = CallWords.ring(CallForm.PHONE, CallCrypto.newCallId(), "0123456789ABCDEF", TacticalE2eeManager.generateKeyPair().publicKeyBase64)
        assertEquals(184, payload.length)
        val ring = SignedMeshPacketGuard.signPacketHeader(
            WireMeshPacket(
                packetId = "c_99999_0_99", srcNodeId = "0x0123456789ABCDEF", srcCallsign = "Alpha Bravo1", dstNodeId = "0xFEDCBA9876543210",
                type = "CALL_RING", payload = payload, senderPubKey = me.publicKeyBase64, srcUsername = "a".repeat(20), dstUsername = "b".repeat(20)
            ), me.privateKeyBase64
        )
        assertTrue(CompactMeshProtocol.toCanonicalJson(ring).length < 2048)
    }
}
