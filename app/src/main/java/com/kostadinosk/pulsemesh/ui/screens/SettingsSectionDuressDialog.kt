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
internal fun SettingsDuressDialog(
    state: MeshUiState,
    onSetDuressPin: (String) -> Boolean,
    onTriggerDuressWipe: (String) -> Boolean,
    modifier: Modifier,
    showDuressDialogState: MutableState<Boolean>,
    duressPinInputState: MutableState<String>,
    duressFeedbackState: MutableState<String>,
) {
    val p = LocalPulsePalette.current
    var showDuressDialog by showDuressDialogState
    var duressPinInput by duressPinInputState
    var duressFeedback by duressFeedbackState
    if (showDuressDialog) {
        AlertDialog(
            onDismissRequest = { showDuressDialog = false },
            containerColor = p.card,
            title = {
                Text(
                    text = "DURESS PIN & EMERGENCY WIPE",
                    color = RedSosAlert,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 14.sp,
                    fontFamily = FontFamily.Monospace
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Configure a 4+ digit Duress PIN, or enter your existing Duress PIN and tap 'TRIGGER WIPE' to immediately erase all chat history, breadcrumbs, and private identity keys.",
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary, fontSize = 11.sp)
                    )
                    OutlinedTextField(
                        value = duressPinInput,
                        onValueChange = { duressPinInput = it },
                        label = { Text("4+ Digit Duress PIN", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (duressFeedback.isNotBlank()) {
                        Text(
                            text = duressFeedback,
                            style = MaterialTheme.typography.labelSmall.copy(color = p.amber, fontSize = 10.sp)
                        )
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.hasDuressPin) {
                        Button(
                            onClick = {
                                if (onTriggerDuressWipe(duressPinInput)) {
                                    duressFeedback = "Wipe executed. Identity & history purged."
                                    showDuressDialog = false
                                } else {
                                    duressFeedback = "Incorrect Duress PIN."
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = RedSosAlert, contentColor = Color.White)
                        ) {
                            Text("TRIGGER WIPE", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Button(
                        onClick = {
                            if (onSetDuressPin(duressPinInput)) {
                                duressFeedback = if (duressPinInput.isBlank()) "Duress PIN cleared." else "Duress PIN armed."
                                showDuressDialog = false
                            } else {
                                duressFeedback = "Enter at least 4 characters (or leave empty to clear)."
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AmberRootBoost, contentColor = Color.Black)
                    ) {
                        Text("SAVE PIN", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showDuressDialog = false }) {
                    Text("Close", color = p.textSecondary)
                }
            }
        )
    }

}
