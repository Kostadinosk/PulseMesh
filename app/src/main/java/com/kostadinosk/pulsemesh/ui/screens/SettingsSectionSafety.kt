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
                .border(1.dp, EmeraldMesh.copy(alpha = 0.7f), cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isGreek) "Ταχεία Κατάσταση & Φωνή" else "Quick-Status & Voice Check-Ins",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = EmeraldMesh)
                        )
                        Text(
                            text = if (isGreek) "Στείλε με 1 πάτημα κείμενο + φωνητική εκφώνηση στο δίκτυο" else "Broadcast one-tap status beacons with optional spoken voice announcement",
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
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (code in com.kostadinosk.pulsemesh.model.QuickStatusCode.entries) {
                        val accent = when (code) {
                            com.kostadinosk.pulsemesh.model.QuickStatusCode.ALL_OK -> EmeraldMesh
                            com.kostadinosk.pulsemesh.model.QuickStatusCode.NEED_HELP -> RedSosAlert
                            com.kostadinosk.pulsemesh.model.QuickStatusCode.LOW_BATTERY,
                            com.kostadinosk.pulsemesh.model.QuickStatusCode.NEED_WATER -> AmberRootBoost
                            else -> CyanGateway
                        }
                        OutlinedButton(
                            onClick = { onSendQuickStatus(code) },
                            border = androidx.compose.foundation.BorderStroke(1.dp, accent),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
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
                .border(1.dp, RedSosAlert.copy(alpha = 0.7f), cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (isGreek) "Κάρτα ICE & Διακόπτης Dead-Man" else "Emergency Medical / ICE Card & Dead-Man Switch",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = RedSosAlert)
                )
                Text(
                    text = if (isGreek) "Τα ιατρικά στοιχεία επισυνάπτονται αυτόματα στις εκπομπές SOS. Ο διακόπτης Dead-Man εκπέμπει SOS αν δεν γίνει check-in πριν λήξει η αντίστροφη μέτρηση." else "Medical info is attached automatically to SOS distress broadcasts. Dead-Man's Switch auto-triggers SOS if you don't check in before countdown ends.",
                    style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                )
                OutlinedTextField(
                    value = iceBloodInput,
                    onValueChange = { iceBloodInput = it },
                    label = { Text(if (isGreek) "Ομάδα Αίματος (π.χ. O+, A-)" else "Blood Type (e.g. O+, A-)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = iceAllergiesInput,
                    onValueChange = { iceAllergiesInput = it },
                    label = { Text(if (isGreek) "Αλλεργίες / Ιατρικές Σημειώσεις" else "Allergies / Medical Notes") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = iceContactInput,
                    onValueChange = { iceContactInput = it },
                    label = { Text(if (isGreek) "Επαφή ICE (Όνομα / Τηλέφωνο)" else "ICE Contact Name / Phone") },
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
                            iceSavedNotice = if (isGreek) "Η κάρτα ICE αποθηκεύτηκε τοπικά." else "ICE medical card saved offline."
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldMesh, contentColor = Color.Black),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (isGreek) "ΑΠΟΘΗΚΕΥΣΗ ICE" else "SAVE ICE CARD", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    if (state.deadManSwitchMinutes > 0) {
                        Button(
                            onClick = onCheckInDeadManSwitch,
                            colors = ButtonDefaults.buttonColors(containerColor = CyanGateway, contentColor = Color.Black),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (isGreek) "ΕΙΜΑΙ ΚΑΛΑ (${state.deadManRemainingSeconds / 60}λ)" else "I'M OK (${state.deadManRemainingSeconds / 60}m)", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                    }
                }
                if (iceSavedNotice.isNotBlank()) {
                    Text(iceSavedNotice, color = EmeraldMesh, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
                Text(
                    text = if (isGreek) "Αντίστροφη Μέτρηση Dead-Man Switch:" else "Dead-Man's Switch Countdown:",
                    style = MaterialTheme.typography.labelSmall.copy(color = p.textMuted, fontWeight = FontWeight.Bold)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for ((mins, label) in listOf(0 to "OFF", 15 to "15m", 30 to "30m", 60 to "60m", 120 to "2h")) {
                        val active = state.deadManSwitchMinutes == mins
                        OutlinedButton(
                            onClick = { onSetDeadManSwitchMinutes(mins) },
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (active) RedSosAlert else p.border),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(label, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (active) RedSosAlert else p.textSecondary)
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
                .border(1.dp, if (state.geofenceEnabled) AmberRootBoost else p.border, cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isGreek) "Ειδοποίηση Περιμέτρου (Geofence)" else "Geofence Perimeter Alert",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = AmberRootBoost)
                        )
                        Text(
                            text = if (isGreek) "Σχεδιάζει περίμετρο στον χάρτη γύρω από τη θέση σας και ειδοποιεί αν κάποιος κόμβος απομακρυνθεί." else "Draws a perimeter on the map around your location and alerts when any mesh peer drifts outside.",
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
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (radius in listOf(100, 250, 500, 1000, 2000)) {
                        val active = state.geofenceRadiusMeters == radius
                        OutlinedButton(
                            onClick = { onConfigureGeofence(true, radius) },
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (active) AmberRootBoost else p.border),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = if (radius >= 1000) "${radius / 1000}km" else "${radius}m",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (active) AmberRootBoost else p.textSecondary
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
                                accentColor = EmeraldMesh,
                                contentDescription = "Mesh Radar",
                                badgeSize = 28.dp,
                                iconSize = 15.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Radar,
                                contentDescription = "Mesh Radar",
                                tint = EmeraldMesh,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (state.isSimpleMode) "Automated Check-In Timer" else "Mesh Link Analyzer & Auto Check-In",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = p.textPrimary
                            )
                        )
                    }
                    Surface(
                        color = EmeraldMeshDim,
                        shape = RoundedCornerShape(4.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, EmeraldMesh)
                    ) {
                        Text(
                            text = if (state.autoCheckInIntervalMin > 0) "BEACON: ${state.autoCheckInIntervalMin}M" else if (state.isSimpleMode) "STANDBY" else "DIAGNOSTIC",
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

                if (!state.isSimpleMode) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Probes multi-hop link margin (dB), active radio layers, and flushes queued Store-and-Forward DTN packets, or broadcasts automated periodic status check-ins.",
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
                            text = state.lastPingSweepReport,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = if (state.isPingSweepRunning) AmberRootBoost else EmeraldMesh,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            modifier = Modifier.padding(10.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Button(
                        onClick = onRunMeshLinkSweep,
                        enabled = !state.isPingSweepRunning,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldMesh,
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
                            text = if (state.isPingSweepRunning) "PROBING ALL RADIO LAYERS..." else "RUN MESH LINK-QUALITY SWEEP & FLUSH DTN",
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
                    text = "Automated Tactical Check-In Beacon (Dead-Man Timer)",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = p.textPrimary
                    )
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Automatically broadcasts your battery level and privacy-filtered GPS status to the team mesh at a fixed interval.",
                    style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                )
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(p.surfaceVariant)
                        .border(1.dp, p.border, RoundedCornerShape(8.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val intervals = listOf(0 to "OFF", 1 to "1 MIN", 5 to "5 MIN", 15 to "15 MIN")
                    intervals.forEach { (mins, label) ->
                        val isSelected = state.autoCheckInIntervalMin == mins
                        val pillColor = if (mins == 0) CyanGateway else EmeraldMesh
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
