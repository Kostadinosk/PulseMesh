// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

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

/**
 * Privacy-safe, zero-secret connection diagnostics ledger for PulseMesh (v2.2.2+).
 *
 * Rules:
 * - Never records private keys, passphrases, auth tokens, or message contents.
 * - Truncates all node IDs and MAC addresses before storing or exporting.
 * - Records explicit reason codes for every early/silent return across BLE, Wi-Fi, DM, Call, and Relay paths.
 */
object ConnectionDoctor {
    enum class Transport { BLE, WIFI, DM, CALL, RELAY }

    private const val MAX_EVENTS = 120
    private const val SCAN_WINDOW_MS = 60_000L

    private val lock = Any()
    private val eventRing = ArrayDeque<ConnectionDoctorEvent>(MAX_EVENTS)
    private val totalScans = ArrayDeque<Long>()
    private val v2Scans = ArrayDeque<Long>()
    private val legacyScans = ArrayDeque<Long>()
    private val unresolvedScans = ArrayDeque<Long>()

    private val _snapshot = MutableStateFlow(ConnectionDoctorSnapshot())
    val snapshot: StateFlow<ConnectionDoctorSnapshot> = _snapshot.asStateFlow()

    fun truncateId(raw: String?): String {
        val clean = raw?.trim().orEmpty()
        if (clean.length <= 6) return clean.ifBlank { "none" }
        return clean.take(6) + "..."
    }

    fun redactId(raw: String?): String = truncateId(raw)

    fun logEvent(transport: Transport, code: String, detail: String = "", nowMs: Long = System.currentTimeMillis()) {
        record(transport.name, code, detail, nowMs)
    }

    fun record(transport: String, code: String, detail: String = "", nowMs: Long = System.currentTimeMillis()) {
        val safeDetail = detail
            .replace(Regex("PV[23]:\\S+"), "[REDACTED_VAULT]")
            .replace(Regex("PMDR[23]:\\S+"), "[REDACTED_DM]")
            .replace(Regex("PM[23]:\\S+"), "[REDACTED_CH]")
            .take(140)
        val evt = ConnectionDoctorEvent(nowMs, transport.uppercase(Locale.US), code, safeDetail)
        synchronized(lock) {
            if (eventRing.size >= MAX_EVENTS) eventRing.removeFirst()
            eventRing.addLast(evt)
            _snapshot.update { it.copy(events = eventRing.toList()) }
        }
    }

    fun recordScanSample(
        matchedV2Uuid: Boolean,
        matchedLegacy: Boolean,
        unresolvedV2: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ) {
        synchronized(lock) {
            totalScans.addLast(nowMs)
            if (matchedV2Uuid) v2Scans.addLast(nowMs)
            if (matchedLegacy) legacyScans.addLast(nowMs)
            if (unresolvedV2) unresolvedScans.addLast(nowMs)
            pruneWindow(totalScans, nowMs)
            pruneWindow(v2Scans, nowMs)
            pruneWindow(legacyScans, nowMs)
            pruneWindow(unresolvedScans, nowMs)
            _snapshot.update {
                it.copy(
                    scanResultsTotal60s = totalScans.size,
                    scanResultsV2Uuid60s = v2Scans.size,
                    scanResultsLegacy60s = legacyScans.size,
                    scanResultsUnresolved60s = unresolvedScans.size
                )
            }
        }
    }

    private fun pruneWindow(q: ArrayDeque<Long>, nowMs: Long) {
        while (q.isNotEmpty() && nowMs - q.first() > SCAN_WINDOW_MS) {
            q.removeFirst()
        }
    }

    fun updateBleState(
        enabled: Boolean? = null,
        permissionsOk: Boolean? = null,
        advertising: Boolean? = null,
        lastAdvFailureCode: Int? = null,
        lastAdvFailureLabel: String? = null,
        scanning: Boolean? = null,
        activeScanFilters: List<String>? = null,
        unfilteredFallbackActive: Boolean? = null,
        connectedGattLinks: Int? = null,
        connectedL2capLinks: Int? = null,
        activeHandshakes: Int? = null,
        blacklistedMacs: Int? = null,
        compatLegacyReceive: Boolean? = null,
        compatLegacyAdvertise: Boolean? = null
    ) {
        _snapshot.update { cur ->
            cur.copy(
                bleEnabled = enabled ?: cur.bleEnabled,
                blePermissionsOk = permissionsOk ?: cur.blePermissionsOk,
                bleAdvertising = advertising ?: cur.bleAdvertising,
                lastAdvertiseFailureCode = lastAdvFailureCode ?: cur.lastAdvertiseFailureCode,
                lastAdvertiseFailureLabel = lastAdvFailureLabel ?: cur.lastAdvertiseFailureLabel,
                bleScanning = scanning ?: cur.bleScanning,
                activeScanFilters = activeScanFilters ?: cur.activeScanFilters,
                unfilteredSoftwareFallbackActive = unfilteredFallbackActive ?: cur.unfilteredSoftwareFallbackActive,
                connectedGattLinks = connectedGattLinks ?: cur.connectedGattLinks,
                connectedL2capLinks = connectedL2capLinks ?: cur.connectedL2capLinks,
                activeHandshakes = activeHandshakes ?: cur.activeHandshakes,
                blacklistedMacs = blacklistedMacs ?: cur.blacklistedMacs,
                compatibilityLegacyReceive = compatLegacyReceive ?: cur.compatibilityLegacyReceive,
                compatibilityLegacyAdvertise = compatLegacyAdvertise ?: cur.compatibilityLegacyAdvertise
            )
        }
    }

    fun updateWifiState(
        awareAvailable: Boolean? = null,
        directState: String? = null,
        lastDirectFailure: String? = null,
        lastJoinReason: String? = null,
        wifiDirectState: String? = null,
        wifiDirectLastFailure: String? = null,
        activeLink: String? = null
    ) {
        _snapshot.update { cur ->
            cur.copy(
                wifiAwareAvailable = awareAvailable ?: cur.wifiAwareAvailable,
                activeWifiLink = activeLink ?: cur.activeWifiLink,
                wifiDirectState = wifiDirectState ?: directState ?: cur.wifiDirectState,
                lastWifiDirectFailureReason = wifiDirectLastFailure ?: lastDirectFailure ?: cur.lastWifiDirectFailureReason,
                lastWifiJoinReason = lastJoinReason ?: cur.lastWifiJoinReason
            )
        }
    }

    fun updateRelayState(
        internetEnabled: Boolean,
        relayConfigured: Boolean,
        activeRelayHost: String = "",
        relayHost: String = ""
    ) {
        val effHost = activeRelayHost.ifBlank { relayHost }.ifBlank { "Not configured" }
        _snapshot.update { cur ->
            cur.copy(
                internetModeEnabled = internetEnabled,
                relayConfigured = relayConfigured,
                activeRelayHost = effHost
            )
        }
    }

    fun exportSafeTextLog(): String {
        val s = _snapshot.value
        val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        return buildString {
            appendLine("=== PulseMesh Connection Doctor Report (Privacy-Safe) ===")
            appendLine("BLE: enabled=${s.bleEnabled} perms=${s.blePermissionsOk} adv=${s.bleAdvertising} lastAdvErr=${s.lastAdvertiseFailureLabel}")
            appendLine("BLE Scan: active=${s.bleScanning} fallbackUnfiltered=${s.unfilteredSoftwareFallbackActive} filters=${s.activeScanFilters.joinToString(", ")}")
            appendLine("BLE 60s Scans: total=${s.scanResultsTotal60s} v2Uuid=${s.scanResultsV2Uuid60s} legacy=${s.scanResultsLegacy60s} unresolvedV2=${s.scanResultsUnresolved60s}")
            appendLine("BLE Links: gatt=${s.connectedGattLinks} l2cap=${s.connectedL2capLinks} handshakes=${s.activeHandshakes} blacklisted=${s.blacklistedMacs}")
            appendLine("Compat Mode: legacyRx=${s.compatibilityLegacyReceive} legacyTx=${s.compatibilityLegacyAdvertise}")
            appendLine("Wi-Fi: aware=${s.wifiAwareAvailable} directState=${s.wifiDirectState} lastDirectErr=${s.lastWifiDirectFailureReason} lastJoinReason=${s.lastWifiJoinReason}")
            appendLine("Internet/Relay: hybridOn=${s.internetModeEnabled} relayConfigured=${s.relayConfigured} host=${s.activeRelayHost}")
            appendLine("--- Recent Events (${s.events.size}) ---")
            for (e in s.events.takeLast(50)) {
                appendLine("${fmt.format(Date(e.timestampMs))} [${e.transport}] ${e.code}: ${e.detail}")
            }
        }
    }

    fun resetForTest() {
        synchronized(lock) {
            eventRing.clear()
            totalScans.clear()
            v2Scans.clear()
            legacyScans.clear()
            unresolvedScans.clear()
            _snapshot.value = ConnectionDoctorSnapshot()
        }
    }
}
