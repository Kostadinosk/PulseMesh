// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.ui.components.ContactVerificationBadge
import com.kostadinosk.pulsemesh.ui.components.GlassFloatingNavBar
import com.kostadinosk.pulsemesh.ui.components.GlassNavDestination
import com.kostadinosk.pulsemesh.ui.components.GloveQuickStatusBar
import com.kostadinosk.pulsemesh.ui.components.PrivacyIndicatorPill
import com.kostadinosk.pulsemesh.ui.components.PulseMeshTopBar
import com.kostadinosk.pulsemesh.ui.screens.settings.ModularSettingsHub
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

@Composable
private fun PreviewShell(
    preset: ThemePreset,
    brightness: ThemeBrightness,
    reduceTransparency: Boolean = false
) {
    val sampleState = MeshUiState(
        operatorCallsign = "Ranger-01",
        claimedUsername = "ranger01",
        activePeerCount = 3,
        isInternetEnabled = false,
        realBatteryPercent = 86,
        locationShareMode = LocationShareMode.OFF
    )
    PulseMeshTheme(
        themePreset = preset,
        themeBrightness = brightness,
        reduceTransparency = reduceTransparency
    ) {
        val p = LocalPulsePalette.current
        Box(modifier = Modifier.fillMaxSize().aeroCanvasBackground(p)) {
            if (p.isAero) {
                AeroAtmosphereBackground()
            }
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PulseMeshTopBar(state = sampleState)
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PrivacyIndicatorPill(
                            locationShareMode = LocationShareMode.OFF,
                            isInternetRelayActive = false,
                            activeLinkLabel = "BLE L2CAP"
                        )
                        ContactVerificationBadge(isVerified = true, onClickCompareSafetyNumber = {})
                        GloveQuickStatusBar(onSendStatus = {})
                    }
                }
                GlassFloatingNavBar(
                    destinations = listOf(
                        GlassNavDestination(0, "Chats", Icons.Default.Chat),
                        GlassNavDestination(1, "Map", Icons.Default.Map),
                        GlassNavDestination(2, "Voice", Icons.Default.Phone),
                        GlassNavDestination(3, "Settings", Icons.Default.Settings)
                    ),
                    selectedIndex = 0,
                    onSelect = {}
                )
            }
        }
    }
}

@Preview(name = "1. Field Ops HUD (1.0x)", showBackground = true, fontScale = 1.0f)
@Composable
fun PreviewThemeHud() = PreviewShell(ThemePreset.FIELD_OPS_HUD, ThemeBrightness.DARK)

@Preview(name = "2. Frutiger Aero Light (1.0x)", showBackground = true, fontScale = 1.0f)
@Composable
fun PreviewThemeAeroLight() = PreviewShell(ThemePreset.FRUTIGER_AERO, ThemeBrightness.LIGHT)

@Preview(name = "3. Aero Night (1.0x)", showBackground = true, fontScale = 1.0f)
@Composable
fun PreviewThemeAeroNight() = PreviewShell(ThemePreset.FRUTIGER_AERO, ThemeBrightness.DARK)

@Preview(name = "4. Glass Light (1.0x)", showBackground = true, fontScale = 1.0f)
@Composable
fun PreviewThemeGlassLight() = PreviewShell(ThemePreset.LIQUID_GLASS, ThemeBrightness.LIGHT)

@Preview(name = "5. Glass Dark (1.0x)", showBackground = true, fontScale = 1.0f)
@Composable
fun PreviewThemeGlassDark() = PreviewShell(ThemePreset.LIQUID_GLASS, ThemeBrightness.DARK)

@Preview(name = "6. Material 3 (1.0x)", showBackground = true, fontScale = 1.0f)
@Composable
fun PreviewThemeMaterial3() = PreviewShell(ThemePreset.CLEAN_MESSENGER, ThemeBrightness.LIGHT)

@Preview(name = "7. Glass Dark (2.0x Font Scale)", showBackground = true, fontScale = 2.0f)
@Composable
fun PreviewThemeGlassDark200() = PreviewShell(ThemePreset.LIQUID_GLASS, ThemeBrightness.DARK)

@Preview(name = "8. Aero Light (Reduce Transparency ON)", showBackground = true, fontScale = 1.0f)
@Composable
fun PreviewThemeAeroReducedTransparency() = PreviewShell(ThemePreset.FRUTIGER_AERO, ThemeBrightness.LIGHT, reduceTransparency = true)

@Preview(name = "9. Settings Hub (Glass Dark)", showBackground = true)
@Composable
fun PreviewSettingsHubGlassDark() {
    PulseMeshTheme(themePreset = ThemePreset.LIQUID_GLASS, themeBrightness = ThemeBrightness.DARK) {
        ModularSettingsHub(
            state = MeshUiState(operatorCallsign = "@kkourtis", claimedUsername = "kkourtis"),
            activeDestination = null,
            onNavigate = {},
            subScreenContent = {}
        )
    }
}
