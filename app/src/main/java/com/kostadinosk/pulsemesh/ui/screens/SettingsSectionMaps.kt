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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.components.AeroGlossBadgeIcon
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.util.AppStrings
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
    val lang = state.appLanguage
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
                    .border(1.dp, if (state.isStormAlertActive) p.red else p.cyan, cardShape)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = AppStrings.tr(lang, "Barometric Weather & Storm Alert", "Βαρομετρικός Καιρός & Προειδοποίηση Καταιγίδας"),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = if (state.isStormAlertActive) p.red else p.cyan
                        )
                    )
                    Text(
                        text = buildString {
                            append(AppStrings.tr(lang, "Pressure: ", "Πίεση: "))
                            append(state.barometricPressureHpa?.let { "%.1f hPa".format(it) } ?: AppStrings.tr(lang, "Calibrating...", "Βαθμονόμηση..."))
                            append(AppStrings.tr(lang, " • Trend: ", " • Τάση: "))
                            append(com.kostadinosk.pulsemesh.util.AppStrings.weatherTrendLabel(state.appLanguage, state.weatherTrendLabel))
                            state.pressureTrendHpaPer3h?.let { append(" (%+.1f hPa/3h)".format(it)) }
                        },
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = if (state.isStormAlertActive) p.red else p.emerald,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Text(
                        text = if (state.isStormAlertActive) {
                            AppStrings.tr(lang, "STORM ALERT: Rapid pressure drop detected (<= -3.0 hPa / 3h). Weather warning broadcast to nearby mesh peers.", "ΣΥΝΑΓΕΡΜΟΣ ΚΑΤΑΙΓΙΔΑΣ: Ταχεία πτώση πίεσης (<= -3.0 hPa / 3h). Η προειδοποίηση μεταδόθηκε στο mesh.")
                        } else {
                            AppStrings.tr(lang, "Hardware barometer active. Automatically monitors 3-hour pressure trends offline and alerts your team before incoming storms.", "Το βαρόμετρο υλικού είναι ενεργό. Παρακολουθεί αυτόματα τις μεταβολές πίεσης 3 ωρών εκτός δικτύου και ειδοποιεί την ομάδα σας πριν από καταιγίδες.")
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
                    text = AppStrings.tr(lang, "Offline Barometric Weather: Not available on this phone (no hardware barometer sensor detected).", "Βαρομετρικός Καιρός εκτός δικτύου: Μη διαθέσιμος σε αυτή τη συσκευή (δεν ανιχνεύθηκε αισθητήρας βαρομέτρου)."),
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
                            accentColor = if (state.isGpsLocked) p.emerald else p.amber,
                            contentDescription = "GPS",
                            badgeSize = 28.dp,
                            iconSize = 15.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.GpsFixed,
                            contentDescription = "GPS",
                            tint = if (state.isGpsLocked) p.emerald else p.amber,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = AppStrings.tr(lang, "GPS & Location Telemetry", "GPS και τηλεμετρία θέσης"),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = p.textPrimary
                        )
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = com.kostadinosk.pulsemesh.util.AppStrings.status(state.appLanguage, state.gpsStatusMessage),
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = if (state.isGpsLocked) p.emerald else p.amber
                )

                if (state.userLatitude != null && state.userLongitude != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = AppStrings.tr(lang, "Current Coords: %.5f, %.5f", "Τρέχουσες συντεταγμένες: %.5f, %.5f").format(state.userLatitude, state.userLongitude),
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
                            containerColor = p.emerald,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(AppStrings.tr(lang, "Request GPS", "Αίτημα GPS"), fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = { manualGpsDialog = true },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, p.cyan)
                    ) {
                        Icon(Icons.Default.EditLocation, contentDescription = null, tint = p.cyan, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(AppStrings.tr(lang, "Set Map Pin", "Ορισμός σημείου στον χάρτη"), color = p.cyan)
                    }
                }
            }
        }
        } // end selectedLane == "MAPS" (part 1)

}
