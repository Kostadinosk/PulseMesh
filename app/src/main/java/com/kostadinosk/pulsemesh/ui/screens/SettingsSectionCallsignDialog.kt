// Copyright (c) 2026 Konstantinos Kourtis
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
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SettingsCallsignDialog(
    state: MeshUiState,
    onUpdateCallsign: (String) -> Unit,
    modifier: Modifier,
    editCallsignDialogState: MutableState<Boolean>,
    tempCallsignState: MutableState<String>,
) {
    val lang = state.appLanguage
    val p = LocalPulsePalette.current
    var editCallsignDialog by editCallsignDialogState
    var tempCallsign by tempCallsignState
    if (editCallsignDialog) {
        AlertDialog(
            onDismissRequest = { editCallsignDialog = false },
            containerColor = p.card,
            title = { Text(AppStrings.tr(lang, "Update Operator Callsign", "Αλλαγή διακριτικού χειριστή"), color = p.emerald) },
            text = {
                Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = tempCallsign,
                        onValueChange = { tempCallsign = it },
                        label = { Text(AppStrings.tr(lang, "Callsign", "Διακριτικό"), color = p.textSecondary) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.emerald,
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
                        if (tempCallsign.isNotBlank()) {
                            onUpdateCallsign(tempCallsign.trim())
                        }
                        editCallsignDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.emerald)
                ) {
                    Text(AppStrings.tr(lang, "Save", "Αποθήκευση"), color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editCallsignDialog = false }) {
                    Text(AppStrings.tr(lang, "Cancel", "Ακύρωση"), color = p.textSecondary)
                }
            }
        )
    }

    // Dialog: Edit Channel
}
