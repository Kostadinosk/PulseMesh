// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

/**
 * Decides when Hybrid runs off-grid on its own. The saved Hybrid choice never changes: only the live mode does.
 * Shared so Android and the future iPhone app switch the same way.
 */
object HybridAutoModePolicy {
    const val OFFLINE_GRACE_MS = 6_000L

    enum class Action { NONE, GO_OFF_GRID, RESUME_HYBRID, WAIT }

    /**
     * @param hybridChosen the user's saved Hybrid setting
     * @param hasInternet validated internet right now
     * @param autoOffGrid the app is currently off-grid because of this policy
     * @param offlineForMs how long internet has been missing (0 when it is present)
     */
    fun decide(hybridChosen: Boolean, hasInternet: Boolean, autoOffGrid: Boolean, offlineForMs: Long): Action = when {
        !hybridChosen -> Action.NONE
        hasInternet -> if (autoOffGrid) Action.RESUME_HYBRID else Action.NONE
        autoOffGrid -> Action.NONE
        offlineForMs >= OFFLINE_GRACE_MS -> Action.GO_OFF_GRID
        else -> Action.WAIT
    }
}
