// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.settings

import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.util.AppStrings
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens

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
    val look = chatLook()
    val context = LocalContext.current
    val snap by ConnectionDoctor.snapshot.collectAsState()
    var exportedNotice by remember { mutableStateOf("") }

    Column(modifier = modifier.fillMaxWidth().testTag("connection_doctor_card")) {
        SettingsGroup(title = AppStrings.tr(lang, "Connection check", "Έλεγχος σύνδεσης"), modifier = Modifier.testTag("connection_checklist")) {
            ConnectionChecklistRows(snap = snap, lang = lang)
        }

        SettingsGroup(title = AppStrings.tr(lang, "Connection Doctor (Diagnostics)", "Ιατρός σύνδεσης (διαγνωστικά)")) {
            SettingsBlock {
        Text(
            text = AppStrings.tr(lang, "BLE: ${if (snap.bleEnabled) "ON" else "OFF"} | Perms: ${if (snap.blePermissionsOk) "OK" else "MISSING"} | Adv: ${if (snap.bleAdvertising) "ACTIVE" else "STOPPED"} (Err: ${snap.lastAdvertiseFailureLabel})", "BLE: ${if (snap.bleEnabled) "ΝΑΙ" else "ΟΧΙ"} | Άδειες: ${if (snap.blePermissionsOk) "OK" else "ΛΕΙΠΟΥΝ"} | Διαφήμιση: ${if (snap.bleAdvertising) "ΕΝΕΡΓΗ" else "ΣΤΑΜΑΤΗΜΕΝΗ"} (Σφάλμα: ${snap.lastAdvertiseFailureLabel})"),
            color = look.ink,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp
        )
        Text(
            text = AppStrings.tr(lang, "Scan: ${if (snap.bleScanning) "ACTIVE" else "OFF"} | Fallback Unfiltered: ${snap.unfilteredSoftwareFallbackActive}\nFilters: ${snap.activeScanFilters.ifEmpty { listOf("None") }.joinToString(", ")}", "Σάρωση: ${if (snap.bleScanning) "ΕΝΕΡΓΗ" else "ΟΧΙ"} | Εφεδρική χωρίς φίλτρο: ${snap.unfilteredSoftwareFallbackActive}\nΦίλτρα: ${snap.activeScanFilters.ifEmpty { listOf("Κανένα") }.joinToString(", ")}"),
            color = look.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp
        )
        Text(
            text = AppStrings.tr(lang, "Scans (60s): total=${snap.scanResultsTotal60s}, V2=${snap.scanResultsV2Uuid60s}, legacy=${snap.scanResultsLegacy60s}, unresolved=${snap.scanResultsUnresolved60s}", "Σαρώσεις (60δ): σύνολο=${snap.scanResultsTotal60s}, V2=${snap.scanResultsV2Uuid60s}, legacy=${snap.scanResultsLegacy60s}, άλυτα=${snap.scanResultsUnresolved60s}"),
            color = look.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp
        )
        Text(
            text = AppStrings.tr(lang, "Links: GATT=${snap.connectedGattLinks}, L2CAP=${snap.connectedL2capLinks}, Handshakes=${snap.activeHandshakes}, Blacklist=${snap.blacklistedMacs}", "Συνδέσεις: GATT=${snap.connectedGattLinks}, L2CAP=${snap.connectedL2capLinks}, χειραψίες=${snap.activeHandshakes}, μαύρη λίστα=${snap.blacklistedMacs}"),
            color = look.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp
        )
        Text(
            text = AppStrings.tr(lang, "Wi-Fi Aware: ${if (snap.wifiAwareAvailable) "AVAILABLE" else "UNAVAILABLE"} | Wi-Fi Direct: ${snap.wifiDirectState} (Fail: ${snap.lastWifiDirectFailureReason})\nWi-Fi Join: ${snap.lastWifiJoinReason}", "Wi-Fi Aware: ${if (snap.wifiAwareAvailable) "ΔΙΑΘΕΣΙΜΟ" else "ΜΗ ΔΙΑΘΕΣΙΜΟ"} | Wi-Fi Direct: ${snap.wifiDirectState} (Αποτυχία: ${snap.lastWifiDirectFailureReason})\nΣύνδεση Wi-Fi: ${snap.lastWifiJoinReason}"),
            color = look.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp
        )
        Text(
            text = AppStrings.tr(lang, "Hybrid: ${if (snap.internetModeEnabled) "ON" else "OFF"} | Relay: ${if (snap.relayConfigured) snap.activeRelayHost else "Not configured"}", "Υβριδικό: ${if (snap.internetModeEnabled) "ΝΑΙ" else "ΟΧΙ"} | Αναμεταδότης: ${if (snap.relayConfigured) snap.activeRelayHost else "Μη ρυθμισμένος"}"),
            color = if (snap.internetModeEnabled && !snap.relayConfigured) LocalPulseTokens.current.statusWarning else look.ink,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp
        )

        if (snap.events.isNotEmpty()) {
            Text(
                text = AppStrings.tr(lang, "Recent Reason Codes:", "Πρόσφατοι κωδικοί αιτίας:"),
                color = look.ink,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp
            )
            snap.events.takeLast(8).reversed().forEach { evt ->
                Text(
                    text = "[${evt.transport}] ${evt.code} ${evt.detail}".trim(),
                    color = look.muted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
            }
        }
            }
            SettingsAction(AppStrings.tr(lang, "Copy safe log", "Αντιγραφή καταγραφής"), onClick = {
                    val report = ConnectionDoctor.exportSafeTextLog()
                    runCatching {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText(AppStrings.tr(lang, "PulseMesh Connection Doctor", "Ιατρός σύνδεσης PulseMesh"), report))
                    }
                    exportedNotice = AppStrings.tr(lang, "Copied privacy-safe log to clipboard.", "Το αρχείο καταγραφής (χωρίς προσωπικά δεδομένα) αντιγράφηκε.")
                }, modifier = Modifier.testTag("connection_doctor_copy_btn"))
            SettingsAction(AppStrings.tr(lang, "Export log", "Εξαγωγή καταγραφής"), onClick = {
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
                }, modifier = Modifier.testTag("connection_doctor_export_btn"))
            if (exportedNotice.isNotBlank()) {
                SettingsBlock { Text(text = exportedNotice, color = look.accent, fontSize = 13.sp) }
            }
        }
    }
}


@Composable
private fun ConnectionChecklistRows(lang: String, snap: com.kostadinosk.pulsemesh.service.ConnectionDoctorSnapshot) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    val steps = remember(snap, lang) { com.kostadinosk.pulsemesh.service.ConnectionChecklist.build(snap, lang) }
    steps.forEach { step ->
        val (mark, color) = when (step.status) {
            com.kostadinosk.pulsemesh.service.ConnectionChecklist.Status.OK -> "OK" to p.emerald
            com.kostadinosk.pulsemesh.service.ConnectionChecklist.Status.WARN -> AppStrings.tr(lang, "Check", "Έλεγχος") to p.amber
            com.kostadinosk.pulsemesh.service.ConnectionChecklist.Status.FAIL -> AppStrings.tr(lang, "Fix", "Διόρθωση") to p.red
        }
        SettingsRow(title = step.label, subtitle = step.hint.takeIf { it.isNotBlank() }, value = mark, valueColor = color)
    }
}
