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
internal fun ColumnScope.SettingsPowerHardware(
    state: MeshUiState,
    onAutoMatchHardware: () -> Unit,
    onToggleExpeditionMode: () -> Unit,
    onToggleExpeditionAutoBelow20: () -> Unit,
    modifier: Modifier,
    showProfilePickerModalState: MutableState<Boolean>,
    selectedLaneState: MutableState<String>,
) {
    val p = LocalPulsePalette.current
    val cardShape = tacticalCardShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val isGreek = state.appLanguage == "el"
    var showProfilePickerModal by showProfilePickerModalState
    var selectedLane by selectedLaneState
        // -------------------------------------------------------------
        // LANE: POWER & HARDWARE (2.2 EXPEDITION MODE + 75+ CHIPSET PROFILES)
        // -------------------------------------------------------------
        if (selectedLane == "RADIOS" || selectedLane == "POWER") {
        // Battery-Saver Duty-Cycle Mode ("Expedition Mode")
        ElevatedCard(
            shape = cardShape,
            colors = CardDefaults.elevatedCardColors(containerColor = p.card),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, if (state.expeditionModeEnabled) AmberRootBoost else p.border, cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isGreek) "Λειτουργία Εξοικονόμησης Μπαταρίας" else "Expedition Battery-Saver Mode",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = AmberRootBoost)
                        )
                        Text(
                            text = if (isGreek) "Εναλλάσσει έξυπνα τις σαρώσεις BLE & beacons για πολυήμερη αυτονομία εκτός δικτύου." else "Duty-cycles BLE scans & beacons to extend multi-day off-grid battery life.",
                            style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                        )
                    }
                    Switch(
                        checked = state.expeditionModeEnabled,
                        onCheckedChange = { onToggleExpeditionMode() },
                        modifier = Modifier.testTag("toggle_expedition_mode")
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isGreek) "Αυτόματη Ενεργοποίηση Κάτω από 20%" else "Auto-Enable Below 20% Battery",
                            style = MaterialTheme.typography.bodyMedium.copy(color = p.textPrimary, fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = if (isGreek) "Ενεργοποιεί αυτόματα το duty-cycling όταν η μπαταρία πέσει στο 20% ή χαμηλότερα." else "Automatically engages duty-cycling when battery drops to 20% or lower.",
                            style = MaterialTheme.typography.labelSmall.copy(color = p.textSecondary)
                        )
                    }
                    Switch(
                        checked = state.expeditionAutoBelow20,
                        onCheckedChange = { onToggleExpeditionAutoBelow20() },
                        modifier = Modifier.testTag("toggle_expedition_auto20")
                    )
                }
            }
        }

        ElevatedCard(
            shape = cardShape,
            colors = CardDefaults.elevatedCardColors(containerColor = p.card),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, p.border, cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (p.isAero) {
                            AeroGlossBadgeIcon(
                                imageVector = Icons.Default.Memory,
                                accentColor = EmeraldMesh,
                                contentDescription = "Chipset",
                                badgeSize = 30.dp,
                                iconSize = 16.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Memory,
                                contentDescription = "Chipset",
                                tint = EmeraldMesh,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Universal Hardware Profile",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = p.textPrimary
                            )
                        )
                    }

                    Button(
                        onClick = onAutoMatchHardware,
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldMesh),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 36.dp)
                    ) {
                        Text("AUTO-MATCH", color = Color.Black, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Works universally on any Android device via live OS/radio inspection plus 75+ tuned chipset driver profiles.",
                    style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                )
                Spacer(modifier = Modifier.height(10.dp))

                // Host detected info banner
                Surface(
                    color = p.surfaceVariant,
                    shape = RoundedCornerShape(6.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val hw = state.detectedHardware
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("DETECTED HOST:", style = MaterialTheme.typography.labelSmall.copy(color = p.textMuted))
                            Text(
                                text = "${hw?.manufacturer ?: ""} ${hw?.model ?: "Android"}",
                                style = MaterialTheme.typography.labelSmall.copy(color = EmeraldMesh, fontWeight = FontWeight.Bold)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("OS / COMPUTE:", style = MaterialTheme.typography.labelSmall.copy(color = p.textMuted))
                            Text(
                                text = if (hw != null) {
                                    "Android ${hw.androidRelease} (API ${hw.androidSdkInt}) • ${hw.cpuCores}C • ${hw.totalRamMb} MB"
                                } else "Detecting...",
                                style = MaterialTheme.typography.labelSmall.copy(color = p.textSecondary)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("SOC / GPU:", style = MaterialTheme.typography.labelSmall.copy(color = p.textMuted))
                            Text(
                                text = "${hw?.resolvedSocDisplay ?: "SoC"} (${hw?.gpuRenderer?.take(16) ?: ""})",
                                style = MaterialTheme.typography.labelSmall.copy(color = p.textSecondary)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("RADIOS:", style = MaterialTheme.typography.labelSmall.copy(color = p.textMuted))
                            Text(
                                text = hw?.supportedRadioLayersSummary ?: "BLE 1M",
                                style = MaterialTheme.typography.labelSmall.copy(color = CyanGateway)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("ACTIVE PROFILE:", style = MaterialTheme.typography.labelSmall.copy(color = p.textMuted))
                            Text(
                                text = state.selectedPhoneProfile.modelName,
                                style = MaterialTheme.typography.labelSmall.copy(color = EmeraldMesh, fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { showProfilePickerModal = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, EmeraldMesh)
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, tint = EmeraldMesh, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("SELECT FROM 75+ PHONE PROFILES", color = EmeraldMesh, fontWeight = FontWeight.Bold)
                }
            }
        }
        } // end selectedLane == "POWER" (part 1)

}
