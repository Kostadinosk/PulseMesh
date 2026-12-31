// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.components.LocalBarInset
import com.kostadinosk.pulsemesh.ui.components.LiveBleDiagnosticPanel
import com.kostadinosk.pulsemesh.ui.components.ProMeshRssiChartCard
import com.kostadinosk.pulsemesh.ui.onboarding.HardwareSummaryCard
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.pulseSurfaceCard
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.HardwareCapabilityDetector
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

/**
 * PulseMesh v2.0 Radio Lab & Diagnostics (retires RootBoosterScreen and removes duplicated radio toggles):
 * - Runtime Hardware Capability Matrix & OEM Battery Bypass
 * - Real-Time Mesh RSSI Telemetry Chart
 * - Live BLE TX/RX Sniffer & Link-Cost Router Stats
 * - Root Wi-Fi Power-Save Card (only shown expanded when root is verified)
 */
@Composable
fun RadioLabDiagnosticsScreen(
    state: MeshUiState,
    onStartBleTx: () -> Unit = {},
    onStopBleTx: () -> Unit = {},
    onToggleRxSniffer: () -> Unit = {},
    onClearBleDevices: () -> Unit = {},
    onRequestPermissions: () -> Unit = {},
    onForceGattReDiscovery: () -> Unit = {},
    onRunPingSweep: () -> Unit,
    onVerifyRoot: () -> Unit,
    onRefreshHardware: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val lang = state.appLanguage

    // Re-check battery exemption & hardware status when returning from Android Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                onRefreshHardware()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = LocalBarInset.current)
            .padding(16.dp)
            .testTag("radio_lab_diagnostics_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Connection Doctor (v2.2.2): per-transport state, active ScanFilters, 60s counters & reason-code log
        ConnectionDoctorCard(lang = lang)

        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Science, contentDescription = null, tint = tokens.accentPrimary)
                Column {
                    Text(
                        text = AppStrings.tr(lang, "Radio Lab & Diagnostics", "Εργαστήριο Ραδιοσυχνοτήτων"),
                        color = p.textPrimary,
                        fontFamily = tokens.labelFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                    Text(
                        text = AppStrings.tr(lang, "Live BLE sniffer, RSSI chart, Link-Cost router & hardware probes", "Ζωντανό BLE, γράφημα RSSI, δρομολόγηση & υλικό"),
                        color = p.textSecondary,
                        fontSize = 11.sp
                    )
                }
            }
            OutlinedButton(onClick = onRefreshHardware, shape = tokens.pillShape) {
                Text(AppStrings.tr(lang, "Rescan", "Έλεγχος"), fontSize = 11.sp)
            }
        }

        // Runtime Hardware Capability Report + Regional Codename Detection
        state.hardwareReport?.let { hw ->
            HardwareSummaryCard(
                lang = lang,
                hw = hw,
                onOpenBatterySettings = {
                    val launched = HardwareCapabilityDetector.launchOemBatterySettings(context, hw.batteryBypassGuide)
                    if (!launched) {
                        android.widget.Toast.makeText(
                            context,
                            AppStrings.tr(lang, "Open Android Settings -> Apps -> PulseMesh -> Battery -> Unrestricted", "Ανοίξτε Ρυθμίσεις -> Εφαρμογές -> PulseMesh -> Μπαταρία -> Χωρίς περιορισμούς"),
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                    onRefreshHardware()
                }
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pulseSurfaceCard()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Memory, contentDescription = null, tint = tokens.accentSecondary, modifier = Modifier.size(16.dp))
                    Text(
                        text = AppStrings.tr(lang, "Runtime Capability Matrix", "Πίνακας Δυνατοτήτων Συσκευής"),
                        color = p.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
                CapabilityRow(lang, AppStrings.tr(lang, "BLE 5 Coded PHY (Long Range)", "BLE 5 Coded PHY (μεγάλη εμβέλεια)"), hw.ble5CodedPhySupported)
                CapabilityRow(lang, AppStrings.tr(lang, "BLE 2M PHY & Extended Adv", "BLE 2M PHY και εκτεταμένη διαφήμιση"), hw.ble2MPhySupported || hw.bleExtendedAdvSupported)
                CapabilityRow(lang, "Wi-Fi Aware (NAN)", hw.wifiAwareSupported)
                CapabilityRow(lang, "Wi-Fi Direct (P2P)", hw.wifiDirectSupported)
                CapabilityRow(lang, AppStrings.tr(lang, "NFC Host Card Emulation (HCE)", "Προσομοίωση κάρτας NFC (HCE)"), hw.nfcHceSupported)
                CapabilityRow(lang, AppStrings.tr(lang, "USB-OTG Host (LoRa Serial)", "USB-OTG Host (σειριακό LoRa)"), hw.usbHostOtgSupported)
                CapabilityRow(lang, AppStrings.tr(lang, "Barometric Pressure Sensor", "Αισθητήρας βαρομετρικής πίεσης"), hw.barometerSupported)
            }
        }

        // Real-Time Mesh RSSI Telemetry Chart
        ProMeshRssiChartCard(
            state = state,
            modifier = Modifier.fillMaxWidth()
        )

        // Link-Cost & Ping Sweep Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = AppStrings.tr(lang, "Smart Link-Cost Router & RTT Sweep", "Έξυπνη Δρομολόγηση & Έλεγχος RTT"),
                color = p.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
            Text(
                text = com.kostadinosk.pulsemesh.util.AppStrings.status(state.appLanguage, state.lastPingSweepReport),
                color = p.textSecondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )
            OutlinedButton(
                onClick = onRunPingSweep,
                enabled = !state.isPingSweepRunning,
                shape = tokens.buttonShape,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    if (state.isPingSweepRunning) AppStrings.tr(lang, "Probing Mesh Links...", "Γίνεται σάρωση...")
                    else AppStrings.tr(lang, "Run Mesh Link Sweep", "Εκτέλεση Ελέγχου Συνδέσεων")
                )
            }
        }

        // Live BLE TX/RX Sniffer Panel
        LiveBleDiagnosticPanel(
            lang = lang,
            txState = state.bleTxState,
            isRxSnifferActive = state.isBleRxSnifferActive,
            scannedDevices = state.scannedBleDevices,
            totalRxPackets = state.totalBleRxPackets,
            onStartTx = onStartBleTx,
            onStopTx = onStopBleTx,
            onToggleRxSniffer = onToggleRxSniffer,
            onClearDevices = onClearBleDevices,
            onRequestPermissions = onRequestPermissions,
            connectedServerDevices = state.connectedServerDeviceAddresses,
            connectedGattClients = state.connectedGattClientAddresses,
            isTwoWaySymmetric = state.isTwoWayGattSymmetric,
            onForceGattReDiscovery = onForceGattReDiscovery
        )

        // Optional Root Wi-Fi Power-Save Card (compact unless root is verified)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Terminal, contentDescription = null, tint = if (state.isRootGranted) tokens.statusOnline else p.textMuted, modifier = Modifier.size(16.dp))
                    Text(
                        text = if (state.isRootGranted) AppStrings.tr(lang, "Root Wi-Fi Power-Save Active", "Η εξοικονόμηση ενέργειας Wi-Fi απενεργοποιήθηκε με root") else AppStrings.tr(lang, "Optional Root Diagnostics", "Προαιρετικά διαγνωστικά root"),
                        color = p.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
                OutlinedButton(
                    onClick = onVerifyRoot,
                    enabled = !state.isRootVerifying,
                    shape = tokens.pillShape
                ) {
                    Text(if (state.isRootVerifying) AppStrings.tr(lang, "Checking...", "Έλεγχος...") else AppStrings.tr(lang, "Probe su", "Έλεγχος su"), fontSize = 11.sp)
                }
            }
            if (state.isRootGranted) {
                Text(
                    text = AppStrings.tr(lang, "Superuser uid=0 verified. Wi-Fi power_save is disabled for steadier local P2P relays; legal RF TX power remains governed by your chipset.", "Επαληθεύτηκε superuser uid=0. Το Wi-Fi power_save είναι απενεργοποιημένο για πιο σταθερή τοπική P2P αναμετάδοση. Η νόμιμη ισχύς εκπομπής RF ορίζεται πάντα από το chipset σας."),
                    color = tokens.statusOnline,
                    fontSize = 11.sp
                )
                if (state.rootProbeLogs.isNotEmpty()) {
                    Surface(
                        color = p.surfaceVariant,
                        shape = tokens.buttonShape,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            state.rootProbeLogs.takeLast(5).forEach { line ->
                                Text(line, color = p.textSecondary, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = AppStrings.tr(lang, "Standard unrooted mode. All PulseMesh transports (BLE, L2CAP, Wi-Fi Aware, Wi-Fi Direct, Hotspot, LoRa) run without root.", "Κανονική λειτουργία χωρίς root. Όλες οι μεταφορές του PulseMesh (BLE, L2CAP, Wi-Fi Aware, Wi-Fi Direct, Hotspot, LoRa) λειτουργούν χωρίς root."),
                    color = p.textMuted,
                    fontSize = 11.sp
                )
            }
        }
        Spacer(Modifier.size(12.dp))
    }
}

@Composable
private fun CapabilityRow(lang: String, label: String, supported: Boolean) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = p.textSecondary, fontSize = 11.sp)
        Icon(
            imageVector = if (supported) Icons.Default.CheckCircle else Icons.Default.Cancel,
            contentDescription = if (supported) AppStrings.tr(lang, "Supported", "Υποστηρίζεται") else AppStrings.tr(lang, "Unavailable", "Μη διαθέσιμο"),
            tint = if (supported) tokens.statusOnline else p.textMuted,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Preview(name = "Radio Lab & Diagnostics", showBackground = true)
@Composable
fun PreviewRadioLabDiagnostics() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
        Surface(color = LocalPulseTokens.current.palette.background) {
            RadioLabDiagnosticsScreen(
                state = MeshUiState(operatorCallsign = "Alpha-01"),
                onRunPingSweep = {},
                onVerifyRoot = {},
                onRefreshHardware = {}
            )
        }
    }
}
