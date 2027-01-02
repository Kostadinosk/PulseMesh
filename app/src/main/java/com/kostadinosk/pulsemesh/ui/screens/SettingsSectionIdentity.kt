// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.components.AeroGlossBadgeIcon
import com.kostadinosk.pulsemesh.R
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.SettingsIdentity(
    state: MeshUiState,
    onRegenerateNodeId: () -> Unit,
    onSyncAccountBackupNow: ((Boolean, String) -> Unit) -> Unit,
    onBuildInstantJoinQr: () -> String,
    onImportInstantJoinQr: (String) -> Pair<Boolean, String>,
    onOpenQrScanner: () -> Unit,
    modifier: Modifier,
    editCallsignDialogState: MutableState<Boolean>,
    tempCallsignState: MutableState<String>,
    showUsernameAccountDialogState: MutableState<Boolean>,
    accountDialogRecoveryModeState: MutableState<Boolean>,
    accountUsernameInputState: MutableState<String>,
    showRelayUrlDialogState: MutableState<Boolean>,
    relayUrlInputState: MutableState<String>,
    relayDialogFeedbackState: MutableState<String>,
    accountPinInputState: MutableState<String>,
    accountRecoveryKeyInputState: MutableState<String>,
    accountDialogStatusState: MutableState<String>,
    selectedLaneState: MutableState<String>,
    joinQrImportInputState: MutableState<String>,
    joinQrFeedbackState: MutableState<String>,
    showInstantJoinQrDialogState: MutableState<Boolean>,
) {
    val lang = state.appLanguage
    val p = LocalPulsePalette.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val cardShape = tacticalCardShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val btnShape = tacticalButtonShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val isGreek = state.appLanguage == "el"
    var editCallsignDialog by editCallsignDialogState
    var tempCallsign by tempCallsignState
    var showUsernameAccountDialog by showUsernameAccountDialogState
    var accountDialogRecoveryMode by accountDialogRecoveryModeState
    var accountUsernameInput by accountUsernameInputState
    var showRelayUrlDialog by showRelayUrlDialogState
    var relayUrlInput by relayUrlInputState
    var relayDialogFeedback by relayDialogFeedbackState
    var accountPinInput by accountPinInputState
    var accountRecoveryKeyInput by accountRecoveryKeyInputState
    var accountDialogStatus by accountDialogStatusState
    var selectedLane by selectedLaneState
    var joinQrImportInput by joinQrImportInputState
    var joinQrFeedback by joinQrFeedbackState
    var showInstantJoinQrDialog by showInstantJoinQrDialogState
        // -------------------------------------------------------------
        // LANE: IDENTITY & QR (CLOUDFLARE D1 @USERNAME + 3.3 QR INSTANT JOIN)
        // -------------------------------------------------------------
        if (selectedLane == "IDENTITY") {
        ElevatedCard(
            shape = cardShape,
            colors = CardDefaults.elevatedCardColors(containerColor = p.card),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, p.border, cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (p.isAero) {
                        AeroGlossBadgeIcon(
                            imageVector = Icons.Default.Badge,
                            accentColor = p.cyan,
                            contentDescription = AppStrings.tr(lang, "Operator Identity", "Ταυτότητα χειριστή"),
                            badgeSize = 28.dp,
                            iconSize = 15.dp,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = AppStrings.tr(lang, "Operator Identity & Unique @Username", "Ταυτότητα χειριστή και μοναδικό @Username"),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = p.textPrimary
                        )
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = AppStrings.tr(lang, "Optional (recommended): reserve a @username protected by an 8+ char vault passphrase and Recovery Key so distant friends can connect over Hybrid Relay and you can restore your identity on another device.", "Προαιρετικό (προτείνεται): κρατήστε ένα @username προστατευμένο με φράση πρόσβασης θησαυροφυλακίου 8+ χαρακτήρων και Κλειδί Ανάκτησης, ώστε μακρινοί φίλοι να συνδέονται μέσω υβριδικού αναμεταδότη και να μπορείτε να επαναφέρετε την ταυτότητά σας σε άλλη συσκευή."),
                    style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                )
                Spacer(modifier = Modifier.height(12.dp))

                // Unique @Username + Recovery Key block
                Surface(
                    color = p.surfaceVariant,
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (state.claimedUsername.isNotBlank()) p.emerald else p.border
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = AppStrings.tr(lang, "Optional @username (Recommended)", "Προαιρετικό @username (προτείνεται)"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = p.textMuted
                                )
                                Text(
                                    text = when {
                                        state.claimedUsername.isNotBlank() && state.isUsernameOnHold ->
                                            AppStrings.tr(lang, "@${state.claimedUsername} • ON HOLD (OFFLINE)", "@${state.claimedUsername} • ΣΕ ΑΝΑΜΟΝΗ (ΕΚΤΟΣ ΔΙΚΤΥΟΥ)")
                                        state.claimedUsername.isNotBlank() ->
                                            "@${state.claimedUsername}"
                                        else -> AppStrings.tr(lang, "Not set yet (Optional, recommended)", "Δεν έχει οριστεί (προαιρετικό, προτείνεται)")
                                    },
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        color = when {
                                            state.claimedUsername.isNotBlank() && state.isUsernameOnHold -> p.amber
                                            state.claimedUsername.isNotBlank() -> p.emerald
                                            else -> p.textSecondary
                                        },
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                )
                                if (state.usernameAuthStatus.isNotBlank()) {
                                    Text(
                                        text = state.usernameAuthStatus,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = if (state.isUsernameOnHold) p.amber else p.textSecondary,
                                            fontSize = 10.sp
                                        )
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    accountDialogStatus = ""
                                    accountDialogRecoveryMode = false
                                    accountUsernameInput = state.claimedUsername
                                    accountPinInput = ""
                                    accountRecoveryKeyInput = ""
                                    showUsernameAccountDialog = true
                                },
                                shape = btnShape,
                                border = androidx.compose.foundation.BorderStroke(1.dp, p.cyan),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("settings_username_account_button")
                            ) {
                                Text(
                                    text = if (state.claimedUsername.isNotBlank()) AppStrings.tr(lang, "MANAGE / SWITCH", "ΔΙΑΧΕΙΡΙΣΗ / ΑΛΛΑΓΗ") else AppStrings.tr(lang, "RESERVE / RECOVER", "ΚΡΑΤΗΣΗ / ΑΝΑΚΤΗΣΗ"),
                                    color = p.cyan,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }

                        ChangePasswordRow(lang = state.appLanguage, hasAccount = state.claimedUsername.isNotBlank())

                        // Encrypted Relay Backend Row (Free Built-in E2EE vs Free Cloudflare D1)
                        HorizontalDivider(color = p.border.copy(alpha = 0.5f))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (state.usernameRelayUrl.isNotBlank()) {
                                        AppStrings.tr(lang, "Relay: Cloudflare D1 Atomic E2EE", "Αναμεταδότης: Cloudflare D1 ατομικό E2EE")
                                    } else {
                                        AppStrings.tr(lang, "Relay: Free Built-in E2EE (PBKDF2 + ECDSA + PMU2)", "Αναμεταδότης: δωρεάν ενσωματωμένο E2EE (PBKDF2 + ECDSA + PMU2)")
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = if (state.usernameRelayUrl.isNotBlank()) p.emerald else p.cyan,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp
                                    )
                                )
                                val subStatus = state.usernameRelayTestStatus.ifBlank {
                                    if (state.usernameRelayUrl.isNotBlank()) state.usernameRelayUrl
                                    else AppStrings.tr(lang, "Zero-cost encrypted mode • Optional: set free Cloudflare Worker URL for permanent DB", "Κρυπτογραφημένη λειτουργία χωρίς κόστος • Προαιρετικά: ορίστε δωρεάν διεύθυνση Cloudflare Worker για μόνιμη βάση")
                                }
                                Text(
                                    text = subStatus,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = p.textMuted,
                                        fontSize = 10.sp
                                    ),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            TextButton(
                                onClick = {
                                    relayUrlInput = state.usernameRelayUrl
                                    relayDialogFeedback = ""
                                    showRelayUrlDialog = true
                                },
                                modifier = Modifier.testTag("settings_username_relay_button")
                            ) {
                                Text(
                                    text = if (state.usernameRelayUrl.isNotBlank()) AppStrings.tr(lang, "EDIT URL", "ΑΛΛΑΓΗ URL") else AppStrings.tr(lang, "CLOUDFLARE URL", "URL CLOUDFLARE"),
                                    color = p.cyan,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }

                        if (state.claimedUsername.isNotBlank()) {
                            HorizontalDivider(color = p.border.copy(alpha = 0.5f))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = AppStrings.tr(lang, "Encrypted Cross-Device Data Sync", "Κρυπτογραφημένος συγχρονισμός μεταξύ συσκευών"),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = p.emerald,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp
                                        )
                                    )
                                    Text(
                                        text = state.lastAccountBackupSyncStatus.ifBlank {
                                            AppStrings.tr(lang, "Moves chats, contacts, keys, groups & settings when logging in on another device.", "Μεταφέρει συνομιλίες, επαφές, κλειδιά, ομάδες και ρυθμίσεις όταν συνδέεστε σε άλλη συσκευή.")
                                        },
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = p.textMuted,
                                            fontSize = 10.sp
                                        ),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                TextButton(
                                    onClick = { onSyncAccountBackupNow { _, _ -> } },
                                    modifier = Modifier.testTag("settings_sync_backup_button")
                                ) {
                                    Text(
                                        text = AppStrings.tr(lang, "SYNC NOW", "ΣΥΓΧΡΟΝΙΣΜΟΣ"),
                                        color = p.emerald,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = AppStrings.tr(lang, "Node ID (16-bit Hex)", "Node ID (16-bit δεκαεξαδικό)"),
                            style = MaterialTheme.typography.labelSmall,
                            color = p.textMuted
                        )
                        Text(
                            text = state.localNodeId,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                color = p.emerald,
                                fontFamily = FontFamily.Monospace
                            )
                        )
                    }

                    OutlinedButton(
                        onClick = onRegenerateNodeId,
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, p.emerald)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = p.emerald, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(AppStrings.tr(lang, "Regenerate ID", "Νέο ID"), color = p.emerald)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = p.border)
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = AppStrings.tr(lang, "Callsign / Display Name", "Διακριτικό / Εμφανιζόμενο όνομα"),
                            style = MaterialTheme.typography.labelSmall,
                            color = p.textMuted
                        )
                        Text(
                            text = state.operatorCallsign,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = p.textPrimary
                            )
                        )
                    }

                    TextButton(onClick = {
                        tempCallsign = state.operatorCallsign
                        editCallsignDialog = true
                    }) {
                        Text(AppStrings.tr(lang, "Edit Name", "Αλλαγή ονόματος"), color = p.cyan)
                    }
                }
            }
        }

        // QR Contact & Group Instant Join Card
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
                    text = AppStrings.tr(lang, "QR Contact & Group Instant Join", "Άμεση Σύνδεση Επαφής & Ομάδας με QR"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = p.cyan)
                )
                Text(
                    text = AppStrings.tr(lang, "Share your scannable pulsemesh://join QR code (Node ID, Callsign, Channel & Public Key) or paste a peer's join URI to add them offline.", "Μοιραστείτε τον κωδικό QR pulsemesh://join (Node ID, Κωδικός Κλήσης, Κανάλι & Δημόσιο Κλειδί) ή επικολλήστε ένα URI για προσθήκη εκτός δικτύου."),
                    style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { showInstantJoinQrDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = p.emerald, contentColor = Color.Black),
                        modifier = Modifier.weight(1f).testTag("settings_show_join_qr_button")
                    ) {
                        Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(AppStrings.tr(lang, "MY JOIN QR", "ΤΟ QR ΜΟΥ"), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            val payload = onBuildInstantJoinQr()
                            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText(AppStrings.tr(lang, "PulseMesh Join URI", "URI σύνδεσης PulseMesh"), payload))
                            joinQrFeedback = AppStrings.tr(lang, "Copied pulsemesh://join URI to clipboard.", "Το pulsemesh://join URI αντιγράφηκε.")
                        },
                        border = androidx.compose.foundation.BorderStroke(1.dp, p.cyan),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(AppStrings.tr(lang, "COPY URI", "ΑΝΤΙΓΡΑΦΗ URI"), color = p.cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Button(
                    onClick = onOpenQrScanner,
                    colors = ButtonDefaults.buttonColors(containerColor = p.cyan, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth().testTag("settings_scan_qr_button")
                ) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = AppStrings.resolve(context, state.appLanguage, R.string.qr_scan_button),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = AppStrings.resolve(context, state.appLanguage, R.string.nfc_tap_to_pair_ready),
                    color = p.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp
                )
                if (state.lastQrPairingStatus.isNotBlank()) {
                    Text(
                        text = state.lastQrPairingStatus,
                        color = p.emerald,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp
                    )
                }
                OutlinedTextField(
                    value = joinQrImportInput,
                    onValueChange = { joinQrImportInput = it },
                    label = { Text(AppStrings.tr(lang, "Paste pulsemesh://join?... URI", "Επικόλληση pulsemesh://join?... URI")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val (ok, msg) = onImportInstantJoinQr(joinQrImportInput)
                        joinQrFeedback = msg
                        if (ok) joinQrImportInput = ""
                    },
                    enabled = joinQrImportInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = p.cyan, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(AppStrings.tr(lang, "IMPORT PEER & JOIN CHANNEL", "ΕΙΣΑΓΩΓΗ ΚΟΜΒΟΥ & ΣΥΝΔΕΣΗ"), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
                if (joinQrFeedback.isNotBlank()) {
                    Text(joinQrFeedback, color = p.emerald, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
        } // end selectedLane == "IDENTITY" (part 1)

}
