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
import androidx.compose.ui.unit.dp
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SettingsPassphraseDialog(
    state: MeshUiState,
    onUpdateMeshPassphrase: (String) -> Unit,
    modifier: Modifier,
    editPassphraseDialogState: MutableState<Boolean>,
    tempPassphraseState: MutableState<String>,
) {
    val lang = state.appLanguage
    val p = LocalPulsePalette.current
    var editPassphraseDialog by editPassphraseDialogState
    var tempPassphrase by tempPassphraseState
    if (editPassphraseDialog) {
        AlertDialog(
            onDismissRequest = { editPassphraseDialog = false },
            containerColor = p.card,
            title = { Text(AppStrings.tr(lang, "Hybrid Relay Passphrase", "Φράση πρόσβασης υβριδικού αναμεταδότη"), color = p.cyan) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        AppStrings.tr(lang, "Set the same passphrase on your team's devices. It gives them their own channel room on the relay and the AES-256-GCM key of that channel.", "Ορίστε την ίδια φράση πρόσβασης στις συσκευές της ομάδας. Τους δίνει δικό τους δωμάτιο καναλιού στον αναμεταδότη και το κλειδί AES-256-GCM του καναλιού."),
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                    )
                    OutlinedTextField(
                        value = tempPassphrase,
                        onValueChange = { tempPassphrase = it },
                        label = { Text(AppStrings.tr(lang, "Team Passphrase", "Φράση πρόσβασης ομάδας"), color = p.textSecondary) },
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
                        if (tempPassphrase.isNotBlank()) {
                            onUpdateMeshPassphrase(tempPassphrase.trim())
                        }
                        editPassphraseDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.cyan)
                ) {
                    Text(AppStrings.tr(lang, "Apply", "Εφαρμογή"), color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editPassphraseDialog = false }) {
                    Text(AppStrings.tr(lang, "Cancel", "Ακύρωση"), color = p.textSecondary)
                }
            }
        )
    }

    // Dialog: Reserve or Recover Unique @Username
}
