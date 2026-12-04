// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.service.LiveMeshNetworkService
import com.kostadinosk.pulsemesh.service.UnifiedPushReceiver
import com.kostadinosk.pulsemesh.util.DevicePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
class Task9RelayAndUnifiedPushTest {

    @Test
    fun relayConfig_hasZeroSilentDefaultAndSupportsUserEditableListAndUriImport() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE).edit().clear().commit()

        val prefs = DevicePreferences(app)
        assertEquals("Fresh install must have no silent default relay", "", prefs.usernameRelayUrl)
        assertTrue(prefs.relayServerList.isEmpty())

        val imported = DevicePreferences.parseRelayImportUri(
            "pulsemesh://relay?url=https://relay.example.org&pin=AA:BB:CC:DD&label=TeamAlpha"
        )
        assertNotNull(imported)
        assertEquals("https://relay.example.org", imported!!.url)
        assertEquals("aabbccdd", imported.certPinSha256)
        assertEquals("TeamAlpha", imported.label)

        // v2.3.0: only the default relay can be saved; imported custom relays are ignored.
        prefs.addRelayServer(imported)
        assertEquals("", prefs.usernameRelayUrl)
        assertTrue(prefs.relayServerList.isEmpty())

        val def = DevicePreferences.LEGACY_CLOUDFLARE_RELAY_URL
        prefs.addRelayServer(DevicePreferences.RelayEndpointConfig(def))
        assertEquals(def, prefs.usernameRelayUrl)
        assertEquals(1, prefs.relayServerList.size)

        prefs.removeRelayServer(def)
        assertEquals("", prefs.usernameRelayUrl)
        assertTrue(prefs.relayServerList.isEmpty())
    }

    @Test
    fun scopedUsernames_parseAndMigrateLegacyBareNames() {
        val scoped = DevicePreferences.parseScopedUsername("Alice@relay.example.org")
        assertNotNull(scoped)
        assertEquals("alice", scoped!!.localName)
        assertEquals("relay.example.org", scoped.relayHost)
        assertEquals("alice@relay.example.org", scoped.formatted())

        val migrated = DevicePreferences.migrateLegacyBareUsername("@bob_99", "https://mesh.myorg.net/")
        assertEquals("bob_99@mesh.myorg.net", migrated)

        assertNull(DevicePreferences.parseScopedUsername("ab", "relay.example.org"))
    }

    @Test
    fun certificatePinning_verifiesExactSha256MatchAndRejectsMismatch() {
        val fakeCertDer = "pulsemesh-relay-cert-der-bytes".toByteArray(Charsets.UTF_8)
        val expectedHex = MessageDigest.getInstance("SHA-256").digest(fakeCertDer)
            .joinToString("") { "%02x".format(it) }

        assertTrue(LiveMeshNetworkService.verifyCertificatePin(fakeCertDer, ""))
        assertTrue(LiveMeshNetworkService.verifyCertificatePin(fakeCertDer, expectedHex))
        assertTrue(LiveMeshNetworkService.verifyCertificatePin(fakeCertDer, expectedHex.uppercase()))
        assertFalse(LiveMeshNetworkService.verifyCertificatePin(fakeCertDer, "0".repeat(64)))
    }

    @Test
    fun unifiedPushReceiver_storesHttpsEndpointAndTriggersWakeup() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE).edit().clear().commit()

        val receiver = UnifiedPushReceiver()
        var wokeUp = false
        UnifiedPushReceiver.onWakeupPingReceived = { wokeUp = true }

        receiver.onReceive(
            app,
            Intent(UnifiedPushReceiver.ACTION_NEW_ENDPOINT).putExtra(
                UnifiedPushReceiver.EXTRA_ENDPOINT,
                "https://up.example.org/push/abc123"
            )
        )
        assertEquals("https://up.example.org/push/abc123", DevicePreferences(app).unifiedPushEndpoint)

        receiver.onReceive(app, Intent(UnifiedPushReceiver.ACTION_MESSAGE))
        assertTrue(wokeUp)

        receiver.onReceive(app, Intent(UnifiedPushReceiver.ACTION_UNREGISTERED))
        assertEquals("", DevicePreferences(app).unifiedPushEndpoint)
        UnifiedPushReceiver.onWakeupPingReceived = null
    }
}
