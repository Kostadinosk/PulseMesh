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
        val relayOn = state.usernameRelayUrl.isNotBlank()
        AlertDialog(
            onDismissRequest = { showRelayUrlDialog = false },
            containerColor = p.card,
            title = {
                Text(
                    text = "INTERNET RELAY",
                    color = p.cyan,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 14.sp,
                    fontFamily = FontFamily.Monospace
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "PulseMesh uses one relay. It forwards end-to-end encrypted messages and cannot read them, " +
                            "but it does see who sends to whom and when. Turn it off to stay fully off-grid.",
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary, fontSize = 11.sp)
                    )
                    Text(
                        text = if (relayOn) "Relay: on" else "Relay: off",
                        style = MaterialTheme.typography.labelSmall.copy(color = p.textPrimary, fontSize = 11.sp),
                        modifier = Modifier.testTag("settings_relay_status")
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
                        val target = if (relayOn) "" else com.kostadinosk.pulsemesh.util.DevicePreferences.LEGACY_CLOUDFLARE_RELAY_URL
                        onUpdateUsernameRelayUrl(target) { ok, msg ->
                            relayDialogFeedback = msg
                            if (ok) showRelayUrlDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.cyan),
                    modifier = Modifier.testTag("settings_relay_url_save_button")
                ) {
                    Text(
                        text = if (relayOn) "TURN OFF" else "TURN ON",
                        color = if (p.isLight || p.isAero) Color.White else Color.Black,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 11.sp
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showRelayUrlDialog = false }) {
                    Text("Close", color = p.textSecondary)
                }
            }
        )
    }

}
