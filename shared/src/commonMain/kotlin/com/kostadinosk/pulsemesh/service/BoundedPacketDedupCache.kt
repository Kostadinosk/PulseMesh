// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import com.kostadinosk.pulsemesh.util.PlatformLock
import com.kostadinosk.pulsemesh.util.currentTimeMillis

/**
 * Thread-safe bounded LRU + TTL deduplication cache for mesh packet IDs.
 * Replaces unbounded ConcurrentHashMap caches so long-running nodes cannot OOM.
 */
class BoundedPacketDedupCache(
    val maxEntries: Int = 4096,
    val ttlMs: Long = 15L * 60L * 1000L
) {
    private val map = LinkedHashMap<String, Long>()
    private val lock = PlatformLock()

    fun markIfNew(packetId: String, nowMs: Long = currentTimeMillis()): Boolean = lock.withLock {
        markIfNewLocked(packetId, nowMs)
    }

    private fun markIfNewLocked(packetId: String, nowMs: Long): Boolean {
        val clean = packetId.trim()
        if (clean.isEmpty()) return false
        evictExpiredLocked(nowMs)
        val existing = map[clean]
        if (existing != null && nowMs - existing < ttlMs) {
            return false
        }
        map.remove(clean)
        map[clean] = nowMs
        evictOverflowLocked()
        return true
    }

    fun put(packetId: String, nowMs: Long = currentTimeMillis()) = lock.withLock {
        val clean = packetId.trim()
        if (clean.isEmpty()) return@withLock
        evictExpiredLocked(nowMs)
        map.remove(clean)
        map[clean] = nowMs
        evictOverflowLocked()
    }

    fun getTimestamp(packetId: String, nowMs: Long = currentTimeMillis()): Long? = lock.withLock {
        val clean = packetId.trim()
        if (clean.isEmpty()) return@withLock null
        val ts = map[clean] ?: return@withLock null
        if (nowMs - ts >= ttlMs) {
            map.remove(clean)
            return@withLock null
        }
        // Access order: re-insert so the entry counts as recently used.
        map.remove(clean)
        map[clean] = ts
        ts
    }

    fun remove(packetId: String) { lock.withLock { map.remove(packetId.trim()) } }

    fun clear() { lock.withLock { map.clear() } }

    fun size(nowMs: Long = currentTimeMillis()): Int = lock.withLock {
        evictExpiredLocked(nowMs)
        map.size
    }

    private fun evictExpiredLocked(nowMs: Long) {
        val it = map.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (nowMs - entry.value >= ttlMs) {
                it.remove()
            }
        }
    }

    private fun evictOverflowLocked() {
        val it = map.entries.iterator()
        while (map.size > maxEntries && it.hasNext()) {
            it.next()
            it.remove()
        }
    }
}
