// Copyright (c) 2026 Konstantinos Kourtis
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.R
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.SettingsRelayAudio(
    state: MeshUiState,
    onToggleBackgroundRelayService: () -> Unit,
    onToggleVolumeButtonPtt: () -> Unit,
    onToggleRadioVoxBridge: () -> Unit,
    onToggleDeadReckoning: () -> Unit,
    onToggleBreadcrumbRecording: () -> Unit,
    onClearBreadcrumbTrail: () -> Unit,
    onShareBreadcrumbTrail: () -> Unit,
    onBroadcastOfflineMapTiles: () -> Unit,
    onTransmitKeyVerifyChirp: () -> Unit,
    onCycleMessageBurnTtl: () -> Unit,
    onExportGpx: () -> String,
    onDeleteAccountInfo: (username: String, pin: String, recoveryKey: String) -> Pair<Boolean, String>,
    onBuildInstantJoinQr: () -> String,
    onCheckForUpdateNow: () -> Unit,
    onToggleBell202Modem: () -> Unit,
    onTransmitBell202Chirp: () -> Unit,
    onPurgePhantomPeers: () -> Unit,
    onStartVerifiedUpdate: () -> Unit,
    modifier: Modifier,
    showDuressDialogState: MutableState<Boolean>,
    duressPinInputState: MutableState<String>,
    duressFeedbackState: MutableState<String>,
    showGpxDialogState: MutableState<Boolean>,
    gpxTextInputState: MutableState<String>,
    gpxFeedbackState: MutableState<String>,
    showDeleteAccountDialogState: MutableState<Boolean>,
    deleteAccountUsernameInputState: MutableState<String>,
    deleteAccountPinInputState: MutableState<String>,
    deleteAccountRecoveryInputState: MutableState<String>,
    deleteAccountFeedbackState: MutableState<String>,
    deleteAccountErrorState: MutableState<String>,
    selectedLaneState: MutableState<String>,
    showInstantJoinQrDialogState: MutableState<Boolean>,
) {
    val lang = state.appLanguage
    val p = LocalPulsePalette.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val cardShape = tacticalCardShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val btnShape = tacticalButtonShape(state.isSimpleMode, p.isOriginal, p.isAero)
    var showDuressDialog by showDuressDialogState
    var duressPinInput by duressPinInputState
    var duressFeedback by duressFeedbackState
    var showGpxDialog by showGpxDialogState
    var gpxTextInput by gpxTextInputState
    var gpxFeedback by gpxFeedbackState
    var showDeleteAccountDialog by showDeleteAccountDialogState
    var deleteAccountUsernameInput by deleteAccountUsernameInputState
    var deleteAccountPinInput by deleteAccountPinInputState
    var deleteAccountRecoveryInput by deleteAccountRecoveryInputState
    var deleteAccountFeedback by deleteAccountFeedbackState
    var deleteAccountError by deleteAccountErrorState
    var selectedLane by selectedLaneState
    var showInstantJoinQrDialog by showInstantJoinQrDialogState
        // -----------------------------------------------------------------
        // PULSEMESH FIELD RELAY, AUDIO, MAPS & SECURITY CONTROLS
        // -----------------------------------------------------------------
        if (selectedLane == "RADIOS" || selectedLane == "SAFETY" || selectedLane == "POWER" || selectedLane == "MAPS" || selectedLane == "SECURITY") {
        Card(
            colors = CardDefaults.cardColors(containerColor = p.card),
            shape = cardShape,
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, p.cyan.copy(alpha = 0.55f), cardShape)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.RocketLaunch,
                        contentDescription = AppStrings.tr(lang, "Field Upgrades", "Αναβαθμίσεις πεδίου"),
                        tint = p.cyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = AppStrings.tr(lang, "v1.1 Field Relay, Audio & Security", "v1.1 Αναμετάδοση πεδίου, ήχος και ασφάλεια"),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = p.cyan
                        )
                    )
                }

                // 1. Background Foreground Relay Service
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = AppStrings.tr(lang, "24/7 Background Mesh Relay Service", "Υπηρεσία αναμετάδοσης mesh 24/7 στο παρασκήνιο"),
                            style = MaterialTheme.typography.bodyMedium.copy(color = p.textPrimary, fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = AppStrings.tr(lang, "Holds WakeLock & MulticastLock while screen is off", "Κρατά WakeLock και MulticastLock με σβηστή οθόνη"),
                            style = MaterialTheme.typography.labelSmall.copy(color = p.textSecondary)
                        )
                    }
                    Switch(
                        checked = state.isBackgroundRelayServiceEnabled,
                        onCheckedChange = { onToggleBackgroundRelayService() },
                        modifier = Modifier.testTag("toggle_background_relay")
                    )
                }

                // 2. Hardware Volume-Down PTT
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = AppStrings.tr(lang, "Hardware Volume-Down PTT", "PTT με το πλήκτρο μείωσης έντασης"),
                            style = MaterialTheme.typography.bodyMedium.copy(color = p.textPrimary, fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = AppStrings.tr(lang, "Hold Volume Down or Headset button to talk", "Κρατήστε το πλήκτρο μείωσης έντασης ή του ακουστικού για να μιλήσετε"),
                            style = MaterialTheme.typography.labelSmall.copy(color = p.textSecondary)
                        )
                    }
                    Switch(
                        checked = state.isVolumeButtonPttEnabled,
                        onCheckedChange = { onToggleVolumeButtonPtt() },
                        modifier = Modifier.testTag("toggle_hw_volume_ptt")
                    )
                }

                // 3. Wired Baofeng Radio VOX Pre-Key Pilot
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = AppStrings.tr(lang, "Wired Radio VOX Pre-Key Pilot", "Πρόθεμα VOX για ενσύρματο ασύρματο"),
                            style = MaterialTheme.typography.bodyMedium.copy(color = p.textPrimary, fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = AppStrings.tr(lang, "Prepends 180ms 1kHz tone for Baofeng K1 / UHF VOX", "Προσθέτει τόνο 1kHz 180ms για VOX Baofeng K1 / UHF"),
                            style = MaterialTheme.typography.labelSmall.copy(color = p.textSecondary)
                        )
                    }
                    Switch(
                        checked = state.isRadioVoxBridgeEnabled,
                        onCheckedChange = { onToggleRadioVoxBridge() },
                        modifier = Modifier.testTag("toggle_vox_bridge")
                    )
                }

                // 4. Dead-Reckoning Step Counter Fallback
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = AppStrings.tr(lang, "Step Dead-Reckoning (${state.stepCount} steps)", "Υπολογισμός θέσης με βήματα (${state.stepCount} βήματα)"),
                            style = MaterialTheme.typography.bodyMedium.copy(color = p.textPrimary, fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = AppStrings.tr(lang, "Estimates movement via compass + steps when GPS is jammed", "Εκτιμά την κίνηση με πυξίδα και βήματα όταν το GPS δέχεται παρεμβολές"),
                            style = MaterialTheme.typography.labelSmall.copy(color = p.textSecondary)
                        )
                    }
                    Switch(
                        checked = state.isDeadReckoningEnabled,
                        onCheckedChange = { onToggleDeadReckoning() },
                        modifier = Modifier.testTag("toggle_dead_reckoning")
                    )
                }

                // 5. Breadcrumb Trail & GPX Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = AppStrings.tr(lang, "Offline Breadcrumb Trail (${state.breadcrumbs.size} pts)", "Διαδρομή ψίχουλων εκτός δικτύου (${state.breadcrumbs.size} σημεία)"),
                            style = MaterialTheme.typography.bodyMedium.copy(color = p.textPrimary, fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = AppStrings.tr(lang, "Records local track + GPX import/export", "Καταγράφει τοπική διαδρομή + εισαγωγή/εξαγωγή GPX"),
                            style = MaterialTheme.typography.labelSmall.copy(color = p.textSecondary)
                        )
                    }
                    Switch(
                        checked = state.isBreadcrumbRecording,
                        onCheckedChange = { onToggleBreadcrumbRecording() },
                        modifier = Modifier.testTag("toggle_breadcrumbs")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onShareBreadcrumbTrail,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(AppStrings.tr(lang, "Broadcast Trail", "Μετάδοση διαδρομής"), fontSize = 11.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            gpxTextInput = onExportGpx()
                            gpxFeedback = AppStrings.tr(lang, "Exported ${state.breadcrumbs.size} track points to GPX.", "Εξήχθησαν ${state.breadcrumbs.size} σημεία διαδρομής σε GPX.")
                            showGpxDialog = true
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(AppStrings.tr(lang, "GPX I/O", "GPX Ε/Ε"), fontSize = 11.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onClearBreadcrumbTrail,
                        modifier = Modifier.weight(0.8f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(AppStrings.tr(lang, "Clear", "Διαγραφή"), fontSize = 11.sp, color = p.red, maxLines = 1)
                    }
                }

                // 6. P2P Offline Map Tile Sync
                Text(
                    text = com.kostadinosk.pulsemesh.util.AppStrings.status(state.appLanguage, state.p2pTileSyncStatus),
                    style = MaterialTheme.typography.labelSmall.copy(color = p.textMuted, fontFamily = FontFamily.Monospace)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onBroadcastOfflineMapTiles,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = p.cyan, contentColor = Color.Black),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(AppStrings.tr(lang, "Beam Map Tiles P2P", "Αποστολή πλακιδίων χάρτη P2P"), fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onTransmitKeyVerifyChirp,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(AppStrings.tr(lang, "50-baud FSK Key Chirp (Exp.)", "Ηχητικό σήμα κλειδιού FSK 50 baud (πειρ.)"), fontSize = 11.sp, maxLines = 1)
                    }
                }

                // 7. Auto-Burn TTL & Duress PIN Wipe
                val burnLabel = when (state.messageBurnTtlSeconds) {
                    60 -> AppStrings.tr(lang, "1 MIN", "1 ΛΕΠ")
                    300 -> AppStrings.tr(lang, "5 MIN", "5 ΛΕΠ")
                    3600 -> AppStrings.tr(lang, "1 HOUR", "1 ΩΡΑ")
                    86400 -> AppStrings.tr(lang, "24 HOURS", "24 ΩΡΕΣ")
                    else -> AppStrings.tr(lang, "OFF", "ΚΛΕΙΣΤΟ")
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onCycleMessageBurnTtl,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(AppStrings.tr(lang, "Burn TTL: $burnLabel", "Αυτοκαταστροφή: $burnLabel"), fontSize = 11.sp, maxLines = 1)
                    }
                    Button(
                        onClick = {
                            duressPinInput = ""
                            duressFeedback = ""
                            showDuressDialog = true
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.hasDuressPin) p.amber else p.red,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            if (state.hasDuressPin) AppStrings.tr(lang, "Duress PIN (Armed)", "PIN εξαναγκασμού (ενεργό)") else AppStrings.tr(lang, "Set Duress Wipe PIN", "Ορισμός PIN διαγραφής εξαναγκασμού"),
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }
                }
            }
        }
        } // end Field Relay/Audio/Security Card

        // Delete Account Information Card (inside IDENTITY lane)
        if (selectedLane == "IDENTITY") {
        Surface(
            color = p.card,
            shape = cardShape,
            border = androidx.compose.foundation.BorderStroke(1.dp, p.red.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = AppStrings.tr(lang, "DELETE ACCOUNT INFORMATION", "ΔΙΑΓΡΑΦΗ ΣΤΟΙΧΕΙΩΝ ΛΟΓΑΡΙΑΣΜΟΥ"),
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = p.red,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    )
                    Text(
                        text = AppStrings.tr(lang, "Permanently erase a username's saved credentials, keys, claims, and local chat history from this device.", "Διαγράφει οριστικά από αυτή τη συσκευή τα αποθηκευμένα διαπιστευτήρια, κλειδιά, δεσμεύσεις και το τοπικό ιστορικό συνομιλιών ενός ονόματος χρήστη."),
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary, fontSize = 11.sp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Button(
                    onClick = {
                        deleteAccountUsernameInput = state.claimedUsername
                        deleteAccountPinInput = ""
                        deleteAccountRecoveryInput = ""
                        deleteAccountFeedback = ""
                        deleteAccountError = ""
                        showDeleteAccountDialog = true
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.red, contentColor = Color.White),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.testTag("delete_account_info_button")
                ) {
                    Text(AppStrings.tr(lang, "DELETE", "ΔΙΑΓΡΑΦΗ"), fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            }
            if (deleteAccountFeedback.isNotBlank()) {
                Text(
                    text = deleteAccountFeedback,
                    color = p.emerald,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                )
            }
        }
        } // end selectedLane == "IDENTITY" (part 2)

        if (showInstantJoinQrDialog) {
            val joinPayload = remember(state.localNodeId, state.operatorCallsign, state.meshChannel, state.ecFingerprint) {
                onBuildInstantJoinQr()
            }
            val joinBmp = remember(joinPayload) {
                com.kostadinosk.pulsemesh.util.QrCodeGenerator.generateBitmap(joinPayload, 360)?.asImageBitmap()
            }
            AlertDialog(
                onDismissRequest = { showInstantJoinQrDialog = false },
                containerColor = p.card,
                title = {
                    Text(
                        text = AppStrings.tr(lang, "INSTANT CONTACT & GROUP JOIN QR", "QR ΑΜΕΣΗΣ ΣΥΝΔΕΣΗΣ ΕΠΑΦΗΣ ΚΑΙ ΟΜΑΔΑΣ"),
                        color = p.emerald,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp
                    )
                },
                text = {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (joinBmp != null) {
                            Surface(
                                color = Color.White,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.size(220.dp)
                            ) {
                                androidx.compose.foundation.Image(
                                    bitmap = joinBmp,
                                    contentDescription = AppStrings.tr(lang, "Instant Join QR", "QR άμεσης σύνδεσης"),
                                    modifier = Modifier.fillMaxSize().padding(8.dp)
                                )
                            }
                        }
                        Text(
                            text = joinPayload,
                            color = p.cyan,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { showInstantJoinQrDialog = false },
                        colors = ButtonDefaults.buttonColors(containerColor = p.emerald, contentColor = Color.Black)
                    ) {
                        Text(AppStrings.tr(lang, "DONE", "ΤΕΛΟΣ"), fontWeight = FontWeight.Bold)
                    }
                }
            )
        }

        if (showDeleteAccountDialog) {
            val activeNormUser = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(state.claimedUsername)
            val inputNormUser = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(deleteAccountUsernameInput)
            val isAuthenticatedBySession = activeNormUser.isNotBlank() && (inputNormUser.isBlank() || inputNormUser == activeNormUser)

            AlertDialog(
                onDismissRequest = { showDeleteAccountDialog = false },
                containerColor = p.card,
                title = {
                    Text(
                        text = AppStrings.tr(lang, "DELETE ACCOUNT DATA", "ΔΙΑΓΡΑΦΗ ΔΕΔΟΜΕΝΩΝ ΛΟΓΑΡΙΑΣΜΟΥ"),
                        color = p.red,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = if (isAuthenticatedBySession) {
                                AppStrings.tr(lang, "Signed in as @$activeNormUser. Confirm below to permanently erase your account credentials, keys, claims, and local chat history.", "Συνδεδεμένοι ως @$activeNormUser. Επιβεβαιώστε παρακάτω για να διαγράψετε οριστικά τα διαπιστευτήρια, τα κλειδιά, τις δεσμεύσεις και το τοπικό ιστορικό συνομιλιών του λογαριασμού σας.")
                            } else {
                                AppStrings.tr(lang, "Not signed in to this account. To delete without an active session, enter the @username AND BOTH its PIN and Recovery Key.", "Δεν είστε συνδεδεμένοι σε αυτόν τον λογαριασμό. Για διαγραφή χωρίς ενεργή συνεδρία, πληκτρολογήστε το @username ΚΑΙ ΤΟ PIN ΚΑΙ το Κλειδί Ανάκτησης.")
                            },
                            color = if (isAuthenticatedBySession) p.emerald else p.amber,
                            fontSize = 11.5.sp
                        )
                        OutlinedTextField(
                            value = deleteAccountUsernameInput,
                            onValueChange = {
                                deleteAccountUsernameInput = it
                                deleteAccountError = ""
                            },
                            label = { Text(AppStrings.tr(lang, "Account @username", "@username λογαριασμού")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (!isAuthenticatedBySession) {
                            OutlinedTextField(
                                value = deleteAccountPinInput,
                                onValueChange = {
                                    deleteAccountPinInput = it
                                    deleteAccountError = ""
                                },
                                label = { Text(AppStrings.tr(lang, "Account PIN (required)", "PIN λογαριασμού (απαιτείται)")) },
                                singleLine = true,
                                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = deleteAccountRecoveryInput,
                                onValueChange = {
                                    deleteAccountRecoveryInput = it
                                    deleteAccountError = ""
                                },
                                label = { Text(AppStrings.tr(lang, "Recovery Key PMRK-... (required)", "Κλειδί Ανάκτησης PMRK-... (απαιτείται)")) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (deleteAccountError.isNotBlank()) {
                            Text(
                                text = deleteAccountError,
                                color = p.red,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                        }
                    }
                },
                confirmButton = {
                    val canSubmit = isAuthenticatedBySession ||
                        (inputNormUser.isNotBlank() && deleteAccountPinInput.isNotBlank() && deleteAccountRecoveryInput.isNotBlank())
                    Button(
                        enabled = canSubmit,
                        onClick = {
                            val (ok, msg) = onDeleteAccountInfo(
                                deleteAccountUsernameInput,
                                deleteAccountPinInput,
                                deleteAccountRecoveryInput
                            )
                            if (ok) {
                                deleteAccountFeedback = msg
                                deleteAccountError = ""
                                deleteAccountPinInput = ""
                                deleteAccountRecoveryInput = ""
                                showDeleteAccountDialog = false
                            } else {
                                deleteAccountError = msg
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = p.red, contentColor = Color.White)
                    ) {
                        Text(AppStrings.tr(lang, "ERASE PERMANENTLY", "ΟΡΙΣΤΙΚΗ ΔΙΑΓΡΑΦΗ"), fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteAccountDialog = false }) {
                        Text(AppStrings.tr(lang, "Cancel", "Ακύρωση"), color = p.textSecondary)
                    }
                }
            )
        }

        // Smart Link-Cost Router Telemetry & Startup App Update Checker Card
        Surface(
            color = p.card,
            shape = cardShape,
            border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .testTag("smart_router_updates_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = AppStrings.tr(lang, "SMART TRANSPORT ROUTER & APP UPDATES", "ΕΞΥΠΝΟΣ ΔΡΟΜΟΛΟΓΗΤΗΣ ΚΑΙ ΕΝΗΜΕΡΩΣΕΙΣ"),
                    color = p.cyan,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
                Text(
                    text = com.kostadinosk.pulsemesh.util.AppStrings.status(state.appLanguage, state.routerSummary),
                    color = p.textPrimary,
                    fontSize = 12.sp
                )
                Text(
                    text = AppStrings.tr(lang, "PMB2 Compact Savings: ${state.binaryBytesSaved} B • PMB2 Peers: ${state.pmb2PeerCount} • ACK Failovers: ${state.routerFailoverCount} • WebSocket Clients: ${state.webPortalStatus.wsClientCount}", "Εξοικονόμηση PMB2: ${state.binaryBytesSaved} B • Κόμβοι PMB2: ${state.pmb2PeerCount} • Εναλλαγές ACK: ${state.routerFailoverCount} • Πελάτες WebSocket: ${state.webPortalStatus.wsClientCount}"),
                    color = p.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onCheckForUpdateNow,
                        enabled = !state.isCheckingForUpdate,
                        shape = btnShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = p.cyan,
                            contentColor = Color.Black
                        ),
                        modifier = Modifier.testTag("check_for_updates_btn")
                    ) {
                        Text(
                            text = AppStrings.resolve(
                                context,
                                state.appLanguage,
                                if (state.isCheckingForUpdate) R.string.update_checking else R.string.update_check_button
                            ),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    state.availableUpdate?.let { upd ->
                        Button(
                            onClick = onStartVerifiedUpdate,
                            shape = btnShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = p.emerald,
                                contentColor = Color.Black
                            ),
                            modifier = Modifier.testTag("verified_update_install_btn")
                        ) {
                            Text(
                                text = AppStrings.resolve(context, state.appLanguage, R.string.update_verified_install, upd.latestVersion),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent(
                                            android.content.Intent.ACTION_VIEW,
                                            android.net.Uri.parse(upd.releasePageUrl)
                                        )
                                    )
                                }
                            },
                            shape = btnShape
                        ) {
                            Text(
                                text = AppStrings.resolve(context, state.appLanguage, R.string.update_github_fallback),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                if (state.apkUpdateInstallState.stage != com.kostadinosk.pulsemesh.service.ApkInstallStage.IDLE &&
                    state.apkUpdateInstallState.message.isNotBlank()
                ) {
                    val installColor = when (state.apkUpdateInstallState.stage) {
                        com.kostadinosk.pulsemesh.service.ApkInstallStage.FAILED -> p.red
                        com.kostadinosk.pulsemesh.service.ApkInstallStage.INSTALLED -> p.emerald
                        else -> p.cyan
                    }
                    Text(
                        text = state.apkUpdateInstallState.message,
                        color = installColor,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onToggleBell202Modem,
                        shape = btnShape,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (state.bell202ModemEnabled) p.emerald else p.border
                        ),
                        modifier = Modifier.testTag("bell202_toggle_btn")
                    ) {
                        Text(
                            text = if (state.bell202ModemEnabled) AppStrings.tr(lang, "BELL 202 AFSK RX: ON", "BELL 202 AFSK RX: ΝΑΙ") else AppStrings.tr(lang, "BELL 202 AFSK RX: OFF", "BELL 202 AFSK RX: ΟΧΙ"),
                            color = if (state.bell202ModemEnabled) p.emerald else p.textSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    OutlinedButton(
                        onClick = onTransmitBell202Chirp,
                        shape = btnShape,
                        border = androidx.compose.foundation.BorderStroke(1.dp, p.cyan),
                        modifier = Modifier.testTag("bell202_chirp_btn")
                    ) {
                        Text(
                            text = AppStrings.tr(lang, "CHIRP BELL 202", "ΣΗΜΑ BELL 202"),
                            color = p.cyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onPurgePhantomPeers,
                        shape = btnShape,
                        border = androidx.compose.foundation.BorderStroke(1.dp, p.amber),
                        modifier = Modifier.testTag("purge_phantom_peers_btn")
                    ) {
                        Text(
                            text = AppStrings.tr(lang, "PURGE CACHED / PHANTOM PEERS", "ΕΚΚΑΘΑΡΙΣΗ ΠΑΛΙΩΝ / ΦΑΝΤΑΣΜΑΤΩΝ ΚΟΜΒΩΝ"),
                            color = p.amber,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                if (state.lastPurgeStatus.isNotBlank()) {
                    Text(
                        text = state.lastPurgeStatus,
                        color = p.emerald,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
                if (state.updateCheckStatus.isNotBlank()) {
                    Text(
                        text = state.updateCheckStatus,
                        color = if (state.availableUpdate != null) p.emerald else p.textMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            }
        }

        // About & GNU GPL-3.0 License Footer Notice
        Text(
            text = "PulseMesh v${com.kostadinosk.pulsemesh.BuildConfig.VERSION_NAME} (${com.kostadinosk.pulsemesh.BuildConfig.FLAVOR_TIER}) • © 2026 Konstantinos Kourtis • GNU GPL-3.0",
            style = MaterialTheme.typography.labelSmall.copy(
                color = p.textMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            ),
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(vertical = 8.dp)
                .testTag("about_gpl_footer")
        )
}
