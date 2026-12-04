// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

data class ConnectionDoctorEvent(
    val timestampMs: Long,
    val transport: String,
    val code: String,
    val detail: String
)

data class ConnectionDoctorSnapshot(
    val bleEnabled: Boolean = false,
    val blePermissionsOk: Boolean = false,
    val bleAdvertising: Boolean = false,
    val lastAdvertiseFailureCode: Int? = null,
    val lastAdvertiseFailureLabel: String = "None",
    val bleScanning: Boolean = false,
    val activeScanFilters: List<String> = emptyList(),
    val unfilteredSoftwareFallbackActive: Boolean = false,
    val scanResultsTotal60s: Int = 0,
    val scanResultsV2Uuid60s: Int = 0,
    val scanResultsLegacy60s: Int = 0,
    val scanResultsUnresolved60s: Int = 0,
    val connectedGattLinks: Int = 0,
    val connectedL2capLinks: Int = 0,
    val activeHandshakes: Int = 0,
    val blacklistedMacs: Int = 0,
    val compatibilityLegacyReceive: Boolean = true,
    val compatibilityLegacyAdvertise: Boolean = true,
    val wifiAwareAvailable: Boolean = false,
    /** "NONE", "AWARE" or "WIFI" (Direct, hotspot or LAN). */
    val activeWifiLink: String = "NONE",
    val wifiDirectState: String = "Idle",
    val lastWifiDirectFailureReason: String = "None",
    val lastWifiJoinReason: String = "None",
    val internetModeEnabled: Boolean = false,
    val relayConfigured: Boolean = false,
    val activeRelayHost: String = "Not configured",
    val events: List<ConnectionDoctorEvent> = emptyList()
)
