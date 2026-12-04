// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RelayDelayPolicyTest {
    @Test fun weakerSignalWaitsLess() {
        val weak = RelayDelayPolicy.delayMs("CHAT", -95, 0.0)
        val strong = RelayDelayPolicy.delayMs("CHAT", -55, 0.0)
        assertTrue(weak < strong)
        assertTrue(weak in 60L..120L)
        assertTrue(strong in 280L..350L)
    }

    @Test fun delayNeverExceedsCap() {
        for (rssi in listOf(-120, -100, -75, -50, -20, null)) for (r in listOf(0.0, 0.5, 0.9999, 1.5)) {
            assertTrue(RelayDelayPolicy.delayMs("CHAT", rssi, r) <= 60 + 290 + 60)
        }
    }

    @Test fun urgentTrafficKeepsShortDelay() {
        for (t in listOf("SOS", "CALL_RING", "VOICE_PTT", "WEBRTC_OFFER", "KEY_ANNOUNCE", "CHAT_ACK")) {
            for (rssi in listOf(-95, -50)) for (r in listOf(0.0, 0.9999)) {
                assertTrue(RelayDelayPolicy.delayMs(t, rssi, r) in 30L..80L, t)
            }
        }
    }

    @Test fun skipOnlyWhenAnotherPhoneRepeatedANonUrgentBroadcast() {
        assertTrue(RelayDelayPolicy.shouldSkipRepeat("GROUP_CHAT", "ALL", 1, 2))
        assertFalse(RelayDelayPolicy.shouldSkipRepeat("GROUP_CHAT", "ALL", 1, 1)) // same hop count: not a repeat
        assertFalse(RelayDelayPolicy.shouldSkipRepeat("GROUP_CHAT", "ALL", 1, null))
        assertFalse(RelayDelayPolicy.shouldSkipRepeat("E2EE_DM", "0XABCD", 1, 3)) // directed: always repeat
        assertFalse(RelayDelayPolicy.shouldSkipRepeat("SOS", "ALL", 1, 3)) // urgent: always repeat
        assertEquals(true, RelayDelayPolicy.isBroadcastDestination("broadcast"))
    }
}
