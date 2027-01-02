// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.util

import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import java.util.concurrent.ConcurrentHashMap

/**
 * IDs that moved to a new ID a short while ago. Their late packets and cached radio names are ignored so the
 * same phone is not listed twice. A full ID retires only itself, not everyone whose ID ends the same.
 */
class RetiredNodes(private val ttlMs: Long = 600_000L) {
    private val since = ConcurrentHashMap<String, Long>()

    fun retire(id: String, nowMs: Long = System.currentTimeMillis()) {
        if (id.isNotBlank()) since[PeerKeyPolicy.idHex(id)] = nowMs
    }

    fun clear(id: String) {
        if (id.isBlank()) return
        val hex = PeerKeyPolicy.idHex(id)
        since.remove(hex)
        since.remove(hex.takeLast(4))
    }

    fun isRetired(id: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (id.isBlank()) return false
        since.entries.removeAll { nowMs - it.value > ttlMs }
        return since.keys.any { PeerKeyPolicy.sameId(id, it) }
    }
}
