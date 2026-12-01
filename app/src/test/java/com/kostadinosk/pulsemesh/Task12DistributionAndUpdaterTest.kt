// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.service.AppUpdateChecker
import com.kostadinosk.pulsemesh.util.DevicePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Task12DistributionAndUpdaterTest {

    @Test
    fun updateFeedUrl_defaultsToGithubAndAcceptsCustomHttpsMirror() {
        assertEquals(AppUpdateChecker.DEFAULT_UPDATE_FEED_URL, AppUpdateChecker.resolveUpdateFeedUrl(""))
        assertEquals(AppUpdateChecker.DEFAULT_UPDATE_FEED_URL, AppUpdateChecker.resolveUpdateFeedUrl(null))
        assertEquals(
            "https://codeberg.org/api/v1/repos/org/PulseMesh/releases/latest",
            AppUpdateChecker.resolveUpdateFeedUrl("https://codeberg.org/api/v1/repos/org/PulseMesh/releases/latest")
        )
        // Reject insecure non-loopback HTTP feed URLs
        assertEquals(
            AppUpdateChecker.DEFAULT_UPDATE_FEED_URL,
            AppUpdateChecker.resolveUpdateFeedUrl("http://evil.example.com/releases.json")
        )
    }

    @Test
    fun customUpdateFeedJson_parsesFlavorAssetAndSha256Sidecar() {
        val mirrorJson = """
            {
              "tag_name": "v2.2.0",
              "name": "PulseMesh v2.2.0",
              "html_url": "https://mirror.example.org/releases/v2.2.0",
              "body": "Self-hosted mirror release",
              "assets": [
                {
                  "name": "app-lite-release.apk",
                  "browser_download_url": "https://mirror.example.org/app-lite-release.apk",
                  "size": 3400000
                },
                {
                  "name": "app-lite-release.apk.sha256",
                  "browser_download_url": "https://mirror.example.org/app-lite-release.apk.sha256"
                }
              ]
            }
        """.trimIndent()
        val info = AppUpdateChecker.parseReleaseJson(mirrorJson, currentVersion = "2.1.8", flavorTier = "lite")
        assertNotNull(info)
        assertEquals("2.2.0", info!!.latestVersion)
        assertEquals("https://mirror.example.org/app-lite-release.apk", info.apkDownloadUrl)
        assertEquals("https://mirror.example.org/app-lite-release.apk.sha256", info.sha256Url)
    }

    @Test
    fun devicePreferences_persistsCustomUpdateFeedUrl() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE).edit().clear().commit()
        val prefs = DevicePreferences(app)
        assertEquals("", prefs.customUpdateFeedUrl)
        prefs.customUpdateFeedUrl = "https://mirror.example.org/releases.json"
        assertEquals("https://mirror.example.org/releases.json", prefs.customUpdateFeedUrl)
        assertTrue(BuildConfig.SELF_UPDATER_ENABLED)
    }
}
