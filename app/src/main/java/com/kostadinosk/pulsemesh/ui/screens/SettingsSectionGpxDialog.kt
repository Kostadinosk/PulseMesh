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
internal fun SettingsGpxDialog(
    state: MeshUiState,
    onImportGpx: (String) -> Int,
    modifier: Modifier,
    showGpxDialogState: MutableState<Boolean>,
    gpxTextInputState: MutableState<String>,
    gpxFeedbackState: MutableState<String>,
) {
    val lang = state.appLanguage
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
                    text = AppStrings.tr(lang, "GPX TRAIL IMPORT / EXPORT", "ΕΙΣΑΓΩΓΗ / ΕΞΑΓΩΓΗ ΔΙΑΔΡΟΜΗΣ GPX"),
                    color = p.cyan,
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
                        label = { Text(AppStrings.tr(lang, "GPX XML Payload", "Περιεχόμενο GPX XML"), fontSize = 10.sp) },
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (gpxFeedback.isNotBlank()) {
                        Text(
                            text = gpxFeedback,
                            style = MaterialTheme.typography.labelSmall.copy(color = p.emerald, fontSize = 10.sp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val imported = onImportGpx(gpxTextInput)
                        gpxFeedback = if (imported > 0) AppStrings.tr(lang, "Imported $imported GPX track points.", "Εισήχθησαν $imported σημεία διαδρομής GPX.") else AppStrings.tr(lang, "No valid <trkpt> coordinates found.", "Δεν βρέθηκαν έγκυρες συντεταγμένες <trkpt>.")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.cyan, contentColor = Color.Black)
                ) {
                    Text(AppStrings.tr(lang, "IMPORT GPX", "ΕΙΣΑΓΩΓΗ GPX"), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showGpxDialog = false }) {
                    Text(AppStrings.tr(lang, "Close", "Κλείσιμο"), color = p.textSecondary)
                }
            }
        )
    }
}
