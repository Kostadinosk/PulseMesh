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
internal fun ColumnScope.SettingsProConsole(
    state: MeshUiState,
    onOpenSetupWizard: () -> Unit,
    onToggleSpokenCallerId: () -> Unit,
    onReconnectRelay: () -> Unit,
    modifier: Modifier,
    editChannelDialogState: MutableState<Boolean>,
    tempChannelState: MutableState<String>,
    selectedLaneState: MutableState<String>,
) {
    val p = LocalPulsePalette.current
    val cardShape = tacticalCardShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val btnShape = tacticalButtonShape(state.isSimpleMode, p.isOriginal, p.isAero)
    var editChannelDialog by editChannelDialogState
    var tempChannel by tempChannelState
    var selectedLane by selectedLaneState
        // -------------------------------------------------------------
        // PRO MODE COMPACT TELEMETRY & QUICK-ACTION CONSOLE STRIP
        // -------------------------------------------------------------
        if (!state.isSimpleMode && selectedLane == "POWER") {
            Surface(
                color = p.card,
                shape = cardShape,
                border = androidx.compose.foundation.BorderStroke(1.dp, p.amber.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Speed,
                                contentDescription = null,
                                tint = p.amber,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "PRO ENGINEERING TELEMETRY & QUICK ACTIONS",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = p.amber,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp
                                )
                            )
                        }
                        Text(
                            text = "CH: ${state.meshChannel}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = p.cyan,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp
                            )
                        )
                    }

                    // 4-Metric High-Density HUD Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ProMetricTile(
                            label = "TX / RX",
                            value = "${state.txFramesCount}/${state.rxFramesCount}",
                            accent = p.emerald,
                            modifier = Modifier.weight(1f)
                        )
                        ProMetricTile(
                            label = "GATT 2-WAY",
                            value = if (state.isTwoWayGattSymmetric) "SYMMETRIC" else "${state.connectedServerDeviceAddresses.size + state.connectedGattClientAddresses.size} LINK",
                            accent = if (state.isTwoWayGattSymmetric) p.emerald else p.cyan,
                            modifier = Modifier.weight(1f)
                        )
                        ProMetricTile(
                            label = "DTN QUEUE",
                            value = "${state.pendingDtnCount}/50",
                            accent = p.amber,
                            modifier = Modifier.weight(1f)
                        )
                        ProMetricTile(
                            label = "EC EPOCH",
                            value = "v${state.encryptionKeyEpoch}",
                            accent = p.cyan,
                            modifier = Modifier.weight(0.85f)
                        )
                    }

                    // Pro Quick Action Bar (Setup Wizard, Mesh Channel, Caller TTS, Re-Sync Relay)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenSetupWizard,
                            shape = btnShape,
                            border = androidx.compose.foundation.BorderStroke(1.dp, p.emerald),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(1f)
                                .widthIn(min = 105.dp)
                                .heightIn(min = 36.dp)
                        ) {
                            Icon(Icons.Default.Shield, contentDescription = null, tint = p.emerald, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("SETUP WIZARD", color = p.emerald, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        }

                        OutlinedButton(
                            onClick = {
                                tempChannel = state.meshChannel
                                editChannelDialog = true
                            },
                            shape = btnShape,
                            border = androidx.compose.foundation.BorderStroke(1.dp, p.cyan),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(1f)
                                .widthIn(min = 105.dp)
                                .heightIn(min = 36.dp)
                        ) {
                            Icon(Icons.Default.Tag, contentDescription = null, tint = p.cyan, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("SET CHANNEL", color = p.cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        }

                        OutlinedButton(
                            onClick = onToggleSpokenCallerId,
                            shape = btnShape,
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (state.isSpokenCallerIdEnabled) p.amber else p.border
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(1f)
                                .widthIn(min = 105.dp)
                                .heightIn(min = 36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.RecordVoiceOver,
                                contentDescription = null,
                                tint = if (state.isSpokenCallerIdEnabled) p.amber else p.textSecondary,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (state.isSpokenCallerIdEnabled) "TTS ID: ON" else "TTS ID: OFF",
                                color = if (state.isSpokenCallerIdEnabled) p.amber else p.textSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                        }

                        if (state.isInternetEnabled) {
                            OutlinedButton(
                                onClick = onReconnectRelay,
                                shape = btnShape,
                                border = androidx.compose.foundation.BorderStroke(1.dp, p.cyan),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .widthIn(min = 105.dp)
                                    .heightIn(min = 36.dp)
                            ) {
                                Icon(Icons.Default.Sync, contentDescription = null, tint = p.cyan, modifier = Modifier.size(13.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("SYNC RELAY", color = p.cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            }
        }

}
