// Copyright (c) 2027 Konstantinos Kourtis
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
import com.kostadinosk.pulsemesh.ui.components.AeroGlossBadgeIcon
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.SettingsSafety(
    state: MeshUiState,
    onRunMeshLinkSweep: () -> Unit,
    onSelectAutoCheckInInterval: (Int) -> Unit,
    onSendQuickStatus: (com.kostadinosk.pulsemesh.model.QuickStatusCode) -> Unit,
    onToggleQuickStatusVoice: () -> Unit,
    onSaveIceMedicalCard: (String, String, String) -> Unit,
    onSetDeadManSwitchMinutes: (Int) -> Unit,
    onCheckInDeadManSwitch: () -> Unit,
    onConfigureGeofence: (Boolean, Int) -> Unit,
    modifier: Modifier,
    selectedLaneState: MutableState<String>,
    iceBloodInputState: MutableState<String>,
    iceAllergiesInputState: MutableState<String>,
    iceContactInputState: MutableState<String>,
    iceSavedNoticeState: MutableState<String>,
) {
    val lang = state.appLanguage
    val p = LocalPulsePalette.current
    val cardShape = tacticalCardShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val isGreek = state.appLanguage == "el"
    var selectedLane by selectedLaneState
    var iceBloodInput by iceBloodInputState
    var iceAllergiesInput by iceAllergiesInputState
    var iceContactInput by iceContactInputState
    var iceSavedNotice by iceSavedNoticeState
        // -------------------------------------------------------------
        // LANE: SAFETY & SOS (1.3 QUICK STATUS + 1.4 ICE & DEAD-MAN + 1.5 GEOFENCE + CHECK-IN)
        // -------------------------------------------------------------
        if (selectedLane == "SAFETY") {
        // Tactical Quick-Status (Text + Voice TTS)
        ElevatedCard(
            shape = cardShape,
            colors = CardDefaults.elevatedCardColors(containerColor = p.card),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, p.emerald.copy(alpha = 0.7f), cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = AppStrings.tr(lang, "Quick-Status & Voice Check-Ins", "Ταχεία Κατάσταση & Φωνή"),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = p.emerald)
                        )
                        Text(
                            text = AppStrings.tr(lang, "Broadcast one-tap status beacons with optional spoken voice announcement", "Στείλε με 1 πάτημα κείμενο + φωνητική εκφώνηση στο δίκτυο"),
                            style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                        )
                    }
                    Switch(
                        checked = state.quickStatusVoiceEnabled,
                        onCheckedChange = { onToggleQuickStatusVoice() },
                        modifier = Modifier.testTag("settings_quick_status_voice_switch")
                    )
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (code in com.kostadinosk.pulsemesh.model.QuickStatusCode.entries) {
                        val accent = when (code) {
                            com.kostadinosk.pulsemesh.model.QuickStatusCode.ALL_OK -> p.emerald
                            com.kostadinosk.pulsemesh.model.QuickStatusCode.NEED_HELP -> p.red
                            com.kostadinosk.pulsemesh.model.QuickStatusCode.LOW_BATTERY,
                            com.kostadinosk.pulsemesh.model.QuickStatusCode.NEED_WATER -> p.amber
                            else -> p.cyan
                        }
                        OutlinedButton(
                            onClick = { onSendQuickStatus(code) },
                            border = androidx.compose.foundation.BorderStroke(1.dp, accent),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = if (isGreek) code.labelEl else code.labelEn,
                                color = accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }

        // Offline Emergency Medical / ICE Card + Dead-Man's Switch
        ElevatedCard(
            shape = cardShape,
            colors = CardDefaults.elevatedCardColors(containerColor = p.card),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, p.red.copy(alpha = 0.7f), cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = AppStrings.tr(lang, "Emergency Medical / ICE Card & Dead-Man Switch", "Κάρτα ICE & Διακόπτης Dead-Man"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = p.red)
                )
                Text(
                    text = AppStrings.tr(lang, "Medical info is attached automatically to SOS distress broadcasts. Dead-Man's Switch auto-triggers SOS if you don't check in before countdown ends.", "Τα ιατρικά στοιχεία επισυνάπτονται αυτόματα στις εκπομπές SOS. Ο διακόπτης Dead-Man εκπέμπει SOS αν δεν γίνει check-in πριν λήξει η αντίστροφη μέτρηση."),
                    style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                )
                OutlinedTextField(
                    value = iceBloodInput,
                    onValueChange = { iceBloodInput = it },
                    label = { Text(AppStrings.tr(lang, "Blood Type (e.g. O+, A-)", "Ομάδα Αίματος (π.χ. O+, A-)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = iceAllergiesInput,
                    onValueChange = { iceAllergiesInput = it },
                    label = { Text(AppStrings.tr(lang, "Allergies / Medical Notes", "Αλλεργίες / Ιατρικές Σημειώσεις")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = iceContactInput,
                    onValueChange = { iceContactInput = it },
                    label = { Text(AppStrings.tr(lang, "ICE Contact Name / Phone", "Επαφή ICE (Όνομα / Τηλέφωνο)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            onSaveIceMedicalCard(iceBloodInput, iceAllergiesInput, iceContactInput)
                            iceSavedNotice = AppStrings.tr(lang, "ICE medical card saved offline.", "Η κάρτα ICE αποθηκεύτηκε τοπικά.")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = p.emerald, contentColor = Color.Black),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(AppStrings.tr(lang, "SAVE ICE CARD", "ΑΠΟΘΗΚΕΥΣΗ ICE"), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    if (state.deadManSwitchMinutes > 0) {
                        Button(
                            onClick = onCheckInDeadManSwitch,
                            colors = ButtonDefaults.buttonColors(containerColor = p.cyan, contentColor = Color.Black),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(AppStrings.tr(lang, "I'M OK (${state.deadManRemainingSeconds / 60}m)", "ΕΙΜΑΙ ΚΑΛΑ (${state.deadManRemainingSeconds / 60}λ)"), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                    }
                }
                if (iceSavedNotice.isNotBlank()) {
                    Text(iceSavedNotice, color = p.emerald, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
                Text(
                    text = AppStrings.tr(lang, "Dead-Man's Switch Countdown:", "Αντίστροφη Μέτρηση Dead-Man Switch:"),
                    style = MaterialTheme.typography.labelSmall.copy(color = p.textMuted, fontWeight = FontWeight.Bold)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for ((mins, label) in listOf(0 to AppStrings.tr(lang, "OFF", "ΚΛΕΙΣΤΟ"), 15 to "15m", 30 to "30m", 60 to "60m", 120 to "2h")) {
                        val active = state.deadManSwitchMinutes == mins
                        OutlinedButton(
                            onClick = { onSetDeadManSwitchMinutes(mins) },
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (active) p.red else p.border),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(label, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (active) p.red else p.textSecondary)
                        }
                    }
                }
            }
        }

        // Geofence / Perimeter Alerts
        ElevatedCard(
            shape = cardShape,
            colors = CardDefaults.elevatedCardColors(containerColor = p.card),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, if (state.geofenceEnabled) p.amber else p.border, cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = AppStrings.tr(lang, "Geofence Perimeter Alert", "Ειδοποίηση Περιμέτρου (Geofence)"),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = p.amber)
                        )
                        Text(
                            text = AppStrings.tr(lang, "Draws a perimeter on the map around your location and alerts when any mesh peer drifts outside.", "Σχεδιάζει περίμετρο στον χάρτη γύρω από τη θέση σας και ειδοποιεί αν κάποιος κόμβος απομακρυνθεί."),
                            style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                        )
                    }
                    Switch(
                        checked = state.geofenceEnabled,
                        onCheckedChange = { onConfigureGeofence(it, state.geofenceRadiusMeters) },
                        modifier = Modifier.testTag("toggle_geofence_switch")
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (radius in listOf(100, 250, 500, 1000, 2000)) {
                        val active = state.geofenceRadiusMeters == radius
                        OutlinedButton(
                            onClick = { onConfigureGeofence(true, radius) },
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (active) p.amber else p.border),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = if (radius >= 1000) AppStrings.tr(lang, "${radius / 1000}km", "${radius / 1000}km") else "${radius}m",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (active) p.amber else p.textSecondary
                            )
                        }
                    }
                }
            }
        }

        // SECTION 3: TACTICAL MESH LINK-QUALITY SWEEP & AUTO CHECK-IN TIMER
        ElevatedCard(
            shape = cardShape,
            colors = CardDefaults.elevatedCardColors(containerColor = p.card),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, p.emerald.copy(alpha = 0.7f), cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (p.isAero) {
                            AeroGlossBadgeIcon(
                                imageVector = Icons.Default.Radar,
                                accentColor = p.emerald,
                                contentDescription = AppStrings.tr(lang, "Mesh Radar", "Ραντάρ mesh"),
                                badgeSize = 28.dp,
                                iconSize = 15.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Radar,
                                contentDescription = AppStrings.tr(lang, "Mesh Radar", "Ραντάρ mesh"),
                                tint = p.emerald,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (state.isSimpleMode) AppStrings.tr(lang, "Automated Check-In Timer", "Χρονοδιακόπτης αυτόματου check-in") else AppStrings.tr(lang, "Mesh Link Analyzer & Auto Check-In", "Ανάλυση συνδέσεων mesh και αυτόματο check-in"),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = p.textPrimary
                            )
                        )
                    }
                    Surface(
                        color = p.emeraldDim,
                        shape = RoundedCornerShape(4.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, p.emerald)
                    ) {
                        Text(
                            text = if (state.autoCheckInIntervalMin > 0) AppStrings.tr(lang, "BEACON: ${state.autoCheckInIntervalMin}M", "ΦΑΡΟΣ: ${state.autoCheckInIntervalMin}Λ") else if (state.isSimpleMode) AppStrings.tr(lang, "STANDBY", "ΣΕ ΑΝΑΜΟΝΗ") else AppStrings.tr(lang, "DIAGNOSTIC", "ΔΙΑΓΝΩΣΗ"),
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

                if (!state.isSimpleMode) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = AppStrings.tr(lang, "Probes multi-hop link margin (dB), active radio layers, and flushes queued Store-and-Forward DTN packets, or broadcasts automated periodic status check-ins.", "Ελέγχει το περιθώριο σύνδεσης πολλών αλμάτων (dB), τα ενεργά ραδιοφωνικά στρώματα και αδειάζει τα πακέτα DTN σε αναμονή, ή μεταδίδει αυτόματα περιοδικά check-in κατάστασης."),
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Surface(
                        color = p.background,
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = com.kostadinosk.pulsemesh.util.AppStrings.status(state.appLanguage, state.lastPingSweepReport),
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = if (state.isPingSweepRunning) p.amber else p.emerald,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            modifier = Modifier.padding(12.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Button(
                        onClick = onRunMeshLinkSweep,
                        enabled = !state.isPingSweepRunning,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = p.emerald,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 42.dp)
                            .testTag("run_mesh_link_sweep_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.NetworkCheck,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (state.isPingSweepRunning) AppStrings.tr(lang, "PROBING ALL RADIO LAYERS...", "ΕΛΕΓΧΟΣ ΟΛΩΝ ΤΩΝ ΡΑΔΙΟΦΩΝΙΚΩΝ ΣΤΡΩΜΑΤΩΝ...") else AppStrings.tr(lang, "RUN MESH LINK-QUALITY SWEEP & FLUSH DTN", "ΕΛΕΓΧΟΣ ΠΟΙΟΤΗΤΑΣ MESH ΚΑΙ ΑΔΕΙΑΣΜΑ DTN"),
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = p.border)
                }
                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = AppStrings.tr(lang, "Automated Tactical Check-In Beacon (Dead-Man Timer)", "Αυτόματος φάρος check-in (χρονοδιακόπτης Dead-Man)"),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = p.textPrimary
                    )
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = AppStrings.tr(lang, "Automatically broadcasts your battery level and privacy-filtered GPS status to the team mesh at a fixed interval.", "Μεταδίδει αυτόματα τη στάθμη μπαταρίας και τη θέση GPS (με φίλτρο ιδιωτικότητας) στο mesh της ομάδας σε σταθερά διαστήματα."),
                    style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                )
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(p.surfaceVariant)
                        .border(1.dp, p.border, RoundedCornerShape(8.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val intervals = listOf(0 to AppStrings.tr(lang, "OFF", "ΚΛΕΙΣΤΟ"), 1 to AppStrings.tr(lang, "1 MIN", "1 ΛΕΠ"), 5 to AppStrings.tr(lang, "5 MIN", "5 ΛΕΠ"), 15 to AppStrings.tr(lang, "15 MIN", "15 ΛΕΠ"))
                    intervals.forEach { (mins, label) ->
                        val isSelected = state.autoCheckInIntervalMin == mins
                        val pillColor = if (mins == 0) p.cyan else p.emerald
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 38.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSelected) pillColor else Color.Transparent)
                                .clickable { onSelectAutoCheckInInterval(mins) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = if (isSelected) Color.Black else p.textSecondary,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp
                                )
                            )
                        }
                    }
                }
            }
        }
        } // end selectedLane == "SAFETY"

}
