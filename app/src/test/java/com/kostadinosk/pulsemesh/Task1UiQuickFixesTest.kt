// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.kostadinosk.pulsemesh.ui.components.PulseMeshTopBar
import com.kostadinosk.pulsemesh.ui.screens.deriveAvatarInitials
import com.kostadinosk.pulsemesh.ui.screens.settings.ModularSettingsHub
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Task1UiQuickFixesTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun deriveAvatarInitials_usesDisplayNameNotHexId() {
        assertEquals("NI", deriveAvatarInitials("@nikos", "0x12EC"))
        assertEquals("AB", deriveAvatarInitials("Alpha Bravo", "0x99FF"))
        assertEquals("EC", deriveAvatarInitials("", "0x12EC"))
    }

    @Test
    fun topBar_showsPlainLanguageNearbyCountAndCleanSosLabel() {
        composeRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
                PulseMeshTopBar(
                    state = MeshUiState(
                        operatorCallsign = "Ranger-01",
                        activePeerCount = 0,
                        isInternetEnabled = true,
                        realBatteryPercent = 82
                    )
                )
            }
        }
        composeRule.onNodeWithText("Nearby: 0 people", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("SOS").assertIsDisplayed()
    }

    @Test
    fun settingsHub_deduplicatesIdenticalCallsignAndUsername() {
        composeRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
                ModularSettingsHub(
                    state = MeshUiState(
                        operatorCallsign = "@kkourtis",
                        claimedUsername = "kkourtis"
                    ),
                    activeDestination = null,
                    onNavigate = {},
                    subScreenContent = {}
                )
            }
        }
        composeRule.onNodeWithText("@kkourtis").assertIsDisplayed()
        composeRule.onNodeWithText("@kkourtis (@kkourtis)").assertDoesNotExist()
    }
}
