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
internal fun SettingsGpxDialog(
    state: MeshUiState,
    onImportGpx: (String) -> Int,
    modifier: Modifier,
    showGpxDialogState: MutableState<Boolean>,
    gpxTextInputState: MutableState<String>,
    gpxFeedbackState: MutableState<String>,
) {
    val p = LocalPulsePalette.current
    var showGpxDialog by showGpxDialogState
    var gpxTextInput by gpxTextInputState
    var gpxFeedback by gpxFeedbackState
    if (showGpxDialog) {
        AlertDialog(
            onDismissRequest = { showGpxDialog = false },
            containerColor = p.card,
            title = {
                Text(
                    text = "GPX TRAIL IMPORT / EXPORT",
                    color = CyanGateway,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 14.sp,
                    fontFamily = FontFamily.Monospace
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = gpxTextInput,
                        onValueChange = { gpxTextInput = it },
                        label = { Text("GPX XML Payload", fontSize = 10.sp) },
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (gpxFeedback.isNotBlank()) {
                        Text(
                            text = gpxFeedback,
                            style = MaterialTheme.typography.labelSmall.copy(color = EmeraldMesh, fontSize = 10.sp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val imported = onImportGpx(gpxTextInput)
                        gpxFeedback = if (imported > 0) "Imported $imported GPX track points." else "No valid <trkpt> coordinates found."
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CyanGateway, contentColor = Color.Black)
                ) {
                    Text("IMPORT GPX", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showGpxDialog = false }) {
                    Text("Close", color = p.textSecondary)
                }
            }
        )
    }
}
