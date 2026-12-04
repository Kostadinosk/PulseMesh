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

@RunWith(RobolectricTestRunner::class)
class CustomRelayRemovalTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val default = DevicePreferences.LEGACY_CLOUDFLARE_RELAY_URL

    private fun freshPrefs(): DevicePreferences {
        app.getSharedPreferences("pulsemesh_production_v11", 0).edit().clear().commit()
        return DevicePreferences(app)
    }

    @Test fun customUrlIsReplacedByTheDefaultAndBlankStaysOff() {
        val p = freshPrefs()
        p.usernameRelayUrl = "https://my-own.example.org"
        assertEquals(default, p.usernameRelayUrl)
        assertEquals(listOf(default), p.relayServerList.map { it.url })
        p.usernameRelayUrl = ""
        assertEquals("", p.usernameRelayUrl)
    }

    @Test fun defaultUrlMatchIgnoresCaseAndTrailingSlash() {
        assertTrue(DevicePreferences.isDefaultRelayUrl(default.uppercase() + "/"))
        assertFalse(DevicePreferences.isDefaultRelayUrl("https://relay.example.org"))
    }

    @Test fun upgradeFromACustomRelayMovesToDefaultOnceAndLeavesANotice() {
        val raw = app.getSharedPreferences(DevicePreferencesPrefsName, 0)
        freshPrefs()
        raw.edit()
            .putString("username_relay_url", "https://my-own.example.org")
            .putString("relay_server_list_json", """[{"url":"https://my-own.example.org","pin":"","label":""}]""")
            .commit()
        val p = DevicePreferences(app)
        assertTrue(p.removeCustomRelaysIfPresent())
        assertEquals(default, p.usernameRelayUrl)
        assertEquals(listOf(default), p.relayServerList.map { it.url })
        assertTrue(p.customRelayRemovedNoticePending)
        assertEquals("my-own.example.org", p.removedCustomRelayHost)
        assertFalse("runs only once", p.removeCustomRelaysIfPresent())
    }

    @Test fun upgradeWithNoRelayOrOnlyTheDefaultChangesNothingAndShowsNoNotice() {
        val p = freshPrefs()
        assertFalse(p.removeCustomRelaysIfPresent())
        assertFalse(p.customRelayRemovedNoticePending)
        assertEquals("", p.usernameRelayUrl)

        val q = freshPrefs()
        q.usernameRelayUrl = default
        assertFalse(q.removeCustomRelaysIfPresent())
        assertFalse(q.customRelayRemovedNoticePending)
        assertEquals(default, q.usernameRelayUrl)
    }

    private companion object {
        const val DevicePreferencesPrefsName = "pulsemesh_production_v11"
    }
}
