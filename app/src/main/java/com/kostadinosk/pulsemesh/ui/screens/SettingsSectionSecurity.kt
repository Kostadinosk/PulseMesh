// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.ChipsetProfile
import com.kostadinosk.pulsemesh.model.DeviceCatalog
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.model.PhoneModelProfile
import com.kostadinosk.pulsemesh.ui.components.AeroGlossBadgeIcon
import com.kostadinosk.pulsemesh.ui.components.ProMeshRssiChartCard
import com.kostadinosk.pulsemesh.R
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.AppTheme
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.SettingsSecurity(
    state: MeshUiState,
    onRotateKeys: () -> Unit,
    onSelectLocationShareMode: (LocationShareMode) -> Unit,
    onSetDecoyPin: (String) -> Boolean,
    onTriggerDecoyMode: (String) -> Boolean,
    modifier: Modifier,
    editPassphraseDialogState: MutableState<Boolean>,
    tempPassphraseState: MutableState<String>,
    selectedLaneState: MutableState<String>,
    decoyPinInputState: MutableState<String>,
    decoyFeedbackState: MutableState<String>,
) {
    val p = LocalPulsePalette.current
    val cardShape = tacticalCardShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val isGreek = state.appLanguage == "el"
    var editPassphraseDialog by editPassphraseDialogState
    var tempPassphrase by tempPassphraseState
    var selectedLane by selectedLaneState
    var decoyPinInput by decoyPinInputState
    var decoyFeedback by decoyFeedbackState
        // -------------------------------------------------------------
        // LANE: SECURITY & DECOY (4.2 DECOY PIN + ECDH E2EE + LOCATION PRIVACY)
        // -------------------------------------------------------------
        if (selectedLane == "SECURITY" || selectedLane == "SAFETY") {
        // Decoy / Panic Mode Profile (accessible inside Field Safety & Security)
        if (selectedLane == "SECURITY" || selectedLane == "SAFETY") {
            ElevatedCard(
                shape = cardShape,
                colors = CardDefaults.elevatedCardColors(containerColor = p.card),
                elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, CyanGateway.copy(alpha = 0.7f), cardShape)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (isGreek) "Προφίλ Δολώματος / Πανικού (Decoy PIN)" else "Decoy / Panic Mode Profile",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = CyanGateway)
                    )
                    Text(
                        text = if (isGreek) "Ορίστε ξεχωριστό Decoy PIN (4-8 ψηφία). Με την εισαγωγή του εμφανίζεται ένα απλό ημερολόγιο πεζοπορίας χωρίς διαγραφή του κρυπτογραφημένου θησαυροφυλακίου." else "Set a separate Decoy PIN (4-8 digits). Entering it switches the screen into a benign Hiking Trail Log without erasing your encrypted vault.",
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                    )
                    OutlinedTextField(
                        value = decoyPinInput,
                        onValueChange = { decoyPinInput = it },
                        label = { Text(if (isGreek) "Decoy PIN (4-8 ψηφία)" else "Decoy PIN (4-8 digits)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val ok = onSetDecoyPin(decoyPinInput)
                                decoyFeedback = if (ok) (if (isGreek) "Το Decoy PIN ενεργοποιήθηκε." else "Decoy PIN armed.") else (if (isGreek) "Εισάγετε 4 έως 8 ψηφία." else "Enter 4 to 8 digits.")
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = CyanGateway, contentColor = Color.Black),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (state.hasDecoyPin) (if (isGreek) "ΕΝΗΜΕΡΩΣΗ DECOY PIN" else "UPDATE DECOY PIN") else (if (isGreek) "ΟΠΛΙΣΜΟΣ DECOY PIN" else "ARM DECOY PIN"), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        if (state.hasDecoyPin) {
                            OutlinedButton(
                                onClick = {
                                    val triggered = onTriggerDecoyMode(decoyPinInput)
                                    decoyFeedback = if (triggered) (if (isGreek) "Λειτουργία Decoy ενεργή." else "Decoy Mode active.") else (if (isGreek) "Πληκτρολογήστε το Decoy PIN για ενεργοποίηση." else "Enter your armed Decoy PIN to activate.")
                                },
                                border = androidx.compose.foundation.BorderStroke(1.dp, AmberRootBoost),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("ENTER DECOY", color = AmberRootBoost, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    if (decoyFeedback.isNotBlank()) {
                        Text(decoyFeedback, color = EmeraldMesh, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }

        ElevatedCard(
            shape = cardShape,
            colors = CardDefaults.elevatedCardColors(containerColor = p.card),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, p.border, cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                if (!state.isSimpleMode) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (p.isAero) {
                                AeroGlossBadgeIcon(
                                    imageVector = Icons.Default.Key,
                                    accentColor = AmberRootBoost,
                                    contentDescription = "ECDH Key Security",
                                    badgeSize = 28.dp,
                                    iconSize = 15.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Key,
                                    contentDescription = "ECDH Key Security",
                                    tint = AmberRootBoost,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "ECDH P-256 E2EE + TOFU",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = p.textPrimary
                                )
                            )
                        }

                        Surface(
                            color = p.surfaceVariant,
                            shape = RoundedCornerShape(4.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, EmeraldMesh)
                        ) {
                            Text(
                                text = "ECDH P-256",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = EmeraldMesh,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace
                                ),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Real secp256r1 ECDH + AES-256-GCM protects 1-on-1 DMs with Trust-On-First-Use (TOFU) safety fingerprints. Group chats use random 256-bit keys wrapped per member via ECDH.",
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Local Key Fingerprint (Epoch ${state.encryptionKeyEpoch})",
                                style = MaterialTheme.typography.labelSmall,
                                color = p.textMuted
                            )
                            Text(
                                text = state.ecFingerprint,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    color = EmeraldMesh,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                        OutlinedButton(
                            onClick = onRotateKeys,
                            shape = RoundedCornerShape(8.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, AmberRootBoost)
                        ) {
                            Text("Rotate EC Keys", color = AmberRootBoost, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = p.border)
                    Spacer(modifier = Modifier.height(10.dp))

                    // Encrypted Hybrid Mesh Passphrase (hashes ntfy.sh topic + encrypts PM2 payloads)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Encrypted Hybrid Passphrase (ntfy.sh)",
                                style = MaterialTheme.typography.labelSmall,
                                color = p.textMuted
                            )
                            Text(
                                text = if (state.meshPassphrase.isBlank()) "Default Passphrase" else "•••••• (${state.meshPassphrase.length} chars • AES-256-GCM)",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = CyanGateway,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold
                                )
                            )
                        }
                        TextButton(onClick = {
                            tempPassphrase = state.meshPassphrase
                            editPassphraseDialog = true
                        }) {
                            Text("Edit", color = CyanGateway)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = p.border)
                    Spacer(modifier = Modifier.height(10.dp))
                }

                // 3-Option Location Privacy Selector (OFF | COARSE | EXACT)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Location Sharing Privacy (BLE Beacon & Mesh Packets)",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = p.textPrimary
                        )
                    )
                    Text(
                        text = when (state.locationShareMode) {
                            LocationShareMode.OFF -> "OFF: Sends 0.0, 0.0 (all zero bytes) in BLE beacons and outgoing packets."
                            LocationShareMode.COARSE -> "COARSE: Rounds coordinates to 2 decimal places (~1.1 km neighborhood grid)."
                            LocationShareMode.EXACT -> "EXACT: Broadcasts full 6-decimal-place GPS precision to peers."
                        },
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(p.surfaceVariant)
                            .border(1.dp, p.border, RoundedCornerShape(8.dp))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        LocationShareMode.entries.forEach { mode ->
                            val isSelected = state.locationShareMode == mode
                            val activeBg = when (mode) {
                                LocationShareMode.OFF -> EmeraldMesh
                                LocationShareMode.COARSE -> AmberRootBoost
                                LocationShareMode.EXACT -> CyanGateway
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 42.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (isSelected) activeBg else Color.Transparent)
                                    .clickable { onSelectLocationShareMode(mode) }
                                    .testTag("settings_loc_mode_${mode.name.lowercase()}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (isSelected) Color.Black else p.textSecondary
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
        } // end selectedLane == "SECURITY" || "SAFETY"

}
