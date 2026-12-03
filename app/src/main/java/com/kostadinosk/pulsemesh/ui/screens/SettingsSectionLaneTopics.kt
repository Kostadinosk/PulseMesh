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
internal fun ColumnScope.SettingsLaneTopics(
    state: MeshUiState,
    modifier: Modifier,
    selectedLaneState: MutableState<String>,
) {
    val p = LocalPulsePalette.current
    val isGreek = state.appLanguage == "el"
    var selectedLane by selectedLaneState
        // -------------------------------------------------------------
        // HORIZONTAL EXPANDABLE SETTINGS TOPIC LANES
        // -------------------------------------------------------------
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = if (isGreek) "ΕΠΙΛΕΞΕ ΚΑΤΗΓΟΡΙΑ ΡΥΘΜΙΣΕΩΝ (ΣΥΡΕ ΟΡΙΖΟΝΤΙΑ)" else "TAP A SETTINGS LANE TO EXPAND (SWIPE HORIZONTALLY)",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = p.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp
                )
            )
            data class SettingsLaneSpec(
                val id: String,
                val labelEn: String,
                val labelEl: String,
                val subEn: String,
                val icon: androidx.compose.ui.graphics.vector.ImageVector,
                val accent: Color
            )
            val lanes = listOf(
                SettingsLaneSpec("IDENTITY", "IDENTITY & @USER", "ΛΟΓΑΡΙΑΣΜΟΣ", if (state.claimedUsername.isNotBlank()) "@${state.claimedUsername}" else "QR & E2EE", Icons.Default.Badge, EmeraldMesh),
                SettingsLaneSpec("RADIOS", "RADIOS & PORTAL", "ΡΑΔΙΟ & ΠΥΛΗ", if (state.webPortalStatus.isRunning) (if (isGreek) "HTTP+WS ΟΚ" else "HTTP+WS ON") else (if (isGreek) "Hotspot & Αρχεία" else "Hotspot & Files"), Icons.Default.WifiTethering, CyanGateway),
                SettingsLaneSpec("SAFETY", "FIELD SAFETY", "ΑΣΦΑΛΕΙΑ ΠΕΔΙΟΥ", if (state.hasDecoyPin) (if (isGreek) "ICE & Δόλωμα" else "ICE & Decoy") else (if (isGreek) "ICE, GPS & PIN" else "ICE, GPS & PIN"), Icons.Default.HealthAndSafety, RedSosAlert),
                SettingsLaneSpec("APPEARANCE", "THEME & LANG", "ΘΕΜΑ & ΓΛΩΣΣΑ", state.appTheme.displayName.substringBefore(" "), Icons.Default.Palette, p.cyan),
                SettingsLaneSpec("UPDATES", "ROUTER & UPDATES", "ΔΡΟΜΟΛΟΓΗΣΗ", if (state.availableUpdate != null) "UPDATE!" else "PMB2 & Cache", Icons.Default.SystemUpdate, AmberRootBoost)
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
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = lane.icon,
                                    contentDescription = lane.labelEn,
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
                                text = if (isGreek) lane.labelEl else lane.labelEn,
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
                                fontSize = 9.sp,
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
