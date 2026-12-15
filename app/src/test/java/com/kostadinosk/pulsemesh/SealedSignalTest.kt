// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.SealedSignal
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Private call signals only enter the shared channel room sealed to one phone's public key. */
@RunWith(RobolectricTestRunner::class)
class SealedSignalTest {
    private val priv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgSM25zuBgexX7YbNPS6PofAafA+AF/ESFaig0CPPYyimhRANCAATAGiZwtkUF7uoQOx9A+o29a9ZYoBKPmE9yIuAFa0qeBCt9jdcHjZw13sRh7c18vu1y+VdccqrTTul84wJdChfL"
    private val pub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEwBomcLZFBe7qEDsfQPqNvWvWWKASj5hPciLgBWtKngQrfY3XB42cNd7EYe3NfL7tcvlXXHKq007pfOMCXQoXyw=="

    private fun ring(dst: String) = JSONObject()
        .put("packetId", "c1").put("srcNodeId", "0xAAA1").put("srcCallsign", "A")
        .put("dstNodeId", dst).put("type", "CALL_RING").put("payload", "secret-sdp").put("ttl", 7).put("hops", 0)

    @Test fun nodeLabelMatchesTheWebApp() {
        assertEquals("node-a1b2c3d4", SealedSignal.nodeLabel("0xA1B2C3D4"))
        assertEquals("node-a1b2c3d4e5f6071829", SealedSignal.nodeLabel("0xA1B2C3D4E5F60718293A4B5C"))
    }

    @Test fun sealedRoomPacketHidesTheSignalAndOpensOnlyForTheRecipient() {
        val wrapped = SealedSignal.wrapForChannelRoom(ring("0xBBB2"), pub)
        assertNotNull(wrapped)
        assertEquals(SealedSignal.TYPE, wrapped!!.getString("type"))
        assertFalse(wrapped.toString().contains("CALL_RING"))
        assertFalse(wrapped.toString().contains("secret-sdp"))
        val opened = SealedSignal.open(wrapped, "0xBBB2", priv)
        assertEquals("CALL_RING", JSONObject(opened!!).getString("type"))
        assertNull("another phone cannot open it", SealedSignal.open(wrapped, "0xCCC3", priv))
    }

    @Test fun signalsWithoutAKeyOrForEveryoneAreNotSent() {
        assertNull(SealedSignal.wrapForChannelRoom(ring("0xBBB2"), ""))
        assertNull(SealedSignal.wrapForChannelRoom(ring("ALL"), pub))
        assertNull(SealedSignal.wrapForChannelRoom(ring("BROADCAST"), pub))
    }

    @Test fun callTypesArePrivateAndPresenceIsNot() {
        listOf("CALL_RING", "CALL_END", "WEBRTC_SIGNAL", "CALL_ACCEPT_ACK").forEach { assertTrue(SealedSignal.isPrivateType(it)) }
        listOf("HEARTBEAT", "GPS_BEACON", "E2EE_DM", "KEY_ANNOUNCE").forEach { assertFalse(SealedSignal.isPrivateType(it)) }
    }
}
