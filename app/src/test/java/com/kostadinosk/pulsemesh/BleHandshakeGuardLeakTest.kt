// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.service.BleHandshakeGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BleHandshakeGuardLeakTest {
    @Test
    fun releasedSlotsFreeTheConcurrencyCap() {
        val g = BleHandshakeGuard(maxConcurrentHandshakes = 3)
        val t = 1_000L
        for (i in 1..3) assertTrue(g.tryAcquire("AA:00:00:00:00:0$i", t) is BleHandshakeGuard.Decision.Allowed)
        assertTrue(g.tryAcquire("AA:00:00:00:00:09", t) is BleHandshakeGuard.Decision.Denied)
        g.releaseInFlight("AA:00:00:00:00:01")
        assertTrue(g.tryAcquire("AA:00:00:00:00:09", t) is BleHandshakeGuard.Decision.Allowed)
    }

    @Test
    fun leakedSlotsAreReclaimedAfterTtl() {
        val g = BleHandshakeGuard(maxConcurrentHandshakes = 3, inFlightTtlMs = 30_000L)
        for (i in 1..3) g.tryAcquire("AA:00:00:00:00:0$i", 0L)
        assertEquals(3, g.activeCount(0L))
        val later = 31_000L
        assertTrue(g.tryAcquire("BB:00:00:00:00:01", later) is BleHandshakeGuard.Decision.Allowed)
        assertEquals(1, g.activeCount(later))
    }

    @Test
    fun defaultBackoffNeverExceedsOneMinute() {
        val g = BleHandshakeGuard()
        var t = 0L
        repeat(10) {
            g.tryAcquire("CC:00:00:00:00:01", t)
            g.releaseInFlight("CC:00:00:00:00:01")
            t += 61_000L
        }
        assertTrue(g.tryAcquire("CC:00:00:00:00:01", t) is BleHandshakeGuard.Decision.Allowed)
    }
}
