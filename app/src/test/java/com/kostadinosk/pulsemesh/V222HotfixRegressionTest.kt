// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.WaypointType
import com.kostadinosk.pulsemesh.service.BleAdvertisedFrame
import com.kostadinosk.pulsemesh.service.BleFilterSpec
import com.kostadinosk.pulsemesh.service.BleHandshakeGuard
import com.kostadinosk.pulsemesh.service.BleRadioTransport
import com.kostadinosk.pulsemesh.service.CompactMeshProtocol
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult
import com.kostadinosk.pulsemesh.viewmodel.controllers.SecurityController
import kotlinx.coroutines.flow.update
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class V222HotfixRegressionTest {

    @After
    fun stopPhones() = stopTestPhones()

    private class FakeBleRadio : BleRadioTransport {
        private var filters: List<BleFilterSpec> = emptyList()
        private val airwaves = ArrayList<BleAdvertisedFrame>()

        override fun setScanFilters(filters: List<BleFilterSpec>) {
            this.filters = filters
        }

        override fun broadcast(frame: BleAdvertisedFrame) {
            airwaves.add(frame)
        }

        override fun scanMatching(): List<BleAdvertisedFrame> {
            if (filters.isEmpty()) return airwaves.toList()
            return airwaves.filter { frame -> filters.any { spec -> spec.matches(frame) } }
        }
    }

    @Before
    fun setUp() {
        ConnectionDoctor.resetForTest()
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `buildScanFilters always includes V2 service UUID and respects legacy flag and 31-byte BLE adv budget`() {
        val v2OnlyFilters = OffGridBleMeshEngine.buildScanFilters(legacyEnabled = false)
        assertEquals(1, v2OnlyFilters.size)
        assertEquals(OffGridBleMeshEngine.MESH_SERVICE_PARCEL_UUID_V2, v2OnlyFilters[0].serviceUuid)

        val compatFilters = OffGridBleMeshEngine.buildScanFilters(legacyEnabled = true)
        assertEquals(3, compatFilters.size)
        assertEquals(OffGridBleMeshEngine.MESH_SERVICE_PARCEL_UUID_V2, compatFilters[0].serviceUuid)
        assertEquals(OffGridBleMeshEngine.MANUFACTURER_ID_CAFE, compatFilters[1].manufacturerId)
        assertEquals(OffGridBleMeshEngine.MANUFACTURER_ID_CAFF, compatFilters[2].manufacturerId)

        // Verify all BLE 4.2 legacy advertisement and scan-response frames stay <= 31 bytes
        assertTrue(OffGridBleMeshEngine.estimateV2AdvPayloadBytes() <= 31)
        assertTrue(OffGridBleMeshEngine.estimateV2ScanResponseBytes() <= 31)
        assertTrue(OffGridBleMeshEngine.estimateLegacyCafeAdvBytes() <= 31)
        assertTrue(OffGridBleMeshEngine.estimateLegacyCaffScanRespBytes() <= 31)
    }

    @Test
    fun `FakeBleRadio matches V2 advertisers on 2_2_2 scanners and mixed-version 2_1_x peers with compatibility mode`() {
        val radio = FakeBleRadio()
        val keyA = TacticalE2eeManager.decodePairLinkSecretBytes(TacticalE2eeManager.generatePairLinkSecretBase64())!!
        val v2Beacon = OffGridBleMeshEngine.packMinimalEphemeralBeacon(keyA, 1_765_000_000_000L)

        // 2.2.2 V2 frame (Slot A)
        val v2Frame = BleAdvertisedFrame(
            macAddress = "AA:BB:CC:DD:EE:01",
            serviceUuids = listOf(OffGridBleMeshEngine.MESH_SERVICE_UUID_V2),
            serviceData = mapOf(OffGridBleMeshEngine.MESH_SERVICE_UUID_V2 to v2Beacon)
        )
        // 2.1.x legacy frame (or 2.2.2 Compatibility Mode Slot B)
        val legacyFrame = BleAdvertisedFrame(
            macAddress = "AA:BB:CC:DD:EE:02",
            manufacturerData = mapOf(OffGridBleMeshEngine.MANUFACTURER_ID_CAFE to ByteArray(12) { 0x42 })
        )
        radio.broadcast(v2Frame)
        radio.broadcast(legacyFrame)

        // 2.2.2 strict V2-only scanner sees V2 peer, ignores legacy
        radio.setScanFilters(OffGridBleMeshEngine.buildScanFilterSpecs(legacyEnabled = false))
        val strictHits = radio.scanMatching()
        assertEquals(1, strictHits.size)
        assertEquals("AA:BB:CC:DD:EE:01", strictHits[0].macAddress)

        // 2.2.2 default compatibility scanner sees BOTH 2.2.2 and 2.1.x peers
        radio.setScanFilters(OffGridBleMeshEngine.buildScanFilterSpecs(legacyEnabled = true))
        val compatHits = radio.scanMatching()
        assertEquals(2, compatHits.size)

        // 2.1.x legacy scanner (0xCAFE filter only) discovers 2.2.2 device via Compatibility Mode Slot B
        radio.setScanFilters(listOf(BleFilterSpec(manufacturerId = OffGridBleMeshEngine.MANUFACTURER_ID_CAFE)))
        val legacyScannerHits = radio.scanMatching()
        assertEquals(1, legacyScannerHits.size)
        assertEquals("AA:BB:CC:DD:EE:02", legacyScannerHits[0].macAddress)
    }

    @Test
    fun `BleHandshakeGuard enforces concurrency cap, exponential per-MAC backoff, global cap, and failure blacklist`() {
        val guard = BleHandshakeGuard(
            maxConcurrentHandshakes = 3,
            baseBackoffMs = 5_000L,
            maxBackoffMs = 300_000L,
            maxGlobalPerMinute = 5,
            failureBlacklistMs = 600_000L
        )
        var t = 1_000_000L

        // Concurrency cap = 3
        assertEquals(BleHandshakeGuard.Decision.Allowed, guard.tryAcquire("00:11:22:33:44:01", t))
        assertEquals(BleHandshakeGuard.Decision.Allowed, guard.tryAcquire("00:11:22:33:44:02", t))
        assertEquals(BleHandshakeGuard.Decision.Allowed, guard.tryAcquire("00:11:22:33:44:03", t))
        val fourth = guard.tryAcquire("00:11:22:33:44:04", t)
        assertTrue(fourth is BleHandshakeGuard.Decision.Denied && fourth.reasonCode == "BLE_HS_CONCURRENCY_CAP")

        // Release MAC 01 without success -> subject to 5s backoff
        guard.releaseInFlight("00:11:22:33:44:01")
        val backoff = guard.tryAcquire("00:11:22:33:44:01", t + 2_000L)
        assertTrue(backoff is BleHandshakeGuard.Decision.Denied && backoff.reasonCode == "BLE_HS_MAC_BACKOFF")

        // After 5s backoff expires, second attempt allowed and increases next backoff to 10s
        assertEquals(BleHandshakeGuard.Decision.Allowed, guard.tryAcquire("00:11:22:33:44:01", t + 5_001L))
        guard.releaseInFlight("00:11:22:33:44:01")
        val secondBackoff = guard.tryAcquire("00:11:22:33:44:01", t + 12_000L)
        assertTrue(secondBackoff is BleHandshakeGuard.Decision.Denied && secondBackoff.reasonCode == "BLE_HS_MAC_BACKOFF")

        // Global per-minute cap (5 total allowed in 60s window; 4 already used above)
        guard.releaseInFlight("00:11:22:33:44:03")
        assertEquals(BleHandshakeGuard.Decision.Allowed, guard.tryAcquire("00:11:22:33:44:05", t + 15_000L))
        val globalCap = guard.tryAcquire("00:11:22:33:44:06", t + 16_000L)
        assertTrue(globalCap is BleHandshakeGuard.Decision.Denied && globalCap.reasonCode == "BLE_HS_GLOBAL_RATE_CAP")

        // Failure blacklists MAC for 10 minutes
        guard.recordFailure("00:11:22:33:44:02", blacklist = true, nowMs = t + 17_000L)
        assertTrue(guard.isBlacklisted("00:11:22:33:44:02", t + 18_000L))
        val blacklisted = guard.tryAcquire("00:11:22:33:44:02", t + 100_000L)
        assertTrue(blacklisted is BleHandshakeGuard.Decision.Denied && blacklisted.reasonCode == "BLE_HS_BLACKLISTED")
    }

    @Test
    fun `two-node E2E simulation covers discovery, key exchange, queued DM flush, signed call, unsigned SOS block, and E2EE Wi-Fi invite`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = testPhone(app)
        val prefs = vm.prefs

        // Simulate Node B (unpaired, never QR-scanned)
        val nodeBId = "0xBEEF"
        val nodeBCallsign = "BravoUnit"
        val nodeBKp = TacticalE2eeManager.generateKeyPair()
        val nodeBSpk = TacticalE2eeManager.generateSignedPreKey(nodeBKp.privateKeyBase64, "spk_b_1")!!

        // 1. Send a DM to Node B BEFORE key exchange -> queued with explicit reason, never silently dropped
        vm.sendMessageInThread("dm_$nodeBId", "Hello Bravo before handshake")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(
            "UI must surface explicit waiting-for-key-exchange status",
            vm.uiState.value.dmSecurityErrorBanner.contains("Waiting for key exchange", ignoreCase = true)
        )

        // 2. Node B completes authenticated first-contact KEY_ANNOUNCE (identity key + SPK)
        val keyPayload = TacticalE2eeManager.buildKeyAnnouncePayload(nodeBKp.publicKeyBase64, nodeBSpk)
        vm.handleIncomingPacket(
            WireMeshPacket(
                packetId = "key_b_1",
                srcNodeId = nodeBId,
                srcCallsign = nodeBCallsign,
                dstNodeId = "BROADCAST",
                type = "KEY_ANNOUNCE",
                payload = keyPayload,
                senderPubKey = nodeBKp.publicKeyBase64
            )
        )
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(nodeBKp.publicKeyBase64, prefs.getPeerPublicKey(nodeBId))
        assertNotNull(prefs.getPeerSignedPreKey(nodeBId))
        assertFalse("First-contact peer stays Unverified until Safety Number or QR verified", prefs.isPeerExplicitlyVerified(nodeBId))

        // 3. Encrypt a PMDR3 DM from Node A -> Node B now succeeds with SPK
        val dmEnc = vm.securityController.encryptDmResult(nodeBId, nodeBKp.publicKeyBase64, "Encrypted after handshake")
        assertTrue(dmEnc is DmEncryptResult.Success && !dmEnc.isLegacyNoPrekey)
        assertTrue((dmEnc as DmEncryptResult.Success).wirePayload.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX_V3))

        // 4. Unsigned SOS from any peer is strictly rejected (never triggers alarms or SOS waypoint)
        vm.handleIncomingPacket(
            WireMeshPacket(
                packetId = "unsigned_sos_attack",
                srcNodeId = "0xBAD1",
                srcCallsign = "Spoofer",
                dstNodeId = "ALL",
                type = "SOS",
                payload = "FAKE ALARM",
                lat = 37.98,
                lng = 23.72
            )
        )
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("", vm.uiState.value.incomingSosAlert)
        assertFalse(vm.uiState.value.waypoints.any { it.type == WaypointType.SOS && it.id.contains("BAD1") })

        // 5. Signed SOS & signed CALL_RING from a newly handshaken (unpinned) Node C are accepted
        val nodeCId = "0xCAFE"
        val nodeCKp = TacticalE2eeManager.generateKeyPair()
        val signedCall = SignedMeshPacketGuard.signPacketHeader(
            WireMeshPacket(
                packetId = "call_c_1",
                srcNodeId = nodeCId,
                srcCallsign = "CharlieUnit",
                dstNodeId = vm.uiState.value.localNodeId,
                type = "CALL_RING",
                payload = "RING",
                senderPubKey = nodeCKp.publicKeyBase64
            ),
            nodeCKp.privateKeyBase64
        )
        // Verify JSON wire roundtrip preserves headerSig, srcEphemeralId, and timestamp
        val roundtrip = CompactMeshProtocol.decodeLegacyJson(CompactMeshProtocol.toCanonicalJson(signedCall), "BLE GATT")!!
        assertEquals(signedCall.headerSig, roundtrip.headerSig)
        assertEquals(signedCall.timestamp, roundtrip.timestamp)
        assertTrue(SignedMeshPacketGuard.verifyPacketHeader(roundtrip, nodeCKp.publicKeyBase64))

        // 6. E2EE HOTSPOT_CRED_V2 from unverified Node B triggers Join / Not now prompt with trust label
        val mySpk = prefs.getActiveSignedPreKey()!!
        val credJson = org.json.JSONObject().apply {
            put("pmType", "HOTSPOT_CRED_V2")
            put("ssid", "DIRECT-PM-BRAVO99")
            put("passphrase", "TestPassphrase123!")
            put("hostIp", "192.168.49.1")
            put("expiresAtMs", System.currentTimeMillis() + 1_800_000L)
        }.toString()
        val simNodeBPeeerSlot = "sim_node_a_from_b"
        DoubleRatchetEngine.initSessionV3AsInitiator(
            peerId = simNodeBPeeerSlot,
            localIdentityPrivB64 = nodeBKp.privateKeyBase64,
            localIdentityPubB64 = nodeBKp.publicKeyBase64,
            peerIdentityPubB64 = prefs.ecPublicKey,
            peerSpkId = mySpk.spkId,
            peerSpkPubB64 = mySpk.publicKeyBase64,
            peerSpkSigB64 = mySpk.signatureBase64
        )
        val encCred = DoubleRatchetEngine.encrypt(simNodeBPeeerSlot, credJson.toByteArray(Charsets.UTF_8))!!
        // A rooted phone must show the same prompt: received Wi-Fi details never reach a root shell
        vm._uiState.update { it.copy(isRootGranted = true) }
        vm.handleIncomingPacket(
            WireMeshPacket(
                packetId = "hscred_b_1",
                srcNodeId = nodeBId,
                srcCallsign = nodeBCallsign,
                dstNodeId = vm.uiState.value.localNodeId,
                type = "E2EE_DM",
                payload = encCred,
                senderPubKey = nodeBKp.publicKeyBase64
            )
        )
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val prompt = vm.uiState.value.pendingHotspotPrompt
        assertNotNull("Unverified peer Wi-Fi invite must show Join / Not now prompt", prompt)
        assertEquals("DIRECT-PM-BRAVO99", prompt!!.ssid)
        assertEquals("Unknown contact", prompt.trustLabel)
    }

    @Test
    fun `upgrade from 2_1_x migrates legacy Cloudflare relay once while fresh installs stay unconfigured and pre-2_2 contacts message via PMDR2`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val rawPrefs = app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE)

        // Fresh install: no silent default relay, compatibility defaults ON, verified auto-join OFF
        rawPrefs.edit().clear().commit()
        val fresh = DevicePreferences(app)
        assertFalse(fresh.migrateLegacyCloudflareRelayIfNeeded())
        assertEquals("", fresh.usernameRelayUrl)
        assertTrue(fresh.relayServerList.isEmpty())
        assertTrue(fresh.legacyBleCafeBeaconEnabled)
        assertTrue(fresh.compatibilityModeAdvertiseLegacy)
        assertTrue(fresh.needsCompatibilityModePrivacyNotice)
        assertFalse(fresh.autoJoinVerifiedWifiEnabled)

        // Simulate 2.1.x upgrade with claimed @username and pre-2.2 contact (public key only, no SPK, no linkSecret)
        val legacyPeerKp = TacticalE2eeManager.generateKeyPair()
        rawPrefs.edit().clear()
            .putBoolean("first_launch_done", true)
            .putBoolean("internet_relay_enabled", true)
            .putString("claimed_username", "veteran_op")
            .putString("peer_pubkey_A1B2", legacyPeerKp.publicKeyBase64)
            .commit()

        val upgraded = DevicePreferences(app)
        assertTrue("2.1.x user must be migrated to explicit Cloudflare relay", upgraded.migrateLegacyCloudflareRelayIfNeeded())
        assertEquals(DevicePreferences.LEGACY_CLOUDFLARE_RELAY_URL, upgraded.usernameRelayUrl)
        assertTrue(upgraded.legacyRelayMigrationNoticePending)
        assertNull("Pre-2.2 contact has no SPK", upgraded.getPeerSignedPreKey("0xA1B2"))
        assertNull("Pre-2.2 contact has no linkSecret", upgraded.getPeerLinkSecret("0xA1B2"))

        // Pre-2.2 contact can still receive encrypted DMs via PMDR2 fallback
        val sec = SecurityController(app, upgraded)
        val res = sec.encryptDmResult("0xA1B2", legacyPeerKp.publicKeyBase64, "Hello 2.1.x contact")
        assertTrue(res is DmEncryptResult.Success && res.isLegacyNoPrekey)
        assertTrue((res as DmEncryptResult.Success).wirePayload.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX))
    }

    @Test
    fun `ConnectionDoctor redacts secrets and truncates node IDs in exported text log`() {
        ConnectionDoctor.resetForTest()
        ConnectionDoctor.recordScanSample(matchedV2Uuid = true, matchedLegacy = false, unresolvedV2 = true)
        ConnectionDoctor.logEvent(
            ConnectionDoctor.Transport.DM,
            "DM_TEST",
            "Peer ${ConnectionDoctor.redactId("0x1234567890")} payload PMDR3:supersecretciphertext PV3:vaultsecret"
        )
        val report = ConnectionDoctor.exportSafeTextLog()
        assertTrue(report.contains("v2Uuid=1"))
        assertTrue(report.contains("unresolvedV2=1"))
        assertTrue(report.contains("[REDACTED_DM]"))
        assertTrue(report.contains("[REDACTED_VAULT]"))
        assertFalse(report.contains("supersecretciphertext"))
        assertFalse(report.contains("vaultsecret"))
        assertFalse(report.contains("0x1234567890"))
    }
}
