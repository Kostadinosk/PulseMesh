// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.AutoHotspotNegotiator
import com.kostadinosk.pulsemesh.service.CompactMeshProtocol
import com.kostadinosk.pulsemesh.service.LanPeerProof
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Regression suite for the "phantom bots" incident. Fake people named Sierra-7, BravoRetry, EchoUnit,
 * Kilo-1 and others appeared in the nearby list and chats because any Wi-Fi sender was trusted.
 * A Wi-Fi sender must now prove identity (public key that hashes to its node ID plus a signature).
 */
@RunWith(RobolectricTestRunner::class)
class PhantomPeerRegressionTest {
    private val phoneIp = "192.168.191.50"

    private fun spoof(name: String, id: String, text: String = "Copy that from notif"): String =
        JSONObject().apply {
            put("id", "spoof_${name}_${System.nanoTime()}")
            put("type", "CHAT")
            put("srcId", id)
            put("srcName", name)
            put("dstId", "ALL")
            put("payload", text)
            put("ttl", 3)
            put("ts", System.currentTimeMillis())
        }.toString()

    private class Identity {
        val keys = TacticalE2eeManager.generateKeyPair()
        val nodeId = TacticalE2eeManager.derive64BitNodeId(keys.publicKeyHex)
    }

    private fun signedHeartbeat(id: Identity, tsOffsetMs: Long = 0L): WireMeshPacket {
        val base = WireMeshPacket(
            packetId = "hb_${System.nanoTime()}",
            srcNodeId = id.nodeId,
            srcCallsign = "RealPhone",
            dstNodeId = "BROADCAST",
            type = "HEARTBEAT",
            payload = "Hotspot Heartbeat",
            timestamp = System.currentTimeMillis() + tsOffsetMs,
            senderPubKey = id.keys.publicKeyHex
        )
        return SignedMeshPacketGuard.signPacketHeader(base, id.keys.privateKeyHex)
    }

    private fun toJson(p: WireMeshPacket): String = CompactMeshProtocol.toCanonicalJson(p)

    private class Harness(
        val negotiator: AutoHotspotNegotiator,
        val registered: CopyOnWriteArrayList<String>,
        val delivered: CopyOnWriteArrayList<String>
    )

    private fun harness(): Harness {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val registered = CopyOnWriteArrayList<String>()
        val delivered = CopyOnWriteArrayList<String>()
        val n = AutoHotspotNegotiator(
            context = app,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            localNodeId = { "0x1111111111111111" },
            onSendBleGattPacket = {},
            onPacketReceived = { delivered.add(it) }
        )
        n.onImmediatePeerRegistered = { id, _, _, _, _, _, _ -> registered.add(id) }
        return Harness(n, registered, delivered)
    }

    @Test fun anyNameWithoutProofIsRejected() {
        val h = harness()
        listOf("Sierra-7" to "0x9B1C", "BravoRetry" to "0xB777", "EchoUnit" to "0xE123", "Kilo-1" to "0x1111", "Kosta-OP15" to "0x4F2A", "User-EF68" to "0xEF68")
            .forEach { (name, id) ->
                assertFalse("$name must not be admitted", h.negotiator.admitLanPacket(spoof(name, id), phoneIp))
            }
    }

    @Test fun spoofedPacketsNeverCreatePeersOrReachChat() {
        val h = harness()
        h.negotiator.handleIncomingJsonLine(spoof("Sierra-7", "0x9B1C"), phoneIp, "HOTSPOT WIFI", viaUdp = true)
        h.negotiator.handleIncomingJsonLine(spoof("DTN", "0x0001", "DTN Mule Test Packet #1"), phoneIp, "HOTSPOT WIFI", viaUdp = true)
        assertTrue("no peer may be registered", h.registered.isEmpty())
        assertTrue("no message may reach the chat layer", h.delivered.isEmpty())
        assertFalse("a spoofer must not flip the high speed link state", h.negotiator.hasHighSpeedLink())
        assertFalse(h.negotiator.hasActiveUdpTraffic())
    }

    @Test fun spoofedSosAndCallSignalingNeverReachTheHandlers() {
        val h = harness()
        listOf("SOS", "SOS_CLEAR", "CALL_RING", "CALL_ACCEPT", "WEBRTC_OFFER", "GPS_BEACON").forEach { type ->
            val json = JSONObject(spoof("EchoUnit", "0xE123", "x")).put("type", type).toString()
            h.negotiator.handleIncomingJsonLine(json, phoneIp, "HOTSPOT WIFI", viaUdp = true)
        }
        assertTrue("critical packets from an unverified sender must be dropped", h.delivered.isEmpty())
        assertTrue(h.registered.isEmpty())
    }

    @Test fun realPeerWorksEndToEndThroughTheGate() {
        val h = harness()
        val id = Identity()
        // 1. The real phone announces itself with a signed heartbeat.
        h.negotiator.handleIncomingJsonLine(toJson(signedHeartbeat(id)), phoneIp, "HOTSPOT WIFI", viaUdp = true)
        assertEquals("the verified peer is registered once", listOf(id.nodeId), h.registered.toList())
        assertEquals(1, h.delivered.size)
        assertTrue("a verified sender flips the Wi-Fi link state", h.negotiator.hasHighSpeedLink())
        assertTrue(h.negotiator.hasActiveUdpTraffic())
        // 2. Its chat from the same IP is delivered.
        h.negotiator.handleIncomingJsonLine(spoof("RealPhone", id.nodeId, "hello from a real phone"), phoneIp, "HOTSPOT WIFI", viaUdp = true)
        assertEquals(2, h.delivered.size)
        // 3. A different, unverified IP claiming the same node is still dropped.
        h.negotiator.handleIncomingJsonLine(spoof("RealPhone", id.nodeId, "imposter"), "192.168.191.77", "HOTSPOT WIFI", viaUdp = true)
        assertEquals(2, h.delivered.size)
    }

    @Test fun nodeIdMustBeDerivedFromTheKey() {
        val id = Identity()
        val forged = signedHeartbeat(id).copy(srcNodeId = "0x0000000000000001")
        assertEquals(LanPeerProof.Result.ID_MISMATCH, LanPeerProof.verify(forged))
        val shortId = signedHeartbeat(id).copy(srcNodeId = "0xEF68")
        assertEquals(LanPeerProof.Result.ID_MISMATCH, LanPeerProof.verify(shortId))
    }

    @Test fun missingOrBrokenProofIsRejected() {
        val id = Identity()
        val ok = signedHeartbeat(id)
        assertEquals(LanPeerProof.Result.VERIFIED, LanPeerProof.verify(ok))
        assertEquals(LanPeerProof.Result.MISSING_KEY, LanPeerProof.verify(ok.copy(senderPubKey = "")))
        assertEquals(LanPeerProof.Result.MISSING_SIGNATURE, LanPeerProof.verify(ok.copy(headerSig = "")))
        assertEquals(LanPeerProof.Result.BAD_SIGNATURE, LanPeerProof.verify(ok.copy(payload = "tampered")))
        val other = Identity()
        assertEquals(LanPeerProof.Result.ID_MISMATCH, LanPeerProof.verify(ok.copy(senderPubKey = other.keys.publicKeyHex)))
    }

    @Test fun staleProofIsRejectedToStopReplays() {
        val id = Identity()
        val old = signedHeartbeat(id, tsOffsetMs = -10 * 60_000L)
        assertEquals(LanPeerProof.Result.STALE, LanPeerProof.verify(old))
    }

    @Test fun realPeerIsAdmittedAndItsFollowUpsAreTrustedOnlyFromThatIp() {
        val h = harness()
        val id = Identity()
        assertTrue(h.negotiator.admitLanPacket(toJson(signedHeartbeat(id)), phoneIp))
        assertTrue(h.negotiator.isLanSenderTrusted(phoneIp))
        // Unsigned follow-up (chat, relayed packet) from the verified IP is allowed.
        assertTrue(h.negotiator.admitLanPacket(spoof("Anyone", "0xAAAA"), phoneIp))
        // The same unsigned packet from a different, unverified IP is not.
        assertFalse(h.negotiator.admitLanPacket(spoof("Anyone", "0xAAAA"), "192.168.191.99"))
    }

    @Test fun nameOnlyDiscoveryCannotCreateAPeer() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val known = setOf("0x9B1C")
        val n = AutoHotspotNegotiator(
            context = app,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            localNodeId = { "0x1111111111111111" },
            onSendBleGattPacket = {},
            onPacketReceived = {},
            isPeerKnown = { it in known }
        )
        assertTrue(n.mayRegisterFromUnauthenticatedDiscovery("0x9B1C"))
        assertFalse(n.mayRegisterFromUnauthenticatedDiscovery("0xEF68"))
        assertFalse(n.mayRegisterFromUnauthenticatedDiscovery("0xB777"))
    }

    @Test fun trustExpiresWithoutFreshProof() {
        val h = harness()
        val id = Identity()
        val now = System.currentTimeMillis()
        assertTrue(h.negotiator.admitLanPacket(toJson(signedHeartbeat(id)), phoneIp, now))
        assertFalse(h.negotiator.admitLanPacket(spoof("Late", "0xBBBB"), phoneIp, now + AutoHotspotNegotiator.LAN_SENDER_TRUST_MS + 1))
    }

    @Test fun ourOwnHeartbeatCarriesProofThatAnotherPhoneVerifies() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val me = Identity()
        val n = AutoHotspotNegotiator(
            context = app,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            localNodeId = { me.nodeId },
            onSendBleGattPacket = {},
            onPacketReceived = {},
            localPublicKey = { me.keys.publicKeyHex },
            signHeartbeat = { SignedMeshPacketGuard.signPacketHeader(it, me.keys.privateKeyHex) }
        )
        val hb = n.buildSubnetHeartbeatJson()
        val parsed = CompactMeshProtocol.decodeLegacyJson(hb)!!
        assertEquals(LanPeerProof.Result.VERIFIED, LanPeerProof.verify(parsed))
        assertEquals(me.nodeId, parsed.srcNodeId)
        // Unsigned variant (used only for size-limited advertisements) must not claim proof.
        assertEquals(LanPeerProof.Result.MISSING_KEY, LanPeerProof.verify(CompactMeshProtocol.decodeLegacyJson(n.buildSubnetHeartbeatJson(signed = false))!!))
    }
}
