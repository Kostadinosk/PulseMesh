// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import com.kostadinosk.pulsemesh.util.AppStrings
import androidx.compose.animation.*
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.components.ProMeshRssiChartCard
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.SettingsLaneTopics(
    state: MeshUiState,
    modifier: Modifier,
    selectedLaneState: MutableState<String>,
) {
    val lang = state.appLanguage
    val p = LocalPulsePalette.current
    val isGreek = state.appLanguage == "el"
    var selectedLane by selectedLaneState
        // -------------------------------------------------------------
        // HORIZONTAL EXPANDABLE SETTINGS TOPIC LANES
        // -------------------------------------------------------------
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = AppStrings.tr(lang, "TAP A SETTINGS LANE TO EXPAND (SWIPE HORIZONTALLY)", "ΕΠΙΛΕΞΕ ΚΑΤΗΓΟΡΙΑ ΡΥΘΜΙΣΕΩΝ (ΣΥΡΕ ΟΡΙΖΟΝΤΙΑ)"),
                style = MaterialTheme.typography.labelSmall.copy(
                    color = p.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp
                )
            )
            data class SettingsLaneSpec(
                val id: String,
                val label: String,
                val subEn: String,
                val icon: androidx.compose.ui.graphics.vector.ImageVector,
                val accent: Color
            )
            val lanes = listOf(
                SettingsLaneSpec("IDENTITY", AppStrings.tr(lang, "IDENTITY & @USER", "ΛΟΓΑΡΙΑΣΜΟΣ"), if (state.claimedUsername.isNotBlank()) "@${state.claimedUsername}" else AppStrings.tr(lang, "QR & E2EE", "QR & E2EE"), Icons.Default.Badge, p.emerald),
                SettingsLaneSpec("RADIOS", AppStrings.tr(lang, "RADIOS & PORTAL", "ΡΑΔΙΟ & ΠΥΛΗ"), if (state.webPortalStatus.isRunning) (AppStrings.tr(lang, "HTTP+WS ON", "HTTP+WS ΟΚ")) else (AppStrings.tr(lang, "Hotspot & Files", "Hotspot & Αρχεία")), Icons.Default.WifiTethering, p.cyan),
                SettingsLaneSpec("SAFETY", AppStrings.tr(lang, "FIELD SAFETY", "ΑΣΦΑΛΕΙΑ ΠΕΔΙΟΥ"), if (state.hasDecoyPin) (AppStrings.tr(lang, "ICE & Decoy", "ICE & Δόλωμα")) else (AppStrings.tr(lang, "ICE, GPS & PIN", "ICE, GPS & PIN")), Icons.Default.HealthAndSafety, p.red),
                SettingsLaneSpec("APPEARANCE", AppStrings.tr(lang, "THEME & LANG", "ΘΕΜΑ & ΓΛΩΣΣΑ"), state.appTheme.displayName.substringBefore(" "), Icons.Default.Palette, p.cyan),
                SettingsLaneSpec("UPDATES", AppStrings.tr(lang, "ROUTER & UPDATES", "ΔΡΟΜΟΛΟΓΗΣΗ"), if (state.availableUpdate != null) AppStrings.tr(lang, "UPDATE!", "ΕΝΗΜΕΡΩΣΗ!") else AppStrings.tr(lang, "PMB2 & Cache", "PMB2 & Cache"), Icons.Default.SystemUpdate, p.amber)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (lane in lanes) {
                    val isSelected = selectedLane == lane.id
                    Surface(
                        color = if (isSelected) lane.accent.copy(alpha = 0.22f) else p.card,
                        shape = RoundedCornerShape(14.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            if (isSelected) 1.8.dp else 1.dp,
                            if (isSelected) lane.accent else p.border
                        ),
                        modifier = Modifier
                            .width(122.dp)
                            .clickable { selectedLane = lane.id }
                            .testTag("settings_lane_${lane.id.lowercase()}")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = lane.icon,
                                    contentDescription = lane.label,
                                    tint = lane.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Icon(
                                    imageVector = if (isSelected) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = null,
                                    tint = if (isSelected) lane.accent else p.textMuted,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                            Text(
                                text = lane.label,
                                color = if (isSelected) lane.accent else p.textPrimary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = lane.subEn,
                                color = p.textSecondary,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // -------------------------------------------------------------
        // PRO-ONLY REAL-TIME D3 / RECHARTS MESH RSSI TELEMETRY CHART
        // -------------------------------------------------------------
        if (!state.isSimpleMode) {
            ProMeshRssiChartCard(state = state)
        }

}
