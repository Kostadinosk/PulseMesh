// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.settings

import androidx.compose.foundation.layout.Box
import com.kostadinosk.pulsemesh.ui.components.PanelGap
import com.kostadinosk.pulsemesh.ui.components.PanelMargin
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.components.LiveBleDiagnosticPanel
import com.kostadinosk.pulsemesh.ui.components.ProMeshRssiChartCard
import com.kostadinosk.pulsemesh.ui.onboarding.HardwareSummaryCard
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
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
    val look = chatLook()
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

    SettingsPage("radio_lab_diagnostics_screen", modifier) {
        // Connection Doctor: per-transport state, active ScanFilters, 60s counters and reason-code log
        ConnectionDoctorCard(lang = lang)

        // Runtime hardware capability report and regional codename detection
        state.hardwareReport?.let { hw ->
            Box(Modifier.padding(start = PanelMargin, end = PanelMargin, bottom = PanelGap)) {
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
            }
            SettingsGroup(title = AppStrings.tr(lang, "Runtime Capability Matrix", "Πίνακας Δυνατοτήτων Συσκευής")) {
                CapabilityRow(lang, AppStrings.tr(lang, "BLE 5 Coded PHY (Long Range)", "BLE 5 Coded PHY (μεγάλη εμβέλεια)"), hw.ble5CodedPhySupported)
                CapabilityRow(lang, AppStrings.tr(lang, "BLE 2M PHY & Extended Adv", "BLE 2M PHY και εκτεταμένη διαφήμιση"), hw.ble2MPhySupported || hw.bleExtendedAdvSupported)
                CapabilityRow(lang, "Wi-Fi Aware (NAN)", hw.wifiAwareSupported)
                CapabilityRow(lang, "Wi-Fi Direct (P2P)", hw.wifiDirectSupported)
                CapabilityRow(lang, AppStrings.tr(lang, "NFC Host Card Emulation (HCE)", "Προσομοίωση κάρτας NFC (HCE)"), hw.nfcHceSupported)
                CapabilityRow(lang, AppStrings.tr(lang, "USB-OTG Host (LoRa Serial)", "USB-OTG Host (σειριακό LoRa)"), hw.usbHostOtgSupported)
                CapabilityRow(lang, AppStrings.tr(lang, "Barometric Pressure Sensor", "Αισθητήρας βαρομετρικής πίεσης"), hw.barometerSupported)
            }
        }
        SettingsGroup {
            SettingsAction(AppStrings.tr(lang, "Rescan hardware", "Νέος έλεγχος υλικού"), onRefreshHardware, icon = Icons.Default.Memory)
        }

        // Real-time mesh RSSI chart
        ProMeshRssiChartCard(state = state, modifier = Modifier.fillMaxWidth().padding(start = PanelMargin, end = PanelMargin, bottom = PanelGap))

        SettingsGroup(title = AppStrings.tr(lang, "Smart Link-Cost Router & RTT Sweep", "Έξυπνη Δρομολόγηση & Έλεγχος RTT")) {
            SettingsBlock {
                Text(AppStrings.status(lang, state.lastPingSweepReport), color = look.muted, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            }
            SettingsAction(
                if (state.isPingSweepRunning) AppStrings.tr(lang, "Probing Mesh Links...", "Γίνεται σάρωση...")
                else AppStrings.tr(lang, "Run Mesh Link Sweep", "Εκτέλεση Ελέγχου Συνδέσεων"),
                onRunPingSweep,
                enabled = !state.isPingSweepRunning
            )
        }

        // Live BLE TX/RX sniffer
        Box(Modifier.padding(start = PanelMargin, end = PanelMargin, bottom = PanelGap)) {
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
        }

        // Optional root Wi-Fi power-save
        SettingsGroup(title = if (state.isRootGranted) AppStrings.tr(lang, "Root Wi-Fi Power-Save Active", "Η εξοικονόμηση ενέργειας Wi-Fi απενεργοποιήθηκε με root") else AppStrings.tr(lang, "Optional Root Diagnostics", "Προαιρετικά διαγνωστικά root")) {
            SettingsBlock {
            if (state.isRootGranted) {
                Text(
                    text = AppStrings.tr(lang, "Superuser uid=0 verified. Wi-Fi power_save is disabled for steadier local P2P relays; legal RF TX power remains governed by your chipset.", "Επαληθεύτηκε superuser uid=0. Το Wi-Fi power_save είναι απενεργοποιημένο για πιο σταθερή τοπική P2P αναμετάδοση. Η νόμιμη ισχύς εκπομπής RF ορίζεται πάντα από το chipset σας."),
                    color = look.ink,
                    fontSize = 13.sp
                )
                if (state.rootProbeLogs.isNotEmpty()) {
                    state.rootProbeLogs.takeLast(5).forEach { line ->
                        Text(line, color = look.muted, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    }
                }
            } else {
                Text(
                    text = AppStrings.tr(lang, "Standard unrooted mode. All PulseMesh transports (BLE, L2CAP, Wi-Fi Aware, Wi-Fi Direct, Hotspot, LoRa) run without root.", "Κανονική λειτουργία χωρίς root. Όλες οι μεταφορές του PulseMesh (BLE, L2CAP, Wi-Fi Aware, Wi-Fi Direct, Hotspot, LoRa) λειτουργούν χωρίς root."),
                    color = look.muted,
                    fontSize = 13.sp
                )
            }
            }
            SettingsAction(
                if (state.isRootVerifying) AppStrings.tr(lang, "Checking...", "Έλεγχος...") else AppStrings.tr(lang, "Probe su", "Έλεγχος su"),
                onVerifyRoot,
                enabled = !state.isRootVerifying
            )
        }
    }
}

@Composable
private fun CapabilityRow(lang: String, label: String, supported: Boolean) {
    val look = chatLook()
    SettingsRow(title = label, trailing = {
        Icon(
            imageVector = if (supported) Icons.Default.CheckCircle else Icons.Default.Cancel,
            contentDescription = if (supported) AppStrings.tr(lang, "Supported", "Υποστηρίζεται") else AppStrings.tr(lang, "Unavailable", "Μη διαθέσιμο"),
            tint = if (supported) look.accent else look.muted,
            modifier = Modifier.size(20.dp)
        )
    })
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
