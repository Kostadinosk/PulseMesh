// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.kostadinosk.pulsemesh.ui.screens.settings.ModularSettingsHub
import com.kostadinosk.pulsemesh.ui.screens.settings.SettingsDestination
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Settings tab in the approved look. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsHubUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val opened = mutableListOf<SettingsDestination?>()
    private var connectHubOpened = 0

    private fun show(lang: String = "en", state: MeshUiState = MeshUiState(operatorCallsign = "Alpha", claimedUsername = "alpha01", appLanguage = lang)) =
        compose.setContent {
            PulseMeshTheme {
                var active by remember { mutableStateOf<SettingsDestination?>(null) }
                ModularSettingsHub(
                    state = state,
                    activeDestination = active,
                    onNavigate = { active = it; opened.add(it) },
                    subScreenContent = {},
                    onOpenSos = {},
                    onOpenConnectHub = { connectHubOpened++ }
                )
            }
        }

    private fun row(dest: SettingsDestination) = compose.onNodeWithTag("settings_row_${dest.name.lowercase()}")
    private fun rows(dest: SettingsDestination) = compose.onAllNodesWithTag("settings_row_${dest.name.lowercase()}")

    @Test
    fun hubShowsHeaderProfileCardPlainNamesAndVersion() {
        show()
        compose.onNodeWithText("Settings").assertIsDisplayed()
        compose.onNodeWithContentDescription("Emergency SOS", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Search settings").assertExists()
        compose.onNodeWithText("Alpha").assertExists()
        compose.onNodeWithText("@alpha01").assertExists()
        listOf("Connections and battery", "Security and privacy", "Safety and SOS", "Appearance and language", "Updates and backup", "Advanced mode")
            .forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithText("PulseMesh v${BuildConfig.VERSION_NAME}", substring = true).assertExists()
        compose.onNodeWithTag("privacy_indicator_pill").assertExists()
    }

    @Test
    fun everyCategoryOpensAndAdvancedSwitchRevealsRadioLab() {
        show()
        rows(SettingsDestination.RADIO_LAB).assertCountEquals(0)
        compose.onNodeWithTag("settings_advanced_mode_switch").performScrollTo().performClick()
        SettingsDestination.entries.forEach { dest ->
            // Profile opens from the card at the top, which replaced its row.
            val entry = if (dest == SettingsDestination.PROFILE) compose.onNodeWithTag("settings_profile_card") else row(dest)
            entry.performScrollTo().performClick()
            assertEquals(dest, opened.last())
            compose.onNodeWithTag("settings_subscreen_${dest.name.lowercase()}").assertExists()
            compose.onNodeWithContentDescription("Emergency SOS", substring = true).assertIsDisplayed()
            compose.onNodeWithTag("settings_subscreen_back_btn").performClick()
        }
        compose.onNodeWithTag("settings_advanced_mode_switch").performScrollTo().performClick()
        rows(SettingsDestination.RADIO_LAB).assertCountEquals(0)
    }

    @Test
    fun profileCardOpensProfile() {
        show()
        compose.onNodeWithTag("settings_profile_card").performClick()
        assertEquals(SettingsDestination.PROFILE, opened.last())
    }

    @Test
    fun connectAndShareIsOnTheProfileCard() {
        show()
        compose.onNodeWithTag("settings_menu_connect").performClick()
        assertEquals(1, connectHubOpened)
        assertEquals(emptyList<SettingsDestination?>(), opened)
    }

    @Test
    fun searchResultsSayWhatIsInside() {
        show()
        compose.onNodeWithTag("settings_home_search_input").performTextInput("lock")
        compose.onNodeWithText("App lock, keys, location sharing").assertExists()
    }

    @Test
    fun searchFindsAHiddenCategory() {
        show()
        compose.onNodeWithTag("settings_home_search_input").performTextInput("sniffer")
        row(SettingsDestination.RADIO_LAB).assertExists()
        rows(SettingsDestination.PROFILE).assertCountEquals(0)
    }

    @Test
    fun greekTexts() {
        show(lang = "el")
        listOf("Ρυθμίσεις", "Αναζήτηση ρυθμίσεων", "Ασφάλεια και απόρρητο", "Συνδέσεις και μπαταρία", "Προχωρημένη λειτουργία")
            .forEach { compose.onNodeWithText(it).assertExists() }
    }
}
