// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import com.kostadinosk.pulsemesh.util.AppStrings
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.components.AeroGlossBadgeIcon
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.SettingsModePill(
    state: MeshUiState,
    onToggleSimpleMode: () -> Unit,
    modifier: Modifier,
) {
    val lang = state.appLanguage
    val p = LocalPulsePalette.current
    val cardShape = tacticalCardShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val btnShape = tacticalButtonShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val isGreek = state.appLanguage == "el"
        // -------------------------------------------------------------
        // TOP PERMANENT MODE SWITCH PILL: MODE: EASY / MODE: PRO
        // -------------------------------------------------------------
        Surface(
            color = if (p.isAero) Color.Transparent else p.card,
            shape = cardShape,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                if (state.isSimpleMode) p.cyan else p.amber
            ),
            modifier = Modifier
                .fillMaxWidth()
                .aeroGlassPanel(p, cornerRadius = 22.dp)
                .clickable { onToggleSimpleMode() }
                .testTag("settings_top_mode_toggle")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    if (p.isAero) {
                        AeroGlossBadgeIcon(
                            imageVector = if (state.isSimpleMode) Icons.Default.CheckCircle else Icons.Default.Tune,
                            accentColor = if (state.isSimpleMode) p.cyan else p.amber,
                            contentDescription = AppStrings.tr(lang, "App Mode", "Λειτουργία εφαρμογής"),
                            badgeSize = 32.dp,
                            iconSize = 17.dp,
                        )
                    } else {
                        Icon(
                            imageVector = if (state.isSimpleMode) Icons.Default.CheckCircle else Icons.Default.Tune,
                            contentDescription = AppStrings.tr(lang, "App Mode", "Λειτουργία εφαρμογής"),
                            tint = if (state.isSimpleMode) p.cyan else p.amber,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = if (state.isSimpleMode) {
                                AppStrings.tr(lang, "UI Layout: Easy Mode", "Διάταξη: Απλή Λειτουργία")
                            } else {
                                AppStrings.tr(lang, "UI Layout: Pro Mode", "Διάταξη: Λειτουργία Pro")
                            },
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = p.textPrimary
                            )
                        )
                        Text(
                            text = AppStrings.tr(lang, "Tap to switch instantly between Easy Mode and Pro Mode", "Πάτησε για εναλλαγή Easy / Pro"),
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = p.textSecondary,
                                fontSize = 11.sp
                            )
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(btnShape)
                            .background(if (state.isSimpleMode) p.cyanDim else p.amberDim)
                            .border(1.dp, if (state.isSimpleMode) p.cyan else p.amber, btnShape)
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (state.isSimpleMode) AppStrings.tr(lang, "MODE: EASY", "ΛΕΙΤΟΥΡΓΙΑ: ΑΠΛΗ") else AppStrings.tr(lang, "MODE: PRO", "ΛΕΙΤΟΥΡΓΙΑ: PRO"),
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = if (state.isSimpleMode) p.cyan else p.amber,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp
                            )
                        )
                    }
                    Switch(
                        checked = state.isSimpleMode,
                        onCheckedChange = { onToggleSimpleMode() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = if (p.isLight || p.isAero) Color.White else Color.Black,
                            checkedTrackColor = p.cyan,
                            uncheckedThumbColor = if (p.isLight || p.isAero) Color.White else Color.Black,
                            uncheckedTrackColor = p.amber
                        ),
                        modifier = Modifier.testTag("toggle_simple_mode_switch")
                    )
                }
            }
        }

}
