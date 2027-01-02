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
internal fun SettingsManualGpsDialog(
    state: MeshUiState,
    onSetManualLocation: (Double, Double) -> Unit,
    modifier: Modifier,
    manualGpsDialogState: MutableState<Boolean>,
    manualLatTextState: MutableState<String>,
    manualLonTextState: MutableState<String>,
) {
    val lang = state.appLanguage
    val p = LocalPulsePalette.current
    var manualGpsDialog by manualGpsDialogState
    var manualLatText by manualLatTextState
    var manualLonText by manualLonTextState
    if (manualGpsDialog) {
        AlertDialog(
            onDismissRequest = { manualGpsDialog = false },
            containerColor = p.card,
            title = { Text(AppStrings.tr(lang, "Set Manual Location Pin", "Ορισμός χειροκίνητης θέσης"), color = p.amber) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        AppStrings.tr(lang, "Enter coordinates manually for testing or indoor zero-GPS scenarios.", "Εισαγάγετε συντεταγμένες χειροκίνητα για δοκιμές ή εσωτερικούς χώρους χωρίς GPS."),
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                    )
                    OutlinedTextField(
                        value = manualLatText,
                        onValueChange = { manualLatText = it },
                        label = { Text(AppStrings.tr(lang, "Latitude (e.g. 37.7749)", "Γεωγραφικό πλάτος (π.χ. 37.7749)"), color = p.textSecondary) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.amber,
                            unfocusedBorderColor = p.border,
                            focusedTextColor = p.textPrimary,
                            unfocusedTextColor = p.textPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = manualLonText,
                        onValueChange = { manualLonText = it },
                        label = { Text(AppStrings.tr(lang, "Longitude (e.g. -122.4194)", "Γεωγραφικό μήκος (π.χ. -122.4194)"), color = p.textSecondary) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.amber,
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
                        val lat = manualLatText.toDoubleOrNull()
                        val lon = manualLonText.toDoubleOrNull()
                        if (lat != null && lon != null) {
                            onSetManualLocation(lat, lon)
                        }
                        manualGpsDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.amber)
                ) {
                    Text(AppStrings.tr(lang, "Set Location", "Ορισμός θέσης"), color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { manualGpsDialog = false }) {
                    Text(AppStrings.tr(lang, "Cancel", "Ακύρωση"), color = p.textSecondary)
                }
            }
        )
    }

    // Dialog: Edit Encrypted Hybrid Passphrase
}
