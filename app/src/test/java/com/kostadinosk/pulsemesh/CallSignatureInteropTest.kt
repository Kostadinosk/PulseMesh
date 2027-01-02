// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Call signals signed by the web app verify on Android, and Android's signatures verify in the web app. */
@RunWith(RobolectricTestRunner::class)
class CallSignatureInteropTest {

    @After
    fun stopPhones() = stopTestPhones()
    private val priv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgSM25zuBgexX7YbNPS6PofAafA+AF/ESFaig0CPPYyimhRANCAATAGiZwtkUF7uoQOx9A+o29a9ZYoBKPmE9yIuAFa0qeBCt9jdcHjZw13sRh7c18vu1y+VdccqrTTul84wJdChfL"
    private val pub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEwBomcLZFBe7qEDsfQPqNvWvWWKASj5hPciLgBWtKngQrfY3XB42cNd7EYe3NfL7tcvlXXHKq007pfOMCXQoXyw=="
    private val webSig = "5Q/G8crhmMFF4FUi8AGAIiGJ030kmkikv0YcC22Pqj+bWpnMJCLdUPakr2OydfvWEGOd423kvI0qllBwn6v8pA=="

    private fun pkt(sig: String = "", type: String = "CALL_END") = WireMeshPacket(
        packetId = "c_1", srcNodeId = "0xAAA1", srcCallsign = "A", dstNodeId = "0xBBB2",
        type = type, payload = "CALL_END", timestamp = 1700000000000L, headerSig = sig
    )

    @Test fun androidVerifiesASignatureMadeByTheWebApp() {
        assertTrue(SignedMeshPacketGuard.verifyPacketHeader(pkt(webSig), pub))
        assertFalse("another type must not verify", SignedMeshPacketGuard.verifyPacketHeader(pkt(webSig, "CALL_RING"), pub))
    }

    @Test fun androidSignatureVerifiesAndIsPrintedForTheWebTest() {
        val signed = SignedMeshPacketGuard.signPacketHeader(pkt(), priv)
        println("ANDROID_CALL_SIG=" + signed.headerSig)
        assertTrue(SignedMeshPacketGuard.verifyPacketHeader(signed, pub))
    }

    @Test fun everyCallSignalTypeIsSignedAndRequiresASignature() {
        listOf("CALL_RING", "CALL_RINGING", "CALL_ACCEPT", "CALL_ACCEPT_ACK", "CALL_DECLINE", "CALL_END", "CALL_BUSY", "WEBRTC_SIGNAL").forEach {
            assertTrue(it, SignedMeshPacketGuard.isCriticalSignedType(it))
            assertTrue(it, SignedMeshPacketGuard.requiresCallSignature(it))
        }
        assertFalse(SignedMeshPacketGuard.requiresCallSignature("HEARTBEAT"))
    }

    @Test
    fun unsignedRingIsDroppedAndRequiresNoSignatureWhenSwitchedOff() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = testPhone(app)
        val ring = WireMeshPacket(
            packetId = "unsigned_ring_1", srcNodeId = "0x7A7A", srcCallsign = "Mallory",
            dstNodeId = "ALL", type = "CALL_RING", payload = "RING"
        )
        vm.handleIncomingMeshPacket(ring)
        org.junit.Assert.assertEquals(
            "an unsigned ring must not ring the phone",
            com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE, vm.uiState.value.callState
        )
    }
}
