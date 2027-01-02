// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import com.kostadinosk.pulsemesh.util.AppStrings
import androidx.compose.animation.*
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
internal fun SettingsAccountDialog(
    state: MeshUiState,
    onClaimOrRecoverUsername: (String, String, String, Boolean, (Boolean, String) -> Unit) -> Unit,
    modifier: Modifier,
    showUsernameAccountDialogState: MutableState<Boolean>,
    accountDialogRecoveryModeState: MutableState<Boolean>,
    accountDialogRecoveryWithKeyState: MutableState<Boolean>,
    accountUsernameInputState: MutableState<String>,
    accountPinInputState: MutableState<String>,
    accountRecoveryKeyInputState: MutableState<String>,
    accountDialogStatusState: MutableState<String>,
    accountDialogSuccessState: MutableState<Boolean>,
) {
    val lang = state.appLanguage
    val p = LocalPulsePalette.current
    var showUsernameAccountDialog by showUsernameAccountDialogState
    var accountDialogRecoveryMode by accountDialogRecoveryModeState
    var accountDialogRecoveryWithKey by accountDialogRecoveryWithKeyState
    var accountUsernameInput by accountUsernameInputState
    var accountPinInput by accountPinInputState
    var accountRecoveryKeyInput by accountRecoveryKeyInputState
    var accountDialogStatus by accountDialogStatusState
    var accountDialogSuccess by accountDialogSuccessState
    if (showUsernameAccountDialog) {
        AlertDialog(
            onDismissRequest = { showUsernameAccountDialog = false },
            containerColor = p.card,
            shape = RoundedCornerShape(16.dp),
            title = {
                Text(
                    text = if (accountDialogRecoveryMode) AppStrings.tr(lang, "RECOVER / LOGIN @USERNAME", "ΑΝΑΚΤΗΣΗ / ΣΥΝΔΕΣΗ @USERNAME") else AppStrings.tr(lang, "RESERVE UNIQUE @USERNAME", "ΚΡΑΤΗΣΗ ΜΟΝΑΔΙΚΟΥ @USERNAME"),
                    color = p.cyan,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 14.sp,
                    fontFamily = FontFamily.Monospace
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { accountDialogRecoveryMode = false },
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (!accountDialogRecoveryMode) p.emeraldDim else Color.Transparent
                            ),
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (!accountDialogRecoveryMode) p.emerald else p.border),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(AppStrings.tr(lang, "CLAIM NEW", "ΝΕΟΣ ΛΟΓΑΡΙΑΣΜΟΣ"), color = if (!accountDialogRecoveryMode) p.emerald else p.textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { accountDialogRecoveryMode = true },
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (accountDialogRecoveryMode) p.cyanDim else Color.Transparent
                            ),
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (accountDialogRecoveryMode) p.cyan else p.border),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(AppStrings.tr(lang, "RECOVER / LOGIN", "ΑΝΑΚΤΗΣΗ / ΣΥΝΔΕΣΗ"), color = if (accountDialogRecoveryMode) p.cyan else p.textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    OutlinedTextField(
                        value = accountUsernameInput,
                        onValueChange = { accountUsernameInput = it.lowercase().replace(" ", "") },
                        label = { Text(AppStrings.tr(lang, "Unique Username (3-20 chars)", "Μοναδικό όνομα χρήστη (3-20 χαρακτήρες)"), color = p.textSecondary) },
                        prefix = { Text("@", color = p.cyan, fontWeight = FontWeight.Bold) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.cyan,
                            unfocusedBorderColor = p.border,
                            focusedTextColor = p.textPrimary,
                            unfocusedTextColor = p.textPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_username_input")
                    )

                    if (accountDialogRecoveryMode) {
                        Text(
                            text = AppStrings.tr(lang, "Log in with your 4-6 digit PIN OR your Recovery Key to move all your E2EE keys, chats, contacts, groups & settings to this device.", "Συνδεθείτε με το 4-6ψήφιο PIN σας Ή με το Κλειδί Ανάκτησης για να μεταφέρετε όλα τα κλειδιά E2EE, τις συνομιλίες, τις επαφές, τις ομάδες και τις ρυθμίσεις σας σε αυτή τη συσκευή."),
                            style = MaterialTheme.typography.bodySmall.copy(color = p.cyan, fontSize = 10.sp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { accountDialogRecoveryWithKey = false },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (!accountDialogRecoveryWithKey) p.emeraldDim else Color.Transparent
                                ),
                                border = androidx.compose.foundation.BorderStroke(1.dp, if (!accountDialogRecoveryWithKey) p.emerald else p.border),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_login_with_pin_tab")
                            ) {
                                Text(AppStrings.tr(lang, "WITH PIN", "ΜΕ PIN"), color = if (!accountDialogRecoveryWithKey) p.emerald else p.textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = { accountDialogRecoveryWithKey = true },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (accountDialogRecoveryWithKey) p.amberDim else Color.Transparent
                                ),
                                border = androidx.compose.foundation.BorderStroke(1.dp, if (accountDialogRecoveryWithKey) p.amber else p.border),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_login_with_key_tab")
                            ) {
                                Text(AppStrings.tr(lang, "WITH RECOVERY KEY", "ΜΕ ΚΛΕΙΔΙ ΑΝΑΚΤΗΣΗΣ"), color = if (accountDialogRecoveryWithKey) p.amber else p.textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    if (!accountDialogRecoveryMode || !accountDialogRecoveryWithKey) {
                        OutlinedTextField(
                            value = accountPinInput,
                            onValueChange = { ch -> accountPinInput = ch.take(64) },
                            label = { Text(if (accountDialogRecoveryMode) AppStrings.tr(lang, "Enter Password or PIN", "Πληκτρολογήστε κωδικό ή PIN") else AppStrings.tr(lang, "Create Password or 4-8 Digit PIN", "Δημιουργήστε κωδικό ή PIN 4-8 ψηφίων"), color = p.textSecondary) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = p.emerald,
                                unfocusedBorderColor = p.border,
                                focusedTextColor = p.textPrimary,
                                unfocusedTextColor = p.textPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_pin_input")
                        )
                    }

                    if (accountDialogRecoveryMode && accountDialogRecoveryWithKey) {
                        OutlinedTextField(
                            value = accountRecoveryKeyInput,
                            onValueChange = { accountRecoveryKeyInput = it.uppercase().trim() },
                            label = { Text(AppStrings.tr(lang, "Recovery Key (PMRK-XXXX-XXXX-XXXX)", "Κλειδί Ανάκτησης (PMRK-XXXX-XXXX-XXXX)"), color = p.textSecondary) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = p.amber,
                                unfocusedBorderColor = p.border,
                                focusedTextColor = p.textPrimary,
                                unfocusedTextColor = p.textPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_recovery_key_input")
                        )
                    }

                    if (accountDialogStatus.isNotBlank()) {
                        Text(
                            text = accountDialogStatus,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = if (accountDialogSuccess) p.emerald else p.red,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onClaimOrRecoverUsername(
                            accountUsernameInput,
                            if (!accountDialogRecoveryMode || !accountDialogRecoveryWithKey) accountPinInput else "",
                            if (accountDialogRecoveryMode && accountDialogRecoveryWithKey) accountRecoveryKeyInput else "",
                            accountDialogRecoveryMode
                        ) { ok, msg ->
                            accountDialogSuccess = ok
                            accountDialogStatus = msg
                            if (ok) {
                                showUsernameAccountDialog = false
                            }
                        }
                    },
                    enabled = !state.isReservingUsername,
                    colors = ButtonDefaults.buttonColors(containerColor = p.cyan),
                    modifier = Modifier.testTag("settings_username_submit_button")
                ) {
                    Text(
                        text = if (state.isReservingUsername) AppStrings.tr(lang, "MOVING DATA...", "ΜΕΤΑΦΟΡΑ ΔΕΔΟΜΕΝΩΝ...") else if (accountDialogRecoveryMode) AppStrings.tr(lang, "LOGIN & MOVE DATA", "ΣΥΝΔΕΣΗ ΚΑΙ ΜΕΤΑΦΟΡΑ") else AppStrings.tr(lang, "CLAIM @USERNAME", "ΚΡΑΤΗΣΗ @USERNAME"),
                        color = if (p.isLight || p.isAero) Color.White else Color.Black,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 11.sp
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showUsernameAccountDialog = false }) {
                    Text(AppStrings.tr(lang, "Cancel", "Ακύρωση"), color = p.textSecondary)
                }
            }
        )
    }

}
