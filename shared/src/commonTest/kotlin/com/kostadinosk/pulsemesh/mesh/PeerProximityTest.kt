// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PeerProximityTest {
    private val now = 1_000_000L
    @Test fun bluetoothNeighbourGetsButton() = assertTrue(PeerProximity.shouldOfferWifiConnect(setOf("BLE 1M"), now - 5_000, now))
    @Test fun internetOnlyContactDoesNot() = assertFalse(PeerProximity.shouldOfferWifiConnect(setOf("HYBRID USERNAME"), now - 1_000, now))
    @Test fun alreadyOnWifiDoesNot() = assertFalse(PeerProximity.shouldOfferWifiConnect(setOf("BLE 1M", "UDP/LAN"), now - 1_000, now))
    @Test fun staleDoesNot() = assertFalse(PeerProximity.shouldOfferWifiConnect(setOf("BLE 1M"), now - 200_000, now))
    @Test fun noTransportsDoesNot() = assertFalse(PeerProximity.shouldOfferWifiConnect(emptySet(), now, now))
}
