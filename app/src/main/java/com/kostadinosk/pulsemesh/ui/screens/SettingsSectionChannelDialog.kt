// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import com.kostadinosk.pulsemesh.util.AppStrings
import androidx.compose.animation.*
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kostadinosk.pulsemesh.ui.theme.*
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
    val lang = state.appLanguage
    val p = LocalPulsePalette.current
    var editChannelDialog by editChannelDialogState
    var tempChannel by tempChannelState
    if (editChannelDialog) {
        AlertDialog(
            onDismissRequest = { editChannelDialog = false },
            containerColor = p.card,
            title = { Text(AppStrings.tr(lang, "Change Mesh Channel", "Αλλαγή καναλιού mesh"), color = p.cyan) },
            text = {
                Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Text(
                        AppStrings.tr(lang, "Set the same channel identifier on all phones so they discover each other.", "Ορίστε το ίδιο αναγνωριστικό καναλιού σε όλα τα τηλέφωνα ώστε να βρίσκουν το ένα το άλλο."),
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = tempChannel,
                        onValueChange = { tempChannel = it.trim().lowercase().replace(" ", "_") },
                        label = { Text(AppStrings.tr(lang, "Channel Identifier", "Αναγνωριστικό καναλιού"), color = p.textSecondary) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.cyan,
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
                    colors = ButtonDefaults.buttonColors(containerColor = p.cyan)
                ) {
                    Text(AppStrings.tr(lang, "Connect", "Σύνδεση"), color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editChannelDialog = false }) {
                    Text(AppStrings.tr(lang, "Cancel", "Ακύρωση"), color = p.textSecondary)
                }
            }
        )
    }

    // Dialog: Manual GPS Pin
}
