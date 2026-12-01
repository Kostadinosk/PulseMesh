// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.BleL2capTransport
import com.kostadinosk.pulsemesh.service.CompactMeshProtocol
import com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
class Task3BleDataPathTest {

    @Test
    fun `verify length-prefixed binary PMB2 L2CAP framing round-trip and malformed rejection`() {
        val pkt = WireMeshPacket(
            packetId = "l2_bin_1",
            srcNodeId = "0x4F2A",
            srcCallsign = "Alpha",
            dstNodeId = "0x9C11",
            type = "E2EE_DM",
            payload = "PMDR3:encrypted_payload_body",
            ttl = 7,
            hops = 0
        )
        val pmb2 = CompactMeshProtocol.encodeCompact(pkt)
        val baos = ByteArrayOutputStream()
        BleL2capTransport.writeLengthPrefixedFrame(baos, BleL2capTransport.FRAME_TYPE_DATA_PMB2, pmb2)
        val wireBytes = baos.toByteArray()

        assertEquals(BleL2capTransport.WIRE_VERSION, wireBytes[0])
        assertEquals(BleL2capTransport.FRAME_TYPE_DATA_PMB2, wireBytes[1])

        val decodedFrame = BleL2capTransport.readLengthPrefixedFrame(ByteArrayInputStream(wireBytes))
        assertNotNull(decodedFrame)
        assertEquals(BleL2capTransport.FRAME_TYPE_DATA_PMB2, decodedFrame!!.frameType)
        assertArrayEquals(pmb2, decodedFrame.payload)

        val decodedPkt = CompactMeshProtocol.decodeCompact(decodedFrame.payload, "BLE L2CAP (PMB2)")
        assertNotNull(decodedPkt)
        assertEquals("l2_bin_1", decodedPkt!!.packetId)
        assertEquals("PMDR3:encrypted_payload_body", decodedPkt.payload)

        // Wrong version byte must be rejected
        val badVer = wireBytes.copyOf().apply { this[0] = 0x01 }
        assertNull(BleL2capTransport.readLengthPrefixedFrame(ByteArrayInputStream(badVer)))

        // Truncated payload must be rejected
        val truncated = wireBytes.copyOf(wireBytes.size - 3)
        assertNull(BleL2capTransport.readLengthPrefixedFrame(ByteArrayInputStream(truncated)))
    }

    @Test
    fun `verify L2CAP application-layer ECDSA P-256 handshake authenticates valid peers and rejects forged signatures`() {
        val kp = TacticalE2eeManager.generateKeyPair()
        val hsBytes = BleL2capTransport.buildSignedHandshakePayload(
            nodeId = "0x4F2A",
            publicKeyB64 = kp.publicKeyBase64,
            privateKeyB64 = kp.privateKeyBase64,
            capabilitiesMask = 0x0B
        )
        assertNotNull(hsBytes)

        val verified = BleL2capTransport.verifySignedHandshakePayload(hsBytes!!)
        assertTrue(verified.ok)
        assertEquals("0x4F2A", verified.nodeId)
        assertEquals(0x0B, verified.capabilitiesMask)

        // Tampering with capabilities or nodeId must fail signature verification
        val tampered = String(hsBytes, Charsets.UTF_8).replace("0x4F2A", "0xEVIL").toByteArray(Charsets.UTF_8)
        assertFalse(BleL2capTransport.verifySignedHandshakePayload(tampered).ok)
    }

    @Test
    fun `verify MTU-based BLE GATT fragmentation reassembles out-of-order chunks and uses custom 128-bit UUID`() {
        assertNotEquals(OffGridBleMeshEngine.MESH_SERVICE_UUID, OffGridBleMeshEngine.MESH_SERVICE_UUID_V2)
        assertFalse(OffGridBleMeshEngine.MESH_SERVICE_UUID_V2.toString().uppercase().startsWith("0000CAFE"))

        val payload = ByteArray(420) { (it * 7 and 0xFF).toByte() }
        for (mtu in listOf(23, 185, 512)) {
            val frags = OffGridBleMeshEngine.fragmentForGattMtu(0x1234, payload, mtu)
            assertTrue("Each fragment must fit within ATT MTU-3", frags.all { it.size <= (mtu - 3).coerceIn(20, 512) })
            val reassembled = OffGridBleMeshEngine.reassembleGattMtuFragments(frags.reversed())
            assertNotNull("Out-of-order fragments must reassemble for MTU=$mtu", reassembled)
            assertArrayEquals(payload, reassembled)
        }

        // GATT fallback allows short text/SOS and rejects voice / oversized payloads
        assertTrue(OffGridBleMeshEngine.isEligibleForGattFallback("SOS", 120, 26))
        assertTrue(OffGridBleMeshEngine.isEligibleForGattFallback("E2EE_DM", 512, 26))
        assertFalse(OffGridBleMeshEngine.isEligibleForGattFallback("VOICE_PTT", 120, 26))
        assertFalse(OffGridBleMeshEngine.isEligibleForGattFallback("CHAT", 4096, 26))
    }
}
