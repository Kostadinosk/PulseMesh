// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.ChipsetProfile
import com.kostadinosk.pulsemesh.model.DeviceCatalog
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.model.PhoneModelProfile
import com.kostadinosk.pulsemesh.ui.components.AeroGlossBadgeIcon
import com.kostadinosk.pulsemesh.ui.components.ProMeshRssiChartCard
import com.kostadinosk.pulsemesh.R
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.AppTheme
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.SettingsAppearance(
    state: MeshUiState,
    onRotateKeys: () -> Unit,
    onToggleLightMode: () -> Unit,
    onSelectAppTheme: (AppTheme) -> Unit,
    onToggleVolumeButtonPtt: () -> Unit,
    onSetAppLanguage: (String) -> Unit,
    onSetShowTacticalHud: (Boolean) -> Unit,
    onSetBatteryPowerProfile: (com.kostadinosk.pulsemesh.model.BatteryPowerProfile) -> Unit,
    onSetAppLockTimeout: (com.kostadinosk.pulsemesh.crypto.AppLockTimeout) -> Unit,
    onSetAppLockPin: (String) -> Unit,
    onSetBiometricUnlock: (Boolean) -> Unit,
    onClearAppLock: () -> Unit,
    modifier: Modifier,
    selectedLaneState: MutableState<String>,
) {
    val p = LocalPulsePalette.current
    val cardShape = tacticalCardShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val btnShape = tacticalButtonShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val isLightMode = state.appTheme == AppTheme.TACTICAL_LIGHT
    val isOriginalTheme = state.appTheme == AppTheme.ORIGINAL
    val isDarkAeroTheme = state.appTheme == AppTheme.FRUTIGER_AERO_DARK
    val isAeroTheme = state.appTheme == AppTheme.FRUTIGER_AERO || isDarkAeroTheme
    val isGreek = state.appLanguage == "el"
    var selectedLane by selectedLaneState
        // -------------------------------------------------------------
        // LANE 1: APPEARANCE & LANGUAGE (DEFAULT EXPANDED)
        // -------------------------------------------------------------
        if (selectedLane == "APPEARANCE") {
        Surface(
            color = if (p.isAero) Color.Transparent else p.card,
            shape = cardShape,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                when {
                    isAeroTheme -> p.cyan
                    isLightMode -> p.amber
                    isOriginalTheme -> p.emerald
                    else -> p.border
                }
            ),
            modifier = Modifier
                .fillMaxWidth()
                .aeroGlassPanel(p, cornerRadius = 22.dp)
                .testTag("settings_light_mode_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        if (p.isAero) {
                            AeroGlossBadgeIcon(
                                imageVector = if (isDarkAeroTheme) Icons.Default.NightsStay else Icons.Default.WaterDrop,
                                accentColor = p.cyan,
                                contentDescription = "Appearance Theme",
                                badgeSize = 32.dp,
                                iconSize = 17.dp,
                            )
                        } else {
                            Icon(
                                imageVector = when {
                                    isDarkAeroTheme -> Icons.Default.NightsStay
                                    isAeroTheme -> Icons.Default.WaterDrop
                                    isLightMode -> Icons.Default.LightMode
                                    isOriginalTheme -> Icons.Default.Restore
                                    else -> Icons.Default.DarkMode
                                },
                                contentDescription = "Appearance Theme",
                                tint = when {
                                    isAeroTheme -> p.cyan
                                    isLightMode -> p.amber
                                    isOriginalTheme -> p.emerald
                                    else -> p.cyan
                                },
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = when (state.appTheme) {
                                    AppTheme.FRUTIGER_AERO -> "Theme: Frutiger Aero"
                                    AppTheme.FRUTIGER_AERO_DARK -> "Theme: Frutiger Aero Dark"
                                    AppTheme.TACTICAL_LIGHT -> "Theme: Daylight Light"
                                    AppTheme.ORIGINAL -> "Theme: Original Classic"
                                    else -> "Theme: Tactical HUD Dark"
                                },
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = p.textPrimary
                                )
                            )
                            Text(
                                text = "Original, Tactical HUD, Daylight, Light Aero, or Dark Aero glass",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = p.textSecondary,
                                    fontSize = 11.sp
                                )
                            )
                        }
                    }

                    Switch(
                        checked = isLightMode,
                        onCheckedChange = { onToggleLightMode() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = p.amber,
                            uncheckedThumbColor = if (p.isAero) Color.White else Color.Black,
                            uncheckedTrackColor = p.cyan
                        ),
                        modifier = Modifier.testTag("settings_light_mode_switch")
                    )
                }

                val themeRows = listOf(
                    listOf(
                        Triple(AppTheme.ORIGINAL, "ORIGINAL", "settings_theme_original_button"),
                        Triple(AppTheme.TACTICAL_DARK, "HUD DARK", "settings_theme_hud_dark_button"),
                        Triple(AppTheme.TACTICAL_LIGHT, "DAYLIGHT", "settings_theme_light_button")
                    ),
                    listOf(
                        Triple(AppTheme.FRUTIGER_AERO, "FRUTIGER AERO", "settings_theme_aero_button"),
                        Triple(AppTheme.FRUTIGER_AERO_DARK, "DARK AERO", "settings_theme_dark_aero_button")
                    )
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (rowOptions in themeRows) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for ((themeValue, label, tag) in rowOptions) {
                                val isSelected = state.appTheme == themeValue ||
                                    (themeValue == AppTheme.TACTICAL_DARK &&
                                        state.appTheme != AppTheme.ORIGINAL &&
                                        state.appTheme != AppTheme.TACTICAL_LIGHT &&
                                        state.appTheme != AppTheme.FRUTIGER_AERO &&
                                        state.appTheme != AppTheme.FRUTIGER_AERO_DARK)
                                val activeColor = when (themeValue) {
                                    AppTheme.ORIGINAL -> p.emerald
                                    AppTheme.TACTICAL_LIGHT -> p.amber
                                    AppTheme.FRUTIGER_AERO -> p.cyan
                                    AppTheme.FRUTIGER_AERO_DARK -> Color(0xFF1986D6)
                                    else -> p.cyan
                                }
                                OutlinedButton(
                                    onClick = {
                                        onSelectAppTheme(themeValue)
                                    },
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (isSelected && p.isAero) {
                                            Color.Transparent
                                        } else if (isSelected) {
                                            activeColor.copy(alpha = 0.2f)
                                        } else {
                                            p.surfaceVariant
                                        },
                                        contentColor = if (isSelected) {
                                            if (p.isAero) Color.White else activeColor
                                        } else {
                                            p.textSecondary
                                        }
                                    ),
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.2.dp,
                                        if (isSelected) activeColor else p.border
                                    ),
                                    shape = btnShape,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 38.dp)
                                        .then(
                                            if (isSelected && p.isAero) {
                                                Modifier.aeroGlossOverlay(p, activeColor, btnShape, cornerRadius = 18.dp)
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .testTag(tag)
                                ) {
                                    Text(
                                        text = label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Multi-Language Switcher (English / Ελληνικά)
        Surface(
            color = p.card,
            shape = cardShape,
            border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isGreek) "Γλώσσα Εφαρμογής & Φωνητικών" else "App & Voice Language",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, color = p.textPrimary)
                    )
                    Text(
                        text = if (isGreek) "English ή Ελληνικά για κείμενο & φωνητικές καταστάσεις" else "Switch UI & Quick-Status voice TTS between English and Greek",
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary, fontSize = 11.sp)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = { onSetAppLanguage("en") },
                        border = androidx.compose.foundation.BorderStroke(1.dp, if (!isGreek) p.emerald else p.border),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("settings_lang_en_button")
                    ) {
                        Text("EN", fontWeight = FontWeight.Bold, color = if (!isGreek) p.emerald else p.textSecondary, fontSize = 11.sp)
                    }
                    OutlinedButton(
                        onClick = { onSetAppLanguage("el") },
                        border = androidx.compose.foundation.BorderStroke(1.dp, if (isGreek) p.cyan else p.border),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("settings_lang_el_button")
                    ) {
                        Text("ΕΛ", fontWeight = FontWeight.Bold, color = if (isGreek) p.cyan else p.textSecondary, fontSize = 11.sp)
                    }
                }
            }
        }
        } // end selectedLane == "APPEARANCE"

        com.kostadinosk.pulsemesh.ui.screens.settings.SettingsHomeScreen(
            state = state,
            onSelectAppTheme = onSelectAppTheme,
            onSetShowTacticalHud = onSetShowTacticalHud,
            onSetBatteryPowerProfile = onSetBatteryPowerProfile,
            onSetAppLockTimeout = onSetAppLockTimeout,
            onSetAppLockPin = onSetAppLockPin,
            onSetBiometricUnlock = onSetBiometricUnlock,
            onClearAppLock = onClearAppLock,
            onToggleHardwarePtt = onToggleVolumeButtonPtt,
            onRotateKeys = onRotateKeys
        )

}
