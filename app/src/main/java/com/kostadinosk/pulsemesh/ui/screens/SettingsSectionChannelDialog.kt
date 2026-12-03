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
internal fun SettingsChannelDialog(
    state: MeshUiState,
    onUpdateMeshChannel: (String) -> Unit,
    modifier: Modifier,
    editChannelDialogState: MutableState<Boolean>,
    tempChannelState: MutableState<String>,
) {
    val p = LocalPulsePalette.current
    var editChannelDialog by editChannelDialogState
    var tempChannel by tempChannelState
    if (editChannelDialog) {
        AlertDialog(
            onDismissRequest = { editChannelDialog = false },
            containerColor = p.card,
            title = { Text("Change Mesh Channel", color = CyanGateway) },
            text = {
                Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Text(
                        "Set the same channel identifier on all phones so they discover each other.",
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = tempChannel,
                        onValueChange = { tempChannel = it.trim().lowercase().replace(" ", "_") },
                        label = { Text("Channel Identifier", color = p.textSecondary) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = CyanGateway,
                            unfocusedBorderColor = p.border,
                            focusedTextColor = p.textPrimary,
                            unfocusedTextColor = p.textPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (tempChannel.isNotBlank()) {
                            onUpdateMeshChannel(tempChannel.trim())
                        }
                        editChannelDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CyanGateway)
                ) {
                    Text("Connect", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editChannelDialog = false }) {
                    Text("Cancel", color = p.textSecondary)
                }
            }
        )
    }

    // Dialog: Manual GPS Pin
}
