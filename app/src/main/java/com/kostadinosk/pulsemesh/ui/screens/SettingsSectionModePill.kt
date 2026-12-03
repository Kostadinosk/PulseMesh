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
internal fun ColumnScope.SettingsModePill(
    state: MeshUiState,
    onToggleSimpleMode: () -> Unit,
    modifier: Modifier,
) {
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
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    if (p.isAero) {
                        AeroGlossBadgeIcon(
                            imageVector = if (state.isSimpleMode) Icons.Default.CheckCircle else Icons.Default.Tune,
                            accentColor = if (state.isSimpleMode) p.cyan else p.amber,
                            contentDescription = "App Mode",
                            badgeSize = 32.dp,
                            iconSize = 17.dp,
                        )
                    } else {
                        Icon(
                            imageVector = if (state.isSimpleMode) Icons.Default.CheckCircle else Icons.Default.Tune,
                            contentDescription = "App Mode",
                            tint = if (state.isSimpleMode) p.cyan else p.amber,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = if (state.isSimpleMode) {
                                if (isGreek) "Διάταξη: Απλή Λειτουργία" else "UI Layout: Easy Mode"
                            } else {
                                if (isGreek) "Διάταξη: Λειτουργία Pro" else "UI Layout: Pro Mode"
                            },
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = p.textPrimary
                            )
                        )
                        Text(
                            text = if (isGreek) "Πάτησε για εναλλαγή Easy / Pro" else "Tap to switch instantly between Easy Mode and Pro Mode",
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
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = if (state.isSimpleMode) "MODE: EASY" else "MODE: PRO",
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
