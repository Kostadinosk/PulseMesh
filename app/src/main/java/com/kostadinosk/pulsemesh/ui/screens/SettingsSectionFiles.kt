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
internal fun ColumnScope.SettingsFiles(
    state: MeshUiState,
    onExportGpx: () -> String,
    onShareLocalFile: (String, String, ByteArray) -> Boolean,
    onDeleteSharedFile: (String) -> Unit,
    onExportTripArchive: () -> String,
    modifier: Modifier,
    selectedLaneState: MutableState<String>,
    shareFileNameInputState: MutableState<String>,
    shareFileTextInputState: MutableState<String>,
    shareFileNoticeState: MutableState<String>,
    tripExportNoticeState: MutableState<String>,
) {
    val p = LocalPulsePalette.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val cardShape = tacticalCardShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val isGreek = state.appLanguage == "el"
    var selectedLane by selectedLaneState
    var shareFileNameInput by shareFileNameInputState
    var shareFileTextInput by shareFileTextInputState
    var shareFileNotice by shareFileNoticeState
    var tripExportNotice by tripExportNoticeState
        // -------------------------------------------------------------
        // LANE: FILES & EXPORT (1.1 OFFLINE FILE TRANSFER + 3.2 TRIP ARCHIVE)
        // -------------------------------------------------------------
        if (selectedLane == "RADIOS" || selectedLane == "FILES") {
        ElevatedCard(
            shape = cardShape,
            colors = CardDefaults.elevatedCardColors(containerColor = p.card),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, EmeraldMesh.copy(alpha = 0.7f), cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (isGreek) "Μεταφορά Αρχείων & Εγγράφων εκτός Δικτύου" else "Offline File & Document Transfer",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = EmeraldMesh)
                )
                Text(
                    text = if (isGreek) "Μοιραστείτε σημειώσεις, διαδρομές GPX ή λίστες μέσω της πύλης Hotspot HTTP/HTTPS με έλεγχο SHA-256 (έως 5 MB)." else "Share notes, GPX routes, or field checklists over the Hotspot HTTP/HTTPS portal with SHA-256 checksum verification (up to 5 MB per file).",
                    style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                )
                OutlinedTextField(
                    value = shareFileNameInput,
                    onValueChange = { shareFileNameInput = it },
                    label = { Text(if (isGreek) "Όνομα Αρχείου (π.χ. rally-plan.txt)" else "File Name (e.g. rally-plan.txt)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = shareFileTextInput,
                    onValueChange = { shareFileTextInput = it },
                    label = { Text(if (isGreek) "Περιεχόμενο / Λίστα Ελέγχου" else "Document Content / Checklist") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val ok = onShareLocalFile(
                                shareFileNameInput.ifBlank { "note.txt" },
                                "text/plain",
                                shareFileTextInput.toByteArray(Charsets.UTF_8)
                            )
                            shareFileNotice = if (ok) (if (isGreek) "Κοινοποιήθηκε στην Πύλη Hotspot με SHA-256!" else "Shared over Hotspot Portal with SHA-256!") else (if (isGreek) "Αποτυχία κοινοποίησης αρχείου." else "Failed to share file.")
                            if (ok) shareFileTextInput = ""
                        },
                        enabled = shareFileTextInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldMesh, contentColor = Color.Black),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (isGreek) "ΚΟΙΝΟΠΟΙΗΣΗ ΣΤΗΝ ΠΥΛΗ" else "SHARE TO PORTAL", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            val gpx = onExportGpx()
                            val ok = onShareLocalFile("pulsemesh-trail.gpx", "application/gpx+xml", gpx.toByteArray(Charsets.UTF_8))
                            shareFileNotice = if (ok) (if (isGreek) "Η διαδρομή GPX δημοσιεύθηκε!" else "GPX trail published to Hotspot Portal!") else (if (isGreek) "Αποτυχία δημοσίευσης GPX." else "Could not publish GPX.")
                        },
                        border = androidx.compose.foundation.BorderStroke(1.dp, CyanGateway),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (isGreek) "ΔΗΜΟΣΙΕΥΣΗ GPX" else "SHARE GPX TRAIL", color = CyanGateway, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                }
                if (shareFileNotice.isNotBlank()) {
                    Text(shareFileNotice, color = EmeraldMesh, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
                if (state.sharedFiles.isNotEmpty()) {
                    HorizontalDivider(color = p.border)
                    Text(
                        text = "SHARED FILES ON HOTSPOT PORTAL (${state.sharedFiles.size}):",
                        style = MaterialTheme.typography.labelSmall.copy(color = CyanGateway, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    )
                    for (file in state.sharedFiles) {
                        Surface(
                            color = p.surfaceVariant,
                            shape = RoundedCornerShape(8.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(file.name, color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    Text(
                                        "${file.sizeBytes} B • SHA-256: ${file.sha256.take(12)}...",
                                        color = p.textMuted,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                TextButton(onClick = { onDeleteSharedFile(file.id) }) {
                                    Text("REMOVE", color = RedSosAlert, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Trip Log & Chat Archive Export
        ElevatedCard(
            shape = cardShape,
            colors = CardDefaults.elevatedCardColors(containerColor = p.card),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, CyanGateway.copy(alpha = 0.7f), cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (isGreek) "Εξαγωγή Ημερολογίου Ταξιδιού & Αρχείου Συνομιλιών" else "Trip Log & Chat Archive Export",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = CyanGateway)
                )
                Text(
                    text = if (isGreek) "Πακετάρετε συνομιλίες, καρφιτσωμένα μηνύματα, σημεία διαδρομής και συντεταγμένες σε φορητό αρχείο JSON." else "Bundle your chats, pinned messages, waypoints, and breadcrumb coordinates into a portable JSON archive.",
                    style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                )
                Button(
                    onClick = {
                        val json = onExportTripArchive()
                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("PulseMesh Trip Archive JSON", json))
                        onShareLocalFile("pulsemesh-trip-archive.json", "application/json", json.toByteArray(Charsets.UTF_8))
                        tripExportNotice = if (isGreek) "Το αρχείο ταξιδιού (${json.length} χαρακτήρες) αντιγράφηκε & δημοσιεύθηκε!" else "Trip archive (${json.length} chars) copied & published to Hotspot Files!"
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CyanGateway, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isGreek) "ΕΞΑΓΩΓΗ ΑΡΧΕΙΟΥ ΤΑΞΙΔΙΟΥ (ΠΡΟΧΕΙΡΟ + ΠΥΛΗ)" else "EXPORT TRIP ARCHIVE (CLIPBOARD + PORTAL)", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
                if (tripExportNotice.isNotBlank()) {
                    Text(tripExportNotice, color = EmeraldMesh, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
        } // end selectedLane == "FILES"

}
