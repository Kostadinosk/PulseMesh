// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.ui.components.ContactVerificationBadge
import com.kostadinosk.pulsemesh.ui.components.GloveQuickStatusBar
import com.kostadinosk.pulsemesh.ui.components.PrivacyIndicatorPill
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Task6InformationArchitectureTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun simpleMode_isDefaultInDevicePreferences() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE).edit().clear().commit()
        val prefs = DevicePreferences(app)
        assertFalse("Simple mode must be default (advancedUiMode == false)", prefs.advancedUiMode)
        prefs.advancedUiMode = true
        assertTrue(prefs.advancedUiMode)
    }

    @Test
    fun privacyIndicatorPill_opensDetailDialogOnTap() {
        composeRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.LIQUID_GLASS, themeBrightness = ThemeBrightness.DARK) {
                PrivacyIndicatorPill(
                    locationShareMode = LocationShareMode.OFF,
                    isInternetRelayActive = false,
                    activeLinkLabel = "BLE L2CAP"
                )
            }
        }
        composeRule.onNodeWithTag("privacy_indicator_pill").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Privacy & Active Link").assertIsDisplayed()
    }

    @Test
    fun contactVerificationBadge_andGloveQuickStatusBar_workAsExpected() {
        var openedVerify = false
        var sentPresetId = ""
        composeRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.FRUTIGER_AERO, themeBrightness = ThemeBrightness.LIGHT) {
                androidx.compose.foundation.layout.Column {
                    ContactVerificationBadge(
                        isVerified = false,
                        onClickCompareSafetyNumber = { openedVerify = true }
                    )
                    GloveQuickStatusBar(onSendStatus = { sentPresetId = it.id })
                }
            }
        }
        composeRule.onNodeWithTag("contact_unverified_badge").performClick()
        assertTrue(openedVerify)

        composeRule.onNodeWithTag("quick_status_ok").performClick()
        assertEquals("ok", sentPresetId)
    }
}
