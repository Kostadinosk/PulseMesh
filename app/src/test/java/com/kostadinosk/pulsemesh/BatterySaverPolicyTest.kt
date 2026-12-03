// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.model.BatteryPowerProfile
import com.kostadinosk.pulsemesh.util.BatterySaverPolicy
import com.kostadinosk.pulsemesh.util.BatterySaverPolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class BatterySaverPolicyTest {
    private fun decide(
        battery: Int,
        charging: Boolean = false,
        enabled: Boolean = true,
        profile: BatteryPowerProfile = BatteryPowerProfile.TURBO,
        active: Boolean = false,
        restore: BatteryPowerProfile = BatteryPowerProfile.BALANCED
    ) = BatterySaverPolicy.decide(enabled, battery, charging, profile, active, restore)

    @Test fun entersAtTwentyPercentAndRemembersPrevious() {
        assertEquals(Action.Enter(BatteryPowerProfile.TURBO), decide(20))
    }

    @Test fun doesNothingAboveTwentyOrWhenCharging() {
        assertEquals(Action.None, decide(21))
        assertEquals(Action.None, decide(10, charging = true))
    }

    @Test fun doesNothingWhenDisabledOrAlreadyExpedition() {
        assertEquals(Action.None, decide(10, enabled = false))
        assertEquals(Action.None, decide(10, profile = BatteryPowerProfile.EXPEDITION))
    }

    @Test fun staysOnUntilThirtyPercentThenRestores() {
        val active = decide(25, profile = BatteryPowerProfile.EXPEDITION, active = true, restore = BatteryPowerProfile.TURBO)
        assertEquals(Action.None, active)
        val back = decide(30, profile = BatteryPowerProfile.EXPEDITION, active = true, restore = BatteryPowerProfile.TURBO)
        assertEquals(Action.Restore(BatteryPowerProfile.TURBO), back)
    }

    @Test fun restoresWhenChargingStarts() {
        val back = decide(12, charging = true, profile = BatteryPowerProfile.EXPEDITION, active = true)
        assertEquals(Action.Restore(BatteryPowerProfile.BALANCED), back)
    }
}
