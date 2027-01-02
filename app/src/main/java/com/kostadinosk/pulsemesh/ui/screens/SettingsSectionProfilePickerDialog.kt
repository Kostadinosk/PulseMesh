// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import com.kostadinosk.pulsemesh.util.AppStrings
import androidx.compose.animation.*
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.DeviceCatalog
import com.kostadinosk.pulsemesh.model.PhoneModelProfile
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SettingsProfilePickerDialog(
    state: MeshUiState,
    onSelectPhoneProfile: (PhoneModelProfile) -> Unit,
    modifier: Modifier,
    showProfilePickerModalState: MutableState<Boolean>,
) {
    val lang = state.appLanguage
    val p = LocalPulsePalette.current
    var showProfilePickerModal by showProfilePickerModalState
    // Modal: 75+ Phone Profile Picker
    if (showProfilePickerModal) {
        AlertDialog(
            onDismissRequest = { showProfilePickerModal = false },
            containerColor = p.card,
            shape = RoundedCornerShape(16.dp),
            title = {
                Text(
                    text = AppStrings.tr(lang, "SELECT CHIPSET PROFILE (75+ MODELS)", "ΕΠΙΛΟΓΗ ΠΡΟΦΙΛ CHIPSET (75+ ΜΟΝΤΕΛΑ)"),
                    style = MaterialTheme.typography.titleMedium.copy(
                        color = p.emerald,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                )
            },
            text = {
                Box(
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
                        .heightIn(max = 420.dp)
                ) {
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(DeviceCatalog.allModels) { profile ->
                            val isSelected = profile.id == state.selectedPhoneProfile.id
                            Surface(
                                color = if (isSelected) p.emeraldDim else p.surfaceVariant,
                                shape = RoundedCornerShape(8.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (isSelected) p.emerald else p.border
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelectPhoneProfile(profile)
                                        showProfilePickerModal = false
                                    }
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = profile.modelName,
                                            style = MaterialTheme.typography.titleSmall.copy(
                                                color = if (isSelected) p.emerald else p.textPrimary,
                                                fontWeight = FontWeight.Bold
                                            )
                                        )
                                        if (isSelected) {
                                            Icon(Icons.Default.Check, contentDescription = null, tint = p.emerald, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = "${profile.socName} • ${profile.wifiBleDriver.take(30)}",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = p.textSecondary,
                                            fontSize = 10.sp
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showProfilePickerModal = false }) {
                    Text(AppStrings.tr(lang, "CLOSE", "ΚΛΕΙΣΙΜΟ"), color = p.emerald)
                }
            }
        )
    }

    // Dialog: Edit Callsign
}
