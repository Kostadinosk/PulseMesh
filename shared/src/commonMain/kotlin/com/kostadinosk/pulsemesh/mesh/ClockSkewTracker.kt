// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

/**
 * Learns how far each peer's clock is from ours, so a call signal from a phone whose clock is a minute
 * off is not mistaken for a late packet. Only heartbeat-style packets are sampled: they are never held in
 * a queue or courier store, so their delay is close to zero and (our time - their stamp) is the clock offset.
 */
class ClockSkewTracker(
    private val minSamples: Int = 3,
    private val maxSkewMs: Long = 30L * 60_000L,
    private val windowMs: Long = 10L * 60_000L,
    private val maxSources: Int = 256,
) {
    private class Entry(var count: Int, var minDelta: Long, var updatedMs: Long)

    private val entries = HashMap<String, Entry>()
    private val lock = com.kostadinosk.pulsemesh.util.PlatformLock()

    fun isSampleType(type: String): Boolean = type == "HEARTBEAT" || type == "GPS_BEACON"

    fun record(source: String, senderTsMs: Long, nowMs: Long) = lock.withLock {
        if (senderTsMs <= 0L || source.isBlank()) return@withLock
        val delta = nowMs - senderTsMs
        val e = entries[source]
        if (e == null || nowMs - e.updatedMs > windowMs) {
            if (entries.size >= maxSources) entries.clear()
            entries[source] = Entry(1, delta, nowMs)
        } else {
            e.count++
            if (delta < e.minDelta) e.minDelta = delta
            e.updatedMs = nowMs
        }
    }

    /** Age of a packet after removing this peer's clock offset, or null if the offset is not known yet. */
    fun relativeAgeMs(source: String, senderTsMs: Long, nowMs: Long): Long? = lock.withLock {
        if (senderTsMs <= 0L) return@withLock null
        val e = entries[source] ?: return@withLock null
        if (e.count < minSamples || nowMs - e.updatedMs > windowMs) return@withLock null
        if (kotlin.math.abs(e.minDelta) > maxSkewMs) return@withLock null
        (nowMs - senderTsMs) - e.minDelta
    }
}
