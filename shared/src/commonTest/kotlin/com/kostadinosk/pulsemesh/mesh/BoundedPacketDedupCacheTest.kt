// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

import com.kostadinosk.pulsemesh.service.BoundedPacketDedupCache
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoundedPacketDedupCacheTest {
    @Test fun duplicateWithinTtlIsRejectedThenAcceptedAfterExpiry() {
        val c = BoundedPacketDedupCache(maxEntries = 10, ttlMs = 1000)
        assertTrue(c.markIfNew("a", 0))
        assertFalse(c.markIfNew("a", 500))
        assertTrue(c.markIfNew("a", 1500))
    }

    @Test fun blankIdsAreNeverNew() {
        assertFalse(BoundedPacketDedupCache().markIfNew("  ", 0))
    }

    @Test fun overflowEvictsLeastRecentlyUsed() {
        val c = BoundedPacketDedupCache(maxEntries = 2, ttlMs = 10_000)
        c.markIfNew("a", 1); c.markIfNew("b", 2)
        c.getTimestamp("a", 3) // touch a, so b is now the oldest
        c.markIfNew("c", 4)
        assertEquals(2, c.size(5))
        assertNull(c.getTimestamp("b", 5))
        assertEquals(1L, c.getTimestamp("a", 5))
    }
}
