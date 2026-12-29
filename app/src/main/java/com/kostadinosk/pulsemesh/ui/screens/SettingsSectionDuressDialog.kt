// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import com.kostadinosk.pulsemesh.util.AppStrings
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.*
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
    val lang = state.appLanguage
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
                    text = AppStrings.tr(lang, "DURESS PIN & EMERGENCY WIPE", "PIN ΕΞΑΝΑΓΚΑΣΜΟΥ ΚΑΙ ΔΙΑΓΡΑΦΗ ΕΚΤΑΚΤΟΥ ΑΝΑΓΚΗΣ"),
                    color = p.red,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 14.sp,
                    fontFamily = FontFamily.Monospace
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = AppStrings.tr(lang, "Configure a 4+ digit Duress PIN, or enter your existing Duress PIN and tap 'TRIGGER WIPE' to immediately erase all chat history, breadcrumbs, and private identity keys.", "Ορίστε PIN εξαναγκασμού 4+ ψηφίων, ή πληκτρολογήστε το υπάρχον PIN εξαναγκασμού και πατήστε 'ΔΙΑΓΡΑΦΗ ΤΩΡΑ' για να σβήσετε αμέσως όλο το ιστορικό συνομιλιών, τις διαδρομές και τα ιδιωτικά κλειδιά ταυτότητας."),
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary, fontSize = 11.sp)
                    )
                    OutlinedTextField(
                        value = duressPinInput,
                        onValueChange = { duressPinInput = it },
                        label = { Text(AppStrings.tr(lang, "4+ Digit Duress PIN", "PIN εξαναγκασμού 4+ ψηφίων"), fontSize = 11.sp) },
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.hasDuressPin) {
                        Button(
                            onClick = {
                                if (onTriggerDuressWipe(duressPinInput)) {
                                    duressFeedback = AppStrings.tr(lang, "Wipe executed. Identity & history purged.", "Η διαγραφή εκτελέστηκε. Η ταυτότητα και το ιστορικό διαγράφηκαν.")
                                    showDuressDialog = false
                                } else {
                                    duressFeedback = AppStrings.tr(lang, "Incorrect Duress PIN.", "Λάθος PIN εξαναγκασμού.")
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = p.red, contentColor = Color.White)
                        ) {
                            Text(AppStrings.tr(lang, "TRIGGER WIPE", "ΔΙΑΓΡΑΦΗ ΤΩΡΑ"), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Button(
                        onClick = {
                            if (onSetDuressPin(duressPinInput)) {
                                duressFeedback = if (duressPinInput.isBlank()) AppStrings.tr(lang, "Duress PIN cleared.", "Το PIN εξαναγκασμού αφαιρέθηκε.") else AppStrings.tr(lang, "Duress PIN armed.", "Το PIN εξαναγκασμού ενεργοποιήθηκε.")
                                showDuressDialog = false
                            } else {
                                duressFeedback = AppStrings.tr(lang, "Use at least 4 characters that are not your App Lock PIN (or leave empty to clear).", "Βάλτε τουλάχιστον 4 χαρακτήρες διαφορετικούς από το PIN κλειδώματος (ή αφήστε κενό για αφαίρεση).")
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = p.amber, contentColor = Color.Black)
                    ) {
                        Text(AppStrings.tr(lang, "SAVE PIN", "ΑΠΟΘΗΚΕΥΣΗ PIN"), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showDuressDialog = false }) {
                    Text(AppStrings.tr(lang, "Close", "Κλείσιμο"), color = p.textSecondary)
                }
            }
        )
    }

}
