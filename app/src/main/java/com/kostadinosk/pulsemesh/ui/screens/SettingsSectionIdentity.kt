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
                            contentDescription = "Operator Identity",
                            badgeSize = 28.dp,
                            iconSize = 15.dp,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = "Operator Identity & Unique @Username",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = p.textPrimary
                        )
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Optional (recommended): reserve a @username protected by an 8+ char vault passphrase and Recovery Key so distant friends can connect over Hybrid Relay and you can restore your identity on another device.",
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
                                    text = "Optional @username (Recommended)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = p.textMuted
                                )
                                Text(
                                    text = when {
                                        state.claimedUsername.isNotBlank() && state.isUsernameOnHold ->
                                            "@${state.claimedUsername} • ON HOLD (OFFLINE)"
                                        state.claimedUsername.isNotBlank() ->
                                            "@${state.claimedUsername}"
                                        else -> "Not set yet (Optional, recommended)"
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
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("settings_username_account_button")
                            ) {
                                Text(
                                    text = if (state.claimedUsername.isNotBlank()) "MANAGE / SWITCH" else "RESERVE / RECOVER",
                                    color = p.cyan,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }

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
                                        "Relay: Cloudflare D1 Atomic E2EE"
                                    } else {
                                        "Relay: Free Built-in E2EE (PBKDF2 + ECDSA + PMU2)"
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = if (state.usernameRelayUrl.isNotBlank()) p.emerald else p.cyan,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 9.sp
                                    )
                                )
                                val subStatus = state.usernameRelayTestStatus.ifBlank {
                                    if (state.usernameRelayUrl.isNotBlank()) state.usernameRelayUrl
                                    else "Zero-cost encrypted mode • Optional: set free Cloudflare Worker URL for permanent DB"
                                }
                                Text(
                                    text = subStatus,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = p.textMuted,
                                        fontSize = 9.sp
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
                                    text = if (state.usernameRelayUrl.isNotBlank()) "EDIT URL" else "CLOUDFLARE URL",
                                    color = p.cyan,
                                    fontSize = 9.sp,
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
                                        text = "Encrypted Cross-Device Data Sync",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = p.emerald,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 9.sp
                                        )
                                    )
                                    Text(
                                        text = state.lastAccountBackupSyncStatus.ifBlank {
                                            "Moves chats, contacts, keys, groups & settings when logging in on another device."
                                        },
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = p.textMuted,
                                            fontSize = 9.sp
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
                                        text = "SYNC NOW",
                                        color = p.emerald,
                                        fontSize = 9.sp,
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
                            text = "Node ID (16-bit Hex)",
                            style = MaterialTheme.typography.labelSmall,
                            color = p.textMuted
                        )
                        Text(
                            text = state.localNodeId,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                color = EmeraldMesh,
                                fontFamily = FontFamily.Monospace
                            )
                        )
                    }

                    OutlinedButton(
                        onClick = onRegenerateNodeId,
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, EmeraldMesh)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = EmeraldMesh, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Regenerate ID", color = EmeraldMesh)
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
                            text = "Callsign / Display Name",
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
                        Text("Edit Name", color = CyanGateway)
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
                .border(1.dp, CyanGateway.copy(alpha = 0.7f), cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (isGreek) "Άμεση Σύνδεση Επαφής & Ομάδας με QR" else "QR Contact & Group Instant Join",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = CyanGateway)
                )
                Text(
                    text = if (isGreek) "Μοιραστείτε τον κωδικό QR pulsemesh://join (Node ID, Κωδικός Κλήσης, Κανάλι & Δημόσιο Κλειδί) ή επικολλήστε ένα URI για προσθήκη εκτός δικτύου." else "Share your scannable pulsemesh://join QR code (Node ID, Callsign, Channel & Public Key) or paste a peer's join URI to add them offline.",
                    style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { showInstantJoinQrDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldMesh, contentColor = Color.Black),
                        modifier = Modifier.weight(1f).testTag("settings_show_join_qr_button")
                    ) {
                        Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (isGreek) "ΤΟ QR ΜΟΥ" else "MY JOIN QR", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            val payload = onBuildInstantJoinQr()
                            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("PulseMesh Join URI", payload))
                            joinQrFeedback = if (isGreek) "Το pulsemesh://join URI αντιγράφηκε." else "Copied pulsemesh://join URI to clipboard."
                        },
                        border = androidx.compose.foundation.BorderStroke(1.dp, CyanGateway),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (isGreek) "ΑΝΤΙΓΡΑΦΗ URI" else "COPY URI", color = CyanGateway, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Button(
                    onClick = onOpenQrScanner,
                    colors = ButtonDefaults.buttonColors(containerColor = CyanGateway, contentColor = Color.Black),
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
                    label = { Text(if (isGreek) "Επικόλληση pulsemesh://join?... URI" else "Paste pulsemesh://join?... URI") },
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
                    colors = ButtonDefaults.buttonColors(containerColor = CyanGateway, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isGreek) "ΕΙΣΑΓΩΓΗ ΚΟΜΒΟΥ & ΣΥΝΔΕΣΗ" else "IMPORT PEER & JOIN CHANNEL", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
                if (joinQrFeedback.isNotBlank()) {
                    Text(joinQrFeedback, color = EmeraldMesh, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
        } // end selectedLane == "IDENTITY" (part 1)

}
