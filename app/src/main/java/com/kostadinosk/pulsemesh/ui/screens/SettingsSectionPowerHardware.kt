// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import com.kostadinosk.pulsemesh.util.AppStrings
import androidx.compose.animation.*
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.components.AeroGlossBadgeIcon
import com.kostadinosk.pulsemesh.ui.theme.*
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
    val lang = state.appLanguage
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
                .border(1.dp, if (state.expeditionModeEnabled) p.amber else p.border, cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = AppStrings.tr(lang, "Expedition Battery-Saver Mode", "Λειτουργία Εξοικονόμησης Μπαταρίας"),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = p.amber)
                        )
                        Text(
                            text = AppStrings.tr(lang, "Duty-cycles BLE scans & beacons to extend multi-day off-grid battery life.", "Εναλλάσσει έξυπνα τις σαρώσεις BLE & beacons για πολυήμερη αυτονομία εκτός δικτύου."),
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
                            text = AppStrings.tr(lang, "Auto-Enable Below 20% Battery", "Αυτόματη Ενεργοποίηση Κάτω από 20%"),
                            style = MaterialTheme.typography.bodyMedium.copy(color = p.textPrimary, fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = AppStrings.tr(lang, "Automatically engages duty-cycling when battery drops to 20% or lower.", "Ενεργοποιεί αυτόματα το duty-cycling όταν η μπαταρία πέσει στο 20% ή χαμηλότερα."),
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
                                accentColor = p.emerald,
                                contentDescription = AppStrings.tr(lang, "Chipset", "Chipset"),
                                badgeSize = 30.dp,
                                iconSize = 16.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Memory,
                                contentDescription = AppStrings.tr(lang, "Chipset", "Chipset"),
                                tint = p.emerald,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = AppStrings.tr(lang, "Universal Hardware Profile", "Καθολικό προφίλ υλικού"),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = p.textPrimary
                            )
                        )
                    }

                    Button(
                        onClick = onAutoMatchHardware,
                        colors = ButtonDefaults.buttonColors(containerColor = p.emerald),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 36.dp)
                    ) {
                        Text(AppStrings.tr(lang, "AUTO-MATCH", "ΑΥΤΟΜΑΤΗ ΑΝΤΙΣΤΟΙΧΙΣΗ"), color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = AppStrings.tr(lang, "Works universally on any Android device via live OS/radio inspection plus 75+ tuned chipset driver profiles.", "Λειτουργεί σε κάθε συσκευή Android με ζωντανό έλεγχο λειτουργικού/ραδιόφωνου και 75+ προφίλ chipset."),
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
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(AppStrings.tr(lang, "DETECTED HOST:", "ΕΝΤΟΠΙΣΜΕΝΗ ΣΥΣΚΕΥΗ:"), style = MaterialTheme.typography.labelSmall.copy(color = p.textMuted))
                            Text(
                                text = "${hw?.manufacturer ?: ""} ${hw?.model ?: "Android"}",
                                style = MaterialTheme.typography.labelSmall.copy(color = p.emerald, fontWeight = FontWeight.Bold)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(AppStrings.tr(lang, "OS / COMPUTE:", "OS / ΕΠΕΞΕΡΓΑΣΤΗΣ:"), style = MaterialTheme.typography.labelSmall.copy(color = p.textMuted))
                            Text(
                                text = if (hw != null) {
                                    "Android ${hw.androidRelease} (API ${hw.androidSdkInt}) • ${hw.cpuCores}C • ${hw.totalRamMb} MB"
                                } else AppStrings.tr(lang, "Detecting...", "Ανίχνευση..."),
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
                            Text(AppStrings.tr(lang, "RADIOS:", "ΡΑΔΙΟΦΩΝΑ:"), style = MaterialTheme.typography.labelSmall.copy(color = p.textMuted))
                            Text(
                                text = hw?.supportedRadioLayersSummary ?: "BLE 1M",
                                style = MaterialTheme.typography.labelSmall.copy(color = p.cyan)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(AppStrings.tr(lang, "ACTIVE PROFILE:", "ΕΝΕΡΓΟ ΠΡΟΦΙΛ:"), style = MaterialTheme.typography.labelSmall.copy(color = p.textMuted))
                            Text(
                                text = state.selectedPhoneProfile.modelName,
                                style = MaterialTheme.typography.labelSmall.copy(color = p.emerald, fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { showProfilePickerModal = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, p.emerald)
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, tint = p.emerald, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(AppStrings.tr(lang, "SELECT FROM 75+ PHONE PROFILES", "ΕΠΙΛΟΓΗ ΑΠΟ 75+ ΠΡΟΦΙΛ ΤΗΛΕΦΩΝΩΝ"), color = p.emerald, fontWeight = FontWeight.Bold)
                }
            }
        }
        } // end selectedLane == "POWER" (part 1)

}
