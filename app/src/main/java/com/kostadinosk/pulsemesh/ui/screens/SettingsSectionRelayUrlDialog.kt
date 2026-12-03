// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SettingsRelayUrlDialog(
    state: MeshUiState,
    onUpdateUsernameRelayUrl: (String, (Boolean, String) -> Unit) -> Unit,
    modifier: Modifier,
    showRelayUrlDialogState: MutableState<Boolean>,
    relayUrlInputState: MutableState<String>,
    relayDialogFeedbackState: MutableState<String>,
) {
    val p = LocalPulsePalette.current
    var showRelayUrlDialog by showRelayUrlDialogState
    var relayUrlInput by relayUrlInputState
    var relayDialogFeedback by relayDialogFeedbackState
    if (showRelayUrlDialog) {
        AlertDialog(
            onDismissRequest = { showRelayUrlDialog = false },
            containerColor = p.card,
            title = {
                Text(
                    text = "FREE ENCRYPTED RELAY URL",
                    color = p.cyan,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 14.sp,
                    fontFamily = FontFamily.Monospace
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Leave blank for the zero-setup Free Built-in E2EE relay (PBKDF2 vaults + ECDSA signatures + ECDH PMU2 inbox), OR paste your $0/mo Cloudflare Worker URL from cloudflare-username-relay/ for permanent D1 atomic locks.",
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary, fontSize = 11.sp)
                    )
                    OutlinedTextField(
                        value = relayUrlInput,
                        onValueChange = { relayUrlInput = it.trim() },
                        label = { Text("https://pulsemesh-username-relay.<you>.workers.dev", fontSize = 10.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = p.textPrimary,
                            unfocusedTextColor = p.textPrimary,
                            focusedBorderColor = p.cyan,
                            unfocusedBorderColor = p.border
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_relay_url_input")
                    )
                    if (relayDialogFeedback.isNotBlank()) {
                        Text(
                            text = relayDialogFeedback,
                            style = MaterialTheme.typography.labelSmall.copy(color = p.amber, fontSize = 10.sp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdateUsernameRelayUrl(relayUrlInput) { ok, msg ->
                            relayDialogFeedback = msg
                            if (ok) {
                                showRelayUrlDialog = false
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.cyan),
                    modifier = Modifier.testTag("settings_relay_url_save_button")
                ) {
                    Text(
                        text = "TEST & SAVE",
                        color = if (p.isLight || p.isAero) Color.White else Color.Black,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 11.sp
                    )
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (relayUrlInput.isNotBlank()) {
                        TextButton(onClick = {
                            relayUrlInput = ""
                            onUpdateUsernameRelayUrl("") { _, _ ->
                                showRelayUrlDialog = false
                            }
                        }) {
                            Text("Reset Built-in", color = p.amber, fontSize = 11.sp)
                        }
                    }
                    TextButton(onClick = { showRelayUrlDialog = false }) {
                        Text("Cancel", color = p.textSecondary)
                    }
                }
            }
        )
    }

}
