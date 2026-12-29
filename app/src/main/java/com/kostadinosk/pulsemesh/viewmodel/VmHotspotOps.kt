// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.util.RootDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// Root check and Wi-Fi invite prompt, split out of MeshViewModel.

internal fun MeshViewModel.verifyRootStatusImpl() {
    viewModelScope.launch(Dispatchers.IO) {
        _uiState.update { it.copy(isRootVerifying = true) }
        val probe = RootDetector.checkRootAccess()
        if (probe.isRooted && !rootRadioBoostApplied) {
            rootRadioBoostApplied = true
            runCatching {
                val proc = Runtime.getRuntime().exec(
                    arrayOf(
                        "su",
                        "-c",
                        "settings put global ble_scan_always_enabled 1; iw dev wlan0 set power_save off"
                    )
                )
                proc.waitFor()
            }
        }
        _uiState.update { current ->
            val newTxPower = if (probe.isRooted) "OS Radio (Root uid=0)" else "Standard OS Radio"
            current.copy(
                isRootVerifying = false,
                isRootGranted = probe.isRooted,
                rootStatusMessage = if (probe.isRooted) {
                    say("Root Verified (${probe.rootType}) — uid=0(root) active (Wi-Fi power_save disabled).", "Το root επιβεβαιώθηκε (${probe.rootType}): uid=0(root) ενεργό (η εξοικονόμηση Wi-Fi απενεργοποιήθηκε).")
                } else {
                    say("Standard Unrooted Android Mode — All PulseMesh transports operate natively without root.", "Κανονική λειτουργία Android χωρίς root: όλοι οι τρόποι μετάδοσης λειτουργούν χωρίς root.")
                },
                rootProbeLogs = probe.probeLogs,
                txPowerDesc = newTxPower,
                rangeMultiplier = 1.0f,
                wifiBeaconStuffingEnabled = false,
                unthrottledScanEnabled = false,
                systemlessMountEnabled = false
            )
        }
    }
}

internal fun MeshViewModel.setHotspotAutoPopupEnabledImpl(enabled: Boolean) {
    prefs.isHotspotAutoPopupEnabled = enabled
    autoHotspotNegotiator.setAutoHotspotPopupEnabled(enabled)
    _uiState.update {
        it.copy(
            isHotspotAutoPopupEnabled = enabled,
            pendingHotspotPrompt = if (!enabled) null else it.pendingHotspotPrompt
        )
    }
    triggerHaptic(30)
}

internal fun MeshViewModel.dismissHotspotPromptImpl() {
    autoHotspotNegotiator.dismissHotspotPrompt()
    notificationManager.clearWifiInviteNotification()
    _uiState.update { it.copy(pendingHotspotPrompt = null) }
    triggerHaptic(20)
}

internal fun MeshViewModel.confirmHotspotPromptJoinImpl() {
    autoHotspotNegotiator.confirmHotspotPromptJoin()
    notificationManager.clearWifiInviteNotification()
    _uiState.update { it.copy(pendingHotspotPrompt = null) }
    triggerHaptic(40)
}
