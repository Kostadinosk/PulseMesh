// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.util.DevicePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** v2.2.6: fresh installs start in Hybrid mode with the community blind relay; nobody's old choice changes. */
@RunWith(RobolectricTestRunner::class)
class HybridDefaultTest {
    private fun prefs() = DevicePreferences(ApplicationProvider.getApplicationContext<Application>())

    @Test fun freshInstallGetsHybridAndThePrebuiltRelay() {
        val p = prefs()
        assertTrue(p.applyHybridDefaultsForFreshInstall())
        assertTrue(p.isInternetEnabled)
        assertFalse(p.isPureOffGrid)
        assertTrue(p.internetGatewayBridgeEnabled)
        assertEquals(DevicePreferences.LEGACY_CLOUDFLARE_RELAY_URL, p.usernameRelayUrl)
        assertTrue(p.relayServerList.any { it.url == DevicePreferences.LEGACY_CLOUDFLARE_RELAY_URL })
        assertTrue("a first-run notice must be pending", p.hybridDefaultNoticePending)
    }

    @Test fun runsOnlyOnce() {
        val p = prefs()
        assertTrue(p.applyHybridDefaultsForFreshInstall())
        p.isInternetEnabled = false
        p.usernameRelayUrl = ""
        assertFalse(p.applyHybridDefaultsForFreshInstall())
        assertFalse("a later run must not turn Hybrid back on", p.isInternetEnabled)
    }

    @Test fun existingUserWhoChoseOffGridIsLeftAlone() {
        val p = prefs()
        p.isFirstLaunchCompleted = true
        p.isInternetEnabled = false
        assertFalse(p.applyHybridDefaultsForFreshInstall())
        assertFalse(p.isInternetEnabled)
        assertEquals("", p.usernameRelayUrl)
        assertFalse(p.hybridDefaultNoticePending)
    }

    @Test fun existingUserWithAUsernameIsLeftAlone() {
        val p = prefs()
        p.claimedUsername = "kkourtis"
        assertFalse(p.applyHybridDefaultsForFreshInstall())
        assertFalse(p.isInternetEnabled)
        assertEquals("", p.usernameRelayUrl)
    }

    @Test fun existingUserWithNoRelayChoiceIsNotGivenOne() {
        val p = prefs()
        p.usernameRelayUrl = DevicePreferences.LEGACY_CLOUDFLARE_RELAY_URL
        assertFalse(p.applyHybridDefaultsForFreshInstall())
        assertEquals(DevicePreferences.LEGACY_CLOUDFLARE_RELAY_URL, p.usernameRelayUrl)
    }
}
