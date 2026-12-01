// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.service.BoundedPacketDedupCache
import com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine
import com.kostadinosk.pulsemesh.util.DevicePreferences
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Task2PrivacyAndBeaconsTest {

    @Test
    fun `verify locationShareMode defaults to OFF for new installs and prompts existing EXACT users once`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val rawPrefs = app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE)
        rawPrefs.edit().clear().commit()

        val freshPrefs = DevicePreferences(app)
        assertEquals("New installs must default locationShareMode to OFF", LocationShareMode.OFF, freshPrefs.locationShareMode)
        assertFalse("New installs do not need upgrade migration prompt", freshPrefs.needsLocationPrivacyMigrationPrompt)

        // Simulate existing pre-2.1.8 user with saved EXACT mode and completed first launch
        rawPrefs.edit()
            .putBoolean("first_launch_done", true)
            .putString("location_share_mode", LocationShareMode.EXACT.name)
            .remove("location_privacy_v218_prompt_acked")
            .commit()

        val upgradedPrefs = DevicePreferences(app)
        assertEquals("Existing user setting must not be silently changed", LocationShareMode.EXACT, upgradedPrefs.locationShareMode)
        assertTrue("Existing user must receive one-time privacy review prompt", upgradedPrefs.needsLocationPrivacyMigrationPrompt)

        upgradedPrefs.acknowledgeLocationPrivacyPrompt(LocationShareMode.COARSE)
        assertEquals(LocationShareMode.COARSE, upgradedPrefs.locationShareMode)
        assertFalse("Prompt must not repeat after acknowledgement", upgradedPrefs.needsLocationPrivacyMigrationPrompt)
    }

    @Test
    fun `verify minimal rotating 8-byte HMAC ephemeral beacon resolves for paired peers and rotates every 10 minutes`() {
        val keyA = TacticalE2eeManager.decodePairLinkSecretBytes(TacticalE2eeManager.generatePairLinkSecretBase64())!!
        val keyB = TacticalE2eeManager.decodePairLinkSecretBytes(TacticalE2eeManager.generatePairLinkSecretBase64())!!
        val t0 = 1_764_500_000_000L
        val tNextEpoch = t0 + OffGridBleMeshEngine.EPHEMERAL_BEACON_ROTATION_MS

        val beacon0 = OffGridBleMeshEngine.packMinimalEphemeralBeacon(keyA, t0)
        val beacon1 = OffGridBleMeshEngine.packMinimalEphemeralBeacon(keyA, tNextEpoch)

        assertEquals(9, beacon0.size)
        assertEquals(OffGridBleMeshEngine.EPHEMERAL_BEACON_VERSION, beacon0[0])
        assertFalse("Ephemeral ID must rotate between epochs", beacon0.contentEquals(beacon1))

        val pairedKeys = mapOf("0xAAAA" to keyA, "0xBBBB" to keyB)
        assertEquals("0xAAAA", OffGridBleMeshEngine.resolveEphemeralBeaconPeer(beacon0, pairedKeys, t0))
        // Clock skew tolerance (+10 min)
        assertEquals("0xAAAA", OffGridBleMeshEngine.resolveEphemeralBeaconPeer(beacon0, pairedKeys, tNextEpoch))
        // Expired (> 1 epoch skew) must not resolve
        assertNull(OffGridBleMeshEngine.resolveEphemeralBeaconPeer(beacon0, pairedKeys, t0 + 3 * OffGridBleMeshEngine.EPHEMERAL_BEACON_ROTATION_MS))
        // Unpaired key must not resolve
        val unknownKey = ByteArray(32) { 0x7F }
        val unknownBeacon = OffGridBleMeshEngine.packMinimalEphemeralBeacon(unknownKey, t0)
        assertNull(OffGridBleMeshEngine.resolveEphemeralBeaconPeer(unknownBeacon, pairedKeys, t0))
    }

    @Test
    fun `verify BoundedPacketDedupCache enforces LRU size cap and TTL expiration`() {
        val cache = BoundedPacketDedupCache(maxEntries = 3, ttlMs = 1000L)
        assertTrue(cache.markIfNew("p1", 100L))
        assertFalse("Duplicate within TTL must be rejected", cache.markIfNew("p1", 500L))
        assertTrue(cache.markIfNew("p2", 200L))
        assertTrue(cache.markIfNew("p3", 300L))
        assertEquals(3, cache.size(400L))

        // Adding p4 evicts LRU entry (p1)
        assertTrue(cache.markIfNew("p4", 400L))
        assertEquals(3, cache.size(450L))
        assertNull(cache.getTimestamp("p1", 450L))

        // After TTL expires, all entries are evicted
        assertEquals(0, cache.size(2000L))
        assertTrue(cache.markIfNew("p4", 2000L))
    }

    @Test
    fun `verify v2_1_8 existing claimed account passphrase upgrade prompt flag triggers once until upgraded`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val rawPrefs = app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE)
        rawPrefs.edit().clear().commit()

        val prefs = DevicePreferences(app)
        assertFalse("Unclaimed account must not be prompted", prefs.needsVaultPassphraseUpgradePrompt)

        prefs.claimedUsername = "legacy_op"
        assertTrue("Existing claimed account without v3 upgrade flag must be prompted", prefs.needsVaultPassphraseUpgradePrompt)

        prefs.vaultPassphraseV3Upgraded = true
        assertFalse("Completed 12-char upgrade must not re-prompt", prefs.needsVaultPassphraseUpgradePrompt)
    }
}
