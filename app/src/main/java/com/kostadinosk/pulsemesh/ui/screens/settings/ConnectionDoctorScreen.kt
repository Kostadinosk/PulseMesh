// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.settings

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
import androidx.compose.material3.Button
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
        ConnectionChecklistRows(snap)

        Text(
            text = "Connection Doctor (Diagnostics)",
            color = p.textPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp
        )
        Text(
            text = "BLE: ${if (snap.bleEnabled) "ON" else "OFF"} | Perms: ${if (snap.blePermissionsOk) "OK" else "MISSING"} | Adv: ${if (snap.bleAdvertising) "ACTIVE" else "STOPPED"} (Err: ${snap.lastAdvertiseFailureLabel})",
            color = p.textPrimary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp
        )
        Text(
            text = "Scan: ${if (snap.bleScanning) "ACTIVE" else "OFF"} | Fallback Unfiltered: ${snap.unfilteredSoftwareFallbackActive}\nFilters: ${snap.activeScanFilters.ifEmpty { listOf("None") }.joinToString(", ")}",
            color = p.textSecondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp
        )
        Text(
            text = "Scans (60s): total=${snap.scanResultsTotal60s}, V2=${snap.scanResultsV2Uuid60s}, legacy=${snap.scanResultsLegacy60s}, unresolved=${snap.scanResultsUnresolved60s}",
            color = p.textSecondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp
        )
        Text(
            text = "Links: GATT=${snap.connectedGattLinks}, L2CAP=${snap.connectedL2capLinks}, Handshakes=${snap.activeHandshakes}, Blacklist=${snap.blacklistedMacs}",
            color = p.textSecondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp
        )
        Text(
            text = "Wi-Fi Aware: ${if (snap.wifiAwareAvailable) "AVAILABLE" else "UNAVAILABLE"} | Wi-Fi Direct: ${snap.wifiDirectState} (Fail: ${snap.lastWifiDirectFailureReason})\nWi-Fi Join: ${snap.lastWifiJoinReason}",
            color = p.textSecondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp
        )
        Text(
            text = "Hybrid: ${if (snap.internetModeEnabled) "ON" else "OFF"} | Relay: ${if (snap.relayConfigured) snap.activeRelayHost else "Not configured"}",
            color = if (snap.internetModeEnabled && !snap.relayConfigured) tokens.statusWarning else p.textPrimary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp
        )

        if (snap.events.isNotEmpty()) {
            Text(
                text = "Recent Reason Codes:",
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
                        cm?.setPrimaryClip(ClipData.newPlainText("PulseMesh Connection Doctor", report))
                    }
                    exportedNotice = "Copied privacy-safe log to clipboard."
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("connection_doctor_copy_btn")
            ) {
                Text("Copy Safe Log", fontSize = 12.sp)
            }
            Button(
                onClick = {
                    val report = ConnectionDoctor.exportSafeTextLog()
                    runCatching {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "PulseMesh Connection Doctor Log")
                            putExtra(Intent.EXTRA_TEXT, report)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(Intent.createChooser(share, "Export Connection Doctor Log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    exportedNotice = "Opened share sheet with safe log."
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("connection_doctor_export_btn")
            ) {
                Text("Export Log", fontSize = 12.sp)
            }
        }
        if (exportedNotice.isNotBlank()) {
            Text(text = exportedNotice, color = tokens.statusOnline, fontSize = 11.sp)
        }
    }
}


@Composable
private fun ConnectionChecklistRows(snap: com.kostadinosk.pulsemesh.service.ConnectionDoctorSnapshot) {
    val p = LocalPulseTokens.current.palette
    val steps = remember(snap) { com.kostadinosk.pulsemesh.service.ConnectionChecklist.build(snap) }
    Column(
        modifier = Modifier.fillMaxWidth().testTag("connection_checklist"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Connection check", color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        steps.forEach { step ->
            val (mark, color) = when (step.status) {
                com.kostadinosk.pulsemesh.service.ConnectionChecklist.Status.OK -> "OK" to p.emerald
                com.kostadinosk.pulsemesh.service.ConnectionChecklist.Status.WARN -> "CHECK" to p.amber
                com.kostadinosk.pulsemesh.service.ConnectionChecklist.Status.FAIL -> "FIX" to p.red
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
