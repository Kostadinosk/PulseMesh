// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers the highest hop count heard for a packet id, noted by the transports when they drop a duplicate.
 * A pending relay checks it after its wait: a copy with more hops means another phone already repeated it.
 */
object RelayHeardTracker {
    private const val MAX_ENTRIES = 1024
    private val heard = ConcurrentHashMap<String, Int>()

    fun note(packetId: String, hops: Int) {
        if (packetId.isBlank()) return
        if (heard.size >= MAX_ENTRIES) heard.clear()
        heard.merge(packetId, hops) { a, b -> maxOf(a, b) }
    }

    fun heardHops(packetId: String): Int? = heard[packetId]
}
