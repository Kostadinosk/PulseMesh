// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.MeshFloodController
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Task4SignedPacketsAndFloodControlTest {

    @Test
    fun `verify signed header survives mutable hop and TTL relay changes but rejects forged SOS or tampered payload`() {
        val kp = TacticalE2eeManager.generateKeyPair()
        val otherKp = TacticalE2eeManager.generateKeyPair()
        val sos = WireMeshPacket(
            packetId = "sos_001",
            srcNodeId = "0x4F2A",
            srcCallsign = "Alpha",
            dstNodeId = "ALL",
            type = "SOS",
            payload = "SOS: Medical emergency at Ridge 4",
            ttl = 7,
            hops = 0,
            timestamp = 1_764_500_000_000L
        )
        val signed = SignedMeshPacketGuard.signPacketHeader(sos, kp.privateKeyBase64, ephemeralIdHex = "EPH_11223344")
        assertTrue(SignedMeshPacketGuard.verifyPacketHeader(signed, kp.publicKeyBase64))

        // Relayed hop: mutable hops++ and ttl-- MUST stay valid
        val relayed = signed.copy(hops = 3, ttl = 4, sourceTransport = "BLE L2CAP", rssiDbm = -72)
        assertTrue("Mutable hops/TTL must remain outside signature", SignedMeshPacketGuard.verifyPacketHeader(relayed, kp.publicKeyBase64))

        // Wrong public key (forged sender) MUST fail
        assertFalse(SignedMeshPacketGuard.verifyPacketHeader(relayed, otherKp.publicKeyBase64))

        // Tampered payload, type, or timestamp MUST fail
        assertFalse(SignedMeshPacketGuard.verifyPacketHeader(relayed.copy(payload = "Forged SOS"), kp.publicKeyBase64))
        assertFalse(SignedMeshPacketGuard.verifyPacketHeader(relayed.copy(type = "CHAT"), kp.publicKeyBase64))
        assertFalse(SignedMeshPacketGuard.verifyPacketHeader(relayed.copy(timestamp = relayed.timestamp + 1), kp.publicKeyBase64))
        assertFalse(SignedMeshPacketGuard.verifyPacketHeader(sos, kp.publicKeyBase64)) // unsigned SOS rejected
    }

    @Test
    fun `verify per-source rate limits and probabilistic rebroadcast with backoff`() {
        val flood = MeshFloodController(maxPacketsPerWindow = 5, windowMs = 10_000L, rng = java.util.Random(42L))
        val now = 100_000L
        repeat(5) { idx ->
            assertTrue("Packet $idx within rate limit", flood.allowFromSource("0x4F2A", now + idx * 100L))
        }
        assertFalse("6th packet in window must be rate-limited", flood.allowFromSource("0x4F2A", now + 600L))
        assertTrue("Independent source must not be blocked", flood.allowFromSource("0x9B1C", now + 600L))
        assertTrue("Source recovers after window expires", flood.allowFromSource("0x4F2A", now + 11_000L))

        val sos = WireMeshPacket("s1", "0x4F2A", "A", "ALL", "SOS", "help", ttl = 5, hops = 1)
        val sosDecision = flood.planRebroadcast(sos, neighborCount = 10, isVerifiedCritical = true)
        assertTrue("Verified SOS always rebroadcasts", sosDecision.shouldRebroadcast)
        assertTrue(sosDecision.probability == 1.0)

        val ttlExpired = sos.copy(ttl = 1)
        assertFalse("TTL <= 1 must never rebroadcast", flood.planRebroadcast(ttlExpired, 2, true).shouldRebroadcast)

        val chat = sos.copy(type = "CHAT", ttl = 5, hops = 3)
        val chatDecision = flood.planRebroadcast(chat, neighborCount = 12, isVerifiedCritical = false)
        assertTrue("Dense multi-hop chat probability must decay < 1.0", chatDecision.probability < 0.6)
        assertTrue("Backoff delay must be positive", chatDecision.backoffDelayMs > 0L)
    }
}
