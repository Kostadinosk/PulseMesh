// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import java.util.ArrayDeque
import java.util.UUID

/**
 * Pure, testable abuse-protection guard for unknown-peer BLE handshakes (Task 1):
 * - Caps simultaneous in-flight handshakes (default 3)
 * - Enforces per-MAC exponential backoff cooldown (5s, 10s, 20s, ... up to 1 min)
 * - Enforces a global per-minute handshake ceiling (default 20/min)
 * - Blacklists MACs that fail the authenticated ECDSA handshake for 10 minutes
 */
class BleHandshakeGuard(
    val maxConcurrentHandshakes: Int = 3,
    val baseBackoffMs: Long = 5_000L,
    val maxBackoffMs: Long = 60_000L,
    val maxGlobalPerMinute: Int = 20,
    val failureBlacklistMs: Long = 10L * 60L * 1000L,
    /** Safety net: a slot held longer than this is treated as leaked and reclaimed. */
    val inFlightTtlMs: Long = 90_000L
) {
    sealed class Decision {
        data object Allowed : Decision()
        data class Denied(val reasonCode: String) : Decision()
    }

    private data class MacState(
        var attempts: Int = 0,
        var nextAllowedMs: Long = 0L,
        var blacklistedUntilMs: Long = 0L
    )

    private val inFlightMacs = HashMap<String, Long>()
    private val macStates = LinkedHashMap<String, MacState>()
    private val globalWindowTimestamps = ArrayDeque<Long>()

    @Synchronized
    fun tryAcquire(mac: String, nowMs: Long = System.currentTimeMillis()): Decision {
        val normMac = mac.trim().uppercase()
        if (normMac.isEmpty()) return Decision.Denied("BLE_HS_EMPTY_MAC")

        while (globalWindowTimestamps.isNotEmpty() && nowMs - globalWindowTimestamps.first() > 60_000L) {
            globalWindowTimestamps.removeFirst()
        }

        // Reclaim slots leaked by connections that never reported success or failure.
        reclaimLeakedSlots(nowMs)

        val state = macStates.getOrPut(normMac) { MacState() }
        if (state.blacklistedUntilMs > nowMs) {
            return Decision.Denied("BLE_HS_BLACKLISTED")
        }
        if (inFlightMacs.containsKey(normMac)) {
            return Decision.Denied("BLE_HS_ALREADY_IN_FLIGHT")
        }
        if (inFlightMacs.size >= maxConcurrentHandshakes) {
            return Decision.Denied("BLE_HS_CONCURRENCY_CAP")
        }
        if (state.nextAllowedMs > nowMs) {
            return Decision.Denied("BLE_HS_MAC_BACKOFF")
        }
        if (globalWindowTimestamps.size >= maxGlobalPerMinute) {
            return Decision.Denied("BLE_HS_GLOBAL_RATE_CAP")
        }

        val shift = state.attempts.coerceIn(0, 6)
        val cooldown = (baseBackoffMs shl shift).coerceAtMost(maxBackoffMs)
        state.attempts += 1
        state.nextAllowedMs = nowMs + cooldown
        inFlightMacs[normMac] = nowMs
        globalWindowTimestamps.addLast(nowMs)
        return Decision.Allowed
    }

    @Synchronized
    fun recordSuccess(mac: String) {
        val normMac = mac.trim().uppercase()
        inFlightMacs.remove(normMac)
        macStates[normMac]?.let {
            it.attempts = 0
            it.nextAllowedMs = 0L
            it.blacklistedUntilMs = 0L
        }
    }

    @Synchronized
    fun recordFailure(mac: String, blacklist: Boolean = true, nowMs: Long = System.currentTimeMillis()) {
        val normMac = mac.trim().uppercase()
        inFlightMacs.remove(normMac)
        val st = macStates.getOrPut(normMac) { MacState() }
        if (blacklist) {
            st.blacklistedUntilMs = nowMs + failureBlacklistMs
        }
    }

    @Synchronized
    fun releaseInFlight(mac: String) {
        inFlightMacs.remove(mac.trim().uppercase())
    }

    @Synchronized
    fun activeCount(nowMs: Long = System.currentTimeMillis()): Int {
        reclaimLeakedSlots(nowMs)
        return inFlightMacs.size
    }

    private fun reclaimLeakedSlots(nowMs: Long) {
        inFlightMacs.entries.removeAll { nowMs - it.value > inFlightTtlMs }
    }

    @Synchronized
    fun blacklistedCount(nowMs: Long = System.currentTimeMillis()): Int =
        macStates.values.count { it.blacklistedUntilMs > nowMs }

    @Synchronized
    fun isBlacklisted(mac: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val st = macStates[mac.trim().uppercase()] ?: return false
        return st.blacklistedUntilMs > nowMs
    }
}

/**
 * Abstract BLE advertisement & scan-filter model used by unit tests (Task 6) to verify
 * real Android ScanFilter matching rules without physical Bluetooth hardware.
 */
data class BleAdvertisedFrame(
    val macAddress: String,
    val rssi: Int = -65,
    val serviceUuids: List<UUID> = emptyList(),
    val serviceData: Map<UUID, ByteArray> = emptyMap(),
    val manufacturerData: Map<Int, ByteArray> = emptyMap(),
    val scanResponseManufacturerData: Map<Int, ByteArray> = emptyMap()
)

data class BleFilterSpec(
    val serviceUuid: UUID? = null,
    val manufacturerId: Int? = null
) {
    fun matches(frame: BleAdvertisedFrame): Boolean {
        if (serviceUuid != null && serviceUuid !in frame.serviceUuids) return false
        if (manufacturerId != null && !frame.manufacturerData.containsKey(manufacturerId) &&
            !frame.scanResponseManufacturerData.containsKey(manufacturerId)
        ) {
            return false
        }
        return true
    }
}

interface BleRadioTransport {
    fun setScanFilters(filters: List<BleFilterSpec>)
    fun broadcast(frame: BleAdvertisedFrame)
    fun scanMatching(): List<BleAdvertisedFrame>
}
