// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.map

import androidx.compose.runtime.Immutable
import com.kostadinosk.pulsemesh.model.BreadcrumbPoint
import com.kostadinosk.pulsemesh.service.LiveMeshNetworkService

/**
 * Focused map self-status & breadcrumb sanitization state holder extracted from TacticalMap.kt (Task 7).
 */
@Immutable
data class TacticalMapSelfHudState(
    val callsign: String,
    val altitudeMeters: Int,
    val batteryPercent: Int,
    val expanded: Boolean = false
) {
    fun compactSummary(): String = "You • ${altitudeMeters}m • ${batteryPercent}%"
}

object TacticalMapTrackFilter {
    const val MAX_SEGMENT_JUMP_METERS = 25_000.0

    fun isPlausibleSegment(a: BreadcrumbPoint, b: BreadcrumbPoint): Boolean {
        if ((a.lat == 0.0 && a.lon == 0.0) || (b.lat == 0.0 && b.lon == 0.0)) return false
        return LiveMeshNetworkService.calculateDistanceMeters(a.lat, a.lon, b.lat, b.lon) <= MAX_SEGMENT_JUMP_METERS
    }
}
