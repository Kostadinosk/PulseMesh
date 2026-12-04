// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.util

import com.kostadinosk.pulsemesh.model.BatteryPowerProfile

/**
 * Pure decision logic for the "auto low power below 20%" setting.
 * Switch to Expedition at or below [enterPercent] when not charging, and restore the
 * user's previous profile once charging or at [exitPercent] and above (hysteresis avoids flapping).
 */
object BatterySaverPolicy {
    const val enterPercent = 20
    const val exitPercent = 30

    sealed class Action {
        data object None : Action()
        data class Enter(val previous: BatteryPowerProfile) : Action()
        data class Restore(val profile: BatteryPowerProfile) : Action()
    }

    fun decide(
        enabled: Boolean,
        batteryPercent: Int,
        charging: Boolean,
        currentProfile: BatteryPowerProfile,
        autoActive: Boolean,
        restoreProfile: BatteryPowerProfile
    ): Action {
        if (autoActive) {
            val recovered = charging || batteryPercent >= exitPercent || !enabled
            return if (recovered) Action.Restore(restoreProfile) else Action.None
        }
        if (enabled && !charging && batteryPercent in 1..enterPercent &&
            currentProfile != BatteryPowerProfile.EXPEDITION
        ) {
            return Action.Enter(currentProfile)
        }
        return Action.None
    }
}
