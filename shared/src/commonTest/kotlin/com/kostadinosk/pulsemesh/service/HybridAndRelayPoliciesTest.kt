// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HybridAndRelayPoliciesTest {
    private fun d(chosen: Boolean, net: Boolean, auto: Boolean, off: Long) =
        HybridAutoModePolicy.decide(chosen, net, auto, off)

    @Test fun waitsBeforeGoingOffGrid() {
        assertEquals(HybridAutoModePolicy.Action.WAIT, d(true, false, false, 2_000))
        assertEquals(HybridAutoModePolicy.Action.GO_OFF_GRID, d(true, false, false, 6_000))
    }

    @Test fun resumesWhenInternetReturns() {
        assertEquals(HybridAutoModePolicy.Action.RESUME_HYBRID, d(true, true, true, 0))
        assertEquals(HybridAutoModePolicy.Action.NONE, d(true, false, true, 60_000))
        assertEquals(HybridAutoModePolicy.Action.NONE, d(true, true, false, 0))
    }

    @Test fun neverActsWhenHybridIsNotChosen() {
        assertEquals(HybridAutoModePolicy.Action.NONE, d(false, false, false, 99_000))
        assertEquals(HybridAutoModePolicy.Action.NONE, d(false, true, true, 0))
    }

    @Test fun backoffDoublesAndResetsAfterAConnectedSession() {
        assertEquals(1_000L, RealtimeBackoffPolicy.next(500, false))
        assertEquals(10_000L, RealtimeBackoffPolicy.next(8_000, false))
        assertEquals(500L, RealtimeBackoffPolicy.next(8_000, true))
    }

    @Test fun relayHeardKeepsTheHighestHopCount() {
        RelayHeardTracker.note("p-1", 2)
        RelayHeardTracker.note("p-1", 1)
        RelayHeardTracker.note("p-1", 4)
        assertEquals(4, RelayHeardTracker.heardHops("p-1"))
        RelayHeardTracker.note("", 3)
        assertNull(RelayHeardTracker.heardHops(""))
    }
}
