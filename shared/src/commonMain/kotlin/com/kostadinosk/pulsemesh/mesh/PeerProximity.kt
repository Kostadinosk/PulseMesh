// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

/**
 * Decides whether the "connect via Wi-Fi" button should show for a person in a private chat.
 * It shows only when that person is physically close (heard over Bluetooth recently) and the two
 * phones do not already share a Wi-Fi link. Internet-only contacts never show it.
 */
object PeerProximity {
    const val NEARBY_WINDOW_MS = 90_000L

    private val INTERNET_ONLY = listOf("HYBRID", "RELAY", "DTN", "WEB PORTAL", "LORA", "CELL")
    private val WIFI_LINK = listOf("UDP/LAN", "HOTSPOT", "WIFI", "WI-FI", "AWARE", "P2P")

    private fun isWifi(t: String): Boolean = WIFI_LINK.any { t.uppercase().contains(it) }
    private fun isInternetOnly(t: String): Boolean = INTERNET_ONLY.any { t.uppercase().contains(it) }

    fun isNearby(transports: Set<String>, lastSeenMs: Long, nowMs: Long): Boolean {
        if (nowMs - lastSeenMs > NEARBY_WINDOW_MS) return false
        return transports.any { !isInternetOnly(it) }
    }

    fun hasWifiLink(transports: Set<String>): Boolean = transports.any { isWifi(it) }

    fun shouldOfferWifiConnect(transports: Set<String>, lastSeenMs: Long, nowMs: Long): Boolean =
        isNearby(transports, lastSeenMs, nowMs) && !hasWifiLink(transports)
}
