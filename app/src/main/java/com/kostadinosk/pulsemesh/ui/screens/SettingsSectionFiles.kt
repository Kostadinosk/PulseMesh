// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import com.kostadinosk.pulsemesh.util.AppStrings
import androidx.compose.animation.*
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.kostadinosk.pulsemesh.ui.theme.*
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
    val lang = state.appLanguage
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
                .border(1.dp, p.emerald.copy(alpha = 0.7f), cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = AppStrings.tr(lang, "Offline File & Document Transfer", "Μεταφορά Αρχείων & Εγγράφων εκτός Δικτύου"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = p.emerald)
                )
                Text(
                    text = AppStrings.tr(lang, "Share notes, GPX routes, or field checklists over the Hotspot HTTP/HTTPS portal with SHA-256 checksum verification (up to 5 MB per file).", "Μοιραστείτε σημειώσεις, διαδρομές GPX ή λίστες μέσω της πύλης Hotspot HTTP/HTTPS με έλεγχο SHA-256 (έως 5 MB)."),
                    style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                )
                OutlinedTextField(
                    value = shareFileNameInput,
                    onValueChange = { shareFileNameInput = it },
                    label = { Text(AppStrings.tr(lang, "File Name (e.g. rally-plan.txt)", "Όνομα Αρχείου (π.χ. rally-plan.txt)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = shareFileTextInput,
                    onValueChange = { shareFileTextInput = it },
                    label = { Text(AppStrings.tr(lang, "Document Content / Checklist", "Περιεχόμενο / Λίστα Ελέγχου")) },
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
                            shareFileNotice = if (ok) (AppStrings.tr(lang, "Shared over Hotspot Portal with SHA-256!", "Κοινοποιήθηκε στην Πύλη Hotspot με SHA-256!")) else (AppStrings.tr(lang, "Failed to share file.", "Αποτυχία κοινοποίησης αρχείου."))
                            if (ok) shareFileTextInput = ""
                        },
                        enabled = shareFileTextInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = p.emerald, contentColor = Color.Black),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(AppStrings.tr(lang, "SHARE TO PORTAL", "ΚΟΙΝΟΠΟΙΗΣΗ ΣΤΗΝ ΠΥΛΗ"), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            val gpx = onExportGpx()
                            val ok = onShareLocalFile("pulsemesh-trail.gpx", "application/gpx+xml", gpx.toByteArray(Charsets.UTF_8))
                            shareFileNotice = if (ok) (AppStrings.tr(lang, "GPX trail published to Hotspot Portal!", "Η διαδρομή GPX δημοσιεύθηκε!")) else (AppStrings.tr(lang, "Could not publish GPX.", "Αποτυχία δημοσίευσης GPX."))
                        },
                        border = androidx.compose.foundation.BorderStroke(1.dp, p.cyan),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(AppStrings.tr(lang, "SHARE GPX TRAIL", "ΔΗΜΟΣΙΕΥΣΗ GPX"), color = p.cyan, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                }
                if (shareFileNotice.isNotBlank()) {
                    Text(shareFileNotice, color = p.emerald, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
                if (state.sharedFiles.isNotEmpty()) {
                    HorizontalDivider(color = p.border)
                    Text(
                        text = AppStrings.tr(lang, "SHARED FILES ON HOTSPOT PORTAL (${state.sharedFiles.size}):", "ΚΟΙΝΑ ΑΡΧΕΙΑ ΣΤΗΝ ΠΥΛΗ HOTSPOT (${state.sharedFiles.size}):"),
                        style = MaterialTheme.typography.labelSmall.copy(color = p.cyan, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    )
                    for (file in state.sharedFiles) {
                        Surface(
                            color = p.surfaceVariant,
                            shape = RoundedCornerShape(8.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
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
                                    Text(AppStrings.tr(lang, "REMOVE", "ΑΦΑΙΡΕΣΗ"), color = p.red, fontSize = 10.sp, fontWeight = FontWeight.Bold)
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
                .border(1.dp, p.cyan.copy(alpha = 0.7f), cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = AppStrings.tr(lang, "Trip Log & Chat Archive Export", "Εξαγωγή Ημερολογίου Ταξιδιού & Αρχείου Συνομιλιών"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = p.cyan)
                )
                Text(
                    text = AppStrings.tr(lang, "Bundle your chats, pinned messages, waypoints, and breadcrumb coordinates into a portable JSON archive.", "Πακετάρετε συνομιλίες, καρφιτσωμένα μηνύματα, σημεία διαδρομής και συντεταγμένες σε φορητό αρχείο JSON."),
                    style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                )
                Button(
                    onClick = {
                        val json = onExportTripArchive()
                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText(AppStrings.tr(lang, "PulseMesh Trip Archive JSON", "Αρχείο ταξιδιού PulseMesh (JSON)"), json))
                        onShareLocalFile("pulsemesh-trip-archive.json", "application/json", json.toByteArray(Charsets.UTF_8))
                        tripExportNotice = AppStrings.tr(lang, "Trip archive (${json.length} chars) copied & published to Hotspot Files!", "Το αρχείο ταξιδιού (${json.length} χαρακτήρες) αντιγράφηκε & δημοσιεύθηκε!")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.cyan, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(AppStrings.tr(lang, "EXPORT TRIP ARCHIVE (CLIPBOARD + PORTAL)", "ΕΞΑΓΩΓΗ ΑΡΧΕΙΟΥ ΤΑΞΙΔΙΟΥ (ΠΡΟΧΕΙΡΟ + ΠΥΛΗ)"), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
                if (tripExportNotice.isNotBlank()) {
                    Text(tripExportNotice, color = p.emerald, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
        } // end selectedLane == "FILES"

}
