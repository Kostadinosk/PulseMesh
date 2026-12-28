// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import com.kostadinosk.pulsemesh.util.AppStrings
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.ui.components.AeroGlossBadgeIcon
import com.kostadinosk.pulsemesh.ui.theme.*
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
    val lang = state.appLanguage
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
                    .border(1.dp, p.cyan.copy(alpha = 0.7f), cardShape)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = AppStrings.tr(lang, "Decoy / Panic Mode Profile", "Προφίλ Δολώματος / Πανικού (Decoy PIN)"),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = p.cyan)
                    )
                    Text(
                        text = AppStrings.tr(lang, "Set a separate Decoy PIN (4-8 digits). Entering it switches the screen into a benign Hiking Trail Log without erasing your encrypted vault.", "Ορίστε ξεχωριστό Decoy PIN (4-8 ψηφία). Με την εισαγωγή του εμφανίζεται ένα απλό ημερολόγιο πεζοπορίας χωρίς διαγραφή του κρυπτογραφημένου θησαυροφυλακίου."),
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                    )
                    OutlinedTextField(
                        value = decoyPinInput,
                        onValueChange = { decoyPinInput = it },
                        label = { Text(AppStrings.tr(lang, "Decoy PIN (4-8 digits)", "Decoy PIN (4-8 ψηφία)")) },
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
                                decoyFeedback = if (ok) (AppStrings.tr(lang, "Decoy PIN armed.", "Το Decoy PIN ενεργοποιήθηκε.")) else (AppStrings.tr(lang, "Enter 4 to 8 digits.", "Εισάγετε 4 έως 8 ψηφία."))
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = p.cyan, contentColor = Color.Black),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (state.hasDecoyPin) (AppStrings.tr(lang, "UPDATE DECOY PIN", "ΕΝΗΜΕΡΩΣΗ DECOY PIN")) else (AppStrings.tr(lang, "ARM DECOY PIN", "ΟΠΛΙΣΜΟΣ DECOY PIN")), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        if (state.hasDecoyPin) {
                            OutlinedButton(
                                onClick = {
                                    val triggered = onTriggerDecoyMode(decoyPinInput)
                                    decoyFeedback = if (triggered) (AppStrings.tr(lang, "Decoy Mode active.", "Λειτουργία Decoy ενεργή.")) else (AppStrings.tr(lang, "Enter your armed Decoy PIN to activate.", "Πληκτρολογήστε το Decoy PIN για ενεργοποίηση."))
                                },
                                border = androidx.compose.foundation.BorderStroke(1.dp, p.amber),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(AppStrings.tr(lang, "ENTER DECOY", "ΕΙΣΟΔΟΣ ΣΕ ΔΟΛΩΜΑ"), color = p.amber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    if (decoyFeedback.isNotBlank()) {
                        Text(decoyFeedback, color = p.emerald, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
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
                                    accentColor = p.amber,
                                    contentDescription = AppStrings.tr(lang, "ECDH Key Security", "Ασφάλεια κλειδιών ECDH"),
                                    badgeSize = 28.dp,
                                    iconSize = 15.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Key,
                                    contentDescription = AppStrings.tr(lang, "ECDH Key Security", "Ασφάλεια κλειδιών ECDH"),
                                    tint = p.amber,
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
                            border = androidx.compose.foundation.BorderStroke(1.dp, p.emerald)
                        ) {
                            Text(
                                text = "ECDH P-256",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = p.emerald,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                ),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = AppStrings.tr(lang, "Real secp256r1 ECDH + AES-256-GCM protects 1-on-1 DMs with Trust-On-First-Use (TOFU) safety fingerprints. Group chats use random 256-bit keys wrapped per member via ECDH.", "Πραγματικό secp256r1 ECDH + AES-256-GCM προστατεύει τα προσωπικά μηνύματα με αποτυπώματα ασφαλείας Trust-On-First-Use (TOFU). Οι ομάδες χρησιμοποιούν τυχαία κλειδιά 256-bit, τυλιγμένα για κάθε μέλος μέσω ECDH."),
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
                                text = AppStrings.tr(lang, "Local Key Fingerprint (Epoch ${state.encryptionKeyEpoch})", "Αποτύπωμα τοπικού κλειδιού (εποχή ${state.encryptionKeyEpoch})"),
                                style = MaterialTheme.typography.labelSmall,
                                color = p.textMuted
                            )
                            Text(
                                text = state.ecFingerprint,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    color = p.emerald,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                        OutlinedButton(
                            onClick = onRotateKeys,
                            shape = RoundedCornerShape(8.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, p.amber)
                        ) {
                            Text(AppStrings.tr(lang, "Rotate EC Keys", "Ανανέωση κλειδιών EC"), color = p.amber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = p.border)
                    Spacer(modifier = Modifier.height(10.dp))

                    // Encrypted Hybrid Mesh Passphrase (names the relay room and encrypts the channel)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = AppStrings.tr(lang, "Encrypted Hybrid Passphrase", "Κρυπτογραφημένη υβριδική φράση πρόσβασης"),
                                style = MaterialTheme.typography.labelSmall,
                                color = p.textMuted
                            )
                            Text(
                                text = if (state.meshPassphrase.isBlank()) AppStrings.tr(lang, "Default Passphrase", "Προεπιλεγμένη φράση πρόσβασης") else AppStrings.tr(lang, "•••••• (${state.meshPassphrase.length} chars • AES-256-GCM)", "•••••• (${state.meshPassphrase.length} χαρακτήρες • AES-256-GCM)"),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = p.cyan,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold
                                )
                            )
                        }
                        TextButton(onClick = {
                            tempPassphrase = state.meshPassphrase
                            editPassphraseDialog = true
                        }) {
                            Text(AppStrings.tr(lang, "Edit", "Επεξεργασία"), color = p.cyan)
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
                        text = AppStrings.tr(lang, "Location Sharing Privacy (BLE Beacon & Mesh Packets)", "Ιδιωτικότητα κοινοποίησης θέσης (φάρος BLE και πακέτα mesh)"),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = p.textPrimary
                        )
                    )
                    Text(
                        text = when (state.locationShareMode) {
                            LocationShareMode.OFF -> AppStrings.tr(lang, "OFF: Sends 0.0, 0.0 (all zero bytes) in BLE beacons and outgoing packets.", "ΚΛΕΙΣΤΟ: Στέλνει 0.0, 0.0 (όλα μηδενικά bytes) στους φάρους BLE και στα εξερχόμενα πακέτα.")
                            LocationShareMode.COARSE -> AppStrings.tr(lang, "COARSE: Rounds coordinates to 2 decimal places (~1.1 km neighborhood grid).", "ΚΑΤΑ ΠΡΟΣΕΓΓΙΣΗ: Στρογγυλοποιεί τις συντεταγμένες σε 2 δεκαδικά (πλέγμα γειτονιάς ~1,1 km).")
                            LocationShareMode.EXACT -> AppStrings.tr(lang, "EXACT: Broadcasts full 6-decimal-place GPS precision to peers.", "ΑΚΡΙΒΗΣ: Μεταδίδει στους κόμβους τη θέση GPS με πλήρη ακρίβεια 6 δεκαδικών.")
                        },
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(p.surfaceVariant)
                            .border(1.dp, p.border, RoundedCornerShape(8.dp))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        LocationShareMode.entries.forEach { mode ->
                            val isSelected = state.locationShareMode == mode
                            val activeBg = when (mode) {
                                LocationShareMode.OFF -> p.emerald
                                LocationShareMode.COARSE -> p.amber
                                LocationShareMode.EXACT -> p.cyan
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
                                    text = AppStrings.option(lang, mode.label),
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
