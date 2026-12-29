// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.settings

import com.kostadinosk.pulsemesh.ui.theme.DepthButton as Button
import com.kostadinosk.pulsemesh.util.AppStrings
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.pulseSurfaceCard

/**
 * Advanced "Connection Doctor" diagnostic panel (v2.2.2):
 * Displays per-transport state, active BLE ScanFilters, 60 s scan counters,
 * GATT/L2CAP links, Wi-Fi Aware/Direct failure reasons, relay state, reason-code log,
 * and privacy-safe log export (zero keys, zero message content, truncated IDs).
 */
@Composable
fun ConnectionDoctorCard(
    lang: String = "en",
    modifier: Modifier = Modifier
) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    val context = LocalContext.current
    val snap by ConnectionDoctor.snapshot.collectAsState()
    var exportedNotice by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .pulseSurfaceCard(accentBorder = tokens.accentPrimary.copy(alpha = 0.45f))
            .padding(16.dp)
            .testTag("connection_doctor_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ConnectionChecklistRows(snap = snap, lang = lang)

        Text(
            text = AppStrings.tr(lang, "Connection Doctor (Diagnostics)", "Ιατρός σύνδεσης (διαγνωστικά)"),
            color = p.textPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp
        )
        Text(
            text = AppStrings.tr(lang, "BLE: ${if (snap.bleEnabled) "ON" else "OFF"} | Perms: ${if (snap.blePermissionsOk) "OK" else "MISSING"} | Adv: ${if (snap.bleAdvertising) "ACTIVE" else "STOPPED"} (Err: ${snap.lastAdvertiseFailureLabel})", "BLE: ${if (snap.bleEnabled) "ΝΑΙ" else "ΟΧΙ"} | Άδειες: ${if (snap.blePermissionsOk) "OK" else "ΛΕΙΠΟΥΝ"} | Διαφήμιση: ${if (snap.bleAdvertising) "ΕΝΕΡΓΗ" else "ΣΤΑΜΑΤΗΜΕΝΗ"} (Σφάλμα: ${snap.lastAdvertiseFailureLabel})"),
            color = p.textPrimary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp
        )
        Text(
            text = AppStrings.tr(lang, "Scan: ${if (snap.bleScanning) "ACTIVE" else "OFF"} | Fallback Unfiltered: ${snap.unfilteredSoftwareFallbackActive}\nFilters: ${snap.activeScanFilters.ifEmpty { listOf("None") }.joinToString(", ")}", "Σάρωση: ${if (snap.bleScanning) "ΕΝΕΡΓΗ" else "ΟΧΙ"} | Εφεδρική χωρίς φίλτρο: ${snap.unfilteredSoftwareFallbackActive}\nΦίλτρα: ${snap.activeScanFilters.ifEmpty { listOf("Κανένα") }.joinToString(", ")}"),
            color = p.textSecondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp
        )
        Text(
            text = AppStrings.tr(lang, "Scans (60s): total=${snap.scanResultsTotal60s}, V2=${snap.scanResultsV2Uuid60s}, legacy=${snap.scanResultsLegacy60s}, unresolved=${snap.scanResultsUnresolved60s}", "Σαρώσεις (60δ): σύνολο=${snap.scanResultsTotal60s}, V2=${snap.scanResultsV2Uuid60s}, legacy=${snap.scanResultsLegacy60s}, άλυτα=${snap.scanResultsUnresolved60s}"),
            color = p.textSecondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp
        )
        Text(
            text = AppStrings.tr(lang, "Links: GATT=${snap.connectedGattLinks}, L2CAP=${snap.connectedL2capLinks}, Handshakes=${snap.activeHandshakes}, Blacklist=${snap.blacklistedMacs}", "Συνδέσεις: GATT=${snap.connectedGattLinks}, L2CAP=${snap.connectedL2capLinks}, χειραψίες=${snap.activeHandshakes}, μαύρη λίστα=${snap.blacklistedMacs}"),
            color = p.textSecondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp
        )
        Text(
            text = AppStrings.tr(lang, "Wi-Fi Aware: ${if (snap.wifiAwareAvailable) "AVAILABLE" else "UNAVAILABLE"} | Wi-Fi Direct: ${snap.wifiDirectState} (Fail: ${snap.lastWifiDirectFailureReason})\nWi-Fi Join: ${snap.lastWifiJoinReason}", "Wi-Fi Aware: ${if (snap.wifiAwareAvailable) "ΔΙΑΘΕΣΙΜΟ" else "ΜΗ ΔΙΑΘΕΣΙΜΟ"} | Wi-Fi Direct: ${snap.wifiDirectState} (Αποτυχία: ${snap.lastWifiDirectFailureReason})\nΣύνδεση Wi-Fi: ${snap.lastWifiJoinReason}"),
            color = p.textSecondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp
        )
        Text(
            text = AppStrings.tr(lang, "Hybrid: ${if (snap.internetModeEnabled) "ON" else "OFF"} | Relay: ${if (snap.relayConfigured) snap.activeRelayHost else "Not configured"}", "Υβριδικό: ${if (snap.internetModeEnabled) "ΝΑΙ" else "ΟΧΙ"} | Αναμεταδότης: ${if (snap.relayConfigured) snap.activeRelayHost else "Μη ρυθμισμένος"}"),
            color = if (snap.internetModeEnabled && !snap.relayConfigured) tokens.statusWarning else p.textPrimary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp
        )

        if (snap.events.isNotEmpty()) {
            Text(
                text = AppStrings.tr(lang, "Recent Reason Codes:", "Πρόσφατοι κωδικοί αιτίας:"),
                color = p.textPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp
            )
            snap.events.takeLast(8).reversed().forEach { evt ->
                Text(
                    text = "[${evt.transport}] ${evt.code} ${evt.detail}".trim(),
                    color = p.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    val report = ConnectionDoctor.exportSafeTextLog()
                    runCatching {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText(AppStrings.tr(lang, "PulseMesh Connection Doctor", "Ιατρός σύνδεσης PulseMesh"), report))
                    }
                    exportedNotice = AppStrings.tr(lang, "Copied privacy-safe log to clipboard.", "Το αρχείο καταγραφής (χωρίς προσωπικά δεδομένα) αντιγράφηκε.")
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("connection_doctor_copy_btn")
            ) {
                Text(AppStrings.tr(lang, "Copy Safe Log", "Αντιγραφή καταγραφής"), fontSize = 12.sp)
            }
            Button(
                onClick = {
                    val report = ConnectionDoctor.exportSafeTextLog()
                    runCatching {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, AppStrings.tr(lang, "PulseMesh Connection Doctor Log", "Καταγραφή ιατρού σύνδεσης PulseMesh"))
                            putExtra(Intent.EXTRA_TEXT, report)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(Intent.createChooser(share, AppStrings.tr(lang, "Export Connection Doctor Log", "Εξαγωγή καταγραφής ιατρού σύνδεσης")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    exportedNotice = AppStrings.tr(lang, "Opened share sheet with safe log.", "Άνοιξε η κοινοποίηση με την ασφαλή καταγραφή.")
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("connection_doctor_export_btn")
            ) {
                Text(AppStrings.tr(lang, "Export Log", "Εξαγωγή"), fontSize = 12.sp)
            }
        }
        if (exportedNotice.isNotBlank()) {
            Text(text = exportedNotice, color = tokens.statusOnline, fontSize = 11.sp)
        }
    }
}


@Composable
private fun ConnectionChecklistRows(lang: String, snap: com.kostadinosk.pulsemesh.service.ConnectionDoctorSnapshot) {
    val p = LocalPulseTokens.current.palette
    val steps = remember(snap, lang) { com.kostadinosk.pulsemesh.service.ConnectionChecklist.build(snap, lang) }
    Column(
        modifier = Modifier.fillMaxWidth().testTag("connection_checklist"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(AppStrings.tr(lang, "Connection check", "Έλεγχος σύνδεσης"), color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        steps.forEach { step ->
            val (mark, color) = when (step.status) {
                com.kostadinosk.pulsemesh.service.ConnectionChecklist.Status.OK -> AppStrings.tr(lang, "OK", "OK") to p.emerald
                com.kostadinosk.pulsemesh.service.ConnectionChecklist.Status.WARN -> AppStrings.tr(lang, "CHECK", "ΕΛΕΓΧΟΣ") to p.amber
                com.kostadinosk.pulsemesh.service.ConnectionChecklist.Status.FAIL -> AppStrings.tr(lang, "FIX", "ΔΙΟΡΘΩΣΗ") to p.red
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(mark, color = color, fontWeight = FontWeight.Bold, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    Text(step.label, color = p.textPrimary, fontSize = 14.sp)
                }
                if (step.hint.isNotBlank()) {
                    Text(step.hint, color = p.textSecondary, fontSize = 12.sp)
                }
            }
        }
    }
}
