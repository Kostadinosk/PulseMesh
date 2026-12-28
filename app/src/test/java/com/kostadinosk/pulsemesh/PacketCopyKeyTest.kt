// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.service.packetCopyKey
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PacketCopyKeyTest {

    private val packet = WireMeshPacket(
        packetId = "PKT#1", srcNodeId = "0x1234", srcCallsign = "a", dstNodeId = "0xABCD", type = "E2EE_DM",
        payload = "the message", senderPubKey = "key"
    )

    private fun heard(p: WireMeshPacket) = packetCopyKey(
        JSONObject().put("srcId", p.srcNodeId).put("dstId", p.dstNodeId).put("payload", p.payload).put("pk", p.senderPubKey),
        p.packetId, p.type, p.srcNodeId
    )

    @Test
    fun otherContentUnderTheSameIdIsAnotherPacket() {
        val junk = packet.copy(payload = "junk")
        assertNotEquals(packetCopyKey(packet), packetCopyKey(junk))
        assertNotEquals(heard(packet), heard(junk))
    }

    @Test
    fun aCopyThatWasRelayedIsTheSamePacket() {
        val relayed = packet.copy(hops = 3, ttl = 2, sourceTransport = "BLE")
        assertEquals(packetCopyKey(packet), packetCopyKey(relayed))
        assertEquals(packetCopyKey(packet), heard(relayed))
    }

    @Test
    fun otherPacketsAreKnownByTheirId() {
        assertEquals("w1", packetCopyKey(packet.copy(packetId = "w1", type = "WAYPOINT")))
    }
}
