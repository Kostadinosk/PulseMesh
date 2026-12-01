// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

/**
 * Thread-safe bounded LRU + TTL deduplication cache for mesh packet IDs.
 * Replaces unbounded ConcurrentHashMap caches so long-running nodes cannot OOM.
 */
class BoundedPacketDedupCache(
    val maxEntries: Int = 4096,
    val ttlMs: Long = 15L * 60L * 1000L
) {
    private val map = LinkedHashMap<String, Long>(minOf(maxEntries, 256), 0.75f, true)

    @Synchronized
    fun markIfNew(packetId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val clean = packetId.trim()
        if (clean.isEmpty()) return false
        evictExpiredLocked(nowMs)
        val existing = map[clean]
        if (existing != null && nowMs - existing < ttlMs) {
            return false
        }
        map[clean] = nowMs
        evictOverflowLocked()
        return true
    }

    @Synchronized
    fun put(packetId: String, nowMs: Long = System.currentTimeMillis()) {
        val clean = packetId.trim()
        if (clean.isEmpty()) return
        evictExpiredLocked(nowMs)
        map[clean] = nowMs
        evictOverflowLocked()
    }

    @Synchronized
    fun getTimestamp(packetId: String, nowMs: Long = System.currentTimeMillis()): Long? {
        val clean = packetId.trim()
        if (clean.isEmpty()) return null
        val ts = map[clean] ?: return null
        if (nowMs - ts >= ttlMs) {
            map.remove(clean)
            return null
        }
        return ts
    }

    @Synchronized
    fun remove(packetId: String) {
        map.remove(packetId.trim())
    }

    @Synchronized
    fun clear() {
        map.clear()
    }

    @Synchronized
    fun size(nowMs: Long = System.currentTimeMillis()): Int {
        evictExpiredLocked(nowMs)
        return map.size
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
