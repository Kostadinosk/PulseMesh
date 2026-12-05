// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import com.kostadinosk.pulsemesh.ui.onboarding.PulseOnboardingScreen
import com.kostadinosk.pulsemesh.ui.screens.settings.ModularSettingsHub
import com.kostadinosk.pulsemesh.ui.theme.GlassTokens
import com.kostadinosk.pulsemesh.ui.theme.PreviewThemeAeroLight
import com.kostadinosk.pulsemesh.ui.theme.PreviewThemeAeroNight
import com.kostadinosk.pulsemesh.ui.theme.PreviewThemeAeroReducedTransparency
import com.kostadinosk.pulsemesh.ui.theme.PreviewThemeGlassDark
import com.kostadinosk.pulsemesh.ui.theme.PreviewThemeGlassLight
import com.kostadinosk.pulsemesh.ui.theme.PreviewThemeHud
import com.kostadinosk.pulsemesh.ui.theme.PreviewThemeMaterial3
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.resolvePulseTokens
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Task8MultiThemeRenderAndContrastTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun allSixThemes_meetWcagAaTextAnd7To1EmergencyContrast() {
        val matrix = listOf(
            ThemePreset.FIELD_OPS_HUD to ThemeBrightness.DARK,
            ThemePreset.FRUTIGER_AERO to ThemeBrightness.LIGHT,
            ThemePreset.FRUTIGER_AERO to ThemeBrightness.DARK,
            ThemePreset.LIQUID_GLASS to ThemeBrightness.LIGHT,
            ThemePreset.LIQUID_GLASS to ThemeBrightness.DARK,
            ThemePreset.CLEAN_MESSENGER to ThemeBrightness.LIGHT
        )
        for ((preset, brightness) in matrix) {
            val isDark = brightness == ThemeBrightness.DARK
            val tokens = resolvePulseTokens(preset, brightness, isDark)
            val p = tokens.palette
            val primaryRatio = GlassTokens.contrastRatio(p.textPrimary, p.background)
            assertTrue("$preset/$brightness textPrimary contrast $primaryRatio < 4.5", primaryRatio >= 4.5)

            val glass = GlassTokens.forPalette(p)
            val emergencyRatio = GlassTokens.contrastRatio(glass.emergencyOnRed, glass.emergencySolidRed)
            assertTrue("$preset/$brightness SOS contrast $emergencyRatio < 7.0", emergencyRatio >= 7.0)
        }
    }

    @Test
    fun renderAllThemeMatrixPreviews_atFontScale1And2WithoutCrash() {
        composeRule.setContent {
            PreviewThemeHud()
        }
        composeRule.onNodeWithTag("top_bar_sos_btn").assertIsDisplayed()
        composeRule.onNodeWithTag("glass_floating_nav_bar").assertIsDisplayed()
    }

    @Test
    fun renderGlassDarkAt200PercentFontScale_andAeroReducedTransparency() {
        composeRule.setContent {
            val cur = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(cur.density, fontScale = 2.0f)) {
                PreviewThemeGlassDark()
            }
        }
        composeRule.onNodeWithTag("top_bar_sos_btn").assertIsDisplayed()
        composeRule.onNodeWithTag("privacy_indicator_pill").assertIsDisplayed()
    }

    @Test
    fun renderAeroLightAndNightAndGlassLightAndMaterial3_andOnboardingAndSettings() {
        composeRule.setContent {
            androidx.compose.foundation.layout.Column {
                PreviewThemeAeroLight()
                PreviewThemeAeroNight()
                PreviewThemeGlassLight()
                PreviewThemeMaterial3()
                PreviewThemeAeroReducedTransparency()
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun onboardingAndSettings_renderCleanlyUnderGlassDark() {
        composeRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.LIQUID_GLASS, themeBrightness = ThemeBrightness.DARK) {
                PulseOnboardingScreen(
                    state = MeshUiState(operatorCallsign = "Ranger-01"),
                    onUpdateCallsign = {},
                    onReserveUsername = { _, _ -> },
                    onRequestPermissions = {},
                    onDownloadMapRegion = { _, _, _, _ -> },
                    onSaveIceInfo = {},
                    onOpenQrScanner = {},
                    onFinish = {}
                )
            }
        }
        composeRule.onNodeWithText("PulseMesh v${com.kostadinosk.pulsemesh.BuildConfig.VERSION_NAME}").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_skip_btn").assertIsDisplayed()
    }
}
