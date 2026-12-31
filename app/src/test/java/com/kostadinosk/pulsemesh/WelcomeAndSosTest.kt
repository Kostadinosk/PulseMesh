// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.Manifest
import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.service.EmergencyToolkitState
import com.kostadinosk.pulsemesh.ui.components.EmergencySosSheetContent
import com.kostadinosk.pulsemesh.ui.onboarding.PulseOnboardingScreen
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class WelcomeAndSosTest {
    @get:Rule val compose = createComposeRule()

    private var state by mutableStateOf(MeshUiState())
    private val done = mutableListOf<String>()

    private fun welcome() = compose.setContent {
        PulseMeshTheme {
            PulseOnboardingScreen(
                state, { done += "name $it" }, { u, _ -> done += "username $u" }, { done += "ask" }, { _, _, _, _ -> },
                { done += "card $it" }, { done += "scan" }, { done += "finish" }
            )
        }
    }

    private fun firstStart() = compose.setContent {
        PulseMeshTheme {
            PulseOnboardingScreen(
                state, {}, { _, _ -> }, {}, { _, _, _, _ -> }, {}, {}, { done += "finish" },
                onSelectLanguage = {
                    done += it
                    state = state.copy(appLanguage = it)
                }
            )
        }
    }

    @Test
    fun `the first start asks for the language, and everything after it is in that language`() {
        firstStart()
        compose.onNodeWithText("Choose your language").assertIsDisplayed()
        compose.onNodeWithText("Επιλέξτε γλώσσα").assertIsDisplayed()
        compose.onNodeWithTag("onboarding_skip_btn").assertDoesNotExist()
        click("onboarding_language_el")
        compose.onNodeWithText("Μιλήστε χωρίς internet").assertIsDisplayed()
        compose.onNodeWithTag("onboarding_back_btn").performClick()
        click("onboarding_language_en")
        compose.onNodeWithText("Talk without internet").assertIsDisplayed()
        assertEquals(listOf("el", "en"), done)
    }

    @Test
    @Config(qualifiers = "+el")
    fun `a Greek phone is asked in Greek first`() {
        firstStart()
        val greek = compose.onNodeWithTag("onboarding_language_el").fetchSemanticsNode().boundsInRoot.top
        assertTrue(greek < compose.onNodeWithTag("onboarding_language_en").fetchSemanticsNode().boundsInRoot.top)
    }

    private fun sos(scale: Float = 1f) = compose.setContent {
        PulseMeshTheme {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                EmergencySosSheetContent(
                    state, EmergencyToolkitState(torchAvailable = true), { done += "close" }, { done += "toggle" }, { done += "safe" },
                    { done += "light" }, { done += "siren" }, {}, { done += "card" }
                )
            }
        }
    }

    private fun click(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    @Test
    fun `the quick way needs only a name`() {
        welcome()
        click("onboarding_track_fast")
        compose.onNodeWithTag("onboarding_callsign_input").performTextInput("Kostas")
        click("onboarding_next_btn")
        click("onboarding_next_btn")
        compose.onNodeWithText("You are ready").assertIsDisplayed()
        click("onboarding_next_btn")
        assertEquals(listOf("name Kostas", "finish"), done)
    }

    @Test
    fun `the full setup has a map and an emergency card, and Back returns to the welcome page`() {
        welcome()
        click("onboarding_track_custom")
        compose.onNodeWithTag("onboarding_back_btn").performClick()
        click("onboarding_track_custom")
        repeat(2) { click("onboarding_next_btn") }
        compose.onNodeWithText("Take a map with you").assertIsDisplayed()
        click("onboarding_next_btn")
        compose.onNodeWithTag("onboarding_card_input").performTextInput("O+")
        click("onboarding_next_btn")
        click("onboarding_scan_btn")
        assertEquals(listOf("card O+", "scan"), done)
    }

    @Test
    fun `somebody with a username goes straight to the login`() {
        welcome()
        click("onboarding_have_username_btn")
        compose.onNodeWithTag("onboarding_username_secret_input").assertExists()
        compose.onNodeWithTag("onboarding_callsign_input").assertDoesNotExist()
    }

    @Test
    fun `the permission page shows what Android really granted`() {
        welcome()
        click("onboarding_track_fast")
        click("onboarding_next_btn")
        click("onboarding_allow_btn")
        assertEquals(listOf("ask"), done)
        Shadows.shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(
            Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.NEARBY_WIFI_DEVICES, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS
        )
        state = state.copy(hasRequiredPermissions = true)
        compose.waitForIdle()
        compose.onNodeWithTag("onboarding_allow_btn").assertDoesNotExist()
        click("onboarding_next_btn")
        compose.onNodeWithText("You are ready").assertIsDisplayed()
    }

    @Test
    fun `the first tap starts SOS, and only its own button stops it`() {
        state = MeshUiState(nodes = listOf(MeshNode(id = "0x1", callsign = "Maria", transports = setOf("BLE"))))
        sos()
        compose.onNodeWithText("Everyone in reach will be alerted").assertIsDisplayed()
        compose.onNodeWithTag("sos_kit_broadcast_btn").assertHasClickAction().performClick()
        assertEquals(listOf("toggle"), done)
        state = state.copy(isSosActive = true)
        compose.waitForIdle()
        compose.onNodeWithTag("sos_kit_broadcast_btn").assertHasNoClickAction()
        compose.onNodeWithTag("sos_kit_stop_btn").performClick()
        assertEquals(listOf("toggle", "toggle"), done)
        click("sos_kit_safe_checkin_btn")
        assertEquals(listOf("safe", "close"), done.takeLast(2))
    }

    @Test
    fun `an unknown place, an empty card and nobody near are said as they are`() {
        sos()
        compose.onNodeWithText("Nobody in reach yet").assertExists()
        compose.onNodeWithText("Not known yet").assertExists()
        compose.onNodeWithText("Not set yet").performScrollTo().performClick()
        assertEquals(listOf("card"), done)
        state = state.copy(userLatitude = 37.9838, userLongitude = 23.7275, iceBloodType = "O+", iceEmergencyContact = "x")
        compose.waitForIdle()
        compose.onNodeWithText("37.9838°, 23.7275°").assertExists()
        compose.onNodeWithText("O+, 1 contact").assertExists()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun `SOS and Stop are on a small screen with very large text`() = alwaysVisible()

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-xhdpi")
    fun `SOS and Stop are on a sideways screen with very large text`() = alwaysVisible()

    private fun alwaysVisible() {
        sos(scale = 2f)
        compose.onNodeWithTag("sos_kit_broadcast_btn").assertIsDisplayed()
        state = state.copy(isSosActive = true)
        compose.waitForIdle()
        compose.onNodeWithTag("sos_kit_broadcast_btn").assertIsDisplayed()
        compose.onNodeWithTag("sos_kit_stop_btn").assertIsDisplayed()
    }
}
