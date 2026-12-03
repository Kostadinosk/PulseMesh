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
internal fun ColumnScope.SettingsMaps(
    state: MeshUiState,
    onRequestGpsPermission: () -> Unit,
    modifier: Modifier,
    manualGpsDialogState: MutableState<Boolean>,
    selectedLaneState: MutableState<String>,
) {
    val p = LocalPulsePalette.current
    val cardShape = tacticalCardShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val isGreek = state.appLanguage == "el"
    var manualGpsDialog by manualGpsDialogState
    var selectedLane by selectedLaneState
        // -------------------------------------------------------------
        // LANE: MAPS & WEATHER (BAROMETRIC STORM ALERT + GPS)
        // -------------------------------------------------------------
        if (selectedLane == "SAFETY" || selectedLane == "MAPS") {
        // Offline Weather & Barometric Storm Alert (ONLY for phones that support a barometer sensor)
        if (state.hasBarometerSensor) {
            ElevatedCard(
                shape = cardShape,
                colors = CardDefaults.elevatedCardColors(containerColor = p.card),
                elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, if (state.isStormAlertActive) RedSosAlert else CyanGateway, cardShape)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (isGreek) "Βαρομετρικός Καιρός & Προειδοποίηση Καταιγίδας" else "Barometric Weather & Storm Alert",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = if (state.isStormAlertActive) RedSosAlert else CyanGateway
                        )
                    )
                    Text(
                        text = buildString {
                            append(if (isGreek) "Πίεση: " else "Pressure: ")
                            append(state.barometricPressureHpa?.let { "%.1f hPa".format(it) } ?: if (isGreek) "Βαθμονόμηση..." else "Calibrating...")
                            append(if (isGreek) " • Τάση: " else " • Trend: ")
                            append(com.kostadinosk.pulsemesh.util.AppStrings.weatherTrendLabel(state.appLanguage, state.weatherTrendLabel))
                            state.pressureTrendHpaPer3h?.let { append(" (%+.1f hPa/3h)".format(it)) }
                        },
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = if (state.isStormAlertActive) RedSosAlert else EmeraldMesh,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Text(
                        text = if (state.isStormAlertActive) {
                            if (isGreek) {
                                "ΣΥΝΑΓΕΡΜΟΣ ΚΑΤΑΙΓΙΔΑΣ: Ταχεία πτώση πίεσης (<= -3.0 hPa / 3h). Η προειδοποίηση μεταδόθηκε στο mesh."
                            } else {
                                "STORM ALERT: Rapid pressure drop detected (<= -3.0 hPa / 3h). Weather warning broadcast to nearby mesh peers."
                            }
                        } else {
                            if (isGreek) {
                                "Το βαρόμετρο υλικού είναι ενεργό. Παρακολουθεί αυτόματα τις μεταβολές πίεσης εκτός δικτύου."
                            } else {
                                "Hardware barometer active. Automatically monitors 3-hour pressure trends offline and alerts your team before incoming storms."
                            }
                        },
                        style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                    )
                }
            }
        } else {
            Surface(
                color = p.surfaceVariant,
                shape = cardShape,
                border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (isGreek) "Βαρομετρικός Καιρός εκτός δικτύου: Μη διαθέσιμος σε αυτή τη συσκευή (δεν ανιχνεύθηκε αισθητήρας βαρομέτρου)." else "Offline Barometric Weather: Not available on this phone (no hardware barometer sensor detected).",
                    style = MaterialTheme.typography.bodySmall.copy(color = p.textMuted, fontSize = 11.sp),
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        // SECTION 5: REAL GPS SENSOR & COORDINATE MANAGEMENT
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
                            imageVector = Icons.Default.GpsFixed,
                            accentColor = if (state.isGpsLocked) EmeraldMesh else AmberRootBoost,
                            contentDescription = "GPS",
                            badgeSize = 28.dp,
                            iconSize = 15.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.GpsFixed,
                            contentDescription = "GPS",
                            tint = if (state.isGpsLocked) EmeraldMesh else AmberRootBoost,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "GPS & Location Telemetry",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = p.textPrimary
                        )
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = state.gpsStatusMessage,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = if (state.isGpsLocked) EmeraldMesh else AmberRootBoost
                )

                if (state.userLatitude != null && state.userLongitude != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Current Coords: %.5f, %.5f".format(state.userLatitude, state.userLongitude),
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                        color = p.textMuted
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onRequestGpsPermission,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldMesh,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Request GPS", fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = { manualGpsDialog = true },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, CyanGateway)
                    ) {
                        Icon(Icons.Default.EditLocation, contentDescription = null, tint = CyanGateway, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Set Map Pin", color = CyanGateway)
                    }
                }
            }
        }
        } // end selectedLane == "MAPS" (part 1)

}
