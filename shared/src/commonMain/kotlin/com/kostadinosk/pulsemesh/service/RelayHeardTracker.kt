// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import com.kostadinosk.pulsemesh.util.PlatformLock

/**
 * Remembers the highest hop count heard for a packet id, noted by the transports when they drop a duplicate.
 * A pending relay checks it after its wait: a copy with more hops means another phone already repeated it.
 */
object RelayHeardTracker {
    private const val MAX_ENTRIES = 1024
    private val heard = HashMap<String, Int>()
    private val lock = PlatformLock()

    fun note(packetId: String, hops: Int) {
        if (packetId.isBlank()) return
        lock.withLock {
            if (heard.size >= MAX_ENTRIES) heard.clear()
            val old = heard[packetId]
            heard[packetId] = if (old == null || hops > old) hops else old
        }
    }

    fun heardHops(packetId: String): Int? = lock.withLock { heard[packetId] }
}
