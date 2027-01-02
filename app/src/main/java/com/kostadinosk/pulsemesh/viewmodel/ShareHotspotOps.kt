// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

/**
 * The hotspot page together with a Wi-Fi to reach it over. A phone that is in someone else's hotspot only opens the page,
 * since its own Wi-Fi would end that link.
 */
internal fun MeshViewModel.toggleShareHotspot() {
    val isHost = hotspotManager.hotspotState.value.isActive || autoHotspotNegotiator.isCurrentlyHotspotHost()
    val isGuest = !isHost && autoHotspotNegotiator.status.value.isConnected
    when {
        isGuest || (pulseMeshWebServer.isRunning() && !isHost && !hotspotWebPortalRequested) -> toggleWebPortal()
        isHost || hotspotWebPortalRequested -> {
            manualWebPortalPinned = false
            stopHotspotExplicitly()
        }
        else -> hostHotspotExplicitly()
    }
}
